#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
serial=$(python3 device.py)
# adb's default incremental install skips dexopt and leaves the app interpreted.
# Sideloads get no cloud profile, so compile now instead of after days of idle dexopt.
# Measured on the Fire TV: cold start ~850 -> ~390 ms, first Today P90 ~100 -> ~35 ms.
adb -s "$serial" install -r --no-incremental "out/Afterimage${1:+-$1}.apk"
adb -s "$serial" shell cmd package compile -m speed ca.qp.afterimage >/dev/null
adb -s "$serial" shell am start -W -n ca.qp.afterimage/.Home
