package ca.qp.afterimage;

import android.graphics.*;
import android.text.*;
import ca.qp.afterimage.Gallery.Image;
import ca.qp.afterimage.SceneView.Page;
import ca.qp.afterimage.SceneView.Screen;
import java.time.*;
import java.util.*;
import org.json.*;

/** Layout coordinates use a 100 by 56.25 TV frame. Text is measured at display resolution. */
final class ScenePainter {
  static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
  static final int PAPER = 0xfffaf5ee, MUTED = 0xffdcd6ce, FOCUS = 0xffffeacf, WALL = 0xff151416;
  static final int LINE = 0x38dcd1c1, INSET = 0xff24211f;
  private final SceneView v;
  private final TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final RectF r = new RectF();
  private final Path heart = new Path();
  private float u;
  private Canvas c;
  final GalleryFrame frame = new GalleryFrame();
  private Image displayed;
  private final FocusMotion outline = new FocusMotion(), highlight = new FocusMotion();
  private long panelStart, appsStart, dockStart;
  private float panelFrom, appsFrom, contrastAlpha = 1;
  private boolean enteringApps;
  private android.widget.ImageView reveal;
  private int rowColumn;
  private Page closing;
  private final Frost frost = new Frost();
  private final GlassPanel glass = new GlassPanel();
  private LinearGradient shade, contrast;
  private float opacity = 1;
  private Shader feather;
  private int featureId;
  private float featureHeight;

  private long start() {
    return FocusMotion.enabled(v) ? android.os.SystemClock.uptimeMillis() : 0;
  }

  void changed(boolean openingPanel) {
    feather = null;
    outline.reset();
    highlight.reset();
    frame.outgoing = null;
    closing = null;
    glass.reset();
    panelFrom = 0;
    panelStart = openingPanel ? start() : 0;
    dockStart = appsStart = 0;
    finishReveal();
  }

  void transition(Page old, Page next) {
    float visible = closing != null ? panelFrom * (1 - progress(panelStart))
        : old.quick() ? panelFrom + (1 - panelFrom) * progress(panelStart) : 0;
    changed(next.screen == Screen.MENU && old.screen != Screen.MENU);
    if (next.quick()) panelFrom = visible;
    if (old.quick() && next.screen == Screen.HOME) {
      panelFrom = visible;
      panelStart = start();
      if (panelStart != 0) closing = old;
    }
    if (old.screen == Screen.HOME && next.screen == Screen.LIVE) revealToday();
    if (old.screen == Screen.HOME && next.screen == Screen.WALLPAPER && next.quiet) fadeDock();
    if (next.screen == Screen.HOME && old.screen != Screen.MENU) enterDock(false);
  }

  // Animate the existing texture above Today. Forecast and schedule layout only run on data
  // changes.
  private void revealToday() {
    if (frame.current == null
        || !FocusMotion.enabled(v)
        || !(v.getParent() instanceof android.widget.FrameLayout)) return;
    reveal = new android.widget.ImageView(v.home);
    reveal.setScaleType(
        frame.fit
            ? android.widget.ImageView.ScaleType.FIT_CENTER
            : android.widget.ImageView.ScaleType.CENTER_CROP);
    reveal.setImageBitmap(frame.current);
    if (v.night()) reveal.setColorFilter(0x720d0804, PorterDuff.Mode.SRC_ATOP);
    ((android.widget.FrameLayout) v.getParent()).addView(reveal);
    reveal.animate().alpha(0).setDuration(280).withEndAction(this::finishReveal).start();
  }

  private void finishReveal() {
    if (reveal == null) return;
    reveal.animate().cancel();
    if (reveal.getParent() != null)
      ((android.view.ViewGroup) reveal.getParent()).removeView(reveal);
    reveal = null;
  }

  void fadeDock() {
    dockStart = start();
  }

