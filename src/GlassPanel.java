package ca.qp.afterimage;

import static ca.qp.afterimage.ScenePainter.*;

import android.graphics.*;
import ca.qp.afterimage.SceneView.Page;

/** Floating controls in the scene's 100-unit coordinate space. */
final class GlassPanel {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
  private final RectF box = new RectF(59, 3, 96, 53.25f);
  private BitmapShader material;
  private final RectF target = new RectF();
  private final FocusMotion motion = new FocusMotion();
  private final Shader rim =
      new LinearGradient(
          59,
          3,
          96,
          53,
          new int[] {0xaaffffff, 0x24ffffff, 0x08ffffff, 0x62ffffff},
          null,
          Shader.TileMode.CLAMP);
  private final Shader sheen =
      new LinearGradient(
          59,
          3,
          90,
          51,
          new int[] {0x26ffffff, 0x0affffff, 0x00ffffff, 0x16ffffff},
          null,
          Shader.TileMode.CLAMP);
  private final Shader pill =
      new LinearGradient(61, 0, 94, 0, 0x47fff9ef, 0x26ffffff, Shader.TileMode.CLAMP);

  void reset() {
    motion.reset();
  }

  GlassPanel() {
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
  }

  void draw(
      ScenePainter scene,
      SceneView v,
      Page page,
      Canvas c,
      float u,
      float t,
      Bitmap backdrop,
      int tint) {
    boolean quick = page.quick();
    c.save();
    c.translate((1 - t) * 41 * u, 0);
    c.save();
    c.scale(u, u);
    paint.setStyle(Paint.Style.STROKE);
    paint.setColor(Color.argb(Math.round(25 * t), 0, 0, 0));
    paint.setStrokeWidth(.68f);
    for (int i = 0; i < 3; i++) {
      float spread = i * .56f;
      c.drawRoundRect(
          59 - spread, 3.56f - spread, 96 + spread, 53.81f + spread, 3 + spread, 3 + spread, paint);
    }
    paint.setStyle(Paint.Style.FILL);
    if (backdrop != null) {
      if (material == null) {
        material = new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(100f / backdrop.getWidth(), 56.25f / backdrop.getHeight());
        material.setLocalMatrix(m);
      }
      paint.setShader(material);
      paint.setAlpha(Math.round(255 * t));
      c.drawRoundRect(box, 3, 3, paint);
      paint.setShader(null);
    }
    paint.setColor(backdrop == null ? 0xf01a1c22 : tint);
    paint.setAlpha(Math.round(paint.getAlpha() * t));
    c.drawRoundRect(box, 3, 3, paint);
    paint.setColor(Color.WHITE);
    paint.setAlpha(Math.round(255 * t));
    paint.setShader(sheen);
    c.drawRoundRect(box, 3, 3, paint);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(.09f);
    paint.setShader(rim);
    c.drawRoundRect(box, 3, 3, paint);
    paint.setShader(null);
    page.first = Math.max(page.index - 7, Math.min(page.first, page.index));
    float step = quick ? 4.92f : 4.12f;
    float top = quick ? 10.2f : 9.6f;
    float y = top + (page.index - page.first) * step;
    target.set(60.6f, y, 94.4f, y + step - .35f);
    RectF focus = motion.follow(v, target, 165);
    float stretch = Math.min(.45f, Math.abs(focus.top - y) * .12f);
    paint.setStyle(Paint.Style.FILL);
    paint.setShader(pill);
    c.drawRoundRect(
        focus.left, focus.top - stretch, focus.right, focus.bottom + stretch, 3, 3, paint);
    paint.setShader(null);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(.065f);
    paint.setColor(Color.argb(Math.round(99 * t), 255, 255, 255));
    c.drawRoundRect(
        focus.left, focus.top - stretch, focus.right, focus.bottom + stretch, 3, 3, paint);
    paint.setStrokeWidth(.085f);
    paint.setColor(Color.argb(Math.round(87 * t), 255, 252, 240));
    c.drawLine(focus.left + 2.4f, focus.top - stretch, focus.centerX(), focus.top - stretch, paint);
    c.restore();
    scene.text(page.title, 62.4f, 7.97f, quick ? 2.65f : 2.25f, PAPER, 31, true);
    y = top;
    for (int i = page.first; i < Math.min(page.first + 8, page.labels.size()); i++, y += step) {
      String label = page.labels.get(i);
      int split = quick ? label.indexOf('·') : -1;
      boolean active = i == page.index;
      float cy = y + (step - .35f) / 2;
      if (quick) {
        c.save();
        c.scale(u, u);
        c.translate(63.35f, cy);
        icon(c, i, t);
        c.restore();
      }
      scene.text(
          split < 0 ? label : label.substring(0, split).trim(),
          quick ? 65.8f : 62,
          cy + .55f,
          active ? 1.64f : 1.55f,
          PAPER,
          quick ? 20 : 31,
          active);
      if (split >= 0) {
        String value = label.substring(split + 1).trim();
        if (i == 3) {
          boolean on = value.equals("On");
          scene.rect(88.8f, cy - .92f, 3.65f, 1.84f, 1, on ? 0xff71bd99 : 0x4dffffff);
          scene.rect(on ? 90.78f : 89, cy - .73f, 1.46f, 1.46f, .73f, PAPER);
        } else scene.right(value, 92.35f, cy + .49f, 1.43f, active ? PAPER : MUTED, 7);
      } else if (quick) {
        scene.text("›", 91.5f, cy + .58f, 2.1f, MUTED, 2, false);
      }
    }
    if (page.note != null) scene.lines(page.note, 62, y + .45f, 31, 1.23f, MUTED, 6, false);
    if ("About QP-OS".equals(page.title)) scene.image(v.dashboard.logo, 62, 35, 16, 3, true);
    c.restore();
  }

