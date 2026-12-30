# PocketIL Transit Test (on-device GTFS benchmark)

A standalone Android app that measures the "download the official GTFS on the phone and process it
locally" design. It is **not** part of the PocketIL app: separate package id
`io.github.jcool_j.pocketil.gtfstest`, no shared code, no Gradle module, so it installs alongside
PocketIL and can be deleted without touching it.

## What it does

1. Downloads `https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip` (~147 MB) into the
   app's own external files dir. No storage permission is needed and nothing is uploaded anywhere.
2. Streams `stop_times.txt` straight out of the zip (no full extraction), parses every row, interns
   `trip_id` and `stop_id` into integer ids, builds the per-stop index, and writes a compact
   delta + varint pack. This is the dominant part of what a real offline-transit pack builder does.
3. Times every phase, samples peak heap, and shows a results block with a share button.

## Why it exists

The legal route we are exploring is: the user downloads the feed from the ministry's own server and
the phone does the processing, so the app never redistributes the data. Before building that into
PocketIL we need real numbers on the device: how long the download and the processing take, how much
RAM it needs and how big the resulting pack is.

## Results screen

Device model, Android version, core count, total RAM, the app's memory class and real heap limit,
free space before; download size / seconds / MB/s; rows, trips and stops; seconds for unzip, parse,
index build and pack write; total processing seconds; pack size; peak heap; free space after.

Reference numbers from a host benchmark on the same feed (AMD EPYC 9655, single thread, C and JVM):
12,442,836 stop_times rows, 325,400 trips, 30,912 stops, pack ~130 MB, 3.5 s, 312 MB peak. The
device numbers are the point of the app.

## Build

No Gradle. Needs an Android SDK (build-tools 35.0.0, platform android-35) and a JDK 17:

```
ANDROID_SDK_ROOT=$HOME/android-sdk JAVA_HOME=/path/to/jdk17 ./build.sh
```

Signing uses `$HOME/.android/debug.keystore` unless `DEBUG_KEYSTORE` points elsewhere, so the APK is
a debug-signed test build and cannot be published as a PocketIL release.

## State

Built and signed on 2026-12-30. Verified on the host: it links, dexes, signs, and the exact same
parse/intern/index/pack code was run as a plain JVM program against the real 147 MB feed with
identical counts. It has **not** yet been run on a real device or emulator (the build host has no
KVM), so the first launch on the J2000-class test phone is the first real run.

## Notes for whoever picks this up

- Memory: the row arrays plus the stop index peak around 310 MB. It fits inside a largeHeap budget on
  a 6-8 GB phone but leaves little headroom; a production builder should either stream in two passes
  with a temp file or shrink the row record.
- `arrival_time`/`departure_time` can be empty at non-timepoint stops; the current parser does not
  special-case that, which is fine for a timing benchmark but must be fixed for a real pack.
- The feed is regenerated daily and covers roughly 31 days (`calendar.txt` start/end), so the app
  needs an "update your data" state after that.
- Terms: the ministry's GTFS page has no stated restriction on downloading or processing, and no
  license grant either. Redistribution of a processed pack is still an open question with the
  ministry; on-device processing avoids it because nothing is redistributed.
