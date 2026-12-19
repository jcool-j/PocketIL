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
import org.maplibre.android.maps.Style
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
        await("docked results") { sheet.docked && sheet.isShown && sheet.height > 150 }
        capture("results")
        val handle = sheet.getChildAt(0)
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
        await("dismiss") { close() == null }
        // The fixture has no national PMTiles archive. Give MapLibre a local
        // background so source loading cannot block the app's GeoJSON layers.
        // The production style listener still attaches the actual business pins.
        var styleReady = false
        driver.runOnMainSync {
            val fixtureStyle = """{
                "version": 8,
                "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
                "sources": {},
                "layers": [{"id":"background","type":"background","paint":{"background-color":"#f6f5f1"}}]
            }"""
            map.setStyle(Style.Builder().fromJson(fixtureStyle)) { styleReady = true }
        }
        await("offline fixture style") { styleReady }
        // Position a known fixture marker above the first-run map download prompt.
        val pin = LatLng(32.080, 34.780)
        lateinit var location: PointF
        lateinit var before: LatLng
        driver.runOnMainSync {
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(pin, 17.5))
            val center = map.projection.fromScreenLocation(PointF(mapView.width / 2f, mapView.height * .67f))
            map.moveCamera(CameraUpdateFactory.newLatLng(center))
        }
        // Some offline styles do not place a category glyph at startup.
        // Select the fixture by touch, then require an actual rendered marker
        // with its database ID before measuring a second, direct tap.
        SystemClock.sleep(1000)
        driver.runOnMainSync { location = map.projection.toScreenLocation(pin) }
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
        driver.runOnMainSync { activity.finish() }
    }
}
