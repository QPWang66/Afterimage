package ca.qp.afterimage;

/** A partial final row accepts Down from every column. Horizontal motion never wraps. */
final class Grid {
  static int move(int index, int count, int columns, int dx, int dy) {
    if (count == 0) return 0;
    int row = index / columns;
    if (dy < 0 && row > 0) return index - columns;
    if (dy > 0 && row < (count - 1) / columns) return Math.min(count - 1, index + columns);
    int next = index + dx;
    return next >= 0 && next < count && next / columns == row ? next : index;
  }

  static int firstRow(int index, int columns, int first, int rows) {
    int row = index / columns;
    return Math.max(row - rows + 1, Math.min(first, row));
  }
}
