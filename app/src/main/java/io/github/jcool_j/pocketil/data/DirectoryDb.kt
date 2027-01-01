package io.github.jcool_j.pocketil.data

import android.content.Context
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_FULLMUTEX
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import java.io.File
import java.util.PriorityQueue
import io.github.jcool_j.pocketil.search.AddressSearch
import io.github.jcool_j.pocketil.search.AddressSource
import io.github.jcool_j.pocketil.search.AddressCandidate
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
    val website: String? = null,
)

/** Opens the bundled israel_directory.db and runs FTS5 text search +
 * R-Tree proximity queries against it.
 *
 * Uses the AndroidX BUNDLED SQLite (sqlite-bundled), not the device's:
 * stock Android and MIUI ship SQLite without the FTS5 and R-Tree modules,
 * which crashed every query on 0.3.0-0.4.0. The LIKE/bbox fallbacks stay as
 * a safety net if the bundled native library somehow fails to load. */
class DirectoryDb internal constructor(
    private val dbFile: File,
    private val connect: (File) -> SQLiteConnection,
) {
    constructor(context: Context) : this(File(context.filesDir, "israel_directory.db"), { file ->
        BundledSQLiteDriver().open(file.path, SQLITE_OPEN_READONLY or SQLITE_OPEN_FULLMUTEX)
    })

    private var db: SQLiteConnection? = null
    private var houseNumberAvailable = false
    private var websiteAvailable = false
    private var addressIndex = false
    // Older packs remain readable. Keep the same column offsets for all place queries.
    private val placeColumns: String get() =
        "p.id, p.name, p.category, p.city, p.street, p.phone, p.opening_hours, p.lat, p.lon, " +
            (if (websiteAvailable) "p.website" else "NULL")

    /** Device-SQLite capabilities. FTS5 and R-Tree are OPTIONAL SQLite modules:
     * many devices (incl. MIUI builds) ship SQLite without one or both, and
     * querying those virtual tables then throws "no such module". Detected
     * once at open(); every query has a plain-table fallback so the app works
     * on any Android SQLite. */
    private var fts5Available = false
    private var rtreeAvailable = false

    /** Why the last open() failed, or null when it has not (or succeeded). */
    var openError: String? = null
        private set

    val isReady: Boolean get() = dbFile.exists()
    val isOpen: Boolean get() = db != null
    val hasFts5: Boolean get() = isOpen && fts5Available
    val hasRtree: Boolean get() = isOpen && rtreeAvailable

    internal data class IndexStatus(val open: Boolean, val fts: Boolean, val spatial: Boolean)

    // A package replacement can close the directory during an export. Read
    // all three flags under the same lock as open/close and ignore old probes.
    @Synchronized
    internal fun indexStatus() = IndexStatus(isOpen, hasFts5, hasRtree)

    @Synchronized
    fun open() {
        if (db == null && dbFile.exists()) {
            try {
                // FULLMUTEX: queries arrive from pooled Dispatchers.IO threads.
                val d = connect(dbFile)
                fts5Available = try {
                    query(d, "SELECT rowid FROM places_fts WHERE places_fts MATCH '\"a\"' LIMIT 1") {}
                    true
                } catch (_: Exception) { false }
                rtreeAvailable = try {
                    query(d, "SELECT id FROM places_rtree LIMIT 1") {}
                    true
                } catch (_: Exception) { false }
                houseNumberAvailable = try {
                    d.prepare("SELECT house_number FROM places LIMIT 0").use { it.getColumnCount() == 1 }
                } catch (_: Exception) { false }
                websiteAvailable = try {
                    d.prepare("SELECT website FROM places LIMIT 0").use { it.getColumnCount() == 1 }
                } catch (_: Exception) { false }
                addressIndex = try {
                    d.prepare("SELECT street,house_number,city,lat,lon,estimated FROM addresses LIMIT 0")
                        .use { it.getColumnCount() == 6 } &&
                        d.prepare("SELECT rowid FROM addresses_fts LIMIT 0").use { it.getColumnCount() == 1 }
                } catch (_: Exception) { false }
                openError = null
                db = d
            } catch (e: Exception) {
                openError = e.toString()
                io.github.jcool_j.pocketil.CrashReporter.logNonFatal("DirectoryDb.open", e)
                db = null
            }
        }
    }

    /** Prepare + bind-all-as-text + step loop. Numeric comparisons are safe
     * with text binds: REAL-affinity columns coerce the text, exactly like
     * android.database's rawQuery(String args) did. */
    private inline fun query(conn: SQLiteConnection, sql: String,
                             args: List<String> = emptyList(),
                             read: (SQLiteStatement) -> Unit) {
        conn.prepare(sql).use { st ->
            args.forEachIndexed { i, a -> st.bindText(i + 1, a) }
            while (st.step()) read(st)
        }
    }

    /** Human-readable diagnostic snapshot for the settings diagnostics row:
     * SQLite build, search-index availability, row counts, a live test query. */
    @Synchronized
    fun diagnostics(): String {
        val sb = StringBuilder()
        val d = db
        if (d == null) {
            sb.append("מסד הנתונים לא פתוח")
            if (openError != null) sb.append(" - שגיאת פתיחה: $openError")
            return sb.toString()
        }
        sb.append("גרסת SQLite: ").append(try {
            var v = "?"; query(d, "SELECT sqlite_version()") { v = it.getText(0) }; v
        } catch (e: Exception) { "שגיאה: $e" })
        sb.append("\nFTS5 (חיפוש טקסט): ").append(if (fts5Available) "נתמך" else "לא נתמך במכשיר - משתמשים בחיפוש LIKE")
        sb.append("\nR-Tree (חיפוש סביבה): ").append(if (rtreeAvailable) "נתמך" else "לא נתמך במכשיר - משתמשים בטווח קואורדינטות")
        sb.append("\nמקומות במאגר: ").append(try {
            var n = 0L; query(d, "SELECT count(*) FROM places") { n = it.getLong(0) }; n
        } catch (e: Exception) { "שגיאה: $e" })
        sb.append("\nבדיקת סביבה (קילומטר מת\"א): ").append(try {
            "${nearby(32.0809, 34.7806, radiusMeters = 1000.0, limit = 100).size} תוצאות"
        } catch (e: Exception) { "שגיאה: $e" })
        return sb.toString()
    }

    @Synchronized
    fun close() { db?.close(); db = null }

    /** FTS5 prefix search: best text matches (bm25 pool of 1000), ranked by
     * name-match quality and then by distance from (lat, lon). */
    @Synchronized
    fun search(query: String, lat: Double, lon: Double, limit: Int = 30): List<Place> {
        val d = db ?: return emptyList()
        val out = mutableListOf<Place>()
        if (fts5Available) {
            val fts = query.trim().split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .joinToString(" ") { "\"${it.replace("\"", "")}\"*" }
            if (fts.isEmpty()) return emptyList()
            query(d,
                """SELECT $placeColumns
                   FROM places_fts JOIN places p ON p.id = places_fts.rowid
                   WHERE places_fts MATCH ?
                   ORDER BY bm25(places_fts)
                   LIMIT 1000""", listOf(fts)
            ) { st -> out.add(readPlace(st, lat, lon)) }
        } else {
            // No FTS5 on this device's SQLite: plain LIKE fallback. Every
            // token must appear in the name, city or street; capped so a
            // common token can't pull the whole table into memory.
            val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return emptyList()
            val where = tokens.joinToString(" AND ") {
                "(lower(p.name) LIKE ? OR lower(COALESCE(p.city,'')) LIKE ? OR lower(COALESCE(p.street,'')) LIKE ?)"
            }
            val args = tokens.flatMap { t ->
                val w = "%" + t.replace("%", "").replace("_", "") + "%"
                listOf(w, w, w)
            }
            query(d,
                """SELECT $placeColumns
                   FROM places p WHERE $where LIMIT 1000""", args
            ) { st -> out.add(readPlace(st, lat, lon)) }
        }
        // Rank the bm25 pool by match quality, then distance: a far exact match
        // still beats a near weak match, and a common term can no longer hide
        // the nearest branch behind an arbitrary first-200 slice.
        val ql = query.trim().lowercase()
        fun tier(p: Place): Int = when {
            p.name.lowercase().startsWith(ql) -> 0
            p.name.lowercase().contains(ql) -> 1
            else -> 2
        }
        return out.sortedWith(compareBy({ tier(it) }, { it.distanceMeters })).take(limit)
    }

    /** Uses address fields only, never names or phone numbers as coordinates. */
    @Synchronized
    internal fun addresses(raw: String, lat: Double, lon: Double): List<AddressCandidate> {
        val d = db ?: return emptyList()
        val parsed = AddressSearch.parse(raw) ?: return emptyList()
        val out = mutableListOf<AddressSearch.Row>()
        val terms = parsed.terms
        val joinedTable = if (fts5Available) "places_fts JOIN places p ON p.id = places_fts.rowid" else "places p"
        val filters = mutableListOf("length(trim(p.street)) > 0")
        val args = mutableListOf<String>()
        if (fts5Available) {
            filters += "places_fts MATCH ?"
            args += "{street city} : (" + terms.joinToString(" ") { "\"$it\"*" } + ")"
        } else {
            for (term in terms) {
                filters += "(lower(p.street) LIKE ? OR lower(p.city) LIKE ?)"
                args += "%$term%"
                args += "%$term%"
            }
        }
        val houseColumn = if (houseNumberAvailable) "p.house_number" else "NULL"
        parsed.number?.let { house ->
            // Structured values are exact; freeform Overture candidates are
            // screened again in Kotlin before they can become an address row.
            filters += "(lower(trim($houseColumn)) = ? OR (length(trim(coalesce($houseColumn,''))) = 0 AND lower(p.street) LIKE ?))"
            args += house
            args += "%$house%"
        }
        args += lat.toString()
        args += lon.toString()
        query(d, """SELECT p.street, $houseColumn, p.city, p.lat, p.lon
            FROM $joinedTable WHERE ${filters.joinToString(" AND ")}
            ORDER BY abs(p.lat - CAST(? AS REAL)) + abs(p.lon - CAST(? AS REAL)), p.id LIMIT 1000""", args) {
            fun text(col: Int) = if (it.isNull(col)) null else it.getText(col)
            val pointLat = it.getDouble(3)
            val pointLon = it.getDouble(4)
            if (pointLat in -90.0..90.0 && pointLon in -180.0..180.0) {
                out += AddressSearch.Row(it.getText(0), text(1), text(2), pointLat, pointLon)
            }
        }
        if (addressIndex) {
            // Older directories have business rows only. A failed optional
            // index must never hide those results or suggest a different house.
            val match = terms.joinToString(" ") { "\"$it\"*" }
            val bindings = mutableListOf(match)
            val condition = if (parsed.number != null) {
                bindings += parsed.number
                "lower(trim(a.house_number)) = ?"
            } else "a.estimated = 0"
            bindings += lat.toString()
            bindings += lon.toString()
            try {
                query(d, """SELECT a.street, a.house_number, a.city, a.lat, a.lon, a.estimated
                    FROM addresses_fts JOIN addresses a ON a.id = addresses_fts.rowid
                    WHERE addresses_fts MATCH ? AND $condition AND a.estimated IN (0,1)
                    ORDER BY a.estimated, abs(a.lat - CAST(? AS REAL)) + abs(a.lon - CAST(? AS REAL)),
                    a.id LIMIT 256""", bindings) { st ->
                    if ((0..5).any { col -> col != 2 && st.isNull(col) }) return@query
                    val y = st.getDouble(3)
                    val x = st.getDouble(4)
                    if (y in -90.0..90.0 && x in -180.0..180.0)
                        out += AddressSearch.Row(st.getText(0), st.getText(1),
                            if (st.isNull(2)) null else st.getText(2), y, x,
                            if (st.getLong(5) == 0L) AddressSource.TAG else AddressSource.ESTIMATE)
                }
            } catch (error: Exception) {
                io.github.jcool_j.pocketil.CrashReporter.logNonFatal("DirectoryDb.addresses", error)
            }
        }
        return AddressSearch.rank(parsed, out, lat, lon, limit = 4)
    }

    /** Filter at the data layer before ranking or capping. R-Tree gives a
     * coarse box; map rotation/tilt is enforced by the footprint test. */
    @Synchronized
    internal fun searchVisible(area: VisibleMapArea, lat: Double, lon: Double, text: String?,
                               categories: Set<String>, limit: Int, checkActive: () -> Unit = {}): List<Place> {
        val d = db ?: return emptyList()
        if (!area.searchable || limit <= 0) return emptyList()
        val terms = text?.let(AddressSearch::tokens)?.take(12).orEmpty()
        if (!text.isNullOrBlank() && terms.isEmpty()) return emptyList()
        val fts = fts5Available && terms.isNotEmpty()
        val table = if (fts) "places_fts JOIN places p ON p.id = places_fts.rowid" else "places p"
        val from = if (rtreeAvailable) "$table JOIN places_rtree r ON p.id = r.id" else table
        val filters = mutableListOf(if (rtreeAvailable) {
            "r.max_lat >= CAST(? AS REAL) AND r.min_lat <= CAST(? AS REAL) AND r.max_lon >= CAST(? AS REAL) AND r.min_lon <= CAST(? AS REAL)"
        } else "p.lat BETWEEN CAST(? AS REAL) AND CAST(? AS REAL) AND p.lon BETWEEN CAST(? AS REAL) AND CAST(? AS REAL)")
        val args = mutableListOf(area.south.toString(), area.north.toString(), area.west.toString(), area.east.toString())
        if (fts) {
            filters += "places_fts MATCH ?"
            args += terms.joinToString(" ") { "\"$it\"*" }
        } else for (word in terms) {
            filters += "(lower(p.name) LIKE ? OR lower(p.category) LIKE ? OR lower(p.city) LIKE ? OR lower(p.street) LIKE ? OR p.phone LIKE ?)"
            repeat(5) { args += "%$word%" }
        }
        if (categories.isNotEmpty()) {
            filters += categories.joinToString(",", "p.category IN (", ")") { "?" }
            args.addAll(categories)
        }
        val normalized = terms.joinToString(" ")
        data class Ranked(val place: Place, val tier: Int)
        val order = compareBy<Ranked>({ it.tier }, { it.place.distanceMeters }, { it.place.id })
        val nearest = PriorityQueue(limit, order.reversed())
        var seen = 0
        query(d, """SELECT $placeColumns
            FROM $from WHERE ${filters.joinToString(" AND ")}""", args) { st ->
            if (seen++ % 64 == 0) checkActive()
            if (area.contains(st.getDouble(7), st.getDouble(8))) {
                val place = readPlace(st, lat, lon)
                val name = if (normalized.isEmpty()) "" else AddressSearch.tokens(place.name).joinToString(" ")
                val tier = when {
                    name == normalized -> 0
                    name.startsWith(normalized) -> 1
                    name.contains(normalized) -> 2
                    else -> 3
                }
                val candidate = Ranked(place, tier)
                if (nearest.size < limit) nearest.add(candidate)
                else if (order.compare(candidate, nearest.peek()) < 0) {
                    nearest.poll()
                    nearest.add(candidate)
                }
            }
        }
        return nearest.sortedWith(order).map { it.place }
    }

    /** Places within radiusMeters of (lat, lon), nearest first, via the R-Tree index.
     * Starts from a small box and grows: once a box yields `limit` in-range places it
     * provably holds the true nearest `limit`, so dense areas stay fast and correct. */
    @Synchronized
    fun nearby(lat: Double, lon: Double, radiusMeters: Double = 2000.0, limit: Int = 50): List<Place> {
        if (db == null) return emptyList()
        var radius = minOf(radiusMeters, 400.0)
        var overflowAt = Double.MAX_VALUE  // smallest radius known to overflow the SQL cap
        while (true) {
            val r = nearbyInBox(lat, lon, radius, limit)
            when {
                r.overflow && radius > 50.0 -> { overflowAt = radius; radius /= 2.5 }
                r.places.size >= limit || radius >= radiusMeters -> return r.places
                else -> {
                    val next = minOf(radius * 2.5, radiusMeters)
                    if (next >= overflowAt) return r.places  // growing only re-enters the overflow
                    radius = next
                }
            }
        }
    }

    private class BoxResult(val places: List<Place>, val overflow: Boolean)

    /** One R-Tree box query; overlap (not containment) is the correct R-Tree test. */
    private fun nearbyInBox(lat: Double, lon: Double, radiusMeters: Double, limit: Int): BoxResult {
        val d = db ?: return BoxResult(emptyList(), false)
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val out = mutableListOf<Place>()
        if (rtreeAvailable) {
            query(d,
                """SELECT $placeColumns
                   FROM places_rtree r JOIN places p ON p.id = r.id
                   WHERE r.max_lat >= ? AND r.min_lat <= ? AND r.max_lon >= ? AND r.min_lon <= ?
                   LIMIT 2001""",
                listOf((lat - dLat).toString(), (lat + dLat).toString(),
                        (lon - dLon).toString(), (lon + dLon).toString())
            ) { st -> out.add(readPlace(st, lat, lon)) }
        } else {
            // No R-Tree on this device's SQLite: bounding box on the plain
            // lat/lon columns. Slower (indexless scan) but correct anywhere.
            query(d,
                """SELECT $placeColumns
                   FROM places p WHERE p.lat BETWEEN ? AND ? AND p.lon BETWEEN ? AND ?""",
                listOf((lat - dLat).toString(), (lat + dLat).toString(),
                        (lon - dLon).toString(), (lon + dLon).toString())
            ) { st -> out.add(readPlace(st, lat, lon)) }
        }
        val overflow = out.size > 2000
        val inRange = out.filter { it.distanceMeters <= radiusMeters }
            .sortedBy { it.distanceMeters }.take(limit)
        return BoxResult(inRange, overflow)
    }

    /** Nearest places whose stored category id is one of [categories], for the
     * main-screen category chips (report stage 3). Same growing-box strategy
     * as [nearby]: dense city centers stay fast. */
    @Synchronized
    fun nearbyCategories(categories: Set<String>, lat: Double, lon: Double,
                         radiusMeters: Double = 8000.0, limit: Int = 30): List<Place> {
        if (db == null || categories.isEmpty()) return emptyList()
        var radius = minOf(radiusMeters, 1000.0)
        while (true) {
            val r = categoryBox(categories, lat, lon, radius, limit)
            if (r.size >= limit || radius >= radiusMeters) return r
            radius = minOf(radius * 2.5, radiusMeters)
        }
    }

    private fun categoryBox(categories: Set<String>, lat: Double, lon: Double,
                            radiusMeters: Double, limit: Int): List<Place> {
        val d = db ?: return emptyList()
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        val placeholders = categories.joinToString(",") { "?" }
        val args = mutableListOf((lat - dLat).toString(), (lat + dLat).toString(),
            (lon - dLon).toString(), (lon + dLon).toString())
        args.addAll(categories)
        val out = mutableListOf<Place>()
        if (rtreeAvailable) {
            query(d,
                """SELECT $placeColumns
                   FROM places_rtree r JOIN places p ON p.id = r.id
                   WHERE r.max_lat >= ? AND r.min_lat <= ? AND r.max_lon >= ? AND r.min_lon <= ?
                     AND p.category IN ($placeholders)""", args
            ) { st -> out.add(readPlace(st, lat, lon)) }
        } else {
            query(d,
                """SELECT $placeColumns
                   FROM places p WHERE p.lat BETWEEN ? AND ? AND p.lon BETWEEN ? AND ?
                     AND p.category IN ($placeholders)""", args
            ) { st -> out.add(readPlace(st, lat, lon)) }
        }
        return out.filter { it.distanceMeters <= radiusMeters }
            .sortedBy { it.distanceMeters }.take(limit)
    }

    private fun readPlace(c: SQLiteStatement, lat: Double, lon: Double): Place {
        val plat = c.getDouble(7); val plon = c.getDouble(8)
        fun txt(i: Int): String? = if (c.isNull(i)) null else c.getText(i)
        return Place(
            id = c.getLong(0), name = c.getText(1),
            category = txt(2), city = txt(3),
            street = txt(4), phone = txt(5),
            openingHours = txt(6),
            lat = plat, lon = plon,
            distanceMeters = haversine(lat, lon, plat, plon),
            website = txt(9),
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