  void apps(boolean opening) {
    closing = null;
    appsFrom = appsStart == 0 ? (opening ? 0 : 1) : appsAmount();
    enteringApps = opening;
    appsStart = start();
    enterDock(opening);
  }

  private float appsAmount() {
    float t = progress(appsStart);
    return appsFrom + ((enteringApps ? 1 : 0) - appsFrom) * t;
  }

  private void enterDock(boolean grid) {
    LauncherView dock = v.home.launcher;
    float visible = dock.getAlpha();
    dock.animate().cancel();
    boolean animate = FocusMotion.enabled(v);
    dock.setAlpha(animate ? (visible < 1 ? visible : 0) : 1);
    dock.setTranslationY(animate ? v.getWidth() * (grid ? .018f : .008f) : 0);
    if (animate)
      dock.animate()
          .alpha(1)
          .translationY(0)
          .setDuration(240)
          .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
          .start();
  }

  private float progress(long start) {
    if (start == 0) return 1;
    float t = (android.os.SystemClock.uptimeMillis() - start) / 280f;
    if (t >= 1) return 1;
    v.postInvalidateOnAnimation();
    return 1 - (1 - t) * (1 - t) * (1 - t);
  }

  void todayBackground() {
    background(v.wallpaper());
    boolean overview = v.page.screen == Screen.LIVE && v.dashboard.f.tab == 0;
    image(frost.today(v.pictures.sample(frame.current), overview), 0, 0, 100, 56.25f, false);
  }

  private void appsBackground(float t) {
    Bitmap blur = frost.grid(v.pictures.sample(frame.current));
    if (blur == null) return;
    float zoom = 1.65f * t;
    image(
        blur,
        -zoom,
        -.5625f * zoom,
        100 + 2 * zoom,
        56.25f + 1.125f * zoom,
        false,
        Math.round(255 * t));
    if (v.night()) c.drawColor(Color.argb(Math.round(49 * t), 13, 8, 4));
  }

  void daylight(Daylight daylight, float position) {
    daylight.draw(c, u, v, position);
  }

  void todayMark() {
    p.setColor(PAPER);
    p.setAlpha(255);
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(.12f * u);
    c.drawCircle(6.6f * u, 4.12f * u, .96f * u, p);
    c.drawCircle(7.38f * u, 4.12f * u, .96f * u, p);
    p.setStyle(Paint.Style.FILL);
    caption("Today", 9.55f, 4.72f, 1.62f, PAPER);
  }

  void caption(String label, float x, float baseline, float size, int color) {
    font(size, color, false);
    p.setLetterSpacing(.015f);
    c.drawText(label, x * u, baseline * u, p);
    p.setLetterSpacing(0);
  }

  void feature(Bitmap b, float bottom) {
    if (b == null) return;
    // Feather the feature into the same wallpaper without allocating a full-screen layer.
    if (feather == null || featureId != b.getGenerationId() || featureHeight != bottom) {
      float w = 58 * u, top = 6 * u, h = bottom * u - top;
      BitmapShader photo = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
      Matrix m = new Matrix();
      float scale = Math.max(w / b.getWidth(), h / b.getHeight());
      m.setScale(scale, scale);
      m.postTranslate((w - scale * b.getWidth()) / 2, top + (h - scale * b.getHeight()) / 2);
      photo.setLocalMatrix(m);
      Shader side = new LinearGradient(w * .63f, 0, w, 0, Color.WHITE, 0, Shader.TileMode.CLAMP);
      Shader vertical =
          new LinearGradient(
              0,
              top,
              0,
              top + h,
              new int[] {0, Color.WHITE, Color.WHITE, 0},
              new float[] {0, .23f, .47f, 1},
              Shader.TileMode.CLAMP);
      feather =
          new ComposeShader(
              new ComposeShader(photo, side, PorterDuff.Mode.DST_IN),
              vertical,
              PorterDuff.Mode.DST_IN);
      featureHeight = bottom;
      featureId = b.getGenerationId();
    }
    p.setShader(feather);
    p.setAlpha(255);
    c.drawRect(0, 6 * u, 58 * u, bottom * u, p);
    p.setShader(null);
  }

