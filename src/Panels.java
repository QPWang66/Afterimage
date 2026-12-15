package ca.qp.afterimage;

import android.app.AlertDialog;
import android.text.InputType;
import android.widget.EditText;
import ca.qp.afterimage.SceneView.Page;
import ca.qp.afterimage.SceneView.Screen;
import java.util.Locale;

final class Panels {
  private final SceneView view;
  private final Home home;

  Panels(SceneView view) {
    this.view = view;
    home = view.home;
  }

  Page panel(String title) {
    Page p = new Page(Screen.MENU);
    p.title = title;
    return p;
  }

  static final String[] CATEGORIES = {
    "Display & Gallery", "Apps", "Today", "System & privacy", "Fire TV Home"
  };
  Page section;
  boolean inside;

  void settings() {
    settings(0);
  }

  void settings(int index) {
    Page page = new Page(Screen.SETTINGS);
    page.index = index;
    section = null;
    inside = index == 2;
    view.push(page);
  }

  void refreshSection() {
    int index = section == null ? 0 : section.index;
    switch (view.page.index) {
      case 0:
        section = display();
        if (view.gallery != null)
          for (int i = 0; i < Math.min(5, view.gallery.slides.size()); i++)
            view.pictures.get(view.gallery.slides.get(i), true);
        break;
      case 1:
        section = apps();
        break;
      case 2:
        section = view.dashboard.liveSettings();
        break;
      case 3:
        section = system();
        break;
      default:
        section = panel("Fire TV Home");
        section.add(
            "Open Amazon Home",
            () -> {
              view.goHome();
              home.fireHome();
            });
        section.note = "Leave QP-OS and open the original Fire TV home screen.";
    }
    section.index = Math.min(index, section.labels.size() - 1);
  }

  void settingsKey(String key, boolean repeat) {
    Page p = view.page;
    int dy = key.equals("ArrowDown") ? 1 : key.equals("ArrowUp") ? -1 : 0;
    if (key.equals("m")) view.back();
    else if (key.equals("Escape") || key.equals("ArrowLeft")) {
      if (inside) inside = false;
      else if (key.equals("Escape")) view.back();
    } else if (!inside) {
      if (key.equals("Enter") || key.equals("ArrowRight")) {
        if (p.index == CATEGORIES.length - 1 && key.equals("Enter")) section.actions.get(0).run();
        else inside = true;
      } else if (dy != 0 && p.index + dy >= 0 && p.index + dy < CATEGORIES.length) {
        p.index += dy;
        section = null;
        refreshSection();
      }
    } else if (key.equals("Enter") && !repeat) section.actions.get(section.index).run();
    else section.index = Math.max(0, Math.min(section.labels.size() - 1, section.index + dy));
  }

  private Page display() {
    Page p = panel("Display & Gallery");
    p.add("Wallpaper source · " + Gallery.SOURCES[view.source], this::sources);
    p.add(
        "Open Gallery",
        () -> {
          view.goHome();
          view.gallery();
        });
    p.add(
        "Saved · " + (view.gallery == null ? 0 : view.gallery.saved.size()),
        () -> view.push(new Page(Screen.SAVED)));
    p.add(
        "Browse "
            + (view.favoritesOnly() ? "Saved" : Gallery.SOURCES[view.source])
            + " · "
            + (view.gallery == null ? 0 : view.gallery.slides.size()),
        () -> view.push(new Page(Screen.LIBRARY)));
    displayControls(p);
    p.add("Gallery preferences", this::galleryPreferences);
    p.note =
        view.favoritesOnly()
            ? "Saved images only. Automatic downloads are paused."
            : "Only the selected source downloads new images. Saved images stay on this TV.";
    return p;
  }

  void quickSettings() {
    Page p = panel("Quick settings");
    displayControls(p);
    Sports sports = view.dashboard.sports;
    p.add(
        sports.scoreLabel(),
        () -> {
          sports.toggleScores();
          p.labels.set(3, sports.scoreLabel());
        });
    p.add(
        "Start Gallery",
        () -> {
          view.back();
          view.gallery();
        });
    p.add(
        "Quick Boost",
        () -> {
          view.back();
          home.quickBoost();
        });
    p.add(
        "Fire TV Home",
        () -> {
          view.goHome();
          home.fireHome();
        });
    p.add("All settings", this::settings);
    view.push(p);
  }

