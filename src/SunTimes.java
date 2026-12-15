package ca.qp.afterimage;

import java.time.*;

final class SunTimes {
  static boolean fresh(long now, long stamp, long age) {
    return stamp > 0 && stamp <= now && now - stamp < age;
  }

  static double year(ZonedDateTime now) {
    ZonedDateTime first = now.withDayOfYear(1).toLocalDate().atStartOfDay(now.getZone());
    return (now.toEpochSecond() - first.toEpochSecond())
        / (double) (first.plusYears(1).toEpochSecond() - first.toEpochSecond());
  }

  // Mean lunar month from the new moon on 2000-01-06 at 18:14 UTC.
  static String moon(long seconds) {
    double cycles = (seconds - 947182440L) / (29.530588853 * 86400);
    return new String[] {
          "New moon",
          "Waxing crescent",
          "First quarter",
          "Waxing gibbous",
          "Full moon",
          "Waning gibbous",
          "Last quarter",
          "Waning crescent"
        }
        [Math.floorMod((int) Math.round(cycles * 8), 8)];
  }

  static String conditions(int code) {
    if (code < 0) return "";
    if (code < 4) return new String[] {"Clear", "Mostly clear", "Partly cloudy", "Overcast"}[code];
    if (code < 50) return "Fog";
    if (code < 60) return "Drizzle";
    if (code < 70) return "Rain";
    if (code < 80) return "Snow";
    if (code < 85) return "Showers";
    if (code < 90) return "Snow showers";
    return "Thunderstorms";
  }
}
