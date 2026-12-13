package io.github.jcool_j.pocketil.transit

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.junit.Assert.*
import org.junit.Test

class TransitRouterTest {
    private fun trip(id: Int, times: IntArray, boards: Set<Int> = times.indices.toSet(),
                     alights: Set<Int> = times.indices.toSet()) = TransitTrip(id, id + 100, times, times,
        BooleanArray(times.size) { it in boards }, BooleanArray(times.size) { it in alights })
    private fun router(vararg patterns: TransitPattern, walk: Array<List<TransitWalkEdge>> = Array(6) { emptyList() }) =
        TransitRouter(6, patterns.toList(), walk)
    private fun TransitRouter.find(from: Int = 0, to: Int = 3, start: Int = 90, end: Int = 1000) =
        route(start, end, listOf(TransitAccess(from, 0)), listOf(TransitAccess(to, 0)))

    @Test fun overtakingAndPerTripShape() {
        val p = TransitPattern(intArrayOf(0, 1, 3), listOf(trip(1, intArrayOf(100, 170, 400)),
            trip(2, intArrayOf(125, 175, 220))))
        val result = router(p).find()!!
        val ride = result.legs.filterIsInstance<TransitLeg.Ride>().single()
        assertEquals(220, result.arrival)
        assertEquals(2, ride.trip)
        assertEquals(102, ride.shape)
        assertEquals(2, ride.toIndex)
    }

    @Test fun pickupAndDropoffAreIndependent() {
        val p = TransitPattern(intArrayOf(0, 1, 3), listOf(
            trip(1, intArrayOf(100, 120, 140), boards = setOf(1)),
            trip(2, intArrayOf(105, 125, 145), alights = setOf(1)),
            trip(3, intArrayOf(110, 130, 150))))
        assertEquals(3, router(p).find()!!.legs.filterIsInstance<TransitLeg.Ride>().single().trip)
        assertNull(router(p).find(end = 150))
    }

    @Test fun barrierRequiresExplicitTransferAndSameStopRequiresSlack() {
        val a = TransitPattern(intArrayOf(0, 1), listOf(trip(1, intArrayOf(100, 200))))
        val b = TransitPattern(intArrayOf(2, 3), listOf(trip(2, intArrayOf(260, 350))))
        val c = TransitPattern(intArrayOf(1, 3), listOf(trip(3, intArrayOf(250, 300))))
        assertNull(router(a, b, c).find())
        val paths = Array<List<TransitWalkEdge>>(6) { if (it == 1) listOf(TransitWalkEdge(2, 55)) else emptyList() }
        val route = router(a, b, c, walk = paths).find()!!
        assertEquals(350, route.arrival)
        assertTrue(TransitLeg.Transfer(1, 2, 55) in route.legs)
    }

    @Test fun repeatedStopPreservesBoardAndAlightPositions() {
        val p = TransitPattern(intArrayOf(0, 1, 0, 3), listOf(trip(1, intArrayOf(100, 120, 140, 180))))
        val ride = router(p).find(start = 130)!!.legs.filterIsInstance<TransitLeg.Ride>().single()
        assertEquals(2, ride.fromIndex)
        assertEquals(3, ride.toIndex)
    }

    @Test fun datesIncludingDayExceptionsAndOvernightRespectManifestAndDst() {
        val march = LocalDate.of(2026, 3, 26)
        val clock = TransitQueryClock(march, march.plusDays(4))
        val service = TransitService(march, march.plusDays(2), 0, mapOf(march to true, march.plusDays(1) to false))
        assertTrue(service.runs(march))
        assertFalse(service.runs(march.plusDays(1)))
        assertEquals(listOf(march.plusDays(1), march), clock.serviceDates(march.plusDays(1), 90_000))
        assertEquals(emptyList<LocalDate>(), clock.serviceDates(march.plusDays(5), 90_000))
        assertEquals(82_800L, ChronoUnit.SECONDS.between(clock.origin(march).toInstant(), clock.origin(march.plusDays(1)).toInstant()))
        assertEquals(7200, clock.elapsedSeconds(clock.origin(march.plusDays(1)), march, 90_000))
    }

    @Test fun fareNeverGuessesMissingOrAmbiguousRules() {
        val a = TransitStandardFare(800, "ILS")
        val b = TransitStandardFare(1400, "ILS")
        val fares = mapOf(9_950_052 to a, 2 to b, 3 to a)
        assertEquals(a, resolveStandardFare(intArrayOf(9_950_052, 3), fares::get))
        assertNull(resolveStandardFare(intArrayOf(9_950_052, 2), fares::get))
        assertNull(resolveStandardFare(intArrayOf(9_950_052, 7), fares::get))
        assertNull(resolveStandardFare(intArrayOf(), fares::get))
    }
}
