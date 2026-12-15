package ca.qp.afterimage;

import android.graphics.*;
import android.view.View;
import ca.qp.afterimage.Gallery.Image;
import java.util.*;
import org.json.*;

/** The front page stays mounted. Secondary pages retain their selection on Back. */
final class SceneView extends View {
  enum Screen {
    HOME,
    LIVE,
    CINEMA,
    SPORTS,
    WEATHER,
    ASTRONOMY,
    LIBRARY,
    SAVED,
    WALLPAPER,
    PHOTO,
    MORE,
    SETTINGS,
    MENU
  }

  static final class Page {
    final Screen screen;
    int index, first, source;
    List<Image> images;
    String title, note;
    String[] storage;
    boolean more, quiet;
    Daylight daylight;
    final List<String> labels = new ArrayList<>();
    final List<Runnable> actions = new ArrayList<>();

    Page(Screen screen) {
      this.screen = screen;
    }

    boolean quick() {
      return screen == Screen.MENU && "Quick settings".equals(title);
    }

    void add(String label, Runnable action) {
      labels.add(label);
      actions.add(action);
    }
  }

  final Home home;
  final Pictures pictures;
  final History history;
  final Panels panels;
  final Dashboard dashboard;
  Rotation rotation;
  int source;
  final ScenePainter painter;
  private final Weather weather;
  private final Deque<Page> stack = new ArrayDeque<>();
  private final Runnable sleep = this::autoGallery;

  private void autoGallery() {
    if (!resumed || !focused) return;
    if (home.getSystemService(android.media.AudioManager.class).isMusicActive()) {
      resetTimer();
      return;
    }
    gallery();
  }
  private final Runnable preload = this::preload;

  private void preload() {
    if (!idle || wallpaper() == null) return;
    int next = rotation.reserve(gallery.ids, slide);
    if (next >= 0 && next != slide) pictures.get(gallery.slides.get(next), false);
  }

  private final Runnable rotate = () -> advance(1, true);
  private final Runnable hideHeart =
      () -> {
        heart = false;
        invalidate();
      };
  private final Runnable clock = this::tick;
  private boolean resumed;
  private boolean focused;
  boolean idle, heart;
  Gallery gallery;
  int slide;
  Page page = new Page(Screen.HOME);
  JSONObject forecast;
  long updated;
  boolean cached;
  String forecastCity;
  private Page pressed;
  private boolean pressedIdle;
  private long lastSlideAt;
  private int lookup;
  long loadingSince;

  private void cancelLookup() {
    lookup++;
    if (loadingSince != 0) {
      loadingSince = 0;
      invalidate();
    }
  }

  SceneView(Home home) {
    super(home);
    this.home = home;
    pictures = new Pictures(this);
    history = new History(this);
    panels = new Panels(this);
    weather = new Weather(home);
    painter = new ScenePainter(this);
    source = home.prefs.getInt("wallpapers", Gallery.CINEMA);
    rotation = readRotation();
    dashboard = new Dashboard(this);
  }

  private String playedKey() {
    return favoritesOnly() ? "played.saved" : "played." + Gallery.SOURCES[source];
  }

  private String lastKey() {
    return favoritesOnly() ? "last.saved" : "last." + source;
  }

  private Rotation readRotation() {
    return new Rotation(home.prefs.getStringSet(playedKey(), Collections.emptySet()));
  }

  boolean favoritesOnly() {
    return home.prefs.getBoolean("savedOnly", false);
  }

  Set<String> hiddenImages() {
    return home.prefs.getStringSet("hiddenImages", Collections.emptySet());
  }

  private void filterSlides() {
    gallery.select(source, favoritesOnly(), hiddenImages());
    if (gallery.slides.isEmpty() && favoritesOnly()) {
      home.prefs.edit().putBoolean("savedOnly", false).apply();
      gallery.select(source, false, hiddenImages());
      rotation = readRotation();
    }
  }

  void changeFilter(boolean savedOnly, Set<String> hidden) {
    if (gallery == null) return;
    Image previous = wallpaper();
    gallery.select(source, savedOnly, hidden);
    if (gallery.slides.isEmpty()) {
      filterSlides();
      home.notice(savedOnly ? "Save an image first" : "Keep one image in rotation");
      return;
    }
    history.end(null);
    home.prefs
        .edit()
        .putBoolean("savedOnly", savedOnly)
        .putStringSet("hiddenImages", new HashSet<>(hidden))
        .apply();
    rotation = readRotation();
    startRotation(previous);
    if (page.screen == Screen.SETTINGS) panels.refreshSection();
    if (page.screen == Screen.WALLPAPER && wallpaper() != previous) painter.trim();
    redraw();
  }

