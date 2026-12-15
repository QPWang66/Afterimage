package ca.qp.afterimage;

import static ca.qp.afterimage.ScenePainter.*;

import android.app.AlertDialog;
import android.graphics.*;
import android.widget.EditText;
import ca.qp.afterimage.DashboardFocus.Card;
import ca.qp.afterimage.DashboardFocus.Mode;
import ca.qp.afterimage.SceneView.Page;
import ca.qp.afterimage.SceneView.Screen;
import com.caverock.androidsvg.SVG;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.time.*;
import java.util.*;

final class Dashboard {
  static final class Feature {
    final String id, eyebrow, title, note;
    final Bitmap image;
    final Runnable open;

    Feature(String id, String eyebrow, String title, String note, Bitmap image, Runnable open) {
      this.id = id;
      this.eyebrow = eyebrow;
      this.title = title;
      this.note = note;
      this.image = image;
      this.open = open;
    }
  }

  private final SceneView v;
  final Cinema cinema;
  final Sports sports;
  final Sky sky;
  final DashboardFocus f = new DashboardFocus();
  private final String[] tabs = {"Overview", "Cinema", "Sports"};
  Bitmap logo;
  boolean visible;
  int generation;
  String featuredId = "";
  private String manual;
  private Feature featured;
  private boolean headerHeld;

  Dashboard(SceneView view) {
    v = view;
    cinema = new Cinema(v);
    sports = new Sports(v);
    sky = new Sky(v);
    configure();
    v.home.background.execute(
        () -> {
          try {
            Bitmap mark = Bitmap.createBitmap(340, 46, Bitmap.Config.ARGB_8888);
            SVG.getFromAsset(v.getResources().getAssets(), "tmdb.svg")
                .renderToCanvas(new Canvas(mark));
            v.post(() -> logo = mark);
          } catch (Exception ignored) {
          }
        });
  }

  static Bitmap qr(String url) {
    try {
      BitMatrix matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 400, 400);
      int[] pixels = new int[160000];
      for (int y = 0; y < 400; y++)
        for (int x = 0; x < 400; x++)
          pixels[y * 400 + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
      return Bitmap.createBitmap(pixels, 400, 400, Bitmap.Config.RGB_565);
    } catch (Exception ignored) {
      return null;
    }
  }

  String service() {
    return v.home.prefs.getString("service", "");
  }

  private boolean enabled(String key) {
    return v.home.prefs.getBoolean("show." + key, true);
  }

  private void configure() {
    f.configure(enabled("Cinema"), enabled("Sports"), enabled("Art of the day"));
  }

  void reset() {
    configure();
    f.reset();
    manual = null;
    featured = null;
    featuredId = "";
  }

  void sync(boolean active) {
    Screen s = v.page.screen;
    if (!active && visible) generation++;
    visible =
        active
            && (s == Screen.LIVE
                || s == Screen.CINEMA
                || s == Screen.SPORTS
                || s == Screen.WEATHER
                || s == Screen.ASTRONOMY);
    boolean live = visible && s == Screen.LIVE;
    cinema.active((live && f.cinema) || (active && s == Screen.CINEMA));
    sports.active((live && f.sports) || (active && s == Screen.SPORTS));
    sky.active(live || visible && s == Screen.ASTRONOMY);
    if (active && (s == Screen.LIVE || s == Screen.WEATHER)) v.refreshWeather();
  }

  void trim() {
    sports.trim();
    if (visible) return;
    featured = null;
    sky.trim();
    cinema.trim();
  }

  void close() {
    cinema.close();
    sports.close();
    sky.close();
  }

  void preferences() {
    v.panels.settings(2);
  }