  void title(String title, float x, float y, float size, float width) {
    font(size, PAPER, false);
    p.setTypeface(Typeface.SERIF);
    float fit = width * u / Math.max(1, p.measureText(title));
    p.setTextSize(size * u * Math.max(.64f, Math.min(1, fit)));
    c.drawText(
        TextUtils.ellipsize(title, p, width * u, TextUtils.TruncateAt.END).toString(),
        x * u,
        y * u,
        p);
  }

  ScenePainter(SceneView v) {
    this.v = v;
    heart.moveTo(16, 27);
    heart.cubicTo(-10, 10, 9, -1, 16, 10);
    heart.cubicTo(23, -1, 42, 10, 16, 27);
    heart.close();
  }

  void trim() {
    finishReveal();
    feather = null;
    closing = null;
    frame.clear();
    displayed = null;
  }

  void draw(Canvas canvas) {
    c = canvas;
    float width = v.getWidth() / 100f;
    if (width != u) {
      outline.reset();
      highlight.reset();
      u = width;
      feather = null;
      contrast =
          new LinearGradient(0, 0, width * 78, 0, 0xb506080b, 0x0006080b, Shader.TileMode.CLAMP);
      shade =
          new LinearGradient(
              0,
              0,
              0,
              56.25f * u,
              new int[] {0x78000000, 0x00060609, 0xed060609},
              new float[] {0, .43f, 1},
              Shader.TileMode.CLAMP);
    }
    Page page = v.page;
    if (v.idle) {
      closing = null;
      background(v.wallpaper());
      if (v.heart) heart(v.wallpaper());
    } else
      switch (page.screen) {
        case HOME:
          boolean grid = v.home.launcher.focus.grid;
          float amount = appsStart == 0 ? (grid ? 1 : 0) : appsAmount();
          background(v.wallpaper(), amount == 1);
          if (amount > 0) appsBackground(amount);
          if (!grid) home();
          break;
        case LIBRARY:
        case SAVED:
          library();
          break;
        case SETTINGS:
          settings(page);
          break;
        case MENU:
          Page parent = v.menuParent();
          if (parent != null && parent.screen == Screen.SETTINGS) {
            settings(parent);
            break;
          }
          if (parent != null && parent.screen == Screen.HOME && v.home.launcher.focus.grid) {
            background(v.wallpaper());
            appsBackground(1);
            v.home.launcher.draw(c);
          } else {
            if (parent != null && (parent.screen == Screen.PHOTO || parent.screen == Screen.MORE)) {
              c.drawColor(WALL);
              image(
                  v.pictures.get(parent.images.get(parent.index), false), 0, 0, 100, 56.25f, true);
            } else if (parent != null && parent.screen == Screen.HOME) {
              background(v.wallpaper());
              home();
              v.home.launcher.draw(c);
            } else if (parent != null && parent.screen == Screen.WALLPAPER)
              background(v.wallpaper());
            else todayBackground();
          }
          panel(page, panelFrom + (1 - panelFrom) * progress(panelStart));
          break;
        case LIVE:
        case SPORTS:
        case CINEMA:
        case WEATHER:
        case ASTRONOMY:
          v.dashboard.draw(this);
          break;
        default:
          viewer(v.current());
      }
    float dock = progress(dockStart);
    if (dock < 1 && (v.idle || page.screen == Screen.WALLPAPER)) {
      opacity = 1 - dock;
      home();
      v.home.launcher.fadeDock(c, opacity);
      opacity = 1;
    }
    c = null;
  }

  void rect(float x, float y, float w, float h, float radius, int color) {
    p.setColor(color);
    if (opacity < 1) p.setAlpha(Math.round(p.getAlpha() * opacity));
    c.drawRoundRect(x * u, y * u, (x + w) * u, (y + h) * u, radius * u, radius * u, p);
  }

