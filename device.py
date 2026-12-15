"""Resolve a single authorized Android TV for the Mac-side utilities."""

import os
import subprocess

PACKAGE = "ca.qp.afterimage"


def selected_device(serial=None):
    serial = serial or os.environ.get("ANDROID_SERIAL")
    if not serial:
        result = subprocess.run(["adb", "get-serialno"], capture_output=True, text=True)
        if result.returncode or result.stdout.strip() in ("", "unknown"):
            raise SystemExit("Connect one TV or select it with ANDROID_SERIAL.")
        serial = result.stdout.strip()
    result = subprocess.run(
        ["adb", "-s", serial, "shell", "getprop", "ro.build.characteristics"],
        capture_output=True,
        text=True,
    )
    if result.returncode or "tv" not in result.stdout.lower():
        # Some Fire TV builds advertise other product characteristics.
        result = subprocess.run(
            [
                "adb",
                "-s",
                serial,
                "shell",
                "pm",
                "has-feature",
                "android.software.leanback",
            ],
            capture_output=True,
            text=True,
        )
        if result.stdout.strip() != "true":
            raise SystemExit("The selected device does not report Android TV support.")
    return serial


if __name__ == "__main__":
    print(selected_device())
