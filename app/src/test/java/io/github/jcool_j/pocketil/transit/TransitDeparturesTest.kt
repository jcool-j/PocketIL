package io.github.jcool_j.pocketil.transit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class TransitDeparturesTest {
    private val sunday = LocalDate.of(2026, 12, 13)
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val source = object : TransitDaySource {
        override val first = sunday
        override val last = sunday.plusDays(2)
        override val stopCount = 3
        override val maxServiceSeconds = 91000
        override val transfers = Array<List<TransitWalkEdge>>(3) { emptyList() }
        override fun latestRegularDate(weekday: java.time.DayOfWeek) =
            first.takeIf { it.dayOfWeek == weekday }
        override fun patternsForActiveDate(date: LocalDate): List<TransitPattern> {
            if (date != first) return emptyList()
            val trips = (0..12).reversed().map { i ->
                val times = intArrayOf(86340, 86400 + i*60, 90000)
                TransitTrip(i, 0, times, times, booleanArrayOf(true, i != 2, true), BooleanArray(3) { true })
            }
            return listOf(TransitPattern(intArrayOf(0,1,2), trips))
        }
    }

    @Test fun overnightBoardUsesIsraelTimeHonorsPickupAndOmitsTerminalOrPastCalls() {
        val now = sunday.plusDays(1).atStartOfDay(zone).toInstant().plusMillis(20)
        val window = checkNotNull(TransitPlanner(source).window(now, 5400))
        val calls = TransitDepartures.calls(source, window, setOf(0,1,2))
        assertFalse(window.estimated)
        assertEquals(setOf(1), calls.keys)
        assertEquals(listOf(1,3,4,5,6,7,8,9,10,11), calls[1]!!.map { it.trip })
        assertEquals(2, calls[1]!!.first().direction)
        assertEquals(60L, calls[1]!!.first().at.epochSecond - now.epochSecond)
    }

    @Test fun noSubstitutionOnCancelledDayAndNoLiveClaimForStaleBoard() {
        val planner = TransitPlanner(source)
        val night = sunday.plusDays(2).atStartOfDay(zone).toInstant()
        assertTrue(TransitDepartures.calls(source, planner.window(night, 5400)!!, setOf(1)).isEmpty())
        val future = sunday.plusWeeks(4).plusDays(1).atStartOfDay(zone).toInstant()
        val window = checkNotNull(planner.window(future, 5400))
        assertTrue(window.estimated)
        assertEquals(future, TransitDepartures.calls(source, window, setOf(1))[1]!!.first().at)
        assertNull(planner.window(sunday.minusDays(1).atStartOfDay(zone).toInstant(), 5400))
    }
}
