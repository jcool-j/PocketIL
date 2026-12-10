package io.github.jcool_j.pocketil.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteDurationTest {
    @Test fun hebrewDurationUsesSingularWhenNeeded() {
        fun text(minutes: Long) = RoutingManager.Route(100.0, minutes * 60_000, emptyList(), emptyList()).durationText
        assertEquals("כדקה", text(0))
        assertEquals("כדקה", text(1))
        assertEquals("כ-2 דקות", text(2))
        assertEquals("כשעה", text(60))
        assertEquals("כשעה ודקה", text(61))
    }
}
