package io.github.jcool_j.pocketil.nav

import org.junit.Assert.*
import org.junit.Test

class NavigationSessionTest {
    // ~1.1km north then ~1.1km east
    private val pts = listOf(
        doubleArrayOf(32.000, 34.800), doubleArrayOf(32.005, 34.800), doubleArrayOf(32.010, 34.800),
        doubleArrayOf(32.010, 34.805), doubleArrayOf(32.010, 34.810),
    )
    private val steps = listOf(
        NavigationSession.Step("צאו לדרך", 0, 1113.0),
        NavigationSession.Step("פנו ימינה", 2, 940.0, NavigationSession.Maneuver.RIGHT),
        NavigationSession.Step("הגעתם ליעד", 4, 0.0),
    )
    private fun s() = NavigationSession(pts, steps, 600_000)

    @Test fun startOfRoute() {
        val st = s().update(32.0, 34.8)
        assertEquals(0, st.stepIndex); assertFalse(st.offRoute); assertFalse(st.arrived)
        assertEquals("פנו ימינה", st.nextInstruction)
        assertEquals(NavigationSession.Maneuver.RIGHT, st.upcomingManeuver)
        assertEquals("הגעתם ליעד", st.followingInstruction)
        assertEquals(1113.0, st.metersToManeuver, 10.0)
    }
    @Test fun advancesToNextStep() {
        val n = s(); n.update(32.004, 34.8)
        val st = n.update(32.0105, 34.8003)   // just past the turn, ~35m from it but near segment
        assertEquals(1, st.stepIndex)
        assertTrue(st.remainingMeters < 1000)
    }
    @Test fun offRouteNeedsRepeatedFixesButHardOffIsImmediate() {
        val n = s()
        assertFalse(n.update(32.002, 34.8006).offRoute)  // ~56m off, 1st
        assertFalse(n.update(32.002, 34.8006).offRoute)
        assertTrue(n.update(32.002, 34.8006).offRoute)   // 3rd
        assertTrue(s().update(32.002, 34.802).offRoute)  // ~190m
    }
    @Test fun arrives() {
        val st = s().update(32.010, 34.80995)
        assertTrue(st.arrived)
        assertTrue(st.remainingMeters <= NavigationSession.ARRIVE_METERS)
    }
    @Test fun endpointProjectionIsNotArrivalFromADifferentRoad() {
        val nav = s()
        val elsewhere = nav.update(32.01062, 34.81020)
        assertEquals(0.0, elsewhere.remainingMeters, 1.0)
        assertFalse(elsewhere.arrived)
        assertTrue(nav.update(32.01002, 34.81001).arrived)
    }
    @Test fun arrivalRequiresProximityToDestinationNotJustToRoute() {
        val nav = s()
        val parallel = nav.update(32.01023, 34.80980)
        assertFalse(parallel.offRoute)
        assertTrue(parallel.remainingMeters < NavigationSession.ARRIVE_METERS)
        assertFalse(parallel.arrived)
    }
    @Test fun distanceText() {
        assertEquals("עכשיו", NavigationSession.distanceHe(10.0))
        assertEquals("בעוד 300 מ׳", NavigationSession.distanceHe(304.0))
        assertEquals("בעוד 1.2 ק״מ", NavigationSession.distanceHe(1234.0))
    }
}
