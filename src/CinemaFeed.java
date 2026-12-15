package ca.qp.afterimage;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.*;
import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import org.json.*;

/** Worker only. Persist each complete movie atomically so an interrupted refresh can resume. */
final class CinemaFeed {
  static final ZoneId ZONE = ZoneId.of("America/Toronto");
  static final String CONNECT = "Connect TMDB", RECONNECT = "Reconnect TMDB";
  private static final String API = "https://api.themoviedb.org/3/";
  private final Home home;
  private final Map<Integer, CinemaMovie> movies = new LinkedHashMap<>();
  private final Set<Integer> watch = new LinkedHashSet<>(), roster = new LinkedHashSet<>();
  private long refreshed;
  private final LocalDate today = LocalDate.now(ZONE);
  private String token;
  private final BooleanSupplier current;
  private final Consumer<Snapshot> publish;
  private final int detail;
  private long retry = 300000;
  private String failure = "";
  // Skip-until times: a removed film waits for tomorrow, a bad payload for an hour.
  private static final Map<Integer, Long> missing = new java.util.concurrent.ConcurrentHashMap<>();

  static final class Snapshot {
    final Map<Integer, CinemaMovie> films;
    final Set<Integer> saved;
    final List<List<CinemaMovie>> tabs;
    final List<CinemaMovie> radar;
    final String state;
    final long retry;

    Snapshot(CinemaFeed feed, String state, long retry) {
      this.state = state;
      this.retry = retry;
      films = Collections.unmodifiableMap(new HashMap<>(feed.movies));
      saved = Collections.unmodifiableSet(new LinkedHashSet<>(feed.watch));
      List<CinemaMovie> playing = new ArrayList<>(),
          soon = new ArrayList<>(),
          streaming = new ArrayList<>(),
          watchlist = new ArrayList<>(),
          summary = new ArrayList<>();
      LocalDate today = feed.today;
      List<CinemaMovie> sorted = new ArrayList<>(films.values());
      sorted.sort(
          Comparator.comparingLong((CinemaMovie m) -> CinemaRules.distance(m.date, today))
              .thenComparingInt(m -> m.id));
      for (CinemaMovie m : sorted) {
        if (saved.contains(m.id)) watchlist.add(m);
        if (!feed.roster.contains(m.id) && !saved.contains(m.id)) continue;
        if (!m.available.isEmpty()) streaming.add(m);
        if (m.date != null
            && !m.date.isBefore(today.minusDays(42))
            && !m.date.isAfter(today.plusDays(90))) {
          (m.date.isAfter(today) ? soon : playing).add(m);
          summary.add(m);
        } else if (!m.available.isEmpty()) summary.add(m);
      }
      summary.removeIf(m -> m.poster.isEmpty());
      summary.sort(Comparator.comparing(m -> m.change.isEmpty()));
      radar = Collections.unmodifiableList(summary);
      tabs =
          Collections.unmodifiableList(
              Arrays.asList(
                  Collections.unmodifiableList(playing),
                  Collections.unmodifiableList(soon),
                  Collections.unmodifiableList(streaming),
                  Collections.unmodifiableList(watchlist)));
    }
  }

  CinemaFeed(Home home, int detail, BooleanSupplier current, Consumer<Snapshot> publish) {
    this.home = home;
    this.detail = detail;
    this.current = current;
    this.publish = publish;
  }

  static final String CREATE_WATCHLIST =
      "CREATE TABLE IF NOT EXISTS watchlist(movie_id INTEGER PRIMARY KEY)";
  static final String ADD_WATCH = "INSERT OR IGNORE INTO watchlist VALUES (?)";
  static final String REMOVE_WATCH = "DELETE FROM watchlist WHERE movie_id=?";
  static final String READ_WATCH = "SELECT movie_id FROM watchlist ORDER BY movie_id";

  private static SQLiteDatabase open(Home home) {
    SQLiteDatabase db = home.openOrCreateDatabase("cinema.db", 0, null);
    db.execSQL(CREATE_WATCHLIST);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS movies(id INTEGER PRIMARY KEY, stamp INTEGER, data TEXT)");
    return db;
  }

  static void save(Home home, int id, boolean add) {
    try (SQLiteDatabase db = open(home)) {
      db.execSQL(add ? ADD_WATCH : REMOVE_WATCH, new Object[] {id});
    }
  }

