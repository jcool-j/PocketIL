#!/bin/bash
set -euo pipefail
mkdir -p evidence
test -c /dev/kvm
sudo chmod a+rw /dev/kvm
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
python3 app/src/test/fixtures/empty_map.py sample.pmtiles
image='system-images;android-33;google_apis;x86_64'
sdkmanager --install "emulator" "platform-tools" "$image" > evidence/sdk.txt
emulator -accel-check
export ANDROID_USER_HOME="$RUNNER_TEMP/android"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME" "$HOME/.android/avd"
echo no | avdmanager create avd --name pocket --path "$ANDROID_AVD_HOME/pocket.avd" --package "$image" --device pixel_2
if [[ ! -e "$ANDROID_AVD_HOME/pocket.ini" ]]; then
  printf "avd.ini.encoding=UTF-8\npath=%s\ntarget=android-33\n" "$ANDROID_AVD_HOME/pocket.avd" > "$ANDROID_AVD_HOME/pocket.ini"
fi
test -s "$ANDROID_AVD_HOME/pocket.avd/config.ini"
emulator -list-avds | tee evidence/devices.txt | grep -Fx pocket
export ANDROID_SERIAL=emulator-5554
adb start-server
emulator -avd pocket -port 5554 -accel on -gpu swiftshader -no-window -no-snapshot -noaudio -no-boot-anim > evidence/emulator.log 2>&1 &
emu=$!
cleanup(){
  set +e
  timeout 8 adb logcat -d -t 1200 > evidence/logcat.txt
  timeout 6 adb exec-out screencap -p > evidence/end.png
  kill "$emu" 2>/dev/null
  sleep 2
  kill -KILL "$emu" 2>/dev/null
  true
}
trap cleanup EXIT
for n in {1..100}; do
  kill -0 "$emu" || { tail -60 evidence/emulator.log; exit 1; }
  if [[ $(timeout 4 adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r" || true) == 1 ]]; then break; fi
  sleep 2
done
tail -8 evidence/emulator.log
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk | tr -d "\r" | grep -Fx 33
adb shell wm size 720x1280
adb shell wm density 320
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
pkg=io.github.jcool_j.pocketil
adb install app/build/outputs/apk/debug/app-universal-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell pm grant "$pkg" android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant "$pkg" android.permission.ACCESS_FINE_LOCATION
adb shell "run-as $pkg mkdir -p files shared_prefs"
write_file() { adb shell -T "run-as $pkg sh -c 'cat > $2'" < "$1"; }
write_file app/src/test/resources/israel_directory_fixture.db files/israel_directory.db
write_file sample.pmtiles files/israel_map.pmtiles
printf '<map><long name="last_auto_check" value="%s" /></map>\n' "$(date +%s)000" > prefs.xml
write_file prefs.xml shared_prefs/update_checks.xml
timeout -k 4 140 adb shell am instrument -w -e class "$pkg.MarkerTest" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee evidence/result.txt || true
for f in $(adb shell run-as "$pkg" ls files | tr -d '\r' | grep -E '^[a-z0-9_-]+\.(png|txt)$'); do
  adb exec-out run-as "$pkg" cat "files/$f" > "evidence/$f"
done
cat evidence/measurements.txt
grep -F 'OK (1 test)' evidence/result.txt
