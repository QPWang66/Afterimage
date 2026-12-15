package ca.qp.afterimage;

import static ca.qp.afterimage.ScenePainter.*;

import android.graphics.*;
import com.caverock.androidsvg.SVG;
import java.io.*;
import java.net.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

final class Sky {
  static final ZoneId EAST = ZoneId.of("America/Toronto");
  private final SceneView v;
  private boolean visible, closed;
  private int generation;
  private long attempt;
  private volatile boolean loading; // one APOD download at a time, even across reconnects
  private LocalDate date;
  Dashboard.Feature feature;
  private final Map<String, Bitmap> symbols = new HashMap<>();

  Bitmap renderSymbol(String name) throws Exception {
    Bitmap image = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888);
    SVG icon = SVG.getFromAsset(v.getResources().getAssets(), "symbols/" + name + ".svg");
    icon.setDocumentWidth("100%");
    icon.setDocumentHeight("100%");
    icon.renderToCanvas(new Canvas(image));
    return image;
  }

  private Bitmap symbol(String name) {
    if (!symbols.containsKey(name)) {
      symbols.put(name, null);
      v.home.background.execute(
          () -> {
            try {
              Bitmap image = renderSymbol(name);
              v.post(
                  () -> {
                    symbols.put(name, image);
                    v.postInvalidateOnAnimation();
                  });
            } catch (Exception ignored) {
              // Forecast text remains available.
            }
          });
    }
    return symbols.get(name);
  }

  static String weatherIcon(int code, boolean day) {
    if (code < 0) return "";
    if (code == 0) return day ? "sun" : "moon";
    if (code <= 2) return day ? "cloud-sun" : "cloud-moon";
    if (code == 3) return "cloud";
    if (code < 50) return "cloud-fog";
    if (code < 60) return "cloud-drizzle";
    if (code >= 90) return "cloud-lightning";
    return code >= 70 && code < 80 || code >= 85 ? "cloud-snow" : "cloud-rain";
  }

  Sky(SceneView v) {
    this.v = v;
  }

  void trim() {
    if (feature != null) {
      feature = null;
      attempt = 0;
    }
  }

  void close() {
    closed = true;
    generation++;
    feature = null;
  }

  void reconnected() {
    if (feature == null) {
      attempt = 0;
      if (visible) active(true);
    }
  }

  void active(boolean on) {
    if (visible != on) {
      visible = on;
      generation++;
    }
    LocalDate day = LocalDate.now(EAST);
    if (!day.equals(date)) {
      date = day;
      feature = null;
      attempt = 0;
      generation++;
    }
    if (!on
        || closed
        || loading
        || feature != null
        || System.currentTimeMillis() - attempt < 3600000) return;
    attempt = System.currentTimeMillis();
    loading = true;
    int token = generation;
    new Thread(
            () -> {
              try {
                String source = "https://apod.nasa.gov";
                File image = new File(v.home.getCacheDir(), "astronomy.jpg");
                JSONObject data;
                if (image.isFile()
                    && v.home.prefs.getString("sky.day", "").equals(day.toString())) {
                  data = new JSONObject(v.home.prefs.getString("sky.info", "{}"));
                } else {
                  data =
                      DashboardNet.json("https://api.nasa.gov", "/planetary/apod?api_key=DEMO_KEY");
                  if (!day.toString().equals(data.optString("date"))
                      || !"image".equals(data.optString("media_type"))
                      || !data.optString("copyright").isEmpty()) return;
                  URL url = new URL(data.getString("url"));
                  if (!url.toString().startsWith(source + "/apod/image/")) return;
                  byte[] bytes = DashboardNet.request(source, url.getPath(), 5 << 20);
                  File tmp = new File(image.getPath() + ".tmp");
                  try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(bytes);
                  }
                  if (!tmp.renameTo(image)) return;
                  v.home
                      .prefs
                      .edit()
                      .putString("sky.day", day.toString())
                      .putString("sky.info", data.toString())
                      .apply();
                }
                BitmapFactory.Options b = new BitmapFactory.Options();
                b.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(image.getPath(), b);
                if (b.outWidth <= 0
                    || b.outHeight <= 0
                    || (long) b.outWidth * b.outHeight > 24000000) return;
                b.inSampleSize =
                    Math.max(1, Integer.highestOneBit(Math.max(b.outHeight, b.outWidth) / 1152));
                b.inJustDecodeBounds = false;
                Bitmap bmp = BitmapFactory.decodeFile(image.getPath(), b);
                if (bmp == null) return;
                v.post(
                    () -> {
                      if (!day.equals(LocalDate.now(EAST))) return;
                      if (closed || token != generation) {
                        attempt = 0;
                        return;
                      }
                      feature =
                          new Dashboard.Feature(
                              "apod",
                              "ASTRONOMY",
                              data.optString("title"),
                              "NASA · " + day,
                              bmp,
                              () -> v.push(new SceneView.Page(SceneView.Screen.ASTRONOMY)));
                      v.invalidate();
                    });
              } catch (Exception ignored) {
                /* Local gallery remains available. */
              } finally {
                loading = false;
              }
            },
            "apod")
        .start();
  }

  void detail(ScenePainter p) {
    if (feature == null) return;
    p.image(feature.image, 4, 3, 92, 44, true);
    p.text(feature.title, 5.6f, 50.5f, 2.15f, PAPER, 89, true);
    p.text(feature.note, 5.6f, 53, 1.24f, MUTED, 88, false);
  }

  private JSONObject forecast() {
    return v.city().equals(v.forecastCity)
            && SunTimes.fresh(System.currentTimeMillis(), v.updated, 21600000)
        ? v.forecast
        : null;
  }

  private static final DateTimeFormatter HOUR12 = DateTimeFormatter.ofPattern("h a", Locale.US);
  private static final DateTimeFormatter HOUR24 = DateTimeFormatter.ofPattern("HH:mm", Locale.US);
  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US);

  private static String value(JSONObject obj, String field, String units) {
    return obj == null || obj.isNull(field) ? "" : Math.round(obj.optDouble(field)) + units;
  }

  private static double daily(JSONObject f, String name) {
    if (f == null) return Double.NaN;
    JSONObject d = f.optJSONObject("daily");
    JSONArray times = d == null ? null : d.optJSONArray("time");
    JSONArray values = d == null ? null : d.optJSONArray(name);
    if (times == null && name.equals("sunset")) {
      values = f.optJSONArray("sunsets");
      times = values;
    }
    if (times == null || values == null) return Double.NaN;
    // Called several times per frame: two zone lookups instead of one per forecast day.
    LocalDate today = LocalDate.now(EAST);
    long start = today.atStartOfDay(EAST).toEpochSecond();
    long end = today.plusDays(1).atStartOfDay(EAST).toEpochSecond();
    for (int i = 0; i < times.length(); i++) {
      long t = times.optLong(i);
      if (t >= start && t < end) return values.optDouble(i);
    }
    return Double.NaN;
  }

  private static String day(JSONObject f, String name, String label, String unit) {
    double n = daily(f, name);
    return Double.isNaN(n) ? "" : label + Math.round(n) + unit;
  }

  private String sun(JSONObject f) {
    if (f == null) return "";
    long rise = (long) daily(f, "sunrise"), set = (long) daily(f, "sunset");
    return (rise > 0
            ? "Sunrise  "
                + v.time(Instant.ofEpochSecond(rise).atZone(EAST).toLocalTime())
                + "      "
            : "")
        + (set > 0
            ? "Sunset  " + v.time(Instant.ofEpochSecond(set).atZone(EAST).toLocalTime())
            : "");
  }

  boolean daylight(ScenePainter p, Daylight animation) {
    JSONObject data = forecast();
    long rise = (long) daily(data, "sunrise"), set = (long) daily(data, "sunset");
    if (rise <= 0 || set <= rise) return false;
    ZonedDateTime now = ZonedDateTime.now(EAST);
    long seconds = now.toEpochSecond();
    float position = (seconds - rise) / (float) (set - rise);
    p.daylight(animation, position);
    p.caption(v.city(), 5.6f, 5.8f, 1.65f, PAPER);
    p.right(v.time(now.toLocalTime()), 94.4f, 5.8f, 1.85f, PAPER, 15);
    p.centered("Daylight", 50, 6, 1.6f, MUTED, 30, false);
    p.centered(
        (set - rise) / 3600 + " h " + (set - rise) % 3600 / 60 + " min",
        50,
        12,
        4.3f,
        PAPER,
        55,
        true);
    p.centered("Sunrise", 12, 45.3f, 1.5f, MUTED, 17, false);
    p.centered("Sunset", 88, 45.3f, 1.5f, MUTED, 17, false);
    p.centered(
        v.time(Instant.ofEpochSecond(rise).atZone(EAST).toLocalTime()),
        12,
        49.5f,
        2.58f,
        PAPER,
        19,
        true);
    p.centered(
        v.time(Instant.ofEpochSecond(set).atZone(EAST).toLocalTime()),
        88,
        49.5f,
        2.58f,
        PAPER,
        19,
        true);
    p.centered(now.format(DATE), 50, 48.3f, 1.73f, PAPER, 46, false);
    return true;
  }

  boolean night() {
    return night(forecast());
  }

  static boolean night(JSONObject f) {
    long rise = (long) daily(f, "sunrise"), set = (long) daily(f, "sunset");
    ZonedDateTime now = ZonedDateTime.now(EAST);
    if (rise <= 0 || set <= rise) return now.getHour() < 7 || now.getHour() >= 19;
    return now.toEpochSecond() < rise || now.toEpochSecond() >= set;
  }

  void footer(ScenePainter p, ZonedDateTime now) {
    JSONObject f = forecast();
    long rise = (long) daily(f, "sunrise"), set = (long) daily(f, "sunset");
    if (rise > 0 && set > 0) {
      p.image(symbol("sunrise"), 6, 51.12f, 2.75f, 2.75f, true);
      p.text(
          "Sunrise  " + v.time(Instant.ofEpochSecond(rise).atZone(EAST).toLocalTime()),
          9.65f,
          53.25f,
          1.64f,
          PAPER,
          18,
          false);
      p.image(symbol("sunset"), 29.6f, 51.12f, 2.75f, 2.75f, true);
      p.text(
          "Sunset  " + v.time(Instant.ofEpochSecond(set).atZone(EAST).toLocalTime()),
          33.25f,
          53.25f,
          1.64f,
          PAPER,
          18,
          false);
    } else if (v.page.screen == SceneView.Screen.LIVE && v.dashboard.f.tab == 0) {
      p.text("Weather in " + v.city(), 6, 53.25f, 1.5f, MUTED, 40, false);
    }
    p.right(now.format(DATE), 94.4f, 53.25f, 1.5f, MUTED, 32);
  }

  void weather(ScenePainter p, boolean detail, float x, float y, float w) {
    JSONObject f = forecast();
    if (detail) p.text(v.city(), x + .8f, y + 4, 4, PAPER, w * .47f, true);
    else p.caption(v.city(), x + .8f, y + 1.48f, 1.35f, MUTED);
    if (f == null) {
      p.text(
          v.city().equals(v.forecastCity) ? "Forecast offline" : "Checking weather…",
          x + .7f,
          y + 8,
          1.48f,
          MUTED,
          w - 1,
          false);
      return;
    }
    JSONObject current = f.optJSONObject("current");
    String temp = value(current == null ? f : current, "temperature", "°C");
    if (current != null) temp = value(current, "temperature_2m", "°C");
    String condition =
        current == null ? "" : SunTimes.conditions(current.optInt("weather_code", -1));
    String extremes =
        day(f, "temperature_2m_max", "H ", "°") + "   " + day(f, "temperature_2m_min", "L ", "°");
    String feels = value(current, "apparent_temperature", "°");
    if (!detail) {
      long now = System.currentTimeMillis() / 1000;
      long rise = (long) daily(f, "sunrise"), set = (long) daily(f, "sunset");
      boolean day = now >= rise && now < set;
      String icon = current == null ? "" : weatherIcon(current.optInt("weather_code", -1), day);
      p.right(extremes, x + w, y + 1.48f, 1.31f, MUTED, 16);
      p.text(temp.replace("°C", "°"), x + .65f, y + 6.95f, 5.35f, PAPER, 13, false);
      if (!icon.isEmpty()) p.image(symbol(icon), x + 17, y + 3.1f, 4.1f, 4.1f, true);
      p.text(condition, x + 22.25f, y + 4.88f, 1.75f, PAPER, w - 22.25f, false);
      if (!feels.isEmpty())
        p.text("Feels like " + feels, x + 22.25f, y + 6.95f, 1.38f, MUTED, w - 22.25f, false);
      JSONObject hourly = f.optJSONObject("hourly");
      if (hourly == null) return;
      JSONArray times = hourly.optJSONArray("time"),
          codes = hourly.optJSONArray("weather_code"),
          degrees = hourly.optJSONArray("temperature_2m");
      if (times == null || degrees == null) return;
      long start = now / 3600 * 3600;
      for (int i = 0; i < times.length(); i++) {
        long t = times.optLong(i);
        if (t < start || t >= start + 21600 || degrees.isNull(i)) continue;
        float left = x + .8f + (t - start) / 3600 * 6.25f;
        p.text(
            t == start
                ? "Now"
                : Instant.ofEpochSecond(t)
                    .atZone(EAST)
                    .format(v.home.prefs.getBoolean("clock12", false) ? HOUR12 : HOUR24),
            left,
            y + 9.45f,
            1.18f,
            MUTED,
            5,
            false);
        String name = codes == null ? "" : weatherIcon(codes.optInt(i, -1), t >= rise && t < set);
        if (!name.isEmpty()) p.image(symbol(name), left, y + 9.92f, 1.93f, 1.93f, true);
        p.text(Math.round(degrees.optDouble(i)) + "°", left, y + 13.48f, 1.42f, PAPER, 5, false);
      }
      return;
    }
    String stamp =
        (v.cached ? "Cached  " : "Updated  ")
            + v.time(Instant.ofEpochMilli(v.updated).atZone(EAST).toLocalTime());
    p.right(stamp, x + w, y + 2.05f, 1.16f, MUTED, 18);
    float base = y + 14;
    String comfort =
        (feels.isEmpty() ? "" : "Feels like " + feels + "    ")
            + day(f, "snowfall_sum", "Snow ", " cm");
    String icon = current == null ? "" : weatherIcon(current.optInt("weather_code", -1), !night());
    if (!icon.isEmpty()) p.image(symbol(icon), x + .6f, y + 5.2f, 6, 6, true);
    p.text(
        temp + "   " + condition,
        x + (icon.isEmpty() ? .8f : 8),
        y + 9.95f,
        3.16f,
        PAPER,
        w * .62f,
        true);
    p.rule(x + .8f, base + 1.9f, w - .8f);
    p.right(extremes, x + w, y + 10, 1.85f, MUTED, 25);
    p.text(comfort, x + .8f, base, 1.52f, MUTED, w * .65f, false);
    long first = System.currentTimeMillis() / 3600000 * 3600;
    JSONObject hours = f.optJSONObject("hourly");
    JSONArray old = f.optJSONArray("hours"),
        times = hours == null ? null : hours.optJSONArray("time");
    int n = times != null ? times.length() : old != null ? old.length() : 0;
    for (int i = 0; i < n; i++) {
      JSONArray row = old == null ? null : old.optJSONArray(i);
      if (row == null && times == null) continue;
      long t = times == null ? row.optLong(0) : times.optLong(i);
      if (t < first || t >= first + 21600) continue;
      float a = x + .8f + (t - first) / 3600 * (w - .8f) / 6;
      JSONArray degrees = hours == null ? row : hours.optJSONArray("temperature_2m"),
          rain = hours == null ? row : hours.optJSONArray("precipitation_probability");
      double degree = degrees == null ? Double.NaN : degrees.optDouble(hours == null ? 1 : i);
      double chance = rain == null ? Double.NaN : rain.optDouble(hours == null ? 2 : i);
      float center = a + w / 12;
      p.centered(
          t == first ? "Now" : v.time(Instant.ofEpochSecond(t).atZone(EAST).toLocalTime()),
          center,
          base + 5.34f,
          1.5f,
          MUTED,
          w / 6,
          false);
      JSONArray codes = hours == null ? null : hours.optJSONArray("weather_code");
      if (codes != null) {
        String name =
            weatherIcon(codes.optInt(i, -1), t >= daily(f, "sunrise") && t < daily(f, "sunset"));
        if (!name.isEmpty()) p.image(symbol(name), center - 1.9f, base + 6.56f, 3.8f, 3.8f, true);
      }
      String forecast =
          (Double.isNaN(degree) ? "" : Math.round(degree) + "°")
              + (Double.isNaN(chance) ? "" : "  " + Math.round(chance) + "%");
      p.centered(forecast, center, base + 13.25f, 1.72f, PAPER, w / 6, true);
    }
    p.rule(x + .8f, base + 15.4f, w - .8f);
    float line = 37;
    List<String> extra = new ArrayList<>();
    String wind = value(current, "wind_speed_10m", " km/h"),
        humidity = value(current, "relative_humidity_2m", "%");
    if (!wind.isEmpty()) extra.add("Wind  " + wind);
    if (!humidity.isEmpty()) extra.add("Humidity  " + humidity);
    String uv = day(f, "uv_index_max", "UV  ", "");
    if (!uv.isEmpty()) extra.add(uv);
    if (!f.isNull("aqi")
        && SunTimes.fresh(System.currentTimeMillis(), f.optLong("airStamp"), 21600000))
      extra.add("US AQI  " + f.optInt("aqi"));
    p.text(String.join("     ", extra), x + .7f, line, 1.65f, PAPER, w - 1, false);
    long a = (long) daily(f, "sunrise"),
        b = (long) daily(f, "sunset"),
        now = System.currentTimeMillis() / 1000;
    if (a > 0 && b > a) {
      p.rect(6.3f, 41, 87, .15f, 0, 0xff766b60);
      if (now >= a && now <= b)
        p.rect(5.7f + 87f * (now - a) / (b - a), 40.43f, 1.34f, 1.34f, .67f, FOCUS);
      p.text(
          sun(f) + "       Daylight  " + (b - a) / 3600 + " h " + (b - a) % 3600 / 60 + " min",
          6.3f,
          45,
          1.5f,
          PAPER,
          86,
          false);
    }
    p.text("Open-Meteo · CC BY 4.0     Air quality · CAMS", 6.3f, 52, 1.32f, MUTED, 85, false);
  }
}
