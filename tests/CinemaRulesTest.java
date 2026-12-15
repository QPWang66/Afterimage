package ca.qp.afterimage;

import static ca.qp.afterimage.CinemaRules.*;

import java.time.LocalDate;
import java.util.*;

public class CinemaRulesTest {
  public static void main(String[] args) {
    LocalDate day = LocalDate.of(2026, 3, 8);
    assert theatrical(null, "US", 3, "2026-03-08", day) == null;
    assert theatrical(null, "CA", 4, "2026-03-08", day) == null;
    assert theatrical(null, "CA", 1, "2026-03-08", day) == null;
    assert theatrical(null, "CA", 3, "2026-02-31", day) == null;
    LocalDate ca = theatrical(null, "CA", 2, "2026-03-09T00:00:00.000Z", day);
    assert ca.equals(day.plusDays(1));
    assert theatrical(ca, "CA", 3, "2025-03-09", day).equals(ca);
    assert theatrical(ca, "CA", 3, "2026-03-08", day).equals(day);
    assert movieId(false, "123-1234567890abcdef.jpg") == 123;
    assert movieId(true, "123-1234567890abcdef.jpg") == 0;
    assert movieId(false, "123") == 0;
    assert movieId(false, "9999999999999-1234567890abcdef.jpg") == 0;
    assert movieId(false, "123-file.jpg") == 0;
    assert watchLink(42, "https://www.themoviedb.org/movie/42/watch?locale=CA").length() > 0;
    assert watchLink(42, "https://www.themoviedb.org/movie/42-movie/watch?locale=CA").length() > 0;
    assert watchLink(42, "https://www.themoviedb.org/movie/421/watch?locale=CA").isEmpty();
    assert watchLink(42, "https://www.themoviedb.org/movie/42/watch?locale=US").isEmpty();
    assert watchLink(42, "https://www.themoviedb.org.evil/movie/42/watch?locale=CA").isEmpty();
    assert trailer(true, "Trailer", "YouTube", "abcDE_12345").endsWith("abcDE_12345");
    assert trailer(false, "Trailer", "YouTube", "abcDE_12345").isEmpty();
    assert trailer(true, "Trailer", "YouTube", "a?cDE_12345").isEmpty();
    assert trailer(true, "Clip", "YouTube", "abcDE_12345").isEmpty();
    Set<Integer> first = new HashSet<>(Arrays.asList(1, 2));
    assert added(null, first).isEmpty();
    assert added(first, first).isEmpty();
    assert added(first, null).isEmpty();
    assert added(first, new HashSet<>(Arrays.asList(2, 3))).equals(Collections.singleton(3));
    assert first.equals(new HashSet<>(Arrays.asList(1, 2)));
  }
}
