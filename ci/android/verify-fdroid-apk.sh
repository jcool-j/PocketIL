#!/usr/bin/env bash
set -euo pipefail
apk_dir=${1:-app/build/outputs/apk/fdroid/release}
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK path}"
aapt="$ANDROID_HOME/build-tools/35.0.0/aapt"
apksigner="$ANDROID_HOME/build-tools/35.0.0/apksigner"
mapfile -t apks < <(find "$apk_dir" -maxdepth 1 -type f -name '*.apk' -print)
[[ ${#apks[@]} -eq 1 ]] || { echo 'Expected one F-Droid release APK'; exit 1; }
apk=${apks[0]}
badging=$("$aapt" dump badging "$apk")
permissions=$("$aapt" dump permissions "$apk")
manifest=$("$aapt" dump xmltree "$apk" AndroidManifest.xml)
grep -q "package: name='io.github.jcool_j.pocketil'" <<< "$badging"
grep -q "uses-permission: name='android.permission.INTERNET'" <<< "$permissions"
if grep -Eq 'REQUEST_INSTALL_PACKAGES|androidx.core.content.FileProvider|io\.github\.jcool_j\.pocketil\.updates' <<< "$manifest"; then
  echo 'GitHub APK installer components found in the F-Droid build'; exit 1
fi
if "$apksigner" verify "$apk"; then
  echo 'F-Droid reference build must be unsigned'; exit 1
fi
unzip -tq "$apk"
printf 'Verified one unsigned F-Droid APK: %s\n' "$apk"
