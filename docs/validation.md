# TV validation

## Release build check

On December 15, 2026, the Fire TV reported `status=speed` after installing the release APK from `deb0762`. Its SHA-256 matched the local build. Rebuilding the same source in UTC and Toronto time produced identical release APKs with the same signing key and toolchain.

Local checks passed 13 JVM test groups, 14 Android rendering tests, 13 Python library tests and 16 optional service tests. The rendering suite uses offline fixtures at 1280 × 720 and 1920 × 1080. It covers Today module combinations, missing data, focus restoration, image sizing and cache eviction.

The following measurements came from a separate run on release commit `7eb8db4` on the same TV. Apps returned to the selected Prime Video tile. Cinema and Sports displayed listings, and Gallery responded to forward and reverse navigation.

| Check | Observation |
| --- | --- |
| Cold launch after installation | 649 ms |
| Home shortly after launch | 70.0 MiB total PSS, including 42.3 MiB graphics |
| First navigation into Today | 69 ms P90, 12 of 18 frames marked janky |
| Repeat navigation into Today | 12 ms P90, 0 of 18 frames marked janky |

These short samples show a slower first entry. The first navigation also included one extra dock movement. Neither pass establishes sustained performance.

## Earlier debug build and media capture

QP-OS ran on an AFTDEC012E with Android 11 and a 1920 × 1080 UI at 60 Hz. The installed APK matched the locally signed debug build. The screenshots came from Android screencap. The silent walkthrough came from screenrecord on the same TV. The 24.5-second walkthrough captures the 1080p UI at 1280 × 720. The 60 fps export holds frames between updates and preserves real-time playback without motion interpolation. It ends before a final extra keypress.

With the same scripted navigation, the 1080p recording had 31 frame intervals between 26 and 100 ms. The 720p recording had 13. These counts include the entire source takes. Artwork differed between runs. Capture intervals reflect both the app and recorder, and cannot establish sustained rendering performance or input latency.

### Frame timing

These are two consecutive passes with scripted Android key events, with recording disabled. Each cell reports the median and 90th percentile in milliseconds from Android gfxinfo. Timings include data updates and navigation back to Home.

| Remote sequence | First pass | Repeat | Janky frames on repeat |
| --- | ---: | ---: | ---: |
| Apps and Back, three times | 8 / 18 | 6 / 7 | 0 of 106 |
| Cross the dock, open Quick settings, move three rows, dismiss and reopen | 9 / 18 | 11 / 20 | 51 of 159 |
| Today, Cinema, Sports, schedule and Back | 21 / 117 | 8 / 18 | 6 of 39 |

First entry into Today is the slowest path. The first pass includes cold artwork and data loading. Quick settings also dropped frames under repeated input. These short runs do not establish a sustained refresh rate.

### Memory and resilience

Total PSS at Home immediately after each pass measured 110.5 MiB and 98.6 MiB. These are two samples. See the [24-hour sampling procedure](../tests/device/README.md) for comparing like-for-like periods.

After an Android RUNNING_CRITICAL memory notification, the TV completed five navigation cycles with the same app process. The test sent 245 key events, including 100 image navigation inputs and 100 grid movements. The final frame showed Home with the original dock focus. End-of-cycle PSS ranged from 121.9 to 123.9 MiB, with a median of 123.2 MiB. This checks recovery from a notification and does not simulate an actual out-of-memory kill or capture every allocation peak.

With Wi-Fi disabled on the TV, the app switched wallpapers, opened Apps and displayed cached weather, art, film listings and a fixture in Today. Wi-Fi was restored. A separate sleep/wake test returned to the launcher with the same PID. The tests did not exercise every external app or provider.

### Overnight sampling

The first **7 h 16 min 9 s** yielded 89 samples. All showed the same process in the foreground with the TV awake. The largest gap was 301 seconds. Total PSS had a median of **120.3 MiB** and a sampled peak of **146.2 MiB**.

| Full hour | 1 | 2 | 3 | 4 | 5 | 6 | 7 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Median PSS (MiB) | 119.6 | 128.0 | 127.9 | 118.9 | 119.5 | 113.5 | 130.0 |

The hourly medians fluctuated without a steady climb. This interim observation cannot rule out a slower leak or short peaks between samples. Later samples span app updates and cannot be attributed to one build.

## Gallery and memory update

The overnight table above covers the earlier build. The updated APK passed 13 JVM test groups and 12 rendering tests. On the same TV, after Android killed a background launcher process during a forced recovery test, reopening Apps restored the selected VLC tile, scroll position and wallpaper. A short warm Apps navigation run recorded 3 janky frames out of 17, with a 90th percentile of 18 ms.

The previous full-screen transition used a 12 MiB render target that no longer appeared in the graphics report. A Gallery spot check measured 52.7 MiB graphics and 95.8 MiB total PSS after the update, compared with 65.7 MiB and 103.9 MiB in an earlier check. Artwork and cache state varied. These snapshots cannot establish sustained savings.

A separate mixed-use run started on December 15 at 10:34 EST with the updated APK. Its first two samples measured 94.0 and 93.3 MiB PSS. Samples at 311 and 612 seconds coincided with walkthrough testing. Fire OS reported a low-memory eviction of the cached launcher at 10:41:51 during standby. The launcher recovered with a new process after wake. Evaluate this as mixed use, separating recording, standby and background activity from idle Gallery samples. See the [system screensaver checks](fire-tv.md#system-screensaver) for playback behavior. Live Wi-Fi loss and recovery remain unverified.

## Remote walkthrough

1. Start offline. Open Apps before the artwork loads. Hold Down, release, then reverse direction. Focus should stop on release, stay within the grid and avoid wrapping at edges.
2. Open an app, then return. Move it, cancel the move, then repeat and save. Pin another app and sort the grid. Confirm the pin stays on Home. Hide and restore an app from Settings.
3. Press Left at the first dock tile. In Today, enter Spotlight and go directly right to Weather. Open a film, return and confirm the selected row. Hold Up to reach the active tab.
4. In Sports, check the first upcoming event. Go up for a previous result. Enable Hide scores, reveal one result and return to the list. Confirm it is hidden again.
5. In Gallery, open Menu and hide a wallpaper. Restore hidden images. Open related images and leave before the request finishes. The previous screen should stay closed.
6. Return to Amazon Home using the quick panel. Open QP-OS again and test auto Gallery, reduced motion and a full sleep/wake cycle.

## Comparing two builds

Use the same TV, display mode, app set and connectivity. Measure cold launch and warm navigation separately. Start with the launcher in the foreground and an authorized ADB target.

```sh
adb shell dumpsys meminfo ca.qp.afterimage
adb shell dumpsys gfxinfo ca.qp.afterimage reset
```

Repeat the same sequence of Home → Apps → Home, a sustained scroll, then Today → Cinema → Sports. Capture the report after each run. Repeat once after leaving Gallery active for several transitions.

```sh
adb shell dumpsys gfxinfo ca.qp.afterimage framestats
adb shell dumpsys meminfo ca.qp.afterimage
```

Compare frame percentiles, janky frame counts and total PSS after settling. Record the Fire OS version and panel refresh rate. A single RAM delta from Quick Boost includes other apps and cannot establish the launcher's memory footprint.
