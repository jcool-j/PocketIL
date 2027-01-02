package io.github.jcool_j.pocketil.transit

import com.graphhopper.GHRequest
import com.graphhopper.GraphHopper
import com.graphhopper.config.Profile
import com.graphhopper.jackson.Jackson
import com.graphhopper.routing.WeightingFactory
import com.graphhopper.routing.weighting.AbstractWeighting
import com.graphhopper.routing.weighting.TurnCostProvider
import com.graphhopper.util.CustomModel
import com.graphhopper.util.DistanceCalcEarth
import com.graphhopper.util.EdgeIteratorState
import java.io.Closeable
import java.io.File
import kotlin.math.ceil

internal data class TransitCoordinate(val lat: Double, val lon: Double)
internal data class TransitStopPoint(val stop: Int, val coordinate: TransitCoordinate)

/** Uses a separate pedestrian CH graph. No car or straight-line fallback. */
internal class TransitFootAccess private constructor(private val graph: GraphHopper) : Closeable {
    fun access(origin: TransitCoordinate, nearby: List<TransitStopPoint>, checkActive: () -> Unit = {}) =
        nearby.mapNotNull { (id, stop) -> checkActive(); seconds(origin, stop, ACCESS)?.let { TransitAccess(id, it) } }

    fun egress(destination: TransitCoordinate, nearby: List<TransitStopPoint>, checkActive: () -> Unit = {}) =
        nearby.mapNotNull { (id, stop) -> checkActive(); seconds(stop, destination, ACCESS)?.let { TransitAccess(id, it) } }

    private fun seconds(from: TransitCoordinate, to: TransitCoordinate, limits: Limits): Int? =
        verified(from,to,limits)?.second

    /** Nearby stops may snap to one point across a divider. Do not invent
     * a crossing out of snap connectors alone for separated platforms. */
    fun transferSeconds(from: TransitCoordinate, to: TransitCoordinate): Int? {
        val (path, seconds) = verified(from, to, TRANSFER) ?: return null
        val direct = DistanceCalcEarth.DIST_EARTH.calcDist(from.lat, from.lon, to.lat, to.lon)
        if (direct > 12 && path.distance < 1) return null
        return seconds
    }

    /** Show only graph-produced points; never draw a snap connector across a barrier. */
    fun path(from: TransitCoordinate, to: TransitCoordinate): List<TransitCoordinate>? =
        verified(from,to,ACCESS)?.first?.points?.let { points ->
            List(points.size()) { TransitCoordinate(points.getLat(it),points.getLon(it)) }
        }?.takeIf { it.size >= 2 }

    /** A whole walking trip from the origin to the destination, for the
     * walk-only mode. Real graph distance and time, never a straight line. */
    data class WalkRoute(val seconds: Int, val meters: Double, val points: List<TransitCoordinate>)

    fun walkRoute(from: TransitCoordinate, to: TransitCoordinate): WalkRoute? {
        val (route, seconds) = verified(from, to, WALK_ONLY) ?: return null
        val points = route.points
        val line = List(points.size()) { TransitCoordinate(points.getLat(it), points.getLon(it)) }
        return WalkRoute(seconds, route.distance, line).takeIf { it.points.size >= 2 }
    }

    /** One walking leg as the graph routed it, with the snap distances added at
     * both ends. A leg is rejected only when it is outside the limits for its
     * purpose; the rider may walk the first and last mile, not across a city. */
    private fun verified(from: TransitCoordinate, to: TransitCoordinate,
                         limits: Limits): Pair<com.graphhopper.ResponsePath,Int>? {
        val response = graph.route(GHRequest(from.lat, from.lon, to.lat, to.lon).setProfile("foot"))
        if (response.hasErrors()) return null
        val route = response.best
        val points = route.waypoints
        if (points.size() != 2) return null
        val start = DistanceCalcEarth.DIST_EARTH.calcDist(from.lat, from.lon, points.getLat(0), points.getLon(0))
        val end = DistanceCalcEarth.DIST_EARTH.calcDist(to.lat, to.lon, points.getLat(1), points.getLon(1))
        if (start > limits.snap || end > limits.snap) return null
        if (route.distance + start + end > limits.walk) return null
        return ceil(route.time / 1000.0 + start + end).toInt().takeIf { it in 0..limits.seconds }
            ?.let { route to it }
    }

    private data class Limits(val snap: Double, val walk: Double, val seconds: Int)

    override fun close() = graph.close()

    companion object {
        /** Identical JSON to BuildFootGraph. CH loads the prepared weights; this
         * manual weighting removes the Janino dependency from the app. */
        private const val MODEL = """{"priority":[{"if":"!foot_access || hike_rating >= 2","multiply_by":"0"}],"speed":[{"if":"true","limit_to":"foot_average_speed"}]}"""

        /** First and last mile: no distance cut-off. If the rider has to walk
         * to the nearest stop, that walk is part of the trip and the router
         * weighs it against the rest; only the time bound applies. The snap
         * tolerance covers a fix inside a building or a courtyard, and a
         * larger one would start the walk somewhere the rider is not. */
        private val ACCESS = Limits(snap = 100.0, walk = Double.MAX_VALUE, seconds = 7200)

        /** Between platforms the walk stays short; a long one would invent a
         * trip across town that no timetable supports. */
        private val TRANSFER = Limits(snap = 35.0, walk = 1000.0, seconds = 7200)

        /** Walk-only mode: the rider chose to walk, so the whole trip is the
         * leg. Only the snap tolerance and a sanity bound on time apply. */
        private val WALK_ONLY = Limits(snap = 100.0, walk = Double.MAX_VALUE, seconds = 12 * 3600)
        fun open(directory: File): TransitFootAccess? {
            if (!File(directory, "properties").isFile) return null
            val graph = DeviceFootGraph().apply {
                setGraphHopperLocation(directory.absolutePath)
                setProfiles(Profile("foot").setCustomModel(Jackson.newObjectMapper().readValue(MODEL, CustomModel::class.java)))
                isAllowWrites = false
            }
            return try {
                if (!graph.load()) { graph.close(); null } else TransitFootAccess(graph)
            } catch (e: Exception) {
                graph.close()
                throw e
            }
        }
    }

    private class DeviceFootGraph : GraphHopper() {
        override fun createWeightingFactory(): WeightingFactory = WeightingFactory { _, _, _ ->
            val em = encodingManager
            val access = em.getBooleanEncodedValue("foot_access")
            val speed = em.getDecimalEncodedValue("foot_average_speed")
            val hike = em.getIntEncodedValue("hike_rating")
            object : AbstractWeighting(access, speed, TurnCostProvider.NO_TURN_COST_PROVIDER) {
                override fun getName() = "custom"
                override fun calcMinWeightPerDistance() = 3.6 / 15.0
                override fun calcEdgeWeight(edge: EdgeIteratorState, reverse: Boolean): Double {
                    if (!(if (reverse) edge.getReverse(access) else edge.get(access)) || edge.get(hike) >= 2)
                        return Double.POSITIVE_INFINITY
                    val v = if (reverse) edge.getReverse(speed) else edge.get(speed)
                    return if (v > 0) edge.distance / (v / 3.6) else Double.POSITIVE_INFINITY
                }
                override fun calcEdgeMillis(edge: EdgeIteratorState, reverse: Boolean): Long {
                    val v = if (reverse) edge.getReverse(speed) else edge.get(speed)
                    return if (v > 0) Math.round(edge.distance / (v / 3.6) * 1000.0) else Long.MAX_VALUE / 4
                }
            }
        }
    }
}
