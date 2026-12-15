# TV validation

The native rendering tests use a simulated clock, local fixtures and Android Canvas at 1280 × 720 and 1920 × 1080. They exercise directional navigation, key repeat, interrupted focus animation, score privacy, cache eviction and preference restore. The walkthrough is encoded at 30 fps. Device refresh rate, input latency and memory use require a physical TV.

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
