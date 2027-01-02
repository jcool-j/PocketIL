package io.github.jcool_j.pocketil.transit

/** Missing geometry removes just that feature, not the itinerary or other legs. */
internal data class TransitMapGeometry(
    val rides: List<List<TransitCoordinate>>,
    val walks: List<List<TransitCoordinate>>,
    val ridePaths: Map<TransitLeg.Ride, List<TransitCoordinate>> = emptyMap(),
) {
    fun legend(): String? = when {
        rides.isNotEmpty() && walks.isNotEmpty() -> "במפה: קו סגול רציף לנסיעה · קו ירוק מקווקו להליכה"
        rides.isNotEmpty() -> "במפה: קו סגול רציף לנסיעה"
        walks.isNotEmpty() -> "במפה: קו ירוק מקווקו להליכה"
        else -> null
    }

    companion object {
        fun from(result: TransitPlanResult, origin: TransitCoordinate, destination: TransitCoordinate,
                 stop: (Int) -> TransitCoordinate?, ride: (TransitLeg.Ride) -> List<TransitCoordinate>?,
                 foot: (TransitCoordinate, TransitCoordinate) -> List<TransitCoordinate>?): TransitMapGeometry {
            val itinerary = when (result) {
                is TransitPlanResult.Found -> result.itinerary
                is TransitPlanResult.Estimated -> result.itinerary
                else -> return TransitMapGeometry(emptyList(),emptyList())
            }
            val paths = linkedMapOf<TransitLeg.Ride, List<TransitCoordinate>>()
            val walks = mutableListOf<List<TransitCoordinate>>()
            fun walk(a: TransitCoordinate?, b: TransitCoordinate?) {
                if (a != null && b != null && a != b) foot(a,b)?.takeIf { it.size >= 2 }?.let(walks::add)
            }
            itinerary.legs.forEach {
                when (it) {
                    is TransitLeg.Ride -> ride(it)?.takeIf { points -> points.size >= 2 }?.let { path ->
                        paths[it] = path
                    }
                    is TransitLeg.Access -> walk(origin,stop(it.stop))
                    is TransitLeg.Egress -> walk(stop(it.stop),destination)
                    is TransitLeg.Transfer -> if (it.from != it.to) walk(stop(it.from),stop(it.to)) else Unit
                }
            }
            return TransitMapGeometry(paths.values.toList(), walks, paths)
        }
    }
}

internal object TransitMapStyle {
    const val RIDE_COLOR = "#5545b8"
    const val WALK_COLOR = "#006b62"
    const val RIDE_WIDTH = 5f
    const val WALK_WIDTH = 4f
    const val WALK_DASH = 2f
    const val WALK_GAP = 1.8f
}
