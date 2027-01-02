package io.github.jcool_j.pocketil.transit

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.time.LocalDate

/** Private prototype, deliberately no importer/download source. The per-day
 * binary files are generated only in tests. A release reader will require a
 * verified manifest, bounded cache, and an atomic pack generation. */
internal class PackedTransitDaySource(
    private val root: File,
    override val first: LocalDate,
    override val last: LocalDate,
    override val maxServiceSeconds: Int,
    override val stopCount: Int,
    override val transfers: Array<List<TransitWalkEdge>>,
    private val manifest: TransitDayManifest,
) : TransitDaySource {
    init {
        require(first <= last && maxServiceSeconds in 0..259_199 && stopCount in 1..100_000)
        require(transfers.size == stopCount && manifest.first == first && manifest.last == last)
    }

    override fun patternsForActiveDate(date: LocalDate): List<TransitPattern> {
        require(date in first..last)
        val payload = File(root, "day-${date.toEpochDay()}.bin")
        require(payload.isFile && payload.length() in 16..MAX_DAY_BYTES) { "Missing or oversized timetable day" }
        return manifest.digest(date).readVerified(payload) { stream ->
            val src = DataInputStream(BufferedInputStream(stream))
            require(src.readInt() == MAGIC && src.readInt() == SCHEMA && src.readInt().toLong() == date.toEpochDay()) {
                "Wrong timetable day or schema"
            }
            val n = src.readInt()
            require(n in 0..MAX_PATTERNS && n.toLong() * 12 <= payload.length() - 16)
            var budget = payload.length() - 16
            val patterns = ArrayList<TransitPattern>(n)
            val tripIds = HashSet<Int>()
            repeat(n) {
                require(budget >= 8)
                val width = src.readInt()
                val size = src.readInt()
                budget -= 8
                require(width in 2..MAX_STOPS_PER_PATTERN && size in 1..MAX_TRIPS_PER_PATTERN)
                val bytes = width.toLong() * 4 + size.toLong() * (8 + width * 9)
                require(bytes <= budget)
                budget -= bytes
                val stops = IntArray(width) { src.readInt().also { require(it in 0 until stopCount) } }
                val trips = ArrayList<TransitTrip>(size)
                repeat(size) {
                    val id = src.readInt()
                    val shape = src.readInt()
                    require(id >= 0 && shape >= -1 && tripIds.add(id))
                    val arrivals = IntArray(width)
                    val departures = IntArray(width)
                    val board = BooleanArray(width)
                    val alight = BooleanArray(width)
                    for (i in 0 until width) {
                        arrivals[i] = src.readInt().also { require(it in 0..maxServiceSeconds) }
                        departures[i] = src.readInt().also { require(it in 0..maxServiceSeconds) }
                        val flags = src.readUnsignedByte()
                        require(flags in 0..3)
                        board[i] = flags and 1 != 0
                        alight[i] = flags and 2 != 0
                    }
                    trips.add(TransitTrip(id, shape, arrivals, departures, board, alight))
                }
                patterns.add(TransitPattern(stops, trips))
            }
            require(budget == 0L && src.read() == -1) { "Trailing timetable bytes" }
            patterns
        }
    }

    internal companion object {
        const val MAGIC = 0x50495444 // PITD
        const val SCHEMA = 1
        const val MAX_DAY_BYTES = 24L * 1024 * 1024
        private const val MAX_PATTERNS = 35_000
        private const val MAX_STOPS_PER_PATTERN = 1024
        private const val MAX_TRIPS_PER_PATTERN = 50_000
    }
}
