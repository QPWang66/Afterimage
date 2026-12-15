package ca.qp.afterimage;

public class SportEventTest {
  static SportEvent game(String status) {
    return new SportEvent(
        "1",
        "NBA",
        "Thunder",
        "Visitors at Home",
        100000,
        100010,
        100020,
        100040,
        status,
        "99 – 88",
        "Player 42");
  }

  private static SportEvent fixture(String id, long start, String state) {
    return new SportEvent(id, "NBA", "Home", id, start, 1, 0, 100, state, "", "");
  }

  public static void main(String[] args) {
    SportEvent past = fixture("past", 10, "final");
    SportEvent soon = fixture("soon", 50, "scheduled");
    SportEvent later = fixture("later", 70, "scheduled");
    java.util.List<SportEvent> games = java.util.Arrays.asList(later, past, soon);
    games.sort(SportEvent.CHRONOLOGICAL);
    assert games.get(0) == past && games.get(1) == soon && games.get(2) == later;
    assert SportEvent.anchor(games, 30) == 1;
    assert SportEvent.anchor(games, 80) == 2;
    assert SportEvent.anchor(java.util.Collections.emptyList(), 30) == -1;
    assert SportEvent.anchor(java.util.Arrays.asList(past, fixture("live", 20, "live"), soon), 30)
        == 2;
    SportEvent shared =
        new SportEvent(
            "2", "NBA", "Home", "Visitor at Home", 0, 0, 0, 0, "scheduled", "", "", "Thunder");
    assert !shared.participant;
    assert new SportEvent("3", "Race", "db|Motorsport|1|p123", "Race", 1, 1, 0, 0, "final", "", "")
        .participant;
    assert shared.related(game("live"));
    assert game("live").related(shared);
    assert !shared.related(shared);
    SportEvent.Poll poll = new SportEvent.Poll();
    assert poll.delay(1) == -1;
    assert poll.visible(true);
    int token = poll.begin();
    assert poll.accepts(token);
    poll.schedule(1, 155);
    assert poll.delay(5) == 151;
    assert poll.visible(false);
    assert !poll.accepts(token) && poll.delay(180) == -1;
    assert poll.visible(true);
    assert poll.delay(180) == 0 && !poll.accepts(token);
    int second = poll.begin();
    poll.reset();
    assert !poll.accepts(second);
    for (String state :
        new String[] {"live", "break", "final", "postponed", "cancelled", "scheduled", "unknown"}) {
      SportEvent g = game(state);
      assert g.info(100030, true).equals(game("scheduled").info(100030, true));
      assert g.stats(true).isEmpty();
      assert g.priority(100030, true) == 1;
    }
    assert game("live").info(100030, false).contains("99");
    assert game("live").info(100040, false).startsWith("Delayed");
    assert game("scheduled").info(100030, false).startsWith("Awaiting");
    assert game("scheduled").info(99900, false).startsWith("Starts in 2m");
    assert game("postponed").priority(100030, false) == 3;
    assert game("final").priority(100030, false) == 2;
    assert game("final").priority(107221, false) == 3;
    assert SportEvent.identity("db|Hockey|1|2026|3")
        .equals(SportEvent.identity("db|Hockey|1|2027|3"));
    assert !SportEvent.identity("db|Basketball|1|2026|3")
        .equals(SportEvent.identity("db|Hockey|1|2026|3"));
  }
}
