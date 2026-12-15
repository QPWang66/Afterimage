package ca.qp.afterimage;

import android.graphics.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import ca.qp.afterimage.Catalog.Tile;
import com.caverock.androidsvg.SVG;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Draw the dock and the visible Apps window from one set of decoded tiles. */
final class LauncherView extends View {
  final LauncherFocus focus = new LauncherFocus();
  private final Home home;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final RectF box = new RectF();
  private final Matrix matrix = new Matrix();
  Tile[] tiles = new Tile[0], dock = new Tile[0];
  private final FocusMotion motion = new FocusMotion();
  private final RectF ring = new RectF();
  private boolean pressed, paintedGrid;
  private float fade = 1;

  void remember(android.content.SharedPreferences.Editor state) {
    if (tiles.length == 0) return;
    state.putString("resumeDock", focus.dock < dock.length ? dock[focus.dock].id : "qp:all")
        .putString("resumeTile", tiles[focus.index].id)
        .putBoolean("resumeGrid", focus.grid);
  }
  private long edgeAt;
  private int edgeX, edgeY;

  void press(boolean down) {
    if (pressed == down || down && getVisibility() != VISIBLE) return;
    pressedFrom = compression;
    pressedAt = android.os.SystemClock.uptimeMillis();
    pressed = down;
    invalidate();
  }

  private float edgeOffset;
  private int movingFrom = -1;
  private float unit;
  private String held;
  private int steps;
  private long focusedAt, pressedAt;
  private float pressedFrom, compression;
  private final Runnable scroll =
      new Runnable() {
        @Override
        public void run() {
          if (held == null || !focus.grid || getVisibility() != VISIBLE) return;
          int previous = focus.index;
          navigate(held, true);
          if (previous != focus.index) postDelayed(this, ++steps < 3 ? 110 : steps < 6 ? 78 : 55);
        }
      };

  void stopScroll() {
    held = null;
    removeCallbacks(scroll);
  }

  boolean holding(String key) {
    return key.equals(held);
  }

  LauncherView(Home home) {
    super(home);
    this.home = home;
    focus.grid = home.prefs.getBoolean("resumeGrid", false);
  }

  void catalog(Tile[] next, Tile[] pinned) {
    stopScroll();
    String current = tiles.length == 0 ? "" : tiles[focus.index].id;
    String selected = focus.dock < dock.length ? dock[focus.dock].id : "";
    if (tiles.length == 0) {
      selected = home.prefs.getString("resumeDock", "");
      current = home.prefs.getString("resumeTile", "");
    }
    for (Tile tile : tiles) tile.wanted = false;
    for (Tile tile : dock) tile.wanted = false;
    for (Tile tile : next)
      if (tile.members != null)
        for (Tile member : tile.members)
          if (!java.util.Arrays.asList(pinned).contains(member)) member.icon = null;
    tiles = next;
    dock = pinned;
    focus.dockSize = dock.length;
    if (selected.equals("qp:all")) focus.dock = dock.length;
    movingFrom = -1;
    for (int i = 0; i < tiles.length; i++) if (tiles[i].id.equals(current)) focus.index = i;
    for (int i = 0; i < dock.length; i++) if (dock[i].id.equals(selected)) focus.dock = i;
    focus.resize(tiles.length, focus.dock);
    motion.reset();
    // Package updates in the background only refresh the list; onResume reloads icons.
    if (!released) prepare();
    home.scene.invalidate();
  }

  private Bitmap decode(Tile tile) throws Exception {
    if (tile.asset.isEmpty()) return home.appIcon(tile.id);
    Bitmap bitmap = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(bitmap);
    canvas.drawColor(tile.color);
    SVG svg = SVG.getFromAsset(getResources().getAssets(), tile.asset);
    svg.setDocumentWidth("100%");
    svg.setDocumentHeight("100%");
    svg.renderToCanvas(canvas, new RectF(54, 30, 266, 150));
    return bitmap;
  }

