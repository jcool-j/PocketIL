package io.github.jcool_j.pocketil

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.SystemClock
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

    private fun await(label: String, condition: () -> Boolean) {
        repeat(100) {
            var done = false
            driver.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for $label")
    }

    private fun capture(name: String) {
        SystemClock.sleep(350)
        val bitmap = checkNotNull(driver.uiAutomation.takeScreenshot())
        File(driver.targetContext.filesDir, "$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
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
        val mapView = root.descendants.filterIsInstance<MapView>().first()
        val input = root.descendants.filterIsInstance<EditText>().first()
        val sheet = root.descendants.filterIsInstance<ResultsViewport>().first()
        fun close() = root.descendants.firstOrNull { it.isShown && it.contentDescription == "סגירת כרטיס מקום" }
        var ready: MapLibreMap? = null
        driver.runOnMainSync { mapView.getMapAsync { ready = it } }
        await("map") { ready != null && mapView.width > 0 }
        val map = checkNotNull(ready)
        check(sheet.layoutDirection == View.LAYOUT_DIRECTION_RTL)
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
        capture("results")
        check(sheet.top > input.height)
        val initial = sheet.height
        touch(handle, 125f)
        await("collapse") { sheet.stage == ResultsViewport.Stage.PEEK && sheet.height < initial }
        touch(handle, -125f)
        await("reopen") { sheet.stage == ResultsViewport.Stage.HALF && sheet.height == initial }
        val name = sheet.descendants.filterIsInstance<TextView>().first { it.text.contains("סופר") }
        touch(name)
        await("business") { close() != null && !sheet.isShown && abs(map.cameraPosition.zoom - 16) < .01 }
        capture("business")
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
        capture("landscape")
        touch(checkNotNull(close()))
        await("direct marker closes to map") { close() == null && !sheet.isShown }
        driver.runOnMainSync { activity.finish() }
    }
}
