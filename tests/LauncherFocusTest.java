package ca.qp.afterimage;

public final class LauncherFocusTest {
  public static void main(String[] args) {
    LauncherFocus f = new LauncherFocus();
    for (int apps : new int[] {0, 1, 6, 23}) {
      f.resize(apps + 2, 0);
      assert !f.navigate("ArrowLeft", false) && f.dock == 0;
      assert f.navigate("ArrowLeft", true) && f.dock == 0;
      for (int i = 0; i < f.allApps(); i++) assert f.navigate("ArrowRight", false);
      assert !f.navigate("ArrowRight", false) && f.dock == f.allApps();
      assert f.navigate("ArrowRight", true) && f.dock == f.allApps();
      assert f.navigate("Enter", false) && f.grid;
      assert f.navigate("ArrowUp", false) && !f.grid;
      assert f.navigate("ArrowUp", true); // Don't spill into Live.
    }
    assert f.navigate("ArrowDown", false);
    assert f.navigate("ArrowDown", true) && f.index == 0;
    for (int i = 0; i < 5; i++) f.navigate("ArrowRight", false);
    assert f.index == 4;
    for (int i = 0; i < 4; i++) f.navigate("ArrowDown", false);
    assert f.index == 24 && f.firstRow == 2;
    f.navigate("ArrowDown", false);
    assert f.index == 24;
    f.resize(3, 7);
    assert f.index == 2 && f.firstRow == 0 && f.dock == 1;
    assert f.navigate("Escape", false) && !f.grid;
    assert f.navigate("Escape", false) && f.dock == 0;
    for (int columns : new int[] {3, 5}) {
      for (int count = 1; count < 100; count++) {
        for (int i = 0; i < count; i++) {
          int left = Grid.move(i, count, columns, -1, 0);
          int right = Grid.move(i, count, columns, 1, 0);
          int down = Grid.move(i, count, columns, 0, 1);
          int up = Grid.move(i, count, columns, 0, -1);
          assert left >= 0 && left / columns == i / columns;
          assert right < count && right / columns == i / columns;
          assert down
              == (i / columns == (count - 1) / columns ? i : Math.min(count - 1, i + columns));
          assert up == (i < columns ? i : i - columns);
          int first = Grid.firstRow(i, columns, 0, 3);
          assert first <= i / columns && i / columns < first + 3;
        }
      }
    }
    java.util.Random random = new java.util.Random(725);
    String[] directions = {"ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Enter", "Escape"};
    for (int i = 0; i < 50000; i++) {
      if (i % 79 == 0) f.resize(2 + random.nextInt(140), f.dock);
      f.navigate(directions[random.nextInt(directions.length)], random.nextBoolean());
      assert f.index >= 0 && f.index < f.count;
      assert f.dock >= 0 && f.dock <= f.allApps();
      assert f.index / 5 >= f.firstRow && f.index / 5 < f.firstRow + 3;
    }
    System.out.println("Passed launcher focus, repeats, partial rows and catalog changes.");
  }
}
