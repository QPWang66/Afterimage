package ca.qp.afterimage;

import android.animation.ValueAnimator;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.service.dreams.DreamService;
import android.view.View;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Fire OS owns idle detection, playback exemptions and dismissal back to the previous app. */
public final class GalleryDream extends DreamService {
  private Slides slides;

  @Override
  public void onAttachedToWindow() {
    super.onAttachedToWindow();
    setFullscreen(true);
    setInteractive(false);
    slides = new Slides(this);
    setContentView(slides);
  }

  @Override
  public void onDreamingStarted() {
    super.onDreamingStarted();
    if (getSystemService(android.media.AudioManager.class).isMusicActive()) {
      finish();
      return;
    }
    slides.start(this::finish);
  }

  @Override
  public void onDreamingStopped() {
    slides.stop();
    super.onDreamingStopped();
  }

  @Override
  public void onDetachedFromWindow() {
    slides.stop();
    super.onDetachedFromWindow();
  }

  static final class Slides extends View {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    final GalleryFrame frame = new GalleryFrame();
    private Playback playback;
    private boolean dim;

    Slides(Context context) {
      super(context);
      prefs = context.getSharedPreferences("launcher", 0);
    }

    void start(Runnable finish) {
      stop();
      playback = new Playback(finish);
      playback.worker.execute(playback);
    }

    private final class Playback implements Runnable {
      final ExecutorService worker = Executors.newSingleThreadExecutor();
      final Rotation rotation = new Rotation(Collections.emptySet());
      final Runnable finish;
      Gallery gallery;
      int index = -1;

      Playback(Runnable finish) {
        this.finish = finish;
      }

      private void open() {
        Library library = new Library(getContext());
        try {
          gallery = new Gallery(library, false);
        } finally {
          library.close();
        }
        boolean saved = prefs.getBoolean("savedOnly", false);
        Set<String> hidden = prefs.getStringSet("hiddenImages", Collections.emptySet());
        gallery.select(prefs.getInt("wallpapers", Gallery.CINEMA), saved, hidden);
        if (!saved && gallery.slides.isEmpty()) gallery.select(Gallery.NASA, false, hidden);
        if (!saved) rotation.automatic = gallery.rotationIds();
      }

      @Override
      public void run() {
        try {
          if (gallery == null) open();
          int width = Math.min(1920, getResources().getDisplayMetrics().widthPixels);
          while (!gallery.slides.isEmpty() && !worker.isShutdown()) {
            if (index < 0) {
              List<String> pool = rotation.automatic.isEmpty() ? gallery.ids : rotation.automatic;
              index = gallery.ids.indexOf(pool.get(ThreadLocalRandom.current().nextInt(pool.size())));
            } else index = rotation.next(gallery.ids, index, false, true);
            Gallery.Image image = gallery.slides.get(index);
            Bitmap decoded = Pictures.decode(getContext(), image, width, false);
            // Same as Pictures.get: move pixels to the GPU so hours of slides stay off the heap.
            if (decoded != null && isHardwareAccelerated()) {
              Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
              if (gpu != null) {
                decoded.recycle();
                decoded = gpu;
              }
            }
            Bitmap bitmap = decoded;
            if (bitmap != null) {
              boolean dark = night();
              main.post(() -> display(bitmap, image.art, dark));
              return;
            }
            gallery.slides.remove(index);
            gallery.ids.remove(index);
            if (!rotation.automatic.isEmpty()) rotation.automatic.remove(image.id);
            index = -1;
          }
        } catch (RuntimeException e) {
          android.util.Log.w("Afterimage", "Gallery unavailable", e);
        }
        main.post(
            () -> {
              if (playback == this) finish.run();
            });
      }

      private void display(Bitmap bitmap, boolean art, boolean dark) {
        if (playback != this) {
          bitmap.recycle();
          return;
        }
        frame.show(
            bitmap,
            art,
            ValueAnimator.areAnimatorsEnabled() && !prefs.getBoolean("reduceMotion", false));
        dim = dark;
        invalidate();
        if (gallery.slides.size() > 1)
          main.postDelayed(() -> worker.execute(this), prefs.getInt("interval", 60) * 1000L);
      }
    }

    private boolean night() {
      if (!prefs.getBoolean("nightAuto", false)) return prefs.getBoolean("night", false);
      SharedPreferences cache = getContext().getSharedPreferences("forecast", 0);
      String city = prefs.getString("city", "Toronto");
      if (SunTimes.fresh(System.currentTimeMillis(), cache.getLong(city + "Time", 0), 21600000)) {
        try {
          return Sky.night(new JSONObject(cache.getString(city, "{}")));
        } catch (JSONException ignored) {
          // Use the same clock fallback as Home.
        }
      }
      return Sky.night(null);
    }

    void stop() {
      main.removeCallbacksAndMessages(null);
      if (playback != null) playback.worker.shutdownNow();
      playback = null;
      frame.clear();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      frame.draw(canvas, this, dim);
    }
  }
}
