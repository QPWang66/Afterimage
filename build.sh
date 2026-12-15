#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
bt="$sdk/build-tools/35.0.0"
jar="$sdk/platforms/android-35/android.jar"
if [[ ! -f "$jar" || ! -x "$bt/d8" ]]; then
 if ! command -v sdkmanager >/dev/null; then
  if [[ -x "$sdk/cmdline-tools/latest/bin/sdkmanager" ]]; then
    export PATH="$sdk/cmdline-tools/latest/bin:$PATH"
  else
    brew install --cask android-commandlinetools
  fi
 fi
 mkdir -p "$sdk"
 sdkmanager --sdk_root="$sdk" 'platforms;android-35' 'build-tools;35.0.0'
fi
mkdir -p out
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Verify in the temp dir before caching, so a captive-portal page never lands in out/.
fetch() {
  if [[ ! -f "$3" ]]; then
    curl -fsSL "$1" -o "$tmp/dep.jar"
    echo "$2  $tmp/dep.jar" | shasum -a 256 -c -
    mv "$tmp/dep.jar" "$3"
  fi
  echo "$2  $3" | shasum -a 256 -c -
}
svg=out/androidsvg-1.4.jar
fetch https://repo.maven.apache.org/maven2/com/caverock/androidsvg/1.4/androidsvg-1.4.jar 729c67ef475f19f112d01e4fc8e55b1f23841912f8e5090db27992801a04f79d "$svg"
qr=out/zxing-core-3.5.3.jar
fetch https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 "$qr"
[[ "${1:-}" == deps ]] && exit 0
mkdir "$tmp/classes"
"$bt/aapt2" compile --dir res -o "$tmp/res.zip"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml -A assets -o "$tmp/raw.apk" "$tmp/res.zip"
javac -encoding UTF-8 --release 8 -classpath "$jar:$svg:$qr" -d "$tmp/classes" src/*.java
"$bt/d8" --lib "$jar" --min-api 26 --output "$tmp" "$svg" "$qr" "$tmp"/classes/ca/qp/afterimage/*.class
(cd "$tmp" && zip -q -0 raw.apk classes*.dex)
"$bt/zipalign" -f 4 "$tmp/raw.apk" "$tmp/aligned.apk"
key="$HOME/.android/afterimage-debug.jks"
if [[ ! -f "$key" ]]; then
 mkdir -p "$HOME/.android"
 (umask 077; keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias afterimage -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Afterimage Local")
fi
"$bt/apksigner" sign --ks "$key" --ks-pass pass:android --out out/Afterimage.apk "$tmp/aligned.apk"
"$bt/apksigner" verify --verbose out/Afterimage.apk
