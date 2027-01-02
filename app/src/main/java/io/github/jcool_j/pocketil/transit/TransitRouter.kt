package io.github.jcool_j.pocketil.transit

/** Service-day seconds can exceed 24 hours. TransitPattern.offset converts them
 * to elapsed seconds from the query epoch during each scan.
 * The pack reader must expand exact calendars (including exceptions and previous
 * service-day trips running after midnight) and exclude malformed trips. */
internal class TransitTrip(
    val id: Int, val shapeId: Int, val arrivals: IntArray, val departures: IntArray,
    val canBoard: BooleanArray, val canAlight: BooleanArray,
) {
    init {
        require(arrivals.size >= 2 && departures.size == arrivals.size &&
            canBoard.size == arrivals.size && canAlight.size == arrivals.size)
        for (i in arrivals.indices) {
            require(arrivals[i] <= departures[i])
            if (i > 0) require(departures[i - 1] <= arrivals[i])
        }
    }
}

internal class TransitPattern(val stops: IntArray, val trips: List<TransitTrip>, val offset: Int = 0) {
    init { require(stops.size >= 2 && trips.all { it.arrivals.size == stops.size }) }
}

/** Requires verified walking edges; no straight-line or car profile fallback. */
internal data class TransitWalkEdge(val to: Int, val seconds: Int)
internal data class TransitAccess(val stop: Int, val seconds: Int)
internal sealed interface TransitLeg {
    /** [towards] is the last stop of this trip's pattern: the direction a rider
     * reads on the front of the vehicle, and what the panel shows as "לכיוון". */
    data class Ride(val trip: Int, val shape: Int, val fromIndex: Int, val toIndex: Int,
                    val from: Int, val to: Int, val departure: Int, val arrival: Int,
                    val towards: Int = -1) : TransitLeg
    data class Transfer(val from: Int, val to: Int, val seconds: Int) : TransitLeg
    data class Access(val stop: Int, val seconds: Int) : TransitLeg
    data class Egress(val stop: Int, val seconds: Int) : TransitLeg
}
internal data class TransitItinerary(val arrival: Int, val legs: List<TransitLeg>)

/** Earliest arrival, then minimum boardings. Scans only marked stop patterns in
 * each boarding round. Within a pattern, scan all trips: a later departure may
 * overtake another trip, or have different pickup/dropoff restrictions. A single
 * verified transfer link per interchange is intentional; the data pipeline must
 * provide complete bounded links, including valid cross-platform pairs. */
