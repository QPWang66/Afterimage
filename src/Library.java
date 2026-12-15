package ca.qp.afterimage;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

public final class Library {
  private final Context home;
  private final SQLiteDatabase db;
  private final String session = UUID.randomUUID().toString();

  Library(Context home) {
    this.home = home;
    db = home.openOrCreateDatabase("collection.db", 0, null);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS images(image_id TEXT PRIMARY KEY,filename TEXT UNIQUE,provider"
            + " TEXT,source_path TEXT,movie_id INTEGER,sha256 TEXT,width INTEGER,height"
            + " INTEGER,palette TEXT,title TEXT,director TEXT,year TEXT,added_at INTEGER)");
    db.execSQL("CREATE TABLE IF NOT EXISTS favorites(image_id TEXT PRIMARY KEY,saved_at INTEGER)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS events(event_id INTEGER PRIMARY KEY,session_id TEXT,time_utc"
            + " INTEGER,local_hour INTEGER,image_id TEXT,action TEXT,exposure_id TEXT,surface"
            + " TEXT,dwell_ms INTEGER,auto INTEGER,position INTEGER,candidate_set_id"
            + " TEXT,policy_version TEXT)");
    db.execSQL("CREATE TABLE IF NOT EXISTS candidates(candidate_set_id TEXT PRIMARY KEY,ids TEXT)");
  }

  void close() {
    db.close();
  }

  static String hex(byte[] bytes) {
    StringBuilder s = new StringBuilder();
    for (byte b : bytes) s.append(String.format(Locale.US, "%02x", b));
    return s.toString();
  }

  private static final int DAILY_LIMIT = 12;

  private JSONArray protectedManifest(String name) throws JSONException {
    File file = new File(home.getFilesDir(), name);
    if (!file.exists()) return new JSONArray();
    try (Scanner input = new Scanner(file, "UTF-8")) {
      return new JSONArray(input.useDelimiter("\\A").next());
    } catch (IOException | NoSuchElementException unreadable) {
      throw new JSONException("Unreadable " + name);
    }
  }

  // Read all protected filenames before removing a single managed download.
  synchronized void trimBackdrops(JSONArray films) throws JSONException {
    trimBackdrops(
        new File(home.getFilesDir(), "movies.json").exists()
            ? protectedManifest("movies.json")
            : films,
        DAILY_LIMIT, null);
  }

  synchronized void clearDownloads() throws JSONException {
    trimBackdrops(protectedManifest("movies.json"), 0, null);
  }

  synchronized void trimRelated(String origin) throws JSONException {
    trimBackdrops(protectedManifest("movies.json"), DAILY_LIMIT, origin);
  }

  private void trimBackdrops(JSONArray films, int limit, String relatedOrigin) throws JSONException {
    Set<String> personal = new HashSet<>();
    for (int i = 0; i < films.length(); i++) personal.add(films.getJSONArray(i).getString(4));
    JSONArray works = protectedManifest("art.json");
    for (int i = 0; i < works.length(); i++)
      personal.add(works.getJSONObject(i).getString("filename"));
    JSONArray daily = protectedManifest("daily.json"), related = protectedManifest("related.json");
    // "tmdb" rows outside movies.json are Related posters: personal films stay protected above.
    for (String provider : new String[] {"tmdb-live", "nasa", "tmdb"}) {
      boolean posters = provider.equals("tmdb");
      if (relatedOrigin != null && !posters) continue;
      int remaining = limit > 0 && provider.equals("tmdb-live") ? DailyPhotos.CINEMA_BATCH : limit;
      long bytes = posters ? 64L << 20 : Long.MAX_VALUE;
      try (Cursor c =
          db.rawQuery(
              "SELECT image_id,filename FROM images WHERE provider=? AND image_id NOT IN"
                  + " (SELECT image_id FROM favorites) ORDER BY added_at DESC, rowid DESC",
              new String[] {provider})) {
        while (c.moveToNext()) {
          String name = c.getString(1);
          if (personal.contains(name)
              || name.equals(relatedOrigin) // a poster lookup keeps its own starting image
              || !name.matches("([0-9]+-[a-f0-9]+|iss[0-9]{3}e[0-9]{5,9})[.]jpg")) continue;
          File file = new File(home.getFilesDir(), name);
          if (file.isFile() && remaining > 0 && file.length() <= bytes) {
            remaining--;
            bytes -= file.length();
            continue;
          }
          if (!file.exists() || file.delete())
            db.delete("images", "image_id=?", new String[] {c.getString(0)});
          else if (limit == 0) throw new IllegalStateException("Could not clear wallpaper");
        }
      }
    }
    Set<String> saved = new HashSet<>();
    try (Cursor c = db.rawQuery("SELECT image_id FROM favorites", null)) {
      while (c.moveToNext()) saved.add(c.getString(0));
    }
    if (relatedOrigin != null) {
      // Count the open artwork first so a lookup cannot evict its own starting image.
      for (int i = 0; i < related.length(); i++) {
        JSONObject row = related.getJSONObject(i);
        if (relatedOrigin.equals(row.optString("filename"))) {
          related.put(row);
          break;
        }
      }
      for (int i = 0; i < daily.length(); i++)
        personal.add(daily.getJSONObject(i).getString("filename"));
    } else retire(daily, limit, Long.MAX_VALUE, personal, saved);
    retire(related, limit, 32L << 20, personal, saved);
  }

