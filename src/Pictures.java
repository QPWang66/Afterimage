package ca.qp.afterimage;

import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.util.LruCache;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** Decode against the destination rectangle, with independent thumbnail and full-size budgets. */
final class Pictures {
  private final SceneView view;
  private final ExecutorService worker = Home.workers(1);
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
          Bitmap bmp =
              thumb
                  ? decode(view.getContext(), image, width, true)
                  : display(view.getContext(), image, width, upload);
          Bitmap tiny = null;
          // Hardware pixels cannot be read by a software canvas.
          if (bmp != null && bmp.getConfig() == Bitmap.Config.HARDWARE && generation == token) {
            Bitmap small = decode(view.getContext(), image, 480, true);
            if (small != null) {
              tiny = Frost.sample(small);
              small.recycle();
            }
          }
          Bitmap preview = tiny;
          view.post(
              () -> {
                if (token != generation) {
                  if (bmp != null) bmp.recycle();
                  return;
                }
                pending.remove(key);
                if (bmp == null) {
                  if (!thumb && image == view.current())
                    view.home.notice("Image unavailable on this TV");
                  return;
                }
                if (preview != null) samples.put(bmp, preview);
                cache.put(file, bmp);
                view.postInvalidateOnAnimation();
                if (!thumb) view.ready(image);
              });
        });
    return null;
  }

  static Bitmap display(Context context, Gallery.Image image, int width, boolean hardware) {
    Bitmap raw = null;
    if (hardware && Build.VERSION.SDK_INT >= 28) {
      try {
        raw = decodeDisplay(context, image, width);
      } catch (java.io.IOException | IllegalArgumentException unsupported) {
        // Retain the sampled BitmapFactory path for unsupported images and older TVs.
      }
    }
    if (raw == null) raw = decode(context, image, width, false);
    if (!hardware || raw == null || raw.getConfig() == Bitmap.Config.HARDWARE) return raw;
    Bitmap gpu = raw.copy(Bitmap.Config.HARDWARE, false);
    if (gpu == null) return raw;
    raw.recycle();
    return gpu;
  }

  @android.annotation.TargetApi(28)
  private static Bitmap decodeDisplay(Context context, Gallery.Image image, int width)
      throws java.io.IOException {
    ImageDecoder.Source source = image.bundled
        ? ImageDecoder.createSource(context.getAssets(), "nasa/" + image.file)
        : ImageDecoder.createSource(new File(context.getFilesDir(), image.file));
    return ImageDecoder.decodeBitmap(source, (decoder, info, src) -> {
      int w = info.getSize().getWidth(), h = info.getSize().getHeight();
      float ratio = reduction(w, h, width, image.art || image.poster);
      decoder.setTargetSize(Math.max(1, Math.round(w / ratio)), Math.max(1, Math.round(h / ratio)));
      decoder.setAllocator(ImageDecoder.ALLOCATOR_HARDWARE);
    });
  }

  private static float reduction(int w, int h, int width, boolean fit) {
    float x = (float) w / width, y = h / (width * .5625f);
    return Math.max(1, fit || Math.max(x, y) > 1.65f * Math.min(x, y)
        ? Math.max(x, y) : Math.min(x, y));
  }

  static Bitmap decode(Context context, Gallery.Image image, int width, boolean thumb) {
    if (!image.bundled)
      return decode(
          new File(context.getFilesDir(), image.file).getPath(),
          thumb ? width / 5 : width,
          thumb || image.art || image.poster);

    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = thumb ? (width <= 480 ? 16 : 4) : 1;
    if (thumb) opts.inPreferredConfig = Bitmap.Config.RGB_565;
    try (java.io.InputStream in = context.getAssets().open("nasa/" + image.file)) {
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

  private static Bitmap decode(String path, int width, boolean fit) {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(path, opts);
    if (opts.outWidth <= 0) return null;
    float ratio = reduction(opts.outWidth, opts.outHeight, width, fit);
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

  // The renderer owns the outgoing frame until the dissolve ends. Leave the second slot
  // empty until the next preload, rather than retaining the last full-size image all minute.
  void keepCurrent(Gallery.Image image) {
    if (full.get(image.file) != null) full.trimToSize(1);
  }

  void dropThumbnails() {
    small.evictAll();
  }

  void cancel() {
    generation++;
    pending.clear();
  }

  void trim() {
    cancel();
    dropThumbnails();
    full.evictAll();
    samples.clear();
  }

  void close() {
    trim();
    worker.shutdownNow();
  }
}
