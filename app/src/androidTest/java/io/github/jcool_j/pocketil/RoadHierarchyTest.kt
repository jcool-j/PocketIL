package io.github.jcool_j.pocketil

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.view.ViewGroup
import androidx.core.graphics.ColorUtils
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.sinh
import org.junit.Test
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/** Opens the real offline map after the emulator script stages roads.pmtiles.
 * Keep the same screen, scale and road positions for both system themes. */
class RoadHierarchyTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val theme = InstrumentationRegistry.getArguments().getString("appearance")
    private val required = setOf("motorway", "trunk", "primary", "secondary", "tertiary")

    private fun await(label: String, condition: () -> Boolean) {
        repeat(100) {
            var done = false
            driver.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for $label")
    }

    private data class Sample(val z: Int, val x: Int, val y: Int, val zoom: Double) {
        fun center(): LatLng {
            val n = 1 shl z
            return LatLng(Math.toDegrees(atan(sinh(PI * (1 - 2 * (y + .5) / n)))),
                360 * (x + .5) / n - 180)
        }
    }

    @Test fun inspectRoadLayers() {
        require(theme == "light" || theme == "dark")
        val activity = driver.startActivitySync(Intent(driver.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        val view = root.descendants.filterIsInstance<MapView>().single()
        var map: MapLibreMap? = null
        driver.runOnMainSync {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            view.getMapAsync { map = it }
        }
        await("foreground map") { map?.style != null && root.hasWindowFocus() && view.height > view.width }
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        check((theme == "dark") == (night == Configuration.UI_MODE_NIGHT_YES))
        val renderer = checkNotNull(map)
        val frame = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
        val report = File(activity.filesDir, "roads-$theme.tsv")
        report.writeText("theme\tzoom\twidth\theight\tdensity\tclasses\tminor_count\tfills_top_to_bottom\n")
        for (sample in listOf(Sample(9, 304, 208, 9.5), Sample(12, 2437, 1665, 12.5), Sample(14, 9760, 6671, 15.5))) {
            val center = sample.center()
            driver.runOnMainSync { renderer.moveCamera(CameraUpdateFactory.newLatLngZoom(center, sample.zoom)) }
            var classes = emptySet<String>()
            var minor = 0
            await("roads at ${sample.zoom}") {
                classes = renderer.queryRenderedFeatures(frame, "road-fill-major").map { it.getStringProperty("class") }.toSet()
                minor = renderer.queryRenderedFeatures(frame, "road-fill-minor").size
                abs(renderer.cameraPosition.zoom - sample.zoom) < .01 && classes == required &&
                    (minor > 0) == (sample.zoom >= 13)
            }
            // Let the native frame reach the display before taking the Android screenshot.
            driver.waitForIdleSync()
            SystemClock.sleep(750)
            driver.runOnMainSync {
                val camera = renderer.cameraPosition
                check(abs(camera.zoom - sample.zoom) < .01 && center.distanceTo(checkNotNull(camera.target)) < 2)
            }
            val bitmap = checkNotNull(driver.uiAutomation.takeScreenshot())
            File(activity.filesDir, "roads-$theme-${sample.zoom.toInt()}.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            // Probe the center of each straight road segment in the actual
            // screenshot, clear of crossings, casings and Android controls.
            val density = view.resources.displayMetrics.density
            val x = bitmap.width / 2 + (40 * density).toInt()
            val fills = List(5) { i ->
                bitmap.getPixel(x, bitmap.height / 2 + ((-104 + 56 * i) * density).toInt())
            }
            report.appendText(listOf(theme, sample.zoom, bitmap.width, bitmap.height, density,
                classes.sorted().joinToString(","), minor, fills.joinToString(",") {
                    "#%06x".format(it and 0xffffff)
                }).joinToString("\t") + "\n")
            check(fills[0] == fills[1] && fills[3] == fills[4])
            val labs = listOf(0, 2, 3).map { i ->
                DoubleArray(3).also { ColorUtils.colorToLAB(fills[i], it) }
            }
            check(labs.zipWithNext().all { (a, b) -> ColorUtils.distanceEuclidean(a, b) >= 20 }) {
                "Unexpected $theme road fills at ${sample.zoom}: $fills"
            }
            bitmap.recycle()
        }
        driver.runOnMainSync { activity.finish() }
    }
}
