package ca.qp.afterimage;

import android.graphics.*;
import android.util.LruCache;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Decode against the destination rectangle, with independent thumbnail and full-size budgets. */
final class Pictures {
  private final SceneView view;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Set<String> pending = new HashSet<>();
  // Match each GPU-only image with a tiny CPU-readable sample for the glass and grid.
  private final Map<Bitmap, Bitmap> samples = new WeakHashMap<>();

  Bitmap sample(Bitmap image) {
    return image != null && image.getConfig() == Bitmap.Config.HARDWARE
        ? samples.get(image)
        : image;
  }

  private final LruCache<String, Bitmap> full = new LruCache<>(2);
  private final LruCache<String, Bitmap> small =
      new LruCache<String, Bitmap>(6 << 20) {
        @Override
        protected int sizeOf(String key, Bitmap image) {
          return image.getAllocationByteCount();
        }
      };
  private volatile int generation;

  Pictures(SceneView view) {
    this.view = view;
  }

  Bitmap get(Gallery.Image image, boolean thumb) {
    if (image == null) return null;
    String file = image.file;
    LruCache<String, Bitmap> cache = thumb ? small : full;
    Bitmap cached = cache.get(file);
    if (cached != null) return cached;
    String key = (thumb ? "small:" : "full:") + file;
    if (!pending.add(key)) return null;
    int token = generation;
    boolean upload = !thumb && view.isHardwareAccelerated();
    int width = Math.min(1920, view.getResources().getDisplayMetrics().widthPixels);
    worker.execute(
        () -> {
          if (generation != token) return;
          Bitmap raw =
              image.bundled
                  ? bundled(file, thumb)
                  : decode(
                      new File(view.getContext().getFilesDir(), file).getPath(),
                      thumb ? width / 5 : width,
                      thumb || image.art || image.poster);
          Bitmap tiny = null;
          if (upload && raw != null && generation == token) {
            tiny = Frost.sample(raw);
            Bitmap gpu = raw.copy(Bitmap.Config.HARDWARE, false);
            if (gpu != null) {
              raw.recycle();
              raw = gpu;
            }
          }
          Bitmap bmp = raw, preview = tiny;
          view.post(
              () -> {
                if (token != generation) {
                  if (bmp != null) bmp.recycle();
                  return;
                }
                if (bmp == null) {
                  if (!thumb && image == view.current())
                    view.home.notice("Image unavailable on this TV");
                  return;
                }
                pending.remove(key);
                if (preview != null) samples.put(bmp, preview);
                cache.put(file, bmp);
                view.postInvalidateOnAnimation();
                if (!thumb) view.ready(image);
              });
        });
    return null;
  }

  private Bitmap bundled(String file, boolean thumb) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    int width = Math.min(1920, view.getResources().getDisplayMetrics().widthPixels);
    opts.inSampleSize = thumb ? 4 : 1;
    if (thumb) opts.inPreferredConfig = Bitmap.Config.RGB_565;
    try (java.io.InputStream in = view.getResources().getAssets().open("nasa/" + file)) {
      Bitmap b = BitmapFactory.decodeStream(in, null, opts);
      if (b == null) return null;
      if (thumb) {
        width /= 5;
        float scale = Math.min((float) width / b.getWidth(), width * .5625f / b.getHeight());
        return scaled(b, Math.round(b.getWidth() * scale), Math.round(b.getHeight() * scale));
      }
      if (b.getWidth() > width)
        return scaled(
            b, width, Math.max(1, Math.round((float) b.getHeight() * width / b.getWidth())));
      return b;
    } catch (java.io.IOException unavailable) {
      return null;
    }
  }

  private Bitmap decode(String path, int width, boolean fit) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(path, opts);
    if (opts.outWidth <= 0) return null;
    float x = (float) opts.outWidth / width, y = opts.outHeight / (width * .5625f);
    float ratio =
        Math.max(
            1, fit || Math.max(x, y) > 1.65f * Math.min(x, y) ? Math.max(x, y) : Math.min(x, y));
    int targetWidth = Math.max(1, Math.round(opts.outWidth / ratio));
    int targetHeight = Math.max(1, Math.round(opts.outHeight / ratio));
    opts.inJustDecodeBounds = false;
    opts.inSampleSize = Integer.highestOneBit((int) ratio);
    while ((long) (opts.outWidth / opts.inSampleSize) * (opts.outHeight / opts.inSampleSize)
        > 4300000L) opts.inSampleSize *= 2;
    opts.inPreferredConfig = width < 720 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
    Bitmap raw = BitmapFactory.decodeFile(path, opts);
    if (raw == null) return null;
    return scaled(raw, targetWidth, targetHeight);
  }

  private static Bitmap scaled(Bitmap raw, int targetWidth, int targetHeight) {
    Bitmap scaled = Bitmap.createScaledBitmap(raw, targetWidth, targetHeight, true);
    if (scaled != raw) raw.recycle();
    return scaled;
  }

  void cancel() {
    generation++;
    pending.clear();
  }

  void trim() {
    cancel();
    small.evictAll();
    full.evictAll();
    samples.clear();
  }

  void close() {
    trim();
    worker.shutdownNow();
  }
}
