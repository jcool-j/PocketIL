package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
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

    private val log = StringBuilder()

    private fun note(line: String) {
        log.append(line).append('\n')
        println("TRANSIT-FLOW " + line)
    }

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
        val output = File(context.getExternalFilesDir(null) ?: files, "transit-real-flow.log")
        try {
            val pack = packToImport()
            note("pack: " + pack.path + ", " + pack.length() + " bytes")
            val links = checkTransfers(pack, context)
            note("pack: " + links + " transfer links")
            assertTrue("the tool's pack carries no transfer links, so no journey can change line",
                links > 0)

            val installer = TransitPackInstaller(files)
            File(files, "transit-export.zip").delete()
            val started = System.currentTimeMillis()
            pack.inputStream().use { input ->
                installer.importPack(input,
                    { progress -> note("  " + progress.phase + " " + progress.label + " " + progress.percent + "%") },
                    { true })
            }
            note("import: finished in " + (System.currentTimeMillis() - started) / 1000 + "s")

            val status = installer.status()
            assertTrue("the pack was not reported as installed", status.installed)
            note("status: installed, coverage " + status.first + ".." + status.last + ", " +
                status.bytes + " bytes, stops " + status.stops)

            val engine = OfflineTransitRoute.forInstalled(files)
            assertTrue("routing did not open the installed pack", engine != null)
            note("routing: pack opened")

            // A weekday morning between two points in Tel Aviv, inside the pack's coverage.
            val day = generateSequence(LocalDate.parse(status.first!!)) { it.plusDays(1) }
                .first { it.dayOfWeek.value !in 5..6 }
            val departure = day.atTime(8, 0).atZone(ZoneId.of("Asia/Jerusalem")).toInstant()
            // About 5 km across Tel Aviv, so a real journey needs a ride and a
            // change of line rather than a short walk.
            val planned = engine!!.plan(TransitCoordinate(32.0735, 34.7795),
                TransitCoordinate(32.1120, 34.8000), departure, { true })
            assertTrue("no route result at all", planned != null)
            note("route: " + planned!!.panel.header)
            assertTrue("the route header is empty", planned.panel.header.isNotBlank())
            note("route: " + planned.panel.lines.size + " lines, warning=" + planned.panel.warning)
            planned.panel.lines.forEach { note("  | " + it.replace('\n', ' ')) }
            assertTrue("the route has no lines", planned.panel.lines.isNotEmpty())
            note("route: " + planned.map.rides.size + " rides, " + planned.map.walks.size + " walks")
            assertTrue("the route has no ride at all, only walking: " + planned.panel.header,
                planned.map.rides.isNotEmpty())
            assertTrue("the route does not change line mid-trip, so the transfer links were not used: "
                    + planned.panel.header, planned.map.rides.size >= 2)
            val trip = planned.trip
            assertTrue("the route came back without a trip", trip != null)
            val rides = trip!!.legs.filterIsInstance<TransitTripLeg.Ride>()
            assertTrue("the trip has " + rides.size + " rides", rides.size >= 2)
            note("trip: " + rides.size + " rides, change at " + rides[0].alight.name +
                " to line " + rides[1].line)
            // A rider has to be told which line to board, on the ride itself.
            for (ride in rides) {
                assertTrue("a ride names no line: " + ride.line, ride.line.isNotBlank() &&
                    ride.line != "לא ידוע")
                note("line: " + ride.line + " " + ride.board.name + " -> " + ride.alight.name)
            }
            val rideRows = planned.panel.lines.filter { it.contains("←") }
            assertTrue("no ride row on the panel", rideRows.isNotEmpty())
            for (row in rideRows) {
                assertTrue("a ride row names no line: " + row.replace('\n', ' '),
                    row.startsWith("קו "))
                assertTrue("a ride row names no direction: " + row.replace('\n', ' '),
                    row.contains("לכיוון "))
            }
            for (ride in rides) {
                assertTrue("a ride carries no direction: " + ride.line + " / " + ride.towards,
                    !ride.towards.isNullOrBlank())
            }

            val exported = File(files, "transit-export.zip")
            exported.outputStream().use { installer.exportPack(it) }
            assertTrue("the export is empty", exported.length() > 0)
            note("export: " + exported.length() + " bytes")

            installer.delete()
            assertTrue("the pack still reports as installed after delete", !installer.status().installed)
            note("delete: done")

            exported.inputStream().use { installer.importPack(it, { }, { true }) }
            val after = installer.status()
            assertTrue("the exported pack did not import back", after.installed)
            note("import: installed again, coverage " + after.first + ".." + after.last)
            exported.delete()
            note("PASSED")
        } catch (error: Throwable) {
            note("FAILED: " + (error.message ?: error.javaClass.name))
            throw error
        } finally {
            output.writeText(log.toString())
        }
    }
}
