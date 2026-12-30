# PocketIL Transit Test (on-device GTFS -> real pack format)

A standalone Android app that measures the "download the official GTFS on the phone and build the
pack locally" design. It is **not** part of the PocketIL app: separate package id
`io.github.jcool_j.pocketil.gtfstest`, no shared code, no Gradle module, so it installs alongside
PocketIL and can be deleted without touching it.

Version 1.1 (versionCode 2) builds the app's real transit timetable: `timetable.sqlite`, schema 3.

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

## What is NOT produced

`fares.pifr`, `geometry.bin`, the `foot/` GraphHopper pedestrian graph and `generation.manifest`.
Per `pipeline/transit/PACK.md`, geometry.bin's production encoding is not implemented yet and the
foot graph comes from a separate OSM build. So this is the timetable share of a pack, not a
shippable pack.

## Reference numbers (feed of 2026-12-30, same rules, computed on the host)

324,868 trips written, 7,964 patterns, 12,429,617 stop_times rows, 366,674 date_service rows,
532 quarantined trips, coverage 2026-12-30 .. 2027-01-29, 35,398 stops, 7,790 routes.

Device run of 1.0 (same phone, parsing only, no SQLite): download 140 s at 1.05 MB/s, processing
13.7 s, peak heap 312 MB, test pack 130 MB.

## Known differences and limits

- Trip ids are assigned in feed order; the desktop pipeline numbers them in lexicographic `trip_id`
  order. The format only needs dense ids and the reader does not depend on the order, but a
  byte-for-byte diff against a desktop-built file differs in that column (and in pattern ids).
- Peak memory is around 310 MB, above the phone's normal 256 MB heap, so the app needs largeHeap
  (it sets it) or a two-pass builder.
- `arrival_time`/`departure_time` can be empty at non-timepoint stops; such a trip is quarantined
  here. The desktop importer does the same, so counts should match, but the reason counts differ.
- The feed is regenerated daily and covers ~31 days, so the app needs an "update your data" state.

## Build

No Gradle. Needs an Android SDK (build-tools 35.0.0, platform android-35) and a JDK 17:

```
ANDROID_SDK_ROOT=$HOME/android-sdk JAVA_HOME=/path/to/jdk17 ./build.sh
```

Signing uses `$HOME/.android/debug.keystore` unless `DEBUG_KEYSTORE` points elsewhere, so the APK is
a debug-signed test build and cannot be published as a PocketIL release.

## State

1.1 built and signed 2026-12-30; the date/time helpers were unit-tested on the JVM and the SQLite
write path has only been exercised on a device by hand (see the release notes in the private
`instinct-builds` repo). Nothing here is merged, released or published from PocketIL.
