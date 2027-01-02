package io.github.jcool_j.pocketil.transit

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/** Clip the original polyline only when each stop has one unambiguous visit.
 * Nearby parallel returns, disconnected hits and out-of-order boarding are
 * treated as unknown geometry, never replaced with a straight line. */
internal object TransitRideClip {
    private const val SNAP_METERS = 55.0
    private const val AMBIGUITY_METERS = 8.0
    private const val METERS_PER_DEGREE = 111_320.0

    private data class Anchor(val position: Double, val distance: Double, val point: TransitCoordinate)

    fun portion(shape: List<TransitCoordinate>, from: TransitCoordinate, to: TransitCoordinate): List<TransitCoordinate>? {
        return portion(shape,listOf(from,to))
    }

    fun portion(shape: List<TransitCoordinate>, rideStops: List<TransitCoordinate>): List<TransitCoordinate>? {
        if (shape.size < 2 || rideStops.size < 2) return null
        val start = anchor(shape,rideStops.first()) ?: return null
        var end = start
        for (i in 1 until rideStops.size) {
            val matched = anchor(shape,rideStops[i]) ?: return null
            if (matched.position <= end.position) return null
            end = matched
        }
        return buildList {
            add(start.point)
            for (i in floor(start.position).toInt()+1..floor(end.position).toInt()) {
                if (shape[i] != last()) add(shape[i])
            }
            if (end.point != last()) add(end.point)
        }.takeIf { it.size >= 2 }
    }

    private fun anchor(shape: List<TransitCoordinate>, stop: TransitCoordinate): Anchor? {
        if (!stop.lat.isFinite() || !stop.lon.isFinite() || stop.lat !in -60.0..60.0 || stop.lon !in -179.9..179.9) return null
        val sx = METERS_PER_DEGREE * cos(Math.toRadians(stop.lat))
        // Merge adjacent within-radius segments into one visit, then reject
        // two separate visits of almost equal distance to the stop.
        var best: Anchor? = null
        var second: Anchor? = null
        var visit: Anchor? = null
        fun finishVisit() {
            val candidate = visit ?: return
            if (candidate.distance < (best?.distance ?: Double.POSITIVE_INFINITY)) {
                second = best; best = candidate
            } else if (candidate.distance < (second?.distance ?: Double.POSITIVE_INFINITY)) second = candidate
            visit = null
        }
        for (i in 0 until shape.lastIndex) {
            val a = shape[i]; val b = shape[i+1]
            // This regional format does not interpret antimeridian crossings.
            if (kotlin.math.abs(a.lon-b.lon) > 180) return null
            val x = (a.lon-stop.lon)*sx; val y = (a.lat-stop.lat)*METERS_PER_DEGREE
            val dx = (b.lon-a.lon)*sx; val dy = (b.lat-a.lat)*METERS_PER_DEGREE
            val sq = dx*dx + dy*dy
            val t = if (sq > 0.0) (-(x*dx+y*dy)/sq).coerceIn(0.0,1.0) else 0.0
            val d = sqrt((x+t*dx).pow(2) + (y+t*dy).pow(2))
            if (d > SNAP_METERS) { finishVisit(); continue }
            // Two consecutive segments can both pass close to the stop even
            // if their shared vertex is far away (e.g. a hairpin).
            if (sqrt(x*x+y*y) > SNAP_METERS) finishVisit()
            if (d < (visit?.distance ?: Double.POSITIVE_INFINITY))
                visit = Anchor(i+t,d,TransitCoordinate(a.lat+t*(b.lat-a.lat),a.lon+t*(b.lon-a.lon)))
        }
        finishVisit()
        val chosen = best ?: return null
        return chosen.takeIf { (second?.distance ?: Double.POSITIVE_INFINITY) - chosen.distance > AMBIGUITY_METERS }
    }
}
