#!/usr/bin/env bash
# The optional transit flow on an ephemeral CI emulator, with the real ministry
# feed and the real walking graph: the download row is tapped in the real app,
# the pack is built and installed, a real route is planned, then the pack is
# exported, deleted and imported back. Only screenshots and logs leave the run:
# the ministry feed and the built pack stay on the disposable emulator.
set -euo pipefail
app_apk=${1:?app APK}; test_apk=${2:?instrumentation APK}; out=${3:?evidence directory}
pkg=io.github.jcool_j.pocketil
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
[[ ${#targets[@]} == 1 && ${targets[0]} =~ ^(emulator-[0-9]+)\ device$ ]]
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
exec > >(tee "$out/transit-real-flow.txt") 2>&1
collect() {
    rc=$?
    trap - EXIT
    timeout 20 adb logcat -d -b crash -v brief > "$out/crash-log.txt" 2>&1 || true
    timeout 20 adb logcat -d -s TransitPackInstaller:* TransitPackBuilder:* AndroidRuntime:E > "$out/transit-logcat.txt" 2>&1 || true
    if (( rc != 0 )); then timeout 15 adb exec-out screencap -p > "$out/failure.png" || true; fi
    # Nothing but text and pictures may leave the run.
    find "$out" -name '*.zip' -delete || true
    exit "$rc"
}
trap collect EXIT
adb install "$app_apk" | grep -Fx Success
adb install -t "$test_apk" | grep -Fx Success
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION || true
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION || true
# A small screen close to the phone this is meant for.
adb shell wm size 720x1280
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
run() {
    local class=$1 name=$2 rc=0
    set +e
    timeout 2700 adb shell am instrument -w -e class "$pkg.transit.$class" "$runner" > "$out/$name.txt" 2>&1
    rc=$?
    set -e
    cat "$out/$name.txt"
    if ! grep -qE '^OK \(1 test\)' "$out/$name.txt"; then
        echo "$class did not pass (adb exit $rc)"
        return 1
    fi
}
# Seed the ministry feed into the app's cache when this emulator cannot reach
# the ministry host itself: the runner's network does reach it, and the build,
# seal, install and routing this run is about must not depend on that host
# answering a cloud IP. The download path still runs first, for real.
seed_feed() {
    local cache=files/transit-store/cache
    echo 'the emulator could not reach the ministry host; seeding the feed from the runner'
    curl --fail --silent --show-error --location --retry 4 --retry-delay 5 --max-time 600 \
        -o "$out/feed.zip" 'https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip'
    ls -l "$out/feed.zip"
    adb shell run-as "$pkg" mkdir -p "$cache"
    # The app's directory is private: stream the file in through run-as.
    adb exec-in run-as "$pkg" sh -c "'cat > $cache/feed.zip'" < "$out/feed.zip"
    adb shell run-as "$pkg" ls -l "$cache"
    rm -f "$out/feed.zip"
}
# Tap the real row first, so the run costs one real download and one build.
if ! run TransitDownloadButtonTest download-button; then
    if grep -q 'מוריד את נתוני משרד התחבורה' "$out/download-button.txt" &&
        grep -q 'failed to connect\|the download failed 3 times' "$out/download-button.txt"; then
        seed_feed
        adb shell am force-stop "$pkg"
        run TransitDownloadButtonTest download-button
    else
        exit 1
    fi
fi
run TransitRealFlowTest real-flow
# His phone is in the state this covers: a finished build from an older version
# in the staging directory, nothing installed yet.
run TransitResumeTest resume
run TransitLiveGuidanceTest live-guidance
adb pull "/sdcard/Android/data/$pkg/files" "$out/device-files" || true
find "$out" -name '*.zip' -delete || true
echo 'transit real-data flow passed'
