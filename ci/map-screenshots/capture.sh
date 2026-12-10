#!/usr/bin/env bash
set -euo pipefail
pkg=io.github.jcool_j.pocketil
qa="$PWD/ci/map-screenshots"
out="$PWD/map-qa-out"
fixture_db="${MAP_QA_SOURCE:-$PWD}/app/src/test/resources/israel_directory_fixture.db"
mkdir -p "$out"
scene=bootstrap
cleanup() {
    local status=$?
    trap - EXIT
    timeout 20 adb logcat -d -v threadtime > "$out/logcat.txt" || true
    timeout 20 adb shell dumpsys window > "$out/windows.txt" || true
    if (( status != 0 )); then
        timeout 20 adb exec-out screencap -p > "$out/failure-${scene}.png" || true
        [[ -s "$out/failure-${scene}.png" ]] || rm -f "$out/failure-${scene}.png"
    fi
    exit "$status"
}
trap cleanup EXIT

adb shell getprop > "$out/guest-properties.txt"
adb shell dumpsys SurfaceFlinger > "$out/surfaceflinger.txt"
[[ "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" == x86_64 ]]
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell wm size 1080x2400
adb shell wm density 440
adb shell cmd uimode night no
# Offline applies to the guest only; the host can still upload artifacts.
adb shell svc wifi disable
adb shell svc data disable
adb install -t "$RUNNER_TEMP/pocketil-map-qa-build/app/build/outputs/apk/debug/app-debug.apk"
adb shell "run-as $pkg mkdir -p files"
adb shell -T "run-as $pkg sh -c 'cat > files/israel_map.pmtiles'" < "$RUNNER_TEMP/israel_map.pmtiles"
adb shell -T "run-as $pkg sh -c 'cat > files/israel_directory.db'" < "$fixture_db"
adb shell "run-as $pkg ls -l files" > "$out/seeded-files.txt"
for file in israel_map.pmtiles israel_directory.db; do
    case $file in
        israel_map.pmtiles) local_file="$RUNNER_TEMP/israel_map.pmtiles" ;;
        israel_directory.db) local_file="$fixture_db" ;;
    esac
    adb exec-out "run-as $pkg cat files/$file" | cmp "$local_file" -
done
adb logcat -c

for scene in overview street; do
    timeout 25 adb shell am start -W -S -n "$pkg/.MainActivity" \
        --es pocketil_ci_scene "$scene" | tee "$out/start-${scene}.txt"
    grep -q '^Status: ok' "$out/start-${scene}.txt"
    # A frame _and_ the visible PMTiles sentinel are required; a style-loaded
    # callback or an Activity launch is not evidence that a tile was rendered.
    frame_log="$out/frame-${scene}.txt"
    deadline=$((SECONDS + 65))
    ready=false
    while (( SECONDS < deadline )); do
        timeout 7 adb logcat -d -v brief -s PocketILMapQA:I AndroidRuntime:E > "$frame_log"
        if grep -Fq "MAP_FRAME_READY scene=$scene" "$frame_log"; then
            ready=true
            break
        fi
        if grep -Eq "MAP_FAILED scene=$scene|Process: io.github.jcool_j.pocketil," "$frame_log"; then
            break
        fi
        sleep 1
    done
    if [[ $ready != true ]]; then
        cat "$frame_log"
        echo "No qualifying MapLibre frame for $scene" >&2
        exit 1
    fi
    # The callback is on the app side, not a compositor presentation fence.
    # Retry screencap briefly while the frame reaches SurfaceFlinger.
    valid=false
    for (( attempt=1; attempt<=5; attempt++ )); do
        timeout 15 adb exec-out screencap -p > "$out/candidate-${scene}.png"
        if "$RUNNER_TEMP/map-qa-python/bin/python" "$qa/verify_png.py" "$out/candidate-${scene}.png" "$scene"; then
            mv "$out/candidate-${scene}.png" "$out/map-${scene}.png"
            valid=true
            break
        fi
        sleep 1
    done
    [[ $valid == true ]]
done
