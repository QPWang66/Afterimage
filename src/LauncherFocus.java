package ca.qp.afterimage;

/** Five columns, three visible rows. Settings and Quick Boost stay outside the dock. */
final class LauncherFocus {
  static final int COLUMNS = 5, ROWS = 3;
  int dock, index, firstRow, count;
  boolean grid;
  int dockSize = -1;
  private boolean changedSurface;

  int apps() {
    return Math.max(0, count - 2);
  }

  int allApps() {
    return dockSize < 0 ? Math.min(6, apps()) : dockSize;
  }

  void resize(int size, int position) {
    count = size;
    dock = Math.min(position, allApps());
    index = Math.min(index, count - 1);
    firstRow = Math.min(firstRow, Math.max(0, (count - 1) / COLUMNS - ROWS + 1));
    reveal();
  }

  void reveal() {
    firstRow = Grid.firstRow(index, COLUMNS, firstRow, ROWS);
  }

  // Consume repeats from the key that opened a new surface until it is released.
  boolean navigate(String key, boolean repeat) {
    if (!repeat) changedSurface = false;
    if (changedSurface) return true;
    if (!grid) {
      if (key.equals("ArrowDown") || (key.equals("Enter") && dock == allApps())) {
        changedSurface = grid = true;
      } else if (key.equals("ArrowLeft") || key.equals("ArrowRight")) {
        int next = dock + (key.equals("ArrowLeft") ? -1 : 1);
        if (next < 0 || next > allApps()) return repeat;
        dock = next;
      } else if (key.equals("Escape")) dock = 0;
      else return false;
      return true;
    }
    switch (key) {
      case "ArrowLeft":
      case "ArrowRight":
      case "ArrowDown":
      case "ArrowUp":
        int dx = key.equals("ArrowLeft") ? -1 : key.equals("ArrowRight") ? 1 : 0;
        int dy = key.equals("ArrowUp") ? -1 : key.equals("ArrowDown") ? 1 : 0;
        if (dy < 0 && index < COLUMNS && !repeat) {
          grid = false;
          dock = Math.min(allApps(), Math.round(index * allApps() / (float) (COLUMNS - 1)));
        } else index = Grid.move(index, count, COLUMNS, dx, dy);
        break;
      case "Escape":
      case "m":
        grid = false;
        break;
      default:
        return false;
    }
    changedSurface = !grid;
    reveal();
    return true;
  }
}
