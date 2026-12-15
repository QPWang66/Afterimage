package ca.qp.afterimage;

import android.content.SharedPreferences;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

/** Public slates, never a play-by-play archive. Only the current selection reaches the view. */
final class BallFeed {
  private static final String HOST = "https://ballexclusives.com";
  private static final String ROOT = "/wp-json/btl-data/v1/";
  private static final ZoneId EAST = ZoneId.of("America/New_York");
  private final SharedPreferences cache;
  private final File dir;
  private int remaining;
  private boolean limited, offline, partial;
  private long now;
  private LocalDate today;

  BallFeed(Home h) {
    dir = new File(h.getCacheDir(), "slates");
    cache = h.getSharedPreferences("slates", 0);
  }

  private void begin() {
    now = System.currentTimeMillis() / 1000;
    today = Instant.ofEpochSecond(now).atZone(EAST).toLocalDate();
    remaining = 5;
    limited = cache.getLong("retry", 0) > now;
    offline = partial = false;
    dir.mkdirs();
    File[] files = dir.listFiles();
    if (files != null)
      for (File file : files) {
        // Daily slates expire after two days; season schedules stay readable offline for a month.
        boolean daily = file.getName().startsWith("slate?") || file.getName().startsWith("game?");
        if (file.lastModified() / 1000 < now - (daily ? 172800 : 30 * 86400L)) file.delete();
      }
  }

