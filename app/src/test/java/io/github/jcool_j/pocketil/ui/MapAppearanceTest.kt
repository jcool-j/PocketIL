package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.map.MapStyleManager
import io.github.jcool_j.pocketil.map.OfflineMapCredits
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-mdpi")
class MapAppearanceTest {
    private fun themed(night: Boolean, scale: Float = 1f): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(app.resources.configuration).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or
                (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            fontScale = scale
        }
        return ContextThemeWrapper(app.createConfigurationContext(configuration), R.style.Theme_PocketIL)
    }

    @Test @Config(sdk = [26, 33])
    fun textAndActionsContrastWithTheirSurfaces() {
        for (night in listOf(false, true)) {
            val c = themed(night)
            assertEquals(night, c.isNight)
            val p = c.palette
            fun check(foreground: Int, background: Int) {
                val ratio = ColorUtils.calculateContrast(foreground, background)
                assertTrue("contrast $ratio in night=$night", ratio >= 4.5)
            }
            for (bg in listOf(p.surface, p.menuSurface, p.accentSurface)) {
                check(p.textPrimary, bg)
                check(p.textSecondary, bg)
                check(p.accent, bg)
            }
            check(p.destructive, p.surface)
            check(p.destructive, p.menuSurface)
            check(p.onAccent, p.accent)
        }
    }

    @Test fun nightUsesTheSameOfflineSourcesAndLayerOrder() {
        val source = "pmtiles://file:///district.pmtiles"
        val day = JSONObject(MapStyleManager(themed(false)).buildStyleJson(source))
        val night = JSONObject(MapStyleManager(themed(true)).buildStyleJson(source))
        fun ids(json: JSONObject): List<String> {
            val layers = json.getJSONArray("layers")
            return List(layers.length()) { layers.getJSONObject(it).getString("id") }
        }
        assertEquals(ids(day), ids(night))
        assertEquals(ids(day).distinct(), ids(day))
        for (style in listOf(day, night)) {
            assertTrue(style.getString("glyphs").startsWith("asset://"))
            val vector = style.getJSONObject("sources").getJSONObject("israel")
            assertEquals(source, vector.getString("url"))
            // MapLibre parses URLSpan entries. Links are only opened on explicit tap.
            val html = android.text.Html.fromHtml(vector.getString("attribution"), android.text.Html.FROM_HTML_MODE_LEGACY)
            val links = html.getSpans(0, html.length, android.text.style.URLSpan::class.java)
            assertEquals(setOf("https://openmaptiles.org/", "https://www.openstreetmap.org/copyright"),
                links.map { it.url }.toSet())
            assertTrue(style.toString().contains("name:he"))
            vector.remove("attribution")
            assertFalse(style.toString().contains("https:"))
            val background = style.getJSONArray("layers").getJSONObject(0).getJSONObject("paint")
                .getString("background-color")
            assertEquals(style === night, ColorUtils.calculateLuminance(Color.parseColor(background)) < .1)
        }
    }

    @Test fun arterialClassesDifferByWidthAndColorInBothThemes() {
        fun groups(match: JSONArray) {
            assertEquals("match", match.getString(0))
            assertEquals("class", match.getJSONArray(1).getString(1))
            assertEquals(listOf("motorway", "trunk"), List(2) { match.getJSONArray(2).getString(it) })
            assertEquals("primary", match.getString(4))
        }
        for (night in listOf(false, true)) {
            val style = MapStyleManager(themed(night)).buildStyleJson("pmtiles://file:///roads.pmtiles")
            val layers = JSONObject(style).getJSONArray("layers")
            fun road(id: String) = (0 until layers.length()).map(layers::getJSONObject)
                .single { it.getString("id") == id }
            val fill = road("road-fill-major")
            val casing = road("road-casing-major")
            for (layer in listOf(fill, casing)) {
                assertEquals("transportation", layer.getString("source-layer"))
                assertEquals(5, layer.getInt("minzoom"))
                val paint = layer.getJSONObject("paint")
                val widths = paint.getJSONArray("line-width")
                assertEquals("interpolate", widths.getString(0))
                assertEquals("linear", widths.getJSONArray(1).getString(0))
                assertEquals("zoom", widths.getJSONArray(2).getString(0))
                for (i in 4 until widths.length() step 2) {
                    val stop = widths.getJSONArray(i)
                    groups(stop)
                    assertTrue(stop.getDouble(3) > stop.getDouble(5) && stop.getDouble(5) > stop.getDouble(6))
                }
                val colors = paint.getJSONArray("line-color")
                groups(colors)
                if (layer === fill) {
                    val values = listOf(3, 5, 6).map { colors.getString(it) }
                    if (!night) assertEquals(listOf("#fca94c", "#fdd663", "#ffffff"), values)
                    val labs = values.map { value ->
                        DoubleArray(3).also { ColorUtils.colorToLAB(Color.parseColor(value), it) }
                    }
                    // Regression guard on solid colors only. The emulator
                    // separately samples the rendered roads at three zooms.
                    labs.zipWithNext().forEach { (a, b) ->
                        assertTrue(ColorUtils.distanceEuclidean(a, b) >= 20)
                    }
                    assertTrue(if (night) labs[0][0] > labs[1][0] else labs[0][0] < labs[1][0])
                }
            }
            assertEquals(13, road("road-fill-minor").getInt("minzoom"))
        }
    }

    @Test fun incompletePmtilesMetadataKeepsExistingCreditsAndSupplementsOnlyMissingSources() {
        val entries = OfflineMapCredits.missingFrom(emptyList())
        assertEquals(listOf("© OpenMapTiles", "© OpenStreetMap contributors"), entries.map { it.title })
        assertEquals(listOf(entries[0]), OfflineMapCredits.missingFrom(listOf("OpenStreetMap", "Other")))
        assertEquals(listOf(entries[1]), OfflineMapCredits.missingFrom(listOf("© OpenMapTiles")))
        assertTrue(OfflineMapCredits.missingFrom(entries.map { it.title }).isEmpty())
    }

    @Test @Config(sdk = [26, 33])
    fun startupAndReturningFocusDoNotEnterSearch() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val host = activity.mapOverlayHost()
            val bar = MapSearchBar(activity, Fonts(activity.assets), {}, {})
            host.addView(bar)
            var entries = 0
            bar.input.setOnFocusChangeListener { _, focused -> if (focused) entries++ }
            activity.setContentView(host)
            assertTrue(host.requestFocus())
            assertTrue(host.restoreDefaultFocus())
            assertFalse(bar.input.hasFocus())
            assertEquals(0, entries)
            assertTrue(bar.input.requestFocus())
            assertTrue(bar.input.hasFocus())
            bar.input.clearFocus()
            assertTrue(host.restoreDefaultFocus())
            assertFalse(bar.input.hasFocus())
            assertEquals(1, entries)
        }
    }

    @Test fun widthPreservesWideMapAndNarrowInputRoom() {
        val c = themed(false)
        assertEquals(296, c.searchColumnWidth(320, false))
        assertEquals(336, c.searchColumnWidth(360, false))
        assertTrue(c.searchColumnWidth(640, true) in 272..320)
        assertEquals(400, c.searchColumnWidth(1280, true))
        assertEquals(480, c.searchColumnWidth(800, false))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun brandedShortcutMakesRoomForEditingAndAccessibleChips() {
        for (night in listOf(false, true)) for (scale in listOf(1f, 2f)) {
            val c = themed(night, scale)
            val fonts = Fonts(c.assets)
            var opened = false
            val bar = MapSearchBar(c, fonts, {}, { opened = true })
            val chips = CategoryChipsView(c, fonts).apply {
                setCategories(listOf(
                    CategoryChipsView.Category("מסעדות", setOf("restaurant"), R.drawable.ic_category_restaurant),
                    CategoryChipsView.Category("בתי קפה", setOf("cafe"), R.drawable.ic_category_coffee),
                    CategoryChipsView.Category("תחנות דלק", setOf("fuel"), R.drawable.ic_category_fuel),
                ))
            }
            val host = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(12, 8, 12, 8)
                setBackgroundColor(c.palette.menuSurface)
                addView(bar)
                addView(chips.view)
            }
            host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            host.layout(0, 0, 320, host.measuredHeight)
            val shortcut = bar.children.first { it.contentDescription == "מפות ונתוני אופליין" }
            assertEquals(48, shortcut.width)
            assertEquals(48, shortcut.height)
            assertTrue(bar.input.width >= 160)
            assertTrue(bar.input.height >= 48)
            assertTrue((chips.view.getChildAt(0) as LinearLayout).children.all { it.height >= 48 })
            val bitmap = Bitmap.createBitmap(320, host.height, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/home-field-night-$night-$scale.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            shortcut.performClick()
            assertTrue(opened)
            bar.setEditing(true)
            assertEquals(View.GONE, shortcut.visibility)
            assertEquals("חזרה למפה", bar.getChildAt(0).contentDescription)
            bar.input.setText("סופר")
            bar.setEditing(false)
            assertEquals(View.GONE, shortcut.visibility)
            bar.input.text.clear()
            assertEquals(View.VISIBLE, shortcut.visibility)
        }
    }
}
