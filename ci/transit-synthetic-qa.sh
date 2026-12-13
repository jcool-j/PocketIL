#!/usr/bin/env bash
set -euo pipefail
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell cmd connectivity airplane-mode enable
adb shell svc data disable
adb shell svc wifi disable
for attempt in $(seq 1 20); do
  adb shell dumpsys connectivity > transit-proof/connectivity.tmp
  if grep -Eq '^Active default network: none[[:space:]]*$' transit-proof/connectivity.tmp; then break; fi
  sleep 1
done
grep -Eq '^Active default network: none[[:space:]]*$' transit-proof/connectivity.tmp
grep -E '^Active default network:' transit-proof/connectivity.tmp > transit-proof/network.txt
rm transit-proof/connectivity.tmp
test "$(adb shell settings get global airplane_mode_on | tr -d '\r')" = 1
adb logcat -b all -c
adb shell am instrument -w io.github.jcool_j.pocketil.test/io.github.jcool_j.pocketil.transit.TransitProbeInstrumentation | tee transit-proof/result.txt
grep -F 'TRANSIT_PROBE_OK:' transit-proof/result.txt
adb logcat -d -s PocketILTransitProbe:I > transit-proof/probe-log.txt
grep -F 'SYNTHETIC_OK' transit-proof/probe-log.txt
adb shell dumpsys connectivity | tr -d '\r' | grep -E '^Active default network: none[[:space:]]*$' >> transit-proof/network.txt
adb exec-out run-as io.github.jcool_j.pocketil cat files/synthetic-transit-result.png > transit-proof/result.png
python3 -c "from pathlib import Path; assert Path('transit-proof/result.png').read_bytes().startswith(bytes.fromhex('89504e470d0a1a0a'))"
