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

# Search scene: one fixture query against the seeded directory; the app must
# list results and pin them on the map after the camera settles.
scene=search
adb shell am force-stop "$pkg"
adb logcat -c
timeout 25 adb shell am start -W -S -n "$pkg/.MainActivity" \
    --es pocketil_ci_scene "$scene" | tee "$out/start-search.txt"
grep -q '^Status: ok' "$out/start-search.txt"
search_log="$out/search-sim.txt"
deadline=$((SECONDS + 90))
ready=false
while (( SECONDS < deadline )); do
    timeout 7 adb logcat -d -v brief -s PocketILSearchQA:I PocketILMapQA:I AndroidRuntime:E > "$search_log"
    if grep -Fq 'SEARCH_PINS_READY' "$search_log"; then
        ready=true
        break
    fi
    if grep -Eq 'SEARCH_QA_FAILED|MAP_FAILED scene=search|Process: io.github.jcool_j.pocketil,' "$search_log"; then
        cat "$search_log"
        exit 1
    fi
    sleep 1
done
if [[ $ready != true ]]; then
    cat "$search_log"
    echo 'No SEARCH_PINS_READY marker' >&2
    exit 1
fi
grep -Fq 'MAP_FRAME_READY scene=search' "$search_log"
grep -Fq 'SEARCH_RESULTS_VISIBLE' "$search_log"
grep -Fq 'SEARCH_NATIVE_DB_OK fts5=true rtree=true' "$search_log"
timeout 15 adb exec-out screencap -p > "$out/map-search.png"
"$RUNNER_TEMP/map-qa-python/bin/python" "$qa/verify_png.py" "$out/map-search.png" search

# Run navigation independently of the two fixed captures. Seed the tiny,
# synthetic graph before restarting the Activity, with no guest network.
scene=nav
adb shell am force-stop "$pkg"
adb shell -T "run-as $pkg sh -c 'cat > files/israel_map.pmtiles'" < "$RUNNER_TEMP/nav_map.pmtiles"
adb exec-out "run-as $pkg cat files/israel_map.pmtiles" | cmp "$RUNNER_TEMP/nav_map.pmtiles" -
graph="$RUNNER_TEMP/nav-graph"
mkdir "$graph"
files=(edgekv_keys edgekv_vals edges geometry location_index nodes nodes_ch_car properties shortcuts_car turn_costs)
adb shell "run-as $pkg mkdir -p files/israel_routing"
for file in "${files[@]}"; do
    unzip -p "$qa/nav-graph.zip" "$file" > "$graph/$file"
    test -s "$graph/$file"
    adb shell -T "run-as $pkg sh -c 'cat > files/israel_routing/$file'" < "$graph/$file"
    adb exec-out "run-as $pkg cat files/israel_routing/$file" | cmp "$graph/$file" -
done
adb logcat -c
timeout 25 adb shell am start -W -S -n "$pkg/.MainActivity" \
    --es pocketil_ci_scene "$scene" | tee "$out/start-nav.txt"
grep -q '^Status: ok' "$out/start-nav.txt"
nav_log="$out/nav-sim.txt"
read_nav_log() {
    timeout 5 adb logcat -d -v brief -s PocketILNavQA:I PocketILMapQA:I AndroidRuntime:E > "$nav_log"
    if grep -Eq 'NAV_SIM_FAILED|MAP_FAILED scene=nav|Process: io.github.jcool_j.pocketil,' "$nav_log"; then
        cat "$nav_log"
        exit 1
    fi
}
wait_nav() {
    local marker="$1" deadline=$((SECONDS + 70))
    while (( SECONDS < deadline )); do
        read_nav_log
        if grep -Fq "$marker" "$nav_log"; then return; fi
        sleep 0.4
    done
    cat "$nav_log"
    printf 'Missing nav marker: %s\n' "$marker" >&2
    exit 1
}
wait_nav 'MAP_FRAME_READY scene=nav'
for shot in start mid rerouting recovered arrived; do
    wait_nav "NAV_SIM_SHOT $shot"
    # Give the compositor time to present the state before the next fix.
    sleep 0.6
    timeout 4 adb exec-out screencap -p > "$out/nav-$shot.png"
    "$RUNNER_TEMP/map-qa-python/bin/python" "$qa/verify_nav.py" "$out/nav-$shot.png"
done
wait_nav 'NAV_SIM_DONE'
"$RUNNER_TEMP/map-qa-python/bin/python" "$qa/verify_nav.py" --log "$nav_log"
