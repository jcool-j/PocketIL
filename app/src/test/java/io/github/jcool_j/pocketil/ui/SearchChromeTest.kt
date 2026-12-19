package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w800dp-h1280dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchChromeTest {
    private fun render(view: View, width: Int, height: Int, name: String) {
        repeat(3) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            view.forceLayout()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
        }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val out = File("build/outputs/ui-screenshots/$name-${width}x$height.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun resultRowsAndChipsAcrossWindowSizes() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val c = controller.get()
            val fonts = Fonts(c.assets)
            val chips = CategoryChipsView(c, fonts)
            val categories = listOf(
                CategoryChipsView.Category("מסעדות", setOf("restaurant"), R.drawable.map_marker_food),
                CategoryChipsView.Category("תחנות דלק", setOf("fuel"), R.drawable.map_marker_transport),
                CategoryChipsView.Category("בתי מרקחת", setOf("pharmacy"), R.drawable.map_marker_health),
                CategoryChipsView.Category("בנקים וכספומטים", setOf("bank"), R.drawable.map_marker_money),
            )
            chips.setCategories(categories)
            val row = chips.view.getChildAt(0) as LinearLayout
            val firstChip = row.getChildAt(0) as TextView
            val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ResultsViewport(c).apply {
                setContent(list)
                background = c.rounded(Color.WHITE, 16f)
            }
            val host = FrameLayout(c).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(chips.view, FrameLayout.LayoutParams(-1, -2).apply { setMargins(12, 10, 12, 0) })
                addView(scroll, FrameLayout.LayoutParams(-1, -2).apply { setMargins(12, 72, 12, 8) })
            }
            // Detached layout: the Activity must not remeasure to its original window.
            val place = Place(1, "בית קפה בשדרה", "cafe", "תל אביב", "דרך מנחם בגין 104", null, null, 32.0, 34.0, 300.0)
            val results = ResultsListView(scroll, list, fonts)
            var selected: Place? = null
            results.onPlaceSelected = { selected = it }
            results.showCategoryResults("תוצאות חיפוש", listOf(place, place.copy(id = 2, name = "מסעדת השוק", category = "restaurant", distanceMeters = 1200.0)))
            firstChip.performClick()
            for ((w, h) in listOf(360 to 640, 640 to 360, 800 to 1280)) {
                render(host, w, h, "search-chrome")
                val firstResult = (0 until list.childCount).map { list.getChildAt(it) }.first { it.isClickable }
                assertTrue(firstChip.width >= c.dp(48) && firstChip.height >= c.dp(48))
                assertTrue(firstResult.height >= c.dp(48) && firstResult.isScreenReaderFocusable)
                val chipInfo = firstChip.createAccessibilityNodeInfo()
                assertTrue(chipInfo.isCheckable && chipInfo.isChecked)
                assertEquals(categories.first().label, chipInfo.text.toString())
                firstResult.performClick()
                assertEquals(place, selected)
                assertTrue("viewport ${w}x$h, scroll=${scroll.height}, root=${host.height}, content=${list.height}", scroll.height <= h / 2)
            }
            results.showSearchResults(listOf(place), query = "קפה בגין")
            render(host, 360, 640, "search-match")
        }
    }

    @Test fun dockedResultsLeaveMapVisibleAndKeepRowsUsable() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val c = controller.get()
            val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val scroll = ResultsViewport(c).apply { setContent(list) }
            val host = FrameLayout(c).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(scroll, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM).apply {
                    setMargins(12, 100, 12, 8)
                })
            }
            val results = ResultsListView(scroll, list, Fonts(c.assets))
            val place = Place(1, "בית קפה", "cafe", "תל אביב", "דרך בגין", null, null, 32.0, 34.0, 300.0)
            val places = (1..20).map { place.copy(id = it.toLong()) }
            var selected: Place? = null
            results.showSearchResults(places) { selected = it }
            assertFalse(results.content.docksToMap(passive = false))
            assertTrue(list.getChildAt(0).isClickable)
            results.setDocked(results.content.docksToMap(passive = true))
            assertEquals("20 תוצאות", scroll.heading.text)
            for ((w, h) in listOf(360 to 640, 640 to 360)) {
                render(host, w, h, "map-results-sheet")
                assertEquals(h - 8, scroll.bottom)
                assertTrue(scroll.top > 100)
                assertTrue(scroll.height <= h * 2 / 5)
                assertTrue(scroll.canScrollVertically(1))
            }
            val handle = scroll.getChildAt(0)
            handle.performClick()
            render(host, 320, 560, "expanded-results")
            assertEquals(ResultsViewport.Stage.FULL, scroll.stage)
            assertTrue(scroll.height > 560 * 2 / 5 && scroll.top > 100)
            handle.performClick()
            render(host, 320, 560, "collapsed-results")
            assertEquals(ResultsViewport.Stage.PEEK, scroll.stage)
            assertEquals(c.dp(48), scroll.height)
            handle.performClick()
            render(host, 320, 560, "half-results")
            assertEquals(ResultsViewport.Stage.HALF, scroll.stage)
            list.getChildAt(0).performClick()
            assertEquals(place, selected)
            results.showHistory(listOf("חיפוש קודם"))
            assertFalse(results.content.docksToMap(passive = true))
            results.setDocked(false)
            assertFalse(results.isDocked)
        }
    }

    @Test fun firstRunButtonsKeepTargetsAndDoNothingBeforeATap() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val c = controller.get()
            c.resources.configuration.fontScale = 2f
            @Suppress("DEPRECATION")
            c.resources.displayMetrics.scaledDensity = c.resources.displayMetrics.density * 2f
            val fonts = Fonts(c.assets)
            var confirm = 0
            var options = 0
            val prompt = c.buildDownloadPrompt(fonts, { confirm++ }, { options++ })
            val host = FrameLayout(c).apply {
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(prompt, FrameLayout.LayoutParams(-1, -2, android.view.Gravity.CENTER))
            }
            c.setContentView(host)
            render(host, 360, 640, "first-run-large-text")
            assertEquals(0, confirm + options)
            for (i in 2..3) {
                val action = prompt.getChildAt(i) as TextView
                assertTrue(action.height >= c.dp(48) && action.text.isNotBlank())
                assertTrue(action.layout.height <= action.height - action.totalPaddingTop - action.totalPaddingBottom)
                action.performClick()
            }
            assertEquals(1, confirm)
            assertEquals(1, options)
        }
    }
}
