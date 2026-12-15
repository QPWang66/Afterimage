package ca.qp.afterimage;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

final class DailyArt {
  static final String API = "https://collectionapi.metmuseum.org/public/collection/";
  private static final int LIMIT = 8 * 1024 * 1024;

  private static void download(String address, OutputStream out, int limit) throws IOException {
    URL url = new URL(address);
    if (!url.getProtocol().equals("https")
        || !(url.getAuthority().equals("images.metmuseum.org") || address.startsWith(API)))
      throw new IOException();
    HttpURLConnection c = (HttpURLConnection) url.openConnection();
    c.setRequestProperty("User-Agent", "Afterimage/2.0 (personal museum viewer)");
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(5000);
    c.setReadTimeout(8000);
    try {
      if (c.getResponseCode() != 200 || c.getContentLength() > limit) throw new IOException();
      try (InputStream in = c.getInputStream()) {
        byte[] buffer = new byte[16384];
        for (int n; (n = in.read(buffer)) != -1; ) {
          if ((limit -= n) < 0) throw new IOException();
          out.write(buffer, 0, n);
        }
      }
    } finally {
      c.disconnect();
    }
  }

  static JSONObject get(String path) throws Exception {
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    download(API + path, data, 512 * 1024);
    return new JSONObject(data.toString("UTF-8"));
  }

  private static JSONObject pick(File dir, JSONArray history) throws Exception {
    JSONArray ids =
        get("v1.1/search?hasImages=true&departmentId=11&q=landscape&limit=10&offset="
                + new Random().nextInt(880))
            .getJSONArray("objectIDs");
    for (int i = 0; i < ids.length(); i++) {
      int id = ids.getInt(i);
      JSONObject d = get("v1/objects/" + id);
      if (!Boolean.TRUE.equals(d.opt("isPublicDomain"))
          || d.optString("primaryImage").isEmpty()
          || !"Painting".equalsIgnoreCase(d.optString("objectName"))) continue;
      boolean duplicate = false;
      for (int j = 0; j < history.length(); j++)
        if (("met:" + id).equals(history.getJSONObject(j).optString("work_id"))) duplicate = true;
      if (duplicate) continue;
      try {
        JSONObject painting = store(dir, id, d);
        if (painting != null) return painting;
      } catch (IOException unavailable) {
        // A missing or oversized original need not discard the rest of the search page.
      }
    }
    throw new IOException("No eligible painting");
  }

  static JSONObject store(File dir, int id, JSONObject d) throws Exception {
    File temp = File.createTempFile("painting-", ".tmp", dir);
    try {
      try (FileOutputStream out = new FileOutputStream(temp)) {
        download(d.getString("primaryImage"), out, LIMIT);
      }
      BitmapFactory.Options opts = new BitmapFactory.Options();
      opts.inJustDecodeBounds = true;
      BitmapFactory.decodeFile(temp.getPath(), opts);
      if (!"image/jpeg".equals(opts.outMimeType)
          || opts.outHeight < 1080
          || opts.outWidth < 960
          || (long) opts.outWidth * opts.outHeight > 32000000L) return null;
      float scale = Math.max(opts.outWidth / 1920f, opts.outHeight / 1080f);
      int width = Math.round(opts.outWidth / scale), height = Math.round(opts.outHeight / scale);
      opts.inJustDecodeBounds = false;
      opts.inSampleSize = Integer.highestOneBit((int) scale);
      // Same peak cap as Pictures: a near-4K scan decodes at half size, then scales up < 2%.
      while ((long) (opts.outWidth / opts.inSampleSize) * (opts.outHeight / opts.inSampleSize)
          > 4300000L) opts.inSampleSize *= 2;
      Bitmap raw = BitmapFactory.decodeFile(temp.getPath(), opts);
      if (raw == null) return null;
      Bitmap bitmap = Bitmap.createScaledBitmap(raw, width, height, true);
      if (raw != bitmap) raw.recycle();
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      try (OutputStream out =
          new java.security.DigestOutputStream(new FileOutputStream(temp), digest)) {
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)) throw new IOException();
      } finally {
        bitmap.recycle();
      }
      String key = Library.hex(digest.digest()), name = "art-met-" + id + "-" + key + ".jpg";
      if (!temp.renameTo(new File(dir, name))) throw new IOException();
      return new JSONObject()
          .put("work_id", "met:" + id)
          .put("provider", "met")
          .put("public_domain", true)
          .put("image_id", key)
          .put("filename", name)
          .put("title", d.getString("title"))
          .put("artist", d.optString("artistDisplayName"))
          .put("credit", d.optString("creditLine"))
          .put("date", d.optString("objectDate"))
          .put("source", d.getString("objectURL"));
    } finally {
      temp.delete();
    }
  }

  static boolean fetch(Home home, String day) throws Exception {
    File dir = home.getFilesDir();
    JSONArray history = home.library.manifest("daily.json");
    JSONArray known = home.library.manifest("art.json");
    for (int i = 0; i < history.length(); i++) known.put(history.get(i));
    JSONObject item = pick(dir, known);
    history.put(item.put("day", day).put("added_at", System.currentTimeMillis()));
    AtomicFile file = new AtomicFile(new File(dir, "daily.json"));
    FileOutputStream out = file.startWrite();
    try {
      out.write(history.toString().getBytes("UTF-8"));
      file.finishWrite(out);
    } catch (IOException e) {
      file.failWrite(out);
      throw e;
    }
    return true;
  }
}
