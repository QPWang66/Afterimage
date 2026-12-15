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