  // Check the requested resource before replacing its last usable offline copy.
  static boolean valid(String path, JSONObject data, long now) {
    try {
      if (path.equals("leagues")) {
        JSONArray leagues = data.getJSONArray("leagues");
        for (int i = 0; i < leagues.length(); i++) {
          JSONObject row = leagues.getJSONObject(i);
          if (row.optString("sport").isEmpty() || row.optString("league").isEmpty()
              || row.optString("name").isEmpty()) return false;
        }
        return true;
      }
      if (path.startsWith("game?")) {
        if (!path.equals("game?league=nba&event=" + data.getString("event"))) return false;
        JSONArray players = data.getJSONObject("box_score").optJSONArray("players");
        if (players != null) {
          for (int i = 0; i < players.length(); i++) {
            JSONObject team = players.getJSONObject(i);
            team.getJSONArray("columns");
            JSONArray athletes = team.getJSONArray("athletes");
            for (int j = 0; j < athletes.length(); j++) athletes.getJSONObject(j);
          }
        }
        return true;
      }
      String date = data.getString("date");
      if (!path.equals("slate?league=" + data.getString("league") + "&date=" + date)) return false;
      long stamp = OffsetDateTime.parse(data.getString("generated_at")).toEpochSecond();
      boolean past = LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE)
          .isBefore(Instant.ofEpochSecond(now).atZone(EAST).toLocalDate());
      if (stamp > now + 60 || stamp < now - (past ? 8 * 86400L : 172800L)) return false;
      JSONArray games = data.getJSONArray("games");
      for (int i = 0; i < games.length(); i++) {
        JSONObject game = games.getJSONObject(i);
        OffsetDateTime.parse(game.getString("start"));
        if (!game.optString("id").matches("[0-9]+")) return false;
        for (String side : new String[] {"home", "away"}) {
          JSONObject team = game.getJSONObject(side);
          if (team.optString("abbr").isEmpty() || team.optString("name").isEmpty()) return false;
        }
      }
      return true;
    } catch (JSONException | DateTimeException invalid) {
      return false;
    }
  }

  private JSONObject read(String path, long ttl) throws Exception {
    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
    File file = new File(dir, path);
    long age = now - file.lastModified() / 1000;
    if (file.isFile() && file.length() == 0 && age >= 0 && age < 1800) return null;
    if (age < 0 || age >= ttl) {
      if (!limited && !offline && remaining > 0) {
        remaining--;
        try {
          JSONObject data = DashboardNet.json(HOST, ROOT + path);
          if (!valid(path, data, now)) throw new JSONException("Invalid sports response");
          File tmp = new File(dir, "download.tmp");
          Files.write(tmp.toPath(), data.toString().getBytes("UTF-8"));
          Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
          return data;
        } catch (DashboardNet.Failure e) {
          if (e.status == 404 && !file.isFile()) file.createNewFile();
          if (e.status == 429) {
            limited = true;
            cache.edit().putLong("retry", now + e.retry).apply();
          }
        } catch (IOException e) {
          offline = true;
        } catch (JSONException e) {
          // A garbled 200 counts as a failed fetch: fall back to the cached copy below.
        }
      }
      partial = true;
    }
    if (!file.isFile() || file.length() == 0 || age < 0 || age > 172800) return null;
    try {
      JSONObject data = new JSONObject(new String(Files.readAllBytes(file.toPath()), "UTF-8"));
      if (valid(path, data, now)) return data;
    } catch (JSONException corrupt) {
      // A bad legacy cache must not abort the other leagues.
    }
    partial = true;
    file.delete();
    return null;
  }

  private JSONObject slate(String league, int offset) throws Exception {
    if (!league.matches("[a-z-]{2,32}")) throw new IOException();
    String path =
        "slate?league="
            + league
            + "&date="
            + today.plusDays(offset).format(DateTimeFormatter.BASIC_ISO_DATE);
    long midnight = today.atStartOfDay(EAST).toEpochSecond();
    // Invalidate a pre-game slate when its local date arrives. Late games can span midnight.
    long ttl =
        offset > 0
            ? 86400
            : offset == -1 && now - midnight < 14400
                ? 30
                : offset < 0 ? 1800 : Math.min(30, now - midnight);
    return read(path, ttl);
  }

  JSONObject options(String selection) throws Exception {
    begin();
    JSONObject catalog = read("leagues", 86400);
    JSONArray leagues = catalog == null ? new JSONArray() : catalog.getJSONArray("leagues");
    if (leagues.length() == 0) {
      for (String item :
          new String[] {
            "basketball:nba", "basketball:wnba", "football:nfl", "hockey:nhl", "baseball:mlb"
          }) {
        String[] parts = item.split(":");
        leagues.put(
            new JSONObject()
                .put("sport", parts[0])
                .put("league", parts[1])
                .put("name", parts[1].toUpperCase(Locale.US)));
      }
    }
    JSONArray items = new JSONArray();
    for (int i = 0; i < leagues.length(); i++) {
      JSONObject row = leagues.getJSONObject(i);
      String id = row.getString("league"),
          name = row.getString("name"),
          sport = row.getString("sport");
      String prefix =
          "be|"
              + Character.toUpperCase(sport.charAt(0))
              + sport.substring(1)
              + "|"
              + id
              + "|current|";
      if (selection.isEmpty()) {
        items.put(prefix + "|" + name + "|" + name);
        continue;
      }
      if (!selection.equals("be:" + id)) continue;
      Map<String, String> roster = SeasonFeed.roster(dir, id, now);
      if (!roster.isEmpty()) {
        List<String> options = new ArrayList<>();
        for (String code : roster.keySet())
          options.add(
              id.equals("nba") && code.equals("OKC")
                  ? Sports.OKC
                  : prefix + code + "|" + roster.get(code) + "|" + name);
        options.sort(
            Comparator.comparing(value -> value.split("[|]")[5], String.CASE_INSENSITIVE_ORDER));
        return new JSONObject().put("items", new JSONArray(options)).put("status", "ESPN");
      }
      Map<String, String> choices = new TreeMap<>();
      int sunday = 7 - today.getDayOfWeek().getValue();
      int[] offsets =
          id.equals("epl") || id.equals("nfl") || id.equals("ncaa-football")
              ? new int[] {sunday - 1, sunday, sunday - 8, sunday - 7, 0, -1, 1, 2, 3, 4, 5, 6, 7}
              : new int[] {0, 1, -1, 2, -2, 3, -3, 4, 5, 6, 7};
      Set<Integer> visited = new HashSet<>();
      for (int day : offsets) {
        if (!visited.add(day)) continue;
        JSONObject board = slate(id, day);
        if (board == null) continue;
        JSONArray games = board.getJSONArray("games");
        for (int j = 0; j < games.length(); j++)
          for (String side : new String[] {"away", "home"}) {
            JSONObject team = games.getJSONObject(j).getJSONObject(side);
            String code = team.optString("abbr"), label = team.optString("name");
            if (code.isEmpty() || label.isEmpty()) continue;
            choices.put(
                code,
                id.equals("nba") && code.equals("OKC")
                    ? Sports.OKC
                    : prefix + code + "|" + label + "|" + name);
          }
      }
      List<String> values = new ArrayList<>(choices.values());
      values.sort(
          Comparator.comparing(value -> value.split("[|]")[5], String.CASE_INSENSITIVE_ORDER));
      for (String value : values) items.put(value);
    }
    return new JSONObject()
        .put("items", items)
        .put(
            "status",
            limited
                ? "Rate limited"
                : offline
                    ? "Offline"
                    : items.length() == 0 ? "No recent fixtures" : "Choose a sport");
  }

  JSONObject games(List<String> follows, String players, boolean playoffs, int days)
      throws Exception {
    begin();
    Map<String, Map<String, String>> teams = new LinkedHashMap<>();
    Map<String, String> names = new HashMap<>();
    for (String pick : follows) {
      String[] f = pick.split("[|]");
      boolean okc = SportEvent.identity(pick).equals(SportEvent.identity(Sports.OKC));
      if (!okc && !f[0].equals("be")) continue;
      String league = okc ? "nba" : f[2];
      teams
          .computeIfAbsent(league, k -> new HashMap<>())
          .put(okc ? "OKC" : f[4], SportEvent.identity(pick));
      names.put(league, f[6]);
    }
    JSONArray events = new JSONArray();
    int retry = 1800;
    Set<String> ids = new HashSet<>();
    JSONObject last = null;
    boolean checkedBox = false;
    if (!playoffs)
      for (int offset :
          new int[] {
            0, 1, 2, -1, -2, 3, 4, -3, -4, 5, 6, 7, -5, -6, -7, 8, 9, 10, 11, 12, 13, 14
          }) {
        if (offset > (days == 0 ? 7 : days)) break;
        for (String league : teams.keySet()) {
          JSONObject data = slate(league, offset);
          if (data == null) continue;
          long stamp = OffsetDateTime.parse(data.getString("generated_at")).toEpochSecond();
          JSONArray list = data.getJSONArray("games");
          for (int i = 0; i < list.length(); i++) {
            JSONObject e =
                event(
                    list.getJSONObject(i),
                    league,
                    names.get(league),
                    teams.get(league),
                    stamp,
                    data.optBoolean("stale"));
            if (e == null || !ids.add(e.getString("id"))) continue;
            long start = e.getLong("start");
            String state = e.getString("state");
            if (state.equals("live") || state.equals("break")) retry = 30;
            if (state.equals("scheduled") && start > now)
              retry = (int) Math.min(retry, start - now);
            if (state.equals("scheduled") && start <= now && start > now - 14400)
              retry = Math.min(retry, 120);
            if (state.equals("final")
                && league.equals("nba")
                && (last == null || start > last.getLong("start"))) last = e;
            events.put(e);
          }
        }
        if (offset < 0 && !checkedBox && last != null && !players.trim().isEmpty()) {
          checkedBox = true;
          String id = last.getString("id").substring("be:nba:".length());
          JSONObject box = read("game?league=nba&event=" + id, 43200);
          if (box != null
              && id.equals(box.optString("event"))
              && box.optJSONObject("box_score") != null) {
            JSONArray lines = box.getJSONObject("box_score").optJSONArray("players");
            if (lines != null) {
              String result = stats(lines, teams.get("nba"), players);
              if (!result.isEmpty()) last.put("stats", last.getString("stats") + "\n" + result);
            }
          }
        }
      }
    if (!playoffs && days == 0 && SeasonFeed.append(dir, cache, now, teams, names, ids, events))
      partial = true;
    if (partial) retry = Math.min(retry, 90);
    retry = (int) Math.min(retry, today.plusDays(1).atStartOfDay(EAST).toEpochSecond() - now);
    if (limited)
      retry = (int) Math.max(60, Math.min(Integer.MAX_VALUE, cache.getLong("retry", 0) - now));
    String status =
        playoffs
            ? "Playoff labels require a service"
            : teams.isEmpty()
                ? "Choose a team from Ball Exclusives"
                : offline
                    ? "Offline"
                    : limited
                        ? "Rate limited"
                        : events.length() == 0 ? "No confirmed games yet" : "";
    return new JSONObject().put("events", events).put("retry", retry).put("status", status);
  }

  static JSONObject event(
      JSONObject game,
      String league,
      String label,
      Map<String, String> teams,
      long updated,
      boolean stale)
      throws JSONException {
    JSONObject a = game.getJSONObject("away"), b = game.getJSONObject("home");
    JSONArray picks = new JSONArray();
    List<String> records = new ArrayList<>();
    for (JSONObject side : new JSONObject[] {a, b}) {
      String code = side.optString("abbr");
      if (teams.containsKey(code)) picks.put(teams.get(code));
      if (!side.isNull("record") && !side.optString("record").isEmpty())
        records.add(code + "  " + side.optString("record"));
    }
    if (picks.length() == 0 || !game.optString("id").matches("[0-9]+")) return null;
    long start;
    try {
      start = OffsetDateTime.parse(game.getString("start")).toEpochSecond();
    } catch (DateTimeException bad) {
      return null;
    }
    String detail = game.optString("detail"), state = game.optString("state");
    String phase =
        detail.matches("(?i).*(postponed|ppd).*")
            ? "postponed"
            : detail.matches("(?i).*cancel.*")
                ? "cancelled"
                : state.equals("in")
                    ? (detail.matches("(?i).*(halftime|end of|break).*") ? "break" : "live")
                    : state.equals("post")
                        ? "final"
                        : state.equals("pre") ? "scheduled" : "unknown";
    String score = "";
    if (phase.equals("live") || phase.equals("break") || phase.equals("final")) {
      if (!a.isNull("score") && !b.isNull("score"))
        score = a.optString("score") + " – " + b.optString("score");
      if (!phase.equals("final") && !detail.isEmpty()) score += "  " + detail;
    }
    return new JSONObject()
        .put("id", "be:" + league + ":" + game.getString("id"))
        .put("league", label)
        .put("team", picks.getString(0))
        .put("teams", picks)
        .put("awayCode", a.optString("abbr"))
        .put("homeCode", b.optString("abbr"))
        .put("title", a.getString("name") + " at " + b.getString("name"))
        .put("state", phase)
        .put("start", start)
        .put("updated", updated)
        .put("expires", stale ? 0 : updated + 90)
        .put("result", score)
        .put("stats", String.join("     ", records));
  }

  static String stats(JSONArray rows, Map<String, String> teams, String players)
      throws JSONException {
    List<String> lines = new ArrayList<>();
    Set<String> wanted =
        new HashSet<>(Arrays.asList(players.trim().toLowerCase(Locale.ROOT).split("\\s*,\\s*")));
    for (int i = 0; i < rows.length(); i++) {
      JSONObject team = rows.getJSONObject(i);
      if (!teams.containsKey(team.optString("abbr"))) continue;
      JSONArray columns = team.getJSONArray("columns"), roster = team.getJSONArray("athletes");
      for (int j = 0; j < roster.length(); j++) {
        JSONObject p = roster.getJSONObject(j);
        if (p.optBoolean("dnp") || !wanted.contains(p.optString("name").toLowerCase(Locale.ROOT)))
          continue;
        JSONArray values = p.optJSONArray("stats");
        if (values == null) continue;
        List<String> stats = new ArrayList<>();
        for (int k = 0; k < columns.length(); k++)
          if (columns.optString(k).matches("PTS|REB|AST") && !values.isNull(k))
            stats.add(values.optString(k) + " " + columns.optString(k));
        if (!stats.isEmpty()) lines.add(p.getString("name") + "  " + String.join("  ", stats));
      }
    }
    return String.join("\n", lines);
  }
}
