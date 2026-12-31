package io.github.jcool_j.pocketil.transit

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Follows a real trip on the real pack with simulated movement: along the first
 * walk, onto the ride, through it to the alight stop, and then far off the plan
 * where the app has to ask for a new one. No GPS: the positions are the plan's
 * own places, so a failure means the guidance logic, not the device.
 *
 * Run after the install test:
 *   adb shell am instrument -w -e class \
 *     io.github.jcool_j.pocketil.transit.TransitLiveGuidanceTest \
 *     io.github.jcool_j.pocketil.test/androidx.test.runner.AndroidJUnitRunner
 */
class TransitLiveGuidanceTest {

    private val log = StringBuilder()

    private fun note(line: String) {
        log.append(line).append('\n')
        println("TRANSIT-LIVE " + line)
    }

    @Test
    fun aRealTripIsFollowedThroughSimulatedMovement() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = context.filesDir
        val output = File(context.getExternalFilesDir(null) ?: files, "transit-live-guidance.log")
        try {
            val installer = TransitPackInstaller(files)
            assertTrue("this test needs the pack the install test left behind", installer.status().installed)
            val status = installer.status()
            val engine = OfflineTransitRoute.forInstalled(files)
            assertNotNull("routing did not open the installed pack", engine)

            val (origin, destination, departure, result) = engine!!.transferJourney(status)
            val trip = result.trip
            assertNotNull("the route came back without a trip to follow", trip)
            val ride = trip!!.legs.filterIsInstance<TransitTripLeg.Ride>().firstOrNull()
            assertNotNull("the trip has no ride", ride)
            note("trip: " + trip.legs.size + " legs, arrival " + trip.arrivalEpoch)

            val guidance = TransitGuidance(trip)

            // 1. At the origin, on the first walk, heading for a named stop.
            val firstWalk = trip.legs.first() as TransitTripLeg.Walk
            val start = guidance.update(trip.origin, firstWalk.startEpoch)
            note("start: " + start.phase + " · " + start.title + " · " + start.detail)
            if (trip.origin.metresTo(firstWalk.to) > 45 && firstWalk.endEpoch > firstWalk.startEpoch)
                assertEquals(TransitGuidance.Phase.WALK, start.phase)
            else assertTrue(start.phase == TransitGuidance.Phase.WAIT || start.phase == TransitGuidance.Phase.RIDE)

            // 2. Standing at that stop.
            val waiting = guidance.update(firstWalk.to, firstWalk.endEpoch + 5)
            note("at the stop: " + waiting.phase + " · " + waiting.title)
            assertTrue("expected to be waiting or riding at the stop, was " + waiting.phase,
                waiting.phase == TransitGuidance.Phase.WAIT || waiting.phase == TransitGuidance.Phase.RIDE)

            // 3. On the ride, away from the alight stop: progress, no prompt.
            val middle = TransitTripPoint(
                (ride!!.board.point.lat + ride.alight.point.lat) / 2,
                (ride.board.point.lon + ride.alight.point.lon) / 2)
            val riding = guidance.update(middle, ride.startEpoch + 30)
            note("riding: " + riding.phase + " · " + riding.title + " · " + riding.detail)
            assertEquals(TransitGuidance.Phase.RIDE, riding.phase)
            assertTrue("no get-off prompt in the middle of the ride", !riding.getOffNow)

            // 4. At the alight stop: the get-off prompt.
            val alighting = guidance.update(ride.alight.point, ride.endEpoch - 30)
            note("alighting: " + alighting.phase + " · " + alighting.title + " · " + alighting.detail)
            assertTrue("the get-off prompt did not fire at the alight stop", alighting.getOffNow)

            for (next in trip.legs.filterIsInstance<TransitTripLeg.Ride>().drop(1)) {
                val atBoard = guidance.update(next.from, next.startEpoch)
                assertEquals(TransitGuidance.Phase.RIDE, atBoard.phase)
                assertTrue("missing line or direction after changing vehicles",
                    next.line in atBoard.title + atBoard.detail && "לכיוון" in atBoard.detail)
                assertTrue("missed alight after transfer",
                    guidance.update(next.to, next.endEpoch - 1).getOffNow)
            }

            // The final approach is still a walk. A fix back at the origin
            // is off that leg and has a known, routable stop in both feeds.
            val finalWalk = trip.legs.last() as TransitTripLeg.Walk
            val lost = guidance.update(trip.origin, finalWalk.startEpoch)
            assertTrue("a position far from the leg was not reported as off course", lost.offCourse)
            assertEquals(TransitGuidance.Phase.DONE,
                guidance.update(trip.destination, trip.arrivalEpoch).phase)
            val replanned = engine.plan(origin, destination,
                departure.plusSeconds(60), { true }, "יעד לבדיקה")
            assertNotNull("re-planning from off the route returned nothing", replanned)
            assertNotNull("re-planning returned no trip to follow", replanned!!.trip)
            note("re-planned: " + replanned.trip!!.legs.size + " legs, arrival " + replanned.trip.arrivalEpoch)
            val expired = departure.atZone(ZoneId.of("Asia/Jerusalem")).plusWeeks(16).toInstant()
            val estimate = checkNotNull(engine.plan(origin, destination, expired, { true }))
            assertTrue("missing expiration warning", estimate.panel.warning?.contains(status.last!!) == true)
            assertTrue("stale fare", estimate.panel.lines.none { '₪' in it })
            val staleTrip = checkNotNull(estimate.trip) { "estimated trip cannot start" }
            assertTrue("estimated trip clock", staleTrip.arrivalEpoch > expired.epochSecond)
            assertTrue("estimated trip already over",
                TransitGuidance(staleTrip).update(staleTrip.origin, expired.epochSecond.toInt()).phase != TransitGuidance.Phase.DONE)
            note("PASSED")
        } catch (error: Throwable) {
            note("FAILED: " + (error.message ?: error.javaClass.name))
            throw error
        } finally {
            output.writeText(log.toString())
        }
    }
}
