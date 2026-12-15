#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$PWD/out/render"
# Start clean: a deleted src class or an old dependency version must not linger.
rm -rf "$d/classes" "$d/deps"
mkdir -p "$d/classes"
mvn -q -f tests/render/pom.xml dependency:copy-dependencies -DoutputDirectory="$d/deps"
for archive in "$d"/deps/*.aar; do unzip -p "$archive" classes.jar > "$archive.jar"; done
jar=android-all-15-robolectric-12650502.jar
if [[ ! -s "$d/$jar" ]]; then
  curl -fsSL "https://repo.maven.apache.org/maven2/org/robolectric/android-all/15-robolectric-12650502/$jar" -o "$d/$jar"
fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
javac --release 8 -cp "$sdk/platforms/android-35/android.jar:out/*:$d/deps/*" -d "$d/classes" src/*.java tests/render/*.java
jar cf "$d/assets.jar" assets
java --add-opens=java.base/java.io=ALL-UNNAMED -ea -Dmovie="${QP_VIDEO_PIPE:-}" -Drobolectric.offline=true -Drobolectric.dependency.dir="$d" -Drobolectric.usePreinstrumentedJars=false -Dpreview.dir="$d" -cp "$d/classes:$d/$jar:out/*:$d/deps/*" org.junit.runner.JUnitCore ca.qp.afterimage.RenderTest