  void refreshQuick(Page page) {
    page.labels.set(0, delayLabel());
    page.labels.set(1, intervalLabel());
    page.labels.set(2, nightLabel());
    page.labels.set(3, view.dashboard.sports.scoreLabel());
  }

  private void displayControls(Page p) {
    int first = p.labels.size();
    p.add(
        delayLabel(),
        () -> {
          int d = home.prefs.getInt("delay", 30);
          home.prefs.edit().putInt("delay", d == 30 ? 60 : d == 60 ? 0 : 30).apply();
          p.labels.set(first, delayLabel());
          view.refresh();
        });
    p.add(
        intervalLabel(),
        () -> {
          int current = home.prefs.getInt("interval", 60);
          home.prefs
              .edit()
              .putInt(
                  "interval", current == 60 ? 180 : current == 180 ? 300 : current == 300 ? 30 : 60)
              .apply();
          p.labels.set(first + 1, intervalLabel());
        });
    p.add(
        nightLabel(),
        () -> {
          boolean auto = home.prefs.getBoolean("nightAuto", false);
          boolean on = home.prefs.getBoolean("night", false);
          home.prefs.edit().putBoolean("nightAuto", !on && !auto).putBoolean("night", auto).apply();
          if (!on && !auto) view.refreshWeather();
          p.labels.set(first + 2, nightLabel());
          view.refresh();
        });
  }

  void sources() {
    if (view.gallery == null) return;
    Page p = panel("Wallpaper source");
    p.images = new java.util.ArrayList<>();
    for (int source : new int[] {Gallery.CINEMA, Gallery.ART, Gallery.NASA}) {
      if (view.source == source) p.index = p.labels.size();
      p.add(Gallery.SOURCES[source], () -> view.selectSource(source));
      p.images.add(view.gallery.sample(source));
    }
    view.push(p);
  }

  private String intervalLabel() {
    int seconds = home.prefs.getInt("interval", 60);
    return "Change image every · " + (seconds < 60 ? seconds + " sec" : seconds / 60 + " min");
  }

  private String delayLabel() {
    int d = home.prefs.getInt("delay", 30);
    return "Auto Gallery · " + (d == 0 ? "Off" : d + " sec");
  }

  private String nightLabel() {
    return "Night mode · "
        + (home.prefs.getBoolean("nightAuto", false)
            ? "Auto"
            : home.prefs.getBoolean("night", false) ? "On" : "Off");
  }

  private void galleryPreferences() {
    Page p = panel("Gallery preferences");
    galleryOptions(p);
    view.push(p);
  }

  private void galleryOptions(Page p) {
    p.labels.clear();
    p.actions.clear();
    int days = home.prefs.getInt("refreshDays", 1);
    int source = home.prefs.getInt("wallpapers", view.source);
    int batch = DailyPhotos.batch(home, source);
    p.add(
        "Saved only · " + (view.favoritesOnly() ? "On" : "Off"),
        () -> {
          view.changeFilter(!view.favoritesOnly(), view.hiddenImages());
          galleryOptions(p);
        });
    p.add(
        "Refresh · " + (days == 1 ? "Daily" : days == 7 ? "Weekly" : "Manual"),
        () -> {
          home.prefs.edit().putInt("refreshDays", days == 1 ? 7 : days == 7 ? 0 : 1).apply();
          galleryOptions(p);
        });
    p.add(
        "Images per update · " + batch,
        () -> {
          home.prefs
              .edit()
              .putInt(
                  "batch." + source,
                  batch == 1
                      ? 3
                      : batch == 3 ? 5 : batch == 5 ? DailyPhotos.defaultBatch(source) : 1)
              .apply();
          galleryOptions(p);
        });
    p.add(
        "Check for images now",
        () ->
            DailyPhotos.refresh(
                home,
                home.prefs.getInt("wallpapers", view.source),
                System.currentTimeMillis(),
                true));
    p.add(
        "Restore hidden images · " + view.hiddenImages().size(),
        () -> {
          view.changeFilter(view.favoritesOnly(), java.util.Collections.emptySet());
          galleryOptions(p);
        });
    p.note =
        "Press Menu while viewing a wallpaper to hide it. Saved only pauses automatic downloads.";
    view.invalidate();
  }

