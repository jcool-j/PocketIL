package io.github.jcool_j.pocketil.ui.route

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.transit.TransitFareLookup
import io.github.jcool_j.pocketil.transit.TransitItinerary
import io.github.jcool_j.pocketil.transit.TransitLeg
import io.github.jcool_j.pocketil.transit.TransitPlanResult
import io.github.jcool_j.pocketil.transit.TransitStandardFare
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.File
import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The panel as a rider sees it: which line, and which direction. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h700dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TransitPanelScreenshotTest {

    @Test fun aTwoRideTripNamesEachLineAndItsDirection() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val ctx = controller.get()
            val panel = RoutePanel(ctx, Fonts(ctx.assets))
            val first = TransitLeg.Ride(7, 0, 0, 1, 1, 2, 60, 300, 9)
            val second = TransitLeg.Ride(11, 0, 0, 1, 2, 3, 400, 700, 12)
            val epoch = Instant.parse("2026-12-20T22:00:00Z")
            val result = TransitPlanResult.Found(epoch, TransitItinerary(700, listOf(first, second)))
            val presentation = TransitRoutePresentation.from(result, { "תחנת $it" }, { trip ->
                if (trip == 7) "5" else "18"
            }) {
                listOf(TransitFareLookup.PricedRide(first, TransitStandardFare(850, "ILS")),
                    TransitFareLookup.PricedRide(second, TransitStandardFare(850, "ILS")))
            }
            panel.showTransit("יעד לבדיקה", presentation)

            val host = FrameLayout(ctx).apply {
                setBackgroundColor(Color.rgb(222, 226, 214))
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(panel.buildView(), FrameLayout.LayoutParams(-1, -2))
            }
            ctx.setContentView(host)
            host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            host.layout(0, 0, 360, host.measuredHeight)
            val bitmap = Bitmap.createBitmap(360, host.measuredHeight, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/transit-panel-lines.png")
            check(out.parentFile!!.mkdirs() || out.parentFile!!.isDirectory)
            out.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }

            val rows = presentation.lines.filter { it.contains("←") }
            assertTrue("no ride rows: ${presentation.lines}", rows.size == 2)
            assertTrue("line missing from the first row: ${rows[0]}",
                rows[0].startsWith("קו 5 · לכיוון תחנת 9 · "))
            assertTrue("line missing from the second row: ${rows[1]}",
                rows[1].startsWith("קו 18 · לכיוון תחנת 12 · "))
        }
    }
}
