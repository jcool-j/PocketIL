#!/usr/bin/env bash
# Drive only the real Android UI on this ephemeral CI emulator.
set -euo pipefail
in=${1:?fixtures directory}; out=${2:?evidence directory}
pkg=io.github.jcool_j.pocketil
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
[[ ${#targets[@]} == 1 && ${targets[0]} =~ ^(emulator-[0-9]+)\ device$ ]]
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
exec > >(tee "$out/installer.txt") 2>&1
collect() {
    rc=$?
    trap - EXIT
    timeout 12 adb logcat -d -b crash -v brief > "$out/crash-log.txt" 2>&1 || true
    timeout 12 adb shell dumpsys activity activities > "$out/activities.txt" 2>&1 || true
    if (( rc != 0 )); then timeout 10 adb exec-out screencap -p > "$out/failure.png" || true; fi
    exit "$rc"
}
trap collect EXIT
next_code=$(jq -re .code "$in/next.json")
adb install "$in/old.apk" | grep -Fx Success
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
adb shell wm size 720x1280
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell "run-as $pkg mkdir -p cache/app-update shared_prefs"
write_file() { adb shell -T "run-as $pkg sh -c 'cat > $2'" < "$1"; }
write_file "$in/next.apk" cache/app-update/pocketil-update.apk
write_file "$in/next.json" cache/app-update/verified.json
# Keep this test completely off the release network.
printf '<map><long name="last_auto_check" value="%s" /></map>\n' "$(date +%s)000" > "$out/no-network-prefs.xml"
write_file "$out/no-network-prefs.xml" shared_prefs/update_checks.xml
current_code() {
    adb shell dumpsys package "$pkg" | sed -n "s/^[[:space:]]*versionCode=\([0-9]*\).*/\1/p" | head -1
}
old_code=$(current_code)
[[ $old_code =~ ^[0-9]+$ && $next_code -eq $((old_code+1)) ]]
node() {
    local label=$1 action=${2:-find} point i
    for ((i=0; i<8; i++)); do
        if timeout 12 adb shell uiautomator dump /sdcard/pocketil-window.xml >/dev/null &&
            timeout 5 adb pull /sdcard/pocketil-window.xml "$out/window.xml" >/dev/null; then
            point=$(python3 - "$out/window.xml" "$label" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, choices = sys.argv[1:]
options = {s.casefold() for s in choices.split('|')}
nodes = list(ET.parse(path).iter('node'))
for attr in ('text', 'content-desc', 'resource-id'):
    for n in nodes:
        if n.get(attr, '').casefold() not in options or n.get('enabled') != 'true':
            continue
        x0, y0, x1, y1 = map(int, re.findall(r'\d+', n.get('bounds', '')))
        if x1 > x0 and y1 > y0:
            print((x0+x1)//2, (y0+y1)//2)
            sys.exit()
PY
)
            if [[ -n "$point" ]]; then
                echo "Android UI: $label"
                if [[ $action == tap ]]; then
                    read -r x y <<< "$point"
                    adb shell input tap "$x" "$y"
                fi
                return
            fi
        fi
        sleep 1
    done
    echo "Could not find Android UI: $label" >&2
    return 1
}
open_update() {
    adb shell am start -W -n "$pkg/.MainActivity"
    # Assert a real cold start. Sending Back to dismiss an unexpected IME
    # would hide regressions in the first-run surface.
    if [[ ! -s "$out/welcome.png" ]]; then
        node 'ברוכים הבאים ל-PocketIL'
        adb exec-out screencap -p > "$out/welcome.png"
        # Stop before confirmation. Exercise the actual alternatives with an
        # empty files directory before the synthetic pack is staged.
        node 'הורדת הנתונים' tap
        node 'להוריד את נתוני המפה?'
        adb exec-out screencap -p > "$out/download_confirmation.png"
        node 'ביטול' tap
        node 'ייבוא מהמכשיר ואפשרויות נוספות' tap
        node 'מפה · חסרה'
        adb exec-out screencap -p > "$out/missing_data.png"
        adb shell input keyevent KEYCODE_BACK
        node 'מפות ונתוני אופליין'
        adb shell input keyevent KEYCODE_BACK
        node 'ברוכים הבאים ל-PocketIL'
    fi
    node 'הגדרות' tap
    if [[ ! -s "$out/update_ready.png" ]]; then
        node 'התקנת העדכון'
        adb exec-out screencap -p > "$out/update_ready.png"
    fi
    node 'התקנת העדכון' tap
}
# The staged files were written while the app process was not running. A cold
# launch must recover and validate them, not fetch the current public release.
adb shell am force-stop "$pkg"
open_update
node 'Allow from this source|android:id/switch_widget|com.android.settings:id/switch_widget'
adb shell input keyevent KEYCODE_BACK
node 'התקנת העדכון'
[[ $(current_code) == "$old_code" ]]
adb shell am force-stop "$pkg"
open_update
node 'Allow from this source|android:id/switch_widget|com.android.settings:id/switch_widget' tap
adb shell input keyevent KEYCODE_BACK
node 'Cancel|לא עכשיו|ביטול' tap
# Android 15 can still own the foreground via DeleteStagedFileOnResult
# when the Cancel tap returns. Verify the user can retry in Settings
# before stopping the app for a fresh recovery attempt.
node 'התקנת העדכון'
adb exec-out screencap -p > "$out/update_cancelled.png"
[[ $(current_code) == "$old_code" ]]
adb shell am force-stop "$pkg"
open_update
node 'Install|Update|התקנה|עדכון' tap
for ((i=0;i<24;i++)); do
    [[ $(current_code) == "$next_code" ]] && break
    sleep 1
done
[[ $(current_code) == "$next_code" ]]
echo "INSTALLER_SMOKE_OK staged update restored, permission denial and installer cancel preserved the existing version, and Android installed versionCode $next_code"

# The installed debug build and its permissions survive the upgrade above.
if [[ -f "$in/map-test.apk" ]]; then
    # The installer owns a separate success window even after the version
    # changes. Close it before launching MainActivity in the test process.
    node 'Done|סיום|בוצע' tap
    adb shell am force-stop "$pkg"
    adb shell "run-as $pkg mkdir -p files"
    write_file app/src/test/resources/israel_directory_fixture.db files/israel_directory.db
    write_file app/src/test/resources/district.pmtiles files/israel_map.pmtiles
    unzip -q app/src/test/resources/tiny_routing_graph.zip -d "$in/grid"
    adb shell "run-as $pkg mkdir -p files/israel_routing"
    for part in "$in"/grid/*; do
        write_file "$part" "files/israel_routing/${part##*/}"
    done
    adb install -r "$in/map-test.apk" | grep -Fx Success
    # Both exercises use only the staged fixtures on this disposable emulator.
    adb shell settings put secure show_ime_with_hard_keyboard 1
    adb shell svc wifi disable
    adb shell svc data disable
    # Keep the mock fix fresh for the offline route exercise. Alternate points
    # on the same street, beyond the platform listener's 10m threshold.
    adb shell cmd location set-location-enabled true
    adb emu geo fix 34.786608 32.0856
    (
        # Keep the initial fixture fix fresh until the instrumented test
        # explicitly starts the last leg. Use the snapped graph endpoint.
        for (( tick=0; tick<150; tick++ )); do
            sleep 1
            if (( tick >= 35 )) && adb shell "run-as $pkg test -s files/drive-fixture"; then
                adb emu geo fix 34.786608 32.08420 >/dev/null
                sleep 2
                adb emu geo fix 34.781652 32.08280 >/dev/null
                sleep 2
                adb emu geo fix 34.781000 32.08140 >/dev/null
                break
            fi
            if (( tick % 18 == 3 )); then
                lat=32.0856
                if (( tick % 36 == 21 )); then lat=32.08545; fi
                adb emu geo fix 34.786608 "$lat" >/dev/null
            fi
        done
    ) &
    gps_pid=$!
    timeout 160 adb shell am instrument -w -e class "$pkg.MapFlowTest" \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/map-flow.txt"
    kill "$gps_pid" 2>/dev/null || true
    wait "$gps_pid" 2>/dev/null || true
    if grep -Fq 'OK (1 test)' "$out/map-flow.txt"; then
        adb shell am force-stop "$pkg"
        adb shell wm density 360
        adb shell settings put system font_scale 1.4
        adb shell cmd uimode night yes
        adb emu geo fix 34.786608 32.0856
        (sleep 4; adb emu geo fix 34.786608 32.0856 >/dev/null) &
        timeout 60 adb shell am instrument -w -e sample compact -e class "$pkg.MapFlowTest" \
            "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/compact-flow.txt"
    fi
    for screen in home layers search results collapsed business details location_before location_after \
        initial map landscape home_wide credits saved settings about offline saved_place saved_card \
        saved_full saved_wide saved_scroll saved_confirm saved_sorted \
        route route_steps route_wide route_return guidance guidance_pan arrival \
        history hebrew query_docked pin_card pan area expanded filtered scrolled later_place restored results_wide \
        layers_off native_home native_compact native_off native_initial \
        compact compact_wide compact_layers compact_marker compact_return timeout; do
        if adb shell "run-as $pkg test -s files/$screen.png"; then
            adb exec-out run-as "$pkg" cat "files/$screen.png" > "$out/$screen.png"
        fi
    done
    for metric in layout renderer search-state route-bounds timings; do
        if adb shell "run-as $pkg test -s files/$metric.tsv"; then
            adb exec-out run-as "$pkg" cat "files/$metric.tsv" > "$out/$metric.tsv"
        fi
    done
    # This job has only a synthetic district, directory and location.
    adb logcat -d -v brief '*:W' | grep -Ei 'glyph|mbgl|MapLibre|shader|egl_emulation' | tail -100 > "$out/renderer-warnings.txt" || true
    grep -F 'OK (1 test)' "$out/map-flow.txt"
    grep -F 'OK (1 test)' "$out/compact-flow.txt"

    # Run last, on the same disposable emulator, with a controlled road
    # fixture at identical resolution and density for both appearances.
    adb shell am force-stop "$pkg"
    adb shell wm density 320
    adb shell settings put system font_scale 1.0
    write_file app/src/test/resources/roads.pmtiles files/israel_map.pmtiles
    for appearance in light dark; do
        adb shell am force-stop "$pkg"
        if [[ $appearance == dark ]]; then adb shell cmd uimode night yes
        else adb shell cmd uimode night no; fi
        timeout 70 adb shell am instrument -w -e appearance "$appearance" -e class "$pkg.RoadHierarchyTest" \
            "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/roads-$appearance.txt"
        for name in "roads-$appearance.tsv" "roads-$appearance-"{9,12,15}.png; do
            if adb shell "run-as $pkg test -s files/$name"; then
                adb exec-out run-as "$pkg" cat "files/$name" > "$out/$name"
            fi
        done
        grep -F 'OK (1 test)' "$out/roads-$appearance.txt"
    done

    # Android's launcher timing is independent of the instrumentation runner.
    # Run before adding the optional address index to keep timings comparable.
    adb shell am force-stop "$pkg"
    adb shell cmd uimode night no
    write_file app/src/test/resources/district.pmtiles files/israel_map.pmtiles
    for sample in 1 2 3; do
        ms=$(adb shell am start -S -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
            -n "$pkg/.MainActivity" | tr -d '\r' | awk '/^TotalTime:/{print $2}')
        [[ $ms =~ ^[0-9]+$ ]]
        printf 'default\tcold_launch\t%s\n' "$ms" >> "$out/timings.tsv"
        sleep 1
    done
    python3 ci/android/performance.py "$out/timings.tsv"

    # Exercise Android's bundled SQLite and both address selection screens.
    adb shell am force-stop "$pkg"
    python3 - "$in/addresses.db" <<'PYTHON'
import pathlib, shutil, sqlite3, sys
shutil.copyfile("app/src/test/resources/israel_directory_fixture.db", sys.argv[1])
with sqlite3.connect(sys.argv[1]) as db:
    for part in ("schema", "fixture"):
        db.executescript(pathlib.Path(f"pipeline/address_{part}.sql").read_text(encoding="utf8"))
PYTHON
    write_file "$in/addresses.db" files/israel_directory.db
    timeout 90 adb shell am instrument -w -e class "$pkg.AddressFlowTest" \
        "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/address-flow.txt"
    grep -F 'OK (1 test)' "$out/address-flow.txt"
fi
