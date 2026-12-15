package ca.qp.afterimage;

import java.util.*;
import org.json.*;

public final class BallFeedTest {
  public static void main(String[] args) throws Exception {
    JSONObject game =
        new JSONObject(
            "{id:'42',start:'2026-12-16T23:00Z',state:'pre',detail:'Preview',away:{abbr:'AAA',name:'Guests',score:0},home:{abbr:'OKC',name:'Thunder',score:0,record:'12-11'}}");
    String path = "slate?league=nba&date=20261216";
    long now = java.time.Instant.parse("2026-12-16T19:00:00Z").getEpochSecond();
    JSONObject slate = new JSONObject("{league:'nba',date:'20261216',games:[]}");
    assert !BallFeed.valid(path, slate, now);
    slate.put("generated_at", "2026-12-16T19:00Z").getJSONArray("games").put(game);
    assert BallFeed.valid(path, slate, now);
    assert !BallFeed.valid(path, slate.put("league", "nhl"), now);
    assert !BallFeed.valid(path, slate.put("league", "nba").put("date", "20261215"), now);
    assert !BallFeed.valid(path, slate.put("date", "20261216").put("generated_at", "bad"), now);
    assert !BallFeed.valid(path, slate.put("generated_at", "2026-12-16T19:05Z"), now);
    assert !BallFeed.valid(path, slate.put("generated_at", "2026-12-16T19:00Z").put("games", JSONObject.NULL), now);
    assert !BallFeed.valid(path, slate.put("games", new JSONArray("[{}]")), now);
    Map<String, String> team = Collections.singletonMap("OKC", "db|Basketball|4387|134887");
    JSONObject event = BallFeed.event(game, "nba", "NBA", team, 100, false);
    assert event.getString("state").equals("scheduled") && event.getString("result").isEmpty();
    assert event.getString("homeCode").equals("OKC") && event.getString("awayCode").equals("AAA");
    game.put("state", "in").put("detail", "8:20 - 3rd");
    game.getJSONObject("home").put("score", 51);
    assert BallFeed.event(game, "nba", "NBA", team, 100, false).getString("result").contains("51");
    assert BallFeed.event(game, "nba", "NBA", team, 100, true).getLong("expires") == 0;
    assert BallFeed.event(game, "nba", "NBA", Collections.emptyMap(), 100, false) == null;
    JSONObject schedule =
        new JSONObject(
            "{team:{abbreviation:'OKC'},events:[{id:'42',date:'2027-04-01T23:00Z',competitions:[{status:{type:{state:'post'}},competitors:[{homeAway:'home',team:{abbreviation:'OKC',shortDisplayName:'Thunder'},score:{displayValue:'110'}},{homeAway:'away',team:{abbreviation:'AAA',shortDisplayName:'Guests'},score:{displayValue:'98'}}]}]}]}");
    JSONObject fixture = SeasonFeed.fixtures(schedule, "OKC").getJSONObject(0);
    JSONObject finalGame = BallFeed.event(fixture, "nba", "NBA", team, 100, true);
    assert finalGame.getString("title").equals("Guests at Thunder");
    assert finalGame.getString("result").equals("98 – 110");
    assert finalGame.getString("id").equals(event.getString("id"));
    JSONArray players =
        new JSONArray(
            "[{abbr:'OKC',columns:['AST','PTS','REB'],athletes:[{name:'Test"
                + " Player',stats:['5','27','2']},{name:'Other',dnp:true}]}]");
    assert BallFeed.stats(players, team, "Test Player,Other")
        .equals("Test Player  5 AST  27 PTS  2 REB");
    assert BallFeed.stats(players, Collections.emptyMap(), "Test Player").isEmpty();
  }
}
