"""Public fixtures only. Single-worker SQLite request budget survives restarts."""

import json
import math
import os
import sqlite3
import time
from contextlib import closing
from email.utils import parsedate_to_datetime
from threading import Lock, RLock
from weakref import WeakValueDictionary

import httpx

_LOCK = RLock()
_KEY_LOCKS = WeakValueDictionary()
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
        deadline = time.monotonic() + 20  # timeout=5 is per read, not per download
        for chunk in r.iter_bytes():
            body.extend(chunk)
            if len(body) > MAX_BYTES or time.monotonic() > deadline:
                raise ValueError
        return r.status_code, r.headers, bytes(body)


def _connect():
    return sqlite3.connect(os.getenv("SPORTS_CACHE_DB") or "sports.sqlite3")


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
            closing(_connect()) as db,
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

    def _budget(self, db, now):
        budget = db.execute(
            "SELECT left_count,reset,blocked,minute,used FROM budget WHERE source=?",
            (self.source,),
        ).fetchone()
        left, reset, blocked, minute, used = budget or (
            self.daily,
            (now // 86400 + 1) * 86400,
            0,
            now // 60,
            0,
        )
        if now >= reset:
            left, reset = self.daily, (now // 86400 + 1) * 86400
        if minute != now // 60:
            minute, used = now // 60, 0
        return [left, reset, blocked, minute, used]

    def _save(self, db, budget):
        db.execute(
            "INSERT OR REPLACE INTO budget VALUES(?,?,?,?,?,?)",
            (self.source, *budget),
        )
        db.commit()
        self.remaining = budget[0]

    def _stale(self, row, exc, now):
        if not row or now - row[0] > 172800:
            raise exc
        self.warning = "Cached · " + str(exc)
        self.retry = min(self.retry, exc.retry)
        return json.loads(row[1]), row[0]

    def get(self, path, params=None, ttl=86400, live=False, confirm=False):
        key = self.source + ":" + path + json.dumps(params or {}, sort_keys=True)
        # Only equal requests wait for one another. Recheck the cache after waiting.
        with _LOCK:
            gate = _KEY_LOCKS.setdefault(key, Lock())
        with gate:
            return self._get(key, path, params, ttl, live, confirm)

    def _get(self, key, path, params, ttl, live, confirm):
        # Reserve the call under the lock, fetch without it, then record the outcome.
        with _LOCK, closing(_connect()) as db, db:
            now = int(time.time())
            db.executescript("""
            CREATE TABLE IF NOT EXISTS public_cache(key TEXT PRIMARY KEY,stamp INTEGER,data BLOB);
            CREATE TABLE IF NOT EXISTS budget(source TEXT PRIMARY KEY,left_count INTEGER,reset INTEGER,blocked INTEGER,minute INTEGER,used INTEGER);
            """)
            row = db.execute(
                "SELECT stamp,data FROM public_cache WHERE key=?", (key,)
            ).fetchone()
            budget = self._budget(db, now)
            left, reset, blocked, _, used = budget
            self.remaining = left
            if row and now - row[0] < ttl:
                return json.loads(row[1]), row[0]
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
            except Unavailable as exc:
                return self._stale(row, exc, now)
            budget[0] -= 1
            budget[4] += 1
            self._save(db, budget)

        header_left = header_reset = cooldown = None
        error = data = None
        try:
            code, h, body = fetch(self.base + path, params, self.headers)
            if h.get("x-ratelimit-requests-remaining", "").isdigit():
                header_left = int(h["x-ratelimit-requests-remaining"])
            if h.get("x-ratelimit-requests-reset", "").isdigit():
                boundary = int(h["x-ratelimit-requests-reset"])
                header_reset = boundary if boundary > now else now + boundary
            if code == 429 or (code == 503 and "retry-after" in h):
                cooldown = retry_at(h.get("retry-after"), now)
                raise Unavailable("Request limit reached", cooldown - now)
            if code in (401, 403):
                cooldown = now + 3600
                raise Unavailable("Check sports subscription", 3600)
            if code != 200:
                raise ValueError
            data = json.loads(body)
            if not isinstance(data, dict):
                raise TypeError
            if data.get("errors") or data.get("error"):
                cooldown = now + 900
                raise Unavailable("Provider access limited")
        except (TypeError, ValueError, httpx.HTTPError):
            cooldown = now + 120
            error = Unavailable("Sports provider unavailable", 120)
        except Unavailable as exc:
            error = exc

        with _LOCK, closing(_connect()) as db, db:
            finished = int(time.time())
            budget = self._budget(db, finished)
            if header_left is not None and finished < reset:
                budget[0] = min(budget[0], header_left)
            if header_reset is not None and header_reset > finished and finished < reset:
                budget[1] = header_reset
            if cooldown is not None:
                budget[2] = max(budget[2], cooldown)
            self._save(db, budget)
            if error:
                return self._stale(row, error, finished)
            db.execute("DELETE FROM public_cache WHERE stamp<?", (now - 172800,))
            db.execute(
                "INSERT INTO public_cache VALUES(?,?,?) ON CONFLICT(key) DO UPDATE SET "
                "stamp=excluded.stamp,data=excluded.data WHERE excluded.stamp>=public_cache.stamp",
                (key, now, body),
            )
            return data, now
