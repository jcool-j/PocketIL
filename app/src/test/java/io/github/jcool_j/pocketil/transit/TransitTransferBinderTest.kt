package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitTransferBinderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun timetable(stops: List<Pair<Double, Double>>): File {
        val file = File(tmp.root, "timetable.sqlite")
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.execSQL("CREATE TABLE stops(id INTEGER PRIMARY KEY, global_id TEXT, lat REAL, lon REAL, label TEXT, zone TEXT)")
        db.beginTransaction()
        stops.forEachIndexed { index, (lat, lon) ->
            db.execSQL("INSERT INTO stops VALUES($index,'s$index',$lat,$lon,'stop $index','1')")
        }
        db.setTransactionSuccessful()
        db.endTransaction()
        db.close()
        return file
    }

    @Test fun linksNearbyStopsBothWaysAndSkipsDistantOnes() {
        // Two stops about 50 m apart, one about 2 km away.
        val file = timetable(listOf(32.0735 to 34.7795, 32.0739 to 34.7799, 32.0915 to 34.7795))
        assertFalse(TransitTransferBinder.hasLinks(file))
        val written = TransitTransferBinder.bind(file, { _, _ -> 75 })
        assertEquals(2, written)
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        val rows = ArrayList<String>()
        db.rawQuery("SELECT src,dst,seconds FROM transfers ORDER BY src,dst", null).use { cursor ->
            while (cursor.moveToNext()) rows.add("${cursor.getLong(0)}>${cursor.getLong(1)}:${cursor.getLong(2)}")
        }
        db.close()
        assertEquals(listOf("0>1:75", "1>0:75"), rows)
        assertTrue(TransitTransferBinder.hasLinks(file))
    }

    @Test fun anUnreachablePairWritesNoLinkAndAnExistingTableIsLeftAlone() {
        val file = timetable(listOf(32.0735 to 34.7795, 32.0739 to 34.7799))
        assertEquals(0, TransitTransferBinder.bind(file, { _, _ -> null }))
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("INSERT INTO transfers VALUES(0,1,90)")
        db.close()
        assertEquals(0, TransitTransferBinder.bind(file, { _, _ -> 30 }))
        val check = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        val seconds = check.rawQuery("SELECT seconds FROM transfers", null).use {
            it.moveToFirst(); it.getLong(0)
        }
        check.close()
        assertEquals(90L, seconds)
    }

    /** The chain that matters: the links the binder writes are the ones the
     * reader hands the router, and they are what lets a trip change stops. */
    @Test fun theWrittenLinksLetAJourneyChangeStopsMidTrip() {
        // Stops 0, 1 and 2 are a short walk apart; stop 3 is across town.
        val file = timetable(listOf(32.0735 to 34.7795, 32.0739 to 34.7799,
            32.0743 to 34.7803, 32.0915 to 34.7795))
        TransitTransferBinder.bind(file, { _, _ -> 40 })

        val links = Array(4) { mutableListOf<TransitWalkEdge>() }
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        db.rawQuery("SELECT src,dst,seconds FROM transfers ORDER BY src,dst", null).use { cursor ->
            while (cursor.moveToNext()) {
                links[cursor.getLong(0).toInt()].add(
                    TransitWalkEdge(cursor.getLong(1).toInt(), cursor.getLong(2).toInt()))
            }
        }
        db.close()

        fun trip(id: Int, times: IntArray) = TransitTrip(id, id + 100, times, times,
            BooleanArray(times.size) { true }, BooleanArray(times.size) { true })
        val first = TransitPattern(intArrayOf(0, 1), listOf(trip(1, intArrayOf(100, 200))))
        val second = TransitPattern(intArrayOf(2, 3), listOf(trip(2, intArrayOf(260, 350))))
        val router = TransitRouter(4, listOf(first, second), Array<List<TransitWalkEdge>>(4) { links[it] })
        val route = router.route(90, 1000, listOf(TransitAccess(0, 0)), listOf(TransitAccess(3, 0)))
        assertTrue("no journey across two lines", route != null)
        assertTrue("the journey does not walk between the two stops",
            TransitLeg.Transfer(1, 2, 40) in route!!.legs)
        assertEquals(2, route.legs.filterIsInstance<TransitLeg.Ride>().size)
        assertEquals(350, route.arrival)

        // Without the links the same two lines cannot be joined at all.
        val alone = TransitRouter(4, listOf(first, second), Array(4) { emptyList() })
        assertTrue("the journey must not exist without the transfer links",
            alone.route(90, 1000, listOf(TransitAccess(0, 0)), listOf(TransitAccess(3, 0))) == null)
    }

    /** A build interrupted after the table was created but before it was filled. */
    @Test fun anEmptyTableIsFilled() {
        val file = timetable(listOf(32.0735 to 34.7795, 32.0739 to 34.7799))
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("CREATE TABLE transfers(src INTEGER,dst INTEGER,seconds INTEGER,PRIMARY KEY(src,dst)) WITHOUT ROWID")
        db.close()
        assertFalse("an empty table is not a finished one", TransitTransferBinder.hasLinks(file))
        assertEquals(2, TransitTransferBinder.bind(file, { _, _ -> 30 }))
        assertTrue(TransitTransferBinder.hasLinks(file))
    }

    /** A table with rows that cannot be used is replaced, not trusted. */
    @Test fun anUnusableTableIsReplaced() {
        val file = timetable(listOf(32.0735 to 34.7795, 32.0739 to 34.7799))
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.execSQL("CREATE TABLE transfers(src INTEGER,dst INTEGER,seconds INTEGER,PRIMARY KEY(src,dst)) WITHOUT ROWID")
        db.execSQL("INSERT INTO transfers VALUES(0,0,9000)")
        db.close()
        assertFalse("a row linking a stop to itself is not usable", TransitTransferBinder.hasLinks(file))
        assertEquals(2, TransitTransferBinder.bind(file, { _, _ -> 30 }))
        val check = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        val rows = ArrayList<String>()
        check.rawQuery("SELECT src,dst,seconds FROM transfers ORDER BY src,dst", null).use { c ->
            while (c.moveToNext()) rows.add("${c.getLong(0)}>${c.getLong(1)}:${c.getLong(2)}")
        }
        check.close()
        assertEquals(listOf("0>1:30", "1>0:30"), rows)
    }
}
