package ca.qp.afterimage;

import java.util.*;

public final class RotationTest {
  public static void main(String[] args) {
    List<String> ids = Arrays.asList("a", "b", "c", "d", "e");
    Rotation r = new Rotation(Collections.emptySet());
    int at = 0;
    Set<Integer> seen = new HashSet<>();
    seen.add(at);
    for (int i = 1; i < ids.size(); i++) {
      Set<String> before = new HashSet<>(r.played);
      int preview = r.reserve(ids, at);
      assert before.equals(r.played) && preview == r.reserve(ids, at);
      at = r.next(ids, at, false, true);
      assert at == preview;
      assert seen.add(at);
      r = new Rotation(r.played);
    }
    int next = r.next(ids, at, false, true);
    assert next != at;
    assert r.next(ids, next, true, false) == at;
    assert r.next(ids, at, false, false) == next;
    assert r.next(Collections.singletonList("a"), 0, false, true) == 0;
    Rotation fresh = new Rotation(Collections.emptySet());
    fresh.upcoming = "d";
    assert fresh.next(ids, 0, false, true) == 3 && fresh.upcoming == null;
    assert fresh.next(ids, 3, true, false) == 0;
    Rotation live = new Rotation(Collections.emptySet());
    live.automatic = Arrays.asList("b", "c", "d");
    at = 0;
    for (int i = 0; i < 15; i++) {
      int reserved = live.reserve(ids, at);
      assert reserved != at && reserved >= 1 && reserved <= 3;
      at = live.next(ids, at, false, true);
      assert at == reserved;
    }
    for (int i = 0; i < 25; i++) {
      Rotation boundary = new Rotation(Collections.emptySet());
      boundary.upcoming = "b";
      assert boundary.next(ids, 0, false, false) == 1;
      boundary.played.addAll(ids);
      assert boundary.reserve(ids, 1) > 1;
      assert boundary.next(ids, 1, false, true) > 1;
    }
    System.out.println("Shuffle, history and resumable progress passed.");
  }
}
