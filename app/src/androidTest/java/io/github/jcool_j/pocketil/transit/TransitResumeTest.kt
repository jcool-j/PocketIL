package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The state his phone is actually in: a staging directory holding a finished
 * build from an earlier version, with nothing installed yet. An upgrade has to
 * adopt that build, fill in whatever the old version did not write, and never
 * ask for the download again - including when an earlier attempt was cut off
 * half way through writing the transfer links.
 *
 * Run after the install test, on the pack it left behind:
 *   adb shell am instrument -w -e class \
 *     io.github.jcool_j.pocketil.transit.TransitResumeTest \
 *     io.github.jcool_j.pocketil.test/androidx.test.runner.AndroidJUnitRunner
 */
class TransitResumeTest {

    private val log = StringBuilder()

    private fun note(line: String) {
        log.append(line).append('\n')
        println("TRANSIT-RESUME " + line)
    }

    @Test
    fun anUpgradeOverAFinishedBuildKeepsItAndFillsWhatIsMissing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = context.filesDir
        val store = File(files, "transit-store")
        val output = File(context.getExternalFilesDir(null) ?: files, "transit-resume.log")
        try {
            val installer = TransitPackInstaller(files)
            assertTrue("this test needs the pack the install test left behind", installer.status().installed)
            val status = installer.status()
            val generation = TransitGenerationStore(store).activeDirectory()
            assertTrue("no active generation to build the staging directory from", generation != null)

            // Case 1: what 1.7 leaves behind - a finished build with no links at all.
            stage(store, generation!!, status.first!!, status.last!!, status.stops) { timetable ->
                SQLiteDatabase.openDatabase(timetable.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                    it.execSQL("DROP TABLE IF EXISTS transfers")
                }
            }
            var started = System.currentTimeMillis()
            installer.install({ }, { true })
            note("upgrade over a 1.7 staging directory: installed in " +
                (System.currentTimeMillis() - started) / 1000 + "s")
            assertTrue("the upgraded build was not installed", installer.status().installed)
            assertTrue("the transfer links were not filled in", links(store) > 0)
            note("links written: " + links(store))

            // Case 2: an earlier 1.8 attempt that stopped after creating the table.
            stage(store, TransitGenerationStore(store).activeDirectory()!!, status.first, status.last, status.stops) { timetable ->
                SQLiteDatabase.openDatabase(timetable.path, null, SQLiteDatabase.OPEN_READWRITE).use {
                    it.execSQL("DROP TABLE IF EXISTS transfers")
                    it.execSQL("CREATE TABLE transfers(src INTEGER,dst INTEGER,seconds INTEGER,PRIMARY KEY(src,dst)) WITHOUT ROWID")
                }
            }
            started = System.currentTimeMillis()
            installer.install({ }, { true })
            note("upgrade over an interrupted attempt: installed in " +
                (System.currentTimeMillis() - started) / 1000 + "s")
            assertTrue("the second upgrade was not installed", installer.status().installed)
            assertTrue("the links are still missing after the second upgrade", links(store) > 0)
            note("links written: " + links(store))
            note("PASSED")
        } catch (error: Throwable) {
            note("FAILED: " + (error.message ?: error.javaClass.name))
            throw error
        } finally {
            output.writeText(log.toString())
        }
    }

    /** Leaves exactly the staging directory an older version would have left. */
    private fun stage(store: File, generation: File, first: String, last: String, stops: Int,
                      damage: (File) -> Unit) {
        File(store, "stage-resume").deleteRecursively()
        val staging = File(store, "stage-resume").apply { mkdirs() }
        generation.copyRecursively(staging, overwrite = true)
        damage(File(staging, "timetable.sqlite"))
        File(store, "cache").mkdirs()
        File(store, "cache/build.txt").writeText("$first $last $stops")
        // Nothing is installed yet: no pin and no active generation.
        File(store, "pin").delete()
        File(store, "active").delete()
        File(store, "active.bak").delete()
        store.listFiles()?.filter { it.name.startsWith("gen-") }?.forEach { it.deleteRecursively() }
        assertFalse("the store must look uninstalled for this test to mean anything",
            TransitPackInstaller(store.parentFile!!).status().installed)
    }

    private fun links(store: File): Int {
        val generation = TransitGenerationStore(store).activeDirectory() ?: return 0
        val timetable = File(generation, "timetable.sqlite")
        val db = SQLiteDatabase.openDatabase(timetable.path, null, SQLiteDatabase.OPEN_READONLY)
        return try {
            db.rawQuery("SELECT count(*) FROM transfers", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (_: Exception) {
            0
        } finally {
            db.close()
        }
    }
}
