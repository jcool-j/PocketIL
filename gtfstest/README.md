# PocketIL Transit Test (on-device GTFS -> real pack format)

A standalone Android app that measures the "download the official GTFS on the phone and build the
pack locally" design. It is **not** part of the PocketIL app: separate package id
`io.github.jcool_j.pocketil.gtfstest`, no shared code, no Gradle module, so it installs alongside
PocketIL and can be deleted without touching it.

Version 1.2 (versionCode 3) builds the app's real transit timetable: `timetable.sqlite`, schema 3.

## Files

- `PackBuilder.java` — all the pack logic. No Android types, so the identical code runs on the phone
  and on a desktop JVM. Storage is abstracted behind `PackBuilder.Db` / `PackBuilder.Stmt`.
- `MainActivity.java` — UI, download, and the Android SQLite backend (`AndroidDb`).
- `build.sh` — builds the APK without Gradle.

## What it does

1. Downloads `https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip` (~147 MB) into the
   app's own external files dir. No storage permission, nothing leaves the device.
2. Reads the feed out of the zip and writes `timetable.sqlite` with the exact schema and rules of
   `pipeline/transit/compact_private.py` on branch `feature/offline-transit`:
   `status(0,3)`, `coverage`, `regular_dates`, `date_service` (WITHOUT ROWID),
   `patterns(id, count, stops BLOB, flags BLOB)`, `trips(id, source_id, service, route, shape,
   pattern, first_departure, last_arrival, times BLOB)`, `stops`, `routes`, `fares`,
   `CREATE INDEX trip_by_service`.
   Same rules: stop_times grouped per trip, non-monotonic or malformed trips quarantined and dropped,
   trips with fewer than two stops dropped, patterns deduplicated by (route, direction, stop
   sequence, boarding/alighting flags), times as varint deltas, big-endian uint32 stop arrays.
3. Times every phase and shows the counts, so the result can be compared with the desktop pipeline.

All columns are read by header name, never by position. `calendar.txt` in this feed starts with
`sunday`, not `monday`; reading it positionally was the bug that broke 1.1.

## What is NOT produced

`fares.pifr`, `geometry.bin`, the `foot/` GraphHopper pedestrian graph and `generation.manifest`.
Per `pipeline/transit/PACK.md`, geometry.bin's production encoding is not implemented yet and the
foot graph comes from a separate OSM build. So this is the timetable share of a pack, not a
shippable pack.

## Verified numbers (feed of 2026-12-30, host run of this same code)

324,868 trips, 7,964 patterns, 12,429,617 stop_times rows, 35,398 stops, 7,789 routes, 15 fares,
366,674 date_service rows, 31 regular days, coverage 2026-12-30 .. 2027-01-29, 532 quarantined trips
(all non-monotonic time order), SQLite integrity ok, file 58.7 MB.

Beyond the counts, the encoding was checked on a sample trip: decoding the varint `times` blob
reproduces the feed's arrival/departure values exactly, and the pattern's stop blob matches the
feed's stop order for that trip.

Host run time for the same code on one vCPU: 10.3 s total (shapes 0.8 s, small files 1.5 s, small
tables 3.1 s, stop_times + trips 4.7 s, index 0.3 s). Device numbers are the point of the app.

## Known differences and limits

- Trip ids are assigned in feed order; the desktop pipeline numbers them in lexicographic `trip_id`
  order. The format only needs dense ids and the reader does not depend on the order, but a
  byte-for-byte diff against a desktop-built file differs in that column (and in pattern ids).
- Peak memory is around 310 MB in the 1.0 measurement, above the phone's normal 256 MB heap, so the
  app needs largeHeap (it sets it) or a two-pass builder.
- `arrival_time`/`departure_time` empty at non-timepoint stops quarantines the whole trip, same as
  the desktop importer.
- The feed is regenerated daily and covers ~31 days, so the app needs an "update your data" state.

## Build

No Gradle. Needs an Android SDK (build-tools 35.0.0, platform android-35) and a JDK 17:

```
ANDROID_SDK_ROOT=$HOME/android-sdk JAVA_HOME=/path/to/jdk17 ./build.sh
```

Signing uses `$HOME/.android/debug.keystore` unless `DEBUG_KEYSTORE` points elsewhere, so the APK is
a debug-signed test build and cannot be published as a PocketIL release.

## Running the same code on a desktop

Compile `PackBuilder.java` with any JDBC SQLite driver and a small `PackBuilder.Db` implementation
over `java.sql.Connection`, then call `PackBuilder.build(zip, db, progress)`. That is how 1.2 was
checked before publishing; the harness itself is not in this folder.
