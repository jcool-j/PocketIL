package io.github.jcool_j.pocketil

import io.github.jcool_j.pocketil.data.DbHandle
import io.github.jcool_j.pocketil.data.DbValidation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.sql.DriverManager

/**
 * P1 regression: the validation checks themselves, run against a REAL
 * on-disk sqlite db built with FTS5 + R-Tree (xerial jdbc ships both, like
 * the app's bundled engine; device-SQLite variance is exactly what the app
 * no longer depends on).
 */
class DbValidationTest {

    @get:Rule val tmp = TemporaryFolder()

    private class JdbcHandle(private val c: java.sql.Connection) : DbHandle {
        override fun scalar(sql: String): String? =
            c.createStatement().use { st ->
                st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null }
            }
        override fun close() = c.close()
    }

    private fun handle(f: File): DbHandle = JdbcHandle(DriverManager.getConnection("jdbc:sqlite:${f.absolutePath}"))

    /** A small but structurally complete copy of the pipeline schema. */
    private fun buildFixture(f: File, withFts: Boolean = true, withRtree: Boolean = true,
                             rows: Int = 3) {
        DriverManager.getConnection("jdbc:sqlite:${f.absolutePath}").use { c ->
            c.createStatement().use { st ->
                st.execute("CREATE TABLE places (id INTEGER PRIMARY KEY, name TEXT NOT NULL, category TEXT, city TEXT, street TEXT, phone TEXT, opening_hours TEXT, lat REAL NOT NULL, lon REAL NOT NULL)")
                if (withRtree) st.execute("CREATE VIRTUAL TABLE places_rtree USING rtree(id, min_lat, max_lat, min_lon, max_lon)")
                if (withFts) st.execute("CREATE VIRTUAL TABLE places_fts USING fts5(name, category, city, street, phone, content='places', content_rowid='id', tokenize='unicode61 remove_diacritics 1')")
                for (i in 1..rows) {
                    st.execute("INSERT INTO places VALUES ($i, 'בית קפה $i', 'cafe', 'תל אביב', 'דיזנגוף', '03-123456$i', '08:00-20:00', 32.08, 34.78)")
                    if (withRtree) st.execute("INSERT INTO places_rtree VALUES ($i, 32.08, 32.08, 34.78, 34.78)")
                    if (withFts) st.execute("INSERT INTO places_fts(rowid,name,category,city,street,phone) VALUES ($i,'בית קפה $i','cafe','תל אביב','דיזנגוף','03-123456$i')")
                }
            }
        }
    }

    @Test fun `valid db passes quick and full validation`() {
        val f = tmp.newFile("good.db"); buildFixture(f)
        handle(f).use { h ->
            assertTrue(DbValidation.quick(h))
            assertTrue(DbValidation.full(h))
        }
    }

    @Test fun `db without fts table is rejected`() {
        val f = tmp.newFile("nofts.db"); buildFixture(f, withFts = false)
        handle(f).use { h ->
            assertFalse(DbValidation.quick(h))
            assertFalse(DbValidation.full(h))
        }
    }

    @Test fun `db without rtree table is rejected`() {
        val f = tmp.newFile("nortree.db"); buildFixture(f, withRtree = false)
        handle(f).use { h -> assertFalse(DbValidation.quick(h)) }
    }

    @Test fun `empty db passes quick but fails full`() {
        val f = tmp.newFile("empty.db"); buildFixture(f, rows = 0)
        handle(f).use { h ->
            assertTrue(DbValidation.quick(h))
            assertFalse(DbValidation.full(h))
        }
    }

    @Test fun partialAddressIndexDoesNotReplaceAnExistingDirectory() {
        val f = tmp.newFile("partial.db")
        buildFixture(f)
        DriverManager.getConnection("jdbc:sqlite:${f.absolutePath}").use { c ->
            c.createStatement().use { st ->
                st.execute("CREATE TABLE addresses(id INTEGER PRIMARY KEY, street TEXT)")
            }
        }
        handle(f).use { h -> assertFalse(DbValidation.full(h)) }
    }

    @Test fun `garbage file fails validation instead of throwing`() {
        val f = tmp.newFile("garbage.db"); f.writeBytes("not a sqlite file".toByteArray())
        handle(f).use { h ->
            assertFalse(DbValidation.quick(h))
            assertFalse(DbValidation.full(h))
        }
    }
}