  // Keep the small metadata history for deduplication, only retire the JPEG.
  private void retire(JSONArray rows, int limit, long bytes, Set<String> personal, Set<String> saved)
      throws JSONException {
    int kept = 0;
    for (int i = rows.length() - 1; i >= 0; i--) {
      JSONObject row = rows.getJSONObject(i);
      String name = row.optString("filename");
      if (!name.matches(ART) || !personal.add(name) || saved.contains(row.optString("image_id")))
        continue;
      File file = new File(home.getFilesDir(), name);
      if (!file.isFile()) continue;
      if (kept < limit && file.length() <= bytes) {
        kept++;
        bytes -= file.length();
      } else if (!file.delete() && limit == 0) throw new IllegalStateException("Could not clear art");
    }
  }

  void addNasa(String id, String name, String path, String title, int width, int height) {
    db.execSQL(
        "INSERT OR IGNORE INTO"
            + " images(image_id,filename,provider,source_path,sha256,width,height,title,added_at)"
            + " VALUES(?,?,'nasa',?,?,?,?,?,?)",
        new Object[] {id, name, path, id, width, height, title, System.currentTimeMillis()});
  }

  void index(JSONArray films) throws Exception {
    index(films, false);
  }

  void index(JSONArray films, boolean backdrop) throws Exception {
    for (int i = 0; i < films.length(); i++) {
      JSONArray f = films.getJSONArray(i);
      String name = f.getString(4);
      if (!name.matches("[0-9]+-[a-f0-9]+[.]jpg")) continue;
      JSONObject extra = f.optJSONObject(5);
      String path = extra == null ? null : extra.optString("source_path", null);
      try (Cursor c =
          db.rawQuery("SELECT image_id FROM images WHERE filename=?", new String[] {name})) {
        if (c.moveToFirst()) {
          if (path != null)
            db.execSQL(
                "UPDATE images SET source_path=? WHERE filename=?", new Object[] {path, name});
          continue;
        }
      }
      File file = new File(home.getFilesDir(), name);
      if (!file.isFile()) continue;
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (InputStream in = new FileInputStream(file)) {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
      }
      String hash = hex(digest.digest());
      BitmapFactory.Options options = new BitmapFactory.Options();
      options.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(file.getPath(), options);
      int width = options.outWidth, height = options.outHeight;
      options.inJustDecodeBounds = false;
      options.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(width, height) / 24));
      Bitmap sample = BitmapFactory.decodeFile(file.getPath(), options);
      String palette = null;
      if (sample != null) {
        Bitmap one = Bitmap.createScaledBitmap(sample, 1, 1, true);
        palette = String.format(Locale.US, "#%06x", one.getPixel(0, 0) & 0xffffff);
        if (one != sample) one.recycle();
        sample.recycle();
      }
      db.execSQL(
          "INSERT OR IGNORE INTO images VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
          new Object[] {
            hash,
            name,
            backdrop ? "tmdb-live" : "tmdb",
            path,
            name.split("-")[0],
            hash,
            width,
            height,
            palette,
            f.get(0),
            f.get(2),
            f.get(3),
            System.currentTimeMillis()
          });
    }
  }

  private JSONArray rows(String sql) throws JSONException {
    JSONArray result = new JSONArray();
    try (Cursor c = db.rawQuery(sql, null)) {
      while (c.moveToNext()) {
        JSONObject o = new JSONObject();
        for (int i = 0; i < c.getColumnCount(); i++)
          o.put(
              c.getColumnName(i),
              c.isNull(i)
                  ? JSONObject.NULL
                  : c.getType(i) == Cursor.FIELD_TYPE_INTEGER
                      ? (Object) c.getLong(i)
                      : c.getString(i));
        result.put(o);
      }
    }
    return result;
  }

  static final String ART = "art-(met|aic)-[0-9]+-[a-f0-9]{64}[.]jpg";

  JSONArray manifest(String name) {
    try (Scanner scanner = new Scanner(home.openFileInput(name), "UTF-8")) {
      return new JSONArray(scanner.useDelimiter("\\A").next());
    } catch (Exception e) {
      return new JSONArray();
    }
  }

  JSONArray images() {
    try {
      JSONArray all =
          rows("SELECT images.*,saved_at FROM images LEFT JOIN favorites USING(image_id)");
      JSONArray result = new JSONArray();
      for (int i = 0; i < all.length(); i++) {
        JSONObject film = all.getJSONObject(i);
        if (new File(home.getFilesDir(), film.getString("filename")).isFile()) result.put(film);
      }
      Map<String, Long> saved = new HashMap<>();
      try (Cursor c = db.rawQuery("SELECT image_id,saved_at FROM favorites", null)) {
        while (c.moveToNext()) saved.put(c.getString(0), c.getLong(1));
      }
      try (Scanner input = new Scanner(home.getAssets().open("nasa.json"), "UTF-8")) {
        JSONArray views = new JSONArray(input.useDelimiter("\\A").next());
        for (int i = 0; i < views.length(); i++) {
          JSONObject item = views.getJSONObject(i);
          result.put(item.put("saved_at", saved.get(item.getString("image_id"))));
        }
      } catch (IOException ignored) {
        // A build without bundled photographs still supports imported films and art.
      }
      JSONArray art = manifest("art.json"), daily = manifest("daily.json");
      for (int i = 0; i < daily.length(); i++) art.put(daily.get(i));
      JSONArray related = manifest("related.json");
      for (int i = 0; i < related.length(); i++) {
        JSONObject work = related.optJSONObject(i);
        if (work != null
            && (work.optBoolean("verifiedArtist") || saved.containsKey(work.optString("image_id"))))
          art.put(work);
      }
      Set<String> unique = new HashSet<>();
      for (int i = 0; i < art.length(); i++) {
        JSONObject item = art.optJSONObject(i);
        if (item == null || !Boolean.TRUE.equals(item.opt("public_domain"))) continue;
        String name = item.optString("filename"), id = item.optString("image_id");
        if (!name.matches(ART)
            || !id.matches("[a-f0-9]{64}")
            || !name.equals(
                "art-" + item.optString("work_id").replace(':', '-') + "-" + id + ".jpg")
            || !new File(home.getFilesDir(), name).isFile()) continue;
        if (unique.add(id)) result.put(item.put("saved_at", saved.get(id)));
      }
      return result;
    } catch (JSONException | android.database.sqlite.SQLiteException e) {
      return new JSONArray();
    }
  }

  public boolean research() {
    return home.getSharedPreferences("library", 0).getBoolean("research", false);
  }

  public void researchMode(boolean enabled) {
    home.getSharedPreferences("library", 0).edit().putBoolean("research", enabled).apply();
  }

  public synchronized void clearEvents() {
    db.beginTransaction();
    try {
      db.delete("events", null, null);
      db.delete("candidates", null, null);
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private void record(String action, JSONObject e) throws Exception {
    if (!research()) return;
    String candidates = e.getJSONArray("candidates").toString();
    String set = hex(MessageDigest.getInstance("SHA-256").digest(candidates.getBytes("UTF-8")));
    db.execSQL("INSERT OR IGNORE INTO candidates VALUES(?,?)", new Object[] {set, candidates});
    db.execSQL(
        "INSERT INTO events VALUES(NULL,?,?,?,?,?,?,?,?,?,?,?,?)",
        new Object[] {
          session,
          System.currentTimeMillis(),
          Calendar.getInstance(TimeZone.getTimeZone("America/Toronto")).get(Calendar.HOUR_OF_DAY),
          e.getString("id"),
          action,
          e.getString("exposure"),
          e.getString("surface"),
          e.getLong("dwell"),
          e.optBoolean("auto") ? 1 : 0,
          e.getInt("position"),
          set,
          e.getString("policy")
        });
  }

  public synchronized boolean change(String action, String payload) {
    db.beginTransaction();
    try {
      JSONObject e = new JSONObject(payload);
      String id = e.getString("id");
      if (!id.matches("[a-f0-9]{64}")) return false;
      if (action.equals("save"))
        db.execSQL(
            "INSERT OR REPLACE INTO favorites VALUES(?,?)",
            new Object[] {id, System.currentTimeMillis()});
      else if (action.equals("unsave")) db.delete("favorites", "image_id=?", new String[] {id});
      else if (!Arrays.asList("impression", "dwell", "manual_skip", "auto_advance", "revisit")
          .contains(action)) return false;
      if (e.optBoolean("short_impression")) record("impression", e);
      record(action, e);
      db.setTransactionSuccessful();
      return true;
    } catch (Exception ex) {
      return false;
    } finally {
      db.endTransaction();
    }
  }

  synchronized void snapshot(File target) throws Exception {
    File tmp = new File(target.getPath() + ".tmp");
    db.beginTransaction();
    try (PrintWriter out =
        new PrintWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"))) {
      out.println(
          "{\"schema_version\":2,\"type\":\"schema\",\"time_unit\":\"unix milliseconds"
              + " UTC\",\"palette\":\"single sampled RGB color\",\"auto\":\"automatic rotation, not"
              + " a preference\"}");
      for (String table : new String[] {"images", "favorites", "events", "candidates"}) {
        try (Cursor fields = db.rawQuery("SELECT * FROM " + table + " LIMIT 0", null)) {
          out.println(
              new JSONObject()
                  .put("schema_version", 2)
                  .put("type", "fields")
                  .put("table", table)
                  .put("columns", new JSONArray(Arrays.asList(fields.getColumnNames()))));
        }
        JSONArray data = rows("SELECT * FROM " + table);
        for (int i = 0; i < data.length(); i++)
          out.println(data.getJSONObject(i).put("type", table).put("schema_version", 2));
      }
      if (out.checkError()) throw new IOException();
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (!tmp.renameTo(target)) throw new IOException();
  }
}
