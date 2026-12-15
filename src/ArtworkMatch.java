package ca.qp.afterimage;

import java.util.Locale;

/** Museum display names can include dates or multiline biographical notes. */
final class ArtworkMatch {
  static String artist(String name) {
    return name.split("[\\n(]", 2)[0].trim().toLowerCase(Locale.ROOT);
  }

  static boolean sameArtist(String target, String candidate) {
    return !target.isEmpty()
        && !target.startsWith("unknown")
        && !target.equals("anonymous")
        && artist(candidate).equals(target);
  }

  static boolean eligible(String target, String candidate, String prefix, String classification) {
    return sameArtist(target, candidate)
        && prefix.trim().isEmpty()
        && classification.matches(
            "(?i)(paintings?|drawings?|prints?|watercolors?|photographs?)([ -].*)?");
  }
}
