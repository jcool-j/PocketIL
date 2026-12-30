#!/usr/bin/env bash
# Builds the standalone on-device GTFS benchmark APK.
# No Gradle: aapt2 + javac + d8 + apksigner, so it builds with nothing but the Android SDK and a JDK.
#
#   ANDROID_SDK_ROOT=$HOME/android-sdk JAVA_HOME=/path/to/jdk17 ./build.sh
#
# Output: build/PocketIL-TransitTest.apk  (package io.github.jcool_j.pocketil.gtfstest)
set -euo pipefail

: "${ANDROID_SDK_ROOT:?set ANDROID_SDK_ROOT}"
: "${JAVA_HOME:?set JAVA_HOME}"
BT="${ANDROID_SDK_ROOT}/build-tools/35.0.0"
JAR="${ANDROID_SDK_ROOT}/platforms/android-35/android.jar"
KS="${DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}"

cd "$(dirname "$0")"
rm -rf build
mkdir -p build/classes build/dex

"${BT}/aapt2" link -o build/base.apk -I "$JAR" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 3 --version-name "1.2"

find . -maxdepth 1 -name '*.java' > build/sources.txt
"${JAVA_HOME}/bin/javac" -encoding UTF-8 -source 11 -target 11 \
  -classpath "$JAR" -d build/classes @build/sources.txt

find build/classes -name '*.class' > build/classes.txt
"${BT}/d8" --lib "$JAR" --min-api 26 --output build/dex @build/classes.txt

python3 - <<'PY'
import shutil, zipfile
shutil.copy('build/base.apk', 'build/unsigned.apk')
with zipfile.ZipFile('build/unsigned.apk', 'a', zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex', 'classes.dex')
PY

"${BT}/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"${BT}/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out build/PocketIL-TransitTest.apk build/aligned.apk
"${BT}/apksigner" verify build/PocketIL-TransitTest.apk
echo "built: $(pwd)/build/PocketIL-TransitTest.apk"
