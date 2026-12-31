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
    fun latestRegularDate(weekday: java.time.DayOfWeek): LocalDate? = null
    fun patternsForActiveDate(date: LocalDate): List<TransitPattern>
    fun patternsInWindow(date: LocalDate, start: Int, end: Int, checkActive: () -> Unit): List<TransitPattern> =
        patternsForActiveDate(date)
}

internal sealed interface TransitPlanResult {
    data object ScheduleUnavailable : TransitPlanResult
    data object NoWalkableStops : TransitPlanResult
    /** Bounded search, not a claim that no service exists that day. */
    data object NoRouteInWindow : TransitPlanResult
    data class NoHistoricalPattern(val coverageEnd: LocalDate) : TransitPlanResult
    data class NoEstimatedRoute(val coverageEnd: LocalDate, val sourceDates: Set<LocalDate>) : TransitPlanResult
    /** Separate from Found so estimated times and fares cannot be mistaken for published ones. */
    data class Estimated(val epoch: Instant, val itinerary: TransitItinerary, val coverageEnd: LocalDate,
                         val sourceDates: Set<LocalDate>) : TransitPlanResult
    data class Found(val epoch: Instant, val itinerary: TransitItinerary) : TransitPlanResult
}

/** Query-time adapter: no DB or timetable payload opens at app startup. */
internal class TransitPlanner(private val source: TransitDaySource, private val zone: ZoneId = ZoneId.of("Asia/Jerusalem"),
                              private val verifyTransfer: ((Int, Int) -> Int?)? = null) {
    fun plan(departure: Instant, maxSearchSeconds: Int, access: List<TransitAccess>, egress: List<TransitAccess>,
             checkActive: () -> Unit = {}): TransitPlanResult {
        require(maxSearchSeconds in 1..21_600)
        val zoned = departure.atZone(zone)
        val local = zoned.toLocalDate()
        val clock = TransitQueryClock(source.first, source.last, zone)
        if (local < source.first) return TransitPlanResult.ScheduleUnavailable
        if (local > source.last) return estimate(clock, zoned, maxSearchSeconds, access, egress, checkActive)
        val epoch = zoned.withNano(0)
        val start = if (zoned.nano == 0) 0 else 1
        // Coverage bounds service dates, not the last arrival. Final-day
        // trips can still legitimately run at 24:xx or later.
        val end = start + maxSearchSeconds
        val dates = clock.serviceDates(local, source.maxServiceSeconds).toMutableList()
        val nextDate = local.plusDays(1)
        // GTFS noon-minus-twelve can land before midnight on a spring
        // transition, so consult the next service date by instant as well.
        if (clock.covers(nextDate) && clock.origin(nextDate).toInstant().isBefore(epoch.plusSeconds(end.toLong()).toInstant()))
            dates.add(nextDate)
        val combined = shiftedPatterns(dates.map { it to clock.elapsedSeconds(epoch, it, 0) }, start, end, checkActive)
        val route = TransitRouter(source.stopCount, combined, source.transfers, verifyTransfer)
            .route(start, end, access, egress, checkActive = checkActive)
        return if (route != null) TransitPlanResult.Found(epoch.toInstant(), route) else TransitPlanResult.NoRouteInWindow
    }

    private fun estimate(clock: TransitQueryClock, zoned: java.time.ZonedDateTime, seconds: Int,
                         access: List<TransitAccess>, egress: List<TransitAccess>, checkActive: () -> Unit): TransitPlanResult {
        val epoch = zoned.withNano(0)
        val start = if (zoned.nano == 0) 0 else 1
        val end = start + seconds
        val local = zoned.toLocalDate()
        val primary = source.latestRegularDate(local.dayOfWeek)?.takeIf(clock::covers)
        val selected = mutableListOf<Pair<LocalDate, Int>>()
        val historicalDays = linkedSetOf<LocalDate>()
        for (dayDelta in -3L..1L) {
            val target = local.plusDays(dayDelta)
            val offset = Math.toIntExact(clock.origin(target).toEpochSecond() - epoch.toEpochSecond())
            if (offset >= end || offset + source.maxServiceSeconds < start) continue
            // The first expired night can still include published service.
            // Preserve its actual exceptions, even if that day had no trips.
            val history = when {
                target < source.first -> null
                clock.covers(target) -> target
                dayDelta == 0L -> primary
                else -> source.latestRegularDate(target.dayOfWeek)?.takeIf(clock::covers)
            } ?: continue
            historicalDays.add(history)
            selected.add(history to offset)
        }
        val patterns = shiftedPatterns(selected, start, end, checkActive)
        val route = TransitRouter(source.stopCount, patterns, source.transfers, verifyTransfer)
            .route(start, end, access, egress, checkActive = checkActive)
        if (route == null && primary == null) return TransitPlanResult.NoHistoricalPattern(source.last)
        return if (route == null) TransitPlanResult.NoEstimatedRoute(source.last, historicalDays)
        else TransitPlanResult.Estimated(epoch.toInstant(), route, source.last, historicalDays)
    }

    private fun shiftedPatterns(days: List<Pair<LocalDate, Int>>, start: Int, end: Int,
                                checkActive: () -> Unit): List<TransitPattern> {
        val combined = ArrayList<TransitPattern>()
        for ((date, offset) in days) {
            checkActive()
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
        return combined
    }

}
