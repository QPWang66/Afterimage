"""Sports routes. Never cache any viewer's selections."""

import os
import re
import time
from collections import defaultdict
from datetime import UTC, datetime
from typing import Annotated, Protocol

from fastapi import APIRouter, Query, Response
from pydantic import BaseModel, Field

from .sports_cache import Cache, Unavailable, interval

router = APIRouter(prefix="/sports")
OKC = "db|Basketball|4387|2026-2027|134887|Oklahoma City Thunder|NBA"
TEAM_FIELD = Annotated[
    str,
    Field(
        max_length=340,
        pattern=r"^(db|nba)\|[^|\n]+\|[0-9]+\|[^|\n]*\|[pt]?[0-9]+\|[^|\n]+\|[^|\n]+$",
    ),
]


class Picks(BaseModel):
    teams: list[TEAM_FIELD] = Field(max_length=24)
    players: str = Field(default="", max_length=500)
    playoffs: bool = False


def timestamp(iso):
    if not iso:
        return 0
    try:
        d = datetime.fromisoformat(iso)
        return int((d if d.tzinfo else d.replace(tzinfo=UTC)).timestamp())
    except (ValueError, TypeError):
        return 0


def score(a, b):
    return f"{a} – {b}" if a not in (None, "") and b not in (None, "") else ""


def state(value):
    code = str(value).strip().upper()
    for name, codes in {
        "scheduled": {"NS", "SCHEDULED", "NOT STARTED", "TBD"},
        "live": {
            "LIVE",
            "IN PLAY",
            "IN PLAYING",
            "IN PROGRESS",
            "Q1",
            "Q2",
            "Q3",
            "Q4",
            "OT",
            "1H",
            "2H",
            "ET",
            "1P",
            "2P",
            "3P",
        },
        "break": {"HT", "BT", "HALFTIME", "BREAK", "INT", "INTERMISSION"},
        "final": {
            "FT",
            "AOT",
            "AET",
            "PEN",
            "FINISHED",
            "FINAL",
            "MATCH FINISHED",
            "AP",
        },
        "postponed": {"PST", "POSTPONED", "PPD"},
        "cancelled": {"CANCELLED", "CANCELED", "CANC", "ABD"},
    }.items():
        if code in codes:
            return name
    return "unknown"


def join(*items):
    return "  ·  ".join(str(x) for x in items if x not in (None, ""))


def clean(value):
    return re.sub(r"[\r\n|]+", " ", str(value or "")).strip()[:90]


def identity(f):
    return "|".join([*f[:3], f[4]])


class Provider(Protocol):
    cache: Cache

    def options(self, league: str) -> list[str]: ...
    def games(self, teams: list, now: int, picks: Picks) -> list[dict]: ...


def nba_state(status):
    # API-NBA marks a delayed start as 5. It is not confirmation of play.
    return {
        "1": "scheduled",
        "2": "live",
        "3": "final",
        "4": "postponed",
        "5": "unknown",
        "6": "cancelled",
    }.get(str(status.get("short")), state(status.get("long")))


