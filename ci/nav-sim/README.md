# Emulator navigation simulation: feasibility

Status: graph side proven, UI driving not built.

Proven locally (2026-12-10): `make_tiny_osm.py` writes a 36-node street grid; the
repo's own `pipeline/routing` `BuildGraph` (GraphHopper 9.1, CH profile "car") turns
it into a valid graph in ~3 s, 8 MB. No network, no Geofabrik extract.

What a full simulation still needs (each is separate work, none attempted):
1. CI step: build graph with `mvn exec:java` (Java 17), zip as `files/israel_routing/`,
   push with `adb shell run-as ... ` like the map and db fixtures in `capture.sh`.
2. A fixture directory DB row inside the grid, and the fixture PMTiles covering it.
3. A QA-only scene (like `CiMapQa.kt`, applied by `prepare_debug.py`) that requests a route
   and feeds NavigationSession fixes along the polyline, because the production
   `MainActivity` guidance methods are private and no debug hook should ship.
4. `adb emu geo fix` can drive the real GPS provider instead of step 3, but needs UI taps
   (place card -> route -> start) whose coordinates are only known from screenshots.
Risk: every failed run on the QA branch emails the user, so iterate locally first;
the sandbox has no emulator, so item 3/4 can only be debugged in CI.

## Emulator scene

The `qa/nav-sim` branch adds a navigation scene to map screenshot QA. The
workflow checks out a pinned `ui/integration` revision and patches only a
throwaway x86_64 debug build. After a verified MapLibre frame, it draws a
route on the synthetic grid, feeds fixes to the guidance engine, triggers a
reroute, resumes guidance, and verifies arrival. The five `nav-*.png` images
and `nav-sim.txt` are saved alongside the two map captures. No real GPS,
production data pack, release APK, or signing secrets are used.

Rebuild the synthetic graph with `make_tiny_osm.py grid.osm 31.4814 34.9105`
and the repository's `BuildGraph` (GraphHopper 9.1, JDK 17), then zip the
resulting graph files at the archive root. The dedicated navigation tiles use the same generated street grid as the
routing graph. The overview and street smoke-test captures keep their
original independent map fixture.