  private String researchLabel() {
    return "Research history · " + (home.library.research() ? "On" : "Off");
  }

  private Page system() {
    Page p = panel("System & privacy");
    p.add("TV settings", home::systemSettings);
    p.add(
        "Advanced",
        () -> {
          Page advanced = panel("Advanced");
          advanced.add("Sports service", view.dashboard::endpoint);
          advanced.add("Test schedules", view.dashboard.sports::testSchedules);
          advanced.note = "Sports updates directly on this TV. A custom service is optional.";
          view.push(advanced);
        });
    p.add(
        researchLabel(),
        () -> {
          home.library.researchMode(!home.library.research());
          p.labels.set(2, researchLabel());
          view.invalidate();
        });
    p.add(
        "Delete research history",
        () -> {
          Page confirm = panel("Delete research history?");
          confirm.add("Cancel", view::back);
          confirm.add(
              "Delete events",
              () -> {
                view.history.clear();
                view.back();
              });
          confirm.note = "Saved wallpapers are kept.";
          view.push(confirm);
        });
    boolean clock = home.prefs.getBoolean("clock12", false);
    p.add(
        "Clock · " + (clock ? "12 hour" : "24 hour"),
        () -> {
          home.prefs.edit().putBoolean("clock12", !clock).apply();
          refreshSection();
        });
    boolean reduce = home.prefs.getBoolean("reduceMotion", false);
    p.add(
        "Reduce motion · " + (reduce ? "On" : "Off"),
        () -> {
          home.prefs.edit().putBoolean("reduceMotion", !reduce).apply();
          refreshSection();
        });
    p.add("Storage & backup", () -> new Maintenance(view).open());
    p.add(
        "About QP-OS",
        () -> {
          Page about = panel("About QP-OS");
          about.add("Check GitHub releases", () -> new Maintenance(view).check(about));
          about.add("Back", view::back);
          about.note =
              "Weather from Open-Meteo (CC BY 4.0). Art from The Met and Art Institute of Chicago."
                  + " Streaming availability by JustWatch. This product uses the TMDB API but is"
                  + " not endorsed or certified by TMDB.";
          view.push(about);
        });
    p.note =
        String.format(
            Locale.US,
            "%.1f GiB available. Manage installed apps under Apps.",
            home.getFilesDir().getUsableSpace() / 1073741824.0);
    return p;
  }

  private Page apps() {
    Page p = panel("Apps");
    p.add("Organize apps", this::organize);
    p.add(
        "Hidden apps · " + home.catalog.hidden().size(),
        () -> {
          Page list = panel("Hidden apps");
          for (Catalog.Tile item : home.catalog.hidden())
            list.add(
                item.name,
                () -> {
                  home.catalog.hide(item, false);
                  view.back();
                });
          list.note = list.labels.isEmpty() ? "No hidden apps." : "Select an app to show it again.";
          list.add("Back", view::back);
          view.push(list);
        });
    p.add("Sort alphabetically", () -> sort(true));
    p.add("Restore default order", () -> sort(false));
    p.add("Manage installed apps", home::manageApplications);
    p.note = "Pins stay on Home when you sort Apps. Hiding an app keeps it installed.";
    return p;
  }

  private void sort(boolean alphabetical) {
    Page confirm = panel(alphabetical ? "Sort A–Z?" : "Restore default order?");
    confirm.note = "Replaces your grid order. Pins and hidden apps stay unchanged.";
    confirm.add("Cancel", view::back);
    confirm.add(
        "Apply",
        () -> {
          home.catalog.sort(alphabetical);
          view.back();
        });
    view.push(confirm);
  }

  private void organize() {
    Page list = panel("Organize apps");
    for (Catalog.Tile tile : home.catalog.visible())
      list.add(
          tile.name,
          () -> {
            view.back();
            app(tile);
          });
    if (list.labels.isEmpty()) {
      list.add("Back", view::back);
      list.note = "Restore apps under Hidden apps.";
    } else list.note = "Select an app to move, pin or hide it.";
    view.push(list);
  }

