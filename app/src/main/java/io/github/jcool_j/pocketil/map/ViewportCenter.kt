package io.github.jcool_j.pocketil.map

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan
import org.maplibre.android.geometry.LatLng

/** Offset a level Web Mercator camera at its destination zoom.
 * The current native projection can advance between two animation frames,
 * especially during rotation. It must not determine a new target's scale. */
internal object ViewportCenter {
    private const val TILE_SIZE = 512.0

    fun offset(point: LatLng, zoom: Double, pixelRatio: Float, bearing: Double,
               dx: Double, dy: Double): LatLng {
        if (dx == 0.0 && dy == 0.0) return point
        val world = TILE_SIZE * pixelRatio * Math.pow(2.0, zoom)
        if (!world.isFinite() || world <= 0 || !bearing.isFinite()) return point
        val radians = Math.toRadians(bearing)
        // Invert the map rotation to turn screen pixels into east/south units.
        val east = (dx * cos(radians) - dy * sin(radians)) / world
        val south = (dx * sin(radians) + dy * cos(radians)) / world
        val latitude = Math.toRadians(point.latitude.coerceIn(-85.05112878, 85.05112878))
        val mercator = (asinh(tan(latitude)) - 2 * PI * south).coerceIn(-PI, PI)
        val lon = point.longitude + 360 * east
        return LatLng(Math.toDegrees(atan(sinh(mercator))), lon)
    }
}
