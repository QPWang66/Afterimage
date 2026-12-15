# QP-OS · Afterimage

A native Fire TV launcher that keeps the same film still in view while you check the weather, find a game or open an app. Put down the remote and the controls fade away.

[![QP-OS on Fire TV with Blade Runner and the six-app dock](docs/previews/home.jpg)](docs/previews/afterimage.mp4)

**[Watch the 24.5-second Fire TV walkthrough](docs/previews/afterimage.mp4)**  /  [Install](#install)  /  [Home button](#use-the-home-button)  /  [TMDB](#connect-cinema)  /  [My Teams](#follow-your-teams)  /  [Remote guide](#using-the-remote)  /  [Device measurements](docs/validation.md)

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

The screenshots and silent video come from a physical Fire TV running QP-OS at 1920 × 1080. The TV supplies the app list and cached artwork. Listings, scores and forecasts reflect the connected services at capture time. One continuous take follows scripted remote inputs through Apps, Quick settings, Today, Cinema, Sports and Gallery. The 720p video plays at real speed on a 60 fps timeline. Unchanged frames repeat without motion interpolation.

## Install

**Start without an API key.** Home, Apps and the bundled NASA gallery work offline. Weather, museum art and the default sports feeds use the internet without a personal key. One optional **TMDB API Read Access Token** powers Cinema, movie artwork and film details on the TV. No server is required for this setup.

### 1. Connect your TV

Use an Android-based Fire TV running Android 8 or later. On your computer, install Git, Python 3, a JDK (17 or later) and [Android Platform Tools](https://developer.android.com/tools/releases/platform-tools) with `adb` on your PATH. The commands below use Bash.

1. Put the computer and TV on the same trusted network. On the TV, open **Settings → My Fire TV** (or **Device & Software**) **→ About → Network** and note the IP address.
2. Under **Developer Options**, enable **ADB Debugging**. If the menu is hidden, highlight the device name in **About**, press Select seven times and go back. See [Amazon’s ADB guide](https://developer.amazon.com/docs/fire-tv/connecting-adb-to-device.html).
3. Replace the example IP below. Accept the debugging prompt on the TV. The device must appear as `device` in the list. If it shows `unauthorized`, accept the prompt and reconnect.

```sh
export ANDROID_SERIAL=192.168.1.50:5555
adb connect "$ANDROID_SERIAL"
adb devices
```

### 2. Build and launch

In the same terminal, clone the repository with an account that has access. If you already have the source, run the last two commands from the project root.

```sh
git clone https://github.com/QPWang66/Afterimage.git
cd Afterimage
bash build.sh
bash install.sh
```

The installer updates `ca.qp.afterimage` and opens **QP-OS**. You should see the wallpaper and app dock. Press Down to see installed apps. Installation alone leaves the physical Home button assigned to Amazon.

The build uses Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` to your SDK directory. The script can install missing components using `sdkmanager` and, on macOS, obtain the command-line tools through Homebrew. It verifies the AndroidSVG and ZXing downloads. Keep `~/.android/afterimage-debug.jks` private and reuse it for updates. The output is a release build in `out/Afterimage.apk`, signed with that local key. `bash build.sh debug` writes `out/Afterimage-debug.apk`, which `bash install.sh debug` installs. Only the debug build lets `sync.py`, `art.py --sync`, `export.py` and `research.py` reach the app's files. Both builds share the key, so either one updates the other in place and keeps your settings. For byte-identical rebuilds, use the same commit, build mode, toolchain and signing key. A differently signed APK cannot update it in place.

## Use the Home button

On the tested Fire OS 8 TV, **Home on Fire** redirects a single Home press from another app to QP-OS. This optional third-party helper needs accessibility access and permission to write secure settings. Review the [helper documentation](https://github.com/toolicious/home-on-fire#readme) before granting access. Keep Amazon’s launcher enabled.

Download `home-on-fire.apk` from [Home on Fire releases](https://github.com/toolicious/home-on-fire/releases). In the terminal where you set `ANDROID_SERIAL`, run these commands from the download directory.

```sh
adb -s "$ANDROID_SERIAL" install -r home-on-fire.apk
adb -s "$ANDROID_SERIAL" shell pm grant io.github.toolicious.homeonfire android.permission.WRITE_SECURE_SETTINGS
adb -s "$ANDROID_SERIAL" shell am start -n io.github.toolicious.homeonfire/.MainActivity
```

1. In Home on Fire, turn on **Accessibility service**, select **Choose target app → QP-OS** and enable **Replace Home button**. **Launch on boot** is optional.
2. Open another app and press Home once to verify. Support and delay vary by Fire OS version.
3. To visit Amazon Home, move right past All apps and select **Fire TV Home**. To undo the shortcut, disable the helper’s Home replacement, launch on boot and accessibility service. See [setup and recovery](docs/fire-tv.md).

## Use Gallery over other apps

The optional [system screensaver](docs/fire-tv.md#system-screensaver) uses the same Gallery artwork and transitions when Fire OS starts a dream. Press a direction key to dismiss it and return to the previous app. On the QP-OS desktop, Gallery keeps its interactive controls. Installing the APK alone leaves the existing screensaver selected.

## Connect Cinema

1. Sign in to [TMDB API settings](https://www.themoviedb.org/settings/api) and request API access if needed. Copy the long **[API Read Access Token](https://developer.themoviedb.org/docs/authentication-application)**. The short API key and account password will not work.
2. On Home, press **Menu → Today → TMDB**. Enter the token alone, without a `Bearer` prefix, and choose **Save**. For hidden input on a computer with OpenSSL 3, use `python3 pair.py --serial "$ANDROID_SERIAL"` from the project root instead.
3. Check for **TMDB · Connected**. The TV verifies the token and protects it with Android Keystore. To remove it, open the same setting and choose **Remove**.
4. Choose **Menu → Display & Gallery → Wallpaper source → Cinema** for film stills. To browse Canadian listings, press Left at the first dock app, then Right to Cinema. Allow time for the first download.

Keep the token out of source files, terminal commands and screenshots. The optional [Mac batch importer](docs/library.md) prompts separately and can use the same token.

## Follow your teams

1. From Home, press **Menu → Today → My Teams**. From the Sports tab, Menu opens My Teams directly.
2. Choose **Add team → sport → league → team**. Use **Search** to narrow the list. A check mark confirms the selection. Repeat to follow up to 24 teams.
3. Press Back to return to My Teams. Select a team and choose **Make primary** or **Unfollow**. The star marks the primary team. Oklahoma City Thunder is the initial selection.
4. Enable **Hide scores** to avoid spoilers. Open a game and choose **Reveal score** to reveal that game only.
5. With both tabs visible, press Left from the first dock app, then Right twice to reach Sports. Press Up for past results or Down for upcoming games. Inside the list, Left and Right filter by league.

Leave **System & privacy → Advanced → Sports service** blank for direct updates. In **Menu → Today**, choose **Location** to switch between Toronto and Whitby, or **Visible sections** to restore a hidden tab. See [Today and sports coverage](docs/live.md) for provider limits.

Once you finish setup, you can disconnect ADB and turn off debugging. Daily use requires no computer.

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

Choose [Cinema, Art or NASA](docs/previews/collections.jpg) under **Settings → Display & Gallery**. Only the selected source updates. Cinema targets 24 new HD backdrops a day from TMDB’s now playing, popular and top rated lists. Art and NASA each target 12 new images daily. Once three downloads are available, wallpaper playback shuffles downloaded images only. Browse retains imports and bundled images. Offline playback uses cached files. The TV keeps up to 24 unsaved Cinema downloads and 12 each for Art and NASA. Related caches keep up to 12 unsaved posters (64 MiB) and 12 unsaved museum images (32 MiB), excluding personal imports. Daily refresh dates follow Toronto time. Gallery preferences let you change the batch size per source, switch to weekly or manual updates, or play saved images only. Press Menu on a wallpaper to hide it. The TV keeps favorites and personal imports when clearing downloaded wallpapers.

Auto Gallery starts after 30 or 60 seconds of inactivity, or can be disabled. The image interval is separate. QP-OS uses Android’s keep-screen-on flag while Gallery is visible. The TV’s global sleep settings stay unchanged.

![Full-screen wallpaper on Fire TV](docs/previews/viewer.jpg)

The APK includes twelve NASA photographs for offline use. Bring your own collection through the [library tools](docs/library.md) or [connect a personal TMDB account](docs/library.md#more-from-a-film-or-artist) for movie data.

## Implementation

- [LauncherFocus](src/LauncherFocus.java) handles directional boundaries and key repeats. [LauncherView](src/LauncherView.java) draws a window of 15 tiles. A worker prepares dock icons, visible rows and one extra row. [FocusMotion](src/FocusMotion.java) redirects the highlight from its last drawn position.
- [SceneView](src/SceneView.java) keeps page selection and Back history. [Pictures](src/Pictures.java) decodes to display size on a worker. It caches two full images and up to 6 MiB of thumbnails. The gallery preloads its next pick without recording a view.
- [Frost](src/Frost.java) builds the blur and reading overlays from a 96 × 54 sample when the wallpaper changes. [GlassPanel](src/GlassPanel.java) adjusts its tint to the right side of the image. [Design notes](DESIGN.md) cover type, spacing and focus.
- [Today](src/Dashboard.java) coordinates independent cinema, sports and weather updates. Credentials for the optional [sports service](server/README.md) stay on that service. A personal TMDB connection uses Android Keystore.
- **System & privacy** includes reduced motion, clock format, and an on-device settings backup. Open **Storage & backup** to check Cinema, Art and NASA wallpaper sizes, Cinema previews and free space on the TV. The backup excludes credentials, viewing history and photos. Research logging is off by default.

### Overnight on Fire TV

On the earlier build, across [7 hours and 16 minutes of sampling](docs/validation.md#overnight-sampling), all 89 observations showed the same foreground process. Median memory use was 120.3 MiB PSS. The highest sample was 146.2 MiB.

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
