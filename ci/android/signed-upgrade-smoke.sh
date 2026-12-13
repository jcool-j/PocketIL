#!/usr/bin/env bash
# Run only in the ephemeral Google APIs userdebug emulator, never on a user device.
set -euo pipefail
old=${1:?old arm64 APK}
new=${2:?new arm64 APK}
out=${3:?evidence directory}
expected_name=${4:?candidate versionName}
expected_code=${5:?candidate versionCode}
pkg=io.github.jcool_j.pocketil
mkdir -p "$out"
exec > >(tee "$out/upgrade.txt") 2>&1
[[ $(adb shell getprop ro.build.type | tr -d '\r') == userdebug ]]
abis=$(adb shell getprop ro.product.cpu.abilist64 | tr -d '\r')
[[ ,$abis, == *,arm64-v8a,* ]]
echo "Guest supported ABIs: $abis"
if adb shell pm path "$pkg" | grep -q '^package:'; then
    echo 'Expected a fresh test emulator' >&2; exit 1
fi
adb shell svc wifi disable
adb shell svc data disable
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
launch() {
    local label=$1
    adb logcat -c
    adb shell am start -W -n "$pkg/.MainActivity" > "$out/launch-$label.txt"
    grep -Fx 'Status: ok' "$out/launch-$label.txt"
    sleep 5
    [[ -n $(adb shell pidof "$pkg") ]]
    adb logcat -d -s AndroidRuntime:E > "$out/crash-$label.txt"
    if grep -Fq "Process: $pkg," "$out/crash-$label.txt"; then exit 1; fi
}
check_version 12 0.5.3
launch old
adb shell am force-stop "$pkg"
base=/data/user/0/$pkg
uidgid=$(adb shell stat -c '%u:%g' "$base" | tr -d '\r')
[[ $uidgid =~ ^[0-9]+:[0-9]+$ ]]
fixture="$out/saved-fixture.json"
printf '%s\n' '[{"id":990001,"name":"PocketIL QA saved fixture","lat":32.08,"lon":34.78}]' > "$fixture"
adb shell "mkdir -p '$base/files' && chown '$uidgid' '$base/files' && chmod 700 '$base/files' && restorecon '$base/files'"
adb push "$fixture" "$base/files/saved_places.json"
adb shell "chown '$uidgid' '$base/files/saved_places.json' && chmod 600 '$base/files/saved_places.json' && restorecon '$base/files/saved_places.json'"
adb exec-out cat "$base/files/saved_places.json" | cmp "$fixture" -
# No uninstall and no data reset between these two installs.
adb install -r --abi arm64-v8a "$new" | grep -Fx 'Success'
check_version "$expected_code" "$expected_name"
adb exec-out cat "$base/files/saved_places.json" | cmp "$fixture" -
launch upgraded
adb exec-out cat "$base/files/saved_places.json" | cmp "$fixture" -
echo 'SIGNED_UPGRADE_OK saved_places.json preserved byte-for-byte'
# Leave a screenshot as evidence; no signing secrets are anywhere on the guest.
adb exec-out screencap -p > "$out/signed-upgrade.png"
