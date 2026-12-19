package io.github.jcool_j.pocketil

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.PointF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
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
class MarkerTest {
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

    @Test fun markerAndRotation() {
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
        val log = File(driver.targetContext.filesDir, "measurements.txt")
        fun note(s: String) = log.appendText(s + "\n")
        fun rectangle(v: View) = android.graphics.Rect().also { check(v.getGlobalVisibleRect(it)) }
        fun card(): View = generateSequence(checkNotNull(close())) { it.parent as? View }
            .first { it.javaClass.simpleName == "Sheet" }
        val pin = LatLng(32.080, 34.780)
        val problems = mutableListOf<String>()
        fun verify(ok: Boolean, label: String) {
            note("$label = $ok")
            if (!ok) problems.add(label)
        }
        await("style") { map.style != null }
        SystemClock.sleep(1100)
        driver.runOnMainSync {
            map.easeCamera(CameraUpdateFactory.newLatLngZoom(pin, 17.5), 400)
        }
        SystemClock.sleep(900)
        var rendered = false
        lateinit var location: PointF
        fun position(fraction: Float) {
            driver.runOnMainSync {
                val p = map.projection.toScreenLocation(pin)
                val center = map.projection.fromScreenLocation(
                    PointF(p.x, p.y + mapView.height * (.5f - fraction)))
                map.easeCamera(CameraUpdateFactory.newLatLng(center), 300)
            }
            SystemClock.sleep(850)
            val end = SystemClock.uptimeMillis() + 4000
            await("pin check") {
                location = map.projection.toScreenLocation(pin)
                val r = android.graphics.RectF(location.x-18, location.y-18, location.x+18, location.y+18)
                val features = map.queryRenderedFeatures(r, "biz-points", "biz-selected")
                rendered = features.any { it.getNumberProperty("place_id")?.toLong() == 2L }
                rendered || SystemClock.uptimeMillis() >= end
            }
            driver.runOnMainSync {
                note("pin=$location, rendered=$rendered, category=${map.queryRenderedFeatures(location, "biz-points").size}, selected=${map.queryRenderedFeatures(location, "biz-selected").size}")
            }
        }
        fun ime() = input.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true
        driver.runOnMainSync {
            if (!ime()) {
                input.requestFocus()
                input.windowInsetsController?.show(android.view.WindowInsets.Type.ime())
            }
        }
        await("keyboard visible") { ime() }
        note("IME visible before the first map tap")
        position(.34f)
        run {
            note("Startup category marker rendered = $rendered")
            val oldLocation = location
            capture("initial")
            touch(mapView, point = location)
            await("initial selection and keyboard dismissal") { close() != null && !ime() }
            note("IME closed on initial tap")
            SystemClock.sleep(1400)
            driver.runOnMainSync {
                val newLocation = map.projection.toScreenLocation(pin)
                note("initial selection $oldLocation -> $newLocation, zoom=${map.cameraPosition.zoom}")
                verify(abs(newLocation.y-oldLocation.y) < 2 && abs(map.cameraPosition.zoom-17.5)<.001, "initial selection stable")
            }
            touch(checkNotNull(close()))
            await("close initial card") { close() == null }
            SystemClock.sleep(600)
            position(.35f)
        }
        fun tapAndMeasure(label: String, covered: Boolean) {
            var zoom = 0.0
            lateinit var center: LatLng
            driver.runOnMainSync {
                center = checkNotNull(map.cameraPosition.target)
                zoom = map.cameraPosition.zoom
            }
            verify(rendered, "$label visible MapLibre business 2")
            capture(label + "_before")
            touch(mapView, point = location)
            await("business card $label") {
                close() != null && root.descendants.filterIsInstance<TextView>().any {
                    it.isShown && it.text.toString() == "סופר דוד"
                }
            }
            SystemClock.sleep(1400)
            capture(label + "_after")
            driver.runOnMainSync {
                val frame = rectangle(card())
                val after = map.projection.toScreenLocation(pin)
                val camera = map.cameraPosition
                val distance = center.distanceTo(checkNotNull(camera.target))
                note("$label zoom=$zoom -> ${camera.zoom}, panMeters=$distance, pin=$location -> $after, card=$frame")
                verify(abs(zoom - 17.5) < .001 && abs(zoom - camera.zoom) < .001, "$label retained zoom")
                verify(after.y < frame.top && after.y > rectangle(input).bottom, "$label clear of sheet and search")
                if (covered) {
                    verify(frame.contains(location.x.toInt(), location.y.toInt()), "sheet would cover original marker")
                    verify(distance > 1.0 && abs(location.x - after.x) < 3, "vertical pan")
                } else verify(distance < 1.0, "visible marker kept map center")
            }
        }
        tapAndMeasure("visible", false)
        touch(checkNotNull(close()))
        await("dismiss") { close() == null }
        SystemClock.sleep(650)
        position(.69f)
        tapAndMeasure("covered", true)
        driver.runOnMainSync { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        await("landscape") { mapView.width > mapView.height && close() != null }
        SystemClock.sleep(1000)
        capture("landscape")
        driver.runOnMainSync {
            val frame = rectangle(card())
            val search = rectangle(input)
            val button = rectangle(checkNotNull(close()))
            val mapBounds = rectangle(mapView)
            note("landscape map=$mapBounds search=$search card=$frame close=$button")
            verify(frame.left >= mapBounds.width() * .45 && frame.width() <= mapBounds.width()/2,
                "RTL side card leaves half map available")
            verify(frame.top > search.bottom && frame.contains(button), "search clear and close inside card")
            verify(checkNotNull(close()).isEnabled && checkNotNull(close()).isClickable, "close enabled")
        }
        touch(checkNotNull(close()))
        await("dismiss in landscape") { close() == null }
        capture("landscape_closed")
        note("Landscape close tap succeeded")
        driver.runOnMainSync { activity.finish() }
        check(problems.isEmpty()) { problems.joinToString() }
    }
}
