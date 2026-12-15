package ca.qp.afterimage;

import org.json.JSONObject;

public class DailyPhotosTest {
  public static void main(String[] args) throws Exception {
    java.time.LocalDate today = java.time.LocalDate.of(2026, 1, 3);
    assert !DailyPhotos.due("", today, 0);
    assert !DailyPhotos.due("2026-01-03", today, 1);
    assert !DailyPhotos.due("2025-12-28", today, 7);
    assert DailyPhotos.due("2025-12-27", today, 7);
    assert DailyPhotos.due("2025-12-31", today, 1);
    JSONObject row =
        new JSONObject("{nasa_id:'iss072e424419',title:'The Tasman Sea coast on New Zealand'}");
    assert DailyPhotos.candidate(row).equals("iss072e424419");
    assert DailyPhotos.candidate(row.put("title", "An astronaut aboard the space station"))
        .isEmpty();
    assert DailyPhotos.candidate(row.put("title", "Western Australia").put("nasa_id", "../test"))
        .isEmpty();
  }
}
