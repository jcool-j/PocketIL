package io.github.jcool_j.pocketil.transit

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitHistoryTest {
    @Test fun rememberingDestinationsRequiresConsentAndDoesNotWriteOrigins() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = TransitHistory(context)
        val start = TransitTripPoint(31.1234567, 34.8765432)
        val board = TransitTripStop(0, "מוצא", start)
        val end = TransitTripStop(1, "יעד", TransitTripPoint(32.11, 34.22))
        fun save(i: Int) = store.remember(TransitTripPlan(start, end.point.copy(lat = 32.0 + i / 1000.0),
            "יעד $i", 2020, listOf(TransitTripLeg.Ride("5", board, end, 100, 200, "מרכז"))))
        save(1)
        assertFalse(store.enabled)
        assertTrue(store.entries().isEmpty())
        store.configure(true)
        repeat(12, ::save)
        save(7)
        val reopened = TransitHistory(context)
        assertEquals(10, reopened.entries().size)
        assertEquals("יעד 7", reopened.entries().first().destination().name)
        assertEquals("קו 5 · לכיוון מרכז", reopened.entries().first().lines)
        val preferences = context.getSharedPreferences("transit_recent", Context.MODE_PRIVATE)
        assertFalse(preferences.all.toString().contains("31.1234567"))
        assertFalse(preferences.all.toString().contains("מוצא"))
        reopened.configure(false)
        assertTrue(store.entries().isEmpty())
        assertFalse(preferences.contains("items"))
    }
}
