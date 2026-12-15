package ca.qp.afterimage;

import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import java.util.*;
import org.json.*;

/** Discover launchable activities once, then reorder the same tiles when pins change. */
final class Catalog {
  static final class Tile {
    final String id, original, originalAsset;
    String name, asset;
    final int color;
    final long version;
    android.graphics.BitmapShader icon;
    volatile boolean wanted;
    boolean loading;
    List<Tile> members;

    Tile(String id, String name, long version, JSONObject rules) {
      this.id = id;
      this.name = original = name;
      this.version = version;
      String title = name.toLowerCase(Locale.ROOT).split(":|\\s+[–—-]\\s+", 2)[0].trim();
      String brand =
          rules
              .optJSONObject("packages")
              .optString(id, rules.optJSONObject("names").optString(title));
      String symbol =
          id.equals("qp:cleanup") ? "storage" : rules.optJSONObject("utilities").optString(id);
      String key = symbol.isEmpty() ? brand : symbol;
      asset =
          originalAsset =
              key.isEmpty() ? "" : (symbol.isEmpty() ? "brands/" : "symbols/") + key + ".svg";
      color = Color.parseColor(rules.optJSONObject("colors").optString(key, "#28282c"));
    }
  }

  private final Home home;
  private final List<String> manual = new ArrayList<>();
  private final Set<String> hidden = new HashSet<>();
  private final List<String> order = new ArrayList<>(), pins = new ArrayList<>();
  private final Map<String, Tile> installed = new LinkedHashMap<>();
  private final JSONObject rules;

