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