  void selectSource(int choice) {
    if (gallery == null) return;
    if (gallery.sample(choice) == null) {
      if (choice == Gallery.CINEMA && !MovieToken.configured(home)) {
        panels.token();
        return;
      }
      Image previous = wallpaper();
      home.prefs.edit().putInt("wallpapers", choice).putBoolean("savedOnly", false).apply();
      filterSlides();
      rotation = readRotation();
      startRotation(previous);
      if (home.prefs.getInt("refreshDays", 1) == 0 && resumed)
        DailyPhotos.refresh(home, choice, System.currentTimeMillis(), true);
      else refreshSource();
      home.notice("Waiting for " + Gallery.SOURCES[choice] + " photos");
      goHome();
      return;
    }
    boolean available = false;
    Set<String> hidden = hiddenImages();
    for (Image im : gallery.catalog)
      if (im.matches(choice) && !hidden.contains(im.id)) available = true;
    if (!available) {
      home.notice("Restore hidden images first");
      return;
    }
    history.end(null);
    source = choice;
    home.prefs.edit().putInt("wallpapers", source).putBoolean("savedOnly", false).apply();
    filterSlides();
    refreshSource();
    rotation = readRotation();
    startRotation(null);
    painter.trim();
    goHome();
  }

  private void startRotation(Image previous) {
    rotation.played.retainAll(gallery.ids);
    rotation.automatic = favoritesOnly() ? Collections.emptyList() : gallery.rotationIds();
    rotation.upcoming = null;
    slide = 0;
    if (gallery.slides.isEmpty()) return;
    Image first = gallery.slides.get(0);
    long midnight =
        java.time.LocalDate.now()
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli();
    if (!rotation.automatic.isEmpty()) {
      String newest = rotation.automatic.get(0);
      if (!rotation.played.contains(newest)) rotation.upcoming = newest;
    } else if ((first == gallery.daily || first.added >= midnight)
        && !rotation.played.contains(first.id)) rotation.upcoming = first.id;
    int keep = previous == null ? -1 : gallery.ids.indexOf(previous.id);
    if (keep >= 0) slide = keep;
    else if (rotation.upcoming != null) slide = gallery.ids.indexOf(rotation.upcoming);
    else {
      int last = gallery.ids.indexOf(home.prefs.getString(lastKey(), ""));
      slide = rotation.next(gallery.ids, Math.max(0, last), false, true);
    }
    if (wallpaper().id.equals(rotation.upcoming)) rotation.upcoming = null;
  }

  private int saves;

  void load(boolean index) {
    int version = saves;
    home.background.execute(
        () -> {
          Gallery next = new Gallery(home.library, index);
          home.runOnUiThread(
              () -> {
                if (home.isDestroyed()) return;
                if (version != saves) {
                  load(false);
                  return;
                }
                Image previous = wallpaper();
                boolean coldStart = gallery == null;
                int choice = home.prefs.getInt("wallpapers", source);
                if (choice != source && next.sample(choice) != null) {
                  source = choice;
                  rotation = readRotation();
                }
                if (next.sample(source) == null && !next.catalog.isEmpty()) {
                  source =
                      next.sample(Gallery.ART) != null
                          ? Gallery.ART
                          : next.sample(Gallery.CINEMA) != null ? Gallery.CINEMA : Gallery.NASA;
                  rotation = readRotation();
                }
                gallery = next;
                filterSlides();
                if (coldStart) {
                  int restore = gallery.ids.indexOf(home.prefs.getString("resumeWallpaper", ""));
                  if (restore >= 0) previous = gallery.slides.get(restore);
                }
                startRotation(previous);
                if (index) refreshSource();
                if (page.screen == Screen.SETTINGS) panels.refreshSection();
                if (page.screen == Screen.LIBRARY || page.screen == Screen.SAVED) {
                  int size =
                      page.screen == Screen.LIBRARY ? gallery.slides.size() : gallery.saved.size();
                  page.index = Math.max(0, Math.min(page.index, size - 1));
                  page.first = Grid.firstRow(page.index, 5, page.first, 3);
                }
                redraw();
              });
        });
  }

  boolean night() {
    if (!home.prefs.getBoolean("nightAuto", false)) return home.prefs.getBoolean("night", false);
    return dashboard.sky.night();
  }

