package io.github.jcool_j.pocketil.transit

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal data class TransitService(val first: LocalDate, val last: LocalDate, val weekdays: Int,
                                   val exceptions: Map<LocalDate, Boolean> = emptyMap()) {
    init { require(first <= last && weekdays in 0..127) }
    fun runs(date: LocalDate): Boolean = exceptions[date] ?: (date in first..last &&
        weekdays and (1 shl (date.dayOfWeek.value - 1)) != 0)
}

/** GTFS schedule times are measured from local noon minus 12 hours. Keep them
 * as elapsed instants through DST (not local midnight plus wall-clock hours). */
internal class TransitQueryClock(private val coverageStart: LocalDate, private val coverageEnd: LocalDate,
                                 val zone: ZoneId = ZoneId.of("Asia/Jerusalem")) {
    init { require(coverageStart <= coverageEnd) }
    fun covers(date: LocalDate) = date in coverageStart..coverageEnd
    fun origin(date: LocalDate): ZonedDateTime = date.atTime(12, 0).atZone(zone).minusHours(12)

    /** Candidates can include a previous service day, but never one outside
     * the manifest. Bound the number of lookback days by the validated feed. */
    fun serviceDates(date: LocalDate, maxServiceSeconds: Int): List<LocalDate> {
        require(maxServiceSeconds in 0..259_199)
        if (!covers(date)) return emptyList()
        val earliest = date.atStartOfDay(zone).toInstant()
        return (0..3).map { date.minusDays(it.toLong()) }.filter { service ->
            covers(service) && (service == date || !origin(service).toInstant().plusSeconds(maxServiceSeconds.toLong()).isBefore(earliest))
        }
    }

    fun elapsedSeconds(epoch: ZonedDateTime, date: LocalDate, offset: Int): Int {
        require(covers(date) && offset in 0..259_199)
        return Math.toIntExact(ChronoUnit.SECONDS.between(epoch.toInstant(), origin(date).toInstant()) + offset)
    }
}

/** Precedence is resolved by the schema-specific compiler. A runtime key is
 * exact, operator-aware, directed, and deliberately uses 32-bit feed IDs. */
internal data class TransitFareKey(val operator: Int, val route: Int, val fromZone: Int, val toZone: Int)
internal data class TransitStandardFare(val minorUnits: Int, val currency: String) {
    init { require(minorUnits >= 0 && currency.matches(Regex("[A-Z]{3}"))) }
}

/** Keep missing price references as unknown. Conflicting applicable rules must
 * yield no price, including the case where only one competing rule has a price. */
internal fun resolveStandardFare(applicableFareIds: IntArray,
                                priceForId: (Int) -> TransitStandardFare?): TransitStandardFare? {
    if (applicableFareIds.isEmpty()) return null
    val first = priceForId(applicableFareIds[0]) ?: return null
    return first.takeIf { applicableFareIds.all { id -> priceForId(id) == first } }
}
