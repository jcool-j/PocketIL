package io.github.jcool_j.pocketil.ui.route

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.nav.NavigationSession
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the guidance overlay in each state with mocked session data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuidanceScreenshotTest {
    private fun state(m: Double, now: String, next: String?) = NavigationSession.State(
        32.0, 34.8, 1, now, next, m, 8400.0, 780_000L, false, false,
        if (next != null) NavigationSession.Maneuver.LEFT else null, "הגעתם ליעד")

    private fun render(name: String, bind: (GuidanceView) -> Unit) {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val ctx = c.get()
            val g = GuidanceView(ctx, Fonts(ctx.assets))
            val host = FrameLayout(ctx).apply {
                setBackgroundColor(Color.rgb(222, 226, 214))   // stand-in for the map
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(g.build(), FrameLayout.LayoutParams(-1, -1))
            }
            ctx.setContentView(host)
            g.show(24, 0)
            bind(g)
            host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(568, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 320, 568)
            val bmp = Bitmap.createBitmap(320, 568, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bmp))
            val out = File("build/outputs/ui-screenshots/guidance-$name.png")
            check(out.parentFile!!.mkdirs() || out.parentFile!!.isDirectory)
            out.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test fun allStates() {
        render("turn") { it.bind(state(300.0, "פנו ימינה אל שדרות דוד המלך הגדולה והמרכזית לכיוון מרכז העיר", "פנו שמאלה אל רחוב הרצל"), "כ-13 דקות · 8.4 ק״מ") }
        render("turn-far") { it.bind(state(1234.0, "המשיכו ישר", null), "כ-13 דקות · 8.4 ק״מ") }
        render("right") { view ->
            view.bind(state(80.0, "המשיכו ישר", "פנו ימינה אל רחוב הרצל").copy(
                upcomingManeuver = NavigationSession.Maneuver.RIGHT), "כדקה · 550 מ׳")
        }
        render("destination") { view ->
            view.bind(state(160.0, "המשיכו ישר", "הגעתם ליעד").copy(
                upcomingManeuver = NavigationSession.Maneuver.DESTINATION, followingInstruction = null), "כדקה · 160 מ׳")
        }
        render("waiting") { }
        render("rerouting") { it.showRerouting() }
        render("arrived") { it.showArrived() }
    }
}
