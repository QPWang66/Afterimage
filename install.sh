#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
serial=$(python3 device.py)
adb -s "$serial" install -r "out/Afterimage${1:+-$1}.apk"
adb -s "$serial" shell am start -W -n ca.qp.afterimage/.Home