  Catalog(Home home) {
    this.home = home;
    try (Scanner reader = new Scanner(home.getAssets().open("catalog.json"), "UTF-8")) {
      rules = new JSONObject(reader.useDelimiter("\\A").next());
      JSONArray names = rules.getJSONArray("order");
      for (int i = 0; i < names.length(); i++) order.add(names.getString(i));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  void refresh() {
    home.background.execute(
        () -> {
          home.scan();
          PackageManager pm = home.getPackageManager();
          List<Tile> next = new ArrayList<>();
          Set<String> ids;
          synchronized (home) {
            ids = new LinkedHashSet<>(home.apps.keySet());
          }
          for (String id : ids) {
            try {
              PackageInfo info = pm.getPackageInfo(id, 0);
              String name = pm.getApplicationLabel(info.applicationInfo).toString();
              if (id.equals("com.amazon.cloud9")) name = "Silk Browser";
              if (id.equals("tv.ifvod.classic")) name = "iYF TV";
              next.add(new Tile(id, name, info.lastUpdateTime, rules));
            } catch (PackageManager.NameNotFoundException ignored) {
              // The package can disappear between discovery and label lookup.
            }
          }
          home.runOnUiThread(
              () -> {
                if (home.isDestroyed()) return;
                for (Tile item : next) {
                  Tile old = installed.get(item.id);
                  if (old != null && old.version == item.version) item.icon = old.icon;
                }
                installed.clear();
                for (Tile item : next) installed.put(item.id, item);
                readPins();
              });
        });
  }

  void readPins() {
    pins.clear();
    manual.clear();
    hidden.clear();
    hidden.addAll(home.prefs.getStringSet("hidden", Collections.emptySet()));
    try {
      JSONArray saved = new JSONArray(home.prefs.getString("appOrder", "[]"));
      for (int i = 0; i < saved.length(); i++)
        if (installed.containsKey(saved.optString(i))) manual.add(saved.optString(i));
      JSONArray data = new JSONArray(home.prefs.getString("pins", "[]"));
      for (int i = 0; i < data.length() && pins.size() < 6; i++)
        if (installed.containsKey(data.optString(i)) && !pins.contains(data.optString(i)))
          pins.add(data.optString(i));
    } catch (JSONException ignored) {
    }
    publish();
  }

  boolean pinned(Tile tile) {
    return pins.contains(tile.id);
  }

  void sort(boolean alphabetical) {
    manual.clear();
    if (alphabetical) {
      List<Tile> sorted = new ArrayList<>(installed.values());
      sorted.sort(Comparator.comparing(t -> t.name, String.CASE_INSENSITIVE_ORDER));
      for (Tile tile : sorted) manual.add(tile.id);
    }
    saveOrder();
    home.launcher.focus.dock = 0;
    publish();
  }

  void pin(Tile tile, boolean add) {
    pins.remove(tile.id);
    if (add && installed.containsKey(tile.id)) pins.add(0, tile.id);
    if (pins.size() > 6) pins.remove(6);
    saveOrder();
    home.launcher.focus.dock = 0;
    publish();
  }

  List<Tile> visible() {
    List<Tile> visible = new ArrayList<>();
    for (Tile tile : home.launcher.tiles) {
      if (tile.members != null) visible.addAll(tile.members);
      else if (!tile.id.startsWith("qp:")) visible.add(tile);
    }
    return visible;
  }

  List<Tile> hidden() {
    List<Tile> list = new ArrayList<>();
    for (Tile tile : installed.values()) if (hidden.contains(tile.id)) list.add(tile);
    list.sort(Comparator.comparing(t -> t.name, String.CASE_INSENSITIVE_ORDER));
    return list;
  }

  void hide(Tile tile, boolean hide) {
    if (hide) {
      hidden.add(tile.id);
      tile.icon = null;
    } else hidden.remove(tile.id);
    home.prefs.edit().putStringSet("hidden", new HashSet<>(hidden)).apply();
    publish();
  }

  void reorder(Tile[] tiles) {
    // Preserve the positions of hidden apps when the visible grid changes.
    List<String> previous = new ArrayList<>(manual);
    manual.clear();
    for (Tile tile : tiles) {
      if (tile.members != null) for (Tile member : tile.members) manual.add(member.id);
      else if (!tile.id.startsWith("qp:")) manual.add(tile.id);
    }
    for (int i = 0; i < previous.size(); i++) {
      String id = previous.get(i);
      if (hidden.contains(id)) manual.add(Math.min(i, manual.size()), id);
    }
    saveOrder();
    publish();
  }

  private void saveOrder() {
    home.prefs
        .edit()
        .putString("pins", new JSONArray(pins).toString())
        .putString("appOrder", new JSONArray(manual).toString())
        .apply();
  }

  private int rank(Tile tile) {
    int pos = manual.indexOf(tile.id);
    if (pos >= 0) return pos;
    int i = order.indexOf(tile.name);
    return manual.size() + (i < 0 ? order.size() : i);
  }

  void customize(String key, Tile tile, String value) {
    home.prefs.edit().putString(key + tile.id, value).apply();
    publish();
  }

  private void publish() {
    for (Tile t : installed.values()) {
      String label = home.prefs.getString("label." + t.id, "");
      t.name = label.isEmpty() ? t.original : label;
      String icon = home.prefs.getString("icon." + t.id, "");
      String asset =
          icon.isEmpty()
              ? t.originalAsset
              : icon.equals("system") ? "" : "symbols/" + icon + ".svg";
      if (!asset.equals(t.asset)) {
        t.asset = asset;
        t.icon = null;
      }
    }
    List<Tile> items = new ArrayList<>(installed.values());
    items.removeIf(t -> hidden.contains(t.id));
    items.sort(
        Comparator.comparingInt(this::rank)
            .thenComparing(t -> t.name, String.CASE_INSENSITIVE_ORDER));
    List<Tile> dock = new ArrayList<>();
    for (String id : pins)
      if (!hidden.contains(id) && installed.containsKey(id)) dock.add(installed.get(id));
    for (Tile item : items) if (dock.size() < 6 && !dock.contains(item)) dock.add(item);
    Map<String, List<Tile>> groups = new LinkedHashMap<>();
    for (Tile item : items) {
      String group = home.prefs.getString("folder." + item.id, "");
      if (!group.isEmpty()) groups.computeIfAbsent(group, k -> new ArrayList<>()).add(item);
    }
    for (Map.Entry<String, List<Tile>> entry : groups.entrySet()) {
      Tile folder = new Tile("qp:folder:" + entry.getKey(), entry.getKey(), 0, rules);
      folder.asset = "symbols/folder.svg";
      folder.members = entry.getValue();
      int position = items.indexOf(folder.members.get(0));
      items.removeAll(folder.members);
      items.add(position, folder);
    }
    items.add(new Tile("qp:settings", "Settings", 0, rules));
    items.add(new Tile("qp:cleanup", "Quick Boost", 0, rules));
    home.launcher.catalog(items.toArray(new Tile[0]), dock.toArray(new Tile[0]));
  }
}
