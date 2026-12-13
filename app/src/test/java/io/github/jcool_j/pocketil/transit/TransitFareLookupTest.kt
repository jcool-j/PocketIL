package io.github.jcool_j.pocketil.transit

import org.junit.Assert.*
import org.junit.Test

class TransitFareLookupTest {
    @Test fun faresArePerRideOperatorAwareAndDirectional() {
        val prices = mapOf(7 to TransitStandardFare(800, "ILS"), 8 to TransitStandardFare(1100, "ILS"))
        val queried = mutableListOf<TransitFareKey>()
        val api = object : TransitFareData {
            override fun routeOf(tripId: Int) = if (tripId in 20..22) TransitFareRoute(tripId - 10, 5) else null
            override fun zoneOf(stop: Int) = if (stop == 1) 9_950_052 else 1489
            override fun fareIds(key: TransitFareKey): IntArray {
                queried.add(key)
                return when (key) {
                    TransitFareKey(10, 5, 9_950_052, 1489) -> intArrayOf(7)
                    TransitFareKey(11, 5, 1489, 9_950_052) -> intArrayOf(8)
                    TransitFareKey(12, 5, 9_950_052, 1489) -> intArrayOf(7, 99)
                    else -> intArrayOf()
                }
            }
            override fun fare(id: Int) = prices[id]
        }
        fun ride(trip: Int, from: Int, to: Int) = TransitLeg.Ride(trip, -1, 0, 1, from, to, 0, 200)
        val first = ride(20, 1, 2); val second = ride(21, 2, 1); val third = ride(22, 1, 2)
        val result = TransitFareLookup(api).pricesFor(TransitItinerary(600,
            listOf(first, TransitLeg.Transfer(2, 2, 20), second, third)))
        assertEquals(listOf(first, second, third), result.map { it.ride })
        assertEquals(listOf(prices[7], prices[8], null), result.map { it.publishedStandardFare })
        assertEquals(3, queried.size)
    }
}
