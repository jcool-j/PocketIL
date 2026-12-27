# Reading the road network

[Issue #14](https://github.com/jcool-j/PocketIL/issues/14) asks for fast visual separation of major roads. In the [Play listing for Maps](https://play.google.com/store/apps/details?id=com.google.android.apps.maps&hl=en) the driving examples show a saturated route on a quiet base. The wide place example shows cool pale streets. The layer picker darkens the underlying map with a scrim. None identifies OpenMapTiles classes or provides matching day and night highway samples. [Google's March 2026 driving overview](https://blog.google/products-and-platforms/products/maps/ask-maps-immersive-navigation/) describes drawing attention to features needed for the next turn. PocketIL has no equivalent source for live lane, signal or traffic conditions.

The design keeps the blue navigation path and its white border above a cooler background. Orange and yellow distinguish major roads as in PocketIL 0.7.4. The dark pair has less luminance than the daylight pair. Primary roads are narrower than motorways and wider than secondary roads. Motorway and trunk share a treatment as before, as do secondary and tertiary. Local road widths, minimum zoom, label rules, parks, buildings, water and licensing are unchanged.

| Class | #13 day | Revised day | #13 night | Revised night |
| --- | --- | --- | --- | --- |
| Motorway and trunk | `#bccede` | `#fca94c` | `#8199ab` | `#d5844b` |
| Primary | `#d4e1e9` | `#fdd663` | `#667e90` | `#968748` |
| Secondary and tertiary | `#ffffff` | `#ffffff` | `#425361` | `#425361` |

## Reproducing the comparison

The [baseline run](https://github.com/jcool-j/PocketIL/actions/runs/52113860980) at 20e9301 adds instrumentation to #13 with identical app code. Its [artifact](https://github.com/jcool-j/PocketIL/actions/runs/52113860980/artifacts/17978536465) has the six original PNGs and two TSVs. The Android PR workflow runs the same cameras again with each style change. In the artifact, compare `roads-light-{9,12,15}.png` and `roads-dark-{9,12,15}.png`. The numbers correspond to zoom 9.5, 12.5 and 15.5. Compare at original size. Resizing can hide thin lines.

The [test generator](../../app/src/test/fixtures/build_road_sample.py) builds three fictional vector tiles. It repeats road positions in screen space. The emulator stages this fixture only after the ordinary directory, routing and installer checks. MainActivity opens the file through its normal local MapLibre source with Wi-Fi and mobile data disabled. The cameras use 720 × 1280 pixels at 320 dpi. The five lines run from motorway at the top to tertiary at the bottom. All five appeared in every baseline capture. Seven local streets appeared at street scale only.

[RoadHierarchyTest](../../app/src/androidTest/java/io/github/jcool_j/pocketil/RoadHierarchyTest.kt) checks the rendered feature classes and reads the line centers at x = 440 px, y = 432, 544, 656, 768 and 880 px. In the baseline those points matched the old fill values in the table at all three zooms. The revised test logs measured colors in the TSVs. The distance between the two warm classes in CIELAB (ΔE76, D65) calculated from the style values increases from 8.3 to 24.4 in light mode and from 10.4 to 30.6 in dark mode. The minimum of 20 in the tests is a local regression threshold chosen to catch the previous palette. The metric cannot establish perception for every driver or display. The companion host test checks ordered widths at every interpolation stop so color is only one cue.

The controlled sample cannot establish legibility at complex interchanges, actual road coverage in the full package, or performance on lower-end phones. A physical-device review of dense routes in both themes remains useful.
