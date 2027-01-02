package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import java.io.File
import java.lang.reflect.Proxy
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CompactTransitDayTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun compactSyntheticDbLazyWindowAndSelectedRideFare() {
        fun copy(name: String) = File(tmp.root, name).also { file ->
            requireNotNull(javaClass.getResourceAsStream("/staged-transit/$name")).use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }
        val first = LocalDate.of(2026, 12, 13)
        val second = first.plusDays(1)
        val last = first.plusDays(4)
        var opens = 0
        val source = CompactTransitDaySource(copy("compact.synthetic.sqlite"), first, last, 2,
            Array<List<TransitWalkEdge>>(2) { emptyList() }) { opens++; transitTestDb(it) }
        val planner = TransitPlanner(source)
        val clock = TransitQueryClock(first, last)
        val access = listOf(TransitAccess(0, 0)); val end = listOf(TransitAccess(1, 0))
        assertEquals(0, opens)
        assertEquals(TransitPlanResult.ScheduleUnavailable,
            planner.plan(clock.origin(first.minusDays(1)).toInstant(), 3600, access, end))
        assertEquals(0, opens)
        assertTrue(source.patternsInWindow(first, 700, 1000) {}.isEmpty())
        val route = planner.plan(clock.origin(second).toInstant(), 3600, access, end) as TransitPlanResult.Found
        assertEquals(300, route.itinerary.arrival)
        val fare = copy("fares.synthetic.pifr")
        assertEquals(TransitStandardFare(850, "ILS"), source.pricesFor(route, fare).single().publishedStandardFare)
        // Dec 14 (Monday) is explicitly removed and Dec 17 (Thursday)
        // explicitly added; neither is re-used for a future estimate.
        assertEquals(null, source.latestRegularDate(java.time.DayOfWeek.MONDAY))
        assertEquals(null, source.latestRegularDate(java.time.DayOfWeek.THURSDAY))
        val expiredSunday = first.plusWeeks(1)
        val estimate = planner.plan(expiredSunday.atStartOfDay(clock.zone).plusHours(23).plusMinutes(55).toInstant(),
            3600, access, end) as TransitPlanResult.Estimated
        assertEquals(600, estimate.itinerary.arrival)
        assertEquals(last, estimate.coverageEnd)
        assertTrue(first in estimate.sourceDates)
        // No Monday template, but Sunday's 24:05 trip still serves Monday morning.
        assertEquals(300, (planner.plan(expiredSunday.plusDays(1).atStartOfDay(clock.zone).toInstant(),
            3600, access, end) as TransitPlanResult.Estimated).itinerary.arrival)
        assertEquals(TransitPlanResult.NoHistoricalPattern(last),
            planner.plan(expiredSunday.minusDays(1).atStartOfDay(clock.zone).toInstant(), 3600, access, end))
        assertTrue(planner.plan(expiredSunday.atStartOfDay(clock.zone).plusHours(12).toInstant(),
            3600, access, end) is TransitPlanResult.NoEstimatedRoute)
        CompactFareIndex.open(fare).use {
            assertNull(it.publishedPrice(99, 1, 9_950_052, 1489))
            assertEquals(TransitStandardFare(850, "ILS"), it.publishedPrice(12, 1, 1489, 9_950_052))
            assertNull(it.publishedPrice(12, 2, 1489, 9_950_052))
        }
    }

    @Test fun coordinateQueryUsesSeparateWalkingGraphBeforeRouting() {
        val hub = tmp.newFolder()
        val graph = File(hub, "foot").apply { mkdir() }
        java.util.zip.ZipInputStream(requireNotNull(javaClass.getResourceAsStream("/staged-transit/foot-barrier.synthetic.zip"))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "properties.txt") continue
                require(entry.name.matches(Regex("[a-zA-Z0-9_]+")))
                File(graph, entry.name).outputStream().use { zip.copyTo(it) }
            }
        }
        val db = File(hub, "synthetic.sqlite")
        requireNotNull(javaClass.getResourceAsStream("/staged-transit/coordinate.synthetic.sqlite")).use { input ->
            db.outputStream().use { input.copyTo(it) }
        }
        val first = LocalDate.of(2026, 12, 13)
        val last = first.plusDays(4)
        val source = CompactTransitDaySource(db, first, last, 2, Array<List<TransitWalkEdge>>(2) { emptyList() }, ::transitTestDb)
        val clock = TransitQueryClock(first,last)
        val origin = TransitCoordinate(32.08, 34.782)
        val destination = TransitCoordinate(32.08, 34.784)
        requireNotNull(TransitFootAccess.open(graph)).use { foot ->
            val query = CoordinateTransitPlanner(source,foot)
            val moment = clock.origin(first.plusDays(1)).minusMinutes(10).toInstant()
            val found = query.plan(moment,3600,origin,destination) as TransitPlanResult.Found
            assertTrue(found.itinerary.legs.filterIsInstance<TransitLeg.Access>().single().seconds > 0)
            assertTrue(found.itinerary.legs.filterIsInstance<TransitLeg.Egress>().single().seconds > 0)
            val anchor = TransitCoordinate(32.08,34.78)
            assertTrue(checkNotNull(foot.path(origin,anchor)).size >= 2)
            assertNull(foot.path(origin,TransitCoordinate(33.0,35.0)))
            assertEquals(listOf(0), foot.access(origin,source.nearbyStops(origin)).map { it.stop })
            assertEquals(listOf(1), foot.egress(destination,source.nearbyStops(destination)).map { it.stop })
            assertEquals(TransitPlanResult.NoWalkableStops,
                query.plan(moment,3600,origin,TransitCoordinate(33.0,35.0)))
        }
    }

    @Test fun swapVerifiedSyntheticGenerationsWithoutChangingTheCoordinatePlanner() {
        val graph = tmp.newFolder("shared-foot")
        java.util.zip.ZipInputStream(requireNotNull(javaClass.getResourceAsStream("/staged-transit/foot-barrier.synthetic.zip"))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "properties.txt") continue
                require(entry.name.matches(Regex("[a-zA-Z0-9_]+")))
                File(graph, entry.name).outputStream().use { zip.copyTo(it) }
            }
        }
        val root = tmp.newFolder("switch-store")
        val store = TransitGenerationStore(root)
        fun stage(id: String, database: String, fare: String) = File(root,"stage-$id").apply {
            check(mkdir())
            for ((input, output) in listOf(database to "schedule.sqlite", fare to "fare.pifr")) {
                requireNotNull(this@CompactTransitDayTest.javaClass.getResourceAsStream("/staged-transit/$input")).use { bytes ->
                    File(this,output).outputStream().use { bytes.copyTo(it) }
                }
            }
        }
        val first = LocalDate.of(2026, 12, 13)
        val last = first.plusDays(4)
        val departure = TransitQueryClock(first,last).origin(first.plusDays(1)).minusMinutes(10).toInstant()
        val origin = TransitCoordinate(32.08, 34.782)
        val destination = TransitCoordinate(32.08, 34.784)
        requireNotNull(TransitFootAccess.open(graph)).use { foot ->
            fun query(folder: File): Triple<Int, Int, TransitStandardFare?> {
                val source = CompactTransitDaySource(File(folder,"schedule.sqlite"),first,last,2,
                    Array<List<TransitWalkEdge>>(2) { emptyList() }, ::transitTestDb)
                val result = CoordinateTransitPlanner(source,foot).plan(departure,3600,origin,destination) as TransitPlanResult.Found
                val ride = result.itinerary.legs.filterIsInstance<TransitLeg.Ride>().single()
                return Triple(ride.departure,ride.arrival,source.pricesFor(result,File(folder,"fare.pifr")).single().publishedStandardFare)
            }
            fun preflight(expected: Triple<Int, Int, TransitStandardFare?>): (File) -> Unit = { folder ->
                val actual = query(folder)
                require(actual == expected) { "Expected $expected from the synthetic pair, got $actual" }
            }
            val a = Triple(660,900,TransitStandardFare(850,"ILS"))
            val b = Triple(1020,1320,TransitStandardFare(1130,"ILS"))
            val tokenA = "a".repeat(64)
            val tokenB = "b".repeat(64)
            val old = store.publish(tokenA,stage("a","coordinate.synthetic.sqlite","fares.synthetic.pifr"),preflight(a))
            assertEquals(a,query(checkNotNull(store.activeDirectory())))
            val mixed = stage("mixed","switch-b.synthetic.sqlite","fares.synthetic.pifr")
            assertNull(query(mixed).third)
            assertThrows(IllegalArgumentException::class.java) { store.publish(tokenB,mixed,preflight(b)) }
            assertEquals(old,store.activeDirectory())
            val future = stage("future","switch-b.synthetic.sqlite","switch-b.synthetic.pifr")
            SQLiteDatabase.openDatabase(File(future,"schedule.sqlite").path,null,SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("UPDATE status SET version=4")
            }
            assertThrows(IllegalArgumentException::class.java) { store.publish(tokenB,future,preflight(b)) }
            assertEquals(a,query(checkNotNull(store.activeDirectory())))
            val next = store.publish(tokenB,stage("b","switch-b.synthetic.sqlite","switch-b.synthetic.pifr"),preflight(b))
            assertEquals(next,TransitGenerationStore(root).activeDirectory())
            assertEquals(b,query(next))
            assertEquals(a,query(old))
        }
    }

}

internal fun transitTestDb(file: File): SQLiteConnection {
    val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
    return object : SQLiteConnection {
        override fun close() = db.close()
        override fun prepare(sql: String): SQLiteStatement {
            val args = sortedMapOf<Int, String>(); var row: android.database.Cursor? = null
            return Proxy.newProxyInstance(SQLiteStatement::class.java.classLoader, arrayOf(SQLiteStatement::class.java)) { _, method, values ->
                val index = values?.getOrNull(0) as? Int ?: 0
                when (method.name) {
                    "close" -> row?.close()
                    "bindText", "bindLong", "bindDouble" -> args[index] = values[1].toString()
                    "step" -> (row ?: db.rawQuery(sql, args.values.toTypedArray()).also { row = it }).moveToNext()
                    "getLong" -> row!!.getLong(index)
                    "getText" -> row!!.getString(index)
                    "getBlob" -> row!!.getBlob(index)
                    "getDouble" -> row!!.getDouble(index)
                    "isNull" -> row!!.isNull(index)
                    else -> error("Unexpected statement call ${method.name}")
                }
            } as SQLiteStatement
        }
    }
}