  void rule(float x, float y, float width) {
    rect(x, y, width, .07f, 0, LINE);
  }

  void row(float x, float y, float w, float h) {
    if (rowColumn != (int) x) highlight.reset();
    rowColumn = (int) x;
    r.set(x * u, y * u, (x + w) * u, (y + h) * u);
    RectF bounds = highlight.follow(v, r, 95);
    p.setColor(0x42fff1da);
    c.drawRoundRect(bounds, .55f * u, .55f * u, p);
    rect(bounds.left / u, bounds.top / u + .72f, .24f, bounds.height() / u - 1.44f, .12f, FOCUS);
  }

  float tabWidth(String label, float size) {
    font(size, PAPER, false);
    return p.measureText(label) / u;
  }

  float tab(String label, float x, float baseline, float size, boolean active, boolean focused) {
    float width = tabWidth(label, size);
    if (focused) rect(x - 1.15f, baseline - size * 1.44f, width + 2.3f, size * 2.2f, 2f, FOCUS);
    else if (active) rect(x, baseline + 1, width, .19f, .09f, FOCUS);
    text(label, x, baseline, size, focused ? WALL : active ? FOCUS : MUTED, width + .25f, false);
    return x + width + 4.3f;
  }

  void centered(
      String label,
      float center,
      float baseline,
      float size,
      int color,
      float width,
      boolean emphasis) {
    font(size, color, emphasis);
    float actual = Math.min(width, p.measureText(label) / u);
    text(label, center - actual / 2, baseline, size, color, width, emphasis);
  }

  void right(String text, float end, float y, float size, int color, float width) {
    font(size, color, false);
    float actual = Math.min(width, p.measureText(text) / u);
    text(text, end - actual, y, size, color, width, false);
  }

  void shade(float x, float y, float w, float h) {
    c.save();
    c.translate(x * u, y * u);
    c.scale(w / 100, h / 56.25f);
    p.setShader(shade);
    p.setAlpha(Math.round(255 * opacity));
    c.drawRect(0, 0, 100 * u, 56.25f * u, p);
    p.setShader(null);
    c.restore();
  }

  void focus(float x, float y, float w, float h) {
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(.18f * u);
    r.set((x - .3f) * u, (y - .3f) * u, (x + w + .3f) * u, (y + h + .3f) * u);
    p.setColor(FOCUS);
    c.drawRoundRect(outline.follow(v, r, 110), 1.1f * u, 1.1f * u, p);
    p.setStyle(Paint.Style.FILL);
  }

  private void font(float size, int color, boolean emphasis) {
    p.setColor(color);
    if (opacity < 1) p.setAlpha(Math.round(p.getAlpha() * opacity));
    p.setTypeface(emphasis ? MEDIUM : Typeface.DEFAULT);
    p.setTextSize(size * u);
    p.setLetterSpacing(emphasis ? -.018f : 0);
  }

  void headline(String title, float x, float y, float size, float width) {
    font(size, PAPER, true);
    float scale = width * u / Math.max(1, p.measureText(title));
    if (scale < .8f) {
      text(title, x, y, size * .8f, PAPER, width, true);
      return;
    }
    c.save();
    float fit = Math.min(1, scale);
    c.scale(fit, fit, x * u, y * u);
    c.drawText(title, x * u, y * u, p);
    c.restore();
  }

  void text(String s, float x, float y, float size, int color, float max, boolean emphasis) {
    font(size, color, emphasis);
    if (p.measureText(s) <= max * u) {
      c.drawText(s, x * u, y * u, p);
      return;
    }
    CharSequence line = TextUtils.ellipsize(s, p, max * u, TextUtils.TruncateAt.END);
    c.drawText(line, 0, line.length(), x * u, y * u, p);
  }

  private final android.util.LruCache<String, StaticLayout> layouts =
      new android.util.LruCache<>(48);

