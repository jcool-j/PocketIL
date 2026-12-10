package io.github.jcool_j.pocketil.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSettingsStateTest {
    @Test fun unknownFileNameIsPreparation() {
        assertNull(OfflineDownload.from(null, 0).label)
        val blank = OfflineDownload.from("  ", 100)
        assertNull(blank.label)
        assertFalse(blank.isFinishing)
    }

    @Test fun downloadPercentIsClampedToValidRange() {
        assertEquals(0, OfflineDownload.from("מפה", -42).percent)
        assertEquals(25, OfflineDownload.from("מפה", 25).percent)
        assertEquals(100, OfflineDownload.from("מפה", 120).percent)
        assertFalse(OfflineDownload.from("מפה", 99).isFinishing)
        assertTrue(OfflineDownload.from("מפה", 100).isFinishing)
    }

    @Test fun existingActivityStatusesMapToLoadingOrRetry() {
        assertEquals(OfflineUpdateState.CHECKING, offlineUpdateState("בודק..."))
        assertEquals(OfflineUpdateState.CHECKING, offlineUpdateState("בודק…"))
        assertEquals(OfflineUpdateState.ERROR,
            offlineUpdateState("בדיקת העדכון נכשלה - בדקו חיבור לאינטרנט"))
        assertEquals(OfflineUpdateState.READY, offlineUpdateState(null))
        assertEquals(OfflineUpdateState.READY, offlineUpdateState("הנתונים מעודכנים"))
        assertEquals(OfflineUpdateState.READY, offlineUpdateState("יש גרסה חדשה: 0.5.4"))
    }
}
