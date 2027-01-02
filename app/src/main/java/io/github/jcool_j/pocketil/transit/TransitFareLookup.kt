package io.github.jcool_j.pocketil.transit

internal data class TransitFareRoute(val operator: Int, val route: Int)

/** Bind the route and operator to the exact trip instance. Stop indexes are
 * supplied in ride direction; never assume that the reverse fare is equal. */
internal interface TransitFareData {
    fun routeOf(tripId: Int): TransitFareRoute?
    fun zoneOf(stop: Int): Int?
    fun fareIds(key: TransitFareKey): IntArray
    fun fare(id: Int): TransitStandardFare?
}

/** Resolve fares only after route choice, not during timetable scanning.
 * Missing, conflicting and not-applicable are all shown as no known price.
 * There is deliberately no itinerary total API. */
internal class TransitFareLookup(private val data: TransitFareData) {
    data class PricedRide(val ride: TransitLeg.Ride, val publishedStandardFare: TransitStandardFare?)

    fun pricesFor(itinerary: TransitItinerary): List<PricedRide> = itinerary.legs
        .filterIsInstance<TransitLeg.Ride>().map { ride -> PricedRide(ride, price(ride)) }

    private fun price(ride: TransitLeg.Ride): TransitStandardFare? {
        val route = data.routeOf(ride.trip) ?: return null
        val from = data.zoneOf(ride.from) ?: return null
        val to = data.zoneOf(ride.to) ?: return null
        return resolveStandardFare(data.fareIds(TransitFareKey(route.operator, route.route, from, to)), data::fare)
    }
}
