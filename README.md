# QP-OS · Afterimage

A native Fire TV launcher that keeps the same film still in view while you check the weather, find a game or open an app. Put down the remote and the controls fade away.

[![QP-OS on Fire TV with Blade Runner and the six-app dock](docs/previews/home.jpg)](docs/previews/afterimage.mp4)

**[Watch the 40-second Fire TV walkthrough](docs/previews/afterimage.mp4)**  /  [Install](#install)  /  [Remote guide](#using-the-remote)  /  [Device measurements](docs/validation.md)

## From the first app, press Left

![Today showing a featured film, two Canadian releases, the local forecast, the next game and a museum selection](docs/previews/today.jpg)

[Today](docs/live.md) opens on an overview. Select twice to see the [artwork full screen](docs/previews/artist.jpg). Move up to the forecast for hourly conditions and air quality, or down to [trace the sun’s path](docs/previews/daylight.png). Each film in Cinema Radar opens independently.

| Cinema | Sports |
| --- | --- |
| ![Canadian theatrical listings beside the selected film poster](docs/previews/film.jpg) | ![Upcoming games with crests and start times](docs/previews/schedule.jpg) |
| Compare Canadian release dates and streaming options. Save a film to the watchlist or open its trailer. | Follow multiple teams, filter by league and move between results and fixtures. Hide scores and reveal one game at a time. |

## From the dock, press Down

| Apps | Quick settings |
| --- | --- |
| ![Installed Fire TV apps over the defocused Home image](docs/previews/apps.jpg) | ![Quick settings floating above Home](docs/previews/sidebar.jpg) |
| Down lands on the same app or its folder. Hold Select to move, pin, rename or hide it. | Move right past All apps. Adjust Gallery timing, night mode or score visibility, or return to Fire TV Home. |

The screenshots and silent video come from a physical Fire TV running QP-OS at 1920 × 1080. The TV supplies the app list and cached artwork. Listings, scores and forecasts reflect the connected services at capture time. The walkthrough uses scripted remote inputs.

## Install

Use a JDK, Android SDK Platform 35 and Build Tools 35.0.0. The target device needs Android 8 or later. Enable ADB debugging and authorize the computer on the TV.

```sh
bash build.sh
adb devices
bash install.sh
```

The first build downloads AndroidSVG and ZXing Core from Maven Central. The build checks both SHA-256 digests. On macOS it can install missing Android tools through Homebrew. Set `ANDROID_HOME` for an existing SDK or `ANDROID_SERIAL` to select a TV. The installer uses Python 3 and ADB.

The debug APK is written to `out/Afterimage.apk`. Keep `~/.android/afterimage-debug.jks` to sign future updates to `ca.qp.afterimage`. The [Fire TV setup and recovery guide](docs/fire-tv.md) covers the optional Home button helper, firmware limitations and returning to Amazon Home.

## Using the remote

| Where | Press | What happens |
| --- | --- | --- |
| Home | Left / Right, then Select | Open a dock app |
| Home | Up / Down | See the whole wallpaper / focus the same app or its folder in Apps |
| Home | Left at the first app | Open Today |
| Home | Right at All apps | Open quick settings, including Fire TV Home |
| Home | Menu / hold Back | Open Settings / start Gallery |
| Apps | Up from the first row | Return to the dock |
| Apps | Menu or hold Select | Open app actions |
| Move | Arrows, then Select / Back | Save the new position / cancel |
| Today | Right once / twice | Focus Cinema / Sports with both tabs enabled |
| Today | Select / Menu | Explore widgets / open section settings |
| Cinema or Sports | Back or hold Up in a list | Return to the active tab |
| Home or Gallery | Fast Forward / Rewind | Next / previous image |
| Viewer | Left / Right, Select | Browse and toggle Saved |
| Viewer | Hold Select / Menu | Explore related work / open image actions |
| Settings | Right / Left | Enter a category / return to categories |

Entering through All apps restores the last grid selection. Pins occupy the first dock slots. Other visible apps fill the remaining space. Sorting the grid preserves pins and hidden apps. Use **Settings → Apps → Hidden apps** to restore an app. Renaming and icon changes apply only in QP-OS.

[Quick settings](docs/previews/sidebar.jpg) puts Gallery timing, night mode, score visibility, cleanup and the exit to Fire TV Home on one panel. Automatic night mode follows the selected city’s sunrise and sunset, with a 7 pm to 7 am fallback. Back from All settings restores the selected quick action. The [full settings screen](docs/previews/settings.png) lives alongside Quick Boost in Apps.

## A gallery between sessions

Choose [Cinema, Art or NASA](docs/previews/collections.jpg) under **Settings → Display & Gallery**. Only the selected source updates. Cinema targets 24 new HD backdrops a day from TMDB’s now playing, popular and top rated lists. Art and NASA each target 12 new images daily. Once three downloads are available, wallpaper playback shuffles downloaded images only. Browse retains imports and bundled images. Offline playback uses cached files. The TV keeps up to 24 unsaved Cinema downloads and 12 each for Art and NASA. Gallery preferences let you change the batch size per source, switch to weekly or manual updates, or play saved images only. Press Menu on a wallpaper to hide it. The TV keeps favorites and personal imports when clearing downloaded wallpapers.

Auto Gallery starts after 30 or 60 seconds of inactivity, or can be disabled. The image interval is separate. QP-OS uses Android’s keep-screen-on flag while Gallery is visible. The TV’s global sleep settings stay unchanged.

![Full-screen wallpaper on Fire TV](docs/previews/viewer.jpg)

The APK includes twelve NASA photographs for offline use. Bring your own collection through the [library tools](docs/library.md) or [connect a personal TMDB account](docs/library.md#more-from-a-film-or-artist) for movie data.

## Implementation

- [LauncherFocus](src/LauncherFocus.java) handles directional boundaries and key repeats. [LauncherView](src/LauncherView.java) draws a window of 15 tiles. A worker prepares dock icons, visible rows and one extra row. [FocusMotion](src/FocusMotion.java) redirects the highlight from its last drawn position.
- [SceneView](src/SceneView.java) keeps page selection and Back history. [Pictures](src/Pictures.java) decodes to display size on a worker. It caches two full images and up to 6 MiB of thumbnails. The gallery preloads its next pick without recording a view.
- [Frost](src/Frost.java) builds the blur and reading overlays from a 96 × 54 sample when the wallpaper changes. [GlassPanel](src/GlassPanel.java) adjusts its tint to the right side of the image. [Design notes](DESIGN.md) cover type, spacing and focus.
- [Today](src/Dashboard.java) coordinates independent cinema, sports and weather updates. Credentials for the optional [sports service](server/README.md) stay on that service. A personal TMDB connection uses Android Keystore.
- **System & privacy** includes reduced motion, clock format, local storage and an on-device settings backup. The backup excludes credentials, viewing history and photos. Research logging is off by default.

### Test locally

Run the APK build first. JVM checks use the sqlite3 CLI. The rendering suite uses Maven and Robolectric. The optional demo command generates a fixture-based development video with FFmpeg. Published media is captured separately on the TV.

```sh
bash tests/run.sh
bash tests/render/run.sh   # 720p and 1080p frames in out/render/
bash tests/render/demo.sh  # out/Afterimage.mp4
```

The [device checklist](docs/validation.md) separates reproducible navigation checks from frame and memory measurements on a physical TV.

### Optional tools

```sh
python3 -m venv .venv
.venv/bin/python -m pip install Pillow
.venv/bin/python -m unittest -v
(cd server && uv run --locked --group dev python -m pytest -q tests)
```

[Third-party notices](THIRD_PARTY.md) cover SDK dependencies, image sources, logos and provider attribution. This product uses the TMDB API but is not endorsed or certified by TMDB. Canadian streaming availability is supplied by JustWatch.