  Page liveSettings() {
    Page p = v.panels.panel("Today");
    p.add(
        "Location · " + v.city(),
        () -> {
          v.home
              .prefs
              .edit()
              .putString("city", v.city().equals("Toronto") ? "Whitby" : "Toronto")
              .apply();
          p.labels.set(0, "Location · " + v.city());
          v.invalidate();
        });
    p.add(
        "TMDB · " + (MovieToken.configured(v.home) ? "Connected" : "Connect"), cinema::preferences);
    p.add("My Teams", sports::preferences);
    p.add(
        "Visible sections",
        () -> {
          Page modules = v.panels.panel("Visible sections");
          for (String item : new String[] {"Art of the day", "Sports", "Cinema"}) {
            int row = modules.labels.size();
            modules.add(
                item + " · " + (enabled(item) ? "On" : "Off"),
                () -> {
                  v.home.prefs.edit().putBoolean("show." + item, !enabled(item)).apply();
                  modules.labels.set(row, item + " · " + (enabled(item) ? "On" : "Off"));
                  configure();
                  v.invalidate();
                });
          }
          v.push(modules);
        });
    p.note = "Choose what appears in Today. Movie listings use your personal TMDB connection.";
    return p;
  }

  void endpoint() {
    EditText edit = new EditText(v.home);
    edit.setSingleLine();
    edit.setText(service());
    new AlertDialog.Builder(v.home)
        .setTitle("Sports service")
        .setMessage(
            "Leave blank for direct TV updates. Enter an HTTPS address only for a custom provider.")
        .setView(edit)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(
            "Save",
            (d, i) -> {
              String address = edit.getText().toString().trim().replaceFirst("/$", "");
              if (!address.isEmpty() && !address.matches("https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?")) {
                v.home.notice("Use an HTTPS domain without a path");
                return;
              }
              if (!address.isEmpty() && !address.equals(service())) sports.serviceConfigured();
              v.home.prefs.edit().putString("service", address).apply();
              if (v.page.screen == Screen.SETTINGS) {
                v.panels.refreshSection();
                v.invalidate();
              }
              v.home.notice("Service updated");
            })
        .show();
  }

  boolean spotlightFocused() {
    return v.page.screen == Screen.LIVE
        && f.tab == 0
        && f.mode == Mode.CONTENT
        && f.card == Card.SPOTLIGHT;
  }

  boolean key(String key, boolean repeat) {
    Screen screen = v.page.screen;
    if (screen == Screen.MENU) return false;
    if (!visible)
      return screen == Screen.LIVE
          || screen == Screen.CINEMA
          || screen == Screen.SPORTS
          || screen == Screen.WEATHER
          || screen == Screen.ASTRONOMY;
    if (key.equals("m")) {
      if (!repeat) {
        if (screen == Screen.SPORTS || screen == Screen.LIVE && f.tab == 2) sports.preferences();
        else preferences();
      }
      return true;
    }
    if (screen == Screen.CINEMA) {
      cinema.pageKey(key, repeat);
      return true;
    }
    if (screen == Screen.SPORTS) {
      sports.pageKey(key, repeat);
      return true;
    }
    if (screen == Screen.ASTRONOMY || screen == Screen.WEATHER) {
      if (key.equals("Escape")) v.back();
      else if (screen == Screen.WEATHER && key.equals("Enter") && !repeat) {
        v.page.daylight = new Daylight();
        v.invalidate();
      }
      return true;
    }
    if (screen != Screen.LIVE) return false;
    if (!repeat) headerHeld = false;
    if (headerHeld) return true;
    f.radarCount = cinema.radarCount();
    f.radarIndex = Math.min(f.radarIndex, Math.max(0, f.radarCount - 1));
    int oldTab = f.tab;
    switch (f.key(key, repeat)) {
      case WALLPAPER:
        v.goHome();
        v.push(new Page(Screen.WALLPAPER));
        break;
      case BACK:
        v.back();
        break;
      case MENU:
        preferences();
        break;
      case TAB_KEY:
        boolean consumed = f.tab == 1 ? cinema.tabKey(key, repeat) : sports.tabKey(key, repeat);
        if (!consumed && key.equals("ArrowUp")) {
          f.mode = Mode.TABS;
          headerHeld = true;
        }
        break;
      case NEXT:
      case PREV:
        List<Feature> pool = pool();
        int index = 0;
        for (int i = 0; i < pool.size(); i++) if (pool.get(i).id.equals(featuredId)) index = i;
        if (!pool.isEmpty())
          manual = pool.get(Math.floorMod(index + (key.equals("Next") ? 1 : -1), pool.size())).id;
        break;
      case OPEN:
        switch (f.card) {
          case ART:
            if (v.gallery != null && !v.gallery.art.isEmpty()) {
              Page art = new Page(Screen.PHOTO);
              art.images = v.gallery.art;
              art.quiet = true;
              v.push(art);
            } else v.panels.sources();
            break;
          case TEAMS:
            sports.openSummary();
            break;
          case DAYLIGHT:
          case WEATHER:
            Page weather = new Page(Screen.WEATHER);
            if (f.card == Card.DAYLIGHT) weather.daylight = new Daylight();
            v.push(weather);
            break;
          case RADAR:
            cinema.openSummary(f.radarIndex);
            break;
          case SPOTLIGHT:
            if (featured != null) featured.open.run();
            else if (f.cinema) cinema.openSummary(0);
            else v.push(new Page(Screen.WEATHER));
            break;
        }
        break;
      default:
        break;
    }
    if (oldTab != f.tab) {
      sports.cancelWindow();
      if (f.tab == 0 && f.cinema) cinema.prepare();
      v.painter.changed(false);
    }
    if (oldTab != 2 && f.tab == 2) sports.enterTab();
    return true;
  }

