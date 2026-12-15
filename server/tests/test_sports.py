import json
import time
from contextlib import closing
from datetime import UTC, datetime

import httpx
import pytest
from fastapi.testclient import TestClient

from server import sports as s
from server import sports_cache as sc
from server.main import app

client = TestClient(app)


@pytest.fixture(autouse=True)
def isolated(monkeypatch, tmp_path):
    monkeypatch.setenv("SPORTS_CACHE_DB", str(tmp_path / "cache.db"))
    for key in ("SPORTSDB_DEVELOPMENT", "SPORTSDB_KEY", "API_SPORTS_KEY"):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setattr(sc, "fetch", lambda *a: pytest.fail("Unexpected API call"))


def test_interval():
    assert sc.interval(75) >= 144
    assert sc.interval(75, cost=2) >= 288
    assert sc.interval(1000) == 30
    assert sc.interval(5) == 86400
    assert sc.retry_at("Wed, 21 Oct 2015 07:28:00 GMT", 100) == 1445412480


def test_offline_and_quota(monkeypatch):
    clock = [1000]
    monkeypatch.setattr(sc.time, "time", lambda: clock[0])
    calls = []

    def fetch(*args):
        calls.append(args)
        if len(calls) == 1:
            return 200, {}, b'{"games":[1]}'
        if len(calls) == 2:
            return 429, {"retry-after": "150"}, b""
        raise httpx.ConnectTimeout("offline")

    monkeypatch.setattr(sc, "fetch", fetch)

    def cache():
        return sc.Cache("nba", "test/", {}, 100)

    assert cache().get("games", ttl=30) == ({"games": [1]}, 1000)
    clock[0] += 32
    other = cache()
    assert other.get("games", ttl=30)[1] == 1000
    assert other.retry == 150 and other.warning.startswith("Cached")
    with pytest.raises(sc.Unavailable, match="cooling"):
        cache().get("players")
    assert len(calls) == 2
    clock[0] += 160
    with pytest.raises(sc.Unavailable, match="unavailable"):
        cache().get("players")
    assert len(calls) == 3


def test_fetch_runs_without_the_cache_lock(monkeypatch):
    import threading

    def fetch(*args):
        free = []

        def probe():
            free.append(sc._LOCK.acquire(timeout=1))
            if free[0]:
                sc._LOCK.release()

        t = threading.Thread(target=probe)
        t.start()
        t.join()
        assert free == [True]
        return 200, {}, b'{"games":[]}'

    monkeypatch.setattr(sc, "fetch", fetch)
    assert sc.Cache("nba", "test/", {}, 100).get("games")[0] == {"games": []}


def test_provider_reset(monkeypatch):
    clock = [10000]
    monkeypatch.setattr(sc.time, "time", lambda: clock[0])
    monkeypatch.setattr(
        sc,
        "fetch",
        lambda *a: (
            200,
            {
                "x-ratelimit-requests-remaining": "0",
                "x-ratelimit-requests-reset": "10120",
            },
            b"{}",
        ),
    )
    cache = sc.Cache("nba", "test/", {}, 100)
    cache.get("before")
    with pytest.raises(sc.Unavailable) as exc:
        cache.get("after")
    assert exc.value.retry == 120
    clock[0] += 121
    assert cache.get("after")[1] == 10121


def test_no_config():
    r = client.post("/sports/feed", json={"teams": [s.OKC]})
    assert r.status_code == 200 and not r.json()["events"]
    assert r.headers["cache-control"] == "private, no-store"
    assert "not configured" in r.json()["status"]
    assert client.get("/sports/options?league=db:../123").status_code == 422
    assert (
        client.post(
            "/sports/feed", json={"teams": ["db|Basketball|1|2026|../../1|Team|NBA"]}
        ).status_code
        == 422
    )


