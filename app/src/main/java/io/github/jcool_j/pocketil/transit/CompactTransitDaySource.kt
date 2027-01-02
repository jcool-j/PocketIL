package io.github.jcool_j.pocketil.transit

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate

/** Private compact-pack reader. Construction does not open SQLite or touch
 * the fare index. Query lazily, on a worker thread with a verified pack handle. */
internal class CompactTransitDaySource(
    private val file: File,
    override val first: LocalDate,
    override val last: LocalDate,
    override val stopCount: Int,
    override val transfers: Array<List<TransitWalkEdge>>,
    private val open: (File) -> SQLiteConnection = { BundledSQLiteDriver().open(it.path, SQLITE_OPEN_READONLY) },
) : TransitDaySource {
    override val maxServiceSeconds = 259_199

    override fun latestRegularDate(weekday: java.time.DayOfWeek): LocalDate? = open(file).use { db ->
        db.prepare("SELECT day FROM regular_dates WHERE weekday=? AND day BETWEEN ? AND ? ORDER BY day DESC LIMIT 1").use { q ->
            q.bindLong(1, weekday.value.toLong()); q.bindText(2, first.toString()); q.bindText(3, last.toString())
            if (q.step()) LocalDate.parse(q.getText(0)) else null
        }
    }

    override fun patternsForActiveDate(date: LocalDate): List<TransitPattern> =
        patternsInWindow(date, 0, maxServiceSeconds + 1) {}

    override fun patternsInWindow(date: LocalDate, start: Int, end: Int, checkActive: () -> Unit): List<TransitPattern> {
        require(date in first..last)
        if (start >= end || end <= 0 || start > maxServiceSeconds) return emptyList()
        return open(file).use { db ->
            db.prepare("SELECT publication_eligible,version FROM status").use {
                require(it.step() && it.getLong(0) == 0L && it.getLong(1) == 3L && !it.step())
            }
            db.prepare("SELECT first,last FROM coverage").use {
                require(it.step() && it.getText(0) == first.toString() && it.getText(1) == last.toString() && !it.step())
            }
            val patterns = HashMap<Int, LoadedPattern>()
            var decodedStops = 0
            var rows = 0
            db.prepare("""SELECT t.id,t.shape,t.pattern,t.times,p.count,p.stops,p.flags
                FROM date_service d JOIN trips t ON t.service=d.service JOIN patterns p ON p.id=t.pattern
                WHERE d.day=? AND t.first_departure < ? AND t.last_arrival >= ?""").use { cursor ->
                cursor.bindText(1, date.toString())
                cursor.bindLong(2, end.toLong()); cursor.bindLong(3, start.toLong())
                while (cursor.step()) {
                    if (rows++ % 128 == 0) checkActive()
                    val patternId = cursor.getLong(2).toInt()
                    val pattern = patterns.getOrPut(patternId) {
                        val count = cursor.getLong(4).toInt()
                        require(count in 2..1024)
                        val packedStops = cursor.getBlob(5)
                        val flagBytes = cursor.getBlob(6)
                        require(packedStops.size == count * 4 && flagBytes.size == count)
                        val buffer = ByteBuffer.wrap(packedStops)
                        LoadedPattern(IntArray(count) { buffer.int.also { require(it in 0 until stopCount) } },
                            BooleanArray(count) { require(flagBytes[it] in 0..3); flagBytes[it].toInt() and 1 != 0 },
                            BooleanArray(count) { flagBytes[it].toInt() and 2 != 0 })
                    }
                    decodedStops += pattern.stops.size
                    require(decodedStops <= MAX_DECODED_STOPS) { "Transit window exceeds private memory budget" }
                    val payload = cursor.getBlob(3)
                    require(payload.size in (pattern.stops.size * 2)..(pattern.stops.size * 6))
                    var position = 0
                    fun delta(): Int {
                        var v = 0
                        for (shift in 0..14 step 7) {
                            require(position < payload.size)
                            val b = payload[position++].toInt() and 255
                            v = v or ((b and 127) shl shift)
                            if (b < 128) return v
                        }
                        error("Invalid compact timetable delta")
                    }
                    var time = 0
                    val arrivals = IntArray(pattern.stops.size)
                    val departures = IntArray(pattern.stops.size)
                    for (i in pattern.stops.indices) {
                        time += delta(); arrivals[i] = time
                        time += delta(); departures[i] = time
                        require(time <= maxServiceSeconds)
                    }
                    require(position == payload.size)
                    val trip = cursor.getLong(0).toInt()
                    val shape = if (cursor.isNull(1)) -1 else cursor.getLong(1).toInt()
                    require(trip >= 0 && shape >= -1)
                    pattern.trips.add(TransitTrip(trip, shape, arrivals, departures, pattern.boards, pattern.alights))
                }
            }
            patterns.toSortedMap().values.map { TransitPattern(it.stops, it.trips) }
        }
    }

    /** Proximity only shortlists stops. Confirm each candidate on the foot graph. */
    fun nearbyStops(point: TransitCoordinate): List<TransitStopPoint> = open(file).use { db ->
        require(point.lat in -60.0..60.0 && point.lon in -179.9..179.9)
        // About 2.5 km: the first and last mile may be a real walk, not just the
        // nearest corner. Ordered by distance below, so density costs nothing.
        val latSpan = 0.0225
        val lonSpan = latSpan / kotlin.math.cos(Math.toRadians(point.lat))
        val result = mutableListOf<TransitStopPoint>()
        db.prepare("""SELECT id,lat,lon FROM stops
            WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
            ORDER BY (lat-?)*(lat-?)+ ?*(lon-?)*(lon-?), id LIMIT 32""").use { q ->
            val c = kotlin.math.cos(Math.toRadians(point.lat))
            listOf(point.lat-latSpan,point.lat+latSpan,point.lon-lonSpan,point.lon+lonSpan,
                point.lat,point.lat,c*c,point.lon,point.lon).forEachIndexed { n, value -> q.bindDouble(n+1,value) }
            while (q.step()) result.add(TransitStopPoint(q.getLong(0).toInt(), TransitCoordinate(q.getDouble(1),q.getDouble(2))))
        }
        result
    }

    fun stopLabel(id: Int): String? = open(file).use { db ->
        db.prepare("SELECT label FROM stops WHERE id=?").use {
            it.bindLong(1,id.toLong())
            if (it.step() && !it.isNull(0)) it.getText(0).takeIf(String::isNotBlank) else null
        }
    }

    /** The public line label for a trip, so guidance can name the line. */
    fun routeLabel(tripId: Int): String? = open(file).use { db ->
        // The short name is the line number riders see; a route that carries none
        // falls back to its own id, so a ride is never left without a line.
        db.prepare("SELECT COALESCE(NULLIF(TRIM(r.label),''), r.id) FROM trips t JOIN routes r ON r.id = t.route WHERE t.id = ?").use {
            it.bindLong(1, tripId.toLong())
            if (it.step() && !it.isNull(0)) it.getText(0).takeIf(String::isNotBlank) else null
        }
    }

    fun stopCoordinate(id: Int): TransitCoordinate? = open(file).use { db ->
        db.prepare("SELECT lat,lon FROM stops WHERE id=?").use {
            it.bindLong(1,id.toLong())
            if (it.step()) TransitCoordinate(it.getDouble(0),it.getDouble(1)) else null
        }
    }

    /** Use the selected ride's two exact stop positions. Never emit an
     * entire vehicle shape for a passenger on a subset of that trip. */
    fun rideGeometry(ride: TransitLeg.Ride, geometry: TransitGeometryIndex): List<TransitCoordinate>? {
        val shape = geometry.load(ride.shape) ?: return null
        val stops = open(file).use { db ->
            val ids = db.prepare("""SELECT p.count,p.stops FROM trips t
                JOIN patterns p ON t.pattern=p.id WHERE t.id=? AND t.shape=?""").use { q ->
                q.bindLong(1,ride.trip.toLong()); q.bindLong(2,ride.shape.toLong())
                if (!q.step()) return null
                val count = q.getLong(0)
                require(count in 2L..1024L && ride.fromIndex in 0 until ride.toIndex && ride.toIndex.toLong() < count)
                val bytes = q.getBlob(1)
                require(bytes.size.toLong() == count*4)
                val indexed = ByteBuffer.wrap(bytes)
                require(indexed.getInt(ride.fromIndex*4) == ride.from && indexed.getInt(ride.toIndex*4) == ride.to)
                (ride.fromIndex..ride.toIndex).map { indexed.getInt(it*4) }
            }
            val positions = HashMap<Int,TransitCoordinate>()
            for (unique in ids.distinct().chunked(128)) {
                val binds = List(unique.size) { "?" }.joinToString(",")
                db.prepare("SELECT id,lat,lon FROM stops WHERE id IN ($binds)").use { q ->
                    unique.forEachIndexed { i,id -> q.bindLong(i+1,id.toLong()) }
                    while (q.step()) positions[q.getLong(0).toInt()] = TransitCoordinate(q.getDouble(1),q.getDouble(2))
                }
            }
            ids.map { positions[it] ?: return null }
        }
        return TransitRideClip.portion(shape,stops)
    }

    /** Load fare metadata only once a path exists. The caller opens the fare
     * index lazily; do not touch it for an expired or empty route result. */
    fun pricesFor(found: TransitPlanResult.Found, fareFile: File): List<TransitFareLookup.PricedRide> {
        val rides = found.itinerary.legs.filterIsInstance<TransitLeg.Ride>()
        if (rides.isEmpty()) return emptyList()
        return open(file).use { db ->
            CompactFareIndex.open(fareFile).use { fares ->
                rides.map { ride ->
                    val price = db.prepare("""SELECT r.agency,r.id,a.zone,b.zone
                        FROM trips t JOIN routes r ON t.route=r.id
                        JOIN stops a ON a.id=? JOIN stops b ON b.id=? WHERE t.id=?""").use { q ->
                        q.bindLong(1, ride.from.toLong()); q.bindLong(2, ride.to.toLong()); q.bindLong(3, ride.trip.toLong())
                        if (!q.step()) null else {
                            val agency = q.getText(0).toIntOrNull()
                            val route = q.getText(1).toIntOrNull()
                            val from = if (q.isNull(2)) null else q.getText(2).toIntOrNull()
                            val to = if (q.isNull(3)) null else q.getText(3).toIntOrNull()
                            if (agency == null || route == null) null else fares.publishedPrice(agency, route, from, to)
                        }
                    }
                    TransitFareLookup.PricedRide(ride, price)
                }
            }
        }
    }

    private class LoadedPattern(val stops: IntArray, val boards: BooleanArray, val alights: BooleanArray,
                                val trips: MutableList<TransitTrip> = mutableListOf())
    companion object {
        private const val MAX_DECODED_STOPS = 2_000_000

        /** Production-format path: both schedule and directed links are from
         * the same already verified app-private generation. */
        fun fromPack(pack: TransitPackManifest.Verified,
                     open: (File) -> SQLiteConnection = { BundledSQLiteDriver().open(it.path, SQLITE_OPEN_READONLY) }): CompactTransitDaySource {
            val manifest = pack.manifest
            val stops = manifest.stopCount
            val transfers = open(pack.timetable).use { db ->
                db.prepare("SELECT publication_eligible,version FROM status").use {
                    require(it.step() && it.getLong(0) == 0L && it.getLong(1) == 3L && !it.step())
                }
                db.prepare("SELECT count(*),min(id),max(id) FROM stops").use {
                    require(it.step() && it.getLong(0) == stops.toLong() && it.getLong(1) == 0L && it.getLong(2) == stops - 1L)
                }
                db.prepare("SELECT first,last FROM coverage").use {
                    require(it.step() && it.getText(0) == manifest.first.toString() && it.getText(1) == manifest.last.toString() && !it.step())
                }
                val result = Array(stops) { mutableListOf<TransitWalkEdge>() }
                // A pack built before the transfer links existed has no table.
                // It still opens, and simply cannot change stops mid-trip.
                val linked = db.prepare(
                    "SELECT count(*) FROM sqlite_master WHERE type='table' AND name='transfers'").use {
                    it.step(); it.getLong(0) > 0L
                }
                var count = 0
                if (!linked) return@use Array<List<TransitWalkEdge>>(stops) { result[it] }
                db.prepare("SELECT src,dst,seconds FROM transfers ORDER BY src,dst").use {
                    while (it.step()) {
                        val a = it.getLong(0); val b = it.getLong(1); val time = it.getLong(2)
                        require(a in 0L until stops.toLong() && b in 0L until stops.toLong() && a != b && time in 0L..7200L)
                        val group = result[a.toInt()]
                        require(group.isEmpty() || group.last().to < b)
                        require(++count <= 2_000_000) { "Transit transfer budget exceeded" }
                        group.add(TransitWalkEdge(b.toInt(),time.toInt()))
                    }
                }
                Array<List<TransitWalkEdge>>(stops) { result[it] }
            }
            return CompactTransitDaySource(pack.timetable,manifest.first,manifest.last,stops,transfers,open)
        }
    }
}
