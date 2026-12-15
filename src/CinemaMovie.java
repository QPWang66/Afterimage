package ca.qp.afterimage;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

/** A single successful Canadian observation. Keep no foreign availability in the local cache. */
final class CinemaMovie {
  private static final String[] TYPES = {"flatrate", "free", "ads", "rent", "buy"};
  private static final String[] LABELS = {"Subscription", "Free", "With ads", "Rent", "Buy"};
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US);

  final int id;
  final long updated;
  final String title, overview, poster, backdrop, link, yearRuntime, release, change, available;
  final List<String> offers, trailers;
  final LocalDate date;
  final Set<Integer> platforms;

  static JSONObject observation(
      int id, JSONObject info, CinemaMovie previous, LocalDate today, long stamp)
      throws JSONException {
    if (info.getInt("id") != id || info.isNull("title") || info.getString("title").trim().isEmpty())
      throw new JSONException("Invalid movie");
    JSONObject row = new JSONObject();
    for (String key :
        new String[] {"id", "title", "overview", "poster_path", "backdrop_path", "runtime"})
      if (!info.isNull(key)) row.put(key, info.get(key));
    String premiere = info.optString("release_date");
    if (premiere.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) row.put("year", premiere.substring(0, 4));
    row.put("updated", stamp);
    JSONArray regions = info.getJSONObject("release_dates").getJSONArray("results");
    LocalDate date = null;
    for (int i = 0; i < regions.length(); i++) {
      JSONObject region = regions.getJSONObject(i);
      if (!"CA".equals(region.getString("iso_3166_1"))) continue;
      JSONArray dates = region.getJSONArray("release_dates");
      for (int j = 0; j < dates.length(); j++) {
        JSONObject release = dates.getJSONObject(j);
        date =
            CinemaRules.theatrical(
                date, "CA", release.getInt("type"), release.optString("release_date"), today);
      }
    }
    if (date != null) row.put("date", date.toString());

    JSONObject providersResponse = info.getJSONObject("watch/providers");
    if (Boolean.FALSE.equals(providersResponse.opt("success"))
        || providersResponse.optInt("id", id) != id)
      throw new JSONException("Invalid provider response");
    JSONObject locations = providersResponse.getJSONObject("results");
    JSONObject ca = locations.has("CA") ? locations.getJSONObject("CA") : new JSONObject();
    row.put("link", CinemaRules.watchLink(id, ca.optString("link")));
    Set<Integer> ids = new LinkedHashSet<>();
    JSONArray providers = new JSONArray();
    for (int i = 0; i < TYPES.length; i++) {
      if (!ca.has(TYPES[i])) continue;
      JSONArray items = ca.getJSONArray(TYPES[i]);
      Map<Integer, String> group = new LinkedHashMap<>();
      for (int j = 0; j < items.length(); j++) {
        JSONObject item = items.getJSONObject(j);
        int platform = item.getInt("provider_id");
        if (platform <= 0
            || item.isNull("provider_name")
            || item.getString("provider_name").trim().isEmpty())
          throw new JSONException("Invalid provider");
        group.put(platform, item.getString("provider_name"));
      }
      for (Map.Entry<Integer, String> entry : group.entrySet()) {
        ids.add(entry.getKey());
        providers.put(new JSONArray().put(i).put(entry.getKey()).put(entry.getValue()));
      }
    }
    row.put("providers", providers);
    row.put(
        "added",
        new JSONArray(CinemaRules.added(previous == null ? null : previous.platforms, ids)));
    JSONArray videos = info.getJSONObject("videos").getJSONArray("results");
    JSONArray urls = new JSONArray();
    for (int i = 0; i < videos.length(); i++) {
      JSONObject video = videos.getJSONObject(i);
      String url =
          CinemaRules.trailer(
              Boolean.TRUE.equals(video.opt("official")),
              video.optString("type"),
              video.optString("site"),
              video.optString("key"));
      if (!url.isEmpty()) urls.put(url);
    }
    return row.put("trailers", urls);
  }

  CinemaMovie(JSONObject row) throws JSONException {
    id = row.getInt("id");
    updated = row.getLong("updated");
    title = row.getString("title");
    overview = row.optString("overview");
    poster = image(row.optString("poster_path"), "w500");
    backdrop = image(row.optString("backdrop_path"), "w780");
    link = CinemaRules.watchLink(id, row.optString("link"));
    String year = row.optString("year");
    int runtime = row.optInt("runtime");
    yearRuntime = (year + (runtime > 0 ? "    " + runtime + " min" : "")).trim();
    date = row.has("date") ? LocalDate.parse(row.getString("date")) : null;
    release = date == null ? "" : date.format(DATE);
    Set<Integer> ids = new LinkedHashSet<>(), added = new HashSet<>();
    JSONArray fresh = row.getJSONArray("added");
    for (int i = 0; i < fresh.length(); i++) added.add(fresh.getInt(i));
    String first = "", newName = "";
    List<String> lines = new ArrayList<>();
    JSONArray providers = row.getJSONArray("providers");
    for (int i = 0; i < providers.length(); i++) {
      JSONArray item = providers.getJSONArray(i);
      String name = item.getString(2);
      int platform = item.getInt(1);
      ids.add(platform);
      if (first.isEmpty()) first = name;
      if (added.contains(platform) && newName.isEmpty()) newName = name;
      lines.add(LABELS[item.getInt(0)] + "    " + name);
    }
    platforms = Collections.unmodifiableSet(ids);
    offers = Collections.unmodifiableList(lines);
    change = newName.isEmpty() ? "" : "Newly available on " + newName;
    available = !change.isEmpty() ? change : first.isEmpty() ? "" : "Available on " + first;
    List<String> links = new ArrayList<>();
    JSONArray videos = row.getJSONArray("trailers");
    for (int i = 0; i < videos.length(); i++) {
      String url = videos.getString(i);
      if (url.matches("https://www[.]youtube[.]com/watch[?]v=[a-zA-Z0-9_-]{11}")) links.add(url);
    }
    trailers = Collections.unmodifiableList(links);
  }

  private static String image(String path, String size) {
    return path.matches("/[a-zA-Z0-9_-]+[.]jpg") ? size + path : "";
  }

  static long oldest(List<CinemaMovie> movies, int first, int count) {
    long stamp = movies.get(first).updated;
    for (int i = first + 1; i < Math.min(first + count, movies.size()); i++)
      stamp = Math.min(stamp, movies.get(i).updated);
    return stamp;
  }

  String note(boolean streaming) {
    return streaming || release.isEmpty() ? available : release;
  }
}
