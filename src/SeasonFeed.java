package ca.qp.afterimage;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** Keep compact regular-season fixtures. Daily slates take precedence for live scores. */
final class SeasonFeed {
  private static String sport(String league) {
    switch (league) {
      case "nba":
      case "wnba":
        return "basketball";
      case "nhl":
        return "hockey";
      case "nfl":
        return "football";
      case "mlb":
        return "baseball";
      default:
        return "";
    }
  }

  static Map<String, String> roster(File dir, String league, long now) {
    Map<String, String> teams = new TreeMap<>();
    String sport = sport(league);
    if (sport.isEmpty()) return teams;
    File file = new File(dir, "teams-" + league);
    try {
      byte[] data;
      if (file.isFile() && now - file.lastModified() / 1000 < 86400)
        data = Files.readAllBytes(file.toPath());
      else {
        data =
            DashboardNet.request(
                "https://site.api.espn.com",
                "/apis/site/v2/sports/" + sport + "/" + league + "/teams?limit=100",
                1 << 20);
      }
      JSONArray list =
          new JSONObject(new String(data, "UTF-8"))
              .getJSONArray("sports")
              .getJSONObject(0)
              .getJSONArray("leagues")
              .getJSONObject(0)
              .getJSONArray("teams");
      for (int i = 0; i < list.length(); i++) {
        JSONObject team = list.getJSONObject(i).getJSONObject("team");
        String code = team.getString("abbreviation"), name = team.getString("displayName");
        if (code.matches("[A-Z0-9]{2,5}") && !name.isEmpty()) teams.put(code, name);
      }
      if (!teams.isEmpty() && (!file.exists() || now - file.lastModified() / 1000 >= 86400))
        Files.write(file.toPath(), data);
    } catch (IOException | JSONException unavailable) {
      // Fall back to teams from nearby games.
    }
    return teams;
  }

  static JSONArray fixtures(JSONObject data, String code) throws JSONException {
    if (!code.equals(data.getJSONObject("team").getString("abbreviation")))
      throw new JSONException("Team mismatch");
    JSONArray events = data.getJSONArray("events"), games = new JSONArray();
    for (int i = 0; i < events.length(); i++) {
      JSONObject event = events.getJSONObject(i);
      JSONObject game = event.getJSONArray("competitions").getJSONObject(0);
      JSONObject status = game.getJSONObject("status").getJSONObject("type");
      JSONObject row =
          new JSONObject()
              .put("id", event.getString("id"))
              .put("start", event.getString("date"))
              .put("state", status.getString("state"))
              .put("detail", status.optString("description"));
      JSONArray sides = game.getJSONArray("competitors");
      for (int j = 0; j < sides.length(); j++) {
        JSONObject side = sides.getJSONObject(j),
            team = side.getJSONObject("team"),
            score = side.optJSONObject("score");
        JSONObject item =
            new JSONObject()
                .put("abbr", team.getString("abbreviation"))
                .put("name", team.getString("shortDisplayName"));
        if (score != null) item.put("score", score.optString("displayValue"));
        row.put(side.getString("homeAway"), item);
      }
      if (row.has("home") && row.has("away")) games.put(row);
    }
    return games;
  }

  static boolean append(
      File dir,
      android.content.SharedPreferences cache,
      long now,
      Map<String, Map<String, String>> teams,
      Map<String, String> names,
      Set<String> ids,
      JSONArray events)
      throws Exception {
    int budget = 2;
    boolean pending = false;
    for (String league : teams.keySet()) {
      String sport = sport(league);
      if (sport.isEmpty()) continue;
      for (String code : teams.get(league).keySet()) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (!code.matches("[A-Z0-9]{2,5}")) continue;
        File file = new File(dir, "season-" + league + "-" + code);
        long stamp = file.lastModified() / 1000;
        JSONArray games = null;
        String retry = file.getName() + ".retry";
        if ((now - stamp >= 86400 || stamp > now) && cache.getLong(retry, 0) <= now) {
          if (budget == 0) pending = true;
          else {
            budget--;
            cache.edit().putLong(retry, now + 1800).apply();
            try {
              String path =
                  "/apis/site/v2/sports/"
                      + sport
                      + "/"
                      + league
                      + "/teams/"
                      + code.toLowerCase(Locale.ROOT)
                      + "/schedule?seasontype=2";
              byte[] bytes = DashboardNet.request("https://site.api.espn.com", path, 4 << 20);
              games = fixtures(new JSONObject(new String(bytes, "UTF-8")), code);
              if (games.length() > 0) {
                File tmp = new File(dir, "season.tmp");
                Files.write(tmp.toPath(), games.toString().getBytes("UTF-8"));
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                stamp = now;
              } else games = null;
            } catch (IOException | JSONException unavailable) {
              // Keep the previous schedule and let the direct scoreboard refresh independently.
            }
          }
        }
        if (games == null && file.isFile() && stamp <= now)
          games = new JSONArray(new String(Files.readAllBytes(file.toPath()), "UTF-8"));
        if (games == null) continue;
        for (int i = 0; i < games.length(); i++) {
          JSONObject e =
              BallFeed.event(
                  games.getJSONObject(i),
                  league,
                  names.get(league),
                  teams.get(league),
                  stamp,
                  true);
          if (e != null && ids.add(e.getString("id"))) events.put(e);
        }
      }
    }
    return pending;
  }
}