  // Scrolling can reuse work already queued for overlapping rows.
  void prepare() {
    int start = focus.firstRow * LauncherFocus.COLUMNS;
    int end = focus.grid ? start + LauncherFocus.ROWS * LauncherFocus.COLUMNS : 0;
    for (int i = 0; i < tiles.length; i++) {
      Tile tile = tiles[i];
      tile.wanted = i >= start && i < end;
    }
    for (Tile tile : dock) {
      tile.wanted = true;
      queue(tile);
    }
    for (Tile tile : tiles) {
      if (!tile.wanted) tile.icon = null;
      else queue(tile);
    }
    invalidate();
  }

  private void queue(Tile tile) {
    if (tile.icon != null || tile.loading) return;
    tile.loading = true;
    worker.execute(() -> load(tile));
  }

  private void load(Tile tile) {
    String asset = tile.asset;
    BitmapShader shader = null;
    boolean skipped = !tile.wanted;
    if (!skipped) {
      try {
        Bitmap source = decode(tile);
        Bitmap hardware = source.copy(Bitmap.Config.HARDWARE, false);
        if (hardware != null) source.recycle();
        shader =
            new BitmapShader(
                hardware != null ? hardware : source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
      } catch (Exception e) {
        android.util.Log.w("Afterimage", "Using text fallback for " + tile.id, e);
      }
    }
    BitmapShader result = shader;
    post(
        () -> {
          tile.loading = false;
          if (!tile.wanted) return;
          if (skipped || !tile.asset.equals(asset)) {
            prepare();
            return;
          }
          tile.icon = result;
          if (focus.grid) postInvalidateOnAnimation();
          else
            for (int i = 0; i < focus.allApps(); i++)
              if (dock[i] == tile) postInvalidateOnAnimation();
        });
  }

  boolean released;

  void release() {
    released = true;
    for (Tile tile : dock) {
      tile.wanted = false;
      tile.icon = null;
    }
    for (Tile tile : tiles) {
      tile.wanted = false;
      tile.icon = null;
    }
  }

  void destroy() {
    stopScroll();
    release();
    worker.shutdownNow();
  }

  void move(Tile item) {
    int i = 0;
    while (i < focus.apps() && !tiles[i].id.equals(item.id)) i++;
    if (i == focus.apps()) return;
    movingFrom = focus.index = i;
    focus.grid = true;
    focus.reveal();
    prepare();
    home.scene.invalidate();
  }

  private void shift(int to) {
    int from = focus.index;
    if (from == to) return;
    Tile tile = tiles[from];
    if (to > from) System.arraycopy(tiles, from + 1, tiles, from, to - from);
    else System.arraycopy(tiles, to, tiles, to + 1, from - to);
    tiles[to] = tile;
    focus.index = to;
    focus.reveal();
  }

  void cancelMove() {
    if (movingFrom < 0) return;
    shift(movingFrom);
    movingFrom = -1;
    prepare();
  }

  private static boolean contains(Tile slot, Tile item) {
    return slot == item || slot.members != null && slot.members.contains(item);
  }

  boolean navigate(String key, boolean repeat) {
    if (tiles.length == 0 || getVisibility() != VISIBLE) return false;
    int oldRow = focus.firstRow;
    int previous = focus.index;
    boolean wasGrid = focus.grid;
    int oldDock = focus.dock;
    boolean inGrid = focus.grid && movingFrom < 0;
    if (movingFrom >= 0) {
      if (key.equals("Enter")) {
        if (focus.index != movingFrom) home.catalog.reorder(tiles);
        movingFrom = -1;

      } else if (key.equals("Escape") || key.equals("m")) {
        cancelMove();
        return true;
      } else {
        int dx = key.equals("ArrowRight") ? 1 : key.equals("ArrowLeft") ? -1 : 0;
        int dy = key.equals("ArrowDown") ? 1 : key.equals("ArrowUp") ? -1 : 0;
        shift(Grid.move(focus.index, focus.apps(), LauncherFocus.COLUMNS, dx, dy));
      }
    } else if (key.equals("m") && focus.grid && focus.index < focus.apps()) {
      home.scene.panels.app(tiles[focus.index]);
      return true;
    } else if (!focus.navigate(key, repeat)) return false;
    if (!wasGrid && focus.grid && oldDock < dock.length) {
      for (int i = 0; i < focus.apps(); i++)
        if (contains(tiles[i], dock[oldDock])) {
          focus.index = i;
          focus.reveal();
          break;
        }
    } else if (wasGrid && !focus.grid && key.equals("ArrowUp")) {
      for (int i = 0; i < dock.length; i++)
        if (contains(tiles[previous], dock[i])) {
          focus.dock = i;
          break;
        }
    }
    if (wasGrid != focus.grid || focus.firstRow != oldRow) motion.reset();
    if (wasGrid == focus.grid
        && (wasGrid ? previous == focus.index : oldDock == focus.dock)
        && key.startsWith("Arrow")) {
      if (!repeat || edgeAt == 0) {
        edgeAt = android.os.SystemClock.uptimeMillis();
        edgeX = key.equals("ArrowLeft") ? -1 : key.equals("ArrowRight") ? 1 : 0;
        edgeY = key.equals("ArrowUp") ? -1 : key.equals("ArrowDown") ? 1 : 0;
      }
    } else edgeAt = 0;
    if (previous != focus.index || oldDock != focus.dock)
      focusedAt = android.os.SystemClock.uptimeMillis();
    if (inGrid && focus.grid && previous != focus.index) {
      if (!repeat && key.startsWith("Arrow")) {
        stopScroll();
        held = key;
        steps = 0;
        postDelayed(scroll, 265);
      }
    }
    if (wasGrid != focus.grid || focus.firstRow != oldRow) prepare();
    else invalidate();
    return true;
  }

  void fadeDock(Canvas canvas, float opacity) {
    fade = opacity;
    canvas.save();
    onDraw(canvas);
    canvas.restore();
    fade = 1;
  }

  private void color(int argb) {
    paint.setColor(argb);
    if (fade < 1) paint.setAlpha(Math.round(Color.alpha(argb) * fade));
  }

  // Fade the individual tiles directly, without a full-resolution compositing buffer.
  @Override
  public boolean hasOverlappingRendering() {
    return false;
  }

  @Override
  protected void onDraw(Canvas canvas) {
    if (tiles.length == 0) return;
    // Match the scene layout units.
    if (paintedGrid != focus.grid) {
      motion.reset();
      paintedGrid = focus.grid;
    }
    unit = getWidth() / 100f;
    if (focus.grid) {
      paint.setTypeface(ScenePainter.MEDIUM);
      paint.setTextSize(4.1f * unit);
      color(0xfffaf5ee);
      canvas.drawText("Apps", 5.6f * unit, 7.85f * unit, paint);
      if (movingFrom >= 0) {
        float x = 7.7f * unit + paint.measureText("Apps");
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(1.35f * unit);
        color(0xffc5bcb3);
        canvas.drawText("Moving   ·   Select to save   ·   Back to cancel", x, 8.12f * unit, paint);
      }
      int start = focus.firstRow * LauncherFocus.COLUMNS;
      for (int i = 0;
          i < LauncherFocus.ROWS * LauncherFocus.COLUMNS && start + i < tiles.length;
          i++) {
        float left = 5.6f + (i % LauncherFocus.COLUMNS) * 18.2f;
        float top = 10.85f + (i / LauncherFocus.COLUMNS) * 13.8f;
        box.set(left * unit, top * unit, (left + 16) * unit, (top + 9) * unit);
        drawTile(canvas, tiles[start + i], start + i == focus.index);
      }
    } else {
      for (int i = 0; i <= focus.allApps(); i++) {
        boolean all = i == focus.allApps();
        float left = 5.6f + i * 13.6f;
        box.set(
            left * unit, 42.725f * unit, (left + (all ? 7.16f : 12.35f)) * unit, 50.625f * unit);
        drawTile(canvas, all ? null : dock[i], i == focus.dock);
      }
    }
    float pad = focus.grid ? .55f : .4f;
    ring.inset(-pad * unit, -pad * .78f * unit);
    RectF cursor = motion.follow(this, ring, held != null && steps > 1 ? 55 : 108);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth((movingFrom < 0 ? .19f : .32f) * unit);
    color(movingFrom < 0 ? ScenePainter.FOCUS : 0xffffc785);
    canvas.save();
    canvas.translate(edgeX * edgeOffset, edgeY * edgeOffset);
    canvas.drawRoundRect(cursor, 1.12f * unit, 1.12f * unit, paint);
    paint.setStyle(Paint.Style.FILL);
    canvas.restore();
    if (fade == 1) home.scene.painter.exitPanel(canvas);
  }

  private void drawTile(Canvas canvas, Tile tile, boolean selected) {
    String name = tile == null ? "All apps" : tile.name;
    float x = box.centerX(), y = box.centerY();
    if (selected) {
      boolean animate = FocusMotion.enabled(this);
      long now = android.os.SystemClock.uptimeMillis();
      float t = animate ? Math.min(1, (now - focusedAt) / 105f) : 1;
      float pressTime = animate ? Math.min(1, (now - pressedAt) / 72f) : 1;
      compression = pressedFrom + ((pressed ? 1 : 0) - pressedFrom) * pressTime;
      if (pressTime < 1) postInvalidateOnAnimation();
      float lift = (focus.grid ? .32f : .21f) * (1 - (1 - t) * (1 - t)) - .39f * compression;
      if (t < 1) postInvalidateOnAnimation();
      edgeOffset = 0;
      if (animate && edgeAt != 0 && now - edgeAt < 190) {
        edgeOffset = .45f * unit * (float) Math.sin(Math.PI * (now - edgeAt) / 190);
        canvas.translate(edgeX * edgeOffset, edgeY * edgeOffset);
        postInvalidateOnAnimation();
      }
      if (!focus.grid) box.offset(0, -.22f * unit);
      ring.set(box);
      box.inset(-lift * unit, -lift * .5625f * unit);
    }
    color(tile == null ? 0xff28282c : tile.color);
    if (tile == null || tile.icon == null || tile.asset.isEmpty())
      canvas.drawRoundRect(box, .85f * unit, .85f * unit, paint);
    color(Color.WHITE);
    if (tile == null) {
      for (int i = -1; i <= 1; i++)
        for (int j = -1; j <= 1; j++)
          canvas.drawCircle(x + i * unit, y + j * unit, .28f * unit, paint);
    } else if (tile.icon != null) {
      float scale = Math.max(box.width() / 320, box.height() / 180);
      matrix.setScale(scale, scale);
      matrix.postTranslate(box.centerX() - 160 * scale, box.centerY() - 90 * scale);
      tile.icon.setLocalMatrix(matrix);
      paint.setShader(tile.icon);
      canvas.drawRoundRect(box, .85f * unit, .85f * unit, paint);
      paint.setShader(null);
    } else {
      if (focus.grid) {
        color(0xffcec4ba);
        paint.setTypeface(ScenePainter.MEDIUM);
        paint.setTextSize(2.25f * unit);
        String initial = name.isEmpty() ? "" : name.substring(0, name.offsetByCodePoints(0, 1));
        canvas.drawText(initial, x - paint.measureText(initial) / 2, y + .75f * unit, paint);
      } else label(canvas, name, y + .4f * unit, 1.1f, false);
    }
    if (selected) {
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(.09f * unit);
      color(0x6afff7ea);
      canvas.drawRoundRect(box, .85f * unit, .85f * unit, paint);
      paint.setStyle(Paint.Style.FILL);
    } else {
      color(0x20000000);
      canvas.drawRoundRect(box, .85f * unit, .85f * unit, paint);
    }
    if (focus.grid) {
      color(selected ? 0xfffaf5ee : 0xffe4e0db);
      label(canvas, name, y + 6.35f * unit, 1.47f, selected);
    } else if (selected) {
      label(canvas, name, 53 * unit, 1.35f, false);
    }
    if (selected) canvas.translate(-edgeX * edgeOffset, -edgeY * edgeOffset);
  }

  private void label(Canvas canvas, String name, float baseline, float size, boolean bold) {
    paint.setTypeface(bold ? ScenePainter.MEDIUM : Typeface.DEFAULT);
    paint.setTextSize(size * unit);
    String text =
        paint.measureText(name) <= box.width()
            ? name
            : TextUtils.ellipsize(name, paint, box.width(), TextUtils.TruncateAt.END).toString();
    float left =
        focus.grid
            ? box.left + (bold ? .5f : .1f) * unit
            : box.centerX() - paint.measureText(text) / 2;
    canvas.drawText(text, left, baseline, paint);
  }
}
