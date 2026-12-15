package ca.qp.afterimage;

import java.util.*;
import org.json.*;

public class PosterTest {
  public static void main(String[] args) throws Exception {
    JSONObject movie =
        new JSONObject("{poster_path:'/primary.jpg',original_language:'ja',images:{posters:[]}}");
    JSONArray rows = movie.getJSONObject("images").getJSONArray("posters");
    for (String id :
        new String[] {"alt", "primary", "alt", "plain", "foreign", "tiny", "fan", "still"}) {
      rows.put(
          new JSONObject()
              .put("file_path", "/" + id + ".jpg")
              .put(
                  "iso_639_1",
                  id.equals("plain")
                      ? JSONObject.NULL
                      : id.equals("foreign") ? "es" : id.equals("alt") ? "ja" : "en")
              .put("width", id.equals("tiny") ? 780 : 2000)
              .put("height", id.equals("still") ? 1125 : 3000)
              .put("vote_average", 7)
              .put("vote_count", id.equals("primary") || id.equals("fan") ? 1 : 12));
    }
    assert Related.posters(movie).equals(Arrays.asList("/primary.jpg", "/alt.jpg"));
  }
}
