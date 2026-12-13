package io.github.jcool_j.pocketil.data

import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.tan

/** The four screen corners in perimeter order. Mercator straight edges also
 * exclude the bounding-box corners when the map is rotated or tilted. */
internal class VisibleMapArea(private val corners: List<Point>) {
    data class Point(val lat: Double, val lon: Double)

    init { require(corners.size == 4 && corners.all { it.lat.isFinite() && it.lon.isFinite() }) }

    val south = corners.minOf { it.lat }
    val north = corners.maxOf { it.lat }
    val west = corners.minOf { it.lon }
    val east = corners.maxOf { it.lon }
    private val ys = corners.map { mercator(it.lat) }
    private val signedArea = corners.indices.sumOf { i ->
        val j = (i + 1) % corners.size
        (corners[i].lon - west) * (ys[j] - ys[0]) - (corners[j].lon - west) * (ys[i] - ys[0])
    }
    val searchable: Boolean get() = kotlin.math.abs(signedArea) > 1e-14 &&
        north - south <= 0.6 && east - west <= 0.8

    fun contains(lat: Double, lon: Double): Boolean {
        if (lat !in south..north || lon !in west..east) return false
        val y = mercator(lat)
        var positive = false
        var negative = false
        for (i in corners.indices) {
            val j = (i + 1) % corners.size
            val cross = (corners[j].lon - corners[i].lon) * (y - ys[i]) - (ys[j] - ys[i]) * (lon - corners[i].lon)
            if (cross > 1e-12) positive = true
            if (cross < -1e-12) negative = true
            if (positive && negative) return false
        }
        return true
    }

    private fun mercator(lat: Double) = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878)) / 2))
}
