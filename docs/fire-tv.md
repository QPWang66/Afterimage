# Fire TV setup

## Use QP-OS as your Home screen

On the tested Fire OS 8 television, Amazon's launcher owns the Android Home role. Home on Fire redirects a single Home press to QP-OS. Keep the Amazon launcher enabled so you can restore the original behavior.

1. Follow the [installation guide](../README.md#install) to build and launch QP-OS. Enable ADB debugging on the TV, connect to its address, and approve the connection on-screen.
2. Download the helper APK from the [Home on Fire releases](https://github.com/toolicious/home-on-fire/releases). With the intended TV selected in ADB, run the following commands from the download directory.

   ```sh
   adb -s "$ANDROID_SERIAL" install -r home-on-fire.apk
   adb -s "$ANDROID_SERIAL" shell pm grant io.github.toolicious.homeonfire android.permission.WRITE_SECURE_SETTINGS
   adb -s "$ANDROID_SERIAL" shell am start -n io.github.toolicious.homeonfire/.MainActivity
   ```

3. Enable the helper's accessibility service, choose **QP-OS** as the target, and enable Home replacement. Enable launch on boot if you also want the launcher to appear after a restart. Compatibility varies by firmware.
4. Open another app, press Home once, and check that QP-OS appears. You can verify the foreground activity with the command below. Look for `ca.qp.afterimage/.Home`.

   ```sh
   adb -s "$ANDROID_SERIAL" shell dumpsys activity activities | grep mResumedActivity
   ```

For a temporary visit, choose **Settings → Fire TV Home** or press Right at All apps and choose **Fire TV Home** in quick settings. With Home on Fire, you can also hold Home or press it twice within a second if those shortcuts are enabled. From Amazon Home, press Back or Select on the highlighted Home icon to return to QP-OS.

To restore Amazon Home permanently, open Home on Fire and disable its accessibility service and launch-on-boot option. Press Home again to verify. For firmware-specific behavior and the remote shortcut to Amazon Home, see the [helper setup guide](https://github.com/toolicious/home-on-fire#readme).

## Storage and cleanup

**Apps → Quick Boost** releases cached launcher artwork. On Android 8–13 it also asks Android to reclaim eligible video processes unless audio is playing. The OS decides which processes to keep. The RAM change shown after 1.5 seconds includes other system activity. Relaunching a reclaimed app can take longer.

**Menu → System & privacy** shows available internal storage. For an individual app, choose **Settings → Apps → Manage installed apps**, select the app in Fire TV settings and use **Clear cache**. Clearing data also removes settings and sign-in state.

During an APK update, Fire OS may briefly restore the previous app. Updating the art catalog does not require reinstalling the launcher.

## System screensaver

Afterimage Gallery is an optional Android dream. The AFTDEC012E accepted it on Fire OS 8. Support varies by firmware. It reads the local collection, selection, hidden images, favorites filter, interval, reduced motion and night preferences. It does not launch Home or monitor other apps. When the chosen source is empty, bundled NASA photos are available offline. If the favorites filter has no playable images, the dream exits.

On TVs with a screensaver picker, choose **Afterimage Gallery**. Otherwise, with ADB connected to the intended TV, check that the service is installed and record the original component before changing it.

```sh
adb -s "$ANDROID_SERIAL" shell cmd package query-services --brief -a android.service.dreams.DreamService
adb -s "$ANDROID_SERIAL" shell settings get secure screensaver_enabled
adb -s "$ANDROID_SERIAL" shell settings get secure screensaver_components
```

If the list includes `ca.qp.afterimage/.GalleryDream` and the screensaver is already enabled (`1`), save the previous value and select the new service. This leaves the default component and sleep timers alone.

```sh
adb -s "$ANDROID_SERIAL" shell settings put secure screensaver_components ca.qp.afterimage/.GalleryDream
adb -s "$ANDROID_SERIAL" shell settings get secure screensaver_components
```

On the test TV, Gallery appeared over an idle VLC folder. A direction key returned to that folder. Active video continued past the temporary 15-second timeout. After pausing, Gallery appeared and VLC closed its player, so dismissal returned to the folder. MUBI kept the screen awake on its welcome page. The previous app controls whether it preserves a paused player.

Pause a video in an app that allows the system screensaver, wait for the system idle timeout, then press a direction key. Confirm the app is visible again. Check uninterrupted playback separately. Apps that keep the display awake or draw their own idle screen can prevent the system dream. Fire OS may reject or reset the selection. The desktop Gallery timer only applies inside QP-OS.

Before uninstalling, restore the original value. Replace `ORIGINAL_COMPONENT` with the recorded component.

```sh
adb -s "$ANDROID_SERIAL" shell settings put secure screensaver_components ORIGINAL_COMPONENT
```

If the original value was `null`, run only this command instead.

```sh
adb -s "$ANDROID_SERIAL" shell settings delete secure screensaver_components
```
