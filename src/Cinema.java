package ca.qp.afterimage;

import static ca.qp.afterimage.ScenePainter.*;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.util.LruCache;
import ca.qp.afterimage.SceneView.Page;
import ca.qp.afterimage.SceneView.Screen;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

final class Cinema {
  private static final String[] NAMES = {"Now playing", "Coming soon", "Streaming", "Watchlist"};
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US);
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US).withZone(CinemaFeed.ZONE);
  private final SceneView v;
  private final ArtworkCache cache;
  private final ExecutorService data = Executors.newSingleThreadExecutor();
  private final ExecutorService images = Executors.newFixedThreadPool(2);
  private final LruCache<String, Bitmap> pictures =
      new LruCache<String, Bitmap>(6 << 20) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
          return bitmap.getByteCount();
        }
      };
  private final Set<String> requested = new HashSet<>();
  private final int[] cursor = new int[4];
  private final Runnable preview = this::requestPreview;

  private void requestPreview() {
    List<CinemaMovie> list = rows(category);
    if (visible && detail == 0 && !list.isEmpty()) request(list.get(cursor[category]).poster);
  }

  private final Runnable refresh = this::load;

  private final android.content.SharedPreferences.OnSharedPreferenceChangeListener credentials =
      (prefs, key) -> {
        if ("tmdb.sealed".equals(key)) changed();
      };
  private volatile int generation;
  private int category, detail;
  private boolean visible, saving, awaitingSnapshot;
  private CinemaFeed.Snapshot snapshot;
  private String trailer = "", link = "";
  private Bitmap qr;
  private List<Dashboard.Feature> highlights = Collections.emptyList();

  Cinema(SceneView v) {
    this.v = v;
    cache = new ArtworkCache(v.home.getCacheDir(), "cinema-art", 12 << 20, 14);
    v.home.prefs.registerOnSharedPreferenceChangeListener(credentials);
  }

  void close() {
    active(false);
    v.home.prefs.unregisterOnSharedPreferenceChangeListener(credentials);
    data.shutdown();
    images.shutdownNow();
    pictures.evictAll();
  }

  private void changed() {
    v.home.prefs.edit().remove("cinema.retry").apply();
    snapshot = null;
    Arrays.fill(cursor, 0);
    highlights = Collections.emptyList();
    pictures.evictAll();
    if (visible) load();
    v.invalidate();
  }

  void reconnected() {
    if (visible && !awaitingSnapshot && snapshot != null && snapshot.state.contains("Offline"))
      load();
  }

  void active(boolean show) {
    int id = show && v.page.screen == Screen.CINEMA ? v.page.source : 0;
    if (show == visible && detail == id) return;
    visible = show;
    detail = id;
    generation++;
    v.removeCallbacks(preview);
    v.removeCallbacks(refresh);
    if (show) {
      trailer = "";
      load();
    }
  }

  void trim() {
    pictures.evictAll();
    highlights = Collections.emptyList();
  }

  boolean waitingForCover() {
    return !connect()
        && highlights.isEmpty()
        && (awaitingSnapshot
            || snapshot == null
            || snapshot.state.equals("Loading")
            || snapshot.state.equals("Updating")
            || requested.stream().anyMatch(key -> key.startsWith("w780/")));
  }

  private void load() {
    int run = ++generation, id = detail;
    requested.clear();
    awaitingSnapshot = true;
    v.removeCallbacks(preview);
    v.removeCallbacks(refresh);
    data.execute(
        () -> {
          if (run != generation) return;
          new CinemaFeed(
                  v.home,
                  id,
                  () -> run == generation,
                  s ->
                      v.home.runOnUiThread(
                          () -> {
                            if (run == generation) apply(s);
                          }))
              .load();
        });
  }

  private void apply(CinemaFeed.Snapshot s) {
    for (int i = 0; i < 4; i++) {
      List<CinemaMovie> old = rows(i), next = s.tabs.get(i);
      int selected = old.isEmpty() ? 0 : old.get(cursor[i]).id;
      cursor[i] = Math.max(0, Math.min(cursor[i], next.size() - 1));
      for (int j = 0; j < next.size(); j++) if (next.get(j).id == selected) cursor[i] = j;
    }
    awaitingSnapshot = false;
    snapshot = s;
    if (detail > 0
        && s.films.containsKey(detail)
        && !s.films.get(detail).trailers.contains(trailer)) trailer = "";
    prepare();
    v.invalidate();
    if (s.retry > 0 || s.state.isEmpty()) {
      long tomorrow =
          LocalDate.now(CinemaFeed.ZONE)
              .plusDays(1)
              .atStartOfDay(CinemaFeed.ZONE)
              .toInstant()
              .toEpochMilli();
      v.postDelayed(
          refresh, s.retry > 0 ? s.retry : Math.max(1000, tomorrow - System.currentTimeMillis()));
    }
  }

  private List<CinemaMovie> rows(int i) {
    return snapshot == null ? Collections.emptyList() : snapshot.tabs.get(i);
  }

  private boolean connect() {
    return !MovieToken.configured(v.home)
        || snapshot != null && CinemaFeed.RECONNECT.equals(snapshot.state);
  }

  void prepare() {
    if (!visible || snapshot == null || connect()) {
      highlights = Collections.emptyList();
      return;
    }
    if (detail > 0) {
      CinemaMovie m = snapshot.films.get(detail);
      if (m == null) return;
      request(m.poster);
      if (!m.trailers.isEmpty() && requested.add("video" + m.updated)) {
        int run = generation;
        images.execute(
            () -> {
              String url =
                  new CinemaFeed(v.home, m.id, () -> run == generation, null).verifiedTrailer(m);
              v.home.runOnUiThread(
                  () -> {
                    if (run == generation && snapshot.films.get(m.id) == m) {
                      trailer = url;
                      v.invalidate();
                    }
                  });
            });
      }
      return;
    }
    List<CinemaMovie> covers = spotlight();
    if (!covers.isEmpty()) request(covers.get(0).backdrop);
    for (int i = 0; i < radarCount(); i++) request(radar(i).poster);
    preview.run();
    for (int i = 0; i < Math.min(3, snapshot.radar.size()); i++)
      request(snapshot.radar.get(i).poster);
    for (int i = 1; i < covers.size(); i++) request(covers.get(i).backdrop);
    highlights();
  }

  private List<CinemaMovie> spotlight() {
    List<CinemaMovie> movies = new ArrayList<>();
    LocalDate today = LocalDate.now(CinemaFeed.ZONE);
    for (CinemaMovie m : snapshot.radar)
      if (!m.backdrop.isEmpty() && CinemaRules.distance(m.date, today) <= 21) movies.add(m);
    movies.sort(Comparator.comparingLong(m -> CinemaRules.distance(m.date, today)));
    return movies.subList(0, Math.min(3, movies.size()));
  }

  private void highlights() {
    List<Dashboard.Feature> items = new ArrayList<>();
    for (CinemaMovie m : spotlight()) {
      Bitmap image = pictures.get(m.backdrop);
      if (image != null)
        items.add(
            new Dashboard.Feature(
                "movie:" + m.id, "Cinema", m.title, m.release, image, () -> openMovie(m.id)));
    }
    highlights = Collections.unmodifiableList(items);
  }

  List<Dashboard.Feature> features() {
    return highlights;
  }

  private void request(String key) {
    if (key.isEmpty() || pictures.get(key) != null || !requested.add(key)) return;
    int run = generation;
    images.execute(
        () -> {
          Bitmap decoded = null;
          try {
            if (run != generation) return;
            decoded = new CinemaFeed(v.home, 0, () -> run == generation, null).picture(key, cache);
          } catch (Exception unavailable) {
            // Let Spotlight fall back once every cover request has finished.
          }
          Bitmap b = decoded;
          v.home.runOnUiThread(
              () -> {
                if (run != generation || connect()) return;
                requested.remove(key);
                if (b != null) pictures.put(key, b);
                if (detail == 0) highlights();
                v.invalidate();
              });
        });
  }

  void preferences() {
    v.panels.token();
  }

  void openMovie(int movieId) {
    if (movieId <= 0) return;
    if (connect()) {
      preferences();
      return;
    }
    trailer = link = "";
    qr = null;
    Page page = new Page(Screen.CINEMA);
    page.source = movieId;
    v.push(page);
  }

  private CinemaMovie radar(int index) {
    if (snapshot.radar.size() > 2) {
      for (int i = 0; i <= index; i++)
        if (("movie:" + snapshot.radar.get(i).id).equals(v.dashboard.featuredId)) {
          index++;
          break;
        }
    }
    return snapshot.radar.get(index);
  }

  int radarCount() {
    return connect() || snapshot == null ? 0 : Math.min(2, snapshot.radar.size());
  }

  void openSummary(int index) {
    if (connect()) preferences();
    else if (snapshot != null && !snapshot.radar.isEmpty())
      openMovie(radar(Math.min(index, radarCount() - 1)).id);
    else {
      v.dashboard.f.tab = 1;
      v.dashboard.f.mode = DashboardFocus.Mode.TABS;
    }
  }

  private String status() {
    CinemaMovie movie = snapshot == null ? null : snapshot.films.get(detail);
    return status(movie == null ? 0 : movie.updated);
  }

  private String status(long stamp) {
    if (!MovieToken.configured(v.home)) return CinemaFeed.CONNECT;
    if (snapshot == null) return "Loading";
    String state = snapshot.state;
    if (stamp == 0 || connect()) return state.isEmpty() ? "No releases listed" : state;
    boolean stale = System.currentTimeMillis() - stamp > 86400000;
    if (!stale && state.isEmpty()) return "";
    return (state.isEmpty() ? "" : state + "   ")
        + (stale ? "Stale   " : "Cached ")
        + TIME.format(Instant.ofEpochMilli(stamp));
  }

  void summary(ScenePainter p, float x, float y, float w, int selected) {
    p.caption("Cinema Radar", x, y + 2.35f, 1.35f, MUTED);
    if (radarCount() == 0) {
      if (selected >= 0) p.focus(x - .8f, y + 3.5f, w + 1.6f, 8.4f);
      p.text(
          connect()
              ? "Press OK to see Canadian releases"
              : snapshot == null
                      || "Loading".equals(snapshot.state)
                      || "Updating".equals(snapshot.state)
                  ? "Checking Canadian releases"
                  : snapshot.state.isEmpty()
                      ? "No Canadian releases listed"
                      : "Canadian releases unavailable",
          x,
          y + 8,
          1.7f,
          PAPER,
          w,
          false);
      return;
    }
    for (int i = 0; i < radarCount(); i++) {
      CinemaMovie m = radar(i);
      float left = x + i * (w / 2 + 1.2f);
      float top = y + 4.35f;
      if (i == Math.min(selected, radarCount() - 1))
        p.focus(left - .85f, top - .65f, w / 2 + .5f, 8.7f);
      Bitmap poster = pictures.get(m.poster);
      float offset = m.poster.isEmpty() ? 0 : 6.2f, width = w / 2 - offset - 1.2f;
      p.image(poster, left, top, 4.9f, 7.35f, true);
      p.lines(m.title, left + offset, top + .12f, width, 1.88f, PAPER, 2, true);
      boolean streaming =
          !m.change.isEmpty()
              || m.date == null
              || CinemaRules.distance(m.date, LocalDate.now(CinemaFeed.ZONE)) > 90;
      String note = streaming ? m.note(true) : m.date.format(DATE);
      p.text(note, left + offset, top + 6.88f, 1.48f, MUTED, width, false);
    }
  }

  boolean tabKey(String key, boolean repeat) {
    if (key.equals("ArrowUp") && (connect() || cursor[category] == 0)) return false;
    if (connect()) {
      if (!repeat && key.equals("Enter")) preferences();
      return true;
    }
    List<CinemaMovie> list = rows(category);
    switch (key) {
      case "ArrowLeft":
        category = Math.max(0, category - 1);
        break;
      case "ArrowRight":
        category = Math.min(3, category + 1);
        break;
      case "ArrowUp":
        cursor[category]--;
        break;
      case "ArrowDown":
        if (cursor[category] + 1 < list.size()) cursor[category]++;
        break;
      case "Enter":
        if (!repeat) {
          if (!list.isEmpty()) openMovie(list.get(cursor[category]).id);
        }
        return true;
    }
    // A held key should not queue a season of obsolete poster downloads.
    v.removeCallbacks(preview);
    v.postDelayed(preview, repeat ? 135 : 55);
    return true;
  }

  private void poster(ScenePainter p, CinemaMovie movie, float x, float y, float width) {
    float height = width * 1.5f;
    Bitmap bitmap = pictures.get(movie.poster);
    if (bitmap != null) {
      p.image(bitmap, x, y, width, height, true);
      return;
    }
    // Keep the same footprint when the provider has no artwork.
    p.rect(x, y, width, height, .4f, 0xff292931);
    p.rect(x + 1.65f, y + 2, 3, .16f, .08f, FOCUS);
    p.lines(movie.title, x + 1.65f, y + height * .36f, width - 3.3f, width * .108f, PAPER, 5, true);
    p.text(movie.yearRuntime, x + 1.65f, y + height - 2, 1.35f, MUTED, width - 3.3f, false);
  }

  void drawTab(ScenePainter p, boolean focused) {
    List<CinemaMovie> list = rows(category);
    float x = 5.6f;
    for (int i = 0; i < NAMES.length; i++) {
      boolean current = i == category;
      x =
          p.tab(
              NAMES[i],
              x,
              11.6f,
              1.84f,
              current,
              current && focused && list.isEmpty() && !connect());
    }
    if (!list.isEmpty() && !connect()) {
      int index = cursor[category], first = Math.max(0, Math.min(index - 2, list.size() - 4));
      p.right(status(CinemaMovie.oldest(list, first, 4)), 94.4f, 52.6f, 1.32f, MUTED, 42);
      CinemaMovie selected = list.get(index);
      poster(p, selected, 72.4f, 14.4f, 22);
      for (int i = first; i < Math.min(list.size(), first + 4); i++) {
        CinemaMovie m = list.get(i);
        float top = 14.4f + 8.52f * (i - first);
        if (i == index && focused) p.row(5.6f, top, 63.8f, 7.35f);
        else if (i > first && !(focused && i - 1 == index)) p.rule(7, top - .25f, 61);
        String note = m.note(category == 2 || category == 3 && !m.change.isEmpty());
        if (note.isEmpty()) note = m.yearRuntime;
        p.headline(m.title, 7.2f, top + (note.isEmpty() ? 4.45f : 3.25f), 2.42f, 60.4f);
        p.text(note, 7.2f, top + 5.78f, 1.48f, i == index ? FOCUS : MUTED, 40, false);
        if (!note.equals(m.yearRuntime))
          p.right(
              note.equals(m.release)
                  ? m.yearRuntime.replaceFirst("^[0-9]{4} *", "")
                  : m.yearRuntime,
              67.7f,
              top + 5.78f,
              1.4f,
              MUTED,
              18);
      }
      p.right((index + 1) + " / " + list.size(), 94.4f, 11.6f, 1.5f, MUTED, 13);
    } else {
      boolean pair = connect();
      p.text(
          pair
              ? status()
              : snapshot == null || !snapshot.state.isEmpty()
                  ? status()
                  : category == 3 ? "Your watchlist is empty" : "No Canadian listings yet",
          5.6f,
          25,
          3.1f,
          PAPER,
          87,
          true);
      if (pair) {
        if (focused) p.focus(6, 30, 21, 5);
        p.text("Set up TMDB", 7.4f, 33.3f, 1.85f, FOCUS, 19, false);
      } else if (category == 3)
        p.text("Open a movie and choose Add to watchlist.", 5.6f, 30, 1.8f, MUTED, 80, false);
    }
    p.text("TMDB    JustWatch", 5.6f, 52.6f, 1.32f, MUTED, 43, false);
  }

  private void toggle(CinemaMovie m) {
    if (saving) return;
    saving = true;
    v.invalidate();
    boolean add = !snapshot.saved.contains(m.id);
    data.execute(
        () -> {
          try {
            CinemaFeed.save(v.home, m.id, add);
            v.home.runOnUiThread(
                () -> {
                  saving = false;
                  if (visible) load();
                });
          } catch (RuntimeException error) {
            v.home.runOnUiThread(
                () -> {
                  saving = false;
                  if (visible) {
                    v.home.notice("Couldn’t update the watchlist");
                    v.invalidate();
                  }
                });
          }
        });
  }

  private void open(String url) {
    Page page = v.page;
    link = url;
    qr = null;
    images.execute(
        () -> {
          Bitmap code = Dashboard.qr(url);
          v.home.runOnUiThread(
              () -> {
                if (v.page == page && url.equals(link)) {
                  qr = code;
                  v.invalidate();
                }
              });
        });
    try {
      v.home.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
    }
  }

  private List<String> actions(CinemaMovie m) {
    List<String> labels = new ArrayList<>();
    labels.add(snapshot.saved.contains(m.id) ? "Remove from watchlist" : "Add to watchlist");
    if (!m.link.isEmpty()) labels.add("Where to watch");
    if (!trailer.isEmpty()) labels.add("Official trailer");
    return labels;
  }

  void pageKey(String key, boolean repeat) {
    if (key.equals("Escape")) {
      if (repeat) return;
      if (!link.isEmpty()) {
        link = "";
        qr = null;
      } else v.back();
      return;
    }
    if (!link.isEmpty()) return;
    if (connect()) {
      if (!repeat && key.equals("Enter")) preferences();
      return;
    }
    Page page = v.page;
    CinemaMovie m = snapshot == null ? null : snapshot.films.get(page.source);
    if (m == null) return;
    List<String> labels = actions(m);
    page.index = Math.min(page.index, labels.size() - 1);
    switch (key) {
      case "ArrowLeft":
        page.index = Math.max(0, page.index - 1);
        break;
      case "ArrowRight":
        page.index = Math.min(labels.size() - 1, page.index + 1);
        break;
      case "ArrowUp":
        page.first = Math.max(0, page.first - 1);
        break;
      case "ArrowDown":
        if (page.first + 4 < m.offers.size()) page.first++;
        break;
      case "Enter":
        if (!repeat) {
          if (page.index == 0) toggle(m);
          else open(page.index == 1 && !m.link.isEmpty() ? m.link : trailer);
        }
        break;
    }
  }

  void drawPage(ScenePainter p) {
    p.todayBackground();
    if (!link.isEmpty()) {
      p.text("Scan to open on your phone", 6, 13, 3.2f, PAPER, 52, true);
      p.lines(link, 6, 19, 49, 1.7f, MUTED, 4, false);
      p.image(qr, 60, 11, 34, 34, true);
      p.text("Back to movie", 6, 48, 1.6f, MUTED, 45, false);
      return;
    }
    Page page = v.page;
    CinemaMovie m = snapshot == null ? null : snapshot.films.get(page.source);
    if (m == null || connect()) {
      p.text(status(), 6, 24, 3.1f, PAPER, 88, true);
      if (connect()) {
        p.focus(6, 30, 20, 5);
        p.text("Set up TMDB", 7, 33.3f, 1.8f, FOCUS, 18, false);
      }
      return;
    }
    poster(p, m, 5.6f, 4.3f, 25);
    float bottom = p.lines(m.title, 34, 4, 60, 3.45f, PAPER, 2, true);
    p.text(
        (m.release.isEmpty()
                ? m.yearRuntime
                : m.release + "    " + m.yearRuntime.replaceFirst("^[0-9]{4} *", ""))
            .trim(),
        34,
        bottom + 2.55f,
        1.55f,
        FOCUS,
        60,
        false);
    p.lines(m.overview, 34, bottom + 4.2f, 60, 1.68f, PAPER, 5, false);
    p.rule(34, 28, 60);
    int count = m.offers.size(), first = Math.max(0, Math.min(page.first, count - 4));
    String position = count > 4 ? "    " + (first + 1) + "–" + (first + 4) + " of " + count : "";
    p.caption("Streaming in Canada" + position, 34, 30.8f, 1.43f, FOCUS);
    p.right("JustWatch", 94, 30.8f, 1.4f, MUTED, 14);
    if (count == 0) p.text("No services listed", 34, 35, 1.6f, MUTED, 60, false);
    for (int i = first; i < Math.min(first + 4, count); i++) {
      String[] offer = m.offers.get(i).split("    ", 2);
      float y = 33.8f + (i - first) * 2.62f;
      p.text(offer[0], 34, y, 1.46f, MUTED, 15, false);
      p.text(offer[1], 50, y, 1.66f, PAPER, 44, true);
    }
    List<String> labels = actions(m);
    for (int i = 0; i < labels.size(); i++) {
      float x = 5.6f + 30 * i;
      boolean selected = i == Math.min(page.index, labels.size() - 1);
      p.rect(x, 44.5f, 28.8f, 5.3f, .6f, selected ? FOCUS : INSET);
      p.centered(
          i == 0 && saving ? "Saving…" : labels.get(i),
          x + 14.4f,
          47.8f,
          1.7f,
          selected ? WALL : PAPER,
          26,
          selected);
    }
    p.text("TMDB    " + status(m.updated), 5.6f, 52.5f, 1.4f, MUTED, 88, false);
  }
}
