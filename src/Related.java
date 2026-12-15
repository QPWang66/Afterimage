package ca.qp.afterimage;

import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import ca.qp.afterimage.Gallery.Image;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BiConsumer;
import org.json.*;

/** Bounded image lookups. Never send a library entry or credential to another host. */
final class Related {
  static void find(Home home, Image origin, BiConsumer<List<Image>, String> result) {
    home.lookups.execute(
        () -> {
          List<Image> matches = new ArrayList<>();
          String error = null;
          try {
            String author = ArtworkMatch.artist(origin.artist);
            JSONArray all = home.library.images();
            if (origin.art) {
              Set<String> ids = new HashSet<>();
              for (int i = 0; i < all.length(); i++) {
                JSONObject row = all.getJSONObject(i);
                if (!row.has("work_id")) continue;
                ids.add(row.optString("work_id"));
                Image im = new Image(row);
                if (!origin.id.equals(im.id) && ArtworkMatch.sameArtist(author, im.artist))
                  matches.add(im);
              }
              Collections.shuffle(matches);
              if (matches.size() < 3
                  && !home.isDestroyed()
                  && ArtworkMatch.sameArtist(author, origin.artist))
                museum(home, author, ids, matches);
            } else film(home, origin, all, matches);
          } catch (Exception e) {
            error =
                e instanceof SecurityException
                    ? "Check your TMDB token in Display & Gallery"
                    : "Could not load more images";
          }
          try {
            home.library.trimRelated(origin.file);
            matches.removeIf(image -> !new File(home.getFilesDir(), image.file).isFile());
          } catch (JSONException unreadable) {
            android.util.Log.w("Afterimage", "Keeping downloads until the library is readable");
          }
          String message = error;
          home.runOnUiThread(
              () -> {
                if (!home.isDestroyed()) result.accept(matches, message);
              });
        });
  }

  private static void museum(Home home, String author, Set<String> existing, List<Image> out)
      throws Exception {
    String query =
        "v1.1/search?hasImages=true&artistOrCulture=true&limit=20&q="
            + URLEncoder.encode(author, "UTF-8");
    JSONArray ids = DailyArt.get(query + "&departmentId=9").optJSONArray("objectIDs");
    if (ids == null || ids.length() < 3) ids = DailyArt.get(query).optJSONArray("objectIDs");
    if (ids == null) return;
    JSONArray saved = home.library.manifest("related.json");
    for (int i = 0; i < Math.min(ids.length(), 10) && out.size() < 4 && !home.isDestroyed(); i++) {
      int id = ids.optInt(i);
      if (existing.contains("met:" + id)) continue;
      JSONObject row = DailyArt.get("v1/objects/" + id);
      if (!Boolean.TRUE.equals(row.opt("isPublicDomain"))
          || row.optString("primaryImage").isEmpty()
          || !ArtworkMatch.eligible(
              author,
              row.optString("artistDisplayName"),
              row.optString("artistPrefix"),
              row.optString("classification"))) continue;
      JSONObject entry = DailyArt.store(home.getFilesDir(), id, row);
      if (entry == null) continue;
      saved.put(entry.put("verifiedArtist", true));
      AtomicFile manifest = new AtomicFile(new File(home.getFilesDir(), "related.json"));
      FileOutputStream stream = manifest.startWrite();
      try {
        stream.write(saved.toString().getBytes("UTF-8"));
        manifest.finishWrite(stream);
      } catch (IOException e) {
        manifest.failWrite(stream);
        throw e;
      }
      out.add(new Image(entry));
    }
  }

