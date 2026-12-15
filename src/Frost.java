package ca.qp.afterimage;

import android.graphics.*;

/** Small compositing layers sampled once per wallpaper change. */
final class Frost {
  private final Bitmap sample = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
  private final Bitmap apps = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);

  private final Bitmap overview = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
  private final Bitmap lists = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
  private int source;
  private final Shader reading, foot, dense;

  Frost() {
    reading =
        new LinearGradient(
            0,
            0,
            96,
            0,
            new int[] {0xa5090b10, 0x90090b10, 0xbc090b10, 0xc2090b10},
            new float[] {0, .32f, .58f, 1},
            Shader.TileMode.CLAMP);
    dense = new LinearGradient(0, 0, 96, 0, 0xd60a0c10, 0xab0a0c10, Shader.TileMode.CLAMP);
    foot =
        new LinearGradient(
            0,
            0,
            0,
            54,
            new int[] {0x9807080a, 0x0007080a, 0x0007080a, 0xb807080a},
            new float[] {0, .18f, .46f, .88f},
            Shader.TileMode.CLAMP);
  }

  private void compose(Bitmap blur) {
    Canvas a = new Canvas(overview), b = new Canvas(lists);
    Paint p = new Paint();
    overview.eraseColor(0);
    lists.eraseColor(0);
    p.setAlpha(88);
    a.drawBitmap(blur, 0, 0, p);
    p.setAlpha(175);
    b.drawBitmap(blur, 0, 0, p);
    p.setAlpha(255);
    p.setShader(reading);
    a.drawPaint(p);
    p.setShader(foot);
    a.drawPaint(p);
    p.setShader(dense);
    b.drawPaint(p);
  }

  Bitmap today(Bitmap wallpaper, boolean open) {
    if (wallpaper == null) return null;
    if (wallpaper.getGenerationId() != source) from(wallpaper);
    return open ? overview : lists;
  }

  int tint;

  static Bitmap sample(Bitmap wallpaper) {
    Bitmap b = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
    float scale = Math.max(96f / wallpaper.getWidth(), 54f / wallpaper.getHeight());
    float x = wallpaper.getWidth() * scale / 2, y = wallpaper.getHeight() * scale / 2;
    new Canvas(b)
        .drawBitmap(
            wallpaper,
            null,
            new RectF(48 - x, 27 - y, 48 + x, 27 + y),
            new Paint(Paint.FILTER_BITMAP_FLAG));
    return b;
  }

  Bitmap from(Bitmap wallpaper) {
    if (wallpaper == null) return null;
    if (source == wallpaper.getGenerationId()) return sample;
    source = wallpaper.getGenerationId();
    Bitmap input =
        wallpaper.getWidth() == 96 && wallpaper.getHeight() == 54 ? wallpaper : sample(wallpaper);
    // Two separable box passes. No source bitmap retained, even during Gallery rotation.
    int[] pixels = new int[96 * 54], scratch = new int[pixels.length];
    input.getPixels(pixels, 0, 96, 0, 0, 96, 54);
    for (int i = 0; i < 2; i++) {
      blur(pixels, scratch, 96, 54);
      blur(scratch, pixels, 54, 96);
    }
    sample.setPixels(pixels, 0, 96, 0, 0, 96, 54);
    compose(sample);
    int light = 0;
    for (int j = 0; j < pixels.length; j++)
      if (j % 96 >= 60) {
        int rgb = pixels[j];
        light += Color.red(rgb) + 2 * Color.green(rgb) + Color.blue(rgb);
      }
    int luma = light / (36 * 54 * 4);
    tint = Color.argb(118 + luma / 3, 23, 26, 32);
    // Bake the grid scrim into the small sample, so a transition draws just one overlay.
    for (int i = 0; i < pixels.length; i++) {
      float h = (i / 96) / 53f;
      float lightness =
          .5f * (1 - Math.max(0, Math.max(.58f - 3.2f * h, Math.min(.7f, (h - .46f) * 1.67f))));
      int rgb = pixels[i];
      pixels[i] =
          Color.rgb(
              6 + (int) (Color.red(rgb) * lightness),
              7 + (int) (Color.green(rgb) * lightness),
              10 + (int) (Color.blue(rgb) * lightness));
    }
    apps.setPixels(pixels, 0, 96, 0, 0, 96, 54);
    return sample;
  }

  Bitmap grid(Bitmap wallpaper) {
    return from(wallpaper) == null ? null : apps;
  }

  private static void blur(int[] in, int[] out, int w, int h) {
    for (int y = 0; y < h; y++) {
      int r = 0, g = 0, b = 0;
      for (int x = -4; x < w; x++) {
        int add = in[y * w + Math.max(0, Math.min(w - 1, x + 2))];
        int drop = x > 0 ? in[y * w + Math.max(0, x - 3)] : 0;
        r += Color.red(add) - Color.red(drop);
        g += Color.green(add) - Color.green(drop);
        b += Color.blue(add) - Color.blue(drop);
        if (x >= 0) out[x * h + y] = Color.rgb(r / 5, g / 5, b / 5);
      }
    }
  }
}
