package ca.qp.afterimage;

import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import java.io.File;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import org.json.*;

/** Each feed owns a success date. Offline attempts never consume tomorrow's pick. */
final class DailyPhotos {
  private static final String[] PLACES = {
    "Bahamas", "Himalayas", "Sahara", "South Island", "city lights", "Patagonia",
    "Mediterranean", "Red Sea", "Caribbean", "Indian Ocean", "Australia", "river delta",
    "Pacific Ocean", "Namibia", "Arabian Peninsula", "orbital sunrise", "aurora", "New Zealand"
  };

  static final int CINEMA_BATCH = 24;

  static int defaultBatch(int source) {
    return source == Gallery.CINEMA ? CINEMA_BATCH : 12;
  }

  static int batch(Home home, int source) {
    return home.prefs.getInt("batch." + source, home.prefs.getInt("batch", defaultBatch(source)));
  }

  static boolean due(String last, LocalDate today, int days) {
    if (days == 0) return false;
    if (last.isEmpty()) return true;
    LocalDate previous = LocalDate.parse(last);
    return today.isBefore(previous) || !today.isBefore(previous.plusDays(days));
  }

  static void reconnected(Home home, int source) {
    String key = source == Gallery.CINEMA ? "cinema" : source == Gallery.ART ? "day" : "nasa";
    SharedPreferences prefs = home.getSharedPreferences("daily", 0);
    if (prefs.getBoolean(key + ".offline", false))
      prefs.edit().remove(key + ".attemptDay").remove(key + ".offline").apply();
  }

  static void refresh(Home home, int source, long now, boolean manual) {
    boolean cinema = source == Gallery.CINEMA;
    String key = cinema ? "cinema" : source == Gallery.ART ? "day" : "nasa";
    LocalDate date = java.time.Instant.ofEpochMilli(now).atZone(Sky.EAST).toLocalDate();
    String today = date.toString();
    SharedPreferences prefs = home.getSharedPreferences("daily", 0);
    if (cinema && (!MovieToken.configured(home) || now < home.prefs.getLong("cinema.retry", 0))) {
      if (manual) home.notice("Check TMDB settings or try again later");
      return;
    }
    if (home.fetching.contains(key)) {
      if (manual) home.notice("Already updating");
      return;
    }
    int days = home.prefs.getInt("refreshDays", 1);
    if (!manual
        && (!due(prefs.getString(key, ""), date, days)
            || today.equals(prefs.getString(key + ".attemptDay", ""))
                && SunTimes.fresh(now, prefs.getLong(key + ".attempt", 0), 3600000))) return;
    int target = batch(home, source);
    int completed =
        today.equals(prefs.getString(key + ".partialDay", ""))
            ? prefs.getInt(key + ".partial", 0)
            : 0;
    prefs.edit().remove(key + ".offline").putLong(key + ".attempt", now).putString(key + ".attemptDay", today).apply();
    home.fetching.add(key);
    if (manual) home.notice("Checking " + Gallery.SOURCES[source]);
    home.photos.execute(
        () -> {
          int added = 0;
          Deque<JSONObject> movies = new ArrayDeque<>();
          try {
            while (added + completed < target
                && !home.isDestroyed()
                && source == home.prefs.getInt("wallpapers", source)) {
              if (!(cinema
                  ? Related.backdrop(home, movies)
                  : source == Gallery.ART ? DailyArt.fetch(home, today) : nasa(home))) break;
              added++;
              if (added % 6 == 0 && added + completed < target)
                home.runOnUiThread(
                    () -> {
                      if (!home.isDestroyed()) home.scene.load(false);
                    });
              prefs
                  .edit()
                  .putString(key + ".partialDay", today)
                  .putInt(key + ".partial", added + completed)
                  .apply();
            }
            if (added + completed >= target)
              prefs.edit().putString(key, today).remove(key + ".partial").apply();
          } catch (Exception e) {
            if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketException)
              prefs.edit().putBoolean(key + ".offline", true).apply();
            android.util.Log.w(
                "Afterimage", "Keeping cached " + key + " photos: " + e.getClass().getSimpleName());
          } finally {
            if (added > 0 && !home.isDestroyed()) {
              try {
                home.library.trimBackdrops(home.library.manifest("movies.json"));
              } catch (JSONException unreadable) {
                android.util.Log.w("Afterimage", "Keeping downloads until the library is readable");
              }
            }
            int received = added;
            home.runOnUiThread(
                () -> {
                  home.fetching.remove(key);
                  if (home.isDestroyed()) return;
                  if (received > 0) home.scene.load(false);
                  if (manual)
                    home.notice(
                        received == 0 ? "No new images received" : "New images · " + received);
                });
          }
        });
  }

  static String candidate(JSONObject row) {
    String id = row.optString("nasa_id"), title = row.optString("title").trim();
    if (!id.matches("iss[0-9]{3}e[0-9]{5,9}")
        || title.length() < 6
        || title.length() > 100
        || title
            .toLowerCase(Locale.US)
            .matches(
                ".*(astronaut|expedition|engineer|crew|spacewalk|experiment|laboratory|selfie|iss[0-9]|spacecraft|capsule|portrait|station"
                    + " module|earth observation).*")) return "";
    return id;
  }

  private static boolean nasa(Home home) throws Exception {
    JSONArray local = home.library.images();
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < local.length(); i++) {
      JSONObject row = local.getJSONObject(i);
      seen.add(row.optString("filename"));
      seen.add(row.optString("image_id"));
    }
    List<String> topics = new ArrayList<>(Arrays.asList(PLACES));
    Collections.shuffle(topics);
    for (String topic : topics.subList(0, 4)) {
      if (home.isDestroyed()) return false;
      JSONArray items =
          DashboardNet.json(
                  "https://images-api.nasa.gov",
                  "/search?media_type=image&page_size=50&q=" + topic.replace(" ", "%20"))
              .getJSONObject("collection")
              .getJSONArray("items");
      if (items.length() == 0) continue;
      int start = new Random().nextInt(items.length());
      for (int i = 0; i < items.length(); i++) {
        JSONObject item = items.getJSONObject((start + i) % items.length());
        JSONObject row = item.getJSONArray("data").getJSONObject(0);
        String id = candidate(row);
        if (id.isEmpty() || seen.contains(id + ".jpg")) continue;
        String path = "/image/" + id + "/" + id + "~large.jpg";
        JSONArray links = item.optJSONArray("links");
        boolean wide = false;
        for (int j = 0; links != null && j < links.length(); j++) {
          JSONObject link = links.getJSONObject(j);
          if (link.optString("href").endsWith(path)
              && link.optInt("width") >= 1920
              && link.optInt("height") >= 1070
              && link.optInt("height") <= 1360) wide = true;
        }
        if (!wide) continue;
        byte[] bytes = DashboardNet.request("https://images-assets.nasa.gov", path, 3 << 20);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (!"image/jpeg".equals(opts.outMimeType)
            || opts.outWidth != 1920
            || opts.outHeight < 1070
            || opts.outHeight > 1360) break;
        String hash = Library.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if (seen.contains(hash) || home.isDestroyed()) break;
        String name = id + ".jpg";
        Files.write(new File(home.getFilesDir(), name).toPath(), bytes);
        home.library.addNasa(
            hash, name, path, row.getString("title").trim(), opts.outWidth, opts.outHeight);
        return true;
      }
    }
    return false;
  }
}
