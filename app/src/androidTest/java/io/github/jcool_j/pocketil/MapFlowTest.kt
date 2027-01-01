package io.github.jcool_j.pocketil

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.ResultsViewport
import org.junit.Test
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.sources.GeoJsonSource
import java.io.File
import kotlin.math.abs

/** Runs against the fixture installed by the disposable emulator script. */
class MapFlowTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val compact = InstrumentationRegistry.getArguments().getString("sample") == "compact"

    private fun await(label: String, condition: () -> Boolean) {
        repeat(100) {
            var done = false
            driver.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(100)
        }
        if (::content.isInitialized) runCatching { capture("timeout") }
        error("Timed out waiting for $label")
    }

    // Only synthetic fixtures. Keep all identifiers, coordinates and text out of timings.
    private fun timing(operation: String, start: Long) {
        val elapsed = SystemClock.elapsedRealtime() - start
        val profile = if (compact) "compact" else "default"
        File(driver.targetContext.filesDir, "timings.tsv").appendText("$profile\t$operation\t$elapsed\n")
    }

    private lateinit var content: android.view.ViewGroup
    private lateinit var map: MapLibreMap
    private val measurements by lazy { File(driver.targetContext.filesDir, "layout.tsv") }

    // Record actual clipped bounds of the fixture controls, never user data.
    private fun capture(name: String) {
        driver.waitForIdleSync()
        // The SwiftShader surface can trail Android's View layout by several frames.
        SystemClock.sleep(750)
        val bitmap = checkNotNull(driver.uiAutomation.takeScreenshot())
        File(driver.targetContext.filesDir, "$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
        val lines = StringBuilder()
        driver.runOnMainSync {
            content.descendants.filter { it.isShown }.forEach { v ->
                val label = when (v) {
                    is EditText -> "input"
                    is ResultsViewport -> "results"
                    is MapView -> "map"
                    is io.github.jcool_j.pocketil.ui.MapSearchBar -> "search bar"
                    is android.widget.HorizontalScrollView -> "strip"
                    else -> v.contentDescription?.takeIf { v.isClickable } ?: return@forEach
                }
                val rect = Rect()
                val visible = v.getGlobalVisibleRect(rect)
                lines.appendLine(listOf(name, label, v.width, v.height, visible, rect.left, rect.top,
                    rect.right, rect.bottom, v.resources.displayMetrics.density).joinToString("\t"))
            }
        }
        measurements.appendText(lines.toString())
        if (::map.isInitialized) {
            val snapshot = StringBuilder()
            driver.runOnMainSync {
                val viewport = android.graphics.RectF(0f, 0f, content.width.toFloat(), content.height.toFloat())
                val counts = listOf("building", "road-label-major", "road-label-minor", "biz-points",
                    "biz-selected", "biz-point-label", "biz-clusters", "result-pin-label", "biz-point-icons")
                    .map { map.queryRenderedFeatures(viewport, it).size }
                // A populated source, a placed symbol and visible pixels are
                // different checks. Record only counts for the fixture.
                val businesses = map.style?.getSourceAs<GeoJsonSource>("businesses")
                    ?.querySourceFeatures(null)?.size ?: -1
                snapshot.appendLine((listOf(name, map.cameraPosition.zoom) + counts + businesses).joinToString("\t"))
            }
            File(driver.targetContext.filesDir, "renderer.tsv").appendText(snapshot.toString())
        }
    }

    /** Read the native map frame too. This excludes Android overlays, so
     * a hidden label can be distinguished from a sheet covering the label. */
    private fun captureMapFrame(name: String) {
        val ready = java.util.concurrent.CountDownLatch(1)
        var frame: Bitmap? = null
        driver.runOnMainSync {
            map.snapshot { image ->
                frame = image
                ready.countDown()
            }
        }
        check(ready.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "No MapLibre frame for $name" }
        val bitmap = checkNotNull(frame)
        File(driver.targetContext.filesDir, "$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }

    private fun checkAbout() {
        fun revealLabel(text: String): TextView {
            var view: TextView? = null
            await(text) {
                view = content.descendants.filterIsInstance<TextView>().firstOrNull {
                    it.isShown && it.text.toString() == text && it.height > 0
                }
                view != null
            }
            val target = checkNotNull(view)
            driver.runOnMainSync {
                target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height), true)
            }
            await("unclipped $text") {
                val bounds = Rect()
                target.getGlobalVisibleRect(bounds) && bounds.height() == target.height && bounds.width() == target.width
            }
            return target
        }
        touch(revealLabel("אודות PocketIL"))
        revealLabel("תומכים ב־PocketIL ☕")
        val button = revealLabel("תמיכה בפיתוח")
        capture("about")

        // Intercept the handoff. Never open a live donation page on the test device.
        val monitor = object : Instrumentation.ActivityMonitor() {
            @Volatile var observed: Intent? = null
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
                observed = Intent(intent)
                return Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null)
            }
        }
        driver.addMonitor(monitor)
        try {
            touch(button)
            await("external support link") { monitor.observed != null }
            val outgoing = checkNotNull(monitor.observed)
            check(outgoing.action == Intent.ACTION_VIEW && outgoing.hasCategory(Intent.CATEGORY_BROWSABLE))
            check(outgoing.selector?.hasCategory(Intent.CATEGORY_APP_BROWSER) == true)
            check(outgoing.dataString == "https://buymeacoffee.com/pocketil" && outgoing.extras == null)
        } finally {
            driver.removeMonitor(monitor)
        }
        driver.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        revealLabel("מפות ונתוני אופליין")
    }

    private fun touch(view: View, dy: Float = 0f, point: PointF? = null) {
        val startAt = PointF()
        driver.runOnMainSync {
            if (point == null) {
                // A rotated View's transformed origin can be its bottom-right
                // corner. Its visible bounds still describe the real target.
                val rect = Rect()
                check(view.getGlobalVisibleRect(rect)) { "No visible target: ${view.contentDescription}" }
                startAt.set(rect.exactCenterX(), rect.exactCenterY())
            } else {
                val pos = IntArray(2)
                view.getLocationOnScreen(pos)
                startAt.set(pos[0] + point.x, pos[1] + point.y)
            }
        }
        val x = startAt.x
        val y = startAt.y
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, at: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, at, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            driver.sendPointerSync(event)
            event.recycle()
            SystemClock.sleep(20)
        }
        send(MotionEvent.ACTION_DOWN, y)
        if (dy != 0f) for (step in 1..8) send(MotionEvent.ACTION_MOVE, y + dy * step / 8)
        send(MotionEvent.ACTION_UP, y + dy)
    }

    /** Inject the whole gesture through Android. MapLibre checks the span
     * change per event millisecond before it starts a pinch. Use a 60 Hz
     * sample clock independent of SwiftShader and instrumentation latency. */
    private fun pinchToWiderArea(view: View, y: Float) {
        val t = SystemClock.uptimeMillis() - 320L
        val pointers = Array(2) { index -> MotionEvent.PointerProperties().apply {
            id = index
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val points = Array(2) { MotionEvent.PointerCoords().apply { this.y = y; pressure = 1f; size = 1f } }
        fun send(action: Int, count: Int, spread: Float, elapsed: Long) {
            points[0].x = view.width * (0.5f - spread)
            points[1].x = view.width * (0.5f + spread)
            val event = MotionEvent.obtain(t, t + elapsed, action, count, pointers, points,
                0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                check(driver.uiAutomation.injectInputEvent(event, true)) { "Failed to inject pinch sample" }
            } finally {
                event.recycle()
            }
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, .33f, 0)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, .33f, 16)
        for (step in 1..6) send(MotionEvent.ACTION_MOVE, 2, .33f - .03f * step, 16L + 16L * step)
        // Pause with both fingers down to keep inertial zoom out of the pan test.
        send(MotionEvent.ACTION_MOVE, 2, .15f, 256)
        send(MotionEvent.ACTION_POINTER_UP or second, 2, .15f, 272)
        send(MotionEvent.ACTION_UP, 1, .15f, 288)
    }

    private fun selectedIds(mapView: MapView): Set<Long> {
        val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
        return map.queryRenderedFeatures(frame, "biz-selected")
            .mapNotNull { it.getNumberProperty("place_id")?.toLong() }.toSet()
    }

    private fun selectedInMap(place: Place, input: EditText, mapView: MapView): Boolean {
        if (selectedIds(mapView) != setOf(place.id)) return false
        val bounds = Rect()
        if (!input.getGlobalVisibleRect(bounds)) return false
        val top = bounds.bottom
        val close = content.descendants.firstOrNull {
            it.isShown && it.contentDescription == "סגירת כרטיס מקום"
        } ?: return false
        if (!close.getGlobalVisibleRect(bounds)) return false
        val marker = map.projection.toScreenLocation(LatLng(place.lat, place.lon))
        val clearance = 16 * mapView.resources.displayMetrics.density
        return marker.x in clearance..(mapView.width - clearance) &&
            marker.y in (top + clearance)..(bounds.top - 2 * clearance)
    }

    /** Reopen the exact map, query and scrolled list after choosing a later
     * result. The eight businesses all have the same city in the test DB. */
    private fun checkSearchRoundTrip(
        activity: MainActivity, mapView: MapView, input: EditText, sheet: ResultsViewport,
        tapLabel: (String) -> Unit, back: () -> Unit,
    ) {
        val query = "תל אביב"
        val rows = sheet.getChildAt(1) as android.widget.ScrollView
        val log = File(driver.targetContext.filesDir, "search-state.tsv")
        log.writeText("state\tquery\tstage\theight\tscrollY\tzoom\trows\tdensity\tpadding\tpin_ids\n")
        fun businesses() = sheet.descendants.filter { it.tag is Place }.toList()
        fun pinIds(): Set<Long> {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            return map.queryRenderedFeatures(frame, "result-pins")
                .mapNotNull { it.getNumberProperty("place_id")?.toLong() }.toSortedSet()
        }
        fun samePins() = pinIds() == businesses().map { (it.tag as Place).id }.toSet()
        fun record(state: String) {
            var line = ""
            driver.runOnMainSync {
                line = listOf(state, input.text, sheet.stage, sheet.height, rows.scrollY,
                    map.cameraPosition.zoom, businesses().size, input.resources.displayMetrics.density,
                    map.cameraPosition.padding?.joinToString(","), pinIds().joinToString(",")).joinToString("\t")
            }
            log.appendText("$line\n")
        }
        fun areaAction() = content.descendants.filterIsInstance<TextView>().firstOrNull {
            it.isShown && it.text.toString() == "חפש באזור הזה"
        }
        fun keyboard() = input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
        touch(input)
        await("focused editor and system keyboard") { input.hasFocus() && keyboard() }
        await("local history") { sheet.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == "סופר"
        } }
        capture("history")
        val imeStart = SystemClock.elapsedRealtime()
        driver.runOnMainSync {
            check(input.onCreateInputConnection(EditorInfo())?.commitText(query, 1) == true)
        }
        await("eight Hebrew matches") { businesses().size == 8 && !sheet.docked && keyboard() }
        timing("ime_results", imeStart)
        capture("hebrew")
        back()
        await("IME dismissed and same query docked") {
            !keyboard() && !input.hasFocus() && sheet.docked && businesses().size == 8 && input.text.toString() == query
        }
        SystemClock.sleep(650)
        capture("query_docked")
        record("docked")
        var zoom = 0.0
        var mapY = 0f
        driver.runOnMainSync {
            zoom = map.cameraPosition.zoom
            val bounds = Rect()
            check(sheet.getGlobalVisibleRect(bounds))
            val sheetTop = bounds.top
            check(input.getGlobalVisibleRect(bounds))
            mapY = (bounds.bottom + sheetTop) / 2f
        }
        // Use the same rendered geometry the user touches. Select an interior
        // pin, away from the toolbar, map controls and sheet.
        await("all eight result pins rendered") { samePins() }
        lateinit var pinned: Place
        lateinit var tap: PointF
        lateinit var beforePin: LatLng
        driver.runOnMainSync {
            beforePin = checkNotNull(map.cameraPosition.target)
            val candidate = businesses().map {
                val row = it.tag as Place
                row to map.projection.toScreenLocation(LatLng(row.lat, row.lon))
            }.filter { (_, p) -> p.x in (mapView.width * .25f)..(mapView.width * .75f) }
                .minBy { (_, p) -> abs(p.y - mapY) }
            pinned = candidate.first
            tap = candidate.second
        }
        touch(mapView, point = tap)
        await("tapped pin opens its own business without zooming") {
            !sheet.isShown && abs(map.cameraPosition.zoom - zoom) < .01 &&
                selectedInMap(pinned, input, mapView) && content.descendants.filterIsInstance<TextView>()
                    .any { it.isShown && it.text.toString() == pinned.name }
        }
        capture("pin_card")
        back()
        await("Back from a map result preserves the dock and removes the highlight") {
            sheet.isShown && sheet.docked && input.text.toString() == query && samePins() &&
                selectedIds(mapView).isEmpty() && abs(map.cameraPosition.zoom - zoom) < .01 &&
                beforePin.distanceTo(checkNotNull(map.cameraPosition.target)) < 2.0
        }
        record("pin_return")
        pinchToWiderArea(mapView, mapY)
        await("two-finger zoom changed") { map.cameraPosition.zoom < zoom - .2 }
        await("search this area after pinch") { areaAction() != null }
        record("pinch")
        lateinit var center: LatLng
        driver.runOnMainSync { center = checkNotNull(map.cameraPosition.target) }
        touch(mapView, dy = 73f, point = PointF(mapView.width * .64f, mapY))
        await("pan with results still docked") {
            center.distanceTo(checkNotNull(map.cameraPosition.target)) > 10 && areaAction() != null && sheet.docked
        }
        capture("pan")
        record("pan")
        tapLabel("חפש באזור הזה")
        await("filtered visible area") {
            areaAction() == null && sheet.docked && sheet.heading.text.contains("באזור המוצג") &&
                businesses().size >= 5 && input.text.toString() == query
        }
        await("visible-area rows and pins match") { samePins() }
        capture("area")
        record("area")
        touch(rows, -150f, PointF(rows.width * .56f, rows.height * .68f))
        await("expanded from a result") { sheet.stage == ResultsViewport.Stage.FULL && sheet.isShown }
        capture("expanded")
        val count = businesses().size
        val filter = sheet.descendants.filterIsInstance<TextView>().first { it.isShown && it.text.toString() == "עם טלפון" }
        touch(filter)
        await("local phone filter") { businesses().size in 1 until count && businesses().all {
            !(it.tag as Place).phone.isNullOrBlank()
        } }
        await("phone filter changes the pins as well as the rows") { samePins() }
        record("filtered")
        capture("filtered")
        touch(filter)
        await("all area results restored") { businesses().size == count && !filter.isSelected }
        await("all pins restored") { samePins() }
        touch(rows, -380f, PointF(rows.width * .65f, rows.height * .80f))
        var previous = -1
        var stable = 0
        await("fling settled beyond first row") {
            stable = if (previous == rows.scrollY && rows.scrollY > 0) stable + 1 else 0
            previous = rows.scrollY
            stable >= 5
        }
        val previousHeight = sheet.height
        val previousStage = sheet.stage
        val offset = rows.scrollY
        lateinit var later: View
        lateinit var camera: org.maplibre.android.camera.CameraPosition
        driver.runOnMainSync {
            camera = map.cameraPosition
            later = businesses().drop(3).last { v ->
                val bounds = Rect()
                v.getGlobalVisibleRect(bounds) && bounds.height() == v.height
            }
        }
        val place = later.tag as Place
        record("before_open")
        capture("scrolled")
        touch(later)
        await("later business opened") {
            !sheet.isShown && content.descendants.filterIsInstance<TextView>().any {
                it.isShown && it.text.toString() == place.name
            }
        }
        await("scrolled selection above the card") {
            abs(map.cameraPosition.zoom - 16.0) < .01 && selectedInMap(place, input, mapView)
        }
        capture("later_place")
        back()
        await("Back restores the same query, row, scroll, stage, height and camera") {
            sheet.isShown && sheet.docked && !keyboard() && input.text.toString() == query &&
                sheet.stage == previousStage && sheet.height == previousHeight && rows.scrollY == offset &&
                later.isShown && later.getGlobalVisibleRect(Rect()) &&
                abs(camera.zoom - map.cameraPosition.zoom) < .01 &&
                checkNotNull(camera.target).distanceTo(checkNotNull(map.cameraPosition.target)) < 2.0
        }
        await("Back restores the pin set") { samePins() && selectedIds(mapView).isEmpty() }
        capture("restored")
        record("restored")
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        await("wide results on RTL side") { mapView.width > mapView.height && sheet.isShown && sheet.sidePanel &&
            sheet.width <= mapView.width / 2 && sheet.left >= mapView.width / 2 && input.text.toString() == query }
        capture("results_wide")
        tapLabel("סגירת התוצאות")
        await("close clears result context") { !sheet.isShown && input.text.isNullOrEmpty() && !keyboard() }
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        await("back to portrait after search") { mapView.width < mapView.height && input.isShown }
    }

    @Test fun searchDrawerBusinessAndDirectTap() {
        if (!compact) File(driver.targetContext.filesDir, "timings.tsv").writeText("profile\toperation\tms\n")
        val launchStart = SystemClock.elapsedRealtime()
        val activity = driver.startActivitySync(Intent(driver.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val root = checkNotNull(activity.findViewById<android.view.ViewGroup>(android.R.id.content))
        content = root
        if (!compact) measurements.writeText("screen\tcontrol\twidth\theight\tvisible\tleft\ttop\tright\tbottom\tdensity\n")
        val mapView = root.descendants.filterIsInstance<MapView>().first()
        val input = root.descendants.filterIsInstance<EditText>().first()
        val sheet = root.descendants.filterIsInstance<ResultsViewport>().first()
        fun close() = root.descendants.firstOrNull { it.isShown && it.contentDescription == "סגירת כרטיס מקום" }
        var ready: MapLibreMap? = null
        driver.runOnMainSync { mapView.getMapAsync { ready = it } }
        await("map") { ready != null && mapView.width > 0 }
        map = checkNotNull(ready)
        if (!compact) File(driver.targetContext.filesDir, "renderer.tsv")
            .writeText("screen\tzoom\tbuildings\tmajor_labels\tminor_labels\tmarkers\tselected\tbusiness_labels\tclusters\tresult_labels\tbusiness_icons\tloaded_business_features\n")
        check(sheet.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        val locate = root.descendants.first { it.contentDescription == "המיקום שלי" }
        val layers = root.descendants.first { it.contentDescription == "שכבות מפה" }
        fun visibleControls(): Boolean {
            val a = android.graphics.Rect()
            val b = android.graphics.Rect()
            return locate.isShown && locate.isClickable && locate.getGlobalVisibleRect(a) &&
                a.width() == locate.width && a.height() == locate.height &&
                a.width() >= 48 * locate.resources.displayMetrics.density &&
                layers.getGlobalVisibleRect(b) && !android.graphics.Rect.intersects(a, b)
        }
        fun back() = driver.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        fun tapLabel(label: String) {
            var target: View? = null
            await("visible $label") {
                target = root.descendants.firstOrNull {
                    it.isShown && it.isEnabled && it.getGlobalVisibleRect(Rect()) &&
                        (it.contentDescription == label || (it as? TextView)?.text?.toString() == label)
                }
                target != null
            }
            touch(checkNotNull(target))
        }

        await("style and active activity") { map.style != null && root.hasWindowFocus() }
        timing("activity_style", launchStart)
        await("GPS fix") { map.locationComponent.isLocationComponentActivated &&
            map.locationComponent.lastKnownLocation?.let { abs(it.latitude - 32.0856) < .0005 } == true }
        check(!input.hasFocus() && input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == false)
        val night = activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        check(compact == (night == android.content.res.Configuration.UI_MODE_NIGHT_YES))
        val attribution = checkNotNull(mapView.findViewWithTag<View>("attrView"))
        fun creditsVisible(): Boolean {
            val bounds = Rect()
            val min = 48 * attribution.resources.displayMetrics.density
            return attribution.isShown && attribution.isClickable && attribution.getGlobalVisibleRect(bounds) &&
                bounds.width() >= min && bounds.height() >= min && bounds.width() == attribution.width &&
                bounds.height() == attribution.height
        }
        await("visible controls and credits") { visibleControls() && creditsVisible() }
        val mapStart = SystemClock.elapsedRealtime()
        driver.runOnMainSync {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(32.081, 34.781), 15.8))
        }
        await("district buildings rendered") {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            abs(map.cameraPosition.zoom - 15.8) < .01 &&
                map.queryRenderedFeatures(frame, "building").isNotEmpty()
        }
        timing("district", mapStart)
        fun nearbyIds(): Set<Long> {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            return map.queryRenderedFeatures(frame, "biz-points").map {
                check(!it.hasProperty("point_count")) { "A cluster was also drawn as a business" }
                it.getNumberProperty("place_id").toLong()
            }.toSet()
        }
        await("local business at the district center") { 1L in nearbyIds() }
        timing("district_markers", mapStart)
        capture(if (compact) "compact" else "home")
        captureMapFrame(if (compact) "native_compact" else "native_home")
        touch(layers)
        await("layers switch") { root.descendants.any { it.isShown && it is android.widget.Switch } }
        capture(if (compact) "compact_layers" else "layers")
        val toggle = root.descendants.filterIsInstance<android.widget.Switch>().first { it.isShown }
        val original = toggle.isChecked
        touch(toggle)
        await("toggle local markers") { toggle.isChecked != original && nearbyIds().isEmpty() }
        if (!compact) {
            capture("layers_off")
            captureMapFrame("native_off")
        }
        touch(toggle)
        await("restore markers") { toggle.isChecked == original && 1L in nearbyIds() }
        back()
        await("layers dismissed") { visibleControls() }
        if (compact) {
            // Tap the restored point on the actual dark map before any search
            // or selection can add a second marker at these coordinates.
            await("night map ready for first tap") {
                root.hasWindowFocus() && 1L in nearbyIds() && selectedIds(mapView).isEmpty()
            }
            touch(mapView)
            await("night marker opens its own place") {
                close() != null && selectedIds(mapView) == setOf(1L) &&
                    root.descendants.filterIsInstance<TextView>().any {
                        it.isShown && it.text.toString() == "סופר פארם תל אביב"
                    }
            }
            capture("compact_marker")
            back()
            await("night map after Back") {
                close() == null && selectedIds(mapView).isEmpty() && 1L in nearbyIds() && visibleControls()
            }
            capture("compact_return")
            driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            await("compact wide") { mapView.width > mapView.height }
            capture("compact_wide")
            driver.runOnMainSync { activity.finish() }
            return
        }
        tapLabel("מפות ונתוני אופליין")
        await("offline shortcut opens the data page") { root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "נתוני אופליין" } }
        back()
        back()
        await("map after shortcut") { visibleControls() && input.isShown }
        tapLabel("הגדרות")
        await("offline settings link") { root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "מפות ונתוני אופליין" } }
        capture("settings")
        checkAbout()
        tapLabel("מפות ונתוני אופליין")
        capture("offline")
        back()
        back()
        await("map after settings") { visibleControls() }
        tapLabel("שמורים")
        capture("saved")
        back()
        await("map after saved") { visibleControls() }
        driver.runOnMainSync {
            check(abs(map.cameraPosition.zoom - 15.8) < .01)
            check(LatLng(32.081, 34.781).distanceTo(checkNotNull(map.cameraPosition.target)) < 2.0)
        }
        touch(input)
        val searchStart = SystemClock.elapsedRealtime()
        driver.runOnMainSync { input.setText("סופר") }
        await("suggestions") { sheet.descendants.filterIsInstance<TextView>().any { it.text.contains("סופר דוד") } }
        timing("suggestions", searchStart)
        capture("search")
        driver.runOnMainSync { input.onEditorAction(EditorInfo.IME_ACTION_SEARCH) }
        val handle = sheet.getChildAt(0)
        // Docking can precede the last IME inset animation and search layout.
        var lastFrame = android.graphics.Rect()
        var stableFrames = 0
        await("stable docked results") {
            val frame = android.graphics.Rect()
            val readyToDrag = sheet.docked && sheet.height > 150 && sheet.hasWindowFocus() &&
                sheet.stage == ResultsViewport.Stage.HALF && !sheet.isLayoutRequested &&
                input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == false &&
                handle.getGlobalVisibleRect(frame) && frame.height() == handle.height
            stableFrames = if (readyToDrag && frame == lastFrame) stableFrames + 1 else 0
            lastFrame = frame
            stableFrames >= 6
        }
        await("location above results") { visibleControls() && locate.y + locate.height <= sheet.top }
        capture("results")
        check(sheet.top > input.height)
        val initial = sheet.height
        touch(handle, 125f)
        await("collapse") { sheet.stage == ResultsViewport.Stage.PEEK && sheet.height < initial }
        capture("collapsed")
        touch(handle, -125f)
        await("reopen") { sheet.stage == ResultsViewport.Stage.HALF && sheet.height == initial }
        val name = sheet.descendants.filterIsInstance<TextView>().first { it.text.contains("סופר") }
        touch(name)
        await("business") { close() != null && !sheet.isShown && abs(map.cameraPosition.zoom - 16) < .01 }
        await("location with place card") { visibleControls() }
        capture("business")
        tapLabel(name.text.toString())
        await("listed hours") { root.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == "שעות פתיחה במאגר" && it.getGlobalVisibleRect(Rect())
        } }
        capture("details")
        fun fullTarget(view: View): Boolean {
            val bounds = Rect()
            val minimum = 48 * view.resources.displayMetrics.density
            return view.isShown && view.getGlobalVisibleRect(bounds) &&
                bounds.height() == view.height && bounds.width() == view.width &&
                bounds.height() >= minimum && bounds.width() >= minimum
        }
        await("last phone row fits without scrolling") {
            root.descendants.any { it.contentDescription?.startsWith("טלפון: ") == true && fullTarget(it) }
        }
        tapLabel("שמירת מקום")
        await("saved in the offline card") { root.descendants.any {
            it.isShown && it.contentDescription == "הסרה מהמקומות השמורים"
        } }
        touch(checkNotNull(close()))
        await("close restores same row") {
            close() == null && name.isShown && sheet.docked && sheet.stage == ResultsViewport.Stage.HALF &&
                !sheet.isLayoutRequested && sheet.height == initial
        }
        touch(name)
        await("reopen business") { close() != null && !sheet.isShown }
        driver.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await("system back restores results") { close() == null && name.isShown && sheet.docked }
        driver.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await("leave results") { !sheet.isShown && close() == null && input.text.isNullOrEmpty() }
        checkSearchRoundTrip(activity, mapView, input, sheet, ::tapLabel, ::back)
        // Keep the production style, backed by the tiny offline fixture.
        // Wait for the zoom to settle before projecting the second camera move.
        await("offline style") { map.style != null }
        // Pan away from the current fix while keeping the blue dot in view.
        // Tap the physical target, so an overlapping bar cannot pass this check.
        lateinit var fix: LatLng
        await("active MapLibre location and visible controls") {
            val component = map.locationComponent
            val point = if (component.isLocationComponentActivated && component.isLocationComponentEnabled)
                component.lastKnownLocation else null
            if (point != null) fix = LatLng(point.latitude, point.longitude)
            point != null && visibleControls()
        }
        val offset = LatLng(fix.latitude, fix.longitude + .002)
        driver.runOnMainSync { map.moveCamera(CameraUpdateFactory.newLatLngZoom(offset, 14.0)) }
        await("location visible off center") {
            val screen = map.projection.toScreenLocation(fix)
            abs(map.cameraPosition.zoom - 14.0) < .001 && screen.x > 0 &&
                screen.x < mapView.width / 2f - 10 && screen.y in 0f..mapView.height.toFloat()
        }
        capture("location_before")
        touch(locate)
        await("location tap recenters camera without previous result padding") {
            val projected = map.projection.toScreenLocation(fix)
            abs(projected.x - mapView.width / 2f) < 3 && abs(projected.y - mapView.height / 2f) < 3 &&
                abs(map.cameraPosition.zoom - 15.5) < .001 &&
                fix.distanceTo(checkNotNull(map.cameraPosition.target)) < 2.0
        }
        capture("location_after")
        val pin = LatLng(32.080, 34.780)
        lateinit var location: PointF
        lateinit var before: LatLng
        driver.runOnMainSync {
            map.easeCamera(CameraUpdateFactory.newLatLngZoom(pin, 17.5), 400)
        }
        await("fixture zoom") { abs(map.cameraPosition.zoom - 17.5) < .001 }
        SystemClock.sleep(500)
        driver.runOnMainSync {
            val center = map.projection.fromScreenLocation(PointF(mapView.width / 2f, mapView.height * .65f))
            map.easeCamera(CameraUpdateFactory.newLatLng(center), 300)
        }
        await("fixture in the visible map") {
            location = map.projection.toScreenLocation(pin)
            abs(location.y - mapView.height * .35f) < 4 && abs(location.x - mapView.width / 2f) < 4
        }
        fun rendered(): Boolean {
            location = map.projection.toScreenLocation(pin)
            val area = android.graphics.RectF(location.x - 18, location.y - 18,
                location.x + 18, location.y + 18)
            return map.queryRenderedFeatures(area, "biz-points")
                .any { it.getNumberProperty("place_id")?.toLong() == 2L }
        }
        // No priming selection. The first touch must hit a rendered local
        // business before the map has a highlight for this fixture.
        await("unselected business marker", ::rendered)
        capture("initial")
        captureMapFrame("native_initial")
        driver.runOnMainSync {
            before = checkNotNull(map.cameraPosition.target)
        }
        touch(mapView, point = location)
        await("marker card") { close() != null && selectedIds(mapView) == setOf(2L) &&
            root.descendants.filterIsInstance<TextView>().any { it.isShown && it.text.toString() == "סופר דוד" } }
        capture("map")
        driver.runOnMainSync {
            check(abs(map.cameraPosition.zoom - 17.5) < .001)
            check(before.distanceTo(checkNotNull(map.cameraPosition.target)) < 1.0)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        await("landscape card") { mapView.width > mapView.height && close() != null }
        await("landscape location alongside card") {
            visibleControls() && locate.x + locate.width < mapView.width / 2f
        }
        await("external directions inside the wide card") { root.descendants.any {
            val rect = Rect()
            it.isShown && it.contentDescription == "פתיחת היעד באפליקציית ניווט חיצונית" &&
                it.getGlobalVisibleRect(rect) && rect.width() == it.width && rect.height() == it.height
        } }
        capture("landscape")
        await("map credits outside side card") {
            val info = Rect()
            val button = Rect()
            creditsVisible() && attribution.getGlobalVisibleRect(info) &&
                close()?.getGlobalVisibleRect(button) == true && info.right <= button.left
        }
        touch(attribution)
        await("attribution dialog above map") { !root.hasWindowFocus() }
        capture("credits")
        val dialog = checkNotNull(driver.uiAutomation.rootInActiveWindow)
        for (source in listOf("OpenStreetMap", "OpenMapTiles")) {
            check(dialog.findAccessibilityNodeInfosByText(source).isNotEmpty()) { "Missing credit for $source" }
        }
        back()
        await("card after attribution") { root.hasWindowFocus() && close() != null }
        tapLabel("שמירת מקום")
        await("second saved fixture") { root.descendants.any {
            it.isShown && it.contentDescription == "הסרה מהמקומות השמורים"
        } }
        touch(checkNotNull(close()))
        await("direct marker closes to map") {
            close() == null && !sheet.isShown && selectedIds(mapView).isEmpty() && 2L in nearbyIds()
        }
        capture("home_wide")
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        await("portrait again") { mapView.width < mapView.height && visibleControls() }
        tapLabel("שמורים")
        await("saved row") { root.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == name.text.toString()
        } }
        val savedList = root.descendants.filterIsInstance<android.widget.ListView>().single { it.isShown }
        fun savedPins(): Boolean {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            val saved = map.queryRenderedFeatures(frame, "result-pins")
            return saved.map { it.getNumberProperty("place_id").toLong() }.toSet() == setOf(1L, 2L) &&
                saved.all { it.getStringProperty("color") == "#006575" }
        }
        await("two saved rows and pins") { savedList.count == 2 && savedList.getItemIdAtPosition(0) == 1L && savedPins() }
        capture("saved_place")
        tapLabel("לפי מרחק")
        await("storage order") { savedList.getItemIdAtPosition(0) == 2L }
        tapLabel("הרחבת רשימת השמורים")
        await("full saved list without a second sort") { savedList.getItemIdAtPosition(0) == 2L &&
            root.descendants.any { it.isShown && it.contentDescription == "הצגת השמורים במפה" } }
        capture("saved_full")
        back()
        await("back restores the saved map") { root.descendants.any { it.isShown && it.contentDescription == "הרחבת רשימת השמורים" } }
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        fun savedHeaderVisible(): Boolean {
            val header = root.descendants.firstOrNull { it.isShown && it.contentDescription == "חזרה למפה" }
                ?: return false
            val bounds = Rect()
            return header.getGlobalVisibleRect(bounds) && bounds.height() == header.height
        }
        await("wide saved list") {
            mapView.width > mapView.height && savedList.width in 1..mapView.width / 2 &&
                savedList.getItemIdAtPosition(0) == 2L && savedHeaderVisible() && savedPins()
        }
        capture("saved_wide")
        // The second saved row begins below the fold on a short phone.
        // Scroll the actual list and cancel the confirmation without removing it.
        touch(savedList, -savedList.height * .7f)
        lateinit var remove: View
        await("second removal target is fully exposed") {
            val target = savedList.descendants.firstOrNull {
                val label = it.contentDescription?.toString().orEmpty()
                label.startsWith("הסרת ") && label.contains(name.text) && fullTarget(it)
            }
            if (target != null) remove = target
            target != null && !savedList.canScrollVertically(1)
        }
        capture("saved_scroll")
        touch(remove)
        await("saved removal confirmation") { !root.hasWindowFocus() }
        capture("saved_confirm")
        back()
        await("cancel retains both saved rows and pins") {
            root.hasWindowFocus() && savedList.count == 2 && savedList.getItemIdAtPosition(0) == 2L && savedPins()
        }
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        await("portrait saved map again") { mapView.width < mapView.height && savedList.width == mapView.width && savedPins() }
        capture("saved_sorted")
        lateinit var savedPin: PointF
        driver.runOnMainSync { savedPin = map.projection.toScreenLocation(LatLng(32.080, 34.780)) }
        touch(mapView, point = savedPin)
        await("saved pin opens matching card") { !savedList.isShown && close() != null &&
            selectedIds(mapView) == setOf(2L) && root.descendants.filterIsInstance<TextView>()
                .any { it.isShown && it.text.toString() == "סופר דוד" } }
        back()
        await("card restores saved sort and map") {
            savedList.isShown && savedList.getItemIdAtPosition(0) == 2L && savedPins()
        }
        tapLabel("לפי שמירה")
        await("proximity order") { savedList.getItemIdAtPosition(0) == 1L }
        tapLabel(name.text.toString())
        await("saved place card") { close() != null }
        capture("saved_card")
        back()
        await("saved list restored") { close() == null && root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == name.text.toString() } }
        tapLabel(name.text.toString())
        await("reopened saved place card") { close() != null }
        tapLabel("חישוב מסלול אופליין")
        await("offline route response") { root.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() in setOf("התחלת ניווט", "ניסיון חוזר", "פתיחת ההגדרות")
        } }
        fun routeTarget() = root.descendants.filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.text.toString() == "התחלת ניווט" }
        fun hasAction(label: String) = root.descendants.any { it.isShown && it.contentDescription == label }
        fun routeVisible(wide: Boolean): Boolean {
            val start = routeTarget() ?: return false
            val rect = Rect()
            if (!start.getGlobalVisibleRect(rect) || rect.height() != start.height || rect.width() != start.width) return false
            val region = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            val endpoint = map.queryRenderedFeatures(region, "route-end").firstOrNull()
                ?.geometry() as? org.maplibre.geojson.Point ?: return false
            val destination = map.projection.toScreenLocation(LatLng(endpoint.latitude(), endpoint.longitude()))
            // Check the opposite end too. The destination alone used to pass
            // even while rotation clipped the start behind the right panel.
            val startFix = map.locationComponent.lastKnownLocation ?: return false
            val origin = map.projection.toScreenLocation(LatLng(startFix.latitude, startFix.longitude))
            val padding = 12 * mapView.resources.displayMetrics.density
            val right = (if (wide) mapView.width / 2 else mapView.width) - padding
            val bottom = (if (wide) mapView.height else rect.top) - padding
            if (wide && rect.left < mapView.width / 2) return false
            return listOf(destination, origin).all { pos ->
                pos.x in padding..right && pos.y in padding..bottom
            }
        }
        val routePixels = File(activity.filesDir, "route-bounds.tsv")
        routePixels.writeText("state\twidth\theight\tdensity\torigin_x\torigin_y\tend_x\tend_y\tzoom\n")
        fun captureRoute(state: String, wide: Boolean) {
            capture(state)
            var values = ""
            driver.runOnMainSync {
                check(routeVisible(wide)) { "Clipped route on $state" }
                val fix = checkNotNull(map.locationComponent.lastKnownLocation)
                val origin = map.projection.toScreenLocation(LatLng(fix.latitude, fix.longitude))
                val region = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
                val endpoint = map.queryRenderedFeatures(region, "route-end").first().geometry() as org.maplibre.geojson.Point
                val dest = map.projection.toScreenLocation(LatLng(endpoint.latitude(), endpoint.longitude()))
                values = listOf(state, mapView.width, mapView.height, mapView.resources.displayMetrics.density,
                    origin.x, origin.y, dest.x, dest.y, map.cameraPosition.zoom).joinToString("\t")
            }
            routePixels.appendText("$values\n")
        }
        await("driving route and exposed destination") { routeVisible(false) && !input.isShown }
        captureRoute("route", false)
        touch(mapView, 92f, PointF(mapView.width * .39f, mapView.height * .32f))
        await("swipe leaves route open") { routeTarget() != null && hasAction("הצגת כל המסלול") }
        tapLabel("הצגת כל המסלול")
        await("route overview again") { routeVisible(false) && !hasAction("הצגת כל המסלול") }
        tapLabel("הוראות")
        await("GraphHopper instructions") { root.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == "הוראות נסיעה" && it.getGlobalVisibleRect(Rect())
        } }
        capture("route_steps")
        back()
        await("Back collapses steps") { routeTarget() != null && root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "הוראות" } }
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        await("side preview with endpoint on map") { mapView.width > mapView.height && routeVisible(true) }
        captureRoute("route_wide", true)
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        await("portrait route again") { mapView.width < mapView.height && routeVisible(false) }
        captureRoute("route_return", false)
        tapLabel("סגירת המסלול")
        tapLabel("פרטי המסלול")
        await("same preview can be reopened") { routeVisible(false) }
        tapLabel("התחלת ניווט")
        await("guidance") { hasAction("סיום הניווט") && abs(map.cameraPosition.zoom - 17.0) < .01 }
        capture("guidance")
        touch(mapView, 100f, PointF(mapView.width * .54f, mapView.height * .5f))
        await("guidance pan offers camera follow") { hasAction("חזרה למיקום שלי בניווט") }
        capture("guidance_pan")
        tapLabel("חזרה למיקום שלי בניווט")
        await("following synthetic GPS again") {
            val loc = map.locationComponent.lastKnownLocation ?: return@await false
            !hasAction("חזרה למיקום שלי בניווט") &&
                LatLng(loc.latitude, loc.longitude).distanceTo(checkNotNull(map.cameraPosition.target)) < 20
        }
        // Ask the disposable emulator to advance along the local test grid.
        File(activity.filesDir, "drive-fixture").writeText("advance")
        await("arrival at the fixture road endpoint") { root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "הגעתם ליעד" } }
        capture("arrival")
        tapLabel("סיום הניווט")
        await("map after driving") {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            visibleControls() && input.isShown && map.queryRenderedFeatures(frame, "route-end", "route-line").isEmpty()
        }
        driver.runOnMainSync { activity.finish() }
    }
}
