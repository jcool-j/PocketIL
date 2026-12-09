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

/**
 * Device-fidelity check: opens the committed fixture
 * app/src/test/resources/israel_directory_fixture.db (same schema as the
 * pipeline's israel_directory.db, a handful of Tel Aviv places) through
 * DirectoryDb and exercises search + nearby + the diagnostics, i.e. exactly
 * what the main screen does. Reports FTS5/R-Tree availability for the SDK
 * level under test.
 *
 * This is the DB-dependent integration test; pure unit tests (e.g.
 * SearchRankerTest) need no database. The fixture itself is verified on
 * every CI run by app/src/test/fixtures/verify_fixture.py, so this test no
 * longer depends on a /tmp file that nothing in CI produced.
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
        val fixture = requireNotNull(javaClass.getResourceAsStream("/israel_directory_fixture.db")) {
            "israel_directory_fixture.db missing from app/src/test/resources"
        }
        fixture.use { input ->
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