  private List<Feature> pool() {
    List<Feature> list = new ArrayList<>();
    if (f.cinema) list.addAll(cinema.features());
    if (f.cinema && cinema.waitingForCover() && manual == null) return list;
    if (f.sports) list.addAll(sports.features());
    if (sky.feature != null) list.add(sky.feature);
    Gallery.Image im = v.wallpaper();
    if (im != null)
      list.add(
          new Feature(
              "local",
              "Wallpaper",
              im.title,
              im.caption(),
              v.pictures.get(im, false),
              () -> v.push(new Page(Screen.WALLPAPER))));
    return list;
  }

  private void spotlight(ScenePainter p, float x, float y, float w, float h) {
    List<Feature> items = pool();
    featured = items.isEmpty() ? null : items.get(0);
    for (Feature item : items) {
      if (item.id.equals(manual)
          || manual == null
              && featuredId.startsWith("movie:")
              && featured.id.startsWith("movie:")
              && item.id.equals(featuredId)) featured = item;
    }
    featuredId = featured == null ? "" : featured.id;

    if (featured == null) {
      p.caption(f.cinema ? "Cinema" : "Today", x + 2.2f, y + 3.2f, 1.35f, MUTED);
      if (f.cinema && cinema.waitingForCover())
        p.text("Checking Canadian releases", x + 2.2f, y + h - 3.2f, 1.65f, PAPER, w - 4.4f, false);
      return;
    }
    if (!featured.id.equals("local")) p.feature(featured.image, y + h);
    p.title(featured.title, x, y + h - 5.7f, 4.28f, w - 1);
    String note = featured.eyebrow + (featured.note.isEmpty() ? "" : "    " + featured.note);
    p.text(note, x + .15f, y + h - 2.02f, 1.48f, PAPER, w - 8, false);
    if (items.size() > 1) {
      int current = items.indexOf(featured);
      p.right((current + 1) + " / " + items.size(), x + w - 1, y + h - 2.02f, 1.24f, PAPER, 6);
    }
  }

  private void frame(ScenePainter p, Card card, float x, float y, float w, float h) {
    if (f.mode == Mode.CONTENT && f.card == card) p.focus(x, y, w, h);
  }

