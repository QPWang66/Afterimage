package ca.qp.afterimage;

import java.time.*;

public final class SunTimesTest {
  public static void main(String[] args) {
    ZoneId zone = ZoneId.of("America/Toronto");
    ZonedDateTime jan = LocalDate.of(2028, 1, 1).atStartOfDay(zone);
    assert SunTimes.year(jan) == 0;
    assert Math.abs(SunTimes.year(jan.plusDays(183)) - .5) < .001;
    assert SunTimes.year(jan.plusYears(1).minusSeconds(1)) > .99999;
    assert SunTimes.moon(Instant.parse("2024-04-08T18:21:00Z").getEpochSecond()).equals("New moon");
    assert SunTimes.moon(Instant.parse("2024-04-23T23:49:00Z").getEpochSecond())
        .equals("Full moon");
    long t = jan.toInstant().toEpochMilli();
    assert SunTimes.fresh(t, t - 3599999, 3600000);
    assert !SunTimes.fresh(t, t - 21600000, 21600000);
    assert !SunTimes.fresh(t, t + 1, 3600000);
    System.out.println("Moon phases, leap year, midnight and expiry passed");
  }
}
