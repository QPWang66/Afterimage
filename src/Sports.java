package ca.qp.afterimage;

import static ca.qp.afterimage.ScenePainter.*;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.LruCache;
import android.widget.EditText;
import ca.qp.afterimage.SceneView.Page;
import ca.qp.afterimage.SceneView.Screen;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

final class Sports {
  static final String OKC = "db|Basketball|4387|2026-2027|134887|Oklahoma City Thunder|NBA";
  private static final DateTimeFormatter CLOCK =
      DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
          .withZone(ZoneId.of("America/Toronto"));
  private final SceneView v;
  private final SharedPreferences prefs;
  private final BallFeed ball;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Runnable refresh = this::load;
  private final List<String> teams = new ArrayList<>();
  private List<SportEvent> events = Collections.emptyList();
  private String status = "", league = "", cursor = "", backend = "";
  private boolean hidden;
  private final SportEvent.Poll poll = new SportEvent.Poll();
  private Page revealed, settingsPage;
  private Future<?> pending;
  private final LruCache<String, Bitmap> logos = new LruCache<>(16);
  private final ExecutorService artwork = Executors.newFixedThreadPool(2);
  private final ArtworkCache cache;
  private List<SportEvent> logoWindow = Collections.emptyList();
  private int logoFirst = -1;
  private final Runnable requestWindow = this::loadWindow;

  private void loadWindow() {
    if (v.idle || !v.dashboard.visible || v.page.screen != Screen.LIVE || v.dashboard.f.tab != 2)
      return;
    for (int i = logoFirst; i < Math.min(logoFirst + 5, logoWindow.size()); i++) {
      SportEvent game = logoWindow.get(i);
      logo(game, game.awayCode);
      logo(game, game.homeCode);
    }
  }

  void cancelWindow() {
    v.removeCallbacks(requestWindow);
    logoWindow = Collections.emptyList();
    logoFirst = -1;
  }

