package io.github.jcool_j.pocketil.transit

import kotlin.math.cos
import kotlin.math.sqrt

/** A position on the ground, for the plan and for the fixes that follow it. */
internal data class TransitTripPoint(val lat: Double, val lon: Double) {
    fun metresTo(other: TransitTripPoint): Double {
        val north = (other.lat - lat) * 111_320.0
        val east = (other.lon - lon) * 111_320.0 * cos(Math.toRadians((lat + other.lat) / 2))
        return sqrt(north * north + east * east)
    }
}

internal data class TransitTripStop(val id: Int, val name: String, val point: TransitTripPoint)

internal sealed interface TransitTripLeg {
    val startEpoch: Int
    val endEpoch: Int

    /** The two ends of this leg, for distance checks while following it. */
    val from: TransitTripPoint
    val to: TransitTripPoint

    data class Walk(
        override val startEpoch: Int,
        override val endEpoch: Int,
        override val from: TransitTripPoint,
        override val to: TransitTripPoint,
        /** The stop being walked to, or null when this walk ends at the destination. */
        val stop: TransitTripStop?,
        /** The pedestrian path when the graph produced one, so a curving walk
         * is followed along its own line rather than the chord between its ends. */
        val path: List<TransitTripPoint> = emptyList(),
    ) : TransitTripLeg

    data class Ride(
        val line: String,
        val board: TransitTripStop,
        val alight: TransitTripStop,
        override val startEpoch: Int,
        override val endEpoch: Int,
        /** Where this line is heading, from the trip's last stop; null when the
         * pack cannot say. */
        val towards: String? = null,
        val path: List<TransitTripPoint> = emptyList(),
    ) : TransitTripLeg {
        override val from: TransitTripPoint get() = board.point
        override val to: TransitTripPoint get() = alight.point
    }
}

/**
 * The planned trip, kept after the panel is drawn so it can be followed: the
 * legs in order, each with its own times and places. The ride keeps the stop it
 * boards at and the stop to get off at, which is what guidance needs.
 */
internal data class TransitTripPlan(
    val origin: TransitTripPoint,
    val destination: TransitTripPoint,
    val destinationName: String,
    val arrivalEpoch: Int,
    val legs: List<TransitTripLeg>,
    val warning: String? = null,
) {
    companion object {
        fun from(
            itinerary: TransitItinerary,
            origin: TransitTripPoint,
            destination: TransitTripPoint,
            destinationName: String,
            clock: Int,
            stop: (Int) -> TransitTripStop?,
            line: (TransitLeg.Ride) -> String,
            ridePath: (TransitLeg.Ride) -> List<TransitTripPoint> = { emptyList() },
        ): TransitTripPlan? {
            val legs = mutableListOf<TransitTripLeg>()
            // Router timestamps are offsets from this query, including overnight trips.
            var at = clock
            var here = origin
            for (leg in itinerary.legs) {
                when (leg) {
                    is TransitLeg.Access -> {
                        val target = stop(leg.stop) ?: return null
                        legs.add(TransitTripLeg.Walk(at, at + leg.seconds, here, target.point, target))
                        at += leg.seconds
                        here = target.point
                    }
                    is TransitLeg.Transfer -> {
                        val target = stop(leg.to) ?: return null
                        if (leg.from != leg.to) {
                            legs.add(TransitTripLeg.Walk(at, at + leg.seconds, here, target.point, target))
                            at += leg.seconds
                            here = target.point
                        }
                    }
                    is TransitLeg.Ride -> {
                        val board = stop(leg.from) ?: return null
                        val alight = stop(leg.to) ?: return null
                        val towards = if (leg.towards >= 0) stop(leg.towards)?.name else null
                        legs.add(TransitTripLeg.Ride(line(leg), board, alight, clock + leg.departure, clock + leg.arrival, towards, ridePath(leg)))
                        at = clock + leg.arrival
                        here = alight.point
                    }
                    is TransitLeg.Egress -> {
                        legs.add(TransitTripLeg.Walk(at, at + leg.seconds, here, destination, null))
                        at += leg.seconds
                        here = destination
                    }
                }
            }
            if (legs.isEmpty()) return null
            return TransitTripPlan(origin, destination, destinationName, clock + itinerary.arrival, legs)
        }
    }
}

/**
 * Follows a planned trip from position fixes: which leg is current, what to do
 * now, when to get off, and whether the user has left the plan and needs a new
 * one. Plain Kotlin so it can be driven with simulated movement in a test.
 */
internal class TransitGuidance(val plan: TransitTripPlan) {

    enum class Phase { WALK, WAIT, RIDE, DONE }

    data class State(
        val phase: Phase,
        val title: String,
        val detail: String,
        val legIndex: Int,
        val getOffNow: Boolean,
        val offCourse: Boolean,
        val remainingSeconds: Int,
    )

    /** Stops are close enough to touch at this distance. */
    private val arrivedMetres = 45.0
    /** Closer than this to the alight stop means it is time to get off. */
    private val getOffMetres = 180.0
    /** Beyond this from the leg being followed, the user has left the plan. */
    private val offCourseMetres = 2500.0

    fun update(position: TransitTripPoint, epoch: Int): State {
        val state = step(position, epoch)
        return plan.warning?.let { state.copy(detail = state.detail + "\n" + it) } ?: state
    }