class NBA:
    def __init__(self, key):
        self.cache = Cache(
            "nba", "https://v2.nba.api-sports.io/", {"x-apisports-key": key}, 100
        )

    def read(self, path, **kwargs):
        raw, stamp = self.cache.get(path, kwargs)
        return raw["response"], stamp

    def season(self):
        year = datetime.now(UTC)
        start = year.year - int(year.month < 9)
        seasons, _ = self.read("seasons")
        if start not in map(int, seasons):
            raise Unavailable("NBA season unavailable")
        return start

    def options(self, league):
        season = self.season()
        if not league:
            return [f"nba|Basketball|1|{season}||NBA|NBA"]
        if league != "1":
            return []
        rows, _ = self.read("teams", league="standard")
        return sorted(
            [
                f"nba|Basketball|1|{season}|{x['id']}|{clean(x['name'])}|NBA"
                for x in rows
                if x.get("nbaFranchise")
            ],
            key=lambda x: x.split("|")[5],
        )

    def stats(self, game, season, followed, players):
        lines = []
        try:
            standings, _ = self.read("standings", league="standard", season=season)
            for s in standings:
                if str(s["team"]["id"]) not in followed:
                    continue
                w = s.get("win", {}).get("total")
                l = s.get("loss", {}).get("total")
                rank = s.get("conference", {}).get("rank")
                if rank or score(w, l):
                    lines.append(
                        join(
                            s["team"]["name"],
                            score(w, l),
                            f"Conference #{rank}" if rank else "",
                        )
                    )
            stats, _ = self.read("players/statistics", game=game)
            box = []
            for s in stats:
                if str(s["team"]["id"]) not in followed:
                    continue
                name = clean(s["player"]["firstname"] + " " + s["player"]["lastname"])
                summary = "   ".join(
                    f"{s[k]} {label}"
                    for k, label in (
                        ("points", "PTS"),
                        ("totReb", "REB"),
                        ("assists", "AST"),
                    )
                    if s.get(k) is not None
                )
                if summary:
                    box.append(
                        (
                            name.casefold() not in players,
                            -(s.get("points") or 0),
                            name + "   " + summary,
                        )
                    )
            lines.extend(row[2] for row in sorted(box)[:3])
        except (Unavailable, ValueError, KeyError, TypeError):
            pass
        return "\n".join(lines)

    def games(self, teams, now, picks):
        season = self.season()
        self.seasons = {"nba:1": str(season)}
        followed = {}
        for f in teams:
            if f[0] == "db":
                matches, _ = self.read("teams", code="OKC")
                found = next((x for x in matches if x.get("code") == "OKC"), None)
                if not found:
                    raise Unavailable("Thunder unavailable")
                followed[str(found["id"])] = identity(f)
                self.seasons["db:4387"] = f"{season}-{season + 1}"
            else:
                followed[f[4]] = identity(f)
        rows, stamp = self.read("games", league="standard", season=season)

        def match(row):
            ids = {str(row["teams"][k]["id"]) for k in ("home", "visitors")}
            return [followed[t] for t in followed if t in ids]

        finals = self.cache.finals()
        games = [
            g
            for g in rows
            if match(g)
            and (not picks.playoffs or str(g.get("stage")) == "4")
            and timestamp(g["date"]["start"])
        ]
        current = {
            str(g["date"]["start"])[:10]
            for g in games
            if f"nba:{g['id']}" not in finals
            and -1800 <= now - timestamp(g["date"]["start"]) <= 21600
            and nba_state(g["status"]) not in ("final", "cancelled", "postponed")
        }
        updates = {}
        remaining_seconds = max(
            (
                timestamp(g["date"]["start"]) + 10800 - now
                for g in games
                if g["date"]["start"][:10] in current
            ),
            default=10800,
        )
        ttl = interval(
            self.cache.remaining, max(900, remaining_seconds), cost=max(1, len(current))
        )
        if self.cache.remaining <= 5:
            ttl = 1800  # one end-of-game check if the normal polling budget ran out
        for date in current:
            data, at = self.cache.get(
                "games",
                {"date": date},
                ttl,
                live=True,
                confirm=now
                >= min(
                    timestamp(g["date"]["start"])
                    for g in games
                    if g["date"]["start"][:10] == date
                )
                + 10800,
            )
            updates.update({g["id"]: (g, at) for g in data["response"]})
        events = []
        for game in games:
            g, at = updates.get(game["id"], (game, stamp))
            status = g["status"]
            phase = nba_state(status)
            if phase == "live" and status.get("halftime"):
                phase = "break"
            start = timestamp(g["date"]["start"])
            if not start:
                continue
            teams_g = g["teams"]
            if not match(g):
                continue
            scores = g.get("scores") or {}
            result = (
                score(
                    (scores.get("visitors") or {}).get("points"),
                    (scores.get("home") or {}).get("points"),
                )
                if phase in ("live", "break", "final")
                else ""
            )
            if phase in ("live", "break"):
                q = (g.get("periods") or {}).get("current")
                result = join(result, f"Q{q}" if q else "", status.get("clock"))
            events.append(
                {
                    "id": f"nba:{g['id']}",
                    "league": "NBA",
                    "team": match(g)[0],
                    "teams": match(g),
                    "title": clean(teams_g["visitors"]["name"])
                    + " at "
                    + clean(teams_g["home"]["name"]),
                    "start": start,
                    "updated": at,
                    "ended": timestamp(g["date"].get("end")),
                    "expires": at + min(600, max(180, ttl * 2)),
                    "state": phase,
                    "result": result,
                }
            )
        self.cache.finals(events)
        latest = {}
        for g in sorted(events, key=lambda g: g["start"]):
            if g["state"] == "final":
                for team in g["teams"]:
                    latest[team] = g
        players = {x.strip().casefold() for x in picks.players.split(",")}
        for g in list({event["id"]: event for event in latest.values()}.values())[:3]:
            if self.cache.remaining > 8:
                g["stats"] = self.stats(
                    int(g["id"].split(":")[1]),
                    season,
                    {t for t, identity in followed.items() if identity in g["teams"]},
                    players,
                )
        return events


