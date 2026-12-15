package ca.qp.afterimage;

import android.os.SystemClock;
import java.util.*;
import org.json.*;

/** A view shorter than two seconds counts only if the viewer saves it. */
final class History {
  private final SceneView view;
  private final Set<String> seen = new HashSet<>();
  private JSONObject event;
  private boolean marked;
  private long start;
  private final Runnable impression = this::mark;

  History(SceneView view) {
    this.view = view;
  }

  private JSONObject details(Gallery.Image image) {
    JSONArray ids = new JSONArray();
    List<Gallery.Image> sequence = view.sequence();
    for (Gallery.Image item : sequence) ids.put(item.id);
    try {
      return new JSONObject()
          .put("id", image.id)
          .put("candidates", ids)
          .put("surface", view.surface())
          .put("position", sequence.indexOf(image))
          .put("policy", view.photo() ? "saved-recency-v1" : "gallery-shuffle-v1")
          .put("exposure", UUID.randomUUID().toString())
          .put("auto", view.idle);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }

  void track() {
    Gallery.Image im = view.current();
    if (!view.home.library.research() || im == null || !view.exposed()) return;
    if (event != null
        && im.id.equals(event.optString("id"))
        && view.surface().equals(event.optString("surface"))) return;
    end(null);
    event = details(im);
    start = SystemClock.elapsedRealtime();
    marked = false;
    view.postDelayed(impression, 2000);
    if (!seen.add(im.id)) write("revisit");
  }

  private void write(String action) {
    try {
      event.put("dwell", SystemClock.elapsedRealtime() - start);
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
    String data = event.toString();
    view.home.background.execute(() -> view.home.library.change(action, data));
  }

  private void mark() {
    if (event != null && !marked) {
      write("impression");
      marked = true;
    }
  }

  void end(String action) {
    if (event == null) return;
    view.removeCallbacks(impression);
    if (SystemClock.elapsedRealtime() - start >= 2000) mark();
    if (action != null) write(action);
    if (marked) write("dwell");
    event = null;
  }

  void clear() {
    end(null);
    seen.clear();
    view.home.background.execute(view.home.library::clearEvents);
  }

  boolean toggle(Gallery.Image im) {
    track();
    JSONObject data = event == null ? details(im) : event;
    try {
      data.put("dwell", event == null ? 0 : SystemClock.elapsedRealtime() - start);
      data.put("short_impression", event != null && !marked);
    } catch (JSONException e) {
      return false;
    }
    String action = im.saved == 0 ? "save" : "unsave";
    String payload = data.toString();
    view.home.background.execute(
        () -> {
          if (view.home.library.change(action, payload)) return;
          view.home.runOnUiThread(
              () -> {
                if (view.home.isDestroyed()) return;
                view.home.notice("Could not save change");
                view.load(false);
              });
        });
    data.remove("short_impression");
    marked = true;
    return true;
  }
}
