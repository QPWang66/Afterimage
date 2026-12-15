package ca.qp.afterimage;

import android.graphics.*;
import android.os.SystemClock;

/** A single pass along the daylight interval. The curve represents time, not elevation. */
final class Daylight {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path arc = new Path();
  private final Path[] ridges = new Path[3];
  private final Shader sky =
      new LinearGradient(
          0,
          0,
          0,
          39,
          new int[] {0xff101826, 0xff32435b, 0xffa7776a, 0xfff9ba78},
          new float[] {0, .47f, .81f, 1},
          Shader.TileMode.CLAMP);
  private final Shader glow =
      new RadialGradient(0, 0, 14, 0xaaffbe66, 0x00ffbe66, Shader.TileMode.CLAMP);
  private final long start = SystemClock.uptimeMillis();

  Daylight() {
    for (int i = 0; i < 3; i++) {
      Path ridge = ridges[i] = new Path();
      ridge.moveTo(0, 56.25f);
      for (int k = 0; k <= 200; k++) {
        float a = k * .5f;
        float h =
            (float)
                (Math.sin(a * .14 + i * 2.1) * 1.1
                    + Math.sin(a * .37 + i) * .41
                    + Math.sin(a * 1.1) * .12);
        ridge.lineTo(a, 36 + i * 2.3f + h);
      }
      ridge.lineTo(100, 56.25f);
      ridge.close();
    }
    arc.moveTo(12, 36);
    arc.quadTo(50, 1, 88, 36);
  }

  void draw(Canvas c, float scale, SceneView view, float position) {
    boolean night = position < 0 || position > 1;
    float elapsed =
        FocusMotion.enabled(view)
            ? Math.min(1, (SystemClock.uptimeMillis() - start) / (night ? 2600f : 1700f))
            : 1;
    if (elapsed < 1) view.postInvalidateOnAnimation();
    float t = night ? Math.min(1, elapsed * 1.25f) : elapsed;
    float dusk = night ? Math.max(0, elapsed * 5 - 4) : 0;
    float fraction = (night ? 1 : position) * t * t * (3 - 2 * t);
    float x = 12 + 76 * fraction,
        y = 36 - 70 * fraction * (1 - fraction) + 4 * ((1 - t) * (1 - t) + dusk);
    c.save();
    c.scale(scale, scale);
    paint.setAlpha(255);
    paint.setShader(sky);
    c.drawRect(0, 0, 100, 56.25f, paint);
    paint.setShader(null);
    if (dusk > 0) {
      paint.setColor(Color.argb((int) (dusk * 150), 10, 16, 37));
      c.drawRect(0, 0, 100, 40, paint);
    }
    paint.setColor(0x80fff6dc);
    for (int i = 0; i < 40; i++)
      c.drawCircle((i * 37.31f) % 100, (i * i * 1.82f) % 19, .045f + i % 3 * .018f, paint);

    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(.11f);
    paint.setColor(0x66fff6dc);
    c.drawPath(arc, paint);
    // The horizontal coordinate is linear in time.
    c.save();
    c.clipRect(0, 0, x, 40);
    paint.setColor(0xffffe5b3);
    paint.setStrokeWidth(.16f);
    c.drawPath(arc, paint);
    c.restore();
    paint.setStyle(Paint.Style.FILL);
    c.save();
    c.translate(x, y);
    paint.setAlpha(Math.round(255 * (1 - dusk)));
    paint.setShader(glow);
    c.drawCircle(0, 0, 14, paint);
    paint.setShader(null);
    paint.setColor(0xffffefc5);
    c.drawCircle(0, 0, 2.05f, paint);
    c.restore();

    for (int i = 0; i < 3; i++) {
      paint.setColor(i == 0 ? 0xff855755 : i == 1 ? 0xff483a43 : 0xff1b202a);
      c.drawPath(ridges[i], paint);
    }
    c.restore();
  }
}