  private void icon(Canvas c, int i, float t) {
    paint.setColor(PAPER);
    paint.setAlpha(Math.round(255 * t));
    paint.setStrokeWidth(.14f);
    switch (i) {
      case 0:
        c.drawRoundRect(-1, -.76f, 1, .76f, .19f, .19f, paint);
        c.drawLine(-.82f, .42f, -.19f, -.26f, paint);
        c.drawLine(-.19f, -.26f, .78f, .7f, paint);
        c.drawCircle(.49f, -.31f, .1f, paint);
        break;
      case 1:
        c.drawCircle(0, 0, .92f, paint);
        c.drawLine(0, -.55f, 0, 0, paint);
        c.drawLine(0, 0, .4f, .22f, paint);
        break;
      case 2:
        c.drawArc(-.94f, -.96f, .98f, .96f, 17, 236, false, paint);
        c.drawArc(-.38f, -1.22f, 1.26f, .38f, 57, 165, false, paint);
        break;
      case 3:
        c.drawArc(-1.22f, -.94f, 1.22f, 2.7f, 209, 122, false, paint);
        c.drawArc(-1.22f, -2.7f, 1.22f, .94f, 29, 122, false, paint);
        c.drawCircle(0, 0, .31f, paint);
        break;
      case 4:
        c.drawLine(-.58f, -.86f, -.58f, .86f, paint);
        c.drawLine(-.58f, -.86f, .9f, 0, paint);
        c.drawLine(-.58f, .86f, .9f, 0, paint);
        break;
      case 5:
        c.drawArc(-1, -.8f, 1, 1.2f, 155, 230, false, paint);
        c.drawLine(-.17f, .4f, .47f, -.28f, paint);
        break;
      case 6:
        c.drawLine(-1, -.08f, 0, -.94f, paint);
        c.drawLine(0, -.94f, 1, -.08f, paint);
        c.drawLine(-.77f, -.22f, -.77f, .81f, paint);
        c.drawLine(.77f, -.22f, .77f, .81f, paint);
        c.drawLine(-.77f, .81f, .77f, .81f, paint);
        break;
      case 7:
        for (int j = -1; j <= 1; j++) {
          float x = j == 0 ? .44f : -.44f;
          c.drawLine(-.93f, j * .72f, x - .26f, j * .72f, paint);
          c.drawLine(x + .26f, j * .72f, .93f, j * .72f, paint);
          c.drawCircle(x, j * .72f, .25f, paint);
        }
    }
  }
}
