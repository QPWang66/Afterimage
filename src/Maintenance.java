package ca.qp.afterimage;

import android.content.SharedPreferences;
import ca.qp.afterimage.SceneView.Page;
import java.io.File;
import java.util.*;

/** One private, on-device settings snapshot. Never copy credentials or viewing history. */
final class Maintenance {
  private final SceneView view;
  private final Home home;
  private final SharedPreferences backup, sports;
  private static final Set<String> DISPLAY =
      new HashSet<>(
          Arrays.asList(
              "hidden",
              "pins",
              "appOrder",
              "delay",
              "interval",
              "night",
              "nightAuto",
              "clock12",
              "reduceMotion",
              "wallpapers",
              "refreshDays",
              "batch",
              "savedOnly",
              "city",
              "show.Cinema",
              "show.Sports",
              "show.Art of the day"));
  private static final Set<String> TEAMS =
      new HashSet<>(Arrays.asList("teams", "players", "days", "hide", "playoffs"));

  Maintenance(SceneView view) {
    this.view = view;
    home = view.home;
    backup = home.getSharedPreferences("localBackup", 0);
    sports = home.getSharedPreferences("sports", 0);
  }

  private static boolean allowed(String key, boolean team) {
    if (team) return TEAMS.contains(key);
    return DISPLAY.contains(key)
        || key.startsWith("label.")
        || key.startsWith("icon.")
        || key.startsWith("folder.");
  }

  @SuppressWarnings("unchecked")
  private static void copy(
      SharedPreferences from, SharedPreferences to, boolean team, boolean restore) {
    SharedPreferences.Editor edit = to.edit();
    for (String key : to.getAll().keySet()) if (allowed(key, team)) edit.remove(key);
    for (Map.Entry<String, ?> entry : from.getAll().entrySet()) {
      String key = entry.getKey();
      if (!allowed(key, team)) continue;
      Object value = entry.getValue();
      if (value instanceof String) edit.putString(key, (String) value);
      if (value instanceof Integer) edit.putInt(key, (Integer) value);
      if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
      if (value instanceof Set) edit.putStringSet(key, new HashSet<>((Set<String>) value));
    }
    if (!restore) edit.putLong("created", System.currentTimeMillis());
    edit.apply();
  }

  void snapshot(boolean restore) {
    if (restore && !backup.contains("created")) return;
    copy(restore ? backup : home.prefs, restore ? home.prefs : backup, false, restore);
    copy(restore ? backup : sports, restore ? sports : backup, true, restore);
  }

  private void confirm(String title, String note, Runnable action) {
    Page p = view.panels.panel(title);
    p.note = note;
    p.add("Cancel", view::back);
    p.add("Confirm", action);
    view.push(p);
  }

  private void queueCleanup() {
    view.goHome();
    // Finish pending favorite writes, then run behind any current download.
    home.background.execute(
        () ->
            home.runOnUiThread(
                () -> {
                  if (!home.isDestroyed()) home.photos.execute(this::clearDownloads);
                }));
  }

  private void clearDownloads() {
    String message;
    try {
      home.library.clearDownloads();
      message = "Downloads cleared";
    } catch (Exception error) {
      message = "Could not clear all downloads";
    }
    String result = message;
    home.runOnUiThread(
        () -> {
          if (home.isDestroyed()) return;
          view.trim();
          view.load(false);
          if ("Storage & backup".equals(view.page.title)) measure(view.page);
          home.notice(result);
        });
  }

  void open() {
    Page p = view.panels.panel("Storage & backup");
    p.add(
        "Clear downloaded wallpapers",
        () ->
            confirm(
                "Clear downloads?",
                "Keeps saved images, imports and the bundled NASA collection.",
                this::queueCleanup));
    p.add(
        "Back up settings",
        () ->
            confirm(
                "Back up settings?",
                "Replace the local backup of display, apps and team settings. Credentials are"
                    + " excluded.",
                () -> {
                  snapshot(false);
                  view.back();
                  view.back();
                  open();
                }));
    if (backup.contains("created")) {
      String date =
          java.text.DateFormat.getDateInstance().format(new Date(backup.getLong("created", 0)));
      p.add(
          "Restore backup · " + date,
          () ->
              confirm(
                  "Restore settings?",
                  "Replace display, apps and team settings and restart QP-OS.",
                  () -> {
                    snapshot(true);
                    home.recreate();
                  }));
    }
    view.push(p);
    measure(p);
  }

  private void measure(Page p) {
    home.background.execute(
        () -> {
          String[] sizes = storage(home.getFilesDir(), home.getCacheDir());
          home.runOnUiThread(
              () -> {
                p.storage = sizes;
                if (view.page == p) view.invalidate();
              });
        });
  }

  static String[] storage(File files, File cache) {
    long art = 0, film = 0, space = 0, posters = 0;
    File[] images = files.listFiles();
    if (images != null)
      for (File file : images) {
        String name = file.getName();
        if (!name.endsWith(".jpg") || !file.isFile()) continue;
        if (name.startsWith("art-")) art += file.length();
        else if (name.startsWith("iss")) space += file.length();
        else film += file.length();
      }
    File[] previews = new File(cache, "cinema-art").listFiles();
    if (previews != null)
      for (File file : previews) if (file.isFile()) posters += file.length();
    return new String[] {
      mib(film + art + space), mib(film), mib(art), mib(space), mib(posters),
      String.format(Locale.US, "%.1f GiB", files.getUsableSpace() / 1073741824.0)
    };
  }

  private static String mib(long bytes) {
    return String.format(Locale.US, "%.1f MiB", bytes / 1048576.0);
  }

  void check(Page about) {
    if (about.labels.get(0).equals("Checking GitHub…")) return;
    about.labels.set(0, "Checking GitHub…");
    view.invalidate();
    home.lookups.execute(
        () -> {
          String status;
          try {
            String tag =
                DashboardNet.json(
                        "https://api.github.com", "/repos/QPWang66/Afterimage/releases/latest")
                    .getString("tag_name");
            String local =
                home.getPackageManager().getPackageInfo(home.getPackageName(), 0).versionName;
            status = "Installed " + local + "     Latest release " + tag;
          } catch (DashboardNet.Failure failure) {
            status = failure.status == 404 ? "No public release found" : "GitHub unavailable";
          } catch (Exception unavailable) {
            status = "Could not check releases";
          }
          String result = status;
          home.runOnUiThread(
              () -> {
                about.labels.set(0, result);
                if (view.page == about) view.invalidate();
              });
        });
  }
}
