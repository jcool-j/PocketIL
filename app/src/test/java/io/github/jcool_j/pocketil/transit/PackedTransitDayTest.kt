package io.github.jcool_j.pocketil.transit

import java.io.DataOutputStream
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackedTransitDayTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = LocalDate.of(2026, 12, 13)
    private fun source() = PackedTransitDaySource(tmp.root, day, day.plusDays(1), 100_000, 2,
        Array<List<TransitWalkEdge>>(2) { emptyList() })

    private fun payload(dateCode: Int = day.toEpochDay().toInt(), size: Int = 1, lastArrival: Int = 1000,
                        flags: Int = 2, trailing: Boolean = false): File {
        val f = File(tmp.root, "day-${day.toEpochDay()}.bin")
        DataOutputStream(f.outputStream()).use { w ->
            intArrayOf(PackedTransitDaySource.MAGIC, PackedTransitDaySource.SCHEMA, dateCode, 1,
                2, size, 0, 1, 472, 80).forEach(w::writeInt)
            w.writeInt(800); w.writeInt(801); w.writeByte(1)
            w.writeInt(lastArrival); w.writeInt(1001); w.writeByte(flags)
            if (trailing) w.writeByte(1)
        }
        return f
    }

    @Test fun readSelectedDayAndRouteItsSyntheticTrip() {
        val source = source()
        val name = "day-${day.toEpochDay()}.bin"
        requireNotNull(javaClass.getResourceAsStream("/$name")).use { stream ->
            File(tmp.root, name).outputStream().use { stream.copyTo(it) }
        }
        val trip = source.patternsForActiveDate(day).single().trips.single()
        assertEquals(472, trip.id)
        assertEquals(80, trip.shapeId)
        assertFalse(trip.canAlight[0]); assertFalse(trip.canBoard[1])
        val result = TransitPlanner(source).plan(TransitQueryClock(day, day).origin(day).toInstant(),
            3600, listOf(TransitAccess(0, 0)), listOf(TransitAccess(1, 0)))
        assertEquals(1000, (result as TransitPlanResult.Found).itinerary.arrival)
    }

    @Test fun rejectWrongDayTruncationHugeCountsInvalidTimesAndFlags() {
        val s = source()
        fun reject(write: () -> Unit) {
            write()
            assertThrows(IllegalArgumentException::class.java) { s.patternsForActiveDate(day) }
        }
        reject { payload(dateCode = 0) }
        reject { payload(size = Int.MAX_VALUE) }
        reject { payload(lastArrival = 400) }
        reject { payload(flags = 8) }
        reject { payload(trailing = true) }
        reject { payload().writeBytes(ByteArray(20)) }
        assertThrows(IllegalArgumentException::class.java) { s.patternsForActiveDate(day.plusDays(1)) }
    }
}