  void draw(ScenePainter p) {
    if (v.page.screen != Screen.LIVE) p.rect(0, 0, 100, 56.25f, 0, WALL);
    switch (v.page.screen) {
      case CINEMA:
        cinema.drawPage(p);
        return;
      case SPORTS:
        sports.drawPage(p);
        return;
      case WEATHER:
        if (v.page.daylight != null && sky.daylight(p, v.page.daylight)) return;
        p.todayBackground();
        sky.weather(p, true, 5.6f, 4, 88.8f);
        return;
      case ASTRONOMY:
        sky.detail(p);
        return;
      case LIVE:
        break;
      default:
        return;
    }
    p.todayBackground();
    p.todayMark();
    float width = p.tabWidth(tabs[0], 1.65f);
    for (int i = 1; i < tabs.length; i++)
      if (f.enabled(i)) width += 4.3f + p.tabWidth(tabs[i], 1.65f);
    float x = (100 - width) / 2;
    for (int i = 0; i < tabs.length; i++) {
      if (!f.enabled(i)) continue;
      x = p.tab(tabs[i], x, 4.72f, 1.65f, i == f.tab, f.mode == Mode.TABS && f.tab == i);
    }
    ZonedDateTime now = ZonedDateTime.now(Sky.EAST);
    p.right(v.time(now.toLocalTime()), 94.4f, 4.85f, 2.05f, PAPER, 12);
    if (f.tab != 0) p.rule(5.6f, 7.6f, 88.8f);
    if (f.tab == 1) cinema.drawTab(p, f.mode == Mode.CONTENT);
    else if (f.tab == 2) sports.drawTab(p, f.mode == Mode.CONTENT);
    else {
      float h = f.cinema ? 28 : 40;
      spotlight(p, 5.6f, 8.35f, 49.3f, h);
      frame(p, Card.SPOTLIGHT, 5.6f, 8.35f, 49.3f, h);
      if (f.cinema) {
        p.rule(5.6f, 36.98f, 48.3f);
        cinema.summary(
            p,
            5.6f,
            37.25f,
            49.3f,
            f.mode == Mode.CONTENT && f.card == Card.RADAR ? f.radarIndex : -1);
      }
      float weatherH = f.sports && f.art ? 14.05f : f.sports || f.art ? 17 : 40;
      float weatherY = !f.sports && !f.art ? 19 : 8.35f;
      sky.weather(p, false, 57.4f, weatherY, 37);
      frame(p, Card.WEATHER, 57.4f, weatherY, 37, Math.min(17, weatherH));
      float y = 8.35f + weatherH + 2.6f;
      if (f.sports) {
        float sh = f.art ? 10 : 49 - y;
        p.rule(58.2f, y - 1.3f, 36.2f);
        sports.summary(p, 57.4f, y + (sh - (f.art ? 10 : 17)) / 2, 37, sh);
        frame(p, Card.TEAMS, 57.4f, y, 37, sh);
        y += sh + 2.6f;
      }
      if (f.art) {
        p.rule(58.2f, y - 1.3f, 36.2f);
        if (v.gallery != null && !v.gallery.art.isEmpty()) {
          Gallery.Image work = v.gallery.art.get(0);
          float artHeight = 49 - y;
          float textY = y + Math.max(0, (artHeight - 11) / 2);
          p.image(v.pictures.get(work, true), 82, y + .8f, 12, artHeight - 1.6f, true);
          p.caption("Art of the day", 58.2f, textY + 2.35f, 1.35f, MUTED);
          float bottom = p.lines(work.title, 58.2f, textY + 3.9f, 22.6f, 2.04f, PAPER, 2, true);
          p.text(work.artist, 58.2f, Math.min(48.5f, bottom + 2.1f), 1.4f, MUTED, 22.6f, false);
        } else {
          p.caption("Art of the day", 58.2f, y + 2.35f, 1.35f, MUTED);
          p.text("Choose an art source", 58.2f, y + 6.2f, 2, PAPER, 35, true);
        }
        frame(p, Card.ART, 57.4f, y, 37, 49 - y);
      }
    }
    if (f.tab == 0) sky.footer(p, now);
    if (f.tab == 0) frame(p, Card.DAYLIGHT, 5.1f, 50.85f, 48.3f, 3.85f);
  }
}