  float lines(
      String s, float x, float y, float width, float size, int color, int count, boolean emphasis) {
    font(size, color, emphasis);
    // Geometry only depends on these; colour and alpha come from p at draw time.
    String key = u + "|" + width + "|" + size + "|" + count + "|" + emphasis + "|" + s;
    StaticLayout layout = layouts.get(key);
    if (layout == null) {
      layout =
          StaticLayout.Builder.obtain(s, 0, s.length(), p, (int) (width * u))
              .setMaxLines(count)
              .setEllipsize(TextUtils.TruncateAt.END)
              .setIncludePad(false)
              .build();
      layouts.put(key, layout);
    }
    c.save();
    c.translate(x * u, y * u);
    layout.draw(c);
    c.restore();
    return y + layout.getHeight() / u;
  }

  void image(Bitmap b, float x, float y, float w, float h, boolean fit) {
    image(b, x, y, w, h, fit, 255);
  }

  private void image(Bitmap b, float x, float y, float w, float h, boolean fit, int alpha) {
    if (b == null) return;
    float sx = w * u / b.getWidth(), sy = h * u / b.getHeight();
    float scale = fit ? Math.min(sx, sy) : Math.max(sx, sy);
    float dw = b.getWidth() * scale, dh = b.getHeight() * scale;
    float left = (x + w / 2) * u - dw / 2, top = (y + h / 2) * u - dh / 2;
    r.set(left, top, left + dw, top + dh);
    p.setColor(Color.WHITE);
    p.setAlpha(Math.round(alpha * opacity));
    c.save();
    c.clipRect(x * u, y * u, (x + w) * u, (y + h) * u);
    c.drawBitmap(b, null, r, p);
    c.restore();
  }

  private void background(Image im) {
    background(im, false);
  }

  private void background(Image im, boolean covered) {
    Bitmap b = v.pictures.get(im, false);
    if (b != null) {
      if (b != frame.current || displayed != im) {
        contrastAlpha = titleContrast(v.pictures.sample(b));
        if (im == v.current()) v.pictures.keepCurrent(im);
      }
      displayed = im;
      frame.show(b, im.art, v.idle && b != frame.current && FocusMotion.enabled(v));
    }
    if (!v.idle) frame.outgoing = null;
    if (!covered || v.pictures.sample(frame.current) == null) frame.draw(c, v, v.night());
  }

  // Sample the title area once per wallpaper, keeping dark images open.
  static float titleContrast(Bitmap sample) {
    if (sample == null) return 1;
    int light = 0;
    for (int y = 24; y < 38; y += 2)
      for (int x = 6; x < 54; x += 3) {
        int rgb = sample.getPixel(x * sample.getWidth() / 96, y * sample.getHeight() / 54);
        light += Color.red(rgb) + 2 * Color.green(rgb) + Color.blue(rgb);
      }
    return .58f + .42f * Math.min(1, light / (112f * 4 * 165));
  }

  private void home() {
    p.setShader(contrast);
    p.setAlpha(Math.round(255 * opacity * contrastAlpha));
    c.drawPaint(p);
    p.setShader(shade);
    p.setAlpha(Math.round(255 * opacity));
    c.drawRect(0, 0, 100 * u, 56.25f * u, p);
    p.setShader(null);
    p.setColor(Color.WHITE);
    p.setAlpha(Math.round(255 * opacity));
    p.setStyle(Paint.Style.STROKE);
    p.setStrokeWidth(.13f * u);
    c.drawCircle(6.65f * u, 4.93f * u, .95f * u, p);
    c.drawCircle(7.3f * u, 4.93f * u, .95f * u, p);
    p.setStyle(Paint.Style.FILL);
    text("QP-OS", 9.45f, 5.42f, 1.46f, Color.WHITE, 15, true);
    right(v.time(LocalTime.now()), 94.4f, 5.52f, 1.65f, Color.WHITE, 12);
    Image im = displayed;
    if (im == null) return;
    String kind = im.nasa ? "Earth from orbit" : im.art ? im.museum : "Cinema";
    float size = Math.min(6.4f, 112f / Math.max(1, im.title.length()));
    font(size, PAPER, true);
    float titleWidth = p.measureText(im.title) / u;
    if (titleWidth > 76) size *= 76 / titleWidth;
    size = Math.max(3, size);
    font(size, PAPER, true);
    int rows = Math.min(3, (int) Math.ceil(p.measureText(im.title) / (75 * u)));
    float y = 35 - size * (1 + Math.max(0, rows - 1) * 1.25f);
    text(kind, 5.7f, y - .65f, 1.4f, PAPER, 72, false);
    if (rows == 1) text(im.title, 5.6f, 34.8f, size, Color.WHITE, 77, true);
    else lines(im.title, 5.6f, y, 77, size, Color.WHITE, 3, true);
    text(im.caption(), 5.6f, 38.25f, 1.45f, PAPER, 80, false);
  }

