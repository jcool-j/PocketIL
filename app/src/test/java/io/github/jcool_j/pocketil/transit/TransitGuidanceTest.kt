package io.github.jcool_j.pocketil.transit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitGuidanceTest {

    private val origin = TransitTripPoint(32.0735, 34.7795)
    private val board = TransitTripStop(1, "הבימה/שד' רוטשילד", TransitTripPoint(32.0750, 34.7800))
    private val alight = TransitTripStop(2, "ת.רק''ל יהודית/דרך מנחם בגין", TransitTripPoint(32.0850, 34.7900))
    private val destination = TransitTripPoint(32.0870, 34.7930)

    /** Walk to the stop, one ride, then a walk to the destination. */
    private fun plan() = TransitTripPlan(
        origin = origin,
        destination = destination,
        destinationName = "קניון רמת אביב",
        arrivalEpoch = 1080,
        legs = listOf(
            TransitTripLeg.Walk(0, 240, origin, board.point, board),
            TransitTripLeg.Ride("קו 5", board, alight, 300, 900),
            TransitTripLeg.Walk(900, 1080, alight.point, destination, null),
        ),
    )

    @Test fun walkingToTheFirstStopNamesItAndCountsDown() {
        val state = TransitGuidance(plan()).update(origin, 60)
        assertEquals(TransitGuidance.Phase.WALK, state.phase)
        assertTrue(state.title, state.title.contains(board.name))
        assertTrue(state.detail, state.detail.contains("מ׳"))
        assertFalse(state.getOffNow)
        assertFalse(state.offCourse)
    }

    @Test fun reachingTheStopSwitchesToWaitingForTheLine() {
        val state = TransitGuidance(plan()).update(board.point, 250)
        assertEquals(TransitGuidance.Phase.WAIT, state.phase)
        assertTrue(state.title, state.title.contains("הבימה") || state.title.contains("קו 5"))
    }

    @Test fun ridingCountsDownAndPromptsOnlyAtTheAlightStop() {
        val guidance = TransitGuidance(plan())
        val early = guidance.update(TransitTripPoint(32.0800, 34.7850), 500)
        assertEquals(TransitGuidance.Phase.RIDE, early.phase)
        assertTrue(early.title, early.title.contains("קו 5"))
        assertFalse("no get-off prompt in the middle of the ride", early.getOffNow)

        val arriving = guidance.update(TransitTripPoint(32.0845, 34.7895), 780)
        assertTrue("the prompt must fire at the alight stop", arriving.getOffNow)
        assertTrue(arriving.title, arriving.title.contains(alight.name))
    }

    @Test fun leavingThePlanIsReportedSoTheAppCanReplan() {
        val guidance = TransitGuidance(plan())
        assertFalse(guidance.update(TransitTripPoint(32.0800, 34.7850), 500).offCourse)
        val lost = guidance.update(TransitTripPoint(32.1200, 34.8500), 500)
        assertTrue("a position far from the leg must be reported", lost.offCourse)
    }

    @Test fun theFinalWalkEndsAtTheDestination() {
        val state = TransitGuidance(plan()).update(TransitTripPoint(32.0868, 34.7928), 1000)
        assertEquals(TransitGuidance.Phase.DONE, state.phase)
        assertTrue(state.title, state.title.contains("יעד"))
    }
}
