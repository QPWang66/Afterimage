#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
mkdir -p out/tests
jar=out/tests/json-20240303.jar
if [[ ! -f "$jar" ]]; then
  curl -fsSL https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$jar.tmp"
  echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $jar.tmp" | shasum -a 256 -c -
  mv "$jar.tmp" "$jar"
fi
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $jar" | shasum -a 256 -c -
bash build.sh deps
rm -rf out/tests/ca
javac --release 8 -cp "$sdk/platforms/android-35/android.jar:out/*" -d out/tests src/*.java
javac --release 8 -cp "out/tests:$jar" -d out/tests tests/*.java tests/android/*.java
for file in tests/*.java tests/android/*.java; do
  name=$(basename "$file" .java)
  java -ea -cp "out/tests:$jar" "ca.qp.afterimage.$name"
  echo "$name passed"
done
