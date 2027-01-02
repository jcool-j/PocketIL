package io.github.jcool_j.pocketil.search

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.VisibleMapArea
import io.github.jcool_j.pocketil.data.VisibleMapArea.Point
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** Runs the production query strings against SQLite with FTS5 and R-Tree on
 * the JVM without needing the Android ABI's native library. */
class OfflineAddressAreaTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun exportedIndexFlagsDoNotSurviveClosingADirectory() {
        val db = fixture()
        assertEquals(DirectoryDb.IndexStatus(true, true, true), db.indexStatus())
        db.close()
        assertEquals(DirectoryDb.IndexStatus(false, false, false), db.indexStatus())
        db.open()
        db.use { assertEquals(DirectoryDb.IndexStatus(true, true, true), it.indexStatus()) }
    }

    @Test fun sameStreetInDifferentCitiesAndExplicitHouseNumbers() {
        fixture().use { db ->
            assertTrue(db.hasFts5)
            val match = db.addresses("רחוב דיזנגוף 100, תל אביב", 32.08, 34.78).single()
            assertEquals("דיזנגוף 100, תל אביב", match.label)
            assertTrue(db.addresses("דיזנגוף 150", 32.08, 34.78).isEmpty())
            assertTrue(db.addresses("מסעדת הים", 32.08, 34.78).isEmpty())
            assertEquals("רוטשילד, תל אביב", db.addresses("רוֹטְשִׁילְד", 32.08, 34.78).single().label)
        }
    }

    @Test fun representativeAddressDoesNotMergeDifferentCitiesOrInventAHouse() {
        val rows = listOf(
            AddressSearch.Row("הרצל", "9", "חיפה", 32.8, 35.0),
            AddressSearch.Row("הרצל", "7", "תל אביב", 32.04, 34.77),
            AddressSearch.Row("הרצל 7, תל אביב", null, "תל אביב", 32.041, 34.771),
        )
        fun search(raw: String) = AddressSearch.rank(requireNotNull(AddressSearch.parse(raw)), rows, 32.1, 34.8, 4)
        assertEquals(listOf("הרצל, תל אביב", "הרצל, חיפה"), search("הרצל").map { it.label })
        assertEquals(listOf("הרצל 7, תל אביב"), search("7 הרצל").map { it.label })
        assertEquals(emptyList<AddressCandidate>(), search("הרצל 7 חיפה"))
        assertNull(AddressSearch.parse("03-555-1234"))
    }

    @Test fun indexedAddressesUseExactTagsAndKeepInterpolatedLocationsExplicit() {
        val file = fixtureFile()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                for (sql in listOf("address_schema.sql", "address_fixture.sql")) {
                    val script = File("../pipeline", sql).readLines().filterNot { it.startsWith("--") }
                        .joinToString("\n")
                    script.split(';').filter { it.isNotBlank() }.forEach { st.execute(it) }
                }
            }
        }
        open(file).use { db ->
            fun point(query: String) = db.addresses(query, 32.08, 34.78)
            assertEquals(AddressSource.TAG, point("רחוב המבחן 10 עיר דוגמה").single().source)
            assertEquals(AddressSource.ESTIMATE, point("המבחן 12").single().source)
            assertEquals(AddressSource.STREET, point("המבחן").single().source)
            assertTrue(point("המבחן 11").isEmpty())
            assertTrue(point("המבחן 12 ירושלים").isEmpty())
            assertEquals(AddressSource.BUSINESS, point("דיזנגוף 100").single().source)
            assertTrue(db.search("המבחן 12", 32.08, 34.78).isEmpty())
        }
    }

    @Test fun scopeBeforeLimitForTextCategoryAndUnfilteredQueries() {
        fixture().use { db ->
            assertTrue(db.hasRtree)
            val bounds = rect(32.073, 34.775, 32.09, 34.785)
            val all = db.searchVisible(bounds, 32.08, 34.78, null, emptySet(), 100)
            assertTrue(all.isNotEmpty())
            assertTrue(all.all { bounds.contains(it.lat, it.lon) })
            val text = db.searchVisible(bounds, 32.08, 34.78, "סופר", emptySet(), 1)
            assertEquals(all.filter { it.name.startsWith("סופר") }.take(1).map { it.id }, text.map { it.id })
            val cat = db.searchVisible(bounds, 32.08, 34.78, null, setOf("restaurant", "cafe"), 100)
            assertEquals(all.filter { it.category in setOf("restaurant", "cafe") }.map { it.id }, cat.map { it.id })
            assertTrue(db.searchVisible(rect(31.7, 35.15, 31.8, 35.25), 32.08, 34.78, "סופר", emptySet(), 5).isEmpty())
            assertTrue(db.searchVisible(rect(30.0, 34.0, 33.0, 36.0), 32.08, 34.78, "סופר", emptySet(), 5).isEmpty())
        }
    }

    @Test fun rotatedFootprintExcludesEnvelopeCorners() {
        val diamond = VisibleMapArea(listOf(Point(32.1, 34.8), Point(32.0, 34.9), Point(31.9, 34.8), Point(32.0, 34.7)))
        assertTrue(diamond.contains(32.0, 34.8))
        assertTrue(diamond.contains(32.0, 34.7))
        assertFalse(diamond.contains(32.09, 34.89))
        assertFalse(diamond.contains(31.91, 34.71))
    }

    @Test fun oldAndNewPackKeepSearchIndexesAndTreatWebsiteAsOptionalMetadata() {
        val file = fixtureFile()
        val website = "https://example.org/cafe"
        open(file).use { db ->
            assertTrue(db.hasFts5)
            assertTrue(db.hasRtree)
            assertNull(db.search("קפה גג", 32.0812, 34.7809).single().website)
        }
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st ->
                st.executeUpdate("ALTER TABLE places ADD COLUMN website TEXT")
                st.executeUpdate("UPDATE places SET website = '$website' WHERE id = 3")
            }
        }
        open(file).use { db ->
            val bounds = rect(32.073, 34.775, 32.09, 34.785)
            assertEquals(website, db.search("קפה גג", 32.0812, 34.7809).single().website)
            assertEquals(website, db.searchVisible(bounds, 32.0812, 34.7809, "קפה גג", emptySet(), 5).single().website)
            assertEquals(website, db.nearby(32.0812, 34.7809, limit = 1).single().website)
            assertEquals(website, db.nearbyCategories(setOf("cafe"), 32.0812, 34.7809, limit = 1).single().website)
            assertNull(db.search("פיצה רומא", 32.0812, 34.7809).single().website)
            assertTrue(db.search("example.org", 32.0812, 34.7809).isEmpty())
        }
    }

    @Test fun packWithoutSearchIndexesOrHouseColumnStillSearches() {
        val file = tmp.newFile()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use {
                it.executeUpdate("CREATE TABLE places(id INTEGER PRIMARY KEY, name TEXT, category TEXT, city TEXT, street TEXT, phone TEXT, opening_hours TEXT, lat REAL, lon REAL)")
                it.executeUpdate("INSERT INTO places VALUES (1, 'קפה א', 'cafe', 'חיפה', 'הרצל 13', NULL, NULL, 32.81, 35.0)")
                it.executeUpdate("INSERT INTO places VALUES (2, 'קפה ב', 'cafe', 'חיפה', 'הרצל 16', NULL, NULL, 32.85, 35.02)")
            }
        }
        open(file).use { db ->
            assertFalse(db.hasFts5)
            assertFalse(db.hasRtree)
            assertEquals("הרצל 13, חיפה", db.addresses("הרצל 13 חיפה", 32.81, 35.0).single().label)
            assertEquals(1L, db.searchVisible(rect(32.80, 34.99, 32.83, 35.01), 32.81, 35.0, "קפה", setOf("cafe"), 5).single().id)
        }
    }

    private fun rect(s: Double, w: Double, n: Double, e: Double) =
        VisibleMapArea(listOf(Point(n, w), Point(n, e), Point(s, e), Point(s, w)))

    private fun fixture() = open(fixtureFile())

    private fun fixtureFile(): File {
        val file = tmp.newFile()
        requireNotNull(javaClass.getResourceAsStream("/israel_directory_fixture.db")).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return file
    }

    private inline fun DirectoryDb.use(run: (DirectoryDb) -> Unit) = try { run(this) } finally { close() }

    private fun open(file: File): DirectoryDb {
        val db = DirectoryDb(file) { jdbc(DriverManager.getConnection("jdbc:sqlite:${it.path}")) }
        db.open()
        assertTrue("DB open: ${db.openError}", db.isOpen)
        return db
    }

    private fun jdbc(c: Connection): SQLiteConnection = object : SQLiteConnection {
        override fun close() = c.close()
        override fun prepare(sql: String): SQLiteStatement {
            val statement = c.prepareStatement(sql)
            var rows: ResultSet? = null
            return Proxy.newProxyInstance(SQLiteStatement::class.java.classLoader, arrayOf(SQLiteStatement::class.java)) { _, method, args ->
                val index = args?.getOrNull(0) as? Int ?: 0
                when (method.name) {
                    "close" -> statement.close()
                    "bindText" -> statement.setString(index, args[1] as String)
                    "getColumnCount" -> statement.metaData.columnCount
                    "step" -> (rows ?: statement.executeQuery().also { rows = it }).next()
                    "isNull" -> rows!!.getObject(index + 1) == null
                    "getText" -> rows!!.getString(index + 1)
                    "getDouble" -> rows!!.getDouble(index + 1)
                    "getLong" -> rows!!.getLong(index + 1)
                    else -> error("Unexpected SQLite method: ${method.name}")
                }
            } as SQLiteStatement
        }
    }
}
