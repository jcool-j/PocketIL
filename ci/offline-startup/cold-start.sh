#!/usr/bin/env bash
set -euo pipefail
apk=${1:?candidate debug APK}
out=${2:?diagnostic path}
pkg=io.github.jcool_j.pocketil
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1, $2}')
[[ ${#targets[@]} == 1 && ${targets[0]:-} =~ ^(emulator-[0-9]+)\ device$ ]]
export ANDROID_SERIAL=${BASH_REMATCH[1]}
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
[[ $(adb shell getprop ro.build.type | tr -d '\r') == userdebug ]]
mkdir -p "$out"
collect() {
    local rc=$?
    trap - EXIT
    timeout 12 adb logcat -d -b main -b system -b events -b crash -v threadtime > "$out/logcat.txt" 2>&1 || true
    timeout 12 adb shell dumpsys activity exit-info "$pkg" > "$out/exit-info.txt" 2>&1 || true
    timeout 12 adb shell dumpsys activity activities > "$out/activities.txt" 2>&1 || true
    timeout 12 adb shell dumpsys package "$pkg" > "$out/package.txt" 2>&1 || true
    local f=/data/user/0/$pkg/files/last_crash.txt
    if timeout 10 adb shell test -f "$f"; then
        timeout 10 adb exec-out cat "$f" > "$out/app-crash.txt" 2>&1 || true
    fi
    timeout 12 adb shell dumpsys dropbox --print data_app_crash > "$out/dropbox-java.txt" 2>&1 || true
    timeout 12 adb shell dumpsys dropbox --print data_app_native_crash > "$out/dropbox-native.txt" 2>&1 || true
    if timeout 12 adb exec-out screencap -p > "$out/screen.png"; then :; else rm -f "$out/screen.png"; fi
    exit "$rc"
}
trap collect EXIT
adb shell getprop sys.boot_completed > "$out/boot.txt"
adb shell getprop ro.build.type >> "$out/boot.txt"
adb shell getprop ro.product.cpu.abilist64 >> "$out/boot.txt"
adb shell getprop ro.dalvik.vm.native.bridge >> "$out/boot.txt"
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
require_offline() {
    local checkpoint=$1 attempts=$2 i airplane wifi mobile summary networks consecutive=0
    local required=$3
    for ((i=0; i<attempts; i++)); do
        airplane=$(timeout 5 adb shell settings get global airplane_mode_on | tr -d '\r')
        wifi=$(timeout 5 adb shell settings get global wifi_on | tr -d '\r')
        mobile=$(timeout 5 adb shell settings get global mobile_data | tr -d '\r')
        timeout 5 adb shell dumpsys connectivity | tr -d '\r' > "$out/connectivity-$checkpoint.txt"
        summary=$(grep -Ei '^ *Active default network: none[[:space:]]*$' "$out/connectivity-$checkpoint.txt" || true)
        networks=$(awk '
            /^Current Networks:[[:space:]]*$/ { inside=1; next }
            inside && /^[[:space:]]*$/ { next }
            inside && /^(Status for known UIDs|Network Requests):[[:space:]]*$/ { print "empty"; exit }
            inside { print "present"; exit }
        ' "$out/connectivity-$checkpoint.txt")
        printf '%s attempt=%s airplane=%s wifi-setting=%s mobile-setting=%s default=%s networks=%s\n' \
          "$checkpoint" "$i" "$airplane" "$wifi" "$mobile" "${summary:-present-or-unknown}" "${networks:-unknown}" | tee -a "$out/network.txt"
        # Use actual ConnectivityService registrations, not saved radio preferences.
        if [[ $airplane == 1 && -n $summary && $networks == empty ]]; then
            consecutive=$((consecutive + 1))
            if (( consecutive >= required )); then return 0; fi
        else
            consecutive=0
        fi
        if (( i + 1 < attempts )); then sleep 1; fi
    done
    echo "$checkpoint: guest did not settle offline" >&2
    return 1
}
adb root
adb wait-for-device
[[ $(adb shell id -u | tr -d '\r') == 0 ]]
if adb shell pm path "$pkg" | grep -q '^package:'; then echo 'Not a fresh guest' >&2; exit 1; fi
adb install --abi x86_64 "$apk" | tee "$out/install.txt"
grep -Fx 'Success' "$out/install.txt"
adb shell dumpsys package "$pkg" | tr -d '\r' > "$out/package.txt"
grep -Eq '^[[:space:]]*versionCode=13([[:space:]]|$)' "$out/package.txt"
grep -Eq '^[[:space:]]*versionName=0\.6\.0$' "$out/package.txt"
grep -Eq '^[[:space:]]*primaryCpuAbi=x86_64$' "$out/package.txt"
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
prefs=/data/user/0/$pkg/shared_prefs/update_checks.xml
if adb shell test -e "$prefs"; then echo 'Startup preferences already exist' >&2; exit 1; fi
require_offline before-launch 20 3
adb logcat -b all -c
adb shell am start -W -n "$pkg/.MainActivity" | tee "$out/launch.txt"
grep -Eq '^Status: ok[[:space:]]*$' "$out/launch.txt"
require_offline launch-returned 1 1
ready=0
for ((i=0; i<20; i++)); do
    current=$(adb shell dumpsys activity activities | grep 'topResumedActivity=' || true)
    pid=$(adb shell pidof "$pkg" | tr -d '\r' || true)
    printf '%s PID=%s %s\n' "$i" "$pid" "$current" | tee -a "$out/readiness.txt"
    if [[ $pid =~ ^[0-9]+$ ]] && grep -Eq 'topResumedActivity=.*io\.github\.jcool_j\.pocketil/([.]MainActivity|io\.github\.jcool_j\.pocketil\.MainActivity)([[:space:]}]|$)' <<< "$current"; then
        ready=$((ready+1))
    else
        ready=0
    fi
    sleep 1
done
adb logcat -d -b crash -v threadtime > "$out/crash.txt"
if (( ready < 5 )) || grep -Fq "$pkg" "$out/crash.txt"; then
    echo 'CANDIDATE_OFFLINE_COLD_START_FAILED: inspect app crash, logcat, exit-info and activity evidence' >&2
    exit 1
fi
require_offline after-launch 1 1
adb exec-out cat "$prefs" > "$out/update-checks.xml"
grep -Eq '<long name="last_auto_check" value="[1-9][0-9]+"' "$out/update-checks.xml"
echo 'CANDIDATE_OFFLINE_COLD_START_OK: startup update check initiated, PID alive, MainActivity foreground'
