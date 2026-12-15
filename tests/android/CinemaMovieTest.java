package ca.qp.afterimage;

import java.time.LocalDate;
import java.util.*;
import org.json.*;

/** Synthetic TMDB payloads. Run on a JVM with org.json or an Android test runner. */
public class CinemaMovieTest {
  private static JSONObject result(Object results) throws Exception {
    return new JSONObject().put("results", results);
  }

  private static JSONObject region(String code, int type, String date) throws Exception {
    JSONObject release = new JSONObject().put("type", type).put("release_date", date);
    return new JSONObject()
        .put("iso_3166_1", code)
        .put("release_dates", new JSONArray().put(release));
  }

  private static JSONObject provider(int id) throws Exception {
    return new JSONObject().put("provider_id", id).put("provider_name", "Platform " + id);
  }

  private static CinemaMovie observe(JSONObject info, CinemaMovie previous) throws Exception {
    JSONObject row = CinemaMovie.observation(42, info, previous, LocalDate.of(2026, 11, 1), 100L);
    return new CinemaMovie(new JSONObject(row.toString()));
  }

  public static void main(String[] args) throws Exception {
    JSONArray dates =
        new JSONArray().put(region("US", 3, "2026-11-01")).put(region("CA", 4, "2026-11-01"));
    JSONObject countries =
        new JSONObject().put("US", new JSONObject().put("free", new JSONArray().put(provider(10))));
    JSONObject trailer =
        new JSONObject()
            .put("type", "Trailer")
            .put("site", "YouTube")
            .put("key", "abcdEFG-123")
            .put("official", true);
    JSONObject movie =
        new JSONObject()
            .put("id", 42)
            .put("title", "Synthetic film")
            .put("release_date", "2026-11-01")
            .put("runtime", 108)
            .put("release_dates", result(dates))
            .put("watch/providers", result(countries))
            .put(
                "videos",
                result(
                    new JSONArray()
                        .put(trailer)
                        .put(new JSONObject(trailer.toString()).put("official", false))));
    CinemaMovie foreign = observe(movie, null);
    assert foreign.date == null && foreign.offers.isEmpty() && foreign.link.isEmpty();
    assert foreign.trailers.size() == 1;
    dates.put(region("CA", 2, "2026-11-02T00:00:00.000Z"));
    JSONObject ca =
        new JSONObject().put("link", "https://www.themoviedb.org/movie/42/watch?locale=CA");
    int id = 0;
    for (String type : Arrays.asList("flatrate", "free", "ads", "rent", "buy"))
      ca.put(type, new JSONArray().put(provider(++id)).put(provider(id)));
    countries.put("CA", ca);
    CinemaMovie baseline = observe(movie, null);
    CinemaMovie refreshed =
        new CinemaMovie(
            CinemaMovie.observation(42, movie, baseline, LocalDate.of(2026, 11, 1), 200L));
    List<CinemaMovie> mixed =
        Arrays.asList(refreshed, baseline, refreshed, refreshed, refreshed, refreshed);
    assert CinemaMovie.oldest(mixed, 0, 4) == 100L;
    assert CinemaMovie.oldest(mixed, 2, 4) == 200L;
    assert CinemaMovie.oldest(mixed, 5, 4) == 200L;
    assert baseline.date.equals(LocalDate.of(2026, 11, 2));
    assert baseline.offers.size() == 5 && baseline.platforms.size() == 5;
    assert baseline.available.equals("Available on Platform 1");
    assert !baseline.link.isEmpty();
    assert observe(movie, baseline).change.isEmpty();
    ca.put("free", JSONObject.NULL);
    try {
      observe(movie, baseline);
      throw new AssertionError("Malformed provider list counted as a removal");
    } catch (JSONException expected) {
    }
    ca.put("free", new JSONArray().put(provider(2)).put(provider(6)));
    CinemaMovie changed = observe(movie, baseline);
    assert changed.change.equals("Newly available on Platform 6");
    assert observe(movie, changed).change.isEmpty();
    JSONObject providers = movie.getJSONObject("watch/providers");
    providers.put("success", false);
    try {
      observe(movie, changed);
      throw new AssertionError("Failed provider response treated as a valid snapshot");
    } catch (JSONException expected) {
    }
    providers.remove("success");
    countries.remove("CA");
    CinemaMovie gone = observe(movie, changed);
    assert gone.offers.isEmpty() && gone.change.isEmpty();
    countries.put("CA", ca);
    assert !observe(movie, gone).change.isEmpty();
  }
}
