package io.github.jcool_j.pocketil.transit

import org.junit.Assert.*
import org.junit.Test

class TransitRideClipTest {
    private fun p(x: Double, y: Double = 32.0) = TransitCoordinate(y,x)

    @Test fun returnsOnlyBetweenProjectedBoardingAndAlightingWithInteriorBend() {
        val shape = listOf(p(34.00), p(34.01), p(34.02,32.01), p(34.03,32.01), p(34.04,32.01))
        val path = checkNotNull(TransitRideClip.portion(shape,p(34.005),p(34.035,32.01)))
        assertEquals(5,path.size)
        assertEquals(34.005,path.first().lon,1e-9)
        assertEquals(34.035,path.last().lon,1e-9)
        assertEquals(shape.subList(1,4),path.subList(1,4))
    }

    @Test fun rejectsDistantStopsWrongDirectionAndRepeatedVisits() {
        val shape = listOf(p(34.00),p(34.01),p(34.02),p(34.03))
        assertNull(TransitRideClip.portion(shape,p(34.012,32.007),p(34.02)))
        assertNull(TransitRideClip.portion(shape,p(34.02),p(34.01)))
        val repeat = shape + listOf(p(34.028,32.02),p(34.01),p(34.008,32.01))
        assertNull(TransitRideClip.portion(repeat,p(34.01),p(34.02)))
    }

    @Test fun verifiesAllIntermediateStopsAreStrictlyMonotonic() {
        val shape = listOf(p(34.00),p(34.01),p(34.02),p(34.03),p(34.04))
        assertNotNull(TransitRideClip.portion(shape,listOf(p(34.005),p(34.015),p(34.027))))
        assertNull(TransitRideClip.portion(shape,listOf(p(34.005),p(34.03),p(34.027))))
        assertNull(TransitRideClip.portion(shape,listOf(p(34.005),p(34.015),p(34.015),p(34.027))))
        assertNull(TransitRideClip.portion(shape,listOf(p(34.005),p(34.015,32.01),p(34.027))))
    }

    @Test fun rejectsHairpinThatPassesTheSameStopTwice() {
        val hairpin = listOf(p(34.00),p(34.02),p(34.00,32.00002),p(33.995,32.00002))
        assertNull(TransitRideClip.portion(hairpin,p(34.005),p(33.997,32.00002)))
    }
}
