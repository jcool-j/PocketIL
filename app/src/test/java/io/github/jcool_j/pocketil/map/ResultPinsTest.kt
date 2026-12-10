package io.github.jcool_j.pocketil.map

import io.github.jcool_j.pocketil.data.Place
import org.junit.Assert.*
import org.junit.Test

class ResultPinsTest {
    private fun place(lat: Double, lon: Double) =
        Place(1, "x", null, null, null, null, null, lat, lon, 0.0)

    @Test fun emptyListHasNoTarget() {
        assertNull(ResultPins.targetFor(emptyList()))
    }

    @Test fun singlePlaceCentersAtStreetLevel() {
        val t = ResultPins.targetFor(listOf(place(32.08, 34.78)))
        assertTrue(t is ResultPins.Target.Center)
        t as ResultPins.Target.Center
        assertEquals(32.08, t.point.latitude, 1e-9)
        assertEquals(34.78, t.point.longitude, 1e-9)
        assertEquals(16.0, t.zoom, 1e-9)
    }

    @Test fun tightlyClusteredPlacesCenterInsteadOfOverzooming() {
        val t = ResultPins.targetFor(listOf(place(32.0800, 34.7800), place(32.0805, 34.7805)))
        assertTrue(t is ResultPins.Target.Center)
    }

    @Test fun spreadPlacesFrameTheirBounds() {
        val t = ResultPins.targetFor(listOf(place(32.0, 34.7), place(32.2, 34.9), place(32.1, 34.8)))
        assertTrue(t is ResultPins.Target.Box)
        t as ResultPins.Target.Box
        assertEquals(32.2, t.bounds.latitudeNorth, 1e-9)
        assertEquals(32.0, t.bounds.latitudeSouth, 1e-9)
        assertEquals(34.9, t.bounds.longitudeEast, 1e-9)
        assertEquals(34.7, t.bounds.longitudeWest, 1e-9)
    }
}