  private void heart(Image im) {
    if (im == null) return;
    if (!im.nasa && (v.idle || v.page.screen != Screen.MORE)) {
      boolean selected = !v.idle && v.page.more;
      float x = 87.35f, y = 51.4f;
      rect(x - 2.05f, y - 2.05f, 4.1f, 4.1f, 2.05f, selected ? PAPER : 0xaa353432);
      p.setColor(selected ? WALL : PAPER);
      p.setStyle(Paint.Style.STROKE);
      p.setStrokeWidth(.145f * u);
      p.setStrokeCap(Paint.Cap.ROUND);
      if (v.loadingSince != 0) {
        long elapsed = android.os.SystemClock.uptimeMillis() - v.loadingSince;
        float sweep = (float) (135 - 85 * Math.cos(elapsed * .007));
        r.set((x - .95f) * u, (y - .95f) * u, (x + .95f) * u, (y + .95f) * u);
        c.drawArc(r, elapsed * .44f - 90, sweep, false, p);
        v.postInvalidateDelayed(32);
      } else {
        c.drawRoundRect(
            (x - .98f) * u, (y - .52f) * u, (x + .62f) * u, (y + .85f) * u, .23f * u, .23f * u, p);
        c.drawLine((x - .54f) * u, (y - .93f) * u, (x + .77f) * u, (y - .93f) * u, p);
        c.drawLine((x + .99f) * u, (y - .72f) * u, (x + .99f) * u, (y + .4f) * u, p);
        c.drawArc(
            (x + .57f) * u, (y - .93f) * u, (x + .99f) * u, (y - .51f) * u, 270, 90, false, p);
        c.drawLine((x - .86f) * u, (y + .59f) * u, (x - .38f) * u, (y + .12f) * u, p);
        c.drawLine((x - .38f) * u, (y + .12f) * u, (x + .25f) * u, (y + .77f) * u, p);
        c.drawPoint((x + .2f) * u, (y - .11f) * u, p);
      }
      p.setStrokeCap(Paint.Cap.BUTT);
      p.setStyle(Paint.Style.FILL);
    }
    rect(90.3f, 49.35f, 4.1f, 4.1f, 2.05f, 0xaa353432);
    c.save();
    c.translate(91.14f * u, 50.22f * u);
    c.scale(.076f * u, .076f * u);
    p.setColor(PAPER);
    p.setStrokeWidth(2);
    p.setStyle(im.saved > 0 ? Paint.Style.FILL : Paint.Style.STROKE);
    c.drawPath(heart, p);
    p.setStyle(Paint.Style.FILL);
    c.restore();
  }