    private fun step(position: TransitTripPoint, epoch: Int): State {
        val index = plan.legs.indexOfFirst { epoch < it.endEpoch }.let { if (it < 0) plan.legs.lastIndex else it }
        val leg = plan.legs[index]
        val remaining = (plan.arrivalEpoch - epoch).coerceAtLeast(0)
        val offCourse = isOffCourse(leg, position)
        return when (leg) {
            is TransitTripLeg.Walk -> {
                val target = leg.stop
                val distance = position.metresTo(leg.to)
                val minutes = ((leg.endEpoch - epoch).coerceAtLeast(0) + 59) / 60
                if (target == null) {
                    if (distance <= arrivedMetres) State(Phase.DONE, "הגעת ליעד", plan.destinationName,
                        index, false, false, 0)
                    else State(Phase.WALK, "הליכה ליעד", "עוד ${distance.round()} מ׳ · $minutes דקות",
                        index, false, offCourse, remaining)
                } else if (distance <= arrivedMetres) {
                    val next = plan.legs.getOrNull(index + 1) as? TransitTripLeg.Ride
                    State(Phase.WAIT, "הגעת לתחנת ${target.name}",
                        if (next == null) "המשך לפי המסלול בתחנה"
                        else "המתנה לקו ${next.line} · לכיוון ${next.towards ?: next.alight.name}",
                        index, false, offCourse, remaining)
                } else {
                    State(Phase.WALK, "הליכה לתחנת ${target.name}",
                        "עוד ${distance.round()} מ׳ · $minutes דקות", index, false, offCourse, remaining)
                }
            }
            is TransitTripLeg.Ride -> {
                val distance = position.metresTo(leg.alight.point)
                val minutes = ((leg.endEpoch - epoch).coerceAtLeast(0) + 59) / 60
                val riding = epoch >= leg.startEpoch
                when {
                    !riding -> State(Phase.WAIT, "המתנה לקו ${leg.line}",
                        "לכיוון ${leg.towards ?: leg.alight.name} · יוצא מתחנת ${leg.board.name} בעוד " +
                            (((leg.startEpoch - epoch).coerceAtLeast(0) + 59) / 60) + " דקות",
                        index, false, offCourse, remaining)
                    distance <= getOffMetres || epoch >= leg.endEpoch - 60 ->
                        State(Phase.RIDE, "לרדת בתחנה ${leg.alight.name}",
                            "קו ${leg.line} · לכיוון ${leg.towards ?: leg.alight.name} · $minutes דקות", index, true, offCourse, remaining)
                    else -> State(Phase.RIDE, "נסיעה בקו ${leg.line}",
                        "לכיוון ${leg.towards ?: leg.alight.name} · רד בתחנת ${leg.alight.name} · עוד $minutes דקות",
                        index, false, offCourse, remaining)
                }
            }
        }
    }

    /** Follow the same clipped vehicle path as the map. On a long curving
     * ride a passenger can be kilometres from the chord between its stops. */
    private fun isOffCourse(leg: TransitTripLeg, position: TransitTripPoint): Boolean {
        val walkPath = (leg as? TransitTripLeg.Walk)?.path
        if (walkPath != null && walkPath.size >= 2) {
            for (i in 1 until walkPath.size) {
                if (distance(walkPath[i - 1], walkPath[i], position) <= offCourseMetres) return false
            }
            return true
        }
        if (leg is TransitTripLeg.Ride && leg.path.size >= 2) {
            for (i in 1 until leg.path.size) {
                if (distance(leg.path[i - 1], leg.path[i], position) <= offCourseMetres) return false
            }
            return true
        }
        return distance(leg.from, leg.to, position) > offCourseMetres
    }

    private fun distance(a: TransitTripPoint, b: TransitTripPoint, position: TransitTripPoint): Double {
        val metresPerDegreeLat = 111_320.0
        val metresPerDegreeLon = 111_320.0 * cos(Math.toRadians((a.lat + b.lat) / 2))
        val bx = (b.lon - a.lon) * metresPerDegreeLon
        val by = (b.lat - a.lat) * metresPerDegreeLat
        val px = (position.lon - a.lon) * metresPerDegreeLon
        val py = (position.lat - a.lat) * metresPerDegreeLat
        val lengthSquared = bx * bx + by * by
        if (lengthSquared == 0.0) return sqrt(px * px + py * py)
        val t = ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0)
        val dx = px - bx * t
        val dy = py - by * t
        return sqrt(dx * dx + dy * dy)
    }

    private fun Double.round(): Int = Math.round(this).toInt()
}

/** One instance per actively followed trip. A new route keeps the cooldown
 * but starts a fresh set of ride instructions. All calls are on the UI thread. */
internal class TransitGuidanceEvents {
    private var lastAttempt: Long? = null
    private val prompted = mutableSetOf<Int>()

    fun shouldVibrate(state: TransitGuidance.State): Boolean =
        state.getOffNow && !state.offCourse && prompted.add(state.legIndex)

    fun routeChanged() = prompted.clear()

    fun beginReplan(offCourse: Boolean, busy: Boolean, elapsedMs: Long): Boolean {
        if (!offCourse || busy) return false
        if (lastAttempt?.let { elapsedMs - it < 90_000L } == true) return false
        lastAttempt = elapsedMs
        return true
    }
}
