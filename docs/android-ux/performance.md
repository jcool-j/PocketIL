# Offline responsiveness checks

These are proposed acceptance targets for an entry-level Android phone with 2–3 GB RAM. A physical run is still required. Use a disposable test installation with the same local fixtures, power settings, display size and app variant for both revisions. Keep battery saver off for the baseline, allow the device to cool and record Android version and available RAM. Measure battery separately on hardware.

| Operation | Target for p90 | Measurement |
| --- | ---: | --- |
| Cold launch | 3,000 ms | Android launcher `TotalTime` after force-stop, including process startup |
| Activity and style | 3,000 ms | Launch of MainActivity within the test process until focus and an available MapLibre style |
| District | 1,500 ms | Camera move until the district building layer returns a rendered feature |
| District with markers | 2,000 ms | Same camera move until buildings and the expected business marker are observable |
| Suggestions | 700 ms | Hebrew editor change to matching suggestion rows, including the 250 ms debounce |
| IME results | 850 ms | Committed input through Android’s input connection until the eight matching rows are attached with the keyboard shown |

For each condition collect at least 20 independent samples. Sort them and take the value at position `ceil(0.9 × count)`, starting at one. Repeat on an installed regional data set to assess realistic density, keeping all user and map data local. Record misses, freezes and cancellations alongside successful timings. Avoid real user queries, account identifiers and precise coordinates in the record.

## Reproducible emulator comparison

The pull request job runs the actual launcher, map renderer and editor on an API 35 emulator with a synthetic district, eight-place SQLite fixture and simulated location. Its default screen is 720 × 1280 at 320 dpi. Compact mode uses 360 dpi, 1.4× text and the dark theme. The probes in `MapFlowTest` use elapsed time and poll the UI roughly every 100 ms. Style and search timings are upper-bound observations and include callback scheduling. The results probes measure row availability without inferring the exact frame a user saw. The same APK runs on each profile. A short run samples three cold launches and one observation for each other applicable metric. These samples only flag possible regressions.

Compare the two `timings.tsv` files from the updater installer evidence with the following command.

```sh
python3 ci/android/performance.py candidate/timings.tsv baseline/timings.tsv
```

The report contains timing labels and durations only. It flags a median increase exceeding 25% and at least 200 ms for investigation. Repeat on the same hardware before drawing conclusions. Hosted runner load, graphics emulation and cached files can affect results. Keep the test fixtures unchanged for comparable measurements. The installer smoke script changes emulator state and must never be run on a personal phone.

## Rendering and ranking checks

A dense viewport shows the nearest 32 businesses before completing the clustered source on a later frame. A small viewport needs one update. Artwork decoding and feature preparation run off the UI thread. Panning, disabling business markers or replacing offline data cancels the previous work. The full result, selection and address overlays remain separate. `ProgressiveMarkersTest` checks the preview and complete lists with 400 synthetic rows, empty and small viewports, and cancellation between frames. `SearchRankerTest` covers stable ordering and deduplication in the 100-candidate ranking pool. Check the map on the target handset with a dense local directory, including rapid pans, layer toggling and style reloads.

## Measurements from this branch

The timing script reports the number of samples per operation. With at least 20 it also prints nearest-rank p90 and flags a budget miss. Use one TSV header and combine only matching builds, profiles and conditions. A timeout is a failed run even if the remaining samples are fast.

Default profile, milliseconds. Only cold launch has three observations per run. The other cells are single observations.

| Revision and CI run | Cold launch | Style | District | With markers | Suggestions | IME |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [f95c144 baseline](https://github.com/jcool-j/PocketIL/actions/runs/53079974814) | 1692 | 1827 | 847 | 848 | 350 | 315 |
| [c3a4893 progressive markers](https://github.com/jcool-j/PocketIL/actions/runs/53080226797) | 2375 | 3092 | 1062 | 1088 | 470 | 439 |
| [cb14730 address search](https://github.com/jcool-j/PocketIL/actions/runs/53080357183) | 2432 | 3083 | 1469 | 1470 | 554 | 360 |
| [08a82e4 repeat](https://github.com/jcool-j/PocketIL/actions/runs/53111479557) | 1596 | 2018 | 605 | 761 | 442 | 337 |
| [5201eb8 reports](https://github.com/jcool-j/PocketIL/actions/runs/53111668684) | 1410 | 1487 | 619 | 656 | 457 | 351 |

Two style observations exceeded 3 seconds. Another run with the same rendering code was much faster. Monitor startup and dense pan latency on hardware before accepting the budget. Starting with ae5376a, the app waits for a nonempty business batch before requesting category artwork.

### Isolate ranking cost on the host

Use Java 17. Compile each revision in a separate checkout, keeping the same benchmark source, Kotlin runtime and heap. Alternate runs between revisions. Compare the identifier checksum as well as timings.

```sh
gradle :app:compileDebugKotlin
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib/2.1.20" -name 'kotlin-stdlib-2.1.20.jar' -print -quit)
java -Xmx320m -cp "app/build/tmp/kotlin-classes/debug:$stdlib" ci/android/RankBench.java
```

The median of three JVM medians fell from 1,006 to 287 microseconds for ranking 100 candidates and returning 20. The ordered ID checksum matched in all six runs. Each process warmed up 240 times and recorded 501 iterations. This excludes SQLite, keyboard debounce, Android and rendering. It cannot establish end-to-end search speed.

## Location and power checks

Compare the same phone and OS with identical permissions, display conditions and battery settings. Repeat comparable trips with the previous fixed guidance rate and the adaptive version. Use separate screen-on and screen-off runs of at least 30 minutes, unplugged. Record duration, aggregate battery change, app power estimate if available, missed alerts, stale fixes and deviation detection delays. Keep system traces, coordinates and trip details off shared systems. Repeat with battery saver enabled. See the [navigation checklist](../transit-validation.md).

Away from transitions the requested intervals are 8 seconds waiting, 4 riding and 3 walking. They shorten to 1 second near boarding or alighting and off course. Verify stationary boarding, time changes, a transfer, one vibration per alighting, reroutes and return to normal location use on stop. Provider behavior and battery savings require physical measurement.
