package io.github.jcool_j.pocketil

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
import io.github.jcool_j.pocketil.ui.ResultsViewport
import org.junit.Test
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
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

    private lateinit var content: android.view.ViewGroup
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
                    else -> v.contentDescription?.takeIf { v.isClickable } ?: return@forEach
                }
                val rect = Rect()
                val visible = v.getGlobalVisibleRect(rect)
                lines.appendLine(listOf(name, label, v.width, v.height, visible, rect.left, rect.top,
                    rect.right, rect.bottom, v.resources.displayMetrics.density).joinToString("\t"))
            }
        }
        measurements.appendText(lines.toString())
    }

    private fun touch(view: View, dy: Float = 0f, point: PointF? = null) {
        val pos = IntArray(2)
        driver.runOnMainSync { view.getLocationOnScreen(pos) }
        val x = pos[0] + (point?.x ?: view.width / 2f)
        val y = pos[1] + (point?.y ?: view.height / 2f)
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

    @Test fun searchDrawerBusinessAndDirectTap() {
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
        val map = checkNotNull(ready)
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
        await("GPS fix") { map.locationComponent.isLocationComponentActivated &&
            map.locationComponent.lastKnownLocation?.let { abs(it.latitude - 32.0856) < .0005 } == true }
        if (input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true) back()
        await("visible controls") { visibleControls() }
        driver.runOnMainSync {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(32.081, 34.781), 15.8))
        }
        await("district buildings rendered") {
            val frame = android.graphics.RectF(0f, 0f, mapView.width.toFloat(), mapView.height.toFloat())
            abs(map.cameraPosition.zoom - 15.8) < .01 &&
                map.queryRenderedFeatures(frame, "building").isNotEmpty()
        }
        capture(if (compact) "compact" else "home")
        touch(layers)
        await("layers switch") { root.descendants.any { it.isShown && it is android.widget.Switch } }
        capture(if (compact) "compact_layers" else "layers")
        back()
        await("layers dismissed") { visibleControls() }
        if (compact) {
            driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            await("compact wide") { mapView.width > mapView.height }
            capture("compact_wide")
            driver.runOnMainSync { activity.finish() }
            return
        }
        tapLabel("הגדרות")
        await("offline settings link") { root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "מפות ונתוני אופליין" } }
        capture("settings")
        tapLabel("מפות ונתוני אופליין")
        capture("offline")
        back()
        back()
        await("map after settings") { visibleControls() }
        tapLabel("שמורים")
        capture("saved")
        back()
        await("map after saved") { visibleControls() }
        touch(input)
        driver.runOnMainSync { input.setText("סופר") }
        await("suggestions") { sheet.descendants.filterIsInstance<TextView>().any { it.text.contains("סופר דוד") } }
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
        tapLabel("הצגת פרטי המקום")
        capture("details")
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
        await("leave results") { !sheet.isShown && close() == null }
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
        await("location tap recenters camera") {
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
        // Some offline styles do not place a category glyph at startup.
        // Select the fixture by touch, then require an actual rendered marker
        // with its database ID before measuring a second, direct tap.
        SystemClock.sleep(1000)
        await("fixture in the visible map") {
            location = map.projection.toScreenLocation(pin)
            abs(location.y - mapView.height * .35f) < 4 && abs(location.x - mapView.width / 2f) < 4
        }
        capture("initial")
        fun rendered(): Boolean {
            location = map.projection.toScreenLocation(pin)
            val area = android.graphics.RectF(location.x - 18, location.y - 18,
                location.x + 18, location.y + 18)
            return map.queryRenderedFeatures(area, "biz-points", "biz-selected")
                .any { it.getNumberProperty("place_id")?.toLong() == 2L }
        }
        var categoryVisible = false
        driver.runOnMainSync { categoryVisible = rendered() }
        if (!categoryVisible) {
            touch(mapView, point = location)
            await("initial selection") { close() != null }
            SystemClock.sleep(800)
            touch(checkNotNull(close()))
            await("dismiss initial selection") { close() == null }
            SystemClock.sleep(600)
        }
        await("rendered business marker", ::rendered)
        driver.runOnMainSync {
            before = checkNotNull(map.cameraPosition.target)
        }
        capture("map")
        touch(mapView, point = location)
        await("marker card") { close() != null && root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "סופר דוד" } }
        SystemClock.sleep(800)
        driver.runOnMainSync {
            check(abs(map.cameraPosition.zoom - 17.5) < .001)
            check(before.distanceTo(checkNotNull(map.cameraPosition.target)) < 1.0)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        await("landscape card") { mapView.width > mapView.height && close() != null }
        await("landscape location alongside card") {
            visibleControls() && locate.x + locate.width < mapView.width / 2f
        }
        capture("landscape")
        touch(checkNotNull(close()))
        await("direct marker closes to map") { close() == null && !sheet.isShown }
        capture("home_wide")
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        await("portrait again") { mapView.width < mapView.height && visibleControls() }
        tapLabel("שמורים")
        await("saved row") { root.descendants.filterIsInstance<TextView>().any {
            it.isShown && it.text.toString() == name.text.toString()
        } }
        capture("saved_place")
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
        capture("route")
        tapLabel("התחלת ניווט")
        await("guidance") { root.descendants.filterIsInstance<TextView>()
            .any { it.isShown && it.text.toString() == "סיום" } }
        capture("guidance")
        tapLabel("סיום")
        await("map after driving") { visibleControls() && input.isShown }
        driver.runOnMainSync { activity.finish() }
    }
}
