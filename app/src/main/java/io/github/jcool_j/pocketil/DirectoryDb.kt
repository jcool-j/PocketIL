package io.github.jcool_j.pocketil

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlin.math.*

/** One row from israel_directory.db. */
data class Place(
    val id: Long,
    val name: String,
    val category: String?,
    val city: String?,
    val street: String?,
    val phone: String?,
    val openingHours: String?,
    val lat: Double,
    val lon: Double,
    val distanceMeters: Double,
)

/** Opens the bundled israel_directory.db and runs FTS5 text search +
 * R-Tree proximity queries against it. */
class DirectoryDb(context: Context) {

    private val dbFile: File = File(context.filesDir, "israel_directory.db")
    private var db: SQLiteDatabase? = null

    val isReady: Boolean get() = dbFile.exists()

    fun open() {
        if (db == null && dbFile.exists()) {
            db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        }
    }

    fun close() = db?.close().also { db = null }

    /** FTS5 prefix search, results sorted by distance from (lat, lon). */
    fun search(query: String, lat: Double, lon: Double, limit: Int = 30): List<Place> {
        val d = db ?: return emptyList()
        val fts = query.trim().split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { "\"${it.replace("\"", "")}\"*" }
        if (fts.isEmpty()) return emptyList()
        val out = mutableListOf<Place>()
        d.rawQuery(
            """SELECT p.id, p.name, p.category, p.city, p.street, p.phone, p.opening_hours, p.lat, p.lon
               FROM places_fts JOIN places p ON p.id = places_fts.rowid
               WHERE places_fts MATCH ?
               LIMIT 200""", arrayOf(fts)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readPlace(c, lat, lon))
            }
        }
        return out.sortedBy { it.distanceMeters }.take(limit)
    }

    /** All places within radiusMeters of (lat, lon) via the R-Tree index. */
    fun nearby(lat: Double, lon: Double, radiusMeters: Double = 2000.0, limit: Int = 50): List<Place> {
        val d = db ?: return emptyList()
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val out = mutableListOf<Place>()
        d.rawQuery(
            """SELECT p.id, p.name, p.category, p.city, p.street, p.phone, p.opening_hours, p.lat, p.lon
               FROM places_rtree r JOIN places p ON p.id = r.id
               WHERE r.min_lat >= ? AND r.max_lat <= ? AND r.min_lon >= ? AND r.max_lon <= ?
               LIMIT 500""",
            arrayOf((lat - dLat).toString(), (lat + dLat).toString(),
                    (lon - dLon).toString(), (lon + dLon).toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readPlace(c, lat, lon))
        }
        return out.filter { it.distanceMeters <= radiusMeters }
            .sortedBy { it.distanceMeters }.take(limit)
    }

    private fun readPlace(c: android.database.Cursor, lat: Double, lon: Double): Place {
        val plat = c.getDouble(7); val plon = c.getDouble(8)
        return Place(
            id = c.getLong(0), name = c.getString(1),
            category = c.getString(2), city = c.getString(3),
            street = c.getString(4), phone = c.getString(5),
            openingHours = c.getString(6),
            lat = plat, lon = plon,
            distanceMeters = haversine(lat, lon, plat, plon),
        )
    }

    private fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1); val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}
