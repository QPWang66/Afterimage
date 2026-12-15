package ca.qp.afterimage;

import java.time.LocalDate;
import java.util.*;
import org.json.*;

/** Immutable image metadata shared by daily rotation and the viewer. */
final class Gallery {
  static final String[] SOURCES = {"Cinema", "Art", "NASA"};
  static final int CINEMA = 0, ART = 1, NASA = 2;

  static final class Image {
    final String id, file, title, artist, date, museum, credit;
    final boolean art, poster, filmDownload, nasa, bundled;
    final long added;
    long saved;

    Image(JSONObject row) {
      id = row.optString("image_id");
      file = row.optString("filename");
      title = row.optString("title");
      filmDownload = "tmdb-live".equals(row.optString("provider"));
      added = row.optLong("added_at");
      art = row.has("work_id");
      nasa = "nasa".equals(row.optString("provider"));
      bundled = nasa && added == 0;
      poster = !art && row.optInt("height") > row.optInt("width");
      String author =
          nasa
              ? "NASA   ·   International Space Station"
              : row.optString(art ? "artist" : "director", "");
      artist = author.equals("王家卫") ? "Wong Kar-wai" : author;
      date = nasa ? "" : row.optString(art ? "date" : "year", "");
      museum =
          row.optString("provider").equals("met")
              ? "The Metropolitan Museum of Art"
              : "Art Institute of Chicago";
      credit = row.optString("credit", "");
      saved = row.optLong("saved_at");
    }

    boolean matches(int source) {
      return source == (nasa ? NASA : art ? ART : CINEMA);
    }

    String caption() {
      return artist.isEmpty() ? date : date.isEmpty() ? artist : artist + "   ·   " + date;
    }
  }

  final List<Image> catalog = new ArrayList<>();
  final List<Image> slides = new ArrayList<>(), saved = new ArrayList<>();
  Image daily;
  final List<Image> art = new ArrayList<>();
  final List<String> ids = new ArrayList<>();

  Gallery(Library library, boolean index) {
    JSONArray movies = library.manifest("movies.json");
    if (index) {
      try {
        library.index(movies);
        library.trimBackdrops(movies);
      } catch (Exception e) {
        android.util.Log.w("Afterimage", "Film index incomplete", e);
      }
    }
    JSONArray rows = library.images();
    Map<String, Image> files = new LinkedHashMap<>();
    LocalDate date = LocalDate.now(Sky.EAST);
    String today = date.toString();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject row = rows.optJSONObject(i);
      Image image = new Image(row);
      files.put(image.file, image);
      if (today.equals(row.optString("day"))) daily = image;
      if (image.saved > 0) saved.add(image);
    }
    saved.sort(Comparator.comparingLong((Image im) -> im.saved).reversed());
    for (int i = 0; i < movies.length(); i++) {
      JSONArray movie = movies.optJSONArray(i);
      if (movie == null) continue;
      Image image = files.remove(movie.optString(4));
      if (image != null) catalog.add(image);
    }

    for (Image im : files.values()) if (im.art) art.add(im);
    for (Image im : files.values()) if (im.filmDownload) catalog.add(im);
    catalog.addAll(art);
    for (Image im : files.values()) if (im.nasa) catalog.add(im);
    if (!art.isEmpty())
      Collections.rotate(
          art, daily == null ? -date.getDayOfYear() : -art.indexOf(daily));
    catalog.sort(Comparator.comparingLong((Image im) -> im.added).reversed());
    if (daily != null && catalog.remove(daily)) catalog.add(0, daily);
    select(CINEMA);
  }

  // Browse keeps the full collection. The wallpaper shuffle favors the last successful downloads.
  List<String> rotationIds() {
    List<String> live = new ArrayList<>();
    for (Image image : slides)
      if (image.filmDownload || (image.art || image.nasa) && image.added > 0) live.add(image.id);
    if (live.size() < 2) return Collections.emptyList();
    if (live.size() == 2 && ids.size() > 2) {
      for (String id : ids)
        if (!live.contains(id)) {
          live.add(id);
          break;
        }
    }
    return live;
  }

  Image sample(int source) {
    for (Image image : catalog) if (image.matches(source)) return image;
    return null;
  }

  void select(int source) {
    select(source, false, Collections.emptySet());
  }

  void select(int source, boolean savedOnly, Set<String> hidden) {
    slides.clear();
    ids.clear();
    for (Image im : savedOnly ? saved : catalog)
      if ((savedOnly || im.matches(source)) && !hidden.contains(im.id)) {
        slides.add(im);
        ids.add(im.id);
      }
  }
}
