#!/usr/bin/env bash
set -euo pipefail
pkg=io.github.jcool_j.pocketil
out=next-search-evidence
stage=setup
cleanup() {
    local rc=$?
    trap - EXIT
    timeout 12 adb logcat -d -b main -b system -b events -b crash -v threadtime > "$out/logcat.txt" || true
    if (( rc )); then
        echo "Failed at $stage" >&2
        timeout 12 adb exec-out screencap -p > "$out/failed.png" || true
    fi
    exit "$rc"
}
trap cleanup EXIT
adb shell wm size 1080x2400
adb shell wm density 440
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb install --abi x86_64 app/build/outputs/apk/debug/app-debug.apk | tee "$out/install.txt"
grep -Fxq Success "$out/install.txt"
for p in COARSE FINE; do adb shell pm grant "$pkg" "android.permission.ACCESS_${p}_LOCATION"; done
adb shell run-as "$pkg" mkdir -p files
for f in israel_directory.db israel_map.pmtiles; do
    adb shell -T "run-as $pkg sh -c 'cat > files/$f'" < "$RUNNER_TEMP/$f"
    adb exec-out run-as "$pkg" cat "files/$f" | cmp "$RUNNER_TEMP/$f" -
done
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
assert_offline() {
    local name=$1
    [[ $(adb shell settings get global airplane_mode_on | tr -d '\r') == 1 ]] || return 1
    adb shell dumpsys connectivity | tr -d '\r' > "$out/connectivity-$name.txt" || return 1
    grep -Fxq 'Active default network: none' "$out/connectivity-$name.txt" || return 1
    awk '/^Current Networks:$/ {seen=1; next} seen && /^ *$/ {next} seen {if (/^(Status for known UIDs|Network Requests):$/) empty=1; exit} END {if (!empty) exit 1}' "$out/connectivity-$name.txt"
}
for attempt in $(seq 1 20); do if assert_offline initial; then break; fi; sleep 1; done
assert_offline before
adb logcat -b all -c
adb shell am start -W -n "$pkg/.MainActivity" | tee "$out/launch.txt"
grep -Eq '^Status: ok[[:space:]]*$' "$out/launch.txt"
dump() {
    timeout 12 adb shell uiautomator dump /sdcard/pocketil-next-search.xml >/tmp/pocketil-next-search-ui.log 2>&1 &&
        timeout 5 adb exec-out cat /sdcard/pocketil-next-search.xml > "$out/$1.xml"
}
wait_for() {
    local name=$1 text=$2 i
    for ((i=0; i<8; i++)); do
        if dump "$name" && python3 ci/next-search/ui.py "$out/$name.xml" find "$text"; then return 0; fi
        sleep 1
    done
    echo "Text not found at $name: $text" >&2
    return 1
}
find_xy() { python3 ci/next-search/ui.py "$out/$1.xml" point "$2"; }
tap() { local p x y; p=$(find_xy "$1" "$2"); read -r x y <<< "$p"; adb shell input tap "$x" "$y"; }
require_text() { python3 ci/next-search/ui.py "$out/$1.xml" find "$2"; }
reject_text() { if require_text "$@"; then echo "Unexpected visible text at $1: $2" >&2; return 1; fi; }
shot() { timeout 10 adb exec-out screencap -p > "$out/$1.png"; }
stage=address
wait_for initial 'חפש עסק, כתובת או טלפון'
tap initial 'חפש עסק, כתובת או טלפון'
adb shell input text 'Herzl%s100%sTel%sAviv'
wait_for address 'Herzl 100, Tel Aviv'
require_text address 'מיקום משוער לפי מאגר העסקים'
shot address
tap address 'Herzl 100, Tel Aviv'
wait_for nearby 'עסקים ליד'
require_text nearby 'QA Local Cafe'
reject_text nearby 'QA Distant Cafe'
shot nearby
stage=visible-area
reject_text nearby 'חפש באזור הזה'
# Short real pan in the exposed map below the results. The test does not call
# app internals or mutate the camera directly; search must remain near Herzl.
adb shell input swipe 600 1630 515 1650 460
wait_for panned 'חפש באזור הזה'
shot panned
tap panned 'חפש באזור הזה'
wait_for area 'תוצאות באזור המוצג'
require_text area 'QA Local Cafe'
reject_text area 'QA Distant Cafe'
shot area
assert_offline after
adb shell pidof "$pkg" | grep -Eq '^[0-9]+[[:space:]]*$'
adb logcat -d -b crash > "$out/crash.txt"
if grep -Fq "$pkg" "$out/crash.txt"; then exit 1; fi
echo 'PASS: offline address choice, nearby result, real map pan, and visible-area results' | tee "$out/summary.txt"
