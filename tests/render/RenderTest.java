package ca.qp.afterimage;

import android.graphics.*;
import android.view.View;
import java.io.*;
import java.lang.reflect.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RenderTest {
  @Test
  public void memoryAndContrast() throws Exception {
    Bitmap sample = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
    sample.eraseColor(Color.BLACK);
    float dark = ScenePainter.titleContrast(sample);
    sample.eraseColor(Color.WHITE);
    assert dark < ScenePainter.titleContrast(sample);
    Home h = Robolectric.buildActivity(Home.class).get();
    h.prefs = h.getSharedPreferences("memory", 0);
    SceneView view = new SceneView(h);
    try {
      android.util.LruCache<String, Bitmap> full =
          (android.util.LruCache<String, Bitmap>) field(view.pictures, "full").get(view.pictures);
      Gallery.Image current = new Gallery.Image(new JSONObject("{filename:'new.jpg'}"));
      full.put("new.jpg", sample);
      full.put("old.jpg", Bitmap.createBitmap(128, 72, Bitmap.Config.ARGB_8888));
      view.pictures.keepCurrent(current);
      assert full.size() == 1 && full.get(current.file) == sample;
      view.trim();
      assert full.size() == 0;
    } finally {
      view.destroy();
      h.background.shutdown();
      h.lookups.shutdown();
      h.photos.shutdown();
    }
  }

  @Test
  public void storageAndReconnect() throws Exception {
    Home h = Robolectric.buildActivity(Home.class).get();
    File previews = new File(h.getCacheDir(), "cinema-art");
    previews.mkdirs();
    for (String name : new String[] {"art-met-1.jpg", "iss000.jpg", "1-film.jpg", "movies.json"})
      try (RandomAccessFile file = new RandomAccessFile(new File(h.getFilesDir(), name), "rw")) {
        file.setLength(1048576);
      }
    try (RandomAccessFile file = new RandomAccessFile(new File(previews, "poster"), "rw")) {
      file.setLength(524288);
    }
    String[] usage = Maintenance.storage(h.getFilesDir(), h.getCacheDir());
    assert usage[0].equals("3.0 MiB") && usage[4].equals("0.5 MiB");
    for (int i = 1; i <= 3; i++) assert usage[i].equals("1.0 MiB");
    android.content.SharedPreferences cache = h.getSharedPreferences("forecast", 0);
    cache.edit().putBoolean("Torontooffline", true).putLong("Torontoretry", 10)
        .putLong("TorontoAirretry", 20).commit();
    new Weather(h).reconnected("Toronto");
    assert !cache.contains("Torontoretry") && cache.getLong("TorontoAirretry", 0) == 20;
    h.background.shutdown();
    h.lookups.shutdown();
    h.photos.shutdown();
  }

  @Test
  public void systemGallery() throws Exception {
    android.content.Context context = RuntimeEnvironment.getApplication();
    context.getAssets().getClass().getMethod("addAssetPath", String.class)
        .invoke(context.getAssets(),
            new File(System.getProperty("preview.dir"), "assets.jar").getCanonicalPath());
    android.content.SharedPreferences prefs = context.getSharedPreferences("launcher", 0);
    prefs.edit().putInt("wallpapers", Gallery.CINEMA).putInt("interval", 30)
        .putBoolean("reduceMotion", true).commit();
    GalleryDream.Slides slides = new GalleryDream.Slides(context);
    boolean[] finished = {false};
    try {
      slides.start(() -> finished[0] = true);
      awaitDream(() -> slides.frame.current != null || finished[0]);
      assert !finished[0] : "Empty film library should fall back to offline NASA";
      Bitmap first = slides.frame.current;
      for (int height : new int[] {720, 1080}) {
        int width = height * 16 / 9;
        slides.layout(0, 0, width, height);
        Bitmap screen = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        slides.draw(new Canvas(screen));
        assert screen.getPixel(width / 2, height / 2) != 0xff201e1c;
      }
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(30));
      awaitDream(() -> slides.frame.current != first);
      assert slides.frame.outgoing == null;
      slides.stop();
      assert slides.frame.current == null;
      prefs.edit().putBoolean("savedOnly", true).commit();
      slides.start(() -> finished[0] = true);
      awaitDream(() -> finished[0]);
      assert slides.frame.current == null : "Do not expose unsaved images";
      slides.start(() -> {throw new AssertionError("Stale session finished");});
      slides.stop();
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      assert slides.frame.current == null;
    } finally {
      slides.stop();
    }
  }

  private static void awaitDream(java.util.function.BooleanSupplier ready) throws Exception {
    for (int i = 0; i < 500 && !ready.getAsBoolean(); i++) {
      Thread.sleep(10);
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    }
    assert ready.getAsBoolean() : "Timed out waiting for system gallery";
  }

  @Test
  public void galleryDissolve() {
    View view = new View(RuntimeEnvironment.getApplication());
    view.layout(0, 0, 320, 180);
    GalleryFrame frame = new GalleryFrame();
    Bitmap wide = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888);
    Bitmap portrait = Bitmap.createBitmap(60, 120, Bitmap.Config.ARGB_8888);
    wide.eraseColor(Color.BLUE);
    portrait.eraseColor(Color.WHITE);
    Bitmap screen = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(screen);
    frame.show(wide, false, false);
    frame.show(portrait, true, true);
    frame.draw(canvas, view, false);
    assert screen.getPixel(0, 0) == Color.BLUE;
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(450));
    frame.draw(canvas, view, false);
    int mid = screen.getPixel(160, 90);
    assert Color.red(mid) > 110 && Color.red(mid) < 145 && Color.blue(mid) == 255;
    Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(450));
    frame.draw(canvas, view, false);
    assert frame.outgoing == null && screen.getPixel(0, 0) == 0xff201e1c;
    assert screen.getPixel(160, 90) == Color.WHITE;
    frame.draw(canvas, view, true);
    assert Color.red(screen.getPixel(160, 90)) < 200;
  }

  @Test
  public void frostTracksWallpaper() {
    Frost frost = new Frost();
    Bitmap b = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888);
    b.eraseColor(Color.BLUE);
    Bitmap first = frost.from(b);
    assert first.getPixel(0, 0) == Color.BLUE;
    int tint = Color.alpha(frost.tint);
    assert frost.from(b) == first;
    b.eraseColor(Color.WHITE);
    assert frost.from(b).getPixel(95, 53) == Color.WHITE;
    assert Color.alpha(frost.tint) > tint;
    assert frost.from(null) == null;
    int light = frost.today(b, true).getPixel(20, 18);
    b.eraseColor(Color.BLACK);
    assert Color.red(frost.today(b, true).getPixel(20, 18)) < Color.red(light);
    assert frost.today(b, false) != frost.today(b, true);
  }

  @Test
  public void artworkCache() throws Exception {
    File root = new File(System.getProperty("preview.dir"), "test-cache");
    String bucket = java.util.UUID.randomUUID().toString();
    ArtworkCache cache = new ArtworkCache(root, bucket, 8, 1);
    Bitmap bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
    int[] loads = {0};
    ArtworkCache.Download download =
        () -> {
          loads[0]++;
          return new byte[6];
        };
    assert cache.load("team", download, data -> bitmap) == bitmap;
    ArtworkCache reopened = new ArtworkCache(root, bucket, 8, 1);
    assert reopened.load("team", download, data -> bitmap) == bitmap && loads[0] == 1;
    File folder = new File(root, bucket);
    assert folder.listFiles()[0].setLastModified(1);
    assert reopened.load("team", download, data -> bitmap) == bitmap && loads[0] == 2;
    assert reopened.load("other", download, data -> bitmap) == bitmap
        && folder.listFiles().length == 1;
    assert reopened.load("invalid", download, data -> null) == null
        && folder.listFiles().length == 1;
    assert reopened.load("other", download, data -> bitmap) == bitmap && loads[0] == 4;
    for (File file : folder.listFiles()) file.delete();
    folder.delete();
  }

  @Test
  public void showcase() throws Exception {
    for (int height : new int[] {720, 1080}) {
      Home h = Robolectric.buildActivity(Home.class).get();
      h.prefs = h.getSharedPreferences("showcase", 0);
      h.library = new Library(h);
      h.launcher = new LauncherView(h);
      h.getAssets()
          .getClass()
          .getMethod("addAssetPath", String.class)
          .invoke(
              h.getAssets(),
              new File(System.getProperty("preview.dir"), "assets.jar").getCanonicalPath());
      h.catalog = new Catalog(h);
      h.scene = new SceneView(h);
      try {
        new Showcase(h, height).run();
      } finally {
        h.launcher.destroy();
        h.scene.destroy();
        h.library.close();
        h.background.shutdown();
        h.lookups.shutdown();
        h.photos.shutdown();
      }
    }
  }

  @Test
  public void combinedSports() throws Exception {
    Home home = Robolectric.buildActivity(Home.class).get();
    long now = System.currentTimeMillis() / 1000;
    home.getSharedPreferences("slates", 0).edit().putLong("retry", now + 60).commit();
    File dir = new File(home.getCacheDir(), "slates");
    dir.mkdirs();
    String date =
        java.time.LocalDate.now(java.time.ZoneId.of("America/New_York"))
            .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
    for (String league : new String[] {"nba", "nhl"}) {
      JSONObject data =
          new JSONObject()
              .put("league", league)
              .put("date", date)
              .put("generated_at", java.time.Instant.ofEpochSecond(now).toString());
      JSONObject game =
          new JSONObject(
              "{id:'42',state:'pre',away:{abbr:'VIS',name:'Visitors'},home:{abbr:'OKC',name:'Home'}}");
      game.put("start", java.time.Instant.ofEpochSecond(now + 1800).toString());
      data.put("games", new JSONArray().put(game));
      java.nio.file.Files.write(
          new File(dir, "slate?league=" + league + "&date=" + date).toPath(),
          data.toString().getBytes("UTF-8"));
    }
    JSONArray games =
        new BallFeed(home)
            .games(
                java.util.Arrays.asList(Sports.OKC, "be|Hockey|nhl|current|OKC|Home|NHL"),
                "",
                false,
                7)
            .getJSONArray("events");
    assert games.length() == 2;
    assert !games.getJSONObject(0).getString("id").equals(games.getJSONObject(1).getString("id"));
    assert !games
        .getJSONObject(0)
        .getString("team")
        .equals(games.getJSONObject(1).getString("team"));
    File bad = new File(dir, "slate?league=nhl&date=" + date);
    java.nio.file.Files.write(bad.toPath(), "{bad".getBytes("UTF-8"));
    JSONArray remaining =
        new BallFeed(home)
            .games(
                java.util.Arrays.asList(Sports.OKC, "be|Hockey|nhl|current|OKC|Home|NHL"),
                "",
                false,
                7)
            .getJSONArray("events");
    assert remaining.length() == 1;
    assert remaining.getJSONObject(0).getString("id").startsWith("be:nba:");
    assert !bad.exists();
    home.background.shutdown();
    home.lookups.shutdown();
  }

  @Test
  public void displayDecodeFitsLandscapeAndPortrait() throws Exception {
    Home home = Robolectric.buildActivity(Home.class).get();
    for (int[] size : new int[][] {{2560, 1440, 1280, 720}, {1200, 1800, 480, 720}}) {
      Bitmap original = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
      File file = new File(home.getFilesDir(), "wall.jpg");
      try (FileOutputStream out = new FileOutputStream(file)) {
        assert original.compress(Bitmap.CompressFormat.JPEG, 95, out);
      }
      // Robolectric's native backend can emulate HARDWARE with software pixels.
      Bitmap probe = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
      Bitmap copy = probe.copy(Bitmap.Config.HARDWARE, false);
      boolean supportsHardware = copy != null && copy.getConfig() == Bitmap.Config.HARDWARE;
      if (copy != null) copy.recycle();
      probe.recycle();
      original.recycle();
      Gallery.Image image = new Gallery.Image(new JSONObject("{filename:'wall.jpg'}")
          .put("width", size[0]).put("height", size[1]));
      for (boolean gpu : new boolean[] {false, true}) {
        Bitmap result = Pictures.display(home, image, 1280, gpu);
        assert result.getWidth() == size[2] && result.getHeight() == size[3];
        if (gpu && supportsHardware) assert result.getConfig() == Bitmap.Config.HARDWARE;
        else assert result.getConfig() == Bitmap.Config.ARGB_8888;
        result.recycle();
      }
    }
  }

  @Test
  public void relatedLimitsExcludeImportsAndFavorites() throws Exception {
    Home home = Robolectric.buildActivity(Home.class).get();
    Library library = new Library(home);
    android.database.sqlite.SQLiteDatabase db =
        (android.database.sqlite.SQLiteDatabase) field(library, "db").get(library);
    File dir = home.getFilesDir();
    for (int i = 1; i <= 15; i++) {
      String name = i + "-abc.jpg";
      new File(dir, name).createNewFile();
      db.execSQL("INSERT INTO images(image_id,filename,provider,added_at) VALUES(?,?,?,?)",
          new Object[] {"p" + i, name, "tmdb", i});
    }
    db.execSQL("INSERT INTO favorites VALUES('p14',123)");
    java.nio.file.Files.write(new File(dir, "movies.json").toPath(),
        "[['Imported','','','','15-abc.jpg']]".getBytes("UTF-8"));
    // The oldest poster is still on screen while its related results load.
    library.trimRelated("1-abc.jpg");
    assert new File(dir, "1-abc.jpg").exists();
    library.trimRelated("15-abc.jpg");
    assert !new File(dir, "1-abc.jpg").exists();
    assert new File(dir, "2-abc.jpg").exists();
    for (int i = 7; i <= 13; i++)
      try (RandomAccessFile file = new RandomAccessFile(new File(dir, i + "-abc.jpg"), "rw")) {
        file.setLength(10L << 20);
      }
    library.trimRelated("15-abc.jpg");
    assert !new File(dir, "7-abc.jpg").exists();
    assert new File(dir, "8-abc.jpg").exists();
    JSONArray art = new JSONArray();
    for (int i = 1; i <= 6; i++) {
      String name = "art-met-" + i + "-" + String.format("%064d", i) + ".jpg";
      try (RandomAccessFile file = new RandomAccessFile(new File(dir, name), "rw")) {
        file.setLength(8L << 20);
      }
      art.put(new JSONObject().put("filename", name).put("image_id", "a" + i));
    }
    db.execSQL("INSERT INTO favorites VALUES('a1',123)");
    java.nio.file.Files.write(new File(dir, "related.json").toPath(), art.toString().getBytes("UTF-8"));
    library.trimRelated(art.getJSONObject(1).getString("filename"));
    for (int i = 0; i < 6; i++)
      assert new File(dir, art.getJSONObject(i).getString("filename")).exists() == (i != 2);
    library.clearDownloads();
    assert new File(dir, art.getJSONObject(0).getString("filename")).exists();
    assert !new File(dir, art.getJSONObject(5).getString("filename")).exists();
    assert new File(dir, "14-abc.jpg").exists() && new File(dir, "15-abc.jpg").exists();
    assert !new File(dir, "13-abc.jpg").exists();
    library.close();
  }

  @Test
  public void backdropCache() throws Exception {
    Home h = Robolectric.buildActivity(Home.class).get();
    Library library = new Library(h);
    android.database.sqlite.SQLiteDatabase db =
        (android.database.sqlite.SQLiteDatabase) field(library, "db").get(library);
    for (int i = 1; i <= 28; i++) {
      String name = i + "-abc.jpg";
      new File(h.getFilesDir(), name).createNewFile();
      db.execSQL(
          "INSERT INTO images(image_id,filename,provider,added_at) VALUES(?,?,?,?)",
          new Object[] {"id" + i, name, i == 1 ? "tmdb" : "tmdb-live", i});
    }
    db.execSQL("INSERT INTO favorites VALUES('id2',123)");
    library.trimBackdrops(new JSONArray("[['Imported','','','','3-abc.jpg']]"));
    assert !new File(h.getFilesDir(), "4-abc.jpg").exists();
    Gallery gallery = new Gallery(library, false);
    gallery.select(Gallery.CINEMA);
    assert gallery.ids.size() == 26 && gallery.ids.contains("id2") && gallery.ids.contains("id3");
    assert !gallery.ids.contains("id1") && !gallery.ids.contains("id4");
    assert new File(h.getFilesDir(), "1-abc.jpg").exists();
    assert gallery.saved.size() == 1;
    new File(h.getFilesDir(), "iss073e0604445.jpg").createNewFile();
    library.addNasa(
        "orbit", "iss073e0604445.jpg", "/image/iss073e0604445", "Okavango Delta", 1920, 1280);
    Gallery updated = new Gallery(library, false);
    assert updated.ids.size() == 26 && !updated.ids.contains("orbit");
    updated.select(Gallery.NASA);
    assert updated.ids.size() == 1 && updated.ids.get(0).equals("orbit");
    assert updated.slides.get(0).nasa && !updated.slides.get(0).bundled;
    assert updated.rotationIds().isEmpty();
    for (int i = 0; i < 3; i++) {
      updated.slides.add(
          new Gallery.Image(
              new JSONObject()
                  .put("provider", "nasa")
                  .put("image_id", "live" + i)
                  .put("added_at", 100 + i)));
    }
    updated.slides.add(new Gallery.Image(new JSONObject("{provider:'nasa',image_id:'bundled'}")));
    assert updated.rotationIds().size() == 4 && !updated.rotationIds().contains("bundled");
    updated.select(Gallery.ART);
    assert updated.ids.isEmpty();
    JSONArray paintings = new JSONArray();
    for (int i = 1; i <= 15; i++) {
      String name = "art-met-" + i + "-" + String.format("%064d", i) + ".jpg";
      new File(h.getFilesDir(), name).createNewFile();
      paintings.put(new JSONObject().put("filename", name).put("image_id", "id" + i));
    }
    java.nio.file.Files.write(
        new File(h.getFilesDir(), "daily.json").toPath(), paintings.toString().getBytes("UTF-8"));
    java.nio.file.Files.write(
        new File(h.getFilesDir(), "art.json").toPath(),
        new JSONArray().put(paintings.get(0)).toString().getBytes("UTF-8"));
    java.nio.file.Files.write(
        new File(h.getFilesDir(), "movies.json").toPath(),
        "[['Imported','','','','3-abc.jpg']]".getBytes("UTF-8"));
    library.trimBackdrops(library.manifest("movies.json"));
    for (int i = 0; i < 15; i++)
      assert new File(h.getFilesDir(), paintings.getJSONObject(i).getString("filename")).exists()
          == (i != 2);
    File imports = new File(h.getFilesDir(), "movies.json");
    java.nio.file.Files.write(imports.toPath(), "[".getBytes("UTF-8"));
    try {
      library.clearDownloads();
      throw new AssertionError("Unreadable import manifest must prevent cleanup");
    } catch (JSONException expected) {
      assert new File(h.getFilesDir(), "3-abc.jpg").exists();
      assert new File(h.getFilesDir(), "16-abc.jpg").exists();
    }
    java.nio.file.Files.write(
        imports.toPath(), "[[\"Imported\",\"\",\"\",\"\",\"3-abc.jpg\"]]".getBytes("UTF-8"));
    library.clearDownloads();
    for (int i = 1; i <= 28; i++)
      assert new File(h.getFilesDir(), i + "-abc.jpg").exists() == (i == 2 || i == 3);
    assert new File(h.getFilesDir(), paintings.getJSONObject(0).getString("filename")).exists();
    library.close();
    h.lookups.shutdown();
    h.background.shutdown();
  }

  @Test
  public void manageApps() throws Exception {
    Home h = Robolectric.buildActivity(Home.class).get();
    h.prefs = h.getSharedPreferences("apps", 0);
    h.prefs.edit().putBoolean("reduceMotion", true).apply();
    h.library = new Library(h);
    h.launcher = new LauncherView(h);
    h.getAssets()
        .getClass()
        .getMethod("addAssetPath", String.class)
        .invoke(
            h.getAssets(),
            new File(System.getProperty("preview.dir"), "assets.jar").getCanonicalPath());
    h.catalog = new Catalog(h);
    h.scene = new SceneView(h);
    JSONObject rules = (JSONObject) field(h.catalog, "rules").get(h.catalog);
    java.util.Map<String, Catalog.Tile> installed =
        (java.util.Map<String, Catalog.Tile>) field(h.catalog, "installed").get(h.catalog);
    for (int i = 0; i < 8; i++) {
      Catalog.Tile item = new Catalog.Tile("test." + i, "App " + i, 1, rules);
      installed.put(item.id, item);
    }
    h.catalog.readPins();
    LauncherView l = h.launcher;
    SceneView v = h.scene;
    assert l.focus.apps() == 8;
    assert l.dock[0].wanted && !l.tiles[7].wanted;
    l.navigate("ArrowDown", false);
    assert l.tiles[7].wanted;
    l.navigate("Escape", false);
    assert !l.tiles[7].wanted;
    l.focus.index = 6;
    l.focus.dock = 3;
    l.focus.grid = true;
    android.content.SharedPreferences.Editor saved = h.prefs.edit();
    l.remember(saved);
    saved.commit();
    LauncherView restored = new LauncherView(h);
    assert restored.focus.grid : "Grid background must be ready before discovery";
    restored.catalog(l.tiles, l.dock);
    assert restored.focus.grid && restored.focus.index == 6 && restored.focus.dock == 3;
    restored.destroy();
    l.focus.dock = l.focus.index = 0;
    l.focus.grid = false;
    l.prepare();
    FocusMotion motion = new FocusMotion();
    RectF left = new RectF(0, 0, 10, 10), right = new RectF(100, 0, 110, 10);
    h.prefs.edit().putBoolean("reduceMotion", false).apply();
    assert motion.follow(l, left, 100).equals(left);
    assert motion.follow(l, right, 100).equals(left);
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(40));
    float middle = motion.follow(l, right, 100).left;
    assert middle > 0 && middle < 100;
    assert motion.follow(l, left, 100).left == middle;
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(110));
    assert motion.follow(l, left, 100).equals(left);
    h.prefs.edit().putBoolean("reduceMotion", true).apply();
    assert motion.follow(l, right, 100).equals(right);
    v.key("ArrowLeft", false);
    assert v.page.screen == SceneView.Screen.LIVE;
    v.back();
    v.key("ArrowUp", false);
    assert v.page.screen == SceneView.Screen.WALLPAPER && v.page.quiet;
    v.back();
    for (int i = 0; i < 6; i++) v.key("ArrowRight", false);
    v.key("ArrowRight", true);
    assert v.page.screen == SceneView.Screen.HOME && l.focus.dock == 6;
    v.key("ArrowRight", false);
    assert v.page.screen == SceneView.Screen.MENU && v.page.labels.size() == 8;
    capture(v, "quick");
    for (int i = 0; i < 7; i++) v.key("ArrowDown", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.SETTINGS;
    v.key("Escape", false);
    assert v.page.quick() && v.page.index == 7;
    for (int i = 0; i < 7; i++) v.key("ArrowUp", false);
    v.key("Enter", false);
    assert h.prefs.getInt("delay", -1) == 60;
    v.key("ArrowLeft", false);
    assert v.page.screen == SceneView.Screen.HOME && l.focus.dock == 6;
    v.key("Escape", false);
    v.key("ArrowDown", false);
    h.dispatchKeyEvent(new android.view.KeyEvent(0, 22));
    assert l.focus.index == 1 && l.holding("ArrowRight");
    ((Runnable) field(l, "scroll").get(l)).run();
    assert l.focus.index == 2;
    h.dispatchKeyEvent(new android.view.KeyEvent(1, 22));
    ((Runnable) field(l, "scroll").get(l)).run();
    assert l.focus.index == 2 && !l.holding("ArrowRight");
    capture(l, "appGrid");
    v.layout(0, 0, 1280, 720);
    Bitmap frame = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
    v.draw(new Canvas(frame));
    assert Color.alpha(frame.getPixel(50, 50)) == 255;
    v.key("ArrowRight", false);
    Runnable scroll = (Runnable) field(l, "scroll").get(l);
    scroll.run();
    assert l.focus.index == 4;
    scroll.run();
    long edge = field(l, "edgeAt").getLong(l);
    assert edge != 0 && l.focus.index == 4;
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(70));
    scroll.run();
    assert field(l, "edgeAt").getLong(l) == edge;
    l.stopScroll();
    l.focus.index = 0;
    v.key("Hold", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    assert l.focus.grid;
    v.key("ArrowDown", false);
    assert l.tiles[5].id.equals("test.0");
    v.key("Escape", false);
    assert l.tiles[0].id.equals("test.0") && l.focus.grid;
    l.move(l.tiles[0]);
    v.key("ArrowDown", false);
    v.key("ArrowRight", false);
    v.key("ArrowRight", false);
    assert l.focus.index == 7;
    v.key("Enter", false);
    h.catalog.readPins();
    assert l.tiles[7].id.equals("test.0");
    v.key("m", false);
    assert v.page.screen == SceneView.Screen.MENU;
    for (int i = 0; i < 3; i++) v.key("ArrowDown", false);
    v.key("Enter", false);
    h.catalog.readPins();
    assert l.focus.apps() == 7 && h.catalog.hidden().size() == 1;
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.SETTINGS;
    v.key("ArrowDown", false);
    v.key("ArrowRight", false);
    v.key("ArrowDown", false);
    capture(v, "appSettings");
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.MENU;
    capture(v, "hidden");
    v.key("Enter", false);
    assert h.catalog.hidden().isEmpty() && l.tiles[7].id.equals("test.0");
    v.key("ArrowDown", false);
    v.key("Enter", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    h.catalog.readPins();
    assert l.tiles[0].id.equals("test.0") && l.tiles[7].id.equals("test.7");
    h.catalog.pin(l.tiles[4], true);
    assert l.dock[0].id.equals("test.4") && l.tiles[4].id.equals("test.4");
    v.key("ArrowUp", false);
    v.key("ArrowUp", false);
    v.key("Enter", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    v.key("ArrowLeft", false);
    v.key("Enter", false);
    h.catalog.readPins();
    assert l.tiles[0].id.equals("test.1");
    v.key("ArrowDown", false);
    for (int i = 0; i < 3; i++) v.key("ArrowRight", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.SETTINGS;
    v.key("Escape", false);
    assert v.page.screen == SceneView.Screen.HOME && l.focus.grid;
    l.focus.dock = l.focus.allApps();
    for (int i = 0; i < 500; i++) {
      v.key("Escape", false);
      v.key("ArrowDown", false);
      assert l.focus.grid && l.focus.index == 8;
    }
    h.catalog = new Catalog(h);
    ((java.util.Map<String, Catalog.Tile>) field(h.catalog, "installed").get(h.catalog))
        .putAll(installed);
    h.catalog.readPins();
    assert l.tiles[0].id.equals("test.1") && l.tiles[1].id.equals("test.0");
    assert l.dock[0].id.equals("test.4");
    Catalog.Tile member = l.tiles[4];
    h.catalog.customize("folder.", member, "Games");
    assert l.tiles[4].members.get(0) == member;
    assert l.dock[0] == member;
    v.key("Escape", false);
    l.focus.dock = 1;
    v.key("ArrowDown", false);
    assert l.tiles[l.focus.index] == l.dock[1];
    v.key("ArrowUp", false);
    assert !l.focus.grid && l.focus.dock == 1;
    v.key("ArrowLeft", false);
    v.key("ArrowDown", false);
    assert l.focus.index == 4;
    v.key("Enter", false);
    assert v.page.title.equals("Games");
    v.back();
    h.catalog.customize("folder.", member, "");
    h.catalog.customize("label.", member, "New name");
    h.catalog.customize("icon.", member, "monitor");
    assert member.name.equals("New name") && member.asset.equals("symbols/monitor.svg");
    h.prefs.edit().putString("tmdb.sealed", "fixture").putString("service", "private").apply();
    Maintenance maintenance = new Maintenance(v);
    maintenance.snapshot(false);
    assert !h.getSharedPreferences("localBackup", 0).contains("tmdb.sealed");
    assert !h.getSharedPreferences("localBackup", 0).contains("service");
    h.prefs.edit().remove("label." + member.id).putString("tmdb.sealed", "new").apply();
    maintenance.snapshot(true);
    assert h.prefs.getString("label." + member.id, "").equals("New name");
    assert h.prefs.getString("tmdb.sealed", "").equals("new");
    h.launcher.destroy();
    v.destroy();
    h.library.close();
    h.background.shutdown();
    h.lookups.shutdown();
  }

  @Test
  public void missingPoster() throws Exception {
    Home h = Robolectric.buildActivity(Home.class).get();
    CinemaFeed feed = new CinemaFeed(h, 0, () -> false, null);
    for (int i = 1; i <= 2; i++) {
      JSONObject row = new JSONObject("{title:'4',updated:1,providers:[],added:[],trailers:[]}");
      row.put("id", i).put("date", java.time.LocalDate.now(CinemaFeed.ZONE).toString());
      if (i == 2) row.put("poster_path", "/valid.jpg");
      ((java.util.Map<Integer, CinemaMovie>) field(feed, "movies").get(feed))
          .put(i, new CinemaMovie(row));
      ((java.util.Set<Integer>) field(feed, "roster").get(feed)).add(i);
    }
    CinemaFeed.Snapshot snapshot = new CinemaFeed.Snapshot(feed, "", 0);
    assert snapshot.tabs.get(0).size() == 2;
    assert snapshot.radar.size() == 1 && snapshot.radar.get(0).id == 2;
    h.background.shutdown();
    h.lookups.shutdown();
  }

  @Test
  public void dashboard() throws Exception {
    Home h = Robolectric.buildActivity(Home.class).get();
    h.prefs = h.getSharedPreferences("test", 0);
    h.prefs.edit().putBoolean("reduceMotion", true).apply();
    h.library = new Library(h);
    h.launcher = new LauncherView(h);
    h.getAssets()
        .getClass()
        .getMethod("addAssetPath", String.class)
        .invoke(
            h.getAssets(),
            new File(System.getProperty("preview.dir"), "assets.jar").getCanonicalPath());
    h.catalog = new Catalog(h);
    h.scene = new SceneView(h);
    SceneView v = h.scene;
    v.page = new SceneView.Page(SceneView.Screen.LIVE);
    v.dashboard.visible = true;
    v.forecastCity = "Toronto";
    Bitmap blank = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888);
    v.layout(0, 0, 1280, 720);
    for (int mask = 0; mask < 8; mask++) {
      DashboardFocus f = v.dashboard.f;
      f.configure((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0);
      f.reset();
      v.draw(new Canvas(blank));
      assert f.enabled(f.tab);
      assert f.card == (f.art ? DashboardFocus.Card.ART : DashboardFocus.Card.SPOTLIGHT);
    }
    v.updated = System.currentTimeMillis();
    v.forecast =
        new JSONObject(
            "{current:{temperature_2m:11,weather_code:2,apparent_temperature:8},daily:{time:["
                + v.updated / 1000
                + "],temperature_2m_min:[7],temperature_2m_max:[15],snowfall_sum:[0]}}");
    v.gallery = new Gallery(h.library, false);
    v.gallery.art.add(
        new Gallery.Image(
            new JSONObject("{image_id:'x',work_id:'x',title:'Evening',artist:'Test artist'}")));
    v.forecast
        .getJSONObject("daily")
        .put("sunrise", new JSONArray().put(v.updated / 1000))
        .put("sunset", new JSONArray().put(v.updated / 1000));
    Sky sky = v.dashboard.sky;
    assert Sky.weatherIcon(0, false).equals("moon") && Sky.weatherIcon(0, true).equals("sun");
    Bitmap padded = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
    assert Sports.normalizeLogo(padded) == null;
    new Canvas(padded).drawRect(10, 25, 90, 75, new Paint());
    Bitmap trimmed = Sports.normalizeLogo(padded);
    assert trimmed.getWidth() == 112 && trimmed.getHeight() == 112;
    assert Color.alpha(trimmed.getPixel(56, 56)) == 255
        && Color.alpha(trimmed.getPixel(56, 12)) == 0;
    Bitmap square = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888);
    square.eraseColor(Color.WHITE);
    Bitmap balanced = Sports.normalizeLogo(square);
    int diff = 0;
    for (int y = 0; y < 112; y++)
      for (int x = 0; x < 112; x++)
        diff += Color.alpha(balanced.getPixel(x, y)) - Color.alpha(trimmed.getPixel(x, y));
    assert Math.abs(diff) < 255 * 160;
    assert Sports.logoPath("nba", "OKC").equals("/i/teamlogos/nba/500/okc.png");
    assert Sports.logoPath("nba", "../").isEmpty();
    java.util.Map<String, Bitmap> symbols =
        (java.util.Map<String, Bitmap>) field(sky, "symbols").get(sky);
    for (String icon : new String[] {"sunrise", "sunset", "cloud-sun", "cloud-moon"})
      symbols.put(icon, sky.renderSymbol(icon));
    capture(v, "live");
    JSONObject online = v.forecast;
    v.forecast = null;
    capture(v, "todayOffline");
    v.forecast = online;
    v.key("Enter", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.WEATHER;
    capture(v, "weatherDetail");
    v.forecast
        .getJSONObject("daily")
        .put("sunrise", new JSONArray().put(v.updated / 1000 - 18000))
        .put("sunset", new JSONArray().put(v.updated / 1000 + 10800));
    assert v.page.daylight != null;
    capture(v, "daylight");
    v.dashboard.visible = true;
    v.key("Escape", false);
    v.dashboard.visible = true;
    v.dashboard.f.reset();
    v.key("ArrowRight", false);
    assert v.page.screen == SceneView.Screen.LIVE && v.dashboard.f.tab == 1;
    capture(v, "cinema");
    v.key("Enter", false);
    assert v.dashboard.f.mode == DashboardFocus.Mode.CONTENT;
    h.prefs.edit().putString("tmdb.sealed", "fixture").commit();
    CinemaFeed feed = new CinemaFeed(h, 0, () -> false, null);
    set(v.dashboard.cinema, "snapshot", new CinemaFeed.Snapshot(feed, "", 0));
    for (int i = 0; i < 3; i++) v.key("ArrowRight", false);
    assert field(v.dashboard.cinema, "category").getInt(v.dashboard.cinema) == 3;
    capture(v, "watchlist");
    JSONObject row =
        new JSONObject(
            "{id:7,title:'The Grand Budapest Hotel',updated:1,providers:[],added:[],trailers:[]}");
    ((java.util.Map<Integer, CinemaMovie>) field(feed, "movies").get(feed))
        .put(7, new CinemaMovie(row));
    ((java.util.Set<Integer>) field(feed, "watch").get(feed)).add(7);
    set(v.dashboard.cinema, "snapshot", new CinemaFeed.Snapshot(feed, "", 0));
    capture(v, "savedFilms");
    for (int i = 1; i <= 2; i++) {
      row.put("id", i)
          .put("poster_path", "/poster" + i + ".jpg")
          .put("date", java.time.LocalDate.now(CinemaFeed.ZONE).toString());
      ((java.util.Map<Integer, CinemaMovie>) field(feed, "movies").get(feed))
          .put(i, new CinemaMovie(row));
      ((java.util.Set<Integer>) field(feed, "roster").get(feed)).add(i);
    }
    set(v.dashboard.cinema, "snapshot", new CinemaFeed.Snapshot(feed, "", 0));
    v.dashboard.f.tab = 0;
    v.dashboard.f.card = DashboardFocus.Card.SPOTLIGHT;
    v.key("ArrowDown", false);
    v.key("ArrowRight", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.CINEMA && v.page.source == 2;
    v.back();
    v.dashboard.visible = true;
    v.dashboard.f.tab = 1;
    v.page = new SceneView.Page(SceneView.Screen.CINEMA);
    v.page.source = 7;
    capture(v, "watchlistAction");
    v.page = new SceneView.Page(SceneView.Screen.LIVE);
    h.prefs.edit().remove("tmdb.sealed").commit();
    v.key("Escape", false);
    assert v.dashboard.f.mode == DashboardFocus.Mode.TABS && v.dashboard.f.tab == 1;
    v.key("Escape", false);
    v.key("ArrowRight", false);
    v.key("ArrowRight", false);
    assert v.page.screen == SceneView.Screen.LIVE && v.dashboard.f.tab == 2;
    Sports sports = v.dashboard.sports;
    long now = System.currentTimeMillis() / 1000;
    set(sports, "backend", "direct");
    set(
        sports,
        "events",
        java.util.Arrays.asList(
            new SportEvent(
                "later",
                "NHL",
                "club",
                "Ottawa Senators at Toronto Maple Leafs",
                now + 90000,
                now,
                0,
                0,
                "scheduled",
                "",
                ""),
            new SportEvent(
                "past",
                "NBA",
                "club",
                "Celtics at Thunder",
                now - 86400,
                now,
                now - 80000,
                0,
                "final",
                "105 – 112",
                ""),
            new SportEvent(
                "next",
                "NBA",
                "club",
                "Thunder at Knicks",
                now + 5400,
                now,
                0,
                0,
                "scheduled",
                "",
                ""),
            new SportEvent(
                "third",
                "Premier League",
                "club",
                "Arsenal at Chelsea",
                now + 190000,
                now,
                0,
                0,
                "scheduled",
                "",
                "")));
    capture(v, "sports");
    v.key("ArrowUp", false);
    assert field(sports, "cursor").get(sports).equals("past");
    capture(v, "scores");
    sports.toggleScores();
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.SPORTS;
    capture(v, "spoiler");
    v.dashboard.visible = true;
    v.key("Enter", false);
    assert field(sports, "revealed").get(sports) == v.page;
    capture(v, "result");
    v.key("ArrowDown", false);
    assert v.page.index == 1;
    v.key("Enter", false);
    assert v.page.title.equals("next") && field(sports, "revealed").get(sports) == null;
    v.key("Escape", false);
    assert field(sports, "revealed").get(sports) == null;
    v.dashboard.visible = true;
    sports.toggleScores();
    v.key("ArrowDown", false);
    assert field(sports, "cursor").get(sports).equals("next");
    v.key("Escape", false);
    assert v.dashboard.f.mode == DashboardFocus.Mode.TABS && v.dashboard.f.tab == 2;
    v.key("ArrowDown", false);
    v.key("ArrowUp", false);
    v.key("ArrowUp", true);
    assert v.dashboard.f.mode == DashboardFocus.Mode.TABS && v.dashboard.f.tab == 2;
    v.key("Escape", false);
    assert v.dashboard.f.tab == 0;

    v.key("Enter", false);
    assert v.dashboard.f.card == DashboardFocus.Card.ART;
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.PHOTO && v.page.quiet && v.current().art;
    v.key("Escape", false);
    assert v.page.screen == SceneView.Screen.LIVE;
    v.dashboard.visible = true;
    v.key("ArrowUp", false);
    assert v.dashboard.f.card == DashboardFocus.Card.TEAMS;

    v.page = new SceneView.Page(SceneView.Screen.PHOTO);
    v.page.images =
        java.util.Arrays.asList(
            new Gallery.Image(new JSONObject("{image_id:'1',title:'Demo'}")),
            new Gallery.Image(new JSONObject("{image_id:'2',title:'Study'}")));
    set(v, "focused", true);
    set(v, "resumed", true);
    v.key("Hold", false);
    assert v.loadingSince != 0;
    capture(v, "spinner");
    v.key("ArrowRight", false);
    assert v.loadingSince == 0 && v.page.index == 1;
    v.key("Hold", false);
    v.key("Escape", false);
    assert v.loadingSince == 0 && v.page.screen == SceneView.Screen.HOME;
    v.loadingSince = 1;
    v.windowFocus(false);
    assert v.loadingSince == 0;
    v.loadingSince = 1;
    v.pause();
    assert v.loadingSince == 0;
    v.gallery = new Gallery(h.library, false);
    v.gallery.select(Gallery.NASA);
    v.source = Gallery.NASA;
    v.key("m", false);
    assert v.page.screen == SceneView.Screen.SETTINGS;
    capture(v, "settings");
    v.key("ArrowRight", false);
    v.key("Enter", false);
    assert v.page.images.size() == 3 && v.page.index == Gallery.NASA;
    v.key("ArrowUp", false);
    v.key("ArrowDown", false);
    capture(v, "sources");
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.HOME && v.gallery.slides.size() == 12;
    assert h.prefs.getInt("wallpapers", -1) == Gallery.NASA;
    ((android.util.LruCache<String, Bitmap>) field(v.pictures, "full").get(v.pictures))
        .put(v.wallpaper().file, Pictures.decode(h, v.wallpaper(), v.getWidth(), false));
    capture(v, "homeType");
    Gallery.Image hiddenWallpaper = v.wallpaper();
    for (int i = 0; i < 30; i++) {
      v.key("ArrowUp", false);
      assert v.page.screen == SceneView.Screen.WALLPAPER;
      v.idle = i % 2 == 0;
      v.key("ArrowDown", false);
      v.key("ArrowDown", true);
      assert v.page.screen == SceneView.Screen.HOME && !v.idle && !h.launcher.focus.grid;
      assert v.wallpaper() == hiddenWallpaper;
    }
    v.key("ArrowUp", false);
    v.key("m", false);
    assert v.page.screen == SceneView.Screen.MENU;
    v.key("ArrowDown", false);
    v.key("Enter", false);
    assert !v.gallery.ids.contains(hiddenWallpaper.id) && v.wallpaper() != hiddenWallpaper;
    v.changeFilter(false, java.util.Collections.emptySet());
    assert v.gallery.ids.contains(hiddenWallpaper.id);
    v.gallery.saved.add(hiddenWallpaper);
    v.changeFilter(true, java.util.Collections.emptySet());
    assert v.favoritesOnly() && v.wallpaper() == hiddenWallpaper && v.gallery.slides.size() == 1;
    v.changeFilter(false, java.util.Collections.emptySet());
    v.gallery.saved.clear();
    v.back();
    android.content.SharedPreferences daily = h.getSharedPreferences("daily", 0);
    daily.edit().putString("nasa", java.time.LocalDate.now().toString()).commit();
    set(v, "resumed", true);
    v.selectSource(Gallery.NASA);
    assert !daily.contains("attempt")
        && !daily.contains("cinema.attempt")
        && !daily.contains("nasa.attempt");
    set(v, "resumed", false);
    for (int i = 0; i < 15; i++) {
      assert v.wallpaper().nasa;
      v.key("Next", false);
    }
    v.key("m", false);
    v.key("ArrowRight", false);
    v.key("ArrowDown", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.SAVED;
    capture(v, "saved");
    v.key("Escape", false);
    v.key("ArrowDown", false);
    v.key("Enter", false);
    assert v.page.screen == SceneView.Screen.LIBRARY;
    // A full NASA page must not evict its own first row while painting the last.
    android.util.LruCache<String, Bitmap> thumbs =
        (android.util.LruCache<String, Bitmap>) field(v.pictures, "small").get(v.pictures);
    for (Gallery.Image image : v.gallery.slides)
      thumbs.put(image.file, Pictures.decode(h, image, v.getWidth(), true));
    for (Gallery.Image image : v.gallery.slides) assert thumbs.get(image.file) != null;
    capture(v, "library");
    int count = thumbs.size();
    for (int i = 0; i < 1000; i++) {
      v.key(i % 2 == 0 ? "ArrowRight" : "ArrowLeft", false);
      assert v.page.index == (i % 2 == 0 ? 1 : 0);
    }
    assert thumbs.size() == count && count <= 6 * 1024 * 1024;
    v.trim();
    assert thumbs.size() == 0;
    assert ((android.util.LruCache<?, ?>) field(v.pictures, "full").get(v.pictures)).size() == 0;
    assert v.painter.frame.current == null;
    assert v.painter.frame.outgoing == null;
    v.key("Escape", false);
    v.key("ArrowLeft", false);
    v.key("ArrowDown", false);
    v.key("ArrowDown", false);
    assert v.page.index == 2;
    v.key("ArrowRight", false);
    capture(v, "liveSettings");
    for (int i = 0; i < 3; i++) v.key("ArrowDown", false);
    v.key("Enter", false);
    assert v.page.title.equals("Visible sections");
    v.key("Enter", false);
    assert !v.dashboard.f.art;
    v.key("Enter", false);
    assert v.dashboard.f.art;
    v.key("Escape", false);
    v.key("Escape", false);
    v.key("Escape", false);
    v.gallery.select(Gallery.CINEMA);
    v.slide = 0;
    for (String id : new String[] {"a", "b"}) {
      v.gallery.slides.add(new Gallery.Image(new JSONObject().put("image_id", id)));
      v.gallery.ids.add(id);
    }
    h.dispatchKeyEvent(new android.view.KeyEvent(0, 90));
    assert v.slide == 1 && v.page.screen == SceneView.Screen.HOME;
    v.idle = true;
    h.dispatchKeyEvent(new android.view.KeyEvent(0, 89));
    assert v.slide == 0 && v.idle;
    v.key("ArrowRight", false);
    assert !v.idle && v.slide == 1;
    v.key("ArrowRight", true);
    assert v.slide == 1;
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(350));
    v.key("ArrowRight", true);
    assert v.slide == 1;
    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(1600));
    v.key("ArrowRight", true);
    assert v.slide == 0;
    v.goHome();
    h.prefs.edit().putString("tmdb.sealed", "test").apply();
    assert v.dashboard.cinema.waitingForCover();
    set(sports, "events", java.util.Collections.emptyList());
    v.page = new SceneView.Page(SceneView.Screen.LIVE);
    capture(v, "cold");
    assert v.dashboard.featuredId.isEmpty();
    v.goHome();
    h.lookups.shutdown();
    h.lookups.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS);
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        .idleFor(java.time.Duration.ofSeconds(1));
    assert v.page.screen == SceneView.Screen.HOME;
    h.launcher.destroy();
    v.destroy();
    h.library.close();
    h.background.shutdown();
  }

  static Field field(Object obj, String key) throws Exception {
    Field f = obj.getClass().getDeclaredField(key);
    f.setAccessible(true);
    return f;
  }

  static void set(Object obj, String key, Object value) throws Exception {
    field(obj, key).set(obj, value);
  }

  static void capture(View v, String name) throws Exception {
    for (int height : new int[] {720, 1080}) {
      int width = height * 16 / 9;
      v.measure(
          View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
      v.layout(0, 0, width, height);
      Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
      v.draw(new Canvas(b));
      try (FileOutputStream out =
          new FileOutputStream(
              new File(System.getProperty("preview.dir"), name + height + ".png"))) {
        b.compress(Bitmap.CompressFormat.PNG, 100, out);
      }
    }
  }
}
