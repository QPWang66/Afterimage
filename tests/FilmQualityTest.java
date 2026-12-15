package ca.qp.afterimage;

public final class FilmQualityTest {
  public static void main(String[] args) {
    assert FilmQuality.landscape(3840, 2160);
    assert FilmQuality.landscape(1920, 1080);
    assert !FilmQuality.landscape(1280, 720);
    assert !FilmQuality.landscape(2000, 3000);
    assert !FilmQuality.landscape(8000, 4500);
    assert !FilmQuality.eligible(780, 1170);
    assert !FilmQuality.eligible(3840, 2160);
    assert !FilmQuality.eligible(1400, 2100);
    assert !FilmQuality.eligible(2000, 2750);
    assert !FilmQuality.eligible(8000, 12000);
    assert FilmQuality.eligible(2000, 3000);
    assert FilmQuality.rank(true, 0, 0) > FilmQuality.rank(false, 8, 20);
    assert FilmQuality.rank(false, 10, 1) == 0;
    assert FilmQuality.rank(false, 4.5, 100) == 0;
    assert FilmQuality.rank(false, 6, 20) > FilmQuality.rank(false, 6, 5);
    System.out.println("Passed poster size, aspect, primary and voting filters.");
  }
}