def test_two_teams_and_postponement(monkeypatch):
    monkeypatch.setenv("SPORTSDB_KEY", "test-key")
    now = datetime.now(UTC).isoformat()
    calls = []

    def fetch(url, params, headers):
        calls.append(url)
        assert headers == {"X-API-KEY": "test-key"} and "test-key" not in url
        if "lookup/league" in url:
            data = {
                "lookup": [
                    {
                        "strLeague": "Friendly",
                        "strSport": "Basketball",
                        "strCurrentSeason": "2028-2029",
                    }
                ]
            }
        elif "list/teams" in url:
            data = {
                "list": [
                    {"strTeam": "North", "idTeam": "1"},
                    {"strTeam": "South", "idTeam": "2"},
                ]
            }
        elif "schedule/next" in url:
            data = {
                "schedule": [
                    {
                        "idEvent": 10,
                        "idHomeTeam": 1,
                        "idAwayTeam": 2,
                        "strHomeTeam": "North",
                        "strAwayTeam": "South",
                        "strTimestamp": now,
                        "strStatus": "PST",
                    },
                    {
                        "idEvent": 11,
                        "idHomeTeam": 1,
                        "idAwayTeam": 2,
                        "strHomeTeam": "North",
                        "strAwayTeam": "South",
                        "strTimestamp": now,
                        "strStatus": "NS",
                    },
                ]
            }
        elif "livescore" in url:
            data = {
                "livescore": [
                    {
                        "idEvent": "11",
                        "intHomeScore": "20",
                        "intAwayScore": "18",
                        "strStatus": "Q1",
                        "strProgress": "2:00",
                    }
                ]
            }
        else:
            data = {"schedule": []}
        return 200, {}, json.dumps(data).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    items = client.get("/sports/options?league=db:10").json()["items"]
    assert len(items) == 2
    for _ in range(2):
        r = client.post("/sports/feed", json={"teams": items})
        assert r.status_code == 200
        body = r.json()
        assert body["seasons"]["db:10"] == "2028-2029"
        assert [x["state"] for x in body["events"]] == ["postponed", "live"]
        assert body["events"][1]["result"] == "18 – 20  ·  Q1  ·  2:00"
        assert body["retry"] == 120
    assert sum("livescore" in url for url in calls) == 1
    assert not client.post(
        "/sports/feed", json={"teams": items, "playoffs": True}
    ).json()["events"]


def test_nba_autorenew_and_stats(monkeypatch):
    monkeypatch.setenv("API_SPORTS_KEY", "test")
    now = int(time.time())

    def fetch(url, params, headers):
        assert headers == {"x-apisports-key": "test"}
        if url.endswith("seasons"):
            rows = list(range(2015, 2100))
        elif url.endswith("teams"):
            rows = [{"code": "OKC", "id": 13}]
        elif url.endswith("games"):
            rows = [
                {
                    "id": i,
                    "stage": 4,
                    "teams": {
                        "home": {"id": 13, "name": "Home"},
                        "visitors": {"id": 22, "name": "Away"},
                    },
                    "date": {
                        "start": datetime.fromtimestamp(now - ago, UTC).isoformat(),
                        "end": datetime.fromtimestamp(now - 100, UTC).isoformat()
                        if i == 1
                        else None,
                    },
                    "status": {
                        "long": "Finished" if i == 1 else "In Play",
                        "clock": "00:15",
                    },
                    "periods": {"current": 2},
                    "scores": {"visitors": {"points": 8}, "home": {"points": 15}},
                }
                for i, ago in [(1, 12000), (2, 50)]
            ]
        elif url.endswith("standings"):
            rows = [
                {
                    "team": {"id": 13, "name": "Home"},
                    "win": {"total": 4},
                    "loss": {"total": 2},
                    "conference": {"rank": 3},
                }
            ]
        else:
            rows = [
                {
                    "team": {"id": 13},
                    "player": {"firstname": "Test", "lastname": "Player"},
                    "points": 15,
                },
                {
                    "team": {"id": 22},
                    "player": {"firstname": "Other", "lastname": "Player"},
                    "points": 55,
                },
            ]
        return 200, {}, json.dumps({"response": rows}).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    body = client.post(
        "/sports/feed", json={"teams": [s.OKC], "players": "Test Player"}
    ).json()
    assert 100 <= body["retry"] <= 160
    previous, current = body["events"]
    assert (
        "Test Player" in previous["stats"] and "Other Player" not in previous["stats"]
    )
    assert "Conference #3" in previous["stats"]
    assert current["state"] == "live" and "Q2" in current["result"]
    assert previous["ended"] == now - 100
    games = client.post(
        "/sports/feed", json={"teams": [s.OKC, "nba|Basketball|1|2026|22|Away|NBA"]}
    ).json()["events"]
    assert len(games) == 2 and len(games[0]["teams"]) == 2
    assert "Other Player" in games[0]["stats"] and "Test Player" in games[0]["stats"]


def test_nba_code_overrides_text():
    for i, expected in enumerate(
        ["scheduled", "live", "final", "postponed", "unknown", "cancelled"], 1
    ):
        assert s.nba_state({"short": i, "long": "In Play"}) == expected


