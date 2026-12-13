package io.github.jcool_j.pocketil.transit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Implementations read only the selected service day's timetable payload.
 * This private contract has no official-feed implementation or downloader. */
internal interface TransitDaySource {
    val first: LocalDate
    val last: LocalDate
    val maxServiceSeconds: Int
    val stopCount: Int
    val transfers: Array<List<TransitWalkEdge>>
    fun patternsForActiveDate(date: LocalDate): List<TransitPattern>
    fun patternsInWindow(date: LocalDate, start: Int, end: Int, checkActive: () -> Unit): List<TransitPattern> =
        patternsForActiveDate(date)
}

internal sealed interface TransitPlanResult {
    data object ScheduleUnavailable : TransitPlanResult
    /** Bounded search, not a claim that no service exists that day. */
    data object NoRouteInWindow : TransitPlanResult
    data class Found(val epoch: Instant, val itinerary: TransitItinerary) : TransitPlanResult
}

/** Query-time adapter: no DB or timetable payload opens at app startup. */
internal class TransitPlanner(private val source: TransitDaySource, private val zone: ZoneId = ZoneId.of("Asia/Jerusalem")) {
    fun plan(departure: Instant, maxSearchSeconds: Int, access: List<TransitAccess>, egress: List<TransitAccess>,
             checkActive: () -> Unit = {}): TransitPlanResult {
        require(maxSearchSeconds in 1..21_600)
        val zoned = departure.atZone(zone)
        val local = zoned.toLocalDate()
        val clock = TransitQueryClock(source.first, source.last, zone)
        if (!clock.covers(local)) return TransitPlanResult.ScheduleUnavailable
        val lastInstant = source.last.plusDays(1).atStartOfDay(zone).toInstant()
        val epoch = zoned.withNano(0)
        val start = if (zoned.nano == 0) 0 else 1
        val end = minOf(start + maxSearchSeconds, (lastInstant.epochSecond - epoch.toEpochSecond()).toInt())
        if (start >= end) return TransitPlanResult.ScheduleUnavailable
        val dates = clock.serviceDates(local, source.maxServiceSeconds).toMutableList()
        val nextDate = local.plusDays(1)
        // GTFS noon-minus-twelve can land before midnight on a spring
        // transition, so consult the next service date by instant as well.
        if (clock.covers(nextDate) && clock.origin(nextDate).toInstant().isBefore(epoch.plusSeconds(end.toLong()).toInstant()))
            dates.add(nextDate)
        val combined = ArrayList<TransitPattern>()
        for (date in dates) {
            checkActive()
            val offset = clock.elapsedSeconds(epoch, date, 0)
            for (p in source.patternsInWindow(date, start - offset, end - offset, checkActive)) {
                checkActive()
                val trips = p.trips.mapNotNull { t ->
                    if (t.departures.first() + offset >= end || t.arrivals.last() + offset < start) null
                    else TransitTrip(t.id, t.shapeId,
                        IntArray(t.arrivals.size) { t.arrivals[it] + offset },
                        IntArray(t.departures.size) { t.departures[it] + offset }, t.canBoard, t.canAlight)
                }
                if (trips.isNotEmpty()) combined.add(TransitPattern(p.stops, trips))
            }
        }
        val route = TransitRouter(source.stopCount, combined, source.transfers)
            .route(start, end, access, egress, checkActive = checkActive)
        return if (route != null) TransitPlanResult.Found(epoch.toInstant(), route) else TransitPlanResult.NoRouteInWindow
    }
}