internal class TransitRouter(
    private val stopCount: Int,
    private val patterns: List<TransitPattern>,
    private val transfers: Array<List<TransitWalkEdge>>,
    private val verifyTransfer: ((Int, Int) -> Int?)? = null,
) {
    private val patternIndex: Array<IntArray>

    init {
        require(stopCount >= 0 && transfers.size == stopCount)
        val byStop = Array(stopCount) { mutableListOf<Int>() }
        patterns.forEachIndexed { index, p -> p.stops.forEach { byStop[it].add(index) } }
        patternIndex = Array(stopCount) { byStop[it].distinct().toIntArray() }
        require(transfers.all { edges -> edges.all { it.to in 0 until stopCount && it.seconds in 0..MAX_WALK } })
    }

    private class Label(val time: Int, val leg: TransitLeg, val prev: Label?)

    fun route(start: Int, endExclusive: Int, origin: List<TransitAccess>, destination: List<TransitAccess>,
              maxBoardings: Int = 4, sameStopTransferSeconds: Int = 120,
              checkActive: () -> Unit = {}): TransitItinerary? {
        val verify = verifyTransfer ?: return scan(start, endExclusive, origin, destination,
            maxBoardings, sameStopTransferSeconds, checkActive, null, false)
        // Legacy packs and current helpers contain candidate pairs. Start with
        // the minimum interchange time and refine only the winning itinerary.
        // Re-scan with actual directed pedestrian costs so a detour that misses a
        // departure can select another bus, or another stop. Never return an
        // unchecked leg, even when the routing budget is reached.
        val checked = HashMap<Int, MutableMap<Int, Int>>()
        repeat(24) {
            val trip = scan(start, endExclusive, origin, destination, maxBoardings,
                sameStopTransferSeconds, checkActive, checked, false) ?: return null
            var changed = false
            for (leg in trip.legs) {
                if (leg !is TransitLeg.Transfer || leg.from == leg.to) continue
                val row = checked.getOrPut(leg.from) { HashMap() }
                if (leg.to in row) continue
                checkActive()
                val actual = verify(leg.from, leg.to)?.takeIf { it in 0..MAX_WALK }?.coerceAtLeast(20) ?: -1
                row[leg.to] = actual
                if (actual != leg.seconds) changed = true
            }
            if (!changed) return trip
        }
        return scan(start, endExclusive, origin, destination, maxBoardings,
            sameStopTransferSeconds, checkActive, checked, true)
    }

    private fun scan(start: Int, endExclusive: Int, origin: List<TransitAccess>, destination: List<TransitAccess>,
                     maxBoardings: Int, sameStopTransferSeconds: Int, checkActive: () -> Unit,
                     checked: Map<Int, Map<Int, Int>>?, checkedOnly: Boolean): TransitItinerary? {
        require(start < endExclusive && start >= 0 && maxBoardings in 1..8 && sameStopTransferSeconds in 0..MAX_WALK)
        require((origin + destination).all { it.stop in 0 until stopCount && it.seconds in 0..MAX_WALK })
        fun plus(t: Int, seconds: Int) = (t.toLong() + seconds).takeIf { it < endExclusive }?.toInt()
        fun improve(a: Array<Label?>, stop: Int, time: Int, leg: () -> TransitLeg, prev: Label?) {
            if (a[stop]?.time?.let { it <= time } != true) a[stop] = Label(time, leg(), prev)
        }
        var ready = arrayOfNulls<Label>(stopCount)
        for ((stop, seconds) in origin) plus(start, seconds)?.let { t ->
            improve(ready, stop, t, { TransitLeg.Access(stop, seconds) }, null)
        }
        var best: Label? = null
        val usedPatterns = BooleanArray(patterns.size)
        repeat(maxBoardings) {
            checkActive()
            if (ready.all { it == null }) return@repeat
            usedPatterns.fill(false)
            for (stop in ready.indices) if (ready[stop] != null) {
                for (pattern in patternIndex[stop]) usedPatterns[pattern] = true
            }
            val arrivals = arrayOfNulls<Label>(stopCount)
            for (index in patterns.indices) if (usedPatterns[index]) {
                checkActive()
                val p = patterns[index]
                for ((tripIndex, t) in p.trips.withIndex()) {
                    if (tripIndex % 64 == 0) checkActive()
                    var boarded: Label? = null
                    var boardIndex = -1
                    for (i in p.stops.indices) {
                        val stop = p.stops[i]
                        val before = boarded
                        val arrival = t.arrivals[i] + p.offset
                        val departure = t.departures[i] + p.offset
                        if (before != null && t.canAlight[i] && arrival < endExclusive) {
                            improve(arrivals, stop, arrival, {
                                TransitLeg.Ride(t.id, t.shapeId, boardIndex, i, p.stops[boardIndex], stop,
                                    t.departures[boardIndex] + p.offset, arrival, p.stops[p.stops.size - 1])
                            }, before)
                        }
                        val at = ready[stop]
                        if (before == null && at != null && t.canBoard[i] && departure >= at.time && departure < endExclusive) {
                            boarded = at
                            boardIndex = i
                        }
                    }
                }
            }
            for ((stop, seconds) in destination) {
                val arrived = arrivals[stop] ?: continue
                val time = plus(arrived.time, seconds) ?: continue
                if (best?.time?.let { it <= time } != true) best = Label(time, TransitLeg.Egress(stop, seconds), arrived)
            }
            val next = arrayOfNulls<Label>(stopCount)
            for (from in arrivals.indices) {
                val label = arrivals[from] ?: continue
                plus(label.time, sameStopTransferSeconds)?.let { time ->
                    improve(next, from, time, { TransitLeg.Transfer(from, from, sameStopTransferSeconds) }, label)
                }
                val verified = checked?.get(from)
                for ((to, stored) in transfers[from]) {
                    if (to == from) continue
                    val seconds = if (checked == null) stored else verified?.get(to) ?: if (checkedOnly) -1 else 20
                    if (seconds < 0) continue
                    plus(label.time, seconds)?.let { time ->
                        improve(next, to, time, { TransitLeg.Transfer(from, to, seconds) }, label)
                    }
                }
            }
            ready = next
        }
        val result = best ?: return null
        return TransitItinerary(result.time, generateSequence(result) { it.prev }.map { it.leg }.toList().asReversed())
    }

    private companion object { const val MAX_WALK = 7200 }
}
