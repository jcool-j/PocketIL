#!/usr/bin/env bash
# The optional transit feature, end to end, on an ephemeral CI emulator with
# today's real ministry feed and the real walking graph. The app no longer
# downloads or builds anything: the helper Android tool builds the pack on this
# same emulator, PocketIL imports the file it wrote, plans a real route that
# changes line, follows it with simulated movement, and the whole thing repeats
# with a pack the computer tool built on the runner. Only stage outcomes
# leave the run: the ministry feed and every built pack stay on the disposable
# emulator or in a scratch directory that is deleted.
set -euo pipefail
app_apk=${1:?app APK}; test_apk=${2:?instrumentation APK}
tool_apk=${3:?tool APK}; tool_test_apk=${4:?tool instrumentation APK}
desktop_jar=${5:?computer tool jar}; feed_zip=${6:?ministry feed}; foot_zip=${7:?walking graph}
# "real" when the feed is today's ministry file, "synthetic" when the ministry host
# refused this runner and the chain runs on the invented feed instead. It is said
# out loud in the log, because the two prove different things.
label=${8:?feed type}
pkg=io.github.jcool_j.pocketil
tool=io.github.jcool_j.pocketil.transittool
runner=$pkg.test/androidx.test.runner.AndroidJUnitRunner
tool_runner=$tool.test/androidx.test.runner.AndroidJUnitRunner
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
[[ ${#targets[@]} == 1 && ${targets[0]} =~ ^(emulator-[0-9]+)\ device$ ]]
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
# Packs are built and used here, never kept: the scratch directory goes with the run.
scratch=$(mktemp -d)
# Never copy test output, screenshots, app files or raw data to CI logs or artifacts.
out=$scratch

echo "feed: $label"
collect() {
    rc=$?
    trap - EXIT
    rm -rf "$scratch"
    exit "$rc"
}
trap collect EXIT
adb install "$app_apk" | grep -Fx Success
adb install -t "$test_apk" | grep -Fx Success
adb install "$tool_apk" | grep -Fx Success
adb install -t "$tool_test_apk" | grep -Fx Success
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION || true
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION || true
adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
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
    echo "Checking $name"
    if (( rc != 0 )) || ! grep -qE '^OK \([1-9][0-9]* tests?\)' "$out/$name.txt"; then
        grep -oE '(Transit[A-Za-z]+Test.kt:[0-9]+|TransferJourney.kt:[0-9]+|Timed out at [a-z ]+|[a-zA-Z]+(Exception|Error))' "$out/$name.txt" | head -10 || true
        echo "$class did not pass (adb exit $rc)"
        return 1
    fi
    echo "$name passed"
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
    # exec-in can return before a small fixture is even opened. Shell v2
    # without a PTY waits for dd to close the file and reports its exit code.
    local staged="files/seed/$name.part" expected actual
    expected=$(sha256sum "$file" | cut -d' ' -f1)
    adb shell -T run-as "$pkg" dd "of=$staged" bs=65536 < "$file" >/dev/null
    actual=$(adb shell run-as "$pkg" sha256sum "$staged" | cut -d' ' -f1)
    [[ "$expected" == "$actual" ]] || { echo "incomplete private transfer: $name"; return 1; }
    adb shell run-as "$pkg" mv "$staged" "files/seed/$name"
    echo "Verified private transfer of $name"
}
seed "$tool" foot.zip "$foot_zip"
seed "$tool" feed.zip "$feed_zip"
tool_rc=0
set +e
timeout 2700 adb shell am instrument -w -e class "$tool.PackBuildTest" "$tool_runner" > "$out/tool-build.txt" 2>&1
tool_rc=$?
set -e
if (( tool_rc != 0 )) || ! grep -qE '^OK \(1 test\)' "$out/tool-build.txt"; then
    grep -oE '([A-Za-z]+.java:[0-9]+|[a-zA-Z]+(Exception|Error))' "$out/tool-build.txt" | head -10 || true
    echo "the Android tool did not build a pack on the emulator (adb exit $tool_rc)"
    exit 1
fi
grep -oE 'TOOL full plus update: [0-9]+s total, peak heap [0-9]+MB' "$out/tool-build.txt" || true
echo "Android helper passed"
adb pull "/sdcard/Android/data/$tool/files/pack.zip" "$scratch/pack-android.zip"
adb pull "/sdcard/Android/data/$tool/files/schedule.zip" "$scratch/schedule-android.zip"
ls -l "$scratch/pack-android.zip" "$scratch/schedule-android.zip"

# ---- 2. PocketIL imports it, routes, exports and imports again -------------
install_pack() {
    local from=$1 label=$2
    seed "$pkg" pack.zip "$from"
    seed "$pkg" schedule.zip "$3"
    adb shell am force-stop "$pkg"
    local extra="-e schedule yes"
    if [[ "$label" == desktop ]]; then extra="$extra -e replacement yes"; fi
    run "$pkg.transit.TransitRealFlowTest" "real-flow-$label" "$extra"
}
install_pack "$scratch/pack-android.zip" android "$scratch/schedule-android.zip"
run "$pkg.transit.TransitLiveGuidanceTest" live-guidance

# ---- 3. The computer tool builds a second pack on the runner ---------------
# Same real data, different producer, so the app's import path is proved against
# both tools and not against one of them.
java -Djava.awt.headless=true -jar "$desktop_jar" --cli "$scratch/desktop" \
    --feed "$feed_zip" --foot "$foot_zip" \
    > "$out/desktop-build.txt" 2>&1 || { echo "Desktop CLI failed"; exit 1; }
# Import exactly the CLI export. Repacking the folder would conceal export bugs.
desktop_zip="$scratch/desktop/pocketil-transit-pack.zip"
test -s "$desktop_zip"
java -Djava.awt.headless=true -jar "$desktop_jar" --cli "$scratch/desktop" \
    --feed "$feed_zip" --base "$desktop_zip" \
    > "$out/desktop-delta.txt" 2>&1 || { echo "Schedule CLI failed"; exit 1; }
install_pack "$desktop_zip" desktop "$scratch/desktop/pocketil-transit-schedule.zip"
run "$pkg.transit.TransitLiveGuidanceTest" live-guidance-desktop
# This disposable emulator can deliver a competing GPS fix from its default
# location while opening the place card. Match TransferJourney's fixed origin.
adb emu geo fix 34.7795 32.0735 | grep -q '^OK'
run "$pkg.transit.TransitEntryPointTest" place-start-background
echo "transit $label flow passed"
