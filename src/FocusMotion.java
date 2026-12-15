package ca.qp.afterimage;

import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** Retarget from the last painted bounds, even if the previous key is still animating. */
final class FocusMotion {
  private final RectF from = new RectF(), target = new RectF(), current = new RectF();
  private long start;
  private int duration;

  void reset() {
    target.setEmpty();
  }

  static boolean enabled(View view) {
    return android.animation.ValueAnimator.areAnimatorsEnabled()
        && !((Home) view.getContext()).prefs.getBoolean("reduceMotion", false);
  }

  RectF follow(View view, RectF bounds, int millis) {
    long now = SystemClock.uptimeMillis();
    if (!target.equals(bounds)) {
      boolean reversing = (bounds.centerX() - target.centerX()) * (target.centerX() - current.centerX())
          + (bounds.centerY() - target.centerY()) * (target.centerY() - current.centerY()) < 0;
      duration = target.isEmpty() || !enabled(view) ? 0 : reversing ? millis * 2 / 3 : millis;
      from.set(current);
      target.set(bounds);
      start = now;
    }
    if (now - start >= duration) current.set(target);
    else {
      float remaining = 1 - (now - start) / (float) duration;
      float t = 1 - remaining * remaining * remaining;
      current.set(
          from.left + (target.left - from.left) * t,
          from.top + (target.top - from.top) * t,
          from.right + (target.right - from.right) * t,
          from.bottom + (target.bottom - from.bottom) * t);
      view.postInvalidateOnAnimation();
    }
    return current;
  }
}
