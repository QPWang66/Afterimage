package ca.qp.afterimage;

import java.util.*;

/** Draw without replacement. Persist IDs so a catalog refresh cannot reset progress. */
final class Rotation {
  final Set<String> played;
  String upcoming;
  List<String> automatic = Collections.emptyList();
  private final Deque<String> previous = new ArrayDeque<>(), forward = new ArrayDeque<>();

  Rotation(Set<String> played) {
    this.played = new HashSet<>(played);
  }

  int reserve(List<String> ids, int current) {
    if (ids.size() < 2) return current;
    if (upcoming == null) {
      Rotation preview = new Rotation(played);
      preview.automatic = automatic;
      if (!previous.isEmpty()) preview.previous.addLast(previous.peekLast());
      upcoming = ids.get(preview.next(ids, current, false, true));
    }
    return ids.indexOf(upcoming);
  }

  int next(List<String> ids, int current, boolean backwards, boolean auto) {
    if (ids.size() < 2) return 0;
    String id = ids.get(current);
    Deque<String> trail = backwards ? previous : forward;
    if (auto) forward.clear();
    if (!auto)
      while (!trail.isEmpty()) {
        int at = ids.indexOf(trail.removeLast());
        if (at >= 0 && at != current) {
          (backwards ? forward : previous).addLast(id);
          return at;
        }
      }
    if (backwards) upcoming = null;
    played.add(id);
    List<String> left = new ArrayList<>();
    List<String> pool = automatic.size() >= 2 ? automatic : ids;
    for (String item : pool) if (!played.contains(item)) left.add(item);
    if (left.isEmpty()) {
      played.clear();
      left.addAll(pool);
      left.remove(id);
    }
    Deque<String> dest = backwards ? forward : previous;
    // A shuffle boundary should not immediately replay the image before the current one.
    if (left.size() > 1 && !dest.isEmpty()) left.remove(dest.peekLast());
    String chosen = left.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(left.size()));
    if (!backwards && upcoming != null && left.contains(upcoming)) {
      chosen = upcoming;
      upcoming = null;
    }
    played.add(chosen);
    if (dest.size() >= ids.size()) dest.removeFirst();
    dest.addLast(id);
    return ids.indexOf(chosen);
  }
}
