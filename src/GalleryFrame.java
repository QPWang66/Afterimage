package ca.qp.afterimage;

import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** The same artwork framing and dissolve on Home, in Gallery and in the system dream. */
final class GalleryFrame {
  private static final int MATTE = 0xff201e1c;
  private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
  private final RectF bounds = new RectF();
  Bitmap current, outgoing;
  boolean fit;
  private boolean outgoingFit;
  private long start;

  void show(Bitmap image, boolean art, boolean animate) {
    if (current != image) {
      outgoing = animate ? current : null;
      outgoingFit = fit;
      current = image;
      start = SystemClock.uptimeMillis();
    }
    fit = art || image.getWidth() < image.getHeight();
  }

  void clear() {
    current = outgoing = null;
  }

  void draw(Canvas canvas, View view, boolean night) {
    int width = view.getWidth(), height = view.getHeight();
    long elapsed = SystemClock.uptimeMillis() - start;
    if (elapsed >= 900) outgoing = null;
    if (current == null || (outgoing == null ? fit : outgoingFit)) canvas.drawColor(MATTE);
    if (current == null) return;
    int alpha = 255;
    if (outgoing != null) {
      float t = elapsed / 900f;
      alpha = Math.round(255 * t * t * (3 - 2 * t));
      place(outgoing, outgoingFit, width, height);
      paint.setAlpha(255);
      canvas.drawBitmap(outgoing, null, bounds, paint);
      view.postInvalidateOnAnimation();
    }
    place(current, fit, width, height);
    if (fit && outgoing != null) {
      canvas.save();
      canvas.clipOutRect(bounds);
      canvas.drawColor((alpha << 24) | (MATTE & 0xffffff));
      canvas.restore();
    }
    paint.setAlpha(alpha);
    canvas.drawBitmap(current, null, bounds, paint);
    if (night) canvas.drawColor(0x720d0804);
  }

  private void place(Bitmap image, boolean fit, int width, int height) {
    float x = (float) width / image.getWidth(), y = (float) height / image.getHeight();
    float scale = fit ? Math.min(x, y) : Math.max(x, y);
    float dx = (width - scale * image.getWidth()) / 2;
    float dy = (height - scale * image.getHeight()) / 2;
    bounds.set(dx, dy, width - dx, height - dy);
  }
}
