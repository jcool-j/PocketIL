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

    @Test fun directedGraphDetourMissesFirstBusAndAnUnwalkablePairNeverRoutes() {
        val a = TransitPattern(intArrayOf(0, 1), listOf(trip(1, intArrayOf(100, 200))))
        val b = TransitPattern(intArrayOf(2, 3), listOf(trip(2, intArrayOf(240, 300)),
            trip(3, intArrayOf(390, 460))))
        val c = TransitPattern(intArrayOf(4, 3), listOf(trip(4, intArrayOf(265, 320))))
        val links = Array<List<TransitWalkEdge>>(6) {
            if (it == 1) listOf(TransitWalkEdge(2, 30), TransitWalkEdge(4, 600)) else emptyList()
        }
        val calls = mutableListOf<Pair<Int,Int>>()
        val router = TransitRouter(6, listOf(a,b,c), links) { src, dst ->
            calls.add(src to dst)
            if (dst == 2) 121 else null
        }
        val result = router.find()!!
        assertEquals(460, result.arrival)
        assertEquals(listOf(1 to 2, 1 to 4), calls)
        assertTrue(TransitLeg.Transfer(1, 2, 121) in result.legs)
        assertNull(TransitRouter(6, listOf(a,b,c), links) { _, _ -> null }.find())
        assertEquals(320, TransitRouter(6, listOf(a,b,c), links) { _, dst ->
            if (dst == 4) 40 else null
        }.find()!!.arrival)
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

    @Test fun agreesWithIndependentEventSearchOnRandomSyntheticNetworks() {
        val random = kotlin.random.Random(0x4A511)
        val cases = 600
        repeat(cases) { example ->
            val patterns = List(5) { p ->
                val stops = IntArray(random.nextInt(2, 6)) { random.nextInt(6) }
                TransitPattern(stops, List(4) { t ->
                    var clock = random.nextInt(40, 220)
                    val times = IntArray(stops.size) { clock.also { clock += random.nextInt(1, 45) } }
                    trip(4 * p + t, times, stops.indices.filter { random.nextBoolean() }.toSet(),
                        stops.indices.filter { random.nextBoolean() }.toSet())
                })
            }
            val links = Array<List<TransitWalkEdge>>(6) { from ->
                (0..5).filter { it != from && random.nextInt(6) == 0 }.map { TransitWalkEdge(it, random.nextInt(1, 35)) }
            }
            val start = random.nextInt(20, 150)
            val dest = random.nextInt(1, 6)
            val egress = random.nextInt(20)
            val oracle = java.util.PriorityQueue(compareBy<Triple<Int, Int, Int>> { it.first })
            oracle.add(Triple(start, 0, 0))
            val visited = mutableSetOf<Triple<Int, Int, Int>>()
            var expected: Int? = null
            while (oracle.isNotEmpty()) {
                val item = oracle.remove()
                if (!visited.add(item)) continue
                val (time, stop, n) = item
                if (n > 0 && stop == dest && time + egress < 280) expected = minOf(expected ?: Int.MAX_VALUE, time + egress)
                if (n == 3) continue
                val ready = if (n == 0) listOf(stop to time) else listOf(stop to time + 12) + links[stop].map { it.to to time + it.seconds }
                for ((from, earliest) in ready) for (p in patterns) for (t in p.trips) {
                    for (i in p.stops.indices) if (p.stops[i] == from && t.canBoard[i] && t.departures[i] >= earliest) {
                        for (j in i + 1 until p.stops.size) if (t.canAlight[j] && t.arrivals[j] < 280) {
                            oracle.add(Triple(t.arrivals[j], p.stops[j], n + 1))
                        }
                    }
                }
            }
            val actual = TransitRouter(6, patterns, links).route(start, 280, listOf(TransitAccess(0, 0)),
                listOf(TransitAccess(dest, egress)), maxBoardings = 3, sameStopTransferSeconds = 12)
            assertEquals("scenario $example", expected, actual?.arrival)
        }
    }

    @Test fun plannerOnlyLoadsActiveServiceDatesAndDoesNotRoutePastCoverage() {
        val date = LocalDate.of(2026, 12, 13)
        val clock = TransitQueryClock(date, date.plusDays(1))
        val loaded = mutableListOf<LocalDate>()
        val source = object : TransitDaySource {
            override val first = date
            override val last = date.plusDays(1)
            override val maxServiceSeconds = 90_000
            override val stopCount = 2
            override val transfers = Array<List<TransitWalkEdge>>(2) { emptyList() }
            override fun patternsForActiveDate(dateToLoad: LocalDate): List<TransitPattern> {
                loaded.add(dateToLoad)
                return if (dateToLoad == date) listOf(TransitPattern(intArrayOf(0, 1),
                    listOf(trip(7, intArrayOf(86_700, 87_000))))) else emptyList()
            }
        }
        val planner = TransitPlanner(source)
        val access = listOf(TransitAccess(0, 0))
        val egress = listOf(TransitAccess(1, 0))
        val night = planner.plan(clock.origin(date.plusDays(1)).toInstant(), 3600, access, egress)
        assertEquals(600, (night as TransitPlanResult.Found).itinerary.arrival)
        assertEquals(listOf(date.plusDays(1), date), loaded)
        val expired = planner.plan(clock.origin(date.plusDays(2)).toInstant(), 3600, access, egress)
        assertEquals(TransitPlanResult.NoHistoricalPattern(date.plusDays(1)), expired)
        assertEquals(listOf(date.plusDays(1), date, date.plusDays(1)), loaded)
    }

    @Test fun finalNightPreservesPublishedTripsAndCancellationsAcrossExpiry() {
        val last = LocalDate.of(2026, 12, 31)
        var cancelled = false
        val source = object : TransitDaySource {
            override val first = last.minusWeeks(1)
            override val last = LocalDate.of(2026, 12, 31)
            override val maxServiceSeconds = 90_000
            override val stopCount = 2
            override val transfers = Array<List<TransitWalkEdge>>(2) { emptyList() }
            override fun latestRegularDate(weekday: java.time.DayOfWeek) =
                if (weekday == last.dayOfWeek) first else null
            override fun patternsForActiveDate(date: LocalDate): List<TransitPattern> =
                if (date == first || date == last && !cancelled)
                    listOf(TransitPattern(intArrayOf(0, 1), listOf(trip(1, intArrayOf(86_520, 86_700)))))
                else emptyList()
        }
        val midnight = last.plusDays(1).atStartOfDay(java.time.ZoneId.of("Asia/Jerusalem")).toInstant()
        fun plan(offset: Long) = TransitPlanner(source).plan(midnight.plusSeconds(offset), 900,
            listOf(TransitAccess(0, 0)), listOf(TransitAccess(1, 0)))
        assertEquals(360, (plan(-60) as TransitPlanResult.Found).itinerary.arrival)
        assertEquals(300, (plan(0) as TransitPlanResult.Estimated).itinerary.arrival)
        cancelled = true
        assertEquals(TransitPlanResult.NoRouteInWindow, plan(-60))
        assertEquals(TransitPlanResult.NoHistoricalPattern(last), plan(0))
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
