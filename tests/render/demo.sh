#!/bin/bash
# Record the native Canvas layers with a simulated remote and offline fixtures.
set -euo pipefail
cd "$(dirname "$0")/../.."
command -v ffmpeg >/dev/null
mkdir -p out
tmp=$(mktemp -d)
trap 'if [[ -n "${encoder:-}" ]]; then kill "$encoder" 2>/dev/null || true; fi; rm -rf "$tmp"' EXIT
export QP_VIDEO_PIPE="$tmp/frames"
mkfifo "$QP_VIDEO_PIPE"
ffmpeg -v error -f rawvideo -pix_fmt bgra -s 1920x1080 -framerate 30 -i "$QP_VIDEO_PIPE" \
  -an -c:v libx264 -threads 4 -preset fast -crf 17 -pix_fmt yuv420p -movflags +faststart \
  -metadata title="QP-OS | Native preview with sample listings" "$tmp/preview.mp4" &
encoder=$!
bash tests/render/run.sh
wait "$encoder"
encoder=
mv "$tmp/preview.mp4" out/Afterimage.mp4
