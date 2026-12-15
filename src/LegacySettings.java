package ca.qp.afterimage;

import android.webkit.*;
import java.io.File;
import org.json.*;

/** Read the four local preferences once when upgrading from the browser-based launcher. */
final class LegacySettings {
  static void importOnce(Home home) {
    if (home.prefs.contains("migrated")) return;
    if (!new File(home.getApplicationInfo().dataDir, "app_webview/Default/Local Storage")
        .isDirectory()) {
      home.prefs.edit().putBoolean("migrated", true).apply();
      return;
    }
    WebView reader = new WebView(home);
    reader.getSettings().setDomStorageEnabled(true);
    reader.getSettings().setJavaScriptEnabled(true);
    reader.getSettings().setBlockNetworkLoads(true);
    reader.setWebViewClient(
        new WebViewClient() {
          @Override
          public void onPageFinished(WebView view, String url) {
            view.evaluateJavascript(
                "({pins:localStorage.pins,delay:localStorage.delay,night:localStorage.night,city:localStorage.weatherCity})",
                value -> {
                  view.destroy();
                  if (home.isDestroyed()) return;
                  try {
                    JSONObject old = new JSONObject(value);
                    home.prefs
                        .edit()
                        .putString("pins", old.optString("pins", "[]"))
                        .putInt("delay", old.optInt("delay", 30))
                        .putBoolean("night", old.optInt("night") == 1)
                        .putString("city", old.optString("city", "Toronto"))
                        .putBoolean("migrated", true)
                        .apply();
                    home.catalog.readPins();
                    home.scene.refresh();
                  } catch (JSONException e) {
                    android.util.Log.w(
                        "Afterimage", "Will retry preference import on next start", e);
                  }
                });
          }
        });
    reader.loadDataWithBaseURL(
        "https://afterimage.invalid/", "<html></html>", "text/html", "UTF-8", null);
  }
}
