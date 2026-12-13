#!/usr/bin/env python3
"""Adapt only a disposable checkout; fail on source drift rather than guessing."""
from pathlib import Path
import sys


root = Path(sys.argv[1]).resolve()
if root.name != "pocketil-map-qa-build" or (root / ".git").exists():
    raise SystemExit("Expected a disposable pocketil-map-qa-build copy without .git")


def replace(path, old, new):
    text = path.read_text()
    if text.count(old) != 1:
        raise SystemExit(f"Expected exactly one CI insertion point in {path.name}: {old!r}")
    path.write_text(text.replace(old, new, 1))


gradle = root / "app/build.gradle.kts"
replace(gradle, "    defaultConfig {", '    defaultConfig {\n        ndk { abiFilters += "x86_64" }')
replace(gradle, "            isEnable = true", "            isEnable = false")
src = root / "app/src/main/java/io/github/jcool_j/pocketil"
activity = src / "MainActivity.kt"
replace(activity, "\n        mapController.setup()", """
        val ciScene = intent.getStringExtra("pocketil_ci_scene")
        mapController.ciScene = ciScene
        if (ciScene == "nav") mapController.ciOnReady = {
            showGuidanceChrome()
            io.github.jcool_j.pocketil.map.CiNavQa.start(this, mapController, guidanceView)
        }
        if (ciScene == "search") mapController.ciOnReady = {
            io.github.jcool_j.pocketil.map.CiSearchQa.verifyDirectory(directory)
            io.github.jcool_j.pocketil.map.CiSearchQa.start(searchBox,
                { directory.isReady },
                { resultsScroll.visibility == android.view.View.VISIBLE })
        }
        mapController.setup()""")
# Retain the real chrome and data loading, but skip non-deterministic permission
# prompts, network checks and last-known camera jumps in this QA-only APK.
replace(activity, "\n        locationController.start()", "\n        if (ciScene == null) locationController.start()")
replace(activity, "\n        maybeAutoCheckUpdates()", "\n        if (ciScene == null) maybeAutoCheckUpdates()")
controller = src / "map/MapController.kt"
replace(controller, "    fun setup() {", "    var ciScene: String? = null\n    var ciOnReady: (() -> Unit)? = null\n\n    fun setup() {")
replace(controller, "            styleManager.apply(m)", """            val scene = ciScene
            if (scene != null) CiMapQa.observe(mapView, m, scene, ciOnReady)
            styleManager.apply(m)""")
replace(controller, "            m.moveCamera(CameraUpdateFactory.newLatLngZoom(refPoint(), 7.0))",
        """            if (scene == null) m.moveCamera(CameraUpdateFactory.newLatLngZoom(refPoint(), 7.0))
            else CiMapQa.moveCamera(m, scene)""")