  void refreshWeather() {
    weather.refresh(city());
  }

  private static final java.time.format.DateTimeFormatter TIME12 =
      java.time.format.DateTimeFormatter.ofPattern("h:mm a", Locale.US);
  private static final java.time.format.DateTimeFormatter TIME24 =
      java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.US);

  String time(java.time.LocalTime local) {
    return local.format(home.prefs.getBoolean("clock12", false) ? TIME12 : TIME24);
  }

  String city() {
    return home.prefs.getString("city", "Toronto");
  }

  void forecast(String place, JSONObject data, long stamp, boolean stale) {
    if (!place.equals(city())) return;
    forecastCity = place;
    forecast = data;
    updated = stamp;
    cached = stale;
    if (dashboard.visible || home.prefs.getBoolean("nightAuto", false)) invalidate();
  }

  private void refreshSource() {
    if (resumed && gallery != null && !favoritesOnly() && !home.offline())
      DailyPhotos.refresh(
          home, home.prefs.getInt("wallpapers", source), System.currentTimeMillis(), false);
  }

  private void tick() {
    removeCallbacks(clock);
    if (!resumed) return;
    long now = System.currentTimeMillis();
    refreshSource();
    if (dashboard.visible && page.screen == Screen.LIVE) dashboard.sky.active(true);
    if (home.prefs.getBoolean("nightAuto", false)
        || dashboard.visible && (page.screen == Screen.LIVE || page.screen == Screen.WEATHER))
      weather.refresh(city());
    if (!idle && !home.launcher.focus.grid) invalidate();
    postDelayed(clock, 60000 - now % 60000);
  }

  private boolean retryFeeds;

  void reconnected() {
    if (home.isDestroyed()) return;
    retryFeeds = true;
    if (resumed) retryVisible();
  }

  private void retryVisible() {
    retryFeeds = false;
    weather.reconnected(city());
    if (!favoritesOnly()) DailyPhotos.reconnected(home, home.prefs.getInt("wallpapers", source));
    refreshSource();
    dashboard.sports.reconnected();
    dashboard.cinema.reconnected();
    dashboard.sky.reconnected();
    if (dashboard.visible || home.prefs.getBoolean("nightAuto", false)) refreshWeather();
  }

  void resume() {
    resumed = true;
    if (retryFeeds) retryVisible();
    tick();
    refresh();
  }

  void pause() {
    cancelLookup();
    pictures.cancel();
    resumed = false;
    history.end(null);
    dashboard.sync(false);
    removeCallbacks(clock);
    resetTimer();
    setKeepScreenOn(false);
  }

  void windowFocus(boolean focus) {
    focused = focus;
    if (!focus) {
      cancelLookup();
      history.end(null);
      dashboard.sync(false);
    }
    resetTimer();
    if (focus && page.screen == Screen.SETTINGS) panels.refreshSection();
    if (focus) refresh();
  }

  void trim() {
    painter.trim();
    dashboard.trim();
    pictures.trim();
    invalidate();
  }

  // Visible launcher under memory pressure: keep the image on screen, drop everything else.
  void trimVisible() {
    dashboard.trim();
    pictures.dropThumbnails();
    Image image = current();
    if (image != null) pictures.keepCurrent(image);
  }

  void destroy() {
    cancelLookup();
    removeCallbacks(hideHeart);
    removeCallbacks(clock);
    removeCallbacks(preload);
    removeCallbacks(rotate);
    removeCallbacks(sleep);
    dashboard.close();
    pictures.close();
  }

  void refresh() {
    dashboard.sync(resumed && focused && !idle);
    if (idle) {
      dashboard.trim();
      pictures.dropThumbnails();
    }
    home.launcher.setVisibility(!idle && page.screen == Screen.HOME ? VISIBLE : INVISIBLE);
    resetTimer();
    redraw();
  }

  private void resetTimer() {
    removeCallbacks(sleep);
    removeCallbacks(rotate);
    removeCallbacks(preload);
    setKeepScreenOn(idle && resumed && focused);
    if (!resumed || !focused) return;
    int delay = home.prefs.getInt("delay", 30);
    if (idle) {
      long interval = home.prefs.getInt("interval", 60) * 1000L;
      postDelayed(preload, interval - 5000);
      postDelayed(rotate, interval);
    } else if (delay > 0) postDelayed(sleep, delay * 1000L);
  }

  void gallery() {
    cancelLookup();
    if (wallpaper() == null) {
      resetTimer();
      return;
    }
    history.end(null);
    if (rotation.upcoming != null
        || wallpaper().id.equals(home.prefs.getString(lastKey(), ""))
        || rotation.played.contains(wallpaper().id)) {
      slide = rotation.next(gallery.ids, slide, false, true);
    }
    rotation.played.add(wallpaper().id);
    home.prefs
        .edit()
        .putString(lastKey(), wallpaper().id)
        .putStringSet(playedKey(), new HashSet<>(rotation.played))
        .apply();
    if (page.screen == Screen.HOME && !home.launcher.focus.grid && !idle) painter.fadeDock();
    idle = true;
    heart = true;
    removeCallbacks(hideHeart);
    postDelayed(hideHeart, 2600);
    refresh();
  }

  boolean photo() {
    return !idle && (page.screen == Screen.PHOTO || page.screen == Screen.MORE);
  }

  Image wallpaper() {
    return gallery == null || gallery.slides.isEmpty() ? null : gallery.slides.get(slide);
  }

  List<Image> sequence() {
    return photo() ? page.images : gallery.slides;
  }

  Image current() {
    return photo() ? page.images.get(page.index) : wallpaper();
  }

  String surface() {
    if (idle) return "Gallery";
    String name = page.screen.name();
    return name.substring(0, 1) + name.substring(1).toLowerCase(Locale.ROOT);
  }

  boolean exposed() {
    return resumed
        && focused
        && (idle
            || photo()
            || page.screen == Screen.WALLPAPER
            || page.screen == Screen.HOME && !home.launcher.focus.grid);
  }

  void ready(Image image) {
    if (image == current()) history.track();
  }

  private void redraw() {
    invalidate();
    if (exposed() && pictures.get(current(), false) != null) history.track();
  }

  void push(Page next) {
    stack.push(page);
    change(next);
  }

  private void change(Page next) {
    home.launcher.stopScroll();
    cancelLookup();
    history.end(null);
    boolean sameWallpaper =
        (page.screen == Screen.HOME && next.screen == Screen.WALLPAPER)
            || (page.screen == Screen.WALLPAPER && next.screen == Screen.HOME);
    if (!sameWallpaper && (next.screen != Screen.LIBRARY || page.screen != Screen.SETTINGS))
      pictures.cancel();
    if (next.quick()) panels.refreshQuick(next);
    painter.transition(page, next);
    page = next;

    if (next.screen == Screen.SETTINGS) panels.refreshSection();
    if ((next.screen == Screen.SAVED || next.screen == Screen.LIBRARY) && gallery != null) {
      int size = next.screen == Screen.SAVED ? gallery.saved.size() : gallery.slides.size();
      next.index = Math.max(0, Math.min(next.index, size - 1));
      next.first = Grid.firstRow(next.index, 5, next.first, 3);
    }
    refresh();
  }

  Page menuParent() {
    for (Page p : stack) if (p.screen != Screen.MENU) return p;
    return null;
  }

  void back() {
    while (!stack.isEmpty()) {
      Page parent = stack.pop();
      if (parent.screen == Screen.PHOTO && parent.images.isEmpty()) continue;
      if (parent.images != null) parent.index = Math.min(parent.index, parent.images.size() - 1);
      change(parent);
      return;
    }
    goHome();
  }

  void goHome() {
    stack.clear();
    idle = false;
    home.launcher.cancelMove();
    home.launcher.focus.grid = false;
    home.launcher.prepare();
    change(new Page(Screen.HOME));
  }

  private void advance(int step, boolean auto) {
    if (current() == null) return;
    lastSlideAt = android.os.SystemClock.uptimeMillis();
    history.end(auto ? "auto_advance" : "manual_skip");
    int size = sequence().size();
    if (photo()) page.index = Math.floorMod(page.index + step, size);
    else {
      slide = rotation.next(gallery.ids, slide, step < 0, auto);
      home.prefs.edit().putStringSet(playedKey(), new HashSet<>(rotation.played)).apply();
    }
    page.more = false;
    pictures.cancel();
    redraw();
    if (!photo()) home.prefs.edit().putString(lastKey(), wallpaper().id).apply();
    if (auto) resetTimer();
  }

  private void toggle() {
    Image im = current();
    if (im == null || pictures.get(im, false) == null) return;
    if (!history.toggle(im)) {
      home.notice("Could not save change");
      return;
    }
    saves++;
    im.saved = im.saved == 0 ? System.currentTimeMillis() : 0;
    for (Image copy : gallery.catalog) if (copy.id.equals(im.id)) copy.saved = im.saved;
    for (Page parent : stack)
      if (parent.images != null)
        for (Image copy : parent.images)
          if (copy != null && copy.id.equals(im.id)) copy.saved = im.saved;
    if (im.saved > 0) {
      gallery.saved.removeIf(item -> item.id.equals(im.id));
      gallery.saved.add(0, im);
      home.notice("Saved");
    } else {
      gallery.saved.removeIf(item -> item.id.equals(im.id));
      home.notice("Removed from Saved");
      if (photo() && page.images == gallery.saved) {
        if (page.images.isEmpty()) {
          back();
          return;
        }
        page.index = Math.min(page.index, page.images.size() - 1);
      }
    }
    if (favoritesOnly()) {
      Image old = wallpaper();
      filterSlides();
      startRotation(old);
      if (photo() && page.images == gallery.slides) {
        if (page.images.isEmpty()) {
          back();
          return;
        }
        page.index = Math.min(page.index, page.images.size() - 1);
      }
    }
    redraw();
  }

  private void more() {
    Image origin = current();
    if (origin == null || origin.nasa || page.screen == Screen.MORE || loadingSince != 0) return;
    loadingSince = android.os.SystemClock.uptimeMillis();
    invalidate();
    int request = ++lookup;
    Related.find(
        home,
        origin,
        (items, error) -> {
          if (request != lookup) return;
          long elapsed = android.os.SystemClock.uptimeMillis() - loadingSince;
          postDelayed(
              () -> {
                if (request != lookup) return;
                loadingSince = 0;
                invalidate();
                if (home.isDestroyed() || !resumed || !focused || current() != origin || idle)
                  return;
                if (items.isEmpty()) {
                  if (!origin.art && !MovieToken.configured(home)) panels.token();
                  else
                    home.notice(
                        error != null
                            ? error
                            : origin.art
                                ? "No more images available"
                                : "No matching high-resolution posters");
                  return;
                }
                idle = false;
                Page next = new Page(Screen.MORE);
                next.images = items;
                push(next);
              },
              Math.max(0, 240 - elapsed));
        });
  }

  void key(String key, boolean repeat) {
    if (repeat && (pressed != page || pressedIdle != idle)) return;
    if (loadingSince != 0) {
      if (key.equals("Hold") || repeat) return;
      cancelLookup();
      if (key.equals("Escape")) page.more = false;
    }
    if (!repeat) {
      pressed = page;
      pressedIdle = idle;
    }
    if ((idle || page.screen == Screen.HOME && !home.launcher.focus.grid)
        && (key.equals("Next") || key.equals("Previous"))) {
      advance(key.equals("Next") ? 1 : -1, false);
      resetTimer();
      return;
    }
    if (idle) {
      if ((key.equals("ArrowDown") || key.equals("Escape"))
          && (page.screen == Screen.WALLPAPER
              || page.screen == Screen.HOME && !home.launcher.focus.grid)) {
        goHome();
        return;
      }
      idle = false;
      history.end(null);
      refresh();
      if (key.equals("m")) {
        Page viewer = new Page(Screen.WALLPAPER);
        viewer.quiet = true;
        push(viewer);
        key("m", false);
        return;
      }
      if (key.equals("ArrowUp") || key.equals("Hold")) {
        push(new Page(Screen.WALLPAPER));
        if (key.equals("Hold")) more();
        else page.more = current() != null && !current().nasa;
        return;
      }
      if (page.screen != Screen.HOME || home.launcher.focus.grid) return;
      push(new Page(Screen.WALLPAPER));
      if (key.equals("ArrowRight") || key.equals("ArrowLeft")) {
        pressed = page;
        pressedIdle = false;
        advance(key.equals("ArrowRight") ? 1 : -1, false);
      }
      return;
    }
    resetTimer();
    if (key.equals("Gallery")) {
      gallery();
      return;
    }
    if (page.screen == Screen.HOME) {
      LauncherFocus f = home.launcher.focus;
      boolean grid = f.grid;
      if (home.launcher.navigate(key, repeat)) {
        if (grid != f.grid) {
          history.end(null);
          painter.apps(f.grid);
          redraw();
        }
        return;
      }
      if (!grid && key.equals("ArrowLeft") && !repeat) {
        dashboard.reset();
        push(new Page(Screen.LIVE));
      } else if (!grid && key.equals("ArrowRight") && !repeat) panels.quickSettings();
      else if (!grid && key.equals("ArrowUp") && !repeat) {
        Page picture = new Page(Screen.WALLPAPER);
        picture.quiet = true;
        push(picture);
      } else if (key.equals("m")) panels.settings();
      else if (f.count > 0 && (key.equals("Enter") || key.equals("Hold"))) {
        int index = f.grid ? f.index : f.dock;
        if (f.grid && index == f.apps()) {
          if (key.equals("Enter")) panels.settings();
        } else if (index == f.count - 1 && f.grid) {
          if (key.equals("Enter")) home.quickBoost();
        } else if (f.grid || index < f.allApps()) {
          Catalog.Tile item = f.grid ? home.launcher.tiles[index] : home.launcher.dock[index];
          if (item.members != null && key.equals("Enter")) panels.folder(item);
          else if (key.equals("Hold")) panels.app(item);
          else home.launch(item.id);
        }
      }
      return;
    }
    if (page.screen == Screen.SETTINGS) {
      panels.settingsKey(key, repeat);
      invalidate();
      return;
    }
    if (dashboard.key(key, repeat)) {
      invalidate();
      return;
    }
    if (page.screen == Screen.PHOTO
        || page.screen == Screen.WALLPAPER
        || page.screen == Screen.MORE) {
      if (key.equals("m") && current() != null) {
        Image item = current();
        Page actions = panels.panel("Wallpaper");
        actions.add(
            item.saved == 0 ? "Save artwork" : "Remove from Saved",
            () -> {
              back();
              toggle();
            });
        if (page.screen != Screen.MORE && !item.nasa)
          actions.add(
              item.art ? "More by artist" : "Film posters",
              () -> {
                back();
                more();
              });
        int movieId = CinemaRules.movieId(item.art, item.file);
        if (movieId > 0)
          actions.add(
              "Movie details",
              () -> {
                back();
                dashboard.cinema.openMovie(movieId);
              });
        if (page.screen == Screen.WALLPAPER) {
          actions.add(
              "Don’t show again",
              () -> {
                back();
                Set<String> hidden = new HashSet<>(hiddenImages());
                hidden.add(item.id);
                changeFilter(favoritesOnly(), hidden);
              });
          actions.add(
              favoritesOnly() ? "Show all images" : "Saved only",
              () -> {
                back();
                changeFilter(!favoritesOnly(), hiddenImages());
              });
        }
        actions.add("Back", this::back);
        push(actions);
        return;
      }
      if (page.more && (key.equals("ArrowDown") || key.equals("Escape"))) {
        page.more = false;
        invalidate();
        return;
      }
    }
    if (key.equals("Escape") || key.equals("m")) {
      back();
      return;
    }
    int dx = key.equals("ArrowLeft") ? -1 : key.equals("ArrowRight") ? 1 : 0;
    int dy = key.equals("ArrowUp") ? -1 : key.equals("ArrowDown") ? 1 : 0;
    switch (page.screen) {
      case MENU:
        if (dx < 0) {
          back();
          return;
        }
        if (key.equals("Enter")) {
          if (!page.actions.isEmpty()) page.actions.get(page.index).run();
          invalidate();
          return;
        }
        page.index = Math.max(0, Math.min(page.labels.size() - 1, page.index + dy));
        break;
      case LIBRARY:
      case SAVED:
        if (gallery != null) browse(dx, dy, key.equals("Enter"));
        break;
      default:
        if (dy > 0 && page.screen == Screen.WALLPAPER) goHome();
        else if (dx != 0) {
          // Let the current decode finish before a held key can cancel it. Skip broken files.
          long elapsed = android.os.SystemClock.uptimeMillis() - lastSlideAt;
          if (repeat && (elapsed < 250 || elapsed < 1500 && pictures.get(current(), false) == null))
            return;
          advance(dx, false);
        } else if (dy < 0 && page.screen != Screen.MORE && current() != null && !current().nasa)
          page.more = true;
        else if (key.equals("Enter")) {
          if (page.more) more();
          else toggle();
        } else if (key.equals("Hold")) more();
    }
    invalidate();
  }

  private void browse(int dx, int dy, boolean select) {
    List<Image> items = page.screen == Screen.LIBRARY ? gallery.slides : gallery.saved;
    if (items.isEmpty()) return;
    if (select) {
      Page next = new Page(Screen.PHOTO);
      next.images = items;
      next.index = page.index;
      push(next);
      return;
    }
    page.index = Grid.move(page.index, items.size(), 5, dx, dy);
    page.first = Grid.firstRow(page.index, 5, page.first, 3);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    painter.draw(canvas);
  }
}
