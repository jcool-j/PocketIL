# PocketIL private device checkpoint

Use an isolated Android device you are authorized to test, with no existing
PocketIL app or test package. The harness refuses to replace either package;
it never uninstalls or clears an existing app. Require a local USB connection
(or a local emulator for synthetic-only testing), airplane mode and no default
network. Use a new private directory outside shared/synced folders. Restore
connectivity only after the private test device or its test app data has been
handled according to the device owner's instructions. The script does not change
network settings or remove apps or files.

Build the latest local `:app:assembleDebug :app:assembleDebugAndroidTest`.
Use the APK matching the target ABI. The released signed APK is not a test
input. The command is local and makes no external calls:

```sh
python3 ci/android/private_transit_device.py \
  --adb /path/to/android-sdk/platform-tools/adb \
  --aapt /path/to/android-sdk/build-tools/35.0.0/aapt \
  --serial LOCAL_SERIAL --isolated-target \
  --app-apk app/build/outputs/apk/debug/app-arm64-v8a-debug.apk \
  --test-apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk \
  --output /private/new-evidence-directory
```

Synthetic mode requires an instrumentation pass and saves the native screenshot.
Inspect it: solid purple ride between the correct stops, dashed green walking
on both ends, readable Hebrew legend, expiry warning above the itinerary, and no
confirmed fare for the expired estimate. Check that route lines are visible,
not cropped or hidden by the sheet. A native device screenshot, not the older
CPU preview, is needed for this gate.

For the private full pack, add `--real-pack /private/verified-directory
--trusted-pin /private/separately-recorded-manifest-digest`. This mode is
restricted to a local USB handset. It checks every host file and stages only the
manifest-listed components in the app sandbox; the app checks the installed
digests again on route entry. With a known offline location fix and a known
reachable place, open the separate public transit action. Use the same endpoints
for cold and repeat measurements, and note whether both routes are valid and
identical. Only test an expired real-pack date when it is already available on
an isolated device; do not alter a personal phone clock. Inspect missing or
ambiguous ride clips for a gap rather than a straight or full-trip line. Verify
walking uses its own segments, and keep any real screenshot and raw metrics off
external runners and out of published reports. Use synthetic inputs for anything
that will be shared.

Outputs are APK hashes, instrumentation result, synthetic screenshot, optional
copy time, and optional private screenshots and `dumpsys meminfo` snapshots.
The cold run restarts the app process, not the device or kernel cache; repeat
may still reverify pack files. Timings measured by human interaction are coarse
elapsed observations, not router timings, and memory snapshots are not peak
memory. Precise cold/warm routing latency, in-query peak memory, automatic
activation/rollback and larger origin/destination coverage need a separate
instrumented test. A manually staged generation is not a downloader test.