class SportsDB:
    def __init__(self, key):
        self.dev = not key
        self.cache = Cache(
            "dev" if self.dev else "db",
            "https://www.thesportsdb.com/api/"
            + ("v1/json/123/" if self.dev else "v2/json/"),
            {} if self.dev else {"X-API-KEY": key},
            500 if self.dev else 5000,
        )
        self.seasons = {}

    def read(self, path, legacy, params=None, ttl=86400, live=False):
        data, stamp = self.cache.get(
            legacy + ".php" if self.dev else path,
            params if self.dev else None,
            ttl,
            live,
        )
        for k in (
            "lookup",
            "list",
            "all",
            "schedule",
            "livescore",
            "events",
            "results",
            "leagues",
            "teams",
            "table",
        ):
            if k in data:
                return data[k] or [], stamp
        raise Unavailable("No sports coverage")

    def league(self, id):
        info, _ = self.read("lookup/league/" + id, "lookupleague", {"id": id})
        if not info:
            raise Unavailable("League unavailable")
        row = info[0]
        season = clean(row.get("strCurrentSeason"))
        if not re.fullmatch(r"[0-9]{4}(-[0-9]{4})?", season):
            raise Unavailable("Season unavailable")
        self.seasons["db:" + id] = season
        return clean(row["strSport"]), clean(row["strLeague"]), season

    def entries(self, events, now):
        """Only explicit event IDs establish participation, including after transfers."""
        dated = sorted(
            (timestamp(r.get("strTimestamp")), str(r["idEvent"]))
            for r in events
            if timestamp(r.get("strTimestamp"))
        )
        recent = [x for x in dated if x[0] <= now][-2:]
        upcoming = [x for x in dated if x[0] > now][:2]
        entries = {}
        for start, event in recent + upcoming:
            resource = "event_results" if start <= now else "event_lineup"
            try:
                rows, _ = self.read(f"lookup/{resource}/{event}", "", ttl=3600)
                if not rows and 0 <= now - start <= 21600:
                    rows, _ = self.read(f"lookup/event_lineup/{event}", "", ttl=3600)
            except Unavailable:
                continue
            members = {}
            for row in rows:
                if str(row.get("idEvent")) != event:
                    continue
                for marker, kind in (("p", "Player"), ("t", "Team")):
                    code = str(row.get("id" + kind))
                    if code.isdecimal() and code != "0":
                        members[marker + code] = clean(row.get("str" + kind))
            entries[event] = members
        return entries

    def options(self, league):
        if not league:
            if self.dev:
                rows = []
                for id in ("4387", "4328"):
                    sport, name, season = self.league(id)
                    rows.append(f"db|{sport}|{id}|{season}||{name}|{name}")
                return rows
            rows, _ = self.read("all/leagues", "")
            return sorted(
                [
                    f"db|{clean(x['strSport'])}|{x['idLeague']}|||{clean(x['strLeague'])}|{clean(x['strLeague'])}"
                    for x in rows
                    if x.get("strSport")
                    in {
                        "Basketball",
                        "American Football",
                        "Ice Hockey",
                        "Baseball",
                        "Soccer",
                        "Motorsport",
                        "Tennis",
                        "Fighting",
                        "Mixed Martial Arts",
                    }
                ],
                key=lambda x: x.split("|")[5],
            )
        sport, name, season = self.league(league)
        prefix = f"db|{sport}|{league}|{season}|"
        if sport in {"Motorsport", "Tennis", "Fighting", "Mixed Martial Arts"}:
            events, _ = self.read(
                f"schedule/league/{league}/{season}",
                "eventsseason",
                {"id": league, "s": season},
            )
            if not events:
                return []
            items = [prefix + f"0|{name}|{name}"]
            if self.dev:
                return items
            options = {}
            for members in self.entries(events, int(time.time())).values():
                options.update(members)
            if any(k.startswith("t") and not label for k, label in options.items()):
                try:
                    teams, _ = self.read("list/teams/" + league, "")
                    for team in teams:
                        code = "t" + str(team.get("idTeam"))
                        if code in options:
                            options[code] = clean(team.get("strTeam"))
                except Unavailable:
                    pass
            # Alphabetical order avoids exposing the previous result through settings.
            return items + [
                prefix + f"{code}|{label}|{name}"
                for code, label in sorted(options.items(), key=lambda item: item[1])
                if label
            ]
        rows, _ = self.read(
            "list/teams/" + league, "search_all_teams", {"l": name.replace(" ", "_")}
        )
        return sorted(
            [
                prefix + f"{x['idTeam']}|{clean(x['strTeam'])}|{name}"
                for x in rows
                if x.get("idTeam")
                and x.get("strTeam")
                and (not self.dev or str(x.get("idLeague")) == league)
            ],
            key=lambda x: x.split("|")[5],
        )

    def games(self, teams, now, picks):
        league = teams[0][2]
        sport, name, season = self.league(league)
        followed = {f[4]: identity(f) for f in teams}
        rows = {}
        personal = any(t.startswith(("p", "t")) for t in followed)
        if personal and self.dev:
            raise Unavailable("Participant data requires TheSportsDB v2")
        for team in ["0"] if personal else followed:
            for when, legacy in (("next", "eventsnext"), ("previous", "eventslast")):
                if team == "0":
                    results, at = self.read(
                        f"schedule/league/{league}/{season}",
                        "eventsseason",
                        {"id": league, "s": season},
                    )
                else:
                    results, at = self.read(
                        f"schedule/{when}/team/{team}", legacy, {"id": team}
                    )
                for row in results:
                    if str(row.get("idLeague", league)) != league:
                        continue
                    if team != "0" and team not in (
                        str(row.get("idHomeTeam")),
                        str(row.get("idAwayTeam")),
                    ):
                        continue
                    event = str(row["idEvent"])
                    if event not in rows or state(row.get("strStatus")) == "final":
                        rows[event] = (row, at)
                if team == "0":
                    break
        events = []
        live = None
        finals = self.cache.finals()
        entrants = (
            self.entries([row for row, _ in rows.values()], now) if personal else {}
        )
        for event, (row, at) in rows.items():
            participants = {str(row.get("idHomeTeam")), str(row.get("idAwayTeam")), "0"}
            participants.update(entrants.get(event, {}))
            associations = [followed[t] for t in followed if t in participants]
            if not associations:
                continue
            start = timestamp(row.get("strTimestamp"))
            if not start or start < now - 60 * 86400 or start > now + 90 * 86400:
                continue
            if picks.playoffs and not re.search(
                r"(play.?off|final|knockout)",
                join(row.get("strGroup"), row.get("strRound"), row.get("strEvent")),
                re.IGNORECASE,
            ):
                continue
            if (
                not self.dev
                and "db:" + event not in finals
                and -300 <= now - start < 21600
                and state(row.get("strStatus"))
                not in ("final", "postponed", "cancelled")
            ):
                if live is None:
                    matches, stamp = self.read(
                        "livescore/" + league, "", ttl=120, live=True
                    )
                    live = {str(r["idEvent"]): r for r in matches}
                if event in live:
                    row = {**row, **live[event]}
                    at = stamp
                else:
                    detail, at = self.read("lookup/event/" + event, "", ttl=180)
                    if detail:
                        row = {**row, **detail[0]}
            if (
                personal
                and entrants.get(event)
                and "db:" + event not in finals
                and now - start >= 21600
                and not row.get("strStatus")
            ):
                try:
                    detail, stamp = self.read("lookup/event/" + event, "")
                    if detail:
                        row = {**row, **detail[0]}
                        at = stamp
                except Unavailable:
                    pass
            phase = state(row.get("strStatus"))
            if str(row.get("strPostponed")).lower() == "yes":
                phase = "postponed"
            if phase == "unknown" and not row.get("strStatus") and start > now:
                phase = "scheduled"
            away, home = clean(row.get("strAwayTeam")), clean(row.get("strHomeTeam"))
            title = (
                away + " at " + home
                if away and home
                else name
                + "  ·  "
                + datetime.fromtimestamp(start, UTC).strftime("%b %d")
            )
            if personal and not (away and home):
                label = next(
                    (
                        entrants[event][key]
                        for key in followed
                        if entrants.get(event, {}).get(key)
                    ),
                    None,
                )
                if label:
                    title = join(label, title)
            result = (
                score(row.get("intAwayScore"), row.get("intHomeScore"))
                if phase in ("live", "break", "final")
                else ""
            )
            if phase in ("live", "break"):
                result = join(result, row.get("strStatus"), row.get("strProgress"))
            if sport in ("Tennis", "Fighting", "Mixed Martial Arts") and phase in (
                "live",
                "break",
                "final",
            ):
                result = join(
                    result,
                    clean(row.get("strResult")),
                    f"Round {row['intRound']}" if row.get("intRound") else "",
                )
            updated = timestamp(row.get("updated"))
            if 0 < updated <= at and phase in ("live", "break"):
                at = updated
            events.append(
                {
                    "id": "db:" + event,
                    "league": name,
                    "team": associations[0],
                    "teams": associations,
                    "title": title,
                    "start": start,
                    "updated": at,
                    "expires": at + 360,
                    "state": phase,
                    "result": result,
                }
            )
        self.cache.finals(events)
        if not self.dev and ("0" in followed or personal):
            latest = max(
                (g for g in events if g["state"] == "final"),
                key=lambda g: g["start"],
                default=None,
            )
            if latest:
                try:
                    results, _ = self.read(
                        "lookup/event_results/" + latest["id"][3:], "", ttl=3600
                    )
                except Unavailable:
                    results = []
                if personal:
                    results.sort(
                        key=lambda row: (
                            not (
                                "p" + str(row.get("idPlayer")) in followed
                                or "t" + str(row.get("idTeam")) in followed
                            )
                        )
                    )
                latest["stats"] = "\n".join(
                    join(
                        "#" + str(x["intPosition"]),
                        clean(x["strPlayer"]),
                        clean(x.get("strResult")),
                    )
                    for x in results[:4]
                    if x.get("intPosition") and x.get("strPlayer")
                )
        return events


