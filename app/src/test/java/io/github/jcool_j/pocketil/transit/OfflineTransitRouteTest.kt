package io.github.jcool_j.pocketil.transit

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineTransitRouteTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun needsSeparateClearlyValidPinAndNeverEnablesRelease() {
        val root = tmp.root
        val pin = File(root,"transit-local-test-pin")
        assertNull(OfflineTransitRoute.forLocalDebug(root,true))
        pin.writeText("not a pin")
        assertNull(OfflineTransitRoute.forLocalDebug(root,true))
        val digest = "a".repeat(64)
        pin.writeText("$digest\n")
        assertNotNull(OfflineTransitRoute.forLocalDebug(root,true))
        assertNull(OfflineTransitRoute.forLocalDebug(root,false))
        pin.appendText("x")
        assertNull(OfflineTransitRoute.forLocalDebug(root,true))
    }
}
