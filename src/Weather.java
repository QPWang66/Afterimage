package ca.qp.afterimage;

import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/** Forecast and air quality have independent clocks. Old cached forecasts stay readable. */
final class Weather {
  private final Home home;
  private final SharedPreferences cache;
  private final Set<String> pending = new HashSet<>();
  private static final String TIME =
      "&timezone=America%2FToronto&forecast_days=2&timeformat=unixtime";

  Weather(Home home) {
    this.home = home;
    cache = home.getSharedPreferences("forecast", 0);
  }

  void reconnected(String city) {
    for (String key : new String[] {city, city + "Air"})
      if (cache.getBoolean(key + "offline", false))
        cache.edit().remove(key + "retry").remove(key + "offline").remove(key + "fails").apply();
  }

  synchronized void refresh(String city) {
    if (!("Toronto".equals(city) || "Whitby".equals(city)) || !pending.add(city)) return;
    long now = System.currentTimeMillis();
    String coords =
        city.equals("Toronto")
            ? "latitude=43.65&longitude=-79.38"
            : "latitude=43.90&longitude=-78.94";
    int generation = home.scene.dashboard.generation;
    new Thread(
            () -> {
              try {
                JSONObject f =
                    load(
                        city,
                        now,
                        1200000,
                        "https://api.open-meteo.com",
                        "/v1/forecast?"
                            + coords
                            + "&current=temperature_2m,weather_code,relative_humidity_2m,apparent_temperature,wind_speed_10m"
                            + "&hourly=temperature_2m,precipitation_probability,weather_code&daily=sunrise,sunset,snowfall_sum,temperature_2m_min,temperature_2m_max,uv_index_max"
                            + TIME);
                deliver(f, city, generation);
                JSONObject air =
                    load(
                        city + "Air",
                        now,
                        3600000,
                        "https://air-quality-api.open-meteo.com",
                        "/v1/air-quality?" + coords + "&current=us_aqi" + TIME);
                if (f != null && air != null) {
                  JSONObject current = air.optJSONObject("current");
                  if (current != null && !current.isNull("us_aqi")) {
                    JSONObject enriched =
                        new JSONObject(f.toString())
                            .put("aqi", current.optInt("us_aqi"))
                            .put("airStamp", cache.getLong(city + "AirTime", 0));
                    deliver(enriched, city, generation);
                  }
                }
              } catch (JSONException ignored) {
              } finally {
                synchronized (Weather.this) {
                  pending.remove(city);
                }
              }
            },
            "forecast")
        .start();
  }

  private void deliver(JSONObject data, String city, int generation) {
    long stamp = cache.getLong(city + "Time", 0);
    home.runOnUiThread(
        () -> {
          if (home.isDestroyed()
              || !home.scene.dashboard.visible && !home.prefs.getBoolean("nightAuto", false)
              || generation != home.scene.dashboard.generation) return;
          home.scene.forecast(city, data, stamp, cache.getLong(city + "attempt", 0) != stamp);
        });
  }

  private JSONObject load(String key, long now, long ttl, String origin, String path) {
    long stamp = cache.getLong(key + "Time", 0);
    JSONObject previous = null;
    if (SunTimes.fresh(now, stamp, 21600000)) {
      try {
        previous = new JSONObject(cache.getString(key, "{}"));
      } catch (JSONException ignored) {
        // Refresh an unreadable cache entry.
      }
    }
    if (previous != null && SunTimes.fresh(now, stamp, ttl)) {
      JSONObject hours = previous.optJSONObject("hourly");
      if (hours == null || hours.has("weather_code")) return previous;
    }
    if (now >= cache.getLong(key + "retry", 0)) {
      cache.edit().putLong(key + "attempt", now).apply();
      try {
        JSONObject data = DashboardNet.json(origin, path);
        if (!data.has("current")) throw new JSONException("Missing observations");
        cache
            .edit()
            .putLong(key + "Time", now)
            .putString(key, data.toString())
            .remove(key + "offline")
            .remove(key + "retry")
            .remove(key + "fails")
            .apply();
        return data;
      } catch (Exception failure) {
        // Back off 1, 2, 4 … 60 minutes on repeated failures; honour a longer Retry-After.
        int fails = cache.getInt(key + "fails", 0);
        long delay =
            Math.max(
                failure instanceof DashboardNet.Failure ? ((DashboardNet.Failure) failure).retry : 0,
                Math.min(3600, 60L << Math.min(fails, 6)));
        cache.edit().putLong(key + "retry", now + delay * 1000).putInt(key + "fails", fails + 1)
            .putBoolean(key + "offline", !(failure instanceof DashboardNet.Failure)).apply();
      }
    }
    return previous;
  }
}
