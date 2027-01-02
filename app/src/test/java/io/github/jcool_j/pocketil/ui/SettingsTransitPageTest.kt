package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.jcool_j.pocketil.data.OfflineFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h640dp-mdpi")
class SettingsTransitPageTest {

    private fun children(v: View): List<View> = listOf(v) + if (v is ViewGroup)
        (0 until v.childCount).flatMap { children(v.getChildAt(it)) } else emptyList()

    @Test fun transitRowOpensTheTransitPage() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            var imports = 0
            val panel = SettingsPanel(context, Fonts(context.assets), ScreenState(), { OfflineFiles() },
                {}, {}, {},
                transitStatus = { TransitPanelStatus(false, null, null, 0) },
                onTransitImport = { imports++ })
            val view = panel.buildView()
            context.setContentView(view)
            panel.open()

            val title = children(view).filterIsInstance<TextView>().single { it.text == "ניווט ותחבורה ציבורית" }
            val row = generateSequence(title as View) { it.parent as? View }.first { it.isClickable }
            row.performClick()

            val texts = children(view).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("transit page did not open: $texts", texts.any { it == "מצב נתוני התחבורה" })
            assertTrue("the page still offers a download: $texts",
                texts.none { it.contains("הורדה ועיבוד") })
            assertTrue("import action missing: $texts",
                texts.any { it == "ייבוא חבילת תחבורה מקובץ" })
            val import = children(view).filterIsInstance<TextView>()
                .first { it.text.toString() == "ייבוא חבילת תחבורה מקובץ" }
            generateSequence(import as View) { it.parent as? View }
                .first { it.isClickable }.performClick()
            assertEquals(1, imports)
        }
    }

    @Test fun aFailureStaysVisibleAfterThePageRefreshes() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val panel = SettingsPanel(context, Fonts(context.assets), ScreenState(), { OfflineFiles() },
                {}, {}, {},
                transitStatus = { TransitPanelStatus(false, null, null, 0) })
            val view = panel.buildView()
            context.setContentView(view)
            panel.open()
            val title = children(view).filterIsInstance<TextView>().single { it.text == "ניווט ותחבורה ציבורית" }
            generateSequence(title as View) { it.parent as? View }.first { it.isClickable }.performClick()

            panel.setTransitError("הפעולה נכשלה בשלב \"בונה את לוחות הזמנים\": missing or unexpected pack components")
            panel.refreshTransit()
            val texts = children(view).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("the failure was wiped by the refresh: $texts",
                texts.any { it.startsWith("הפעולה נכשלה בשלב") })
        }
    }
}
