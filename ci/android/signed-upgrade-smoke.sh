#!/usr/bin/env bash
# Run only in the ephemeral Google APIs userdebug emulator, never on a user device.
set -euo pipefail
old=${1:?old arm64 APK}
new=${2:?new arm64 APK}
out=${3:?evidence directory}
expected_name=${4:?candidate versionName}
expected_code=${5:?candidate versionCode}
old_name=${6:?baseline versionName}
old_code=${7:?baseline versionCode}
pkg=io.github.jcool_j.pocketil
# Scope every command, including root and temporary grants, to the single CI emulator.
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
if [[ ${#targets[@]} != 1 || ! ${targets[0]:-} =~ ^(emulator-[0-9]+)\ device$ ]]; then
    echo 'Expected exactly one online, local CI emulator' >&2; exit 1
fi
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
exec > >(tee "$out/upgrade.txt") 2>&1
collect() {
    local rc=$?
    trap - EXIT
    timeout 12 adb logcat -d -b main -b system -b events -b crash -v threadtime > "$out/logcat.txt" 2>&1 || true
    timeout 12 adb shell dumpsys activity exit-info "$pkg" > "$out/exit-info.txt" 2>&1 || true
    local f=/data/user/0/$pkg/files/last_crash.txt
    if timeout 10 adb shell test -f "$f"; then
        timeout 10 adb exec-out cat "$f" > "$out/app-crash.txt" 2>&1 || true
    fi
    timeout 12 adb shell dumpsys dropbox --print data_app_crash > "$out/dropbox-java.txt" 2>&1 || true
    timeout 12 adb shell dumpsys dropbox --print data_app_native_crash > "$out/dropbox-native.txt" 2>&1 || true
    if (( rc != 0 )); then
        timeout 12 adb exec-out screencap -p > "$out/failure-screen.png" || rm -f "$out/failure-screen.png"
    fi
    exit "$rc"
}
trap collect EXIT
{
    adb shell getprop sys.boot_completed
    adb shell getprop ro.build.type
    adb shell getprop ro.product.cpu.abilist64
    adb shell getprop ro.dalvik.vm.native.bridge
} > "$out/boot.txt"

[[ $(adb shell getprop ro.build.type | tr -d '\r') == userdebug ]]
abis=$(adb shell getprop ro.product.cpu.abilist64 | tr -d '\r')
[[ ,$abis, == *,arm64-v8a,* ]]
echo "Guest supported ABIs: $abis"
if adb shell pm path "$pkg" | grep -q '^package:'; then
    echo 'Expected a fresh test emulator' >&2; exit 1
fi
# Keep normal networking for the released baseline's startup update check.
# Offline map and navigation are covered in the separate emulator QA.
adb root
adb wait-for-device
[[ $(adb shell id -u | tr -d '\r') == 0 ]]
adb install --abi arm64-v8a "$old" | grep -Fx 'Success'
check_version() {
    local code=$1 name=$2
    adb shell dumpsys package "$pkg" | tr -d '\r' > "$out/package-$code.txt"
    grep -E "^[[:space:]]*versionCode=$code([[:space:]]|$)" "$out/package-$code.txt"
    grep -E "^[[:space:]]*versionName=${name//./\\.}$" "$out/package-$code.txt"
    grep -E '^[[:space:]]*primaryCpuAbi=arm64-v8a$' "$out/package-$code.txt"
}
grant_test_location() {
    adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
    adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
}
launch() {
    local label=$1 ready=0 i
    adb logcat -b all -c
    if ! adb shell am start -W -n "$pkg/.MainActivity" > "$out/launch-$label.txt" 2>&1; then
        echo "$label: am start failed"
    elif ! grep -Eq '^Status: ok[[:space:]]*$' "$out/launch-$label.txt"; then
        echo "$label: am start did not report success"
    else
        # Observe the resumed activity and live process across the same window as baseline QA.
        for ((i=0; i<20; i++)); do
            if adb shell dumpsys activity activities > "$out/activities-$label.txt" 2>&1 &&
                grep -Eq 'topResumedActivity=.*io\.github\.jcool_j\.pocketil/([.]MainActivity|io\.github\.jcool_j\.pocketil\.MainActivity)([[:space:]}]|$)' "$out/activities-$label.txt" &&
                adb shell pidof "$pkg" > "$out/pid-$label.txt" 2>&1 &&
                grep -Eq '^[0-9]+([[:space:]]+[0-9]+)*[[:space:]]*$' "$out/pid-$label.txt"; then
                ready=$((ready+1))

            else
                ready=0
            fi
            printf '%s ready=%s pid=%s\n' "$i" "$ready" "$(cat "$out/pid-$label.txt" 2>/dev/null || true)" >> "$out/readiness-$label.txt"
            sleep 1
        done
    fi
    # Capture fatal Java and native-launch evidence before evaluating readiness.
    adb logcat -d -b crash -v brief > "$out/crash-$label.txt"
    if (( ready < 5 )) || grep -Fq "$pkg" "$out/crash-$label.txt"; then
        echo "$label: PocketIL failed foreground/process/crash checks" >&2
        cat "$out/launch-$label.txt" >&2
        grep -E 'topResumedActivity=' "$out/activities-$label.txt" >&2 || true
        cat "$out/crash-$label.txt" >&2
        return 1
    fi
    echo "$label: PocketIL MainActivity foreground, process alive, no package crash"
}
check_version "$old_code" "$old_name"
grant_test_location
launch old
adb shell am force-stop "$pkg"
base=/data/user/0/$pkg
uidgid=$(adb shell stat -c '%u:%g' "$base" | tr -d '\r')
[[ $uidgid =~ ^[0-9]+:[0-9]+$ ]]
fixture="$out/saved-fixture.json"
printf '%s\n' '[{"id":990001,"name":"PocketIL QA saved fixture","lat":32.08,"lon":34.78}]' > "$fixture"
offline_fixture=app/src/test/resources/israel_directory_fixture.db
prefs_fixture="$out/preferences-fixture.xml"
printf '%s\n' '<map><string name="entries">PocketIL QA recent search</string></map>' > "$prefs_fixture"
adb shell "mkdir -p '$base/files' '$base/shared_prefs' && chown '$uidgid' '$base/files' '$base/shared_prefs' && chmod 700 '$base/files' '$base/shared_prefs' && restorecon '$base/files' '$base/shared_prefs'"
seed() {
    local fixture=$1 target=$2
    adb push "$fixture" "$base/$target"
    adb shell "chown '$uidgid' '$base/$target' && chmod 600 '$base/$target' && restorecon '$base/$target'"
}
verify_data() {
    adb exec-out cat "$base/files/saved_places.json" | cmp "$fixture" -
    adb exec-out cat "$base/files/israel_directory.db" | cmp "$offline_fixture" -
    adb exec-out cat "$base/shared_prefs/search_history.xml" | cmp "$prefs_fixture" -
}
seed "$fixture" files/saved_places.json
seed "$offline_fixture" files/israel_directory.db
seed "$prefs_fixture" shared_prefs/search_history.xml
verify_data
# No uninstall and no data reset between these two installs.
adb install -r --abi arm64-v8a "$new" | grep -Fx 'Success'
check_version "$expected_code" "$expected_name"
verify_data
grant_test_location
launch upgraded
verify_data
echo 'SIGNED_UPGRADE_OK saved places, offline database and preferences preserved'
# Leave a screenshot as evidence; no signing secrets are anywhere on the guest.
adb exec-out screencap -p > "$out/signed-upgrade.png"