def test_sportsdb_development(monkeypatch):
    monkeypatch.setenv("SPORTSDB_DEVELOPMENT", "1")

    def fetch(url, params, headers):
        assert not headers
        if url.endswith("lookupleague.php"):
            data = {
                "leagues": [
                    {
                        "strSport": "Basketball",
                        "strLeague": "NBA",
                        "strCurrentSeason": "2026-2027",
                    }
                ]
            }
        elif url.endswith("eventsnext.php"):
            data = {
                "events": [
                    {
                        "idEvent": "1",
                        "idLeague": "4387",
                        "idHomeTeam": "134887",
                        "strHomeTeam": "North",
                        "strAwayTeam": "South",
                        "strTimestamp": datetime.now(UTC).isoformat(),
                        "strStatus": "NS",
                        "intHomeScore": "0",
                        "intAwayScore": "0",
                    }
                ]
            }
        else:
            data = {"results": None}
        return 200, {}, json.dumps(data).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    game = client.post("/sports/feed", json={"teams": [s.OKC]}).json()["events"][0]
    assert game["result"] == "" and game["state"] == "scheduled"


def test_competition_results(monkeypatch):
    monkeypatch.setenv("SPORTSDB_KEY", "test")

    def fetch(url, params, headers):
        if "lookup/league" in url:
            data = {
                "lookup": [
                    {
                        "strSport": "Motorsport",
                        "strLeague": "Road League",
                        "strCurrentSeason": "2026",
                    }
                ]
            }
        elif "event_results" in url:
            data = {"lookup": [{"strPlayer": "Pilot", "intPosition": "1"}]}
        else:
            data = {
                "schedule": [
                    {
                        "idEvent": "72",
                        "strTimestamp": datetime.now(UTC).isoformat(),
                        "strStatus": "FT",
                        "strEvent": "Pilot wins",
                    }
                ]
            }
        return 200, {}, json.dumps(data).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    items = client.get("/sports/options?league=db:6").json()["items"]
    g = client.post("/sports/feed", json={"teams": items}).json()["events"][0]
    assert "#1" in g["stats"] and "Pilot" in g["stats"] and "Pilot" not in g["title"]


@pytest.mark.parametrize("source", ["nba", "db"])
def test_confirmed_result_survives_schedule(monkeypatch, source):
    clock = [int(time.time())]
    start = datetime.fromtimestamp(clock[0] - 3600, UTC).isoformat()
    monkeypatch.setattr(sc.time, "time", lambda: clock[0])
    monkeypatch.setenv("API_SPORTS_KEY" if source == "nba" else "SPORTSDB_KEY", "test")
    teams = [f"{source}|Basketball|1|2026|{i}|Team {i}|League" for i in (1, 2)]

    def fetch(url, params, headers):
        if source == "nba":
            rows = []
            if url.endswith("seasons"):
                rows = list(range(2015, 2100))
            elif url.endswith("games"):
                rows = [
                    {
                        "id": 13,
                        "date": {"start": start},
                        "teams": {
                            "home": {"id": 1, "name": "East"},
                            "visitors": {"id": 2, "name": "West"},
                        },
                        "status": {"short": 3 if "date" in params else 1},
                        "scores": {"home": {"points": 10}, "visitors": {"points": 9}},
                    }
                ]
            body = {"response": rows}
        elif "lookup/league" in url:
            body = {
                "lookup": [
                    {
                        "strSport": "Basketball",
                        "strLeague": "League",
                        "strCurrentSeason": "2026",
                    }
                ]
            }
        elif "livescore" in url:
            body = {
                "livescore": [
                    {
                        "idEvent": 13,
                        "strStatus": "FT",
                        "intHomeScore": 10,
                        "intAwayScore": 9,
                    }
                ]
            }
        else:
            body = {
                "schedule": [
                    {
                        "idEvent": 13,
                        "strTimestamp": start,
                        "strStatus": "NS",
                        "idHomeTeam": 1,
                        "idAwayTeam": 2,
                        "strHomeTeam": "East",
                        "strAwayTeam": "West",
                    }
                ]
            }
        return 200, {}, json.dumps(body).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    for offset in (0, 7 * 3600):
        clock[0] += offset
        events = client.post("/sports/feed", json={"teams": teams}).json()["events"]
        assert len(events) == 1
        assert events[0]["state"] == "final" and events[0]["result"] == "9 – 10"
    assert events[0]["teams"] == [s.identity(t.split("|")) for t in teams]
    single = client.post("/sports/feed", json={"teams": teams[1:]}).json()["events"][0]
    assert single["teams"] == [s.identity(teams[1].split("|"))]