  void load() {
    try (SQLiteDatabase db = open(home)) {
      long now = System.currentTimeMillis();
      db.execSQL(
          "DELETE FROM movies WHERE stamp<? OR stamp>?", new Object[] {now - 30 * 86400000L, now});
      try (Cursor cursor = db.rawQuery(READ_WATCH, null)) {
        while (cursor.moveToNext()) watch.add(cursor.getInt(0));
      }
      try (Cursor cursor = db.rawQuery("SELECT id,stamp,data FROM movies ORDER BY id", null)) {
        while (cursor.moveToNext()) {
          int id = cursor.getInt(0);
          if (id == 0) {
            refreshed = cursor.getLong(1);
            JSONArray ids = new JSONArray(cursor.getString(2));
            for (int i = 0; i < ids.length(); i++) roster.add(ids.getInt(i));
          } else if (id == detail || roster.contains(id) || watch.contains(id)) {
            CinemaMovie movie = new CinemaMovie(new JSONObject(cursor.getString(2)));
            movies.put(id, movie);
          }
        }
      }
      if (!MovieToken.configured(home)) {
        send(CONNECT, 0);
        return;
      }
      long wait = home.prefs.getLong("cinema.retry", 0) - now;
      if (wait > 0) {
        send("TMDB limit reached", wait);
        return;
      }
      send("Loading", 0);
      try {
        token = MovieToken.read(home);
      } catch (Exception invalid) {
        throw new SecurityException();
      }
      if (detail > 0) fetch(db, detail);
      else {
        // A failed discovery request must not prevent local watchlist observations.
        int count = 0;
        for (int id : watch) {
          if (fetch(db, id) && (++count == 1 || count % 6 == 0)) send("Updating", 0);
        }
        if (!fresh(refreshed)) {
          JSONArray playing = list("movie/now_playing?region=CA");
          JSONArray soon = list("movie/upcoming?region=CA");
          JSONArray online =
              list(
                  "discover/movie?region=CA&watch_region=CA&with_watch_monetization_types=flatrate%7Cfree%7Cads%7Crent%7Cbuy&include_adult=false");
          Set<Integer> ids = new LinkedHashSet<>();
          for (int i = 0; i < 20; i++) {
            for (JSONArray list : Arrays.asList(playing, soon, online)) {
              if (i >= list.length()) continue;
              int id = list.getJSONObject(i).getInt("id");
              if (id > 0) ids.add(id);
            }
          }
          roster.clear();
          roster.addAll(ids);
          refreshed = store(db, 0, new JSONArray(ids).toString());
        }
        for (int id : roster) {
          if (!watch.contains(id) && fetch(db, id) && (++count == 1 || count % 6 == 0))
            send("Updating", 0);
        }
      }
      send(failure.isEmpty() ? "" : failure, failure.isEmpty() ? 0 : retry);
    } catch (SecurityException e) {
      send(RECONNECT, 0);
    } catch (Exception e) {
      if (current.getAsBoolean())
        send(
            failure.isEmpty()
                ? e instanceof IOException ? "Offline" : "Couldn’t load movies"
                : failure,
            retry);
    } finally {
      token = null;
    }
  }

  private void send(String state, long delay) {
    if (current.getAsBoolean()) publish.accept(new Snapshot(this, state, delay));
  }

  private boolean fresh(long stamp) {
    return stamp > 0 && today.equals(Instant.ofEpochMilli(stamp).atZone(ZONE).toLocalDate());
  }

  private long store(SQLiteDatabase db, int id, String data) throws IOException {
    check();
    long now = System.currentTimeMillis();
    db.execSQL("INSERT OR REPLACE INTO movies VALUES (?,?,?)", new Object[] {id, now, data});
    return now;
  }

