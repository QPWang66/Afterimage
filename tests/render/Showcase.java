package ca.qp.afterimage;

import static ca.qp.afterimage.RenderTest.*;

import android.graphics.*;
import android.util.LruCache;
import android.view.View;
import java.io.*;
import java.lang.reflect.Method;
import java.time.*;
import java.util.*;
import org.json.*;
import org.robolectric.shadows.ShadowSystemClock;

/** Offline visual fixtures. Draw the two production views on one clock, without TV or API data. */
final class Showcase {
  private final Home h;
  private final SceneView v;
  private final LauncherView apps;
  private final Bitmap frame;
  private final Canvas canvas;
  private final int height;
  private final File output = new File(System.getProperty("preview.dir"));
  private OutputStream video;
  private byte[] pixels;
  private int tick;

  Showcase(Home h, int height) {
    this.h = h;
    this.height = height;
    apps = h.launcher;
    v = h.scene;
    frame = Bitmap.createBitmap(height * 16 / 9, height, Bitmap.Config.ARGB_8888);
    canvas = new Canvas(frame);
    for (View layer : new View[] {v, apps}) {
      layer.measure(
          View.MeasureSpec.makeMeasureSpec(frame.getWidth(), View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
      layer.layout(0, 0, frame.getWidth(), height);
    }
  }

  private void draw() {
    canvas.save();
    v.draw(canvas);
    if (!v.idle && v.page.screen == SceneView.Screen.HOME) apps.draw(canvas);
    canvas.restore();
  }

  // Hold each settled frame without repeatedly drawing a static screen.
  private void shot(String name, int frames) throws IOException {
    int animated = video == null ? 0 : Math.min(frames - 1, v.idle ? 30 : 7);
    if (video == null) ShadowSystemClock.advanceBy(Duration.ofSeconds(1));
    for (int i = 0; i <= animated; i++) {
      draw();
      if (video != null) {
        frame.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(pixels));
        int count = i == animated ? frames - animated : 1;
        for (int j = 0; j < count; j++) {
          video.write(pixels);
          ShadowSystemClock.advanceBy(Duration.ofMillis(++tick % 3 == 0 ? 34 : 33));
        }
      }
    }
    if (!name.isEmpty())
      try (FileOutputStream file = new FileOutputStream(new File(output, name + height + ".jpg"))) {
        frame.compress(Bitmap.CompressFormat.JPEG, 94, file);
      }
  }

  private void key(String key, int frames) throws Exception {
    v.key(key, false);
    apps.stopScroll();
    shot("", frames);
  }

  private Bitmap photo(int i) throws Exception {
    try (InputStream in = h.getAssets().open("nasa/" + v.gallery.slides.get(i).file)) {
      return BitmapFactory.decodeStream(in);
    }
  }

  @SuppressWarnings("unchecked")
  private void library() throws Exception {
    Map<String, Catalog.Tile> installed =
        (Map<String, Catalog.Tile>) field(h.catalog, "installed").get(h.catalog);
    JSONObject rules = (JSONObject) field(h.catalog, "rules").get(h.catalog);
    String[] names = {
      "Netflix",
      "Prime Video",
      "Disney+",
      "YouTube",
      "Spotify",
      "Plex",
      "Apple TV",
      "MUBI",
      "Twitch",
      "Hulu",
      "Jellyfin",
      "DAZN",
      "Paramount+"
    };
    String[] ids = {
      "com.netflix.ninja",
      "com.amazon.firebat",
      "com.disney.disneyplus",
      "com.amazon.firetv.youtube",
      "com.spotify.tv.android",
      "com.plexapp.android"
    };
    for (int i = 0; i < names.length; i++) {
      String id = i < ids.length ? ids[i] : "example." + i;
      installed.put(id, new Catalog.Tile(id, names[i], 1, rules));
    }
    h.catalog.readPins();
    Method decode = LauncherView.class.getDeclaredMethod("decode", Catalog.Tile.class);
    decode.setAccessible(true);
    for (Catalog.Tile tile : apps.tiles) {
      Bitmap image = (Bitmap) decode.invoke(apps, tile);
      tile.icon = new BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
    }
    v.gallery = new Gallery(h.library, false);
    v.source = Gallery.NASA;
    v.gallery.select(v.source);
    LruCache<String, Bitmap> full =
        (LruCache<String, Bitmap>) field(v.pictures, "full").get(v.pictures);
    for (int i : new int[] {0, 5}) full.put(v.gallery.slides.get(i).file, photo(i));
  }

  @SuppressWarnings("unchecked")
  private void listings() throws Exception {
    long now = System.currentTimeMillis() / 1000;
    LocalDate today = LocalDate.now(Sky.EAST);
    v.forecastCity = "Toronto";
    v.updated = now * 1000;
    JSONArray times = new JSONArray();
    for (int i = 0; i < 6; i++) times.put(now / 3600 * 3600 + i * 3600);
    JSONObject days =
        new JSONObject("{temperature_2m_max:[15],temperature_2m_min:[5],uv_index_max:[3]}");
    long midnight = today.atStartOfDay(Sky.EAST).toEpochSecond();
    days.put("time", new JSONArray().put(midnight))
        .put("sunrise", new JSONArray().put(midnight + 26040))
        .put("sunset", new JSONArray().put(midnight + 60240));
    v.forecast =
        new JSONObject(
            "{current:{temperature_2m:11,weather_code:2,apparent_temperature:8,wind_speed_10m:14,relative_humidity_2m:61},hourly:{temperature_2m:[11,10,9,8,8,7],weather_code:[2,2,3,3,61,61],precipitation_probability:[0,0,10,30,50,60]}}");
    v.forecast.put("daily", days).getJSONObject("hourly").put("time", times);
    Sky sky = v.dashboard.sky;
    Map<String, Bitmap> symbols = (Map<String, Bitmap>) field(sky, "symbols").get(sky);
    for (String symbol :
        new String[] {"sunrise", "sunset", "cloud-sun", "cloud-moon", "cloud", "cloud-rain"})
      symbols.put(symbol, sky.renderSymbol(symbol));
    h.prefs.edit().putString("tmdb.sealed", "fixture").apply();
    Cinema cinema = v.dashboard.cinema;
    CinemaFeed feed = new CinemaFeed(h, 0, () -> false, null);
    String[] titles = {
      "The Blue Hour", "Salt and Stone", "The Long Crossing", "After Winter", "South of Here"
    };
    int[] views = {5, 3, 0, 9, 4};
    LruCache<String, Bitmap> posters =
        (LruCache<String, Bitmap>) field(cinema, "pictures").get(cinema);
    for (int i = 0; i < titles.length; i++) {
      JSONObject row =
          new JSONObject(
              "{added:[],providers:[[0,1,'Example Cinema'],[3,2,'Screen Room']],trailers:[]}");
      row.put("id", i + 1)
          .put("title", titles[i])
          .put("poster_path", "/sample" + i + ".jpg")
          .put("updated", now * 1000)
          .put("year", today.getYear())
          .put("runtime", 107 + i * 6)
          .put("date", today.minusDays(i * 4).toString())
          .put(
              "overview",
              "A cartographer returns to the coast where she grew up. With one summer left before"
                  + " the tides erase the old harbour, she sets out to map the places her father"
                  + " remembered.");
      CinemaMovie film = new CinemaMovie(row);
      ((Map<Integer, CinemaMovie>) field(feed, "movies").get(feed)).put(film.id, film);
      ((Set<Integer>) field(feed, "roster").get(feed)).add(film.id);
      Bitmap poster = Bitmap.createBitmap(500, 750, Bitmap.Config.RGB_565);
      Canvas c = new Canvas(poster);
      Bitmap still = photo(views[i]);
      Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
      int x = still.getWidth() / 2, w = still.getHeight() / 3;
      c.drawBitmap(
          still, new Rect(x - w, 0, x + w, still.getHeight()), new Rect(0, 0, 500, 750), p);
      p.setShader(
          new LinearGradient(0, 360, 0, 750, 0x00000000, 0xee101013, Shader.TileMode.CLAMP));
      c.drawRect(0, 360, 500, 750, p);
      p.setShader(null);
      p.setColor(Color.WHITE);
      p.setTextAlign(Paint.Align.CENTER);
      p.setTextSize(41);
      p.setTypeface(ScenePainter.MEDIUM);
      c.drawText(titles[i], 250, 640, p);
      posters.put(film.poster, poster);
      still.recycle();
    }
    set(cinema, "snapshot", new CinemaFeed.Snapshot(feed, "", 0));
    set(
        cinema,
        "highlights",
        Collections.singletonList(
            new Dashboard.Feature(
                "movie:1",
                "Cinema",
                "The Blue Hour",
                "Now playing in Canada",
                photo(5),
                () -> {})));
    Sports sports = v.dashboard.sports;
    set(sports, "backend", "direct");
    List<SportEvent> games = new ArrayList<>();
    String[] schedule = {
      "Celtics at Thunder",
      "Thunder at Knicks",
      "Senators at Maple Leafs",
      "Arsenal at Chelsea",
      "Thunder at Bulls",
      "Raptors at Thunder",
      "Flames at Maple Leafs"
    };
    for (int i = 0; i < schedule.length; i++) {
      String league = i == 2 || i == 6 ? "NHL" : i == 3 ? "Premier League" : "NBA";
      long start = midnight + (i - 1) * 86400L + 70200;
      if (i != 0 && start <= now) start += 86400;
      games.add(
          new SportEvent(
              "be:" + i,
              league,
              league,
              schedule[i],
              start,
              now,
              0,
              0,
              i == 0 ? "final" : "scheduled",
              i == 0 ? "105 – 112" : "",
              ""));
    }
    games.get(1).awayCode = "OKC";
    games.get(1).homeCode = "NY";
    Map<String, Long> attempts = (Map<String, Long>) field(sports, "attempts").get(sports);
    for (String code : new String[] {"OKC", "NY"})
      attempts.put(Sports.logoPath("nba", code), Long.MAX_VALUE);
    set(sports, "events", games);
    ((List<String>) field(sports, "teams").get(sports))
        .add("be|Hockey|nhl|current|TOR|Toronto|NHL");
    v.dashboard.f.configure(true, true, false);
  }

  void run() throws Exception {
    library();
    listings();
    String path = System.getProperty("movie", "");
    if (!path.isEmpty() && height == 1080) {
      video = new BufferedOutputStream(new FileOutputStream(path));
      pixels = new byte[frame.getByteCount()];
    }
    h.prefs.edit().putBoolean("reduceMotion", video == null).apply();
    try {
      shot("dock", 65);
      key("ArrowRight", 12);
      key("ArrowRight", 20);
      key("ArrowDown", 16);
      key("ArrowRight", 10);
      key("ArrowRight", 10);
      key("ArrowDown", 10);
      shot("apps", 48);
      key("m", 14);
      shot("appMenu", 39);
      key("Escape", 10);
      key("Escape", 12);
      for (int i = 0; i < 4; i++) key("ArrowRight", 9);
      key("ArrowRight", 12);
      shot("sidebar", 45);
      v.goHome();
      apps.focus.dock = 0;
      v.page = new SceneView.Page(SceneView.Screen.LIVE);
      v.dashboard.visible = true;
      v.painter.changed(false);
      shot("today", 79);
      v.dashboard.f.mode = DashboardFocus.Mode.CONTENT;
      v.dashboard.f.card = DashboardFocus.Card.SPOTLIGHT;
      shot("", 18);
      key("ArrowRight", 22);
      key("ArrowUp", 10);
      key("ArrowRight", 12);
      key("Enter", 14);
      shot("films", 49);
      key("ArrowDown", 20);
      key("Enter", 10);
      shot("film", 73);
      v.back();
      v.dashboard.visible = true;
      key("Escape", 9);
      key("ArrowRight", 16);
      key("ArrowDown", 16);
      shot("schedule", 59);
      key("ArrowUp", 33);
      key("ArrowDown", 11);
      key("Enter", 15);
      shot("match", 46);
      v.page = new SceneView.Page(SceneView.Screen.WEATHER);
      shot("weather", 52);
      v.goHome();
      v.panels.settings();
      shot("preferences", 50);
      v.goHome();
      v.idle = true;
      shot("", 28);
      v.slide = 5;
      shot("gallery", 79);
      if (video != null) System.out.println("Rendered " + tick + " frames");
    } finally {
      if (video != null) video.close();
      frame.recycle();
    }
  }
}
