package io.github.jcool_j.pocketil.location

import android.location.Location
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class LocationAgeTest {
    private val now = 120_000_000_000L

    @Test fun onlyRecentMonotonicTimestampsAreUsable() {
        assertTrue(LocationController.isUsableFix(fix(now - 1), now))
        assertTrue(LocationController.isUsableFix(fix(now - 59_999_999_999L), now))
        assertFalse(LocationController.isUsableFix(fix(now - 60_000_000_000L), now))
        assertFalse(LocationController.isUsableFix(fix(now + 1), now))
        assertFalse(LocationController.isUsableFix(fix(0), now))
    }

    @Test fun invalidCoordinatesAreRejected() {
        assertFalse(LocationController.isUsableFix(fix(now).apply { latitude = Double.NaN }, now))
        assertFalse(LocationController.isUsableFix(fix(now).apply { longitude = 181.0 }, now))
    }

    private fun fix(at: Long) = Location("test").apply {
        latitude = 32.0
        longitude = 34.0
        elapsedRealtimeNanos = at
    }
}