  private boolean fetch(SQLiteDatabase db, int id) throws Exception {
    CinemaMovie previous = movies.get(id);
    if (previous == null) {
      try (Cursor c =
          db.rawQuery("SELECT data FROM movies WHERE id=?", new String[] {Integer.toString(id)})) {
        if (c.moveToFirst()) {
          previous = new CinemaMovie(new JSONObject(c.getString(0)));
          movies.put(id, previous);
        }
      }
    }
    long now = System.currentTimeMillis();
    if ((previous != null && fresh(previous.updated)) || now < missing.getOrDefault(id, 0L))
      return false;
    String base = "movie/" + id;
    JSONObject info;
    try {
      try {
        info = json(base + "?append_to_response=release_dates,watch/providers,videos");
      } catch (FileNotFoundException removed) {
        skip(id, today.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli());
        return false;
      }
      for (String part : new String[] {"release_dates", "watch/providers", "videos"}) {
        if (info.optJSONObject(part) == null) info.put(part, json(base + "/" + part));
      }
      JSONObject row =
          CinemaMovie.observation(id, info, previous, today, System.currentTimeMillis());
      CinemaMovie movie = new CinemaMovie(row);
      store(db, id, row.toString());
      movies.put(id, movie);
      return true;
    } catch (JSONException | FileNotFoundException invalid) {
      // Keep the stored copy and retry within the hour, without reloading Cinema every 5 minutes.
      skip(id, now + 3600000);
      failure = "Some movies unavailable";
      return false;
    }
  }

  private static void skip(int id, long until) {
    long now = System.currentTimeMillis();
    missing.values().removeIf(time -> time <= now);
    missing.put(id, until);
  }

  private JSONArray list(String path) throws Exception {
    return json(path).getJSONArray("results");
  }

  private JSONObject json(String path) throws Exception {
    return new JSONObject(new String(read(API + path, token, 2 << 20), "UTF-8"));
  }

  Bitmap picture(String key, ArtworkCache cache) throws Exception {
    if (!key.matches("w(500|780)/[a-zA-Z0-9_-]+[.]jpg")) return null;
    return cache.load(
        key, () -> read("https://image.tmdb.org/t/p/" + key, null, 2 << 20), CinemaFeed::decode);
  }

  private static Bitmap decode(byte[] bytes) {
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
    if (bounds.outWidth <= 0
        || bounds.outWidth > 800
        || bounds.outHeight <= 0
        || bounds.outHeight > 1200) return null;
    bounds.inJustDecodeBounds = false;
    bounds.inPreferredConfig = Bitmap.Config.RGB_565;
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
  }

  String verifiedTrailer(CinemaMovie movie) {
    for (int i = 0; i < Math.min(movie.trailers.size(), 3); i++) {
      String url = movie.trailers.get(i);
      try {
        String request =
            "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode(url, "UTF-8");
        JSONObject embed = new JSONObject(new String(read(request, null, 32768), "UTF-8"));
        if ("video".equals(embed.optString("type"))
            && "YouTube".equals(embed.optString("provider_name"))) return url;
      } catch (FileNotFoundException removed) {
        continue;
      } catch (Exception unavailable) {
        break;
      }
    }
    return "";
  }

  private void check() throws IOException {
    if (!current.getAsBoolean() || !MovieToken.configured(home)) throw new InterruptedIOException();
  }

  private byte[] read(String url, String bearer, int limit) throws IOException {
    check();
    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
    c.setInstanceFollowRedirects(false);
    c.setUseCaches(false);
    c.setConnectTimeout(3500);
    c.setReadTimeout(5000);
    if (bearer != null) {
      if (!url.startsWith(API)) throw new SecurityException();
      c.setRequestProperty("Authorization", "Bearer " + bearer);
    }
    try {
      int status = c.getResponseCode();
      if (status == 401 || status == 403) throw new SecurityException();
      if (status == 404) throw new FileNotFoundException();
      if (status != 200) {
        failure = status == 429 ? "TMDB limit reached" : "Service unavailable";
        if (status == 429 || status == 503) {
          long seconds = c.getHeaderFieldInt("Retry-After", 0);
          retry =
              Math.max(
                  retry,
                  Math.max(
                      seconds * 1000,
                      c.getHeaderFieldDate("Retry-After", 0) - System.currentTimeMillis()));
          retry = Math.min(retry, 3600000);
        }
        if (status == 429 && bearer != null)
          home.prefs.edit().putLong("cinema.retry", System.currentTimeMillis() + retry).apply();
        throw new IOException();
      }
      try (InputStream input = c.getInputStream();
          ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] block = new byte[8192];
        for (int n; (n = input.read(block)) != -1; ) {
          check();
          if ((limit -= n) < 0) throw new IOException();
          out.write(block, 0, n);
        }
        return out.toByteArray();
      }
    } finally {
      c.disconnect();
    }
  }
}
