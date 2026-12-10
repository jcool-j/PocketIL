package io.github.jcool_j.pocketil.map

import android.graphics.RectF
import android.util.Log
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.pow
import kotlin.math.sinh

/** Copied only into the disposable QA build, never present in the shipped app. */
internal object CiMapQa {
    private const val TAG = "PocketILMapQA"

    private data class Scene(val z: Int, val x: Int, val y: Int)
    // Match fixture.py. The camera is centered on each scene's middle tile.
    private fun scene(name: String) = when (name) {
        "overview" -> Scene(7, 76, 52)
        "street", "nav", "search" -> Scene(13, 4890, 3340)
        else -> error("Unknown CI map scene: $name")
    }

    fun moveCamera(map: MapLibreMap, name: String) {
        val (z, x, y) = scene(name)
        val size = 2.0.pow(z)
        val lon = (x + 0.5) / size * 360.0 - 180.0
        val lat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * (y + 0.5) / size))))
        map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), z.toDouble()))
    }

    fun observe(view: MapView, map: MapLibreMap, name: String, onReady: (() -> Unit)? = null) {
        var styleReady = false
        var sent = false
        view.addOnDidFinishLoadingStyleListener { styleReady = true }
        view.addOnDidFailLoadingMapListener { message -> Log.e(TAG, "MAP_FAILED scene=$name: $message") }
        view.addOnDidFinishRenderingFrameListener { fully, _, _ ->
            if (fully && styleReady && !sent && view.width > 0 && view.height > 0) {
                val visible = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                val features = map.queryRenderedFeatures(visible, "water")
                if (features.any { it.hasProperty("pocketil_ci_scene") &&
                        it.getStringProperty("pocketil_ci_scene") == (if (name == "nav" || name == "search") "street" else name) }) {
                    sent = true
                    Log.i(TAG, "MAP_FRAME_READY scene=$name")
                    view.post { onReady?.invoke() }
                }
            }
        }
    }
}
