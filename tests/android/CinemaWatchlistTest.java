package ca.qp.afterimage;

import static ca.qp.afterimage.CinemaFeed.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Collectors;

/** Run with the host sqlite3 CLI. Each invocation closes and reopens the temporary database. */
public final class CinemaWatchlistTest {
  private static String sql(Path db, String statement) throws Exception {
    Process p =
        new ProcessBuilder("sqlite3", "-batch", "-bail", db.toString(), statement)
            .redirectErrorStream(true)
            .start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
      String output = reader.lines().collect(Collectors.joining(","));
      if (p.waitFor() != 0) throw new AssertionError(output);
      return output;
    }
  }

  public static void main(String[] args) throws Exception {
    Path db = Files.createTempFile("watchlist-test-", ".db");
    try {
      // Use a colliding ID in the same database to exercise table isolation even without file
      // isolation.
      sql(
          db,
          "CREATE TABLE favorites(image_id TEXT PRIMARY KEY,saved_at INTEGER); INSERT INTO"
              + " favorites VALUES('42',1);");
      sql(db, CREATE_WATCHLIST);
      for (String id : Arrays.asList("42", "42", "77")) sql(db, ADD_WATCH.replace("?", id));
      sql(db, CREATE_WATCHLIST);
      assert sql(db, READ_WATCH).equals("42,77");
      sql(db, REMOVE_WATCH.replace("?", "42"));
      assert sql(db, "SELECT image_id FROM favorites").equals("42");
      sql(db, "DELETE FROM favorites");
      assert sql(db, READ_WATCH).equals("77");
    } finally {
      Files.deleteIfExists(db);
    }
  }
}
