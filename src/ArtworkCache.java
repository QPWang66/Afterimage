package ca.qp.afterimage;

import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import java.util.function.Function;

/** Worker-only cache of validated public artwork. Each feed has a separate disk budget. */
final class ArtworkCache {
  interface Download {
    byte[] get() throws IOException;
  }

  private final File directory;
  private final long budget, lifetime;

  ArtworkCache(File root, String name, long budget, int days) {
    directory = new File(root, name);
    this.budget = budget;
    lifetime = days * 86400000L;
  }

  Bitmap load(String key, Download download, Function<byte[], Bitmap> decode) throws IOException {
    File file =
        new File(
            directory, UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString());
    if (file.isFile()
        && file.length() <= Math.min(2 << 20, budget)
        && SunTimes.fresh(System.currentTimeMillis(), file.lastModified(), lifetime)) {
      try {
        Bitmap hit = decode.apply(Files.readAllBytes(file.toPath()));
        if (hit != null) return hit;
      } catch (IOException ignored) {
        // Android can reclaim cache files between stat and read.
      }
    }
    byte[] bytes = download.get();
    Bitmap image = decode.apply(bytes);
    if (image != null && bytes.length <= budget) store(file, bytes);
    return image;
  }

  private synchronized void store(File file, byte[] bytes) {
    File temp = null;
    try {
      directory.mkdirs();
      temp = File.createTempFile("art", ".part", directory);
      Files.write(temp.toPath(), bytes);
      Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
      File[] entries = directory.listFiles();
      if (entries == null) return;
      Arrays.sort(entries, Comparator.comparingLong(File::lastModified).reversed());
      long size = bytes.length;
      for (File entry : entries)
        if (!entry.equals(file) && (size += entry.length()) > budget) entry.delete();
    } catch (IOException ignored) {
      // Display the decoded image even if storage is unavailable.
    } finally {
      if (temp != null) temp.delete();
    }
  }
}
