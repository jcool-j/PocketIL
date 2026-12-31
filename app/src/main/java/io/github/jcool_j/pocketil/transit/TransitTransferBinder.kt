package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException
import kotlin.math.cos

/**
 * Directed transfer links between stops that are close enough to walk between,
 * timed on the walking graph the pack already carries. The pack format keeps
 * them in the timetable's `transfers` table: without it the router can only
 * continue a trip on the same stop it alighted at, so almost every real journey
 * across two lines is unreachable.
 *
 * The ministry feed has no transfers.txt, so the links are derived here, on the
 * device, from the same walking graph the origin and destination legs use.
 */
internal object TransitTransferBinder {

    /** Stops further apart than this are not transfer candidates. */
    private const val RADIUS_METERS = 120.0
    /** Roughly the radius, in degrees, for the grid that keeps the search local. */
    private const val CELL_DEGREES = 0.0012
    private const val MAX_LINKS = 1_500_000
    private const val MAX_SECONDS = 7200
    private const val PROGRESS_EVERY = 2_000

    /** True when the timetable already carries usable links. */
    fun hasLinks(timetable: File): Boolean {
        val db = SQLiteDatabase.openDatabase(timetable.path, null, SQLiteDatabase.OPEN_READWRITE)
        return try {
            complete(db) != null
        } finally {
            db.close()
        }
    }

    /** The number of usable links, or null when the table is missing, empty or
     * not usable as it stands. A build interrupted at any point therefore just
     * gets the table rebuilt instead of failing on a half-written one. */
    private fun complete(db: SQLiteDatabase): Int? {
        val stops = try {
            db.rawQuery("SELECT count(*) FROM stops", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (_: Exception) {
            return null
        }
        val rows = try {
            db.rawQuery("SELECT count(*) FROM transfers", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (_: Exception) {
            return null
        }
        if (rows <= 0) return null
        val broken = try {
            db.rawQuery("SELECT count(*) FROM transfers WHERE src NOT BETWEEN 0 AND ${stops - 1} "
                    + "OR dst NOT BETWEEN 0 AND ${stops - 1} OR src = dst "
                    + "OR seconds NOT BETWEEN 1 AND $MAX_SECONDS", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (_: Exception) {
            return null
        }
        return if (broken == 0) rows else null
    }

    /**
     * Writes the table, or leaves an existing one alone. [walk] returns the
     * walking time in seconds between two coordinates, or null when the graph
     * cannot connect them.
     */
    fun bind(
        timetable: File,
        walk: (TransitCoordinate, TransitCoordinate) -> Int?,
        onProgress: (Int) -> Unit = {},
    ): Int {
        val db = SQLiteDatabase.openDatabase(timetable.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            // Already complete: nothing to do, and nothing to recompute.
            if (complete(db) != null) return 0
            val lats = ArrayList<Double>()
            val lons = ArrayList<Double>()
            db.rawQuery("SELECT lat,lon FROM stops ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    lats.add(cursor.getDouble(0))
                    lons.add(cursor.getDouble(1))
                }
            }
            val count = lats.size
            if (count == 0) throw IOException("the timetable has no stops to link")
            val grid = HashMap<Long, MutableList<Int>>(count * 2)
            for (stop in 0 until count) {
                grid.getOrPut(cellKey(lats[stop], lons[stop])) { ArrayList(4) }.add(stop)
            }
            val rows = ArrayList<LongArray>(count * 3)
            var checked = 0
            for (a in 0 until count) {
                if (rows.size >= MAX_LINKS) break
                checked++
                if (checked % PROGRESS_EVERY == 0) onProgress(checked * 100 / count)
                val cellLat = (lats[a] / CELL_DEGREES).toLong()
                val cellLon = (lons[a] / CELL_DEGREES).toLong()
                for (dLat in -1L..1L) for (dLon in -1L..1L) {
                    val neighbours = grid[cellKey(cellLat + dLat, cellLon + dLon)] ?: continue
                    for (b in neighbours) {
                        if (b <= a) continue
                        if (metres(lats[a], lons[a], lats[b], lons[b]) > RADIUS_METERS) continue
                        val seconds = walk(TransitCoordinate(lats[a], lons[a]),
                            TransitCoordinate(lats[b], lons[b])) ?: continue
                        if (seconds !in 1..MAX_SECONDS) continue
                        rows.add(longArrayOf(a.toLong(), b.toLong(), seconds.toLong()))
                        rows.add(longArrayOf(b.toLong(), a.toLong(), seconds.toLong()))
                    }
                }
            }
            rows.sortWith(compareBy({ it[0] }, { it[1] }))
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS transfers(src INTEGER,dst INTEGER,seconds INTEGER,PRIMARY KEY(src,dst)) WITHOUT ROWID")
                // Any earlier, unusable table is replaced in this same transaction.
                db.execSQL("DELETE FROM transfers")
                val statement = db.compileStatement("INSERT INTO transfers VALUES(?,?,?)")
                for (row in rows) {
                    statement.clearBindings()
                    statement.bindLong(1, row[0])
                    statement.bindLong(2, row[1])
                    statement.bindLong(3, row[2])
                    statement.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            onProgress(100)
            return rows.size
        } finally {
            db.close()
        }
    }

    private fun cellKey(lat: Double, lon: Double): Long =
        cellKey((lat / CELL_DEGREES).toLong(), (lon / CELL_DEGREES).toLong())

    private fun cellKey(latCell: Long, lonCell: Long): Long = latCell * 1_000_003L + lonCell

    /** Flat-earth distance; over a 120 m radius the error is negligible. */
    private fun metres(latA: Double, lonA: Double, latB: Double, lonB: Double): Double {
        val north = (latB - latA) * 111_320.0
        val east = (lonB - lonA) * 111_320.0 * cos(Math.toRadians((latA + latB) / 2))
        return kotlin.math.sqrt(north * north + east * east)
    }
}
