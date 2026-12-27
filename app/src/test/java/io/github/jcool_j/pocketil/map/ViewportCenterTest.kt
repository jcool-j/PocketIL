package io.github.jcool_j.pocketil.map

import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.maplibre.android.geometry.LatLng

class ViewportCenterTest {
    private val focus = LatLng(32.0835, 34.783804)

    @Test fun wideRtlPreviewShiftsTheRouteByHalfTheReservedWidth() {
        // A 1280 x 720 px window at 2x density with a 640 px right panel.
        val z = 14.970151
        val target = ViewportCenter.offset(focus, z, 2f, 0.0, 320.0, 24.0)
        val scale = 512 * 2 * Math.pow(2.0, z)
        fun y(p: LatLng): Double {
            val s = sin(Math.toRadians(p.latitude))
            return -ln((1 + s) / (1 - s)) * scale / (4 * PI)
        }
        assertEquals(320.0, 640 + (focus.longitude - target.longitude) / 360 * scale, 0.01)
        assertEquals(336.0, 360 + y(focus) - y(target), 0.01)
    }

    @Test fun preservesLogicalOffsetAcrossDensityAndZoom() {
        val normal = ViewportCenter.offset(focus, 16.0, 1f, 0.0, 135.0, 80.0)
        for (actual in listOf(ViewportCenter.offset(focus, 16.0, 2f, 0.0, 270.0, 160.0),
            ViewportCenter.offset(focus, 17.0, 1f, 0.0, 270.0, 160.0))) {
            assertEquals(normal.latitude, actual.latitude, 1e-9)
            assertEquals(normal.longitude, actual.longitude, 1e-9)
        }
    }

    @Test fun mapsScreenRightToSouthAtAnEastwardBearing() {
        val rotated = ViewportCenter.offset(focus, 14.0, 2f, 90.0, 80.0, 0.0)
        val original = ViewportCenter.offset(focus, 14.0, 2f, 0.0, 0.0, 80.0)
        assertEquals(original.latitude, rotated.latitude, 1e-9)
        assertEquals(original.longitude, rotated.longitude, 1e-9)
        assertSame(focus, ViewportCenter.offset(focus, 12.0, 2f, 90.0, 0.0, 0.0))
    }
}
