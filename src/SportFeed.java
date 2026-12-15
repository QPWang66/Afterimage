package ca.qp.afterimage;

import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

final class SportFeed {
  private static final String TEST = "https://www.thesportsdb.com/api/v1/json/123/";
  private static long allowed, lastRequest;

  private static JSONObject request(String url, JSONObject payload) throws Exception {
    boolean test = url.startsWith(TEST);
    if (Thread.interrupted()) throw new InterruptedException();
    if (test && System.currentTimeMillis() < allowed) throw new IOException();
    if (test) {
      long pause = lastRequest + 3100 - System.currentTimeMillis();
      if (pause > 0) Thread.sleep(pause);
      lastRequest = System.currentTimeMillis();
    }
    HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(5000);
    c.setReadTimeout(9000);
    try {
      if (payload != null) {
        c.setRequestProperty("Content-Type", "application/json");
        c.setDoOutput(true);
        try (OutputStream o = c.getOutputStream()) {
          o.write(payload.toString().getBytes("UTF-8"));
        }
      }
      if (c.getResponseCode() == 429) {
        int delay = Math.max(60, c.getHeaderFieldInt("Retry-After", 60));
        if (test) allowed = System.currentTimeMillis() + delay * 1000L;
        return new JSONObject()
            .put("items", new JSONArray())
            .put("events", new JSONArray())
            .put("status", "Request limit reached")
            .put("retry", delay);
      }
      if (c.getResponseCode() != 200) throw new IOException();
      try (InputStream in = c.getInputStream();
          ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
          if (out.size() + n > 2_000_000) throw new IOException();
          out.write(buf, 0, n);
        }
        return new JSONObject(out.toString("UTF-8"));
      }
    } finally {
      c.disconnect();
    }
  }

  static JSONObject options(String base, String league) throws Exception {
    if (!base.equals("test"))
      return request(base + "/sports/options?league=" + URLEncoder.encode(league, "UTF-8"), null);
    JSONArray items = new JSONArray();
    if (league.isEmpty()) {
      items
          .put("db|Basketball|4387|||NBA|NBA")
          .put("db|Soccer|4328|||English Premier League|English Premier League");
    } else {
      String id = league.substring(3);
      if (!id.matches("4387|4328")) throw new IOException();
      JSONObject reply =
          request(
              TEST
                  + "search_all_teams.php?l="
                  + (id.equals("4387") ? "NBA" : "English_Premier_League"),
              null);
      if (reply.has("retry")) return reply;
      JSONArray rows = reply.optJSONArray("teams");
      for (int i = 0; rows != null && i < rows.length(); i++) {
        JSONObject row = rows.getJSONObject(i);
        if (!row.optString("idLeague").equals(id)) continue;
        items.put(
            "db|"
                + row.getString("strSport")
                + "|"
                + id
                + "|current|"
                + row.getString("idTeam")
                + "|"
                + row.getString("strTeam")
                + "|"
                + row.getString("strLeague"));
      }
    }
    return new JSONObject().put("items", items).put("status", "Limited development coverage");
  }

  static JSONObject games(String base, List<String> teams, String players, boolean playoffs)
      throws Exception {
    if (!base.equals("test"))
      return request(
          base + "/sports/feed",
          new JSONObject()
              .put("teams", new JSONArray(teams))
              .put("players", players)
              .put("playoffs", playoffs));
    JSONArray events = new JSONArray();
    JSONObject seasons = new JSONObject();
    HashSet<String> ids = new HashSet<>();
    if (!playoffs)
      for (String team : teams) {
        String[] f = team.split("\\|");
        if (!f[0].equals("db") || !f[4].matches("[0-9]+") || !f[2].matches("4387|4328")) continue;
        for (String path : new String[] {"eventsnext", "eventslast"}) {
          JSONObject response = request(TEST + path + ".php?id=" + f[4], null);
          if (response.has("retry")) return response;
          JSONArray rows = response.optJSONArray(path.equals("eventsnext") ? "events" : "results");
          for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (!row.optString("idLeague").equals(f[2]) || !ids.add(row.getString("idEvent")))
              continue;
            JSONArray associations = new JSONArray();
            for (String pick : teams) {
              String[] selected = pick.split("\\|");
              if (selected[0].equals("db")
                  && selected[2].equals(f[2])
                  && (selected[4].equals(row.optString("idHomeTeam"))
                      || selected[4].equals(row.optString("idAwayTeam"))))
                associations.put(SportEvent.identity(pick));
            }
            if (associations.length() == 0) continue;
            String date = row.optString("strTimestamp");
            if (date.isEmpty() || date.equals("null")) continue;
            long start = Instant.parse(date.endsWith("Z") ? date : date + "Z").getEpochSecond();
            String state = row.optString("strStatus");
            boolean done = state.matches("FT|AOT|AET|Finished");
            String result =
                done && !row.isNull("intAwayScore") && !row.isNull("intHomeScore")
                    ? row.getString("intAwayScore") + " – " + row.getString("intHomeScore")
                    : "";
            if (!seasons.has("db:" + f[2])) seasons.put("db:" + f[2], row.getString("strSeason"));
            events.put(
                new JSONObject()
                    .put("id", "db:" + row.getString("idEvent"))
                    .put("league", f[6])
                    .put("team", associations.getString(0))
                    .put("teams", associations)
                    .put(
                        "title",
                        row.getString("strAwayTeam") + " at " + row.getString("strHomeTeam"))
                    .put("start", start)
                    .put("updated", System.currentTimeMillis() / 1000)
                    .put(
                        "state",
                        done
                            ? "final"
                            : state.equals("PST")
                                ? "postponed"
                                : state.equals("CANC")
                                    ? "cancelled"
                                    : start > System.currentTimeMillis() / 1000
                                        ? "scheduled"
                                        : "unknown")
                    .put("result", result));
          }
        }
      }
    return new JSONObject()
        .put("events", events)
        .put("seasons", seasons)
        .put("status", playoffs ? "Playoffs unavailable in test mode" : "Test schedule")
        .put("retry", 86400);
  }
}
