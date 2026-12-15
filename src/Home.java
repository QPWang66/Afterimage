package ca.qp.afterimage;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.net.*;
import android.os.Bundle;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Home extends Activity {
  /** Ordered worker pool whose idle threads exit after 30 s instead of staying resident. */
  static ExecutorService workers(int threads) {
    ThreadPoolExecutor pool =
        new ThreadPoolExecutor(
            threads, threads, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>());
    pool.allowCoreThreadTimeOut(true);
    return pool;
  }

  final ExecutorService background = workers(1);
  SharedPreferences prefs;
  SceneView scene;
  final Set<String> fetching = new HashSet<>();
  final ExecutorService photos = workers(1);
  final ExecutorService lookups = workers(1);
  Catalog catalog;
  Library library;
  LauncherView launcher;
  final Map<String, Intent> apps = new LinkedHashMap<>();
  // Keep Fire OS utilities and promotional tiles out of the QP-OS catalog.
  private static final Set<String> HIDDEN_TILES =
      new HashSet<>(
          Arrays.asList(
              "com.amazon.bueller.music",
              "com.amazon.bueller.photos",
              "com.amazon.ftv.profilepicker",
              "com.amazon.ftv.screensaver",
              "com.amazon.gamehub",
              "com.amazon.hedwig",
              "com.amazon.minitv.android.app",
              "com.amazon.smarthomemapviewapp",
              "com.amazon.spiderpork",
              "com.amazon.ssm",
              "com.amazon.tahoe",
              "com.amazon.tv.earlyaccess",
              "com.amazon.tv.launcher",
              "com.amazon.tv.localgallery",
              "com.amazon.tv.quicksettings.ui",
              "com.amazon.venezia",
              "com.apple.airplay.amazon.airplay",
              "com.mediatek.opapp"));

  void scan() {
    Map<String, Intent> discovered = new LinkedHashMap<>();
    PackageManager pm = getPackageManager();
    for (String cat : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
      Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat);
      for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
        String id = r.activityInfo.packageName;
        if (id.equals(getPackageName())
            || HIDDEN_TILES.contains(id)
            || discovered.containsKey(id)
            || !r.activityInfo.exported) continue;
        String permission = r.activityInfo.permission;
        if (permission != null
            && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) continue;
        discovered.put(
            id,
            new Intent(q)
                .setClassName(id, r.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      }
    }
    synchronized (this) {
      apps.clear();
      apps.putAll(discovered);
    }
  }

  Bitmap appIcon(String id) throws IOException {
    Intent target;
    synchronized (this) {
      target = apps.get(id);
    }
    if (target == null) throw new FileNotFoundException();
    PackageManager pm = getPackageManager();
    try {
      ActivityInfo info = pm.getActivityInfo(target.getComponent(), 0);
      Drawable image = info.loadBanner(pm);
      boolean banner = image != null;
      if (!banner) image = info.loadIcon(pm);
      Bitmap tile = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(tile);
      if (banner) image.setBounds(0, 0, 320, 180);
      else {
        float aspect =
            Math.max(1, image.getIntrinsicWidth()) / (float) Math.max(1, image.getIntrinsicHeight());
        int halfWidth = Math.min(106, Math.max(1, Math.round(60 * aspect)));
        int halfHeight = Math.min(60, Math.max(1, Math.round(106 / aspect)));
        image.setBounds(160 - halfWidth, 90 - halfHeight, 160 + halfWidth, 90 + halfHeight);
      }
      image.draw(canvas);
      return tile;
    } catch (PackageManager.NameNotFoundException e) {
      throw new FileNotFoundException();
    }
  }

  public void launch(String id) {
    runOnUiThread(
        () -> {
          try {
            Intent target;
            synchronized (this) {
              target = apps.get(id);
            }
            if (target == null) throw new Exception();
            startActivity(target);
          } catch (Exception e) {
            Toast.makeText(Home.this, "Unable to open app", Toast.LENGTH_SHORT).show();
          }
        });
  }

  // A single worker handles remote key repeats without stacking memory-reclaim requests.
  private final java.util.concurrent.atomic.AtomicBoolean boosting =
      new java.util.concurrent.atomic.AtomicBoolean();

  public void quickBoost() {
    if (!boosting.compareAndSet(false, true)) return;
    new Thread(
            () -> {
              String message;
              try {
                message = reclaimBackgroundMemory();
              } catch (RuntimeException e) {
                message = "Memory cleanup unavailable";
              }
              final String result = message;
              runOnUiThread(
                  () -> {
                    boosting.set(false);
                    if (!isDestroyed())
                      Toast.makeText(Home.this, result, Toast.LENGTH_SHORT).show();
                  });
            },
            "quick-boost")
        .start();
  }

  private String reclaimBackgroundMemory() {
    runOnUiThread(scene::trimVisible);
    if (android.os.Build.VERSION.SDK_INT >= 34)
      return "QP-OS caches cleared · Android limits app cleanup";
    AudioManager audio = getSystemService(AudioManager.class);
    if (audio.isMusicActive()) return "Playback active · apps left running";
    ActivityManager manager = getSystemService(ActivityManager.class);
    // Only target installed video clients. Keep launchers, system services, audio apps
    // and background downloads outside this action.
    List<String> clients =
        Arrays.asList(
            "com.netflix.ninja",
            "com.disney.disneyplus",
            "com.cbs.ca",
            "com.cbs.ott",
            "com.amazon.firetv.youtube",
            "com.google.android.youtube.tv",
            "com.amazon.firebat",
            "com.plexapp.android",
            "com.tiviglass.iptv",
            "com.tubitv.ott",
            "com.tubitv",
            "tv.ifvod.classic",
            "com.hulu.livingroomplus",
            "com.wbd.stream");
    List<String> installed;
    synchronized (Home.this) {
      installed = new ArrayList<>(apps.keySet());
    }
    ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
    manager.getMemoryInfo(info);
    long before = info.availMem;
    int requested = 0;
    for (String id : clients) {
      if (!installed.contains(id)) continue;
      if (audio.isMusicActive()) return "Playback active · cleanup paused";
      manager.killBackgroundProcesses(id);
      requested++;
    }
    if (requested == 0) return "No supported video apps installed";
    android.os.SystemClock.sleep(1500);
    manager.getMemoryInfo(info);
    long delta = Math.round((info.availMem - before) / (1024.0 * 1024));
    return "Cleanup requested · RAM "
        + (delta > 0 ? "+" : "")
        + delta
        + " MiB · "
        + info.availMem / (1024 * 1024)
        + " MiB now";
  }

  void appInfo(String id) {
    try {
      startActivity(
          new Intent(
              android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
              android.net.Uri.fromParts("package", id, null)));
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      manageApplications();
    }
  }

  public void manageApplications() {
    openSettings(android.provider.Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS);
  }

  public void fireHome() {
    runOnUiThread(
        () -> {
          fireHomeRequested = android.os.SystemClock.elapsedRealtime();
          openFireHome();
        });
  }

  public void systemSettings() {
    openSettings(android.provider.Settings.ACTION_SETTINGS);
  }

  private void openSettings(String action) {
    runOnUiThread(
        () -> {
          try {
            startActivity(new Intent(action));
          } catch (ActivityNotFoundException e) {
            notice("Settings unavailable");
          }
        });
  }

  void notice(String message) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
  }

  private boolean disconnected;

  boolean offline() {
    return disconnected;
  }

  private final ConnectivityManager.NetworkCallback network =
      new ConnectivityManager.NetworkCallback() {
        @Override
        public void onLost(Network lost) {
          disconnected = true;
        }

        @Override
        public void onCapabilitiesChanged(Network net, NetworkCapabilities caps) {
          if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            disconnected = true;
          } else if (disconnected) {
            disconnected = false;
            scene.reconnected();
          }
        }
      };

  private final Runnable rescan = () -> catalog.refresh();
  private final BroadcastReceiver packageChanges =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())
              && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
          scene.removeCallbacks(rescan);
          scene.postDelayed(rescan, 250);
        }
      };

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    library = new Library(this);
    prefs = getSharedPreferences("launcher", 0);
    launcher = new LauncherView(this);
    catalog = new Catalog(this);
    scene = new SceneView(this);
    FrameLayout root = new FrameLayout(this);
    root.addView(scene);
    root.addView(launcher);
    setContentView(root);
    IntentFilter changes = new IntentFilter();
    changes.addAction(Intent.ACTION_PACKAGE_ADDED);
    changes.addAction(Intent.ACTION_PACKAGE_REMOVED);
    changes.addAction(Intent.ACTION_PACKAGE_CHANGED);
    changes.addDataScheme("package");
    registerReceiver(packageChanges, changes);
    scene.load(true);
    catalog.refresh();
    ConnectivityManager manager = getSystemService(ConnectivityManager.class);
    disconnected = manager.getActiveNetwork() == null;
    manager.registerDefaultNetworkCallback(network, new android.os.Handler(getMainLooper()));
    LegacySettings.importOnce(this);
  }

  private long fireHomeRequested;
  private final Runnable retryFireHome = this::openFireHome;

  private void openFireHome() {
    try {
      startActivity(
          new Intent(Intent.ACTION_MAIN)
              .addCategory(Intent.CATEGORY_HOME)
              .setPackage("com.amazon.tv.launcher")
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    } catch (ActivityNotFoundException | SecurityException e) {
      fireHomeRequested = 0;
      notice("Hold Home to open Fire TV Home");
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (intent.getBooleanExtra("collectionsUpdated", false)) scene.load(false);
    if (intent.hasCategory(Intent.CATEGORY_HOME)) {
      // Home on Fire can redirect the first launch. Retry once during its double-Home window.
      long requested = fireHomeRequested;
      fireHomeRequested = 0;
      if (requested != 0
          && intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
          && android.os.SystemClock.elapsedRealtime() - requested < 2000)
        scene.postDelayed(retryFireHome, 100);
      scene.goHome();
    }
  }

  @Override
  public void onResume() {
    super.onResume();
    launcher.released = false;
    launcher.prepare();
    scene.resume();
  }

  @Override
  public void onPause() {
    launcher.stopScroll();
    launcher.press(false);
    scene.removeCallbacks(retryFireHome);
    SharedPreferences.Editor state = prefs.edit();
    launcher.remember(state);
    if (scene.wallpaper() != null) state.putString("resumeWallpaper", scene.wallpaper().id);
    state.apply();
    scene.pause();
    super.onPause();
  }

  @Override
  protected void onStop() {
    super.onStop();
    scene.trim();
    launcher.release();
  }

  @Override
  public void onTrimMemory(int level) {
    super.onTrimMemory(level);
    if (level >= TRIM_MEMORY_UI_HIDDEN) {
      scene.trim();
      launcher.release();
    } else if (level >= TRIM_MEMORY_RUNNING_LOW) scene.trimVisible();
  }

  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    if (!focus) {
      launcher.stopScroll();
      launcher.press(false);
      selectDown = false;
      scene.removeCallbacks(holdSelect);
    } else getWindow().getDecorView().setSystemUiVisibility(5894);
    scene.windowFocus(focus);
  }

  boolean selectDown, selectHeld;
  boolean backButton;
  private SceneView.Page keyPage;
  private boolean keyIdle;

  private boolean samePage() {
    return selectDown && keyPage == scene.page && keyIdle == scene.idle && hasWindowFocus();
  }

  @Override
  protected void onDestroy() {
    getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
    scene.removeCallbacks(rescan);
    unregisterReceiver(packageChanges);
    scene.removeCallbacks(holdSelect);
    launcher.destroy();
    scene.destroy();
    photos.shutdownNow();
    lookups.shutdownNow();
    background.execute(
        () -> {
          try {
            photos.awaitTermination(15, TimeUnit.SECONDS);
            lookups.awaitTermination(15, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          library.close();
        });
    background.shutdown();
    super.onDestroy();
  }

  final Runnable holdSelect =
      () -> {
        if (samePage()) {
          launcher.press(false);
          selectHeld = true;
          sendKey(backButton ? "Gallery" : "Hold");
        }
      };

  void sendKey(String key) {
    sendKey(key, false);
  }

  void sendKey(String key, boolean repeat) {
    scene.key(key, repeat);
  }

  @Override
  public boolean dispatchKeyEvent(KeyEvent e) {
    if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) launcher.stopScroll();
    String key;
    switch (e.getKeyCode()) {
      case 19:
        key = "ArrowUp";
        break;
      case 20:
        key = "ArrowDown";
        break;
      case 21:
        key = "ArrowLeft";
        break;
      case 22:
        key = "ArrowRight";
        break;
      case 4:
      case 23:
      case 66:
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
          backButton = e.getKeyCode() == KeyEvent.KEYCODE_BACK;
          keyPage = scene.page;
          keyIdle = scene.idle;
          scene.removeCallbacks(holdSelect);
          launcher.press(!backButton && !keyIdle && keyPage.screen == SceneView.Screen.HOME);
          selectDown = true;
          selectHeld = false;
          scene.postDelayed(holdSelect, ViewConfiguration.getLongPressTimeout());
        } else if (e.getAction() == KeyEvent.ACTION_DOWN && e.isLongPress() && !selectHeld) {
          scene.removeCallbacks(holdSelect);
          holdSelect.run();
        } else if (e.getAction() == KeyEvent.ACTION_UP) {
          scene.removeCallbacks(holdSelect);
          if (samePage() && !selectHeld && !e.isCanceled())
            sendKey(backButton ? "Escape" : "Enter");
          launcher.press(false);
          selectDown = false;
        }
        return true;
      case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
      case KeyEvent.KEYCODE_MEDIA_REWIND:
        if (!scene.idle
            && !scene.dashboard.spotlightFocused()
            && (scene.page.screen != SceneView.Screen.HOME || launcher.focus.grid))
          return super.dispatchKeyEvent(e);
        key = e.getKeyCode() == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ? "Next" : "Previous";
        break;
      case 82:
        key = "m";
        break;
      default:
        return super.dispatchKeyEvent(e);
    }
    if (launcher.holding(key)) {
      if (e.getAction() == KeyEvent.ACTION_UP) launcher.stopScroll();
      return true;
    }
    if (e.getAction() == KeyEvent.ACTION_DOWN
        && (e.getRepeatCount() == 0 || key.startsWith("Arrow"))) {
      launcher.press(false);
      selectDown = false;
      scene.removeCallbacks(holdSelect);
      sendKey(key, e.getRepeatCount() > 0);
    }
    return true;
  }
}
