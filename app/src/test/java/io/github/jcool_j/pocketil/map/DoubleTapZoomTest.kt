package io.github.jcool_j.pocketil.map

import org.junit.Assert.*
import org.junit.Test

class DoubleTapZoomTest {
    @Test fun thresholds() {
        assertFalse(DoubleTapZoom.shouldReset(7.0))
        assertFalse(DoubleTapZoom.shouldReset(16.49))
        assertTrue(DoubleTapZoom.shouldReset(16.5))
        assertTrue(DoubleTapZoom.shouldReset(20.0))
    }
    @Test fun areaIsOrdered() {
        val a = DoubleTapZoom.FULL_AREA
        assertTrue(a[0] < a[2] && a[1] < a[3])
    }
}
