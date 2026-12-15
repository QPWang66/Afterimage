#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
serial=$(python3 device.py)
adb -s "$serial" install -r "out/Afterimage${1:+-$1}.apk"
# Sideloaded apps get no cloud profile: compile now, not after days of idle dexopt.
# Measured on the Fire TV: cold start 720 -> ~395 ms, first Today P90 101 -> ~35 ms.
adb -s "$serial" shell cmd package compile -m speed ca.qp.afterimage >/dev/null
adb -s "$serial" shell am start -W -n ca.qp.afterimage/.Home