def test_one_reserve_confirmation(monkeypatch):
    clock = [1234]
    monkeypatch.setattr(sc.time, "time", lambda: clock[0])
    calls = []

    def fetch(*a):
        calls.append(a)
        return 200, {}, b"{}"

    monkeypatch.setattr(sc, "fetch", fetch)

    def cache():
        return sc.Cache("nba", "test/", {}, 5)

    with pytest.raises(sc.Unavailable):
        cache().get("games", {"date": "1"}, live=True)
    for _ in range(4):
        cache().get("games", {"date": "1"}, live=True, confirm=True, ttl=60)
        clock[0] += 1900
    assert len(calls) == 1
    cache().get("seasons")
    assert len(calls) == 2


def test_participant_follow_requires_provider_membership(monkeypatch):
    monkeypatch.setenv("SPORTSDB_KEY", "test")
    now = int(time.time())

    def fetch(url, params, headers):
        if "lookup/league" in url:
            data = {
                "lookup": [
                    {
                        "strSport": "Motorsport",
                        "strLeague": "Road",
                        "strCurrentSeason": "2026",
                    }
                ]
            }
        elif "schedule/" in url:
            data = {
                "schedule": [
                    {
                        "idEvent": str(i),
                        "strTimestamp": datetime.fromtimestamp(
                            now + delta, UTC
                        ).isoformat(),
                        "strStatus": "FT" if delta < 0 else "NS",
                    }
                    for i, delta in [(1, -18000), (2, 86400), (3, 172800)]
                ]
            }
        elif "event_results" in url:
            # Public lookup_event_results schema. An athlete and team can share numeric IDs.
            data = {
                "lookup": [
                    {
                        "idEvent": "1",
                        "idPlayer": "42",
                        "idTeam": "42",
                        "strPlayer": "Pilot",
                        "intPosition": "2",
                    }
                ]
            }
        elif "list/teams" in url:
            data = {"list": [{"idTeam": "42", "strTeam": "Team South"}]}
        elif "event_lineup/2" in url:
            data = {
                "lookup": [
                    {
                        "idEvent": "2",
                        "idPlayer": "42",
                        "idTeam": "8",
                        "strPlayer": "Pilot",
                    }
                ]
            }
        else:
            data = {"lookup": []}
        return 200, {}, json.dumps(data).encode()

    monkeypatch.setattr(sc, "fetch", fetch)
    items = client.get("/sports/options?league=db:6").json()["items"]
    pilot = next(x for x in items if "|p42|Pilot|" in x)
    team = next(x for x in items if "|t42|Team South|" in x)

    def interest(picks):
        return client.post("/sports/feed", json={"teams": picks}).json()["events"]

    assert [g["id"] for g in interest([pilot])] == ["db:1", "db:2"]
    assert [g["id"] for g in interest([team])] == ["db:1"]
    both = interest([pilot, team])
    assert len(both) == 2 and len(both[0]["teams"]) == 2 and "#2" in both[0]["stats"]


def test_service_routes():
    assert client.get("/health").json() == {"ok": True}
    assert client.get("/sports/options").status_code == 200
    assert client.get("/v1/agenda").status_code == 404
    assert client.post("/v1/pairings").status_code == 404


def test_concurrent_miss_and_minute_rollover(monkeypatch):
    import threading
    from concurrent.futures import ThreadPoolExecutor

    clock = [119]
    monkeypatch.setattr(sc.time, "time", lambda: clock[0])
    started, release = threading.Event(), threading.Event()
    calls = []

    def fetch(url, *args):
        calls.append(url)
        if len(calls) == 1:
            started.set()
            assert release.wait(3)
        return 200, {}, b'{"score":2}'

    monkeypatch.setattr(sc, "fetch", fetch)
    cache = sc.Cache("nba", "test/", {}, 100)
    with ThreadPoolExecutor(3) as pool:
        first = pool.submit(cache.get, "games")
        assert started.wait(2)
        clock[0] = 120
        try:
            second = pool.submit(cache.get, "games")
            pool.submit(cache.get, "other").result(timeout=2)
        finally:
            release.set()
        assert second.result() == first.result()
    assert calls.count("test/games") == 1
    with closing(sc._connect()) as db:
        assert db.execute("SELECT minute,used FROM budget").fetchone() == (2, 1)