  private static void fetch(String url, String token, OutputStream out, int limit)
      throws IOException {
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    conn.setInstanceFollowRedirects(false);
    conn.setConnectTimeout(4500);
    conn.setReadTimeout(6500);
    if (token != null) conn.setRequestProperty("Authorization", "Bearer " + token);
    try {
      int code = conn.getResponseCode();
      if (code == 401 || code == 403) throw new SecurityException();
      if (code != 200) throw new IOException();
      try (InputStream stream = conn.getInputStream()) {
        byte[] block = new byte[16384];
        for (int n; (n = stream.read(block)) != -1; ) {
          if ((limit -= n) < 0) throw new IOException();
          out.write(block, 0, n);
        }
      }
    } finally {
      conn.disconnect();
    }
  }

  private static void film(Home home, Image origin, JSONArray all, List<Image> out)
      throws Exception {
    int movie = CinemaRules.movieId(false, origin.file);
    if (movie == 0) return;
    Map<String, Image> local = new HashMap<>();
    for (int i = 0; i < all.length(); i++) {
      JSONObject row = all.getJSONObject(i);
      if (row.optInt("movie_id") == movie
          && FilmQuality.eligible(row.optInt("width"), row.optInt("height")))
        local.put(row.optString("source_path"), new Image(row));
    }
    // Cache the ranked paths, so earlier unfiltered downloads cannot bypass selection.
    String key = "posters.v2." + movie;
    String paths = home.prefs.getString(key, "");
    boolean fresh =
        SunTimes.fresh(System.currentTimeMillis(), home.prefs.getLong(key + ".time", 0), 86400000);
    if (!fresh && MovieToken.configured(home)) {
      try {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        fetch(
            "https://api.themoviedb.org/3/movie/"
                + movie
                + "?append_to_response=images&include_image_language=en,ja,zh,ko,fr,es,it,de",
            MovieToken.read(home),
            response,
            5 << 20);
        paths = String.join(",", posters(new JSONObject(response.toString("UTF-8"))));
        SharedPreferences.Editor edit = home.prefs.edit();
        // Drop rankings unused for 30 days; launcher prefs are rewritten on every apply().
        long old = System.currentTimeMillis() - 30 * 86400000L;
        for (Map.Entry<String, ?> e : home.prefs.getAll().entrySet())
          if (e.getKey().startsWith("posters.v2.")
              && e.getKey().endsWith(".time")
              && e.getValue() instanceof Long
              && (Long) e.getValue() < old)
            edit.remove(e.getKey()).remove(e.getKey().substring(0, e.getKey().length() - 5));
        edit
            .putString(key, paths)
            .putLong(key + ".time", System.currentTimeMillis())
            .apply();
      } catch (IOException ex) {
        if (paths.isEmpty()) throw ex;
      }
    }
    Set<String> seen = new HashSet<>();
    seen.add(origin.id);
    int attempts = 0;
    for (String path : paths.split(",")) {
      if (path.isEmpty() || home.isDestroyed() || out.size() == 3) break;
      Image image = local.get(path);
      if (image != null) {
        if (seen.add(image.id)) out.add(image);
      } else if (attempts < 4 && MovieToken.configured(home)) {
        attempts++;
        try {
          image = original(home, origin, Integer.toString(movie), path, seen, false);
          if (image != null) out.add(image);
        } catch (IOException e) {
          if (e instanceof SocketTimeoutException) throw e;
        }
      }
    }
  }

