package ca.qp.afterimage;

import java.time.*;
import java.util.*;

/** All dates are Canadian release calendar days, not instants. */
final class CinemaRules {
  static int movieId(boolean art, String file) {
    if (art || file == null || !file.matches("[1-9][0-9]{0,9}-[a-f0-9]+[.]jpg")) return 0;
    long id = Long.parseLong(file.substring(0, file.indexOf('-')));
    return id <= Integer.MAX_VALUE ? (int) id : 0;
  }

  static long distance(LocalDate date, LocalDate today) {
    return date == null ? Long.MAX_VALUE : Math.abs(date.toEpochDay() - today.toEpochDay());
  }

  static LocalDate theatrical(
      LocalDate best, String country, int type, String date, LocalDate today) {
    if ("CA".equals(country) && (type == 2 || type == 3) && date.length() >= 10) {
      try {
        LocalDate candidate = LocalDate.parse(date.substring(0, 10));
        long d = distance(candidate, today);
        if (d < distance(best, today) || (d == distance(best, today) && candidate.isBefore(best)))
          return candidate;
      } catch (DateTimeException ignored) {
      }
    }
    return best;
  }

  static Set<Integer> added(Set<Integer> before, Set<Integer> now) {
    if (before == null || now == null) return Collections.emptySet();
    Set<Integer> newIds = new HashSet<>(now);
    newIds.removeAll(before);
    return newIds;
  }

  static String watchLink(int id, String url) {
    return url.matches(
            "https://www[.]themoviedb[.]org/movie/" + id + "(?:-[a-zA-Z0-9_-]+)?/watch[?]locale=CA")
        ? url
        : "";
  }

  static String trailer(boolean official, String type, String site, String key) {
    return official
            && "Trailer".equals(type)
            && "YouTube".equals(site)
            && key.matches("[a-zA-Z0-9_-]{11}")
        ? "https://www.youtube.com/watch?v=" + key
        : "";
  }
}