  private static Bitmap decodeLogo(byte[] data) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    if (opts.outWidth != 500 || opts.outHeight != 500) return null;
    opts.inJustDecodeBounds = false;
    opts.inSampleSize = 4;
    return normalizeLogo(BitmapFactory.decodeByteArray(data, 0, data.length, opts));
  }

  private final Map<String, Long> attempts = new HashMap<>();

  static String logoPath(String league, String code) {
    if (!league.matches("nba|wnba|nfl|nhl|mlb") || !code.matches("[A-Z0-9]{2,5}")) return "";
    return "/i/teamlogos/" + league + "/500/" + code.toLowerCase(Locale.ROOT) + ".png";
  }

  // ESPN supplies square canvases with different amounts of transparent padding.
  static Bitmap normalizeLogo(Bitmap image) {
    if (image == null) return null;
    int w = image.getWidth(), h = image.getHeight();
    int[] pixels = new int[w * h];
    image.getPixels(pixels, 0, w, 0, 0, w, h);
    int left = w, top = h, right = -1, bottom = -1;
    int area = 0;
    for (int i = 0; i < pixels.length; i++) {
      if ((pixels[i] >>> 24) < 32) continue;
      area++;
      int x = i % w, y = i / w;
      left = Math.min(left, x);
      right = Math.max(right, x);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y);
    }
    if (area == 0) return null;
    Rect bounds = new Rect(left, top, right + 1, bottom + 1);
    // Balance the visible ink, keeping wide and tall crests inside the same slot.
    float scale =
        Math.min(112f / Math.max(bounds.width(), bounds.height()), (float) Math.sqrt(4400f / area));
    float dx = bounds.width() * scale / 2, dy = bounds.height() * scale / 2;
    Bitmap tile = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888);
    new Canvas(tile)
        .drawBitmap(
            image,
            bounds,
            new RectF(56 - dx, 56 - dy, 56 + dx, 56 + dy),
            new Paint(Paint.FILTER_BITMAP_FLAG));
    return tile;
  }

  private Bitmap logo(SportEvent game, String code) {
    String path = logoPath(game.league.toLowerCase(Locale.ROOT), code);
    if (path.isEmpty()) return null;
    Bitmap cached = logos.get(path);
    if (cached != null || attempts.getOrDefault(path, 0L) > now()) return cached;
    attempts.put(path, now() + 900);
    artwork.execute(
        () -> {
          try {
            Bitmap image =
                cache.load(
                    path,
                    () -> DashboardNet.request("https://a.espncdn.com", path, 512 << 10),
                    Sports::decodeLogo);
            if (image != null)
              v.post(
                  () -> {
                    logos.put(path, image);
                    attempts.remove(path);
                    v.postInvalidateOnAnimation();
                  });
          } catch (java.io.IOException ignored) {
            // Match details never depend on an available logo.
          }
        });
    return null;
  }

  Sports(SceneView view) {
    v = view;
    cache = new ArtworkCache(view.home.getCacheDir(), "team-logos", 6 << 20, 30);
    ball = new BallFeed(view.home);
    prefs = v.home.getSharedPreferences("sports", 0);
    String saved = prefs.getString("teams", OKC);
    if (!saved.isEmpty()) teams.addAll(Arrays.asList(saved.split("\n")));
    hidden = prefs.getBoolean("hide", false);
  }

  private static long now() {
    return System.currentTimeMillis() / 1000;
  }

  private String endpoint() {
    return prefs.getBoolean("testOnly", false)
        ? "test"
        : v.dashboard.service().isEmpty() ? "direct" : v.dashboard.service();
  }

  void serviceConfigured() {
    prefs.edit().remove("testOnly").apply();
  }

  private void reset() {
    poll.reset();
    events = Collections.emptyList();
    cursor = "";
    league = "";
    revealed = null;
    prefs.edit().putString("teams", String.join("\n", teams)).apply();
    load();
    v.invalidate();
  }

  void reconnected() {
    if (!"Offline".equals(status)) return;
    poll.reset();
    if (poll.delay(now()) == 0) load();
  }

  void active(boolean visible) {
    if (!visible) cancelWindow();
    if (v.page != revealed || !visible) revealed = null;
    if (visible && !backend.equals(endpoint())) {
      backend = endpoint();
      poll.reset();
      events = Collections.emptyList();
      poll.visible(false);
    }
    if (!poll.visible(visible)) return;
    v.removeCallbacks(refresh);
    if (pending != null) pending.cancel(true);
    if (visible) load();
  }

  void trim() {
    cancelWindow();
    logos.evictAll();
    cachedEvents = schedule = null;
  }

  void close() {
    active(false);
    worker.shutdownNow();
    artwork.shutdownNow();
  }

  private void load() {
    v.removeCallbacks(refresh);
    long delay = poll.delay(now());
    if (delay < 0) return;
    if (teams.isEmpty()) {
      status = "Choose a team";
      return;
    }
    if (delay > 0) {
      v.postDelayed(refresh, delay * 1000);
      return;
    }
    int token = poll.begin();
    String url = backend;
    List<String> follows = new ArrayList<>(teams);
    if (!url.equals("direct")) follows.removeIf(t -> t.startsWith("be|"));
    if (follows.isEmpty()) {
      status = "Choose a team for this provider";
      return;
    }
    boolean playoffs = !url.equals("direct") && prefs.getBoolean("playoffs", false);
    int window = url.equals("direct") ? 0 : prefs.getInt("days", 7);
    String players = prefs.getString("players", "Shai Gilgeous-Alexander, Jalen Williams");
    if (events.isEmpty()) status = "Loading schedule…";
    pending =
        worker.submit(
            () -> {
              try {
                JSONObject data =
                    url.equals("direct")
                        ? ball.games(follows, players, playoffs, window)
                        : SportFeed.games(url, follows, players, playoffs);
                JSONArray list = data.getJSONArray("events");
                List<SportEvent> result = new ArrayList<>();
                for (int i = 0; i < list.length(); i++) {
                  JSONObject g = list.getJSONObject(i);
                  JSONArray members = g.optJSONArray("teams");
                  String[] associations = new String[members == null ? 0 : members.length()];
                  for (int j = 0; j < associations.length; j++)
                    associations[j] = members.getString(j);
                  SportEvent event =
                      new SportEvent(
                          g.getString("id"),
                          g.getString("league"),
                          g.getString("team"),
                          g.getString("title"),
                          g.getLong("start"),
                          g.getLong("updated"),
                          g.optLong("ended"),
                          g.optLong("expires"),
                          g.getString("state"),
                          g.optString("result"),
                          g.optString("stats"),
                          associations);
                  if (url.equals("direct")) {
                    event.awayCode = g.optString("awayCode");
                    event.homeCode = g.optString("homeCode");
                  }
                  result.add(event);
                }
                v.post(
                    () -> {
                      if (!poll.accepts(token)) return;
                      if (url.equals("direct")
                          || !result.isEmpty()
                          || data.optString("status").isEmpty())
                        events = Collections.unmodifiableList(result);
                      JSONObject seasons = data.optJSONObject("seasons");
                      if (seasons != null) {
                        for (int i = 0; i < teams.size(); i++) {
                          String[] fields = teams.get(i).split("\\|");
                          fields[3] = seasons.optString(fields[0] + ":" + fields[2], fields[3]);
                          teams.set(i, String.join("|", fields));
                        }
                        prefs.edit().putString("teams", String.join("\n", teams)).apply();
                      }
                      finish(data.optString("status"), data.optInt("retry", 86400));
                    });
              } catch (Exception e) {
                v.post(
                    () -> {
                      if (poll.accepts(token))
                        finish(
                            e instanceof java.io.IOException ? "Offline" : "Schedule unavailable",
                            900);
                    });
              }
            });
  }

  private void finish(String message, int delay) {
    status = message;
    poll.schedule(now(), delay);
    v.postDelayed(refresh, poll.delay(now()) * 1000);
    v.invalidate();
  }

  private List<SportEvent> cachedEvents, schedule;
  private String cachedLeague;
  private long scheduleSecond;

  private List<SportEvent> board(boolean tab) {
    if (!tab) return board(false, false);
    long second = now();
    if (events != cachedEvents || !league.equals(cachedLeague) || second != scheduleSecond) {
      schedule = board(true, false);
      cachedEvents = events;
      cachedLeague = league;
      scheduleSecond = second;
    }
    return schedule;
  }

  private List<SportEvent> board(boolean tab, boolean feature) {
    List<SportEvent> list = new ArrayList<>();
    long t = now();
    int days = prefs.getInt("days", 7);
    String primary = teams.isEmpty() ? "" : SportEvent.identity(teams.get(0));
    for (SportEvent g : events) {
      if (tab && !league.isEmpty() && !league.equals(g.league)) continue;
      if (!tab && !feature && g.id.equals(v.dashboard.featuredId)) continue;
      if (!backend.equals("direct") && g.start > t + days * 86400L) continue;
      if (tab || !feature && g.start >= t || g.priority(t, hidden) < 3) list.add(g);
    }
    if (feature)
      list.sort(
          Comparator.comparingInt((SportEvent g) -> g.priority(t, hidden))
              .thenComparingInt(g -> g.teams.contains(primary) ? 0 : 1)
              .thenComparing(SportEvent.CHRONOLOGICAL));
    else list.sort(SportEvent.CHRONOLOGICAL);
    return list;
  }

  List<Dashboard.Feature> features() {
    List<Dashboard.Feature> list = new ArrayList<>();
    long t = now();
    for (SportEvent g : board(false, true)) {
      if (g.priority(t, hidden) < 3)
        list.add(
            new Dashboard.Feature(
                g.id, g.league + stamp(g), g.title, info(g, hidden), null, () -> open(g)));
    }
    return Collections.unmodifiableList(list);
  }

  private String stamp(SportEvent g) {
    if (!status.isEmpty()) return "    " + status;
    if (!hidden && g.delayed(now())) return "    Delayed";
    return g.id.startsWith("be:") && now() - g.updated > 86400
        ? "    Cached " + CLOCK.format(Instant.ofEpochSecond(g.updated))
        : "";
  }

  private String team() {
    return teams.isEmpty() ? "Add a team" : teams.get(0).split("\\|")[5];
  }

  private String empty() {
    if (backend.equals("direct") && status.isEmpty()) return "No upcoming games";
    return status.isEmpty()
        ? "No more games in the next " + prefs.getInt("days", 7) + " days"
        : status;
  }

  void summary(ScenePainter p, float x, float y, float w, float h) {
    List<SportEvent> games = board(false);
    int next = SportEvent.anchor(games, now());
    SportEvent g = next < 0 ? null : games.get(next);
    p.caption(g == null ? "My teams" : g.league, x + .8f, y + 1.85f, 1.35f, MUTED);
    if (g != null && !g.awayCode.isEmpty() && !g.homeCode.isEmpty()) {
      float middle = x + w / 2;
      Bitmap away = logo(g, g.awayCode), home = logo(g, g.homeCode);
      if (away != null && home != null) {
        p.image(away, x + .55f, y + 3.4f, 5.25f, 5.25f, true);
        p.image(home, x + w - 5.8f, y + 3.4f, 5.25f, 5.25f, true);
        p.text(g.awayCode, x + 6.35f, y + 6.59f, 1.65f, PAPER, 5.7f, true);
        p.right(g.homeCode, x + w - 6.35f, y + 6.59f, 1.65f, PAPER, 5.7f);
      } else {
        p.centered(g.awayCode, x + 5.5f, y + 6.85f, 2.3f, PAPER, 9, true);
        p.centered(g.homeCode, x + w - 5.5f, y + 6.85f, 2.3f, PAPER, 9, true);
      }
      Instant start = Instant.ofEpochSecond(g.start);
      String result = g.scheduleLabel(now(), hidden);
      String[] parts = result.split("    ", 2);
      p.centered(
          parts.length == 2
              ? parts[1].split("  ", 2)[0]
              : v.time(start.atZone(Sky.EAST).toLocalTime()),
          middle,
          y + 6.85f,
          2.35f,
          PAPER,
          12.7f,
          true);
      String note = result.isEmpty() ? DAY.format(start) : phase(parts);
      p.right(note, x + w - .8f, y + 1.85f, 1.35f, MUTED, 23);
    } else {
      p.headline(g == null ? team() : g.title, x + .8f, y + 5.85f, 2.25f, w - 1.6f);
      String info = g == null ? empty() : info(g, hidden).replace("  ·  ", "    ");
      p.text(info, x + .8f, y + 8.52f, 1.45f, MUTED, w - 1.6f, false);
    }
    if (h >= 17 && next >= 0 && next + 1 < games.size()) {
      p.rule(x + .8f, y + 10, w - 1.6f);
      SportEvent second = games.get(next + 1);
      p.headline(second.title, x + .8f, y + 13.75f, 1.93f, w - 1.6f);
      p.text(localDate(second), x + .8f, y + 16.52f, 1.42f, MUTED, w - 1.6f, false);
    }
  }

  void openSummary() {
    List<SportEvent> games = board(false);
    int next = SportEvent.anchor(games, now());
    if (next < 0) preferences();
    else open(games.get(next));
  }

  void enterTab() {
    cursor = "";
  }

  private int selected(List<SportEvent> games, int anchor) {
    if (!cursor.isEmpty())
      for (int i = 0; i < games.size(); i++) if (games.get(i).id.equals(cursor)) return i;
    return anchor;
  }

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US).withZone(Sky.EAST);

  private String localDate(SportEvent g) {
    Instant start = Instant.ofEpochSecond(g.start);
    return DAY.format(start) + "    " + v.time(start.atZone(Sky.EAST).toLocalTime());
  }

  private String info(SportEvent event, boolean hide) {
    return event.info(now(), hide).replace(event.date(), localDate(event));
  }

  private List<String> leagues() {
    List<String> names = new ArrayList<>();
    names.add("");
    for (String t : teams) {
      String name = t.split("[|]")[6];
      if (!names.contains(name)) names.add(name);
    }
    return names;
  }

  String scoreLabel() {
    return "Hide scores · " + (hidden ? "On" : "Off");
  }

  void toggleScores() {
    hidden = !hidden;
    prefs.edit().putBoolean("hide", hidden).apply();
    revealed = null;
    v.invalidate();
  }

  void drawTab(ScenePainter p, boolean focused) {
    List<SportEvent> games = board(true);
    long time = now();
    int anchor = SportEvent.anchor(games, time), index = selected(games, anchor);
    List<String> names = leagues();
    int activeLeague = Math.max(0, names.indexOf(league));
    float x = 5.6f;
    for (int i = Math.max(0, activeLeague - 1); i < names.size() && x < 48; i++) {
      String name = names.get(i);
      x = p.tab(name.isEmpty() ? "All leagues" : name, x, 11.6f, 1.84f, name.equals(league), false);
    }
    if (index < 0) {
      cancelWindow();
      p.headline(team(), 5.6f, 26, 3.25f, 88);
      p.text(empty(), 5.6f, 31, 1.7f, MUTED, 88, false);
      if (focused) p.focus(5.6f, 34, 18, 5);
      p.text("My teams", 7.1f, 37.3f, 1.75f, PAPER, 15, true);
      return;
    }
    p.right(
        (index + 1) + " / " + games.size() + stamp(games.get(index)),
        94.4f,
        11.8f,
        1.33f,
        MUTED,
        43);
    int first = index < anchor ? index : Math.max(anchor, index - 4);
    if (logoWindow != games || first != logoFirst) {
      v.removeCallbacks(requestWindow);
      logoWindow = games;
      logoFirst = first;
      v.postDelayed(requestWindow, 280);
    }
    for (int i = first; i < Math.min(first + 5, games.size()); i++) {
      float y = 14.25f + (i - first) * 7.06f;
      SportEvent g = games.get(i);
      boolean active = focused && i == index;
      if (active) p.row(5.6f, y, 88.8f, 6.82f);
      else if (i > first && !(focused && i - 1 == index)) p.rule(7.1f, y - .12f, 85.8f);
      Instant date = Instant.ofEpochSecond(g.start);
      String tipoff = v.time(date.atZone(Sky.EAST).toLocalTime());
      String[] score = g.scheduleLabel(time, hidden).split("    ", 2);
      String[] sides = g.title.split(" at ", 2);
      float baseline = y + 4.05f;
      p.text(DAY.format(date), 7.1f, baseline, 1.63f, active ? FOCUS : PAPER, 13, true);
      if (sides.length == 2) {
        String leagueId = g.league.toLowerCase(Locale.ROOT);
        Bitmap away = logos.get(logoPath(leagueId, g.awayCode));
        Bitmap home = logos.get(logoPath(leagueId, g.homeCode));
        p.right(sides[0], 39.4f, baseline, 1.76f, PAPER, 18.6f);
        p.image(away, 40, y + 1.31f, 4.2f, 4.2f, true);
        p.centered(
            score.length == 2 ? score[1].split("  ", 2)[0] : tipoff,
            50,
            baseline,
            1.86f,
            active || score.length == 2 ? FOCUS : PAPER,
            10.9f,
            true);
        p.image(home, 55.8f, y + 1.31f, 4.2f, 4.2f, true);
        p.text(sides[1], 60.6f, baseline, 1.76f, PAPER, 18.6f, false);
      } else p.headline(g.title, 21, baseline, 1.85f, 56);
      String note = sides.length == 2 ? phase(score) : (score.length == 2 ? score[1] : tipoff);
      p.right(g.league, 92.9f, note.isEmpty() ? baseline : y + 2.92f, 1.44f, MUTED, 13);
      if (!note.isEmpty()) p.right(note, 92.9f, y + 5.16f, 1.44f, FOCUS, 13);
    }
    if (hidden) p.right("Scores hidden", 94.4f, 52.6f, 1.4f, MUTED, 30);
    if (backend.equals("direct"))
      p.text(
          "ESPN    ·    Ball Exclusives    ballexclusives.com/data",
          5.6f,
          52.6f,
          1.32f,
          MUTED,
          58,
          false);
  }

  boolean tabKey(String key, boolean repeat) {
    List<SportEvent> games = board(true);
    int anchor = SportEvent.anchor(games, now()), i = selected(games, anchor);
    if (key.equals("ArrowUp") && i <= 0) return false;
    if (key.equals("ArrowUp")) cursor = games.get(i - 1).id;
    if (key.equals("ArrowDown") && i >= 0 && i + 1 < games.size()) cursor = games.get(i + 1).id;
    if (!repeat && key.equals("Enter")) {
      if (i < 0) preferences();
      else open(games.get(i));
    }
    if (!repeat && (key.equals("ArrowLeft") || key.equals("ArrowRight"))) {
      List<String> names = leagues();
      int target = names.indexOf(league) + (key.equals("ArrowLeft") ? -1 : 1);
      if (target >= 0 && target < names.size()) {
        league = names.get(target);
        cursor = "";
      }
    }
    return true;
  }

  private void open(SportEvent game) {
    Page page = new Page(Screen.SPORTS);
    page.title = game.id;
    v.push(page);
  }

  private final List<String> nearby = new ArrayList<>(3);
  private String displayedGame = "";

  private String phase(String[] parts) {
    if (parts.length == 2) {
      int split = parts[1].indexOf("  ");
      if (split >= 0) return parts[0] + "    " + parts[1].substring(split + 2);
    }
    return parts[0];
  }

  void drawPage(ScenePainter p) {
    nearby.clear();
    displayedGame = v.page.title;
    p.todayBackground();
    SportEvent g = null;
    for (SportEvent e : events) if (e.id.equals(v.page.title)) g = e;
    if (g == null) {
      p.text("Game unavailable  ·  Back", 6, 12, 2, PAPER, 87, false);
      return;
    }
    boolean hide = hidden && revealed != v.page;
    Instant start = Instant.ofEpochSecond(g.start);
    p.caption(g.league, 5.6f, 5.7f, 1.8f, FOCUS);
    p.right(DAY.format(start) + stamp(g), 94.4f, 5.7f, 1.6f, PAPER, 60);
    p.rule(5.6f, 8, 88.8f);
    String[] sides = g.title.split(" at ", 2);
    String[] score = g.scheduleLabel(now(), hide).split("    ", 2);
    if (sides.length == 2) {
      Bitmap away = logo(g, g.awayCode), home = logo(g, g.homeCode);
      for (int side = 0; side < 2; side++) {
        float middle = side == 0 ? 23 : 77;
        String code = side == 0 ? g.awayCode : g.homeCode;
        Bitmap badge = side == 0 ? away : home;
        if (away != null && home != null) p.image(badge, middle - 4.75f, 10, 9.5f, 9.5f, true);
        else p.centered(code, middle, 16.6f, 4.2f, MUTED, 24, true);
        p.centered(sides[side], middle, code.isEmpty() ? 18 : 23, 2.28f, PAPER, 32, true);
      }
      p.centered(score[0].isEmpty() ? "Scheduled" : phase(score), 50, 13, 1.57f, MUTED, 25, false);
      p.centered(
          score.length == 2
              ? score[1].split("  ", 2)[0]
              : v.time(start.atZone(Sky.EAST).toLocalTime()),
          50,
          19,
          3.82f,
          FOCUS,
          21,
          true);
    } else {
      p.headline(g.title, 5.6f, 16, 3.6f, 88);
      p.text(info(g, hide), 5.6f, 22, 2.1f, FOCUS, 88, false);
    }
    if (hide) {
      boolean selected = v.page.index == 0;
      p.rect(40, 24.6f, 20, 4.1f, .6f, selected ? FOCUS : INSET);
      p.centered("Reveal score", 50, 27.26f, 1.62f, selected ? WALL : PAPER, 18, true);
    } else p.lines(g.stats(false), 7, 25, 86, 1.55f, PAPER, 3, false);
    p.rule(5.6f, 31.5f, 88.8f);
    List<SportEvent> related = new ArrayList<>();
    for (SportEvent other : events) if (g.related(other)) related.add(other);
    related.sort(Comparator.comparingLong(e -> e.start));
    int split = 0;
    while (split < related.size() && related.get(split).start < g.start) split++;
    float y = 36;
    for (int i = Math.max(0, split - 1); i < Math.min(related.size(), split + 2); i++) {
      SportEvent e = related.get(i);
      nearby.add(e.id);
      if (nearby.size() == v.page.index) p.row(5.6f, y - 2.86f, 88.8f, 4.55f);
      p.text(i < split ? "Previous" : i == split ? "Next" : "Then", 7, y, 1.5f, MUTED, 9, false);
      p.text(e.title, 17, y, 1.65f, PAPER, 42, false);
      p.text(info(e, hidden), 60, y, 1.45f, MUTED, 34, false);
      y += 4.8f;
    }
    if (hidden && !hide && v.page.index == 0)
      p.text("OK to hide score", 6, 51, 1.5f, PAPER, 50, false);
    p.text(
        g.id.startsWith("be:")
            ? "ESPN   ·   Ball Exclusives"
            : g.id.startsWith("nba:") ? "API-Sports" : "TheSportsDB",
        59,
        51,
        1.35f,
        MUTED,
        36,
        false);
  }

  void pageKey(String key, boolean repeat) {
    if (repeat) return;
    if (key.equals("Escape")) {
      revealed = null;
      v.back();
    } else if (key.equals("ArrowUp")) v.page.index = Math.max(0, v.page.index - 1);
    else if (key.equals("ArrowDown") && displayedGame.equals(v.page.title))
      v.page.index = Math.min(nearby.size(), v.page.index + 1);
    else if (key.equals("Enter")) {
      if (v.page.index == 0 && hidden) revealed = revealed == v.page ? null : v.page;
      else if (v.page.index > 0
          && displayedGame.equals(v.page.title)
          && v.page.index <= nearby.size()) {
        v.page.title = nearby.get(v.page.index - 1);
        v.page.index = 0;
        revealed = null;
      }
    }
  }

  void testSchedules() {
    boolean dev = prefs.getBoolean("testOnly", false);
    new AlertDialog.Builder(v.home)
        .setTitle(dev ? "Turn off test schedules?" : "Test TheSportsDB schedules?")
        .setMessage(
            dev
                ? "Return to your regular sports provider."
                : "For development only. Sends selected team IDs directly to TheSportsDB. Limited"
                    + " schedules, no live scores.")
        .setPositiveButton(
            dev ? "Turn off" : "Enable",
            (d, b) -> {
              prefs.edit().putBoolean("testOnly", !dev).apply();
              reset();
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  void preferences() {
    Page p = v.panels.panel("My Teams");
    settingsPage = p;
    settings(p);
    v.push(p);
  }

  private void settings(Page p) {
    p.labels.clear();
    p.actions.clear();
    p.add(
        endpoint().equals("direct") ? "Add team" : "Add team, athlete or competition",
        () -> options("", ""));
    p.add(
        "NBA player stats",
        () ->
            edit(
                "Player names, separated by commas",
                prefs.getString("players", "Shai Gilgeous-Alexander, Jalen Williams"),
                value -> {
                  prefs.edit().putString("players", value).apply();
                  reset();
                }));
    p.add(
        scoreLabel(),
        () -> {
          toggleScores();
          settings(p);
        });
    int days = prefs.getInt("days", 7);
    if (!endpoint().equals("direct"))
      p.add(
          "Schedule   " + days + " days",
          () -> {
            prefs.edit().putInt("days", days == 7 ? 14 : days == 14 ? 30 : 7).apply();
            reset();
            settings(p);
          });
    boolean playoffs = prefs.getBoolean("playoffs", false);
    if (!endpoint().equals("direct"))
      p.add(
          "Playoffs only   " + (playoffs ? "On" : "Off"),
          () -> {
            prefs.edit().putBoolean("playoffs", !playoffs).apply();
            reset();
            settings(p);
          });
    for (String follow : teams) {
      String[] f = follow.split("\\|");
      p.add(
          (follow.equals(teams.get(0)) ? "★  " : "") + f[5] + "  ·  " + f[6],
          () -> {
            Page sub = v.panels.panel(f[5]);
            sub.add(
                "Make primary",
                () -> {
                  teams.remove(follow);
                  teams.add(0, follow);
                  reset();
                  settings(p);
                  v.back();
                });
            sub.add(
                "Unfollow",
                () -> {
                  teams.remove(follow);
                  reset();
                  settings(p);
                  v.back();
                });
            sub.note = f[1] + "  ·  " + f[6] + "  ·  " + f[3];
            v.push(sub);
          });
    }
    boolean dev = prefs.getBoolean("testOnly", false);
    p.note =
        dev
            ? "TheSportsDB development feed. Limited team list and schedules."
            : endpoint().equals("direct")
                ? "ESPN regular seasons where available. Ball Exclusives for recent games and"
                    + " scores."
                : endpoint().isEmpty()
                    ? "Set the dashboard service URL to load sports."
                    : "Follow teams and choose a primary team. Player stats depend on provider"
                        + " coverage.";
    p.index = Math.min(p.index, p.labels.size() - 1);
    v.invalidate();
  }

  private void edit(String title, String initial, java.util.function.Consumer<String> onSave) {
    EditText field = new EditText(v.home);
    field.setSingleLine();
    field.setFilters(
        new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(500)});
    field.setText(initial);
    new AlertDialog.Builder(v.home)
        .setTitle(title)
        .setView(field)
        .setPositiveButton("Save", (d, b) -> onSave.accept(field.getText().toString().trim()))
        .setNegativeButton("Cancel", null)
        .show();
  }

  private void options(String leagueId, String heading) {
    Page p = v.panels.panel(heading.isEmpty() ? "Sports" : heading);
    String url = endpoint();
    p.add("Back", v::back);
    p.note = "Loading…";
    v.push(p);
    worker.execute(
        () -> {
          try {
            JSONObject data =
                url.equals("direct") ? ball.options(leagueId) : SportFeed.options(url, leagueId);
            JSONArray choices = data.getJSONArray("items");
            List<String> values = new ArrayList<>();
            for (int i = 0; i < choices.length(); i++) {
              String value = choices.getString(i);
              if (value.split("\\|").length == 7 && !value.contains("\n")) values.add(value);
            }
            v.post(
                () -> {
                  if (v.page != p || !url.equals(endpoint())) return;
                  if (values.isEmpty()) {
                    p.note = data.optString("status", "No coverage for this season.");
                    v.invalidate();
                    return;
                  }
                  if (leagueId.isEmpty()) {
                    p.labels.clear();
                    p.actions.clear();
                    p.note = data.optString("status", "");
                    Set<String> sports = new LinkedHashSet<>();
                    for (String value : values) sports.add(value.split("\\|")[1]);
                    for (String sport : sports)
                      p.add(
                          sport,
                          () -> {
                            Page leagues = v.panels.panel(sport);
                            for (String value : values) {
                              String[] f = value.split("\\|");
                              if (sport.equals(f[1]))
                                leagues.add(
                                    f[6] + (f[0].equals("nba") ? "  ·  API-Sports" : ""),
                                    () -> options(f[0] + ":" + f[2], f[6]));
                            }
                            v.push(leagues);
                          });
                  } else choices(p, values, "");
                  v.invalidate();
                });
          } catch (Exception e) {
            v.post(
                () -> {
                  if (v.page == p) {
                    p.note = "Couldn’t load sports. Go back to retry.";
                    v.invalidate();
                  }
                });
          }
        });
  }

  private void choices(Page p, List<String> values, String query) {
    p.labels.clear();
    p.actions.clear();
    p.note =
        endpoint().equals("direct")
            ? "Select a team to follow or unfollow. Back returns to the league list."
            : "Select to follow or unfollow. Athletes appear only with confirmed entries.";
    p.add(
        query.isEmpty() ? "Search" : "Search   " + query,
        () ->
            edit(
                "Search",
                query,
                s -> {
                  p.index = 0;
                  choices(p, values, s);
                }));
    for (String option : values) {
      String name = option.split("\\|")[5];
      if (!name.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) continue;
      String old = null;
      for (String f : teams)
        if (SportEvent.identity(f).equals(SportEvent.identity(option))) old = f;
      String previous = old;
      p.add(
          (previous != null ? "✓  " : "") + name,
          () -> {
            if (previous != null) teams.remove(previous);
            else if (teams.size() < 24) teams.add(option);
            else {
              p.note = "Unfollow a team first. Limit of 24.";
              v.invalidate();
              return;
            }
            reset();
            settings(settingsPage);
            choices(p, values, query);
          });
    }
    if (p.labels.size() == 1) p.note = "No matches. Try a different search.";
    v.invalidate();
  }
}
