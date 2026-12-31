package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * The whole optional transit flow on a real device or emulator, starting from
 * the pack file a standalone tool built from the real ministry feed and the
 * real walking graph: import, check, install, report as installed, plan a real
 * route that changes line mid-trip, then export, delete and import back.
 *
 * The app itself never downloads or builds the pack, so this test takes the
 * file the harness puts on the device: the Android tool's own output, or the
 * computer tool's. The path comes from the `pack` instrumentation argument and
 * defaults to `pack.zip` in the app's external files directory.
 *
 * Run with:
 *   adb shell am instrument -w -e class \
 *     io.github.jcool_j.pocketil.transit.TransitRealFlowTest \
 *     -e pack /sdcard/Android/data/io.github.jcool_j.pocketil/files/pack.zip \
 *     io.github.jcool_j.pocketil.test/androidx.test.runner.AndroidJUnitRunner
 */
class TransitRealFlowTest {

    private fun packToImport(): File {
        val arguments = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val named = arguments.getString("pack")
        // The harness cannot write into this app's own directories, so it seeds the
        // file through the app's private one; that copy wins when it is there.
        val seeded = File(context.filesDir, "seed/pack.zip")
        val file = when {
            seeded.isFile -> seeded
            !named.isNullOrBlank() -> File(named)
            else -> File(context.getExternalFilesDir(null), "pack.zip")
        }
        assertTrue("the pack to import is missing: " + file, file.isFile && file.length() > 0)
        return file
    }

    /** The tool has to link stops that can be walked between: without that table
     * the router can only continue on the stop it alighted at, so a journey that
     * changes line is unreachable. */
    private fun checkTransfers(pack: File, context: android.content.Context): Int {
        val extracted = File(context.cacheDir, "pack-timetable-check.sqlite")
        extracted.delete()
        ZipFile(pack).use { archive ->
            val entry = archive.getEntry("timetable.sqlite")
            assertTrue("the pack carries no timetable", entry != null)
            archive.getInputStream(entry).use { input ->
                extracted.outputStream().use { output -> input.copyTo(output, 1 shl 16) }
            }
        }
        val db = SQLiteDatabase.openDatabase(extracted.path, null, SQLiteDatabase.OPEN_READONLY)
        val links = try {
            db.rawQuery("SELECT count(*) FROM transfers", null).use { if (it.moveToFirst()) it.getInt(0) else -1 }
        } finally {
            db.close()
            extracted.delete()
        }
        return links
    }

    @Test
    fun importsPlansExportsAndImportsTheRealPack() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = context.filesDir
        val pack = packToImport()
        val links = checkTransfers(pack, context)
        assertTrue("the tool's pack carries no transfer links, so no journey can change line",
            links > 0)
        val installer = TransitPackInstaller(files)
        File(files, "transit-export.zip").delete()
        val previous = installer.pin()
        pack.inputStream().use { installer.importPack(it, {}, {}) }
        val selected = checkNotNull(installer.pin())
        // The desktop import replaces the Android export on this same device.
        if (InstrumentationRegistry.getArguments().getString("replacement") == "yes") {
            check(previous != null && previous != selected) { "Expected a different installed generation" }
            check(installer.canRollback())
            installer.rollback()
            check(TransitPackInstaller(files).pin() == previous && installer.status().installed)
            installer.rollback()
            check(TransitPackInstaller(files).pin() == selected && installer.status().installed)
        }
        val truncated = ByteArray(128)
        pack.inputStream().use { check(it.read(truncated) == truncated.size) }
        try {
            installer.importPack(truncated.inputStream(), {}, {})
            error("Truncated import was accepted")
        } catch (_: java.io.IOException) {
            check(installer.pin() == selected)
        }

        if (InstrumentationRegistry.getArguments().getString("schedule") == "yes") {
            val schedule = File(files, "seed/schedule.zip")
            check(schedule.length() in 1 until pack.length())
            ZipFile(schedule).use { check(it.getEntry("schedule-only") != null && it.getEntry("foot/nodes") == null) }
            schedule.inputStream().use { installer.importPack(it, {}, {}) }
        }
        val status = installer.status()
        assertTrue("the pack was not reported as installed", status.installed)
        val engine = OfflineTransitRoute.forInstalled(files)
        assertTrue("routing did not open the installed pack", engine != null)
        val planned = engine!!.transferJourney(status).result
        assertTrue("the route header is empty", planned.panel.header.isNotBlank())
        assertTrue("the route has no lines", planned.panel.lines.isNotEmpty())
        assertTrue("the route has no ride at all, only walking",
            planned.map.rides.isNotEmpty())
        assertTrue("the route does not change line mid-trip, so the transfer links were not used", planned.map.rides.size >= 2)
        val trip = planned.trip
        assertTrue("the route came back without a trip", trip != null)
        val rides = trip!!.legs.filterIsInstance<TransitTripLeg.Ride>()
        assertTrue("the trip has " + rides.size + " rides", rides.size >= 2)
        val first = rides.first()
        val stations = TransitDepartures.nearby(files, TransitCoordinate(first.from.lat, first.from.lon),
            java.time.Instant.ofEpochSecond(first.startEpoch.toLong() - 60), {})
        assertTrue("the offline departure board has no line or direction at boarding",
            stations.any { " · קו " in it.details && " · לכיוון " in it.details })
        val rideRows = planned.panel.lines.filter { it.contains("←") }
        assertTrue("one panel row per ride", rideRows.size == rides.size)
        for ((index, ride) in rides.withIndex()) {
            assertTrue("missing line number", ride.line.isNotBlank() && ride.line != "לא ידוע")
            assertTrue("missing direction", !ride.towards.isNullOrBlank())
            assertTrue("wrong line or direction on a ride row",
                rideRows[index].startsWith("קו ${ride.line} · לכיוון ${ride.towards} · "))
        }

        val exported = File(files, "transit-export.zip")
        exported.outputStream().use { installer.exportPack(it) }
        assertTrue("the export is empty", exported.length() > 0)
        installer.delete()
        assertTrue("the pack still reports as installed after delete", !installer.status().installed)
        exported.inputStream().use { installer.importPack(it, { }, { true }) }
        val after = installer.status()
        assertTrue("the exported pack did not import back", after.installed)
        exported.delete()
    }
}
