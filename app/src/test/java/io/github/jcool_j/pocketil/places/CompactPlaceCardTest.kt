package io.github.jcool_j.pocketil.places

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactPlaceCardTest {
    @Test
    @Config(qualifiers = "iw-rIL-ldrtl-w320dp-h569dp-hdpi")
    fun jellyStarSizedPortraitFitsTwoColumnsAndLeavesMapUncovered() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val width = 480
            val height = 854
            val density = context.resources.displayMetrics.density
            assertEquals(1.5f, density, 0.01f)
            fun dp(n: Int) = (n * density + .5f).toInt()
            val (sheet, host) = openTestSheet(context, width, height, dp(12), dp(24))
            val website = requireNotNull(findLabel(sheet.card, "אתר העסק"))
            val navigation = requireNotNull(findLabel(sheet.card, "ניווט חיצוני"))
            assertEquals(website.top, navigation.top)
            assertTrue("first action at RTL start", website.left > navigation.left)
            for (label in listOf("מסלול", "חיוג", "שמירה", "שיתוף", "אתר העסק", "ניווט חיצוני")) {
                val button = requireNotNull(findLabel(sheet.card, label))
                val bounds = Rect()
                assertTrue("$label must be visible in the initial card", button.getGlobalVisibleRect(bounds))
                assertTrue("$label bounds $bounds", bounds.height() >= dp(48) && bounds.width() >= dp(48))
                assertEquals(button.text.length, button.layout.getLineEnd(button.layout.lineCount - 1))
            }
            assertTrue("${sheet.card.top}px above the card", sheet.card.top >= height * .40f)
            capture(host, width, height, "place-card-jelly-star-480x854.png")
        }
    }

    @Test
    @Config(qualifiers = "iw-rIL-ldrtl-w240dp-h427dp-xhdpi")
    fun tinyPortraitAtLargeTextKeepsMapVisibleAndActionsScrollable() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            @Suppress("DEPRECATION")
            context.resources.displayMetrics.scaledDensity = 4f
            context.resources.configuration.fontScale = 2f
            val (sheet, host) = openTestSheet(context, 480, 854, 24, 48)
            val card = sheet.card
            val website = requireNotNull(findLabel(card, "אתר העסק"))
            val navigation = requireNotNull(findLabel(card, "ניווט חיצוני"))
            val scroll = card.getChildAt(0) as ScrollView
            assertTrue("${card.top}px above the card", card.top >= 340)
            assertTrue(scroll.canScrollVertically(1))
            assertTrue(website.top < navigation.top) // no squeezed labels in the narrowest cards
            for (label in listOf("מסלול", "חיוג", "שמירה", "שיתוף")) {
                val button = requireNotNull(findLabel(card, label))
                assertEquals("one unbroken word for $label", 1, button.layout.lineCount)
            }
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            val rect = Rect()
            assertTrue(website.getGlobalVisibleRect(rect))
            assertTrue(rect.height() >= 96)
            assertEquals(website.text.length, website.layout.getLineEnd(website.layout.lineCount - 1))
            capture(host, 480, 854, "place-card-tiny-large-text-scrolled.png")
            sheet.setState(PlaceBottomSheet.State.FULL, animate = false)
            layout(host, 480, 854)
            assertTrue("fully expanded compact card also preserves map space", card.top >= 240)
            assertTrue(scroll.getChildAt(0).height > scroll.height)
        }
    }

    private fun openTestSheet(context: Activity, width: Int, height: Int, margin: Int, bottom: Int): Pair<PlaceBottomSheet, FrameLayout> {
        val sheet = PlaceBottomSheet(context, Fonts(context.assets)).apply { onRouteTo = {}; onSaveToggle = { true } }
        val card = sheet.buildView()
        val host = FrameLayout(context).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(225, 232, 218)) // map viewport placeholder, not map imagery
            addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(margin, 0, margin, bottom) })
        }
        context.setContentView(host)
        sheet.layoutInHost(width, 0, side = false)
        sheet.showPlace(Place(1L, "בית קפה בשדרה", "cafe", "תל אביב", "הרצל 14", "03-555-1234", "24/7",
            32.0809, 34.7806, 100.0, "https://example.org/"))
        layout(host, width, height)
        return sheet to host
    }

    private fun layout(host: View, width: Int, height: Int) {
        repeat(4) {
            shadowOf(Looper.getMainLooper()).idle()
            host.forceLayout()
            host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, width, height)
        }
    }

    private fun capture(host: View, w: Int, h: Int, name: String) {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bitmap))
        val out = File("build/outputs/ui-screenshots/$name")
        out.parentFile!!.mkdirs()
        out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun findLabel(view: View, label: String): TextView? = when (view) {
        is TextView -> view.takeIf { it.text.toString() == label }
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findLabel(view.getChildAt(it), label) }
        else -> null
    }
}