  private void viewer(Image im) {
    if (im == null) {
      background(null);
      return;
    }
    if (v.page.quiet && v.page.screen == Screen.WALLPAPER) {
      background(im);
      if (v.page.more || v.loadingSince != 0 || v.heart) heart(im);
      return;
    }
    if (im.art) {
      c.drawColor(0xff201e1c);
      Bitmap b = v.pictures.get(im, false);
      if (b != null && b != frame.current) {
        frame.current = b;
        v.pictures.keepCurrent(im);
      }
      if (v.page.quiet) {
        image(frame.current, 0, 0, 100, 56.25f, true);
        if (v.page.more || v.loadingSince != 0) heart(im);
        return;
      }
      image(frame.current, 2, 2.25f, 68, 51.75f, true);
      float y = lines(im.museum, 72, 15, 23, 1.14f, MUTED, 2, false);
      y = lines(im.title, 72, y + 1, 23, 2.35f, PAPER, 5, true);
      y = lines(im.caption(), 72, y + 1.2f, 23, 1.32f, PAPER, 4, false);
      lines(
          "Public domain" + (im.credit.isEmpty() ? "" : " · " + im.credit),
          72,
          y + 1.5f,
          23,
          1.1f,
          MUTED,
          4,
          false);
    } else if (v.page.screen == Screen.MORE || im.poster) {
      c.drawColor(0xff201e1c);
      Bitmap b = v.pictures.get(im, false);
      if (b != null && b != frame.current) {
        frame.current = b;
        v.pictures.keepCurrent(im);
      }
      image(frame.current, 0, 0, 100, 56.25f, true);
    } else {
      background(im);
      p.setShader(shade);
      p.setAlpha(190);
      c.drawRect(0, 0, 100 * u, 56.25f * u, p);
      p.setShader(null);
      text(im.title, 6, 46, 4.5f, PAPER, 86, true);
    }
    heart(im);
  }

  private static final String[] STORAGE = {
    "Local wallpapers", "Cinema", "Art", "NASA", "Cinema previews", "Free on TV"
  };

  private void settings(Page root) {
    todayBackground();
    boolean child = root != v.page;
    Page section = child ? v.page : v.panels.section;
    boolean inside = child || v.panels.inside;
    text("Settings", 5.6f, 6.6f, 4.32f, PAPER, 31, true);
    if (child) {
      text(section.title, 38.5f, 6.36f, 2.5f, PAPER, 44, true);
      if (section.labels.size() > 8)
        right((section.index + 1) + " / " + section.labels.size(), 93, 6.2f, 1.45f, MUTED, 10);
    }
    rule(5.6f, 8.65f, 88.8f);
    for (int i = 0; i < Panels.CATEGORIES.length; i++) {
      boolean active = root.index == i;
      float y = 11 + i * 6.6f;
      if (active && !inside) row(5.6f, y, 27.6f, 5.6f);
      if (active && inside) rect(5.6f, y + 1, .22f, 3.6f, .1f, FOCUS);
      text(Panels.CATEGORIES[i], 7.1f, y + 3.52f, 2.08f, active ? FOCUS : MUTED, 25, true);
    }
    if (child && section.images != null) {
      for (int i = 0; i < section.labels.size(); i++) {
        String label = section.labels.get(i);
        float top = 11 + i * 13.45f;
        if (i == section.index) row(37, top, 57.4f, 12.65f);
        Image sample = section.images.get(i);
        if (sample != null)
          image(v.pictures.get(sample, true), 38.5f, top + .94f, 19.15f, 10.77f, sample.art);
        text(label, 60, top + 5.82f, 2.62f, i == section.index ? FOCUS : PAPER, 19, true);
        text(
            i == Gallery.CINEMA
                ? "Movie stills"
                : i == Gallery.ART ? "Museum collections" : "Earth from orbit",
            60,
            top + 8.45f,
            1.43f,
            MUTED,
            31,
            false);
        String state =
            sample == null
                ? (i == v.home.prefs.getInt("wallpapers", -1) ? "Pending" : "Get photos")
                : i == v.source ? "Current" : "";
        right(state, 93, top + 5.6f, 1.38f, MUTED, 13);
      }
      return;
    }
    section.first = Math.max(section.index - 7, Math.min(section.first, section.index));
    for (int i = section.first; i < Math.min(section.first + 8, section.labels.size()); i++) {
      boolean active = inside && section.index == i;
      float y = 11 + (i - section.first) * 4.6f;
      if (active) row(37, y, 57.4f, 4.42f);
      else if (i > section.first && !(inside && section.index == i - 1)) rule(37, y - .09f, 57.4f);
      String label = section.labels.get(i);
      int divider =
          !child
                  || section.title.equals("Visible sections")
                  || section.title.equals("Gallery preferences")
              ? label.indexOf('·')
              : -1;
      text(
          divider < 0 ? label : label.substring(0, divider).trim(),
          38.5f,
          y + 2.87f,
          1.68f,
          active ? FOCUS : PAPER,
          divider < 0 ? 54.5f : 37,
          false);
      if (divider >= 0)
        right(
            label.substring(divider + 1).trim(), 93, y + 2.87f, 1.55f, active ? FOCUS : MUTED, 16);
    }
    if (section.storage != null) {
      float top = 14 + section.labels.size() * 4.6f;
      for (int i = 0; i < STORAGE.length; i++) {
        float y = top + 3.95f * i;
        boolean detail = i >= 1 && i <= 3;
        if (!detail) rule(38.5f, y - 2.4f, 54.5f);
        text(STORAGE[i], detail ? 40 : 38.5f, y, 1.63f, detail ? MUTED : PAPER, 34, !detail);
        right(section.storage[i], 93, y, 1.68f, PAPER, 18);
      }
    }
    if (section.note != null) {
      float top = child ? 13 + Math.min(8, section.labels.size()) * 4.6f : 49;
      lines(section.note, 38.5f, top, 54.5f, 1.34f, MUTED, top > 46 ? 3 : 6, false);
    }
    if ("About QP-OS".equals(section.title)) image(v.dashboard.logo, 38.5f, 35, 20, 3, true);
  }

