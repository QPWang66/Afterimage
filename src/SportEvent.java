package ca.qp.afterimage;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** All visible game copy passes through this spoiler boundary, including Spotlight. */
final class SportEvent {
  /** One request generation per visible session and selection. */
  static final class Poll {
    private int generation;
    private boolean active;
    private long next;

    boolean visible(boolean show) {
      if (show == active) return false;
      generation++;
      active = show;
      return true;
    }

    void reset() {
      generation++;
      next = 0;
    }

    long delay(long now) {
      return active ? Math.max(0, next - now) : -1;
    }

    int begin() {
      return ++generation;
    }

    boolean accepts(int token) {
      return active && token == generation;
    }

    void schedule(long now, int seconds) {
      next = now + Math.max(30, seconds);
    }
  }

  private static final ZoneId EAST = ZoneId.of("America/Toronto");
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("EEE, MMM d  ·  h:mm a", Locale.US).withZone(EAST);
  final String id, league, title;
  String awayCode = "", homeCode = "";
  final Set<String> teams;
  final boolean participant;
  final long start, updated;
  private final long ended, expires;
  private final String state, result, stats;

  SportEvent(
      String id,
      String league,
      String team,
      String title,
      long start,
      long updated,
      long ended,
      long expires,
      String state,
      String result,
      String stats,
      String... associations) {
    this.id = id;
    this.league = league;
    Set<String> followed = new HashSet<>(Arrays.asList(associations));
    followed.add(team);
    teams = Collections.unmodifiableSet(followed);
    boolean individual = false;
    for (String key : followed) {
      String code = key.substring(key.lastIndexOf('|') + 1);
      if (code.startsWith("p") || code.startsWith("t")) individual = true;
    }
    participant = individual;
    this.title = title;
    this.start = start;
    this.updated = updated;
    this.ended = ended;
    this.expires = expires;
    this.state = state;
    this.result = result;
    this.stats = stats;
  }

  static String identity(String follow) {
    String[] f = follow.split("\\|", -1);
    return f[0] + "|" + f[1] + "|" + f[2] + "|" + f[4];
  }

  boolean related(SportEvent other) {
    return !id.equals(other.id) && !Collections.disjoint(teams, other.teams);
  }

  String date() {
    return DATE.format(Instant.ofEpochSecond(start));
  }

  boolean today(long now) {
    // A Toronto civil day lasts at most 25 hours, including the autumn clock change.
    if (start < now - 90000 || start > now + 90000) return false;
    return Instant.ofEpochSecond(start)
        .atZone(EAST)
        .toLocalDate()
        .equals(Instant.ofEpochSecond(now).atZone(EAST).toLocalDate());
  }

  static final Comparator<SportEvent> CHRONOLOGICAL =
      Comparator.comparingLong((SportEvent game) -> game.start).thenComparing(game -> game.id);

  static int anchor(List<SportEvent> games, long now) {
    for (int i = 0; i < games.size(); i++) {
      SportEvent g = games.get(i);
      if (g.start >= now && (g.state.equals("scheduled") || g.state.equals("unknown"))) return i;
    }
    for (int i = games.size() - 1; i >= 0; i--)
      if (games.get(i).live() || games.get(i).start <= now) return i;
    return games.isEmpty() ? -1 : 0;
  }

  String scheduleLabel(long now, boolean hide) {
    if (start > now && (hide || state.equals("scheduled"))) return "";
    if (hide) return "Scores hidden";
    if (state.equals("scheduled")) return "Awaiting update";
    if (delayed(now)) return "Delayed";
    if (state.equals("unknown")) return "Unavailable";
    return Character.toUpperCase(state.charAt(0))
        + state.substring(1)
        + (result.isEmpty() ? "" : "    " + result);
  }

  boolean live() {
    return state.equals("live") || state.equals("break");
  }

  boolean delayed(long now) {
    return live() && now >= expires;
  }

  int priority(long now, boolean hide) {
    if (hide) return today(now) ? 1 : 3;
    if (live() && !delayed(now)) return 0;
    if (state.equals("scheduled") && start >= now && today(now)) return 1;
    if (state.equals("final") && ended > 0 && ended <= now && now - ended <= 7200) return 2;
    return 3;
  }

  String info(long now, boolean hide) {
    if (hide) return date() + "  ·  Scores hidden";
    if (delayed(now)) return "Delayed  ·  " + date();
    if (state.equals("scheduled")) {
      long minutes = (start - now + 59) / 60;
      if (start <= now) return "Awaiting update  ·  " + date();
      return minutes <= 360
          ? "Starts in "
              + (minutes >= 60 ? minutes / 60 + "h " : "")
              + minutes % 60
              + "m  ·  "
              + date()
          : date();
    }
    if (state.equals("unknown")) return "Status unavailable  ·  " + date();
    return Character.toUpperCase(state.charAt(0))
        + state.substring(1)
        + (result.isEmpty() ? "" : "  ·  " + result);
  }

  String stats(boolean hide) {
    return hide ? "" : stats;
  }
}