  static List<String> posters(JSONObject movie) throws JSONException {
    String primary = movie.optString("poster_path"),
        language = movie.optString("original_language");
    JSONArray rows = movie.getJSONObject("images").getJSONArray("posters");
    Map<String, Double> scores = new LinkedHashMap<>();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.getJSONObject(i);
      String path = row.optString("file_path"), lang = row.optString("iso_639_1");
      if (!path.matches("/[a-zA-Z0-9_-]+[.]jpg")
          || row.isNull("iso_639_1")
          || !(lang.equals("en") || lang.equals(language))
          || !FilmQuality.eligible(row.optInt("width"), row.optInt("height"))) continue;
      double score =
          FilmQuality.rank(
              path.equals(primary), row.optDouble("vote_average", 0), row.optInt("vote_count"));
      if (score > 0) scores.put(path, score);
    }
    List<String> paths = new ArrayList<>(scores.keySet());
    paths.sort(Comparator.comparingDouble((String path) -> scores.get(path)).reversed());
    return paths.subList(0, Math.min(5, paths.size()));
  }

  static boolean backdrop(Home home, Deque<JSONObject> candidates) throws Exception {
    JSONArray local = home.library.images();
    Set<String> seen = new HashSet<>(), paths = new HashSet<>();
    for (int i = 0; i < local.length(); i++) {
      JSONObject row = local.getJSONObject(i);
      seen.add(row.optString("image_id"));
      paths.add(row.optString("source_path"));
    }
    if (home.isDestroyed()) return false;
    Random random = new Random();
    int pages = 0;
    while (!home.isDestroyed()) {
      if (candidates.isEmpty()) {
        if (++pages > 2) break;
        String[] feeds = {"now_playing?region=CA&page=", "popular?page=", "top_rated?page="};
        int feed = random.nextInt(feeds.length);
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        fetch(
            "https://api.themoviedb.org/3/movie/"
                + feeds[feed]
                + (1 + random.nextInt(feed == 0 ? 3 : 60)),
            MovieToken.read(home),
            response,
            2 << 20);
        JSONArray movies = new JSONObject(response.toString("UTF-8")).getJSONArray("results");
        if (movies.length() == 0) continue;
        int start = random.nextInt(movies.length());
        for (int i = 0; i < movies.length(); i++)
          candidates.addLast(movies.getJSONObject((start + i) % movies.length()));
      }
      JSONObject movie = candidates.removeFirst();
      String path = movie.optString("backdrop_path");
      if (movie.optBoolean("adult", true)
          || movie.optInt("id") <= 0
          || movie.optString("title").isEmpty()
          || !path.matches("/[a-zA-Z0-9_-]+[.]jpg")
          || paths.contains(path)) continue;
      Image info =
          new Image(
              new JSONObject()
                  .put("title", movie.getString("title"))
                  .put("year", movie.optString("release_date").split("-")[0]));
      if (original(home, info, Integer.toString(movie.getInt("id")), path, seen, true) == null)
        continue;
      return true;
    }
    return false;
  }

  private static Image original(
      Home home, Image origin, String movie, String path, Set<String> seen, boolean backdrop)
      throws Exception {
    File temp = File.createTempFile("movie-", ".tmp", home.getFilesDir());
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (OutputStream stream =
          new java.security.DigestOutputStream(new FileOutputStream(temp), digest)) {
        fetch("https://image.tmdb.org/t/p/original" + path, null, stream, 12 << 20);
      }
      String id = Library.hex(digest.digest());
      if (!seen.add(id)) return null;
      BitmapFactory.Options bounds = new BitmapFactory.Options();
      bounds.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(temp.getPath(), bounds);
      if (!"image/jpeg".equals(bounds.outMimeType)
          || !(backdrop
              ? FilmQuality.landscape(bounds.outWidth, bounds.outHeight)
              : FilmQuality.eligible(bounds.outWidth, bounds.outHeight))) return null;
      String file = movie + "-" + id.substring(0, 16) + ".jpg";
      if (!temp.renameTo(new File(home.getFilesDir(), file))) throw new IOException();
      JSONArray row =
          new JSONArray()
              .put(origin.title)
              .put("")
              .put(origin.artist)
              .put(origin.date)
              .put(file)
              .put(new JSONObject().put("source_path", path));
      home.library.index(new JSONArray().put(row), backdrop);
      return new Image(
          new JSONObject()
              .put("filename", file)
              .put("title", origin.title)
              .put("width", bounds.outWidth)
              .put("height", bounds.outHeight)
              .put("director", origin.artist)
              .put("year", origin.date)
              .put("image_id", id));
    } finally {
      temp.delete();
    }
  }
}
