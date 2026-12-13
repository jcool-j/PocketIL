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
}