def providers() -> dict[str, Provider]:
    result = {}
    key = os.getenv("API_SPORTS_KEY")
    if key:
        result["nba"] = NBA(key)
    db = os.getenv("SPORTSDB_KEY")
    if db or os.getenv("SPORTSDB_DEVELOPMENT") == "1":
        result["db"] = SportsDB(db)
    return result


@router.get("/options")
def options(league: Annotated[str, Query(pattern=r"^((db|nba):[0-9]{1,10})?$")] = ""):
    available = providers()
    items = []
    status = ""
    for key, source in available.items():
        if league and not league.startswith(key + ":"):
            continue
        try:
            items.extend(source.options(league.partition(":")[2]))
        except (Unavailable, ValueError, KeyError, TypeError):
            status = "League or season unavailable"
    return {
        "items": items,
        "status": status
        or ("" if items else "No provider coverage. Check sports credentials."),
    }


@router.post("/feed")
def feed(picks: Picks, response: Response):
    response.headers["Cache-Control"] = "private, no-store"
    now = int(time.time())
    available = providers()
    groups = defaultdict(list)
    for selected in picks.teams:
        f = selected.split("|")
        key = f[0]
        if identity(f) == identity(OKC.split("|")) and "nba" in available:
            key = "nba"
        groups[key, "1" if key == "nba" else f[2]].append(f)
    events = {}
    seasons = {}
    retry = 86400
    status = ""
    queue = list(groups.items())
    for (key, _), teams in queue:
        if key not in available:
            status = "Sports provider not configured"
            continue
        source = available[key]
        try:
            games = source.games(teams, now, picks)
            seasons.update(source.seasons)
            for g in games:
                events.setdefault(g["id"], g)
                delta = g["start"] - now
                if (
                    g["state"] in ("scheduled", "unknown", "live", "break")
                    and delta >= -21600
                ):
                    if delta > 0:
                        retry = min(retry, max(30, delta))
                    elif source.cache.remaining <= 5:
                        retry = min(retry, max(1800, 10800 + delta))
                    elif source.cache.source != "dev":
                        retry = min(
                            retry,
                            interval(
                                source.cache.remaining,
                                max(900, 10800 + delta),
                                minimum=30 if key == "nba" else 120,
                            ),
                        )
            retry = min(retry, source.cache.retry)
            status = source.cache.warning or status
        except Unavailable as exc:
            # Keep a separately licensed schedule available if the optional NBA upgrade fails.
            original = [f for f in teams if f[0] == "db"]
            if key == "nba" and "db" in available and original:
                queue.append((("db", "4387"), original))
            status = str(exc)
            retry = min(retry, exc.retry)
        except (KeyError, ValueError, TypeError):
            status = "Sports data unavailable"
            retry = min(retry, 900)
    # Keep just enough history and forward context for the selected game's neighbours.
    by_team = defaultdict(list)
    for g in sorted(events.values(), key=lambda g: g["start"]):
        for team in g["teams"]:
            by_team[team].append(g)
    ordered = []
    for games in by_team.values():
        before = [g for g in games if g["start"] < now - 86400]
        period = [g for g in games if now - 86400 <= g["start"] <= now + 30 * 86400]
        after = [g for g in games if g["start"] > now + 30 * 86400]
        ordered.extend(before[-1:] + period + after[:2])
    ordered = sorted({g["id"]: g for g in ordered}.values(), key=lambda g: g["start"])
    return {"events": ordered, "seasons": seasons, "retry": retry, "status": status}
