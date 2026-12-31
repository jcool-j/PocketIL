package io.github.jcool_j.pocketil.transit

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.transit.build.AndroidDb
import io.github.jcool_j.pocketil.transit.build.TransitPackBuilder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Runs the pack builder against Android's own SQLite, not a desktop JDBC
 * stand-in. The two differ in exactly the way that broke a device install:
 * Android rejects a commit with no open transaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitPackBuilderAndroidTest {

    @Test fun buildsAPackWithAndroidSqlite() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.cacheDir, "transit-builder-test").apply { deleteRecursively(); mkdirs() }
        val feed = File(dir, "feed.zip")
        writeFeed(feed)
        val out = File(dir, "pack").apply { mkdirs() }

        val database = SQLiteDatabase.openOrCreateDatabase(File(out, "timetable.sqlite"), null)
        val adapter = AndroidDb(database)
        val pack = try {
            TransitPackBuilder.build(feed, adapter, out) { }
        } finally {
            adapter.close()
        }

        assertEquals("2026-01-05", pack.firstDay)
        assertEquals("2026-01-09", pack.lastDay)
        assertEquals(2, pack.trips)
        assertTrue("no geometry was written", File(out, "geometry.bin").length() > 0)
        assertTrue("no fares were written", File(out, "fares.pifr").length() > 0)

        val check = SQLiteDatabase.openDatabase(File(out, "timetable.sqlite").path, null, SQLiteDatabase.OPEN_READONLY)
        check.use { db ->
            db.rawQuery("SELECT count(*) FROM trips", null).use { c ->
                c.moveToFirst()
                assertEquals(2, c.getInt(0))
            }
            db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='index' AND name='trip_by_service'", null).use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        }
    }

    private fun writeFeed(target: File) {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put("stops.txt", """
                stop_id,stop_name,stop_lat,stop_lon
                S1,תחנה אחת,32.0700,34.7800
                S2,תחנה שתיים,32.0750,34.7850
                S3,תחנה שלוש,32.0800,34.7900
                S4,תחנה ארבע,32.0850,34.7950
            """.trimIndent() + "\n")
            put("routes.txt", """
                route_id,agency_id,route_short_name,route_long_name,route_type
                1,A1,1,קו ראשון,3
            """.trimIndent() + "\n")
            put("trips.txt", """
                route_id,service_id,trip_id,trip_headsign,direction_id,shape_id
                1,WK,T1,יעד א,0,SH1
                1,WK,T2,יעד ב,1,SH1
            """.trimIndent() + "\n")
            put("stop_times.txt", """
                trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type
                T1,07:00:00,07:00:00,S1,1,0,1
                T1,07:10:00,07:10:00,S2,2,0,1
                T1,07:20:00,07:20:00,S3,3,1,0
                T2,08:00:00,08:00:00,S4,1,0,1
                T2,08:10:00,08:10:00,S3,2,0,1
                T2,08:20:00,08:20:00,S2,3,1,0
            """.trimIndent() + "\n")
            put("calendar.txt", """
                service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                WK,1,1,1,1,1,0,0,20260105,20260111
            """.trimIndent() + "\n")
            put("shapes.txt", """
                shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence
                SH1,32.0700,34.7800,1
                SH1,32.0750,34.7850,2
                SH1,32.0800,34.7900,3
                SH1,32.0850,34.7950,4
            """.trimIndent() + "\n")
            put("fare_attributes.txt", """
                fare_id,price,currency_type,payment_method,transfers
                F1,5.50,ILS,0,0
            """.trimIndent() + "\n")
            put("fare_rules.txt", """
                fare_id,route_id
                F1,1
            """.trimIndent() + "\n")
        }
    }
}
