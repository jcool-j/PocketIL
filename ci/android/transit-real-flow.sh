#!/usr/bin/env bash
# The optional transit feature, end to end, on an ephemeral CI emulator with
# today's real ministry feed and the real walking graph. The app no longer
# downloads or builds anything: the helper Android tool builds the pack on this
# same emulator, PocketIL imports the file it wrote, plans a real route that
# changes line, follows it with simulated movement, and the whole thing repeats
# with a pack the computer tool built on the runner. Only screenshots and logs
# leave the run: the ministry feed and every built pack stay on the disposable
# emulator or in a scratch directory that is deleted.
set -euo pipefail
app_apk=${1:?app APK}; test_apk=${2:?instrumentation APK}
tool_apk=${3:?tool APK}; tool_test_apk=${4:?tool instrumentation APK}
desktop_jar=${5:?computer tool jar}; feed_zip=${6:?ministry feed}; foot_zip=${7:?walking graph}
out=${8:?evidence directory}
# "real" when the feed is today's ministry file, "synthetic" when the ministry host
# refused this runner and the chain runs on the invented feed instead. It is said
# out loud in the log and in the evidence, because the two prove different things.
label=${9:-real}
pkg=io.github.jcool_j.pocketil
tool=io.github.jcool_j.pocketil.transittool
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
tool_runner=$tool.test/androidx.test.runner.AndroidJUnitRunner
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
[[ ${#targets[@]} == 1 && ${targets[0]} =~ ^(emulator-[0-9]+)\ device$ ]]
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
# Packs are built and used here, never kept: the scratch directory goes with the run.
scratch=$(mktemp -d)
exec > >(tee "$out/transit-real-flow.txt") 2>&1
echo "feed: $label"
collect() {
    rc=$?
    trap - EXIT
    timeout 20 adb logcat -d -b crash -v brief > "$out/crash-log.txt" 2>&1 || true
    timeout 20 adb logcat -d -s PackWork:* PackBuild:* TransitPackInstaller:* AndroidRuntime:E \
        > "$out/transit-logcat.txt" 2>&1 || true
    if (( rc != 0 )); then timeout 15 adb exec-out screencap -p > "$out/failure.png" || true; fi
    rm -rf "$scratch"
    # Nothing but text and pictures may leave the run.
    find "$out" -name '*.zip' -delete || true
    exit "$rc"
}
trap collect EXIT
adb install "$app_apk" | grep -Fx Success
adb install -t "$test_apk" | grep -Fx Success
adb install "$tool_apk" | grep -Fx Success
adb install -t "$tool_test_apk" | grep -Fx Success
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION || true
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION || true
# A small screen close to the phone this is meant for.
adb shell wm size 720x1280
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
run() {
    local class=$1 name=$2 extra=${3:-} rc=0
    set +e
    # shellcheck disable=SC2086
    timeout 2700 adb shell am instrument -w -e class "$class" $extra "$runner" > "$out/$name.txt" 2>&1
    rc=$?
    set -e
    cat "$out/$name.txt"
    if ! grep -qE '^OK \(1 test\)' "$out/$name.txt"; then
        echo "$class did not pass (adb exit $rc)"
        return 1
    fi
}

# ---- 1. The Android tool builds the pack on this emulator ------------------
# This emulator cannot reach the ministry host, so the runner's copy of the feed
# and of the walking graph go into the tool's own work directory first; the tool
# then skips those two downloads and does the build, exactly as it does for a
# user who has them cached.
# The app's own private directory is the one place another user may write into on
# a modern Android: the external one is owned by the app, so a directory created
# from the shell there cannot be written to by the app itself.
seed() {
    local pkg=$1 name=$2 file=$3
    adb shell run-as "$pkg" mkdir -p files/seed
    adb exec-in run-as "$pkg" sh -c "cat > files/seed/$name" < "$file"
    adb shell run-as "$pkg" ls -l "files/seed/$name"
}
seed "$tool" foot.zip "$foot_zip"
seed "$tool" feed.zip "$feed_zip"
tool_rc=0
set +e
timeout 2700 adb shell am instrument -w -e class "$tool.PackBuildTest" "$tool_runner" > "$out/tool-build.txt" 2>&1
tool_rc=$?
set -e
cat "$out/tool-build.txt"
if ! grep -qE '^OK \(1 test\)' "$out/tool-build.txt"; then
    echo "the Android tool did not build a pack on the emulator (adb exit $tool_rc)"
    exit 1
fi
adb pull "/sdcard/Android/data/$tool/files/pack.zip" "$scratch/pack-android.zip"
ls -l "$scratch/pack-android.zip"

# ---- 2. PocketIL imports it, routes, exports and imports again -------------
install_pack() {
    local from=$1 label=$2
    seed "$pkg" pack.zip "$from"
    adb shell am force-stop "$pkg"
    run "$pkg.transit.TransitRealFlowTest" "real-flow-$label"
}
install_pack "$scratch/pack-android.zip" android
run "$pkg.transit.TransitLiveGuidanceTest" live-guidance

# ---- 3. The computer tool builds a second pack on the runner ---------------
# Same real data, different producer, so the app's import path is proved against
# both tools and not against one of them.
java -Djava.awt.headless=true -jar "$desktop_jar" --cli "$scratch/desktop" \
    --feed "$feed_zip" --foot "$foot_zip" \
    > "$out/desktop-build.txt" 2>&1 || { cat "$out/desktop-build.txt"; exit 1; }
cat "$out/desktop-build.txt"
# The tool now writes the single file PocketIL imports itself.
desktop_zip=$(find "$scratch/desktop" -maxdepth 3 -name 'pocketil-transit-pack.zip' | head -1)
if [[ -z "$desktop_zip" ]]; then
    # Older builds only produced the folder: pack it the same way, entries at the root.
    pack_dir=$(find "$scratch/desktop" -maxdepth 3 -name timetable.sqlite -printf '%h\n' | head -1)
    [[ -n "$pack_dir" ]]
    desktop_zip="$scratch/pack-desktop.zip"
    (cd "$pack_dir" && zip -qr "$desktop_zip" .)
fi
ls -l "$desktop_zip"
install_pack "$desktop_zip" desktop

adb pull "/sdcard/Android/data/$pkg/files" "$out/device-files" || true
rm -rf "$scratch"
echo "transit $label flow passed"
