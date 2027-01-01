package io.github.jcool_j.pocketil.location

import io.github.jcool_j.pocketil.transit.TransitGuidance
import io.github.jcool_j.pocketil.transit.TransitTripLeg
import io.github.jcool_j.pocketil.transit.TransitTripPlan
import io.github.jcool_j.pocketil.transit.TransitTripPoint

/** Requested minimum intervals. The OS and providers decide actual delivery.
 * Always request stationary fixes as well, so waiting can advance to boarding. */
internal object TransitCadence {
    fun intervalMs(plan: TransitTripPlan, state: TransitGuidance.State, point: TransitTripPoint, now: Int): Long {
        if (state.offCourse || state.getOffNow) return 1000
        val leg = plan.legs.getOrNull(state.legIndex) ?: return 1000
        return when (state.phase) {
            TransitGuidance.Phase.WAIT -> {
                val ride = (leg as? TransitTripLeg.Ride)
                    ?: (plan.legs.getOrNull(state.legIndex + 1) as? TransitTripLeg.Ride)
                if (ride != null && ride.startEpoch - now > 90) 8000 else 1000
            }
            TransitGuidance.Phase.WALK ->
                if (leg.endEpoch - now > 60 && point.metresTo(leg.to) > 150) 3000 else 1000
            TransitGuidance.Phase.RIDE ->
                if (leg.endEpoch - now > 150 && point.metresTo(leg.to) > 650) 4000 else 1000
            TransitGuidance.Phase.DONE -> 15000
        }
    }
}
