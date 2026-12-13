package io.github.jcool_j.pocketil.transit

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.TransitRoutePresentation
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitRoutePanelTest {
    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun renderEstimateWarningBeforeTimesAndNeverRequestFare() {
        val ctx = Robolectric.buildActivity(Activity::class.java).setup().get()
        val panel = RoutePanel(ctx, Fonts(ctx.assets))
        ctx.setContentView(panel.buildView())
        val day = LocalDate.of(2026, 12, 17)
        val ride = TransitLeg.Ride(1, 0, 0, 1, 1, 2, 60, 300)
        val epoch = Instant.parse("2026-12-20T22:00:00Z")
        val result = TransitPlanResult.Estimated(epoch, TransitItinerary(300, listOf(ride)), day, setOf(day.minusDays(4)))
        panel.showTransit("יעד בדיקה", TransitRoutePresentation.from(result, { "תחנה $it" }) { error("Estimated price requested") })
        val body = texts(panel.buildView())
        val warning = body.indexOfFirst { "2026-12-17" in it && "שגויות" in it }
        val times = body.indexOfFirst { "בערך 00:01 עד 00:05" in it && "התעריף לא מאומת" in it }
        assertTrue(warning >= 0 && times > warning)
        assertFalse(body.any { '₪' in it || "התחלת ניווט" in it })
        panel.showTransit("יעד בדיקה", TransitRoutePresentation.from(TransitPlanResult.Found(epoch,
            TransitItinerary(300, listOf(ride))), { "תחנה $it" }) {
            listOf(TransitFareLookup.PricedRide(ride, TransitStandardFare(850, "ILS")))
        })
        val covered = texts(panel.buildView())
        assertTrue(covered.any { "₪8.50" in it }); assertFalse(covered.any { "בערך" in it || "שגויות" in it })
    }
}
