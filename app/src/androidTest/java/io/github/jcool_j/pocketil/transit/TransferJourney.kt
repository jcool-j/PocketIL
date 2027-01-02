package io.github.jcool_j.pocketil.transit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A quicker direct service can win on a new feed. Find an actual interchange,
 * without changing the router's preferences or counting map segments as rides. */
internal data class TransferJourney(
    val origin: TransitCoordinate,
    val destination: TransitCoordinate,
    val departure: Instant,
    val result: OfflineTransitRoute.Result,
)

internal fun OfflineTransitRoute.transferJourney(status: TransitPackInstaller.Status): TransferJourney {
    val zone = ZoneId.of("Asia/Jerusalem")
    val first = LocalDate.parse(status.first!!)
    val last = LocalDate.parse(status.last!!)
    // The planner prefers the nearest stop, so a central address can sit metres
    // from one and never produce the walk the live test needs. Try a few
    // origins, including ones set back from a main road, and take the first
    // that yields a real interchange.
    val origins = listOf(
        TransitCoordinate(32.0735, 34.7795),
        TransitCoordinate(32.0791, 34.7661),
        TransitCoordinate(32.1005, 34.8103),
        TransitCoordinate(32.0629, 34.7719),
    )
    val destinations = listOf(
        TransitCoordinate(32.1120, 34.8000),
        TransitCoordinate(32.0933, 34.8683),
        TransitCoordinate(32.0328, 34.8321),
        TransitCoordinate(32.0841, 34.8860),
    )
    val days = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }
        .filter { it.dayOfWeek.value !in 5..6 }.take(2)
    for (origin in origins) for (day in days) for (minute in listOf(0, 20, 40)) for (destination in destinations) {
        val departure = day.atTime(8, minute).atZone(zone).toInstant()
        val result = plan(origin, destination, departure, {}, "יעד לבדיקה") ?: continue
        val rides = result.trip?.legs?.filterIsInstance<TransitTripLeg.Ride>() ?: continue
        if (rides.size < 2 || rides[0].line == rides[1].line) continue
        // The live test asserts the walk phase, so the journey has to start with
        // a walk that is long enough for the origin to still be on it.
        val trip = result.trip ?: continue
        val firstWalk = trip.legs.firstOrNull() as? TransitTripLeg.Walk ?: continue
        // A walk of a minute or more is enough for the live test to see the
        // origin still on it. The planner now prefers the nearest stop, which
        // can be a few metres away, so the old 45 m rule rejected every trip.
        if (firstWalk.endEpoch - firstWalk.startEpoch < 60) continue
        // The live test needs room for distinct boarding, cruising and alighting fixes.
        val ride = rides.first()
        if (ride.endEpoch - ride.startEpoch <= 90 || ride.from.metresTo(ride.to) <= 360) continue
        return TransferJourney(origin, destination, departure, result)
    }
    error("No journey with two distinct lines in the covered weekday sample")
}
