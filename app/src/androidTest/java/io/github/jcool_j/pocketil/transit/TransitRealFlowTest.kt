package io.github.jcool_j.pocketil.transit

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * The whole optional transit flow on a real device or emulator, with the real
 * ministry feed and the real walking graph: download, build, check, install,
 * report as installed, plan a real route, then export, delete and import.
 *
 * Run with:
 *   adb shell am instrument -w -e class \
 *     io.github.jcool_j.pocketil.transit.TransitRealFlowTest \
 *     io.github.jcool_j.pocketil.test/androidx.test.runner.AndroidJUnitRunner
 */
class TransitRealFlowTest {

    private val log = StringBuilder()

    private fun note(line: String) {
        log.append(line).append('\n')
    }

    @Test
    fun installsPlansExportsAndImportsTheRealPack() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = context.filesDir
        val output = File(context.getExternalFilesDir(null) ?: files, "transit-real-flow.log")
        try {
            File(files, "transit-export.zip").delete()
            val installer = TransitPackInstaller(files)
            if (installer.status().installed) {
                // The button test already downloaded and built this pack; keep it
                // so the run costs one real download, not two.
                note("install: skipped, a pack is already installed")
            } else {
                File(files, "transit-store").deleteRecursively()
                note("install: start")
                val started = System.currentTimeMillis()
                installer.install(
                    { progress -> note("  " + progress.phase + " " + progress.label + " " + progress.percent + "%") },
                    { true })
                note("install: finished in " + (System.currentTimeMillis() - started) / 1000 + "s")
            }

            val status = installer.status()
            assertTrue("the pack was not reported as installed", status.installed)
            note("status: installed, coverage " + status.first + ".." + status.last + ", " +
                status.bytes + " bytes, stops " + status.stops)

            val engine = OfflineTransitRoute.forInstalled(files)
            assertTrue("routing did not open the installed pack", engine != null)
            note("routing: pack opened")

            // A weekday morning between two points in Tel Aviv, inside the pack's coverage.
            val day = LocalDate.parse(status.first!!).plusDays(1)
            val departure = day.atTime(8, 0).atZone(ZoneId.of("Asia/Jerusalem")).toInstant()
            // About 5 km across Tel Aviv, so a real journey needs a ride and a
            // transfer rather than a short walk.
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
