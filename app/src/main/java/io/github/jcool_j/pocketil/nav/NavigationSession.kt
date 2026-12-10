package io.github.jcool_j.pocketil.nav

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/** Pure guidance engine: feed GPS fixes, get the current instruction state.
 *  No Android types so it is fully unit-testable and works with injected fixes. */
class NavigationSession(
    private val pts: List<DoubleArray>,          // [lat, lon]
    private val steps: List<Step>,
    private val totalMillis: Long,
) {
    enum class Maneuver { LEFT, RIGHT, STRAIGHT, DESTINATION }

    data class Step(val text: String, val startIndex: Int, val distanceMeters: Double,
                    val maneuver: Maneuver? = null)

    data class State(
        val snappedLat: Double, val snappedLon: Double,
        val stepIndex: Int,
        val instruction: String,
        val nextInstruction: String?,
        val metersToManeuver: Double,
        val remainingMeters: Double,
        val remainingMillis: Long,
        val offRoute: Boolean,
        val arrived: Boolean,
        val upcomingManeuver: Maneuver? = null,
        val followingInstruction: String? = null,
    )

    private val cum = DoubleArray(pts.size)   // meters from start to point i
    private var segHint = 0
    private var offCount = 0

    init {
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + dist(pts[i - 1], pts[i])
    }

    val totalMeters: Double get() = cum.lastOrNull() ?: 0.0

    fun update(lat: Double, lon: Double): State {
        if (pts.size < 2) return State(lat, lon, 0, "", null, 0.0, 0.0, 0L, false, true)
        // search forward-biased window, then whole route if nothing near
        var best = project(lat, lon, segHint, minOf(pts.size - 2, segHint + 60))
        if (best.d > OFF_ROUTE_METERS) {
            val all = project(lat, lon, 0, pts.size - 2)
            if (all.d < best.d) best = all
        }
        if (best.d <= OFF_ROUTE_METERS) {
            segHint = best.seg
            offCount = 0
        } else offCount++
        val off = offCount >= OFF_ROUTE_FIXES || best.d > HARD_OFF_ROUTE_METERS
        val along = cum[best.seg] + best.t * (cum[best.seg + 1] - cum[best.seg])
        val remaining = (totalMeters - along).coerceAtLeast(0.0)
        val frac = if (totalMeters > 0) remaining / totalMeters else 0.0
        val idx = stepFor(best.seg)
        val upcoming = steps.getOrNull(idx + 1)
        val nextStart = upcoming?.startIndex
        val toManeuver = if (nextStart == null) remaining
        else (cum[nextStart.coerceAtMost(pts.size - 1)] - along).coerceAtLeast(0.0)
        // Projection can land on the endpoint even while the vehicle is on
        // a parallel street or has overshot. Require physical proximity too.
        val arrived = remaining <= ARRIVE_METERS && best.d <= ARRIVE_METERS &&
            dist(doubleArrayOf(lat, lon), pts.last()) <= ARRIVE_METERS
        return State(
            best.lat, best.lon, idx,
            steps.getOrNull(idx)?.text.orEmpty(), steps.getOrNull(idx + 1)?.text,
            toManeuver, remaining, (totalMillis * frac).toLong(), off, arrived,
            upcoming?.maneuver, steps.getOrNull(idx + 2)?.text,
        )
    }

    private fun stepFor(seg: Int): Int {
        var idx = 0
        for (i in steps.indices) if (steps[i].startIndex <= seg) idx = i
        return idx
    }

    private class Proj(val seg: Int, val t: Double, val d: Double, val lat: Double, val lon: Double)

    private fun project(lat: Double, lon: Double, from: Int, to: Int): Proj {
        val k = cos(Math.toRadians(lat))
        var best = Proj(from, 0.0, Double.MAX_VALUE, pts[from][0], pts[from][1])
        for (i in from..to) {
            val ax = pts[i][1] * k * M_PER_DEG; val ay = pts[i][0] * M_PER_DEG
            val bx = pts[i + 1][1] * k * M_PER_DEG; val by = pts[i + 1][0] * M_PER_DEG
            val px = lon * k * M_PER_DEG; val py = lat * M_PER_DEG
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
            val d = hypot(px - (ax + t * dx), py - (ay + t * dy))
            if (d < best.d) best = Proj(i, t, d,
                pts[i][0] + t * (pts[i + 1][0] - pts[i][0]), pts[i][1] + t * (pts[i + 1][1] - pts[i][1]))
        }
        return best
    }

    private fun dist(a: DoubleArray, b: DoubleArray): Double {
        val k = cos(Math.toRadians((a[0] + b[0]) / 2))
        return hypot((b[0] - a[0]) * M_PER_DEG, (b[1] - a[1]) * k * M_PER_DEG)
    }

    companion object {
        const val OFF_ROUTE_METERS = 35.0
        const val HARD_OFF_ROUTE_METERS = 120.0
        const val OFF_ROUTE_FIXES = 3
        const val ARRIVE_METERS = 25.0
        private const val M_PER_DEG = 111_320.0

        /** Hebrew distance for spoken/visual banners: "בעוד 300 מ׳", "עכשיו". */
        fun distanceHe(m: Double): String = when {
            m < 20 -> "עכשיו"
            m < 1000 -> "בעוד ${(Math.round(m / 10.0) * 10).toInt()} מ׳"
            else -> "בעוד " + String.format(java.util.Locale.US, "%.1f", m / 1000.0) + " ק״מ"
        }
    }
}
