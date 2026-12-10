package io.github.jcool_j.pocketil.map

import io.github.jcool_j.pocketil.data.Place
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds

/** Camera target for a set of search/category results. Pure and
 * unit-testable; the caller applies it with real pixel padding. */
object ResultPins {
    sealed interface Target {
        data class Center(val point: LatLng, val zoom: Double) : Target
        data class Box(val bounds: LatLngBounds) : Target
    }

    /** Results clustered within ~400m get a fixed street-level center instead
     * of a degenerate bounds fit that would zoom into a single rooftop. */
    private const val CENTER_SPAN = 0.004
    private const val CENTER_ZOOM = 16.0

    fun targetFor(places: List<Place>): Target? {
        if (places.isEmpty()) return null
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        for (p in places) {
            minLat = minOf(minLat, p.lat)
            maxLat = maxOf(maxLat, p.lat)
            minLon = minOf(minLon, p.lon)
            maxLon = maxOf(maxLon, p.lon)
        }
        val center = LatLng((minLat + maxLat) / 2, (minLon + maxLon) / 2)
        return if (maxLat - minLat < CENTER_SPAN && maxLon - minLon < CENTER_SPAN) {
            Target.Center(center, CENTER_ZOOM)
        } else {
            Target.Box(LatLngBounds.from(maxLat, maxLon, minLat, minLon))
        }
    }
}
