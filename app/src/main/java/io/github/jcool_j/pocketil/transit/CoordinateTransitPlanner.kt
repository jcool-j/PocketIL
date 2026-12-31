package io.github.jcool_j.pocketil.transit

import java.time.Instant
import java.time.ZoneId

/** Private integration path. Call on a worker thread with verified files and
 * the dedicated foot graph already loaded. No car or straight-line substitute. */
internal class CoordinateTransitPlanner(
    private val source: CompactTransitDaySource,
    private val foot: TransitFootAccess,
    private val zone: ZoneId = ZoneId.of("Asia/Jerusalem"),
) {
    fun mapGeometry(result: TransitPlanResult, origin: TransitCoordinate, destination: TransitCoordinate,
                    geometry: TransitGeometryIndex): TransitMapGeometry = TransitMapGeometry.from(result,origin,destination,
        source::stopCoordinate,{ source.rideGeometry(it,geometry) },foot::path)

    fun plan(departure: Instant, seconds: Int, from: TransitCoordinate, to: TransitCoordinate,
             checkActive: () -> Unit = {}): TransitPlanResult {
        require(seconds in 1..21600)
        if (departure.atZone(zone).toLocalDate() < source.first) return TransitPlanResult.ScheduleUnavailable
        val a = foot.access(from, source.nearbyStops(from), checkActive)
        val b = foot.egress(to, source.nearbyStops(to), checkActive)
        if (a.isEmpty() || b.isEmpty()) return TransitPlanResult.NoWalkableStops
        return TransitPlanner(source, zone).plan(departure, seconds, a, b, checkActive)
    }
}
