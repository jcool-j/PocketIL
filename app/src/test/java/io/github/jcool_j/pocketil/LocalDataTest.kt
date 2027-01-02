package io.github.jcool_j.pocketil

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.SavedStore
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LocalDataTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun place(id: Long, text: String) = Place(id, text, null, null, null, null, null, 32.0, 34.0, 0.0)

    @Test fun roundTripMergesOnlyMissingPlacesAndKeepsExistingEdits() {
        val store = SavedStore(context)
        store.toggle(place(1, "שמור"))
        store.toggle(place(-2, "כתובת"))
        val snapshot = store.backup()
        val parsed = store.readBackup(snapshot.inputStream())
        store.remove(1)
        store.remove(-2)
        store.toggle(place(1, "נערך"))
        assertEquals(1, store.merge(parsed))
        assertEquals(0, store.merge(parsed))
        assertEquals(listOf("נערך", "כתובת"), store.list().map { it.name })
        val json = JSONObject(String(snapshot))
        json.getJSONArray("places").getJSONObject(1).put("lat", 100)
        assertThrows(IllegalArgumentException::class.java) { store.readBackup(json.toString().byteInputStream()) }
        assertThrows(IllegalArgumentException::class.java) { store.readBackup(ByteArray(4*1024*1024 + 1).inputStream()) }
        assertEquals(listOf("נערך", "כתובת"), store.list().map { it.name })
        val local = File(context.filesDir, "saved_places.json")
        val before = local.readBytes()
        val blocked = File(context.filesDir, "saved_places.json.tmp")
        assertTrue(blocked.mkdir())
        assertThrows(java.io.IOException::class.java) { store.merge(listOf(place(3, "new"))) }
        assertArrayEquals(before, local.readBytes())
        local.writeText("corrupt")
        assertThrows(java.io.IOException::class.java) { store.merge(parsed) }
        assertEquals("corrupt", local.readText())
    }

    @Test fun shortcutUsesOnlySavedItemsAndIsForgottenWhenRemoved() {
        val store = SavedStore(context)
        val home = SavedStore.Shortcut.HOME
        val p = place(-4, "כתובת")
        assertThrows(IllegalArgumentException::class.java) { store.assign(home, p) }
        store.toggle(p)
        val before = store.backup()
        store.assign(home, p)
        assertEquals(p, SavedStore(context).shortcut(home))
        assertArrayEquals(before, store.backup())
        store.assign(home, null)
        assertTrue(store.contains(p.id))
        store.assign(home, p)
        store.remove(p.id)
        store.merge(store.readBackup(before.inputStream()))
        assertNull(store.shortcut(home))
    }

    @Test fun newlyRecordedCrashContainsOnlyApplicationFrames() {
        val report = CrashReporter(context)
        val error = IllegalStateException("private GPS 12.345,67.890").apply {
            stackTrace = arrayOf(
                StackTraceElement("io.github.jcool_j.pocketil.demo.Screen", "open", "Screen.kt", 19),
                StackTraceElement("external.X", "private", "Library.kt", 100))
        }
        report.record(error)
        assertEquals("at io.github.jcool_j.pocketil.demo.Screen.open(Screen.kt:19)",
            File(context.filesDir, "last_crash.txt").readText())
        assertEquals("PocketIL app frames\ndemo.Screen.open line 19", String(report.sanitized()))
    }

    @Test fun diagnosticsHaveOnlyApprovedFields() {
        val snapshot = LocalDiagnostics(21, 33, true, false, true, true, false, true, true, false)
        assertEquals("""PocketIL diagnostics 1
appCode=21
androidApi=33
lowRam=true
map=false directory=true routing=true transit=false
sqliteOpen=true fts5=true rtree=false
""", String(snapshot.encode()))
    }

    @Test fun exportedTraceDiscardsMessagesLocationsAndPaths() {
        File(context.filesDir, "last_crash.txt").writeText("""
            --- FATAL (private-thread) ---
            IOException: /private/file at 12.345,67.890 https://example.invalid/?private
                at io.github.jcool_j.pocketil.transit.TransitPlanner.plan(TransitPlanner.kt:142)
                at external.Library.method(Library.java:12)
        """.trimIndent())
        val export = String(CrashReporter(context).sanitized())
        assertEquals("PocketIL app frames\ntransit.TransitPlanner.plan line 142", export)
    }
}
