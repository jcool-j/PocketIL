package io.github.jcool_j.pocketil.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_FULLMUTEX
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY

/**
 * Minimal query surface db validation needs. Production always hands in the
 * app's OWN engine (the bundled SQLite, see [BundledDbHandle]) so validation
 * proves the db works for the engine the app actually queries with - not for
 * whatever SQLite the device manufacturer shipped. Tests can hand in any
 * engine to exercise the check logic itself.
 */
interface DbHandle : AutoCloseable {
    /** First column of the first row, as text; null when no row. */
    fun scalar(sql: String): String?
    override fun close()
}

/** A [DbHandle] over the app's bundled SQLite (FTS5 + R-Tree always present). */
class BundledDbHandle private constructor(private val conn: SQLiteConnection) : DbHandle {

    override fun scalar(sql: String): String? =
        conn.prepare(sql).use { st -> if (st.step()) st.getText(0) else null }

    override fun close() = conn.close()

    companion object {
        fun openReadOnly(path: String): BundledDbHandle = BundledDbHandle(
            BundledSQLiteDriver().open(path, SQLITE_OPEN_READONLY or SQLITE_OPEN_FULLMUTEX))
    }
}

object DbValidation {

    /** Objects the app cannot run without (fts5/rtree VIRTUAL tables included:
     * with the bundled engine, opening a db that references missing modules
     * or corrupt shadow tables fails right here). */
    private const val REQUIRED_OBJECTS =
        "SELECT count(*) FROM sqlite_master WHERE name IN ('places','places_fts','places_rtree')"

    /** Cheap structural check: file opens, b-trees superficially sound,
     * required tables exist. Suitable for frequent use. */
    fun quick(h: DbHandle): Boolean = try {
        h.scalar("PRAGMA quick_check") == "ok" && h.scalar(REQUIRED_OBJECTS) == "3"
    } catch (_: Exception) { false }

    private fun validOptionalAddresses(h: DbHandle): Boolean {
        val count = h.scalar("SELECT count(*) FROM sqlite_master WHERE name IN ('addresses','addresses_fts')")
        if (count == "0") return true
        if (count != "2") return false
        val invalid = h.scalar("""SELECT count(*) FROM addresses
            WHERE trim(coalesce(street,'')) = '' OR trim(coalesce(house_number,'')) = ''
            OR lat IS NULL OR lon IS NULL OR lat NOT BETWEEN -90 AND 90 OR lon NOT BETWEEN -180 AND 180
            OR estimated IS NULL OR estimated NOT IN (0,1)""")
        if (invalid != "0") return false
        h.scalar("SELECT rowid FROM addresses_fts WHERE addresses_fts MATCH 'probe' LIMIT 1")
        return true
    }

    /** Full check for freshly downloaded/imported data: everything [quick]
     * covers, plus a real integrity pass and one probe per virtual table so a
     * corrupt FTS/R-Tree shadow table is caught before replacing good data. */
    fun full(h: DbHandle): Boolean = try {
        quick(h) &&
            h.scalar("PRAGMA integrity_check") == "ok" &&
            (h.scalar("SELECT count(*) FROM places")?.toLongOrNull() ?: 0L) > 0L &&
            h.scalar("SELECT rowid FROM places_fts LIMIT 1") != null &&
            h.scalar("SELECT id FROM places_rtree LIMIT 1") != null && validOptionalAddresses(h)
    } catch (_: Exception) { false }
}