  void folder(Catalog.Tile item) {
    Page p = panel(item.name);
    for (Catalog.Tile tile : item.members) p.add(tile.name, () -> home.launch(tile.id));
    p.add(
        "Organize folder",
        () -> {
          Page list = panel(item.name);
          for (Catalog.Tile tile : item.members)
            list.add(
                tile.name,
                () -> {
                  view.back();
                  view.back();
                  view.back();
                  app(tile);
                });
          view.push(list);
        });
    view.push(p);
  }

  private void editName(Catalog.Tile item, boolean folder) {
    String key = folder ? "folder." : "label.";
    EditText text = new EditText(home);
    text.setSingleLine();
    text.setText(home.prefs.getString(key + item.id, ""));
    text.setHint(folder ? "Folder name" : item.original);
    text.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(36)});
    new AlertDialog.Builder(home)
        .setTitle(folder ? "New folder" : "App name")
        .setView(text)
        .setPositiveButton(
            "Save",
            (d, i) -> {
              home.catalog.customize(key, item, text.getText().toString().trim());
              view.back();
            })
        .setNegativeButton("Cancel", null)
        .show();
  }

  private void assignFolder(Catalog.Tile item) {
    Page p = panel("Move to folder");
    p.add("New folder", () -> editName(item, true));
    if (!home.prefs.getString("folder." + item.id, "").isEmpty())
      p.add(
          "Remove from folder",
          () -> {
            home.catalog.customize("folder.", item, "");
            view.back();
          });
    for (Catalog.Tile group : home.launcher.tiles)
      if (group.members != null && !group.members.contains(item))
        p.add(
            group.name,
            () -> {
              home.catalog.customize("folder.", item, group.name);
              view.back();
            });
    view.push(p);
  }

  private void icons(Catalog.Tile item) {
    Page p = panel("App icon");
    String[] names = {"Default", "System icon", "Games", "Video", "Web", "Photos", "Files"};
    String[] assets = {"", "system", "gamepad-2", "monitor", "globe", "images", "folder"};
    for (int i = 0; i < names.length; i++) {
      String asset = assets[i];
      p.add(
          names[i],
          () -> {
            home.catalog.customize("icon.", item, asset);
            view.back();
          });
    }
    view.push(p);
  }

  void app(Catalog.Tile item) {
    if (item.members != null) {
      Page options = panel(item.name);
      options.add(
          "Open folder",
          () -> {
            view.back();
            folder(item);
          });
      options.add(
          "Move folder",
          () -> {
            view.goHome();
            home.launcher.move(item);
          });
      view.push(options);
      return;
    }
    Page p = panel(item.name);
    p.add(
        "Open",
        () -> {
          view.back();
          home.launch(item.id);
        });
    if (home.prefs.getString("folder." + item.id, "").isEmpty())
      p.add(
          "Move",
          () -> {
            view.goHome();
            home.launcher.move(item);
          });
    p.add(
        "Pin to Home",
        () -> {
          home.catalog.pin(item, true);
          home.launcher.focus.dock = 0;
          view.back();
        });
    if (home.catalog.pinned(item))
      p.add(
          "Unpin",
          () -> {
            home.catalog.pin(item, false);
            view.back();
          });
    p.add(
        "Hide from QP-OS",
        () -> {
          home.catalog.hide(item, true);
          view.back();
        });
    p.add(
        "Move to folder",
        () -> {
          view.back();
          assignFolder(item);
        });
    p.add("Rename", () -> editName(item, false));
    p.add(
        "App icon",
        () -> {
          view.back();
          icons(item);
        });
    p.add("App info", () -> home.appInfo(item.id));
    view.push(p);
  }

  void token() {
    EditText field = new EditText(home);
    field.setSingleLine();
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    AlertDialog.Builder dialog =
        new AlertDialog.Builder(home)
            .setTitle("Movie posters · TMDB")
            .setMessage(
                "Enter your TMDB API Read Access Token. Stored on this TV and sent only to TMDB.")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Save",
                (d, i) -> {
                  String token = field.getText().toString().trim();
                  if (!token.matches("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+")) {
                    home.notice("Invalid token format");
                    return;
                  }
                  MovieToken.enter(home, token);
                });
    if (MovieToken.configured(home))
      dialog.setNeutralButton("Remove", (d, i) -> MovieToken.remove(home));
    AlertDialog alert = dialog.create();
    alert.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    alert.show();
  }
}
