package ca.qp.afterimage;

/** Primary artwork comes first. Alternatives need several independent ratings. */
final class FilmQuality {
  static boolean landscape(int width, int height) {
    return width >= 1920
        && height >= 1080
        && (long) width * height <= 16000000
        && Math.abs((double) width / height - 16.0 / 9) < .025;
  }

  static boolean eligible(int width, int height) {
    return width >= 2000
        && height >= 3000
        && (long) width * height <= 24000000
        && Math.abs((double) width / height - 2.0 / 3) < .012;
  }

  static double rank(boolean primary, double rating, int votes) {
    if (primary) return 11;
    if (votes < 5 || rating < 5.5 || rating > 10) return 0;
    return (rating * votes + 5.0 * 10) / (votes + 10.0);
  }
}