  private void panel(Page page, float t) {
    c.drawColor(Color.argb(Math.round(100 * t), 0, 0, 0));
    opacity = t;
    glass.draw(
        this,
        v,
        page,
        c,
        u,
        t,
        page.quick() ? frost.from(v.pictures.sample(frame.current)) : null,
        frost.tint);
    opacity = 1;
  }

  void exitPanel(Canvas canvas) {
    if (closing == null) return;
    float t = progress(panelStart);
    if (t == 1) closing = null;
    else {
      c = canvas;
      panel(closing, panelFrom * (1 - t));
      c = null;
      v.home.launcher.postInvalidateOnAnimation();
    }
  }

  private void library() {
    todayBackground();
    boolean saved = v.page.screen == Screen.SAVED;
    text(
        saved || v.favoritesOnly() ? "Saved" : Gallery.SOURCES[v.source],
        6.1f,
        8.12f,
        4.5f,
        PAPER,
        40,
        true);
    if (v.gallery == null) return;
    List<Image> items = saved ? v.gallery.saved : v.gallery.slides;
    if (!items.isEmpty())
      right((v.page.index + 1) + " / " + items.size(), 93, 7.9f, 1.55f, MUTED, 20);
    if (items.isEmpty())
      text(
          saved ? "Save a wallpaper to see it here." : "No images yet.",
          6.1f,
          14,
          1.5f,
          MUTED,
          80,
          false);
    for (int j = 0; j < 15; j++) {
      int i = v.page.first * 5 + j;
      if (i >= items.size()) break;
      Image im = items.get(i);
      float x = 6.9f + j % 5 * 17.55f, y = 10.85f + j / 5 * 13.8f;
      rect(x, y, 16, 9, .85f, 0xff272529);
      image(v.pictures.get(im, true), x, y, 16, 9, true);
      if (i == v.page.index) focus(x, y, 16, 9);
      text(im.title, x, y + 10.8f, 1.27f, PAPER, 16, false);
    }
  }
}
