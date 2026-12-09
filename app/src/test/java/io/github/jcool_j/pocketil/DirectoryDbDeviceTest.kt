package io.github.jcool_j.pocketil

import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.data.DirectoryDb
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream

/**
 * Device-fidelity check: opens the REAL israel_directory.db from the data
 * release through android.database.sqlite (Robolectric runs the platform's
 * own SQLite natively) and exercises search + nearby + the diagnostics,
 * i.e. exactly what the main screen does. Reports FTS5/R-Tree availability
 * for the SDK level under test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 33])
class DirectoryDbDeviceTest {

    @Test
    fun searchAndNearbyWorkOnRealDb() {
        // The bundled native lib ships per Android ABI; a host JVM has none.
        // Skip there instead of failing - a device/emulator runs this for real.
        try {
            BundledSQLiteDriver().open(":memory:").close()
        } catch (t: Throwable) {
            Assume.assumeNoException("bundled sqlite natives unavailable on this host", t)
        }
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        CrashReporter.install(ctx)
        FileInputStream(File("/tmp/israel_directory.db")).use { input ->
            File(ctx.filesDir, "israel_directory.db").outputStream().use { input.copyTo(it) }
        }
        val db = DirectoryDb(ctx)
        db.open()

        println("DIAGNOSTICS-BEGIN")
        println(db.diagnostics())
        println("DIAGNOSTICS-END")

        assertTrue("db must open: ${db.openError}", db.isOpen)

        val search = db.search("סופר", 32.0809, 34.7806)
        println("search('סופר') -> ${search.size} results; first: ${search.firstOrNull()?.name}")
        assertTrue("search must return results (fts5=${db.hasFts5})", search.isNotEmpty())

        val near = db.nearby(32.0809, 34.7806, radiusMeters = 1000.0, limit = 50)
        println("nearby(TLV,1km) -> ${near.size} results; first: ${near.firstOrNull()?.name}")
        assertTrue("nearby must return results (rtree=${db.hasRtree})", near.isNotEmpty())

        val cats = db.nearbyCategories(setOf("restaurant"), 32.0809, 34.7806, limit = 10)
        println("nearbyCategories(restaurant) -> ${cats.size} results")
        assertTrue("category query must return results", cats.isNotEmpty())
    }
}
