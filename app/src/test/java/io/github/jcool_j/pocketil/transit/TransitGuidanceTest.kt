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

    @Test fun adaptiveRateTracksBoardingAndAlightingEvenWhenWaitingOnAWalkLeg() {
        val journey = plan()
        val guidance = TransitGuidance(journey)
        fun interval(at: Int, point: TransitTripPoint) =
            io.github.jcool_j.pocketil.location.TransitCadence.intervalMs(
                journey, guidance.update(point, at), point, at)
        assertEquals(3000L, interval(5, origin))
        assertEquals(8000L, interval(60, board.point))
        assertEquals(1000L, interval(212, board.point))
        assertEquals(1000L, interval(250, board.point))
        assertEquals(4000L, interval(350, board.point))
        assertEquals(1000L, interval(390, TransitTripPoint(32.0810, 34.7870)))
        assertEquals(1000L, interval(400, TransitTripPoint(32.15, 34.96)))
        assertEquals(1000L, interval(765, board.point))
        assertEquals(1000L, interval(870, alight.point))
        assertEquals(15000L, interval(1080, destination))
    }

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

    @Test fun itineraryOffsetsAreAddedExactlyOnceAcrossMidnightAndTransfers() {
        val epoch = java.time.Instant.parse("2026-12-31T21:58:00Z").epochSecond.toInt()
        val next = TransitTripStop(3, "תחנת מעבר", TransitTripPoint(32.0855, 34.7901))
        val last = TransitTripStop(4, "סוף", TransitTripPoint(32.0900, 34.7930))
        val stops = listOf(board, alight, next, last).associateBy { it.id }
        val itinerary = TransitItinerary(1560, listOf(
            TransitLeg.Access(1, 240),
            TransitLeg.Ride(10, 0, 0, 1, 1, 2, 300, 900, 2),
            TransitLeg.Transfer(2, 3, 90),
            TransitLeg.Ride(20, 1, 0, 1, 3, 4, 1050, 1440, 4),
            TransitLeg.Egress(4, 120)))
        val trip = checkNotNull(TransitTripPlan.from(itinerary, origin, destination, "יעד",
            epoch, stops::get, { it.trip.toString() }))
        val guidance = TransitGuidance(trip)
        val waiting = guidance.update(board.point, epoch + 245)
        assertEquals(TransitGuidance.Phase.WAIT, waiting.phase)
        assertEquals(1315, waiting.remainingSeconds)
        assertEquals(epoch + 1560, trip.arrivalEpoch)
        assertEquals(listOf(0, 300, 900, 1050, 1440), trip.legs.map { it.startEpoch - epoch })
        assertEquals(TransitGuidance.Phase.RIDE, guidance.update(board.point, epoch + 320).phase)
        assertEquals(TransitGuidance.Phase.WALK, guidance.update(alight.point, epoch + 920).phase)
        assertEquals(TransitGuidance.Phase.WAIT, guidance.update(next.point, epoch + 1000).phase)
        assertEquals(TransitGuidance.Phase.WALK, guidance.update(last.point, epoch + 1450).phase)
        assertEquals(TransitGuidance.Phase.DONE, guidance.update(destination, epoch + 1560).phase)
    }

    @Test fun distanceCooldownAndSubsequentReroutesUseTheSameTripClock() {
        val guidance = TransitGuidance(plan())
        val near = guidance.update(origin.copy(lat = origin.lat - 0.022), 30)
        val far = guidance.update(origin.copy(lat = origin.lat - 0.023), 30)
        assertFalse(near.offCourse)
        assertTrue(far.offCourse)
        val events = TransitGuidanceEvents()
        assertFalse(events.beginReplan(near.offCourse, false, 0))
        assertTrue(events.beginReplan(far.offCourse, false, 1))
        events.routeChanged()
        assertFalse(events.beginReplan(true, false, 90_000))
        assertFalse(events.beginReplan(true, true, 90_001))
        assertTrue(events.beginReplan(true, false, 90_001))
        assertTrue(events.beginReplan(true, false, 180_001))
    }

    @Test fun eachAlightingBuzzesOnceEvenWithJitterAndAnEstimatedTrip() {
        val events = TransitGuidanceEvents()
        val guidance = TransitGuidance(plan().copy(warning = "נתונים ישנים"))
        val state = guidance.update(alight.point, 780)
        assertTrue(state.detail.contains("נתונים ישנים"))
        assertTrue(state.detail.contains("לכיוון"))
        assertTrue(events.shouldVibrate(state))
        assertFalse(events.shouldVibrate(state.copy(getOffNow = false)))
        assertFalse(events.shouldVibrate(state))
        assertTrue(events.shouldVibrate(state.copy(legIndex = 3)))
        events.routeChanged()
        assertTrue(events.shouldVibrate(state))
    }

    @Test fun aPassengerOnACurvedLineIsNotOffCourse() {
        val trip = plan()
        val ride = trip.legs[1] as TransitTripLeg.Ride
        val bend = TransitTripPoint(32.12, 34.81)
        val routed = ride.copy(path = listOf(ride.from, bend, ride.to))
        val guidance = TransitGuidance(trip.copy(legs = listOf(trip.legs[0], routed, trip.legs[2])))
        assertFalse(guidance.update(bend, 600).offCourse)
        assertTrue(guidance.update(bend.copy(lat = 32.16), 600).offCourse)
    }
}
