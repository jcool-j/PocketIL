#!/bin/bash
set -euo pipefail
mkdir -p evidence
test -c /dev/kvm
sudo chmod a+rw /dev/kvm
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
python3 qa/base.py
image='system-images;android-33;google_apis;x86_64'
sdkmanager --install "emulator" "platform-tools" "$image" > evidence/sdk.txt
emulator -accel-check
echo no | avdmanager create avd --name pocket --package "$image" --device pixel_2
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
timeout 250 bash -c 'until [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" == 1 ]]; do sleep 3; done'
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
