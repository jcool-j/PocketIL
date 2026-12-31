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
}
