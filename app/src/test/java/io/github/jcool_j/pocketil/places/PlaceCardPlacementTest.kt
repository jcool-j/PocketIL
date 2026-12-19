package io.github.jcool_j.pocketil.places

import android.app.Activity
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceCardPlacementTest {
    @Test fun openCardRedocksBelowSearchOnRotationAndBack() {
        Robolectric.buildActivity(Activity::class.java).setup().use { activity ->
            val ctx = activity.get()
            val host = FrameLayout(ctx).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL }
            val panel = PlaceBottomSheet(ctx, Fonts(ctx.assets))
            host.addView(panel.buildView(), FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(12, 0, 12, 24)
            })
            val place = Place(1, "בית קפה אלמה", "cafe", "ירושלים",
                "רחוב יפו 10", "02-500-0000", null, 31.8, 35.2, 400.0)
            ctx.setContentView(FrameLayout(ctx).apply {
                addView(host, FrameLayout.LayoutParams(270, 480))
            })
            val focused = mutableListOf<Place>()
            panel.onFocusPlace = { focused.add(it) }
            panel.showPlace(place, focus = false)
            assertTrue(focused.isEmpty())
            panel.showPlace(place)
            assertEquals(listOf(place), focused)
            layout(host, 270, 480)
            assertEquals(246, panel.card.width)
            assertEquals(456, panel.card.bottom)
            panel.setState(PlaceBottomSheet.State.FULL, animate = false)
            layout(host, 270, 480)

            // 960x540 at 2x density, with the search bar/chips above the card.
            val searchBottom = 103
            panel.layoutInHost(480, searchBottom, side = true)
            layout(host, 480, 270)
            assertEquals(place, panel.shownBusiness)
            assertEquals(PlaceBottomSheet.State.FULL, panel.state)
            assertTrue(panel.card.top >= searchBottom + 8)
            assertTrue("card bottom: ${panel.card.bottom}", panel.card.bottom <= 270 - 12)
            assertTrue(panel.card.left >= 240) // At least half the map stays usable.
            assertEquals(468, panel.card.right)
            val scroll = panel.card.getChildAt(0) as ScrollView
            assertTrue(scroll.canScrollVertically(1)) // The rest of the details stay reachable.

            panel.layoutInHost(270, searchBottom, side = false)
            layout(host, 270, 480)
            assertEquals(place, panel.shownBusiness)
            assertEquals(PlaceBottomSheet.State.FULL, panel.state)
            assertEquals(246, panel.card.width)
            assertEquals(456, panel.card.bottom)
        }
    }

    private fun layout(host: View, width: Int, height: Int) {
        host.layoutParams = FrameLayout.LayoutParams(width, height)
        repeat(4) {
            shadowOf(Looper.getMainLooper()).idle()
            host.forceLayout()
            host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, width, height)
        }
    }
}
