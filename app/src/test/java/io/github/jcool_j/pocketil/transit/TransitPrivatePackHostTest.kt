package io.github.jcool_j.pocketil.transit

import java.io.File
import java.time.DayOfWeek
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/** Opt-in host-only check. Never package the source pack as test resources. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TransitPrivatePackHostTest {
    @Test fun verifiedPackLoadsTimetableTransfersGeometryAndWalkingGraph() {
        val directory = System.getenv("POCKETIL_PRIVATE_TEST_PACK")
        val pin = System.getenv("POCKETIL_PRIVATE_TEST_PIN")
        assumeTrue(directory != null && pin != null)
        val pack = TransitPackManifest.verify(File(checkNotNull(directory)),File(checkNotNull(pin)).readText().trim())
        val source = CompactTransitDaySource.fromPack(pack, ::transitTestDb)
        assertTrue(source.transfers.any { it.isNotEmpty() })
        assertNotNull(source.latestRegularDate(DayOfWeek.SUNDAY))
        val patterns = source.patternsInWindow(source.first, 7 * 3600, 7 * 3600 + 1800) {}
        val shaped = patterns.flatMap { it.trips }.first { it.shapeId >= 0 }
        TransitGeometryIndex.open(pack.geometry).use {
            assertNull(it.load(-1))
            assertTrue(checkNotNull(it.load(shaped.shapeId)).size >= 2)
        }
        TransitGeometryIndex.open(pack.geometry).use { index ->
            var accepted = 0
            var omitted = 0
            val sample = patterns.filter { it.stops.size >= 4 && it.trips.any { trip -> trip.shapeId >= 0 } }.take(100)
            for (pattern in sample) {
                val trip = pattern.trips.first { it.shapeId >= 0 }
                val ride = TransitLeg.Ride(trip.id,trip.shapeId,1,3,pattern.stops[1],pattern.stops[3],trip.departures[1],trip.arrivals[3])
                val path = source.rideGeometry(ride,index)
                if (path == null) omitted++ else {
                    assertTrue(path.size >= 2)
                    accepted++
                }
            }
            assertEquals(100, accepted+omitted)
            assertTrue(accepted > 0)
            println("PRIVATE_GEOMETRY sample=${sample.size} accepted=$accepted withheld=$omitted")
        }
        CompactFareIndex.open(pack.fares).use { assertNull(it.publishedPrice(Int.MAX_VALUE,Int.MAX_VALUE,1,2)) }
        requireNotNull(TransitFootAccess.open(pack.foot)).use { foot ->
            val ids = source.transfers.indices.filter { source.transfers[it].isNotEmpty() }.take(200)
            val a = ids.first()
            val b = source.transfers[a].first().to
            val points = transitTestDb(pack.timetable).use { db ->
                db.prepare("SELECT id,lat,lon FROM stops WHERE id IN ($a,$b) ORDER BY id").use {
                    buildList { while (it.step()) add(TransitStopPoint(it.getLong(0).toInt(),TransitCoordinate(it.getDouble(1),it.getDouble(2)))) }
                }
            }
            val start = points.single { it.stop == a }
            val end = points.single { it.stop == b }
            assertTrue(foot.access(start.coordinate,listOf(end)).isNotEmpty())
        }
    }

    /** Local benchmark, never write a stop, line, timetable or endpoint to a log. */
    @Test fun privateTransferQueryMeasuresGraphRouting() {
        val dir = System.getenv("POCKETIL_PRIVATE_TEST_PACK")
        val pin = System.getenv("POCKETIL_PRIVATE_TEST_PIN")
        assumeTrue(dir != null && pin != null)
        val pack = TransitPackManifest.verify(File(checkNotNull(dir)), File(checkNotNull(pin)).readText().trim())
        val source = CompactTransitDaySource.fromPack(pack, ::transitTestDb)
        val day = generateSequence(source.first) { it.plusDays(1) }.takeWhile { it <= source.last }
            .first { it.dayOfWeek.value !in 5..6 }
        val start = day.atTime(8,0).atZone(java.time.ZoneId.of("Asia/Jerusalem"))
        val origin = TransitCoordinate(32.0735,34.7795)
        val destinations = listOf(TransitCoordinate(32.1120,34.8000), TransitCoordinate(32.0933,34.8683),
            TransitCoordinate(32.0328,34.8321), TransitCoordinate(32.0841,34.8860))
        val runtime = Runtime.getRuntime()
        var high = 0L
        val elapsed = mutableListOf<Long>()
        var walks = 0
        requireNotNull(TransitFootAccess.open(pack.foot)).use { foot ->
            val planner = CoordinateTransitPlanner(source, foot)
            for (to in destinations) {
                val t = System.nanoTime()
                val result = planner.plan(start.toInstant(), 7200, origin, to) {
                    high = maxOf(high, runtime.totalMemory() - runtime.freeMemory())
                }
                elapsed.add((System.nanoTime()-t)/1_000_000)
                if (result !is TransitPlanResult.Found) continue
                for (walk in result.itinerary.legs.filterIsInstance<TransitLeg.Transfer>()) {
                    if (walk.from == walk.to) continue
                    val actual = checkNotNull(foot.transferSeconds(checkNotNull(source.stopCoordinate(walk.from)),
                        checkNotNull(source.stopCoordinate(walk.to))))
                    assertEquals(maxOf(actual, 20), walk.seconds)
                    walks++
                }
            }
        }
        println("PRIVATE_BENCHMARK ms=$elapsed sampledHeapMiB=${high shr 20} verifiedWalks=$walks")
        assertTrue("No between-stop transfer in the sample", walks > 0)
    }
}
