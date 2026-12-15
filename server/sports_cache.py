"""Public fixtures only. Single-worker SQLite request budget survives restarts."""

import json
import math
import os
import sqlite3
import time
from contextlib import closing
from email.utils import parsedate_to_datetime
from threading import RLock

import httpx

_LOCK = RLock()
MAX_BYTES = 8_000_000


class Unavailable(Exception):
    def __init__(self, message, retry=900):
        self.retry = max(30, retry)
        super().__init__(message)


def interval(remaining, seconds=10800, cost=1, minimum=30, reserve=5):
    if remaining <= reserve:
        return 86400
    return max(minimum, math.ceil(seconds * cost / (remaining - reserve)))


def retry_at(header, now):
    try:
        return now + max(1, int(header))
    except (TypeError, ValueError):
        try:
            return max(now + 1, int(parsedate_to_datetime(header).timestamp()))
        except (TypeError, ValueError, OverflowError):
            return now + 300


def fetch(url, params, headers):
    with httpx.stream(
        "GET", url, params=params, headers=headers, timeout=5, follow_redirects=False
    ) as r:
        body = bytearray()
        for chunk in r.iter_bytes():
            body.extend(chunk)
            if len(body) > MAX_BYTES:
                raise ValueError
        return r.status_code, r.headers, bytes(body)


class Cache:
    def __init__(self, source, base, headers, daily):
        self.source = source
        self.base = base
        self.headers = headers
        self.daily = daily
        self.remaining = daily
        self.warning = ""
        self.retry = 86400

    def finals(self, events=()):
        """Only public score fields are shared. A stale schedule cannot undo a final."""
        now = int(time.time())
        prefix = self.source + ":final:"
        with (
            _LOCK,
            closing(
                sqlite3.connect(os.getenv("SPORTS_CACHE_DB") or "sports.sqlite3")
            ) as db,
            db,
        ):
            known = {
                key[len(prefix) :]: json.loads(data)
                for key, data in db.execute(
                    "SELECT key,data FROM public_cache WHERE key LIKE ? AND stamp>=?",
                    (prefix + "%", now - 172800),
                )
            }
            for event in events:
                previous = known.get(event["id"])
                if previous and (
                    event["state"] != "final" or event["updated"] <= previous["updated"]
                ):
                    event.update(previous)
                elif event["state"] == "final":
                    fields = {
                        k: event[k]
                        for k in ("state", "result", "ended", "updated")
                        if k in event
                    }
                    db.execute(
                        "INSERT OR REPLACE INTO public_cache VALUES(?,?,?)",
                        (prefix + event["id"], event["updated"], json.dumps(fields)),
                    )
            return known

    def get(self, path, params=None, ttl=86400, live=False, confirm=False):
        key = self.source + ":" + path + json.dumps(params or {}, sort_keys=True)
        with (
            _LOCK,
            closing(
                sqlite3.connect(os.getenv("SPORTS_CACHE_DB") or "sports.sqlite3")
            ) as db,
            db,
        ):
            now = int(time.time())
            db.executescript("""
            CREATE TABLE IF NOT EXISTS public_cache(key TEXT PRIMARY KEY,stamp INTEGER,data BLOB);
            CREATE TABLE IF NOT EXISTS budget(source TEXT PRIMARY KEY,left_count INTEGER,reset INTEGER,blocked INTEGER,minute INTEGER,used INTEGER);
            """)
            row = db.execute(
                "SELECT stamp,data FROM public_cache WHERE key=?", (key,)
            ).fetchone()
            budget = db.execute(
                "SELECT left_count,reset,blocked,minute,used FROM budget WHERE source=?",
                (self.source,),
            ).fetchone()
            reset = (now // 86400 + 1) * 86400
            left, reset, blocked, minute, used = budget or (
                self.daily,
                reset,
                0,
                now // 60,
                0,
            )
            if now >= reset:
                left, reset = self.daily, (now // 86400 + 1) * 86400
            if minute != now // 60:
                minute, used = now // 60, 0
            self.remaining = left
            if row and now - row[0] < ttl:
                return json.loads(row[1]), row[0]

            def save():
                db.execute(
                    "INSERT OR REPLACE INTO budget VALUES(?,?,?,?,?,?)",
                    (self.source, left, reset, blocked, minute, used),
                )
                db.commit()

            try:
                if now < blocked:
                    raise Unavailable("Provider cooling down", blocked - now)
                # At most one of the last five daily calls may fund a final check.
                # This also bounds overtime polls across independent requests and restarts.
                floor = (4 if confirm else 5) if live else 0
                if left <= floor:
                    raise Unavailable("Daily sports quota reached", reset - now)
                if used >= (8 if self.source == "nba" else 25):
                    raise Unavailable("Request limit reached", 60 - now % 60)
                left -= 1
                used += 1
                save()
                try:
                    code, h, body = fetch(self.base + path, params, self.headers)
                    if h.get("x-ratelimit-requests-remaining", "").isdigit():
                        left = min(left, int(h["x-ratelimit-requests-remaining"]))
                    if h.get("x-ratelimit-requests-reset", "").isdigit():
                        boundary = int(h["x-ratelimit-requests-reset"])
                        reset = boundary if boundary > now else now + boundary
                    if code == 429 or (code == 503 and "retry-after" in h):
                        blocked = retry_at(h.get("retry-after"), now)
                        raise Unavailable("Request limit reached", blocked - now)
                    if code in (401, 403):
                        blocked = now + 3600
                        raise Unavailable("Check sports subscription", 3600)
                    if code != 200:
                        raise ValueError
                    data = json.loads(body)
                    if not isinstance(data, dict):
                        raise TypeError
                    if data.get("errors") or data.get("error"):
                        blocked = now + 900
                        raise Unavailable("Provider access limited")
                except (TypeError, ValueError, httpx.HTTPError):
                    blocked = now + 120
                    raise Unavailable("Sports provider unavailable", 120) from None
                finally:
                    self.remaining = left
                    save()
                db.execute("DELETE FROM public_cache WHERE stamp<?", (now - 172800,))
                db.execute(
                    "INSERT OR REPLACE INTO public_cache VALUES(?,?,?)",
                    (key, now, body),
                )
                return data, now
            except Unavailable as exc:
                if not row or now - row[0] > 172800:
                    raise
                self.warning = "Cached · " + str(exc)
                self.retry = min(self.retry, exc.retry)
                return json.loads(row[1]), row[0]
