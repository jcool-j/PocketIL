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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The whole chain on Android's own SQLite: build, seal, verify, install, report
 * as installed, and open for routing - with the journal sidecar Android leaves
 * behind sitting in the pack directory, which is what failed on the device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitInstallChainTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files: File get() = context.filesDir

    private fun store() = File(files, "transit-store")
    private fun staging() = File(store(), "stage-resume")
    private fun cache() = File(store(), "cache")

    /** Builds a pack into the staging directory the way install() does, and
     * leaves the build record that lets a retry skip the downloads. */
    private fun buildStaging() {
        store().deleteRecursively()
        val staging = staging().apply { mkdirs() }
        val feed = File(cache().apply { mkdirs() }, "feed.zip")
        writeFeed(feed)
        val database = SQLiteDatabase.openOrCreateDatabase(File(staging, "timetable.sqlite"), null)
        val adapter = AndroidDb(database)
        val pack = try {
            TransitPackBuilder.build(feed, adapter, staging) { }
        } finally {
            adapter.close()
        }
        feed.delete()
        File(cache(), "build.txt").writeText("${pack.firstDay} ${pack.lastDay} ${pack.stops}")
        val foot = File(staging, "foot").apply { mkdirs() }
        for (name in listOf("nodes", "edges", "properties", "location_index", "geometry",
                "edgekv_keys", "edgekv_vals", "nodes_ch_foot", "shortcuts_foot")) {
            File(foot, name).writeBytes(ByteArray(16) { it.toByte() })
        }
        // Android's SQLite leaves a persistent journal next to the database.
        File(staging, "timetable.sqlite-journal").writeBytes(ByteArray(0))
    }

    @Test fun installsWithAJournalSidecarPresentAndReportsItInstalled() {
        buildStaging()
        assertTrue("the sidecar has to be there for this test to mean anything",
            File(staging(), "timetable.sqlite-journal").exists())

        val installer = TransitPackInstaller(files)
        installer.install({ }, { true })

        assertTrue("the pack was installed but not reported as installed", installer.status().installed)
        assertEquals("2026-01-05", installer.status().first)
        assertEquals("2026-01-09", installer.status().last)
        assertFalse("the sidecar must not survive into the pack",
            File(store(), "stage-resume").exists())
        assertNotNull("routing must open the installed pack", OfflineTransitRoute.forInstalled(files))
        assertTrue("the walking graph cache is kept for a later rebuild", File(cache(), "graph.zip").exists().not())
    }

    @Test fun aFailedSealKeepsTheBuildSoARetryDoesNotDownloadAgain() {
        buildStaging()
        // Break the graph so sealing fails the way a format violation would.
        File(staging(), "foot/nodes").delete()

        val installer = TransitPackInstaller(files)
        val failure = runCatching { installer.install({ }, { true }) }
        assertTrue("sealing should have failed", failure.isFailure)
        assertFalse(installer.status().installed)

        assertTrue("the built timetable must survive for a retry", File(staging(), "timetable.sqlite").isFile)
        assertTrue("the build record must survive for a retry", File(cache(), "build.txt").isFile)
    }

    @Test fun exportThenDeleteThenImportRoundTrips() {
        buildStaging()
        val installer = TransitPackInstaller(files)
        installer.install({ }, { true })
        assertTrue(installer.status().installed)

        val exported = File(files, "export.zip")
        exported.outputStream().use { installer.exportPack(it) }
        assertTrue("the export is empty", exported.length() > 0)

        installer.delete()
        assertFalse(installer.status().installed)

        exported.inputStream().use { installer.importPack(it, { }, { true }) }
        assertTrue("the exported pack did not import back", installer.status().installed)
        assertEquals("2026-01-05", installer.status().first)
    }

    @Test fun openingForRoutingWithoutAPackIsNullNotACrash() {
        store().deleteRecursively()
        assertNull(OfflineTransitRoute.forInstalled(files))
    }

    private fun writeFeed(target: File) {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            fun put(name: String, body: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.toByteArray())
                zip.closeEntry()
            }
            put("stops.txt", "stop_id,stop_name,stop_lat,stop_lon\n" +
                "S1,אחת,32.0700,34.7800\nS2,שתיים,32.0750,34.7850\nS3,שלוש,32.0800,34.7900\nS4,ארבע,32.0850,34.7950\n")
            put("routes.txt", "route_id,agency_id,route_short_name,route_long_name,route_type\n1,A1,1,קו,3\n")
            put("trips.txt", "route_id,service_id,trip_id,trip_headsign,direction_id,shape_id\n" +
                "1,WK,T1,יעד א,0,SH1\n1,WK,T2,יעד ב,1,SH1\n")
            put("stop_times.txt", "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n" +
                "T1,07:00:00,07:00:00,S1,1,0,1\nT1,07:10:00,07:10:00,S2,2,0,1\nT1,07:20:00,07:20:00,S3,3,1,0\n" +
                "T2,08:00:00,08:00:00,S4,1,0,1\nT2,08:10:00,08:10:00,S3,2,0,1\nT2,08:20:00,08:20:00,S2,3,1,0\n")
            put("calendar.txt", "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n" +
                "WK,1,1,1,1,1,0,0,20260105,20260111\n")
            put("shapes.txt", "shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\n" +
                "SH1,32.0700,34.7800,1\nSH1,32.0750,34.7850,2\nSH1,32.0800,34.7900,3\nSH1,32.0850,34.7950,4\n")
            put("fare_attributes.txt", "fare_id,price,currency_type,payment_method,transfers\nF1,5.50,ILS,0,0\n")
            put("fare_rules.txt", "fare_id,route_id\nF1,1\n")
        }
    }
}
