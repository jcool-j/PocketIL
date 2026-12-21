package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.jcool_j.pocketil.data.AppUpdateState
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsHistoryTest {
    @Test fun clearSearchHistoryRowInvokesCallback() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            var cleared = 0
            val panel = SettingsPanel(context, Fonts(context.assets), ScreenState(),
                statusText = { "מוכן" },
                onDownload = {}, onImportPack = {}, onDelete = {},
                onClearSearchHistory = { cleared++ })
            val view = panel.buildView()
            val host = FrameLayout(context).apply {
                setBackgroundColor(Color.WHITE)
                addView(view, FrameLayout.LayoutParams(-1, -1))
            }
            context.setContentView(host)
            panel.open()
            host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 360, 640)
            fun texts(view: View): List<TextView> = when (view) {
                is TextView -> listOf(view)
                is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
                else -> emptyList()
            }
            val row = texts(view).first { it.text.toString() == "ניקוי היסטוריית חיפוש" }
            var target: View? = row
            while (target != null && !target.isClickable && !target.hasOnClickListeners()) target = target.parent as? View
            assertNotNull("settings row must be clickable", target)
            target!!.performClick()
            assertEquals(1, cleared)
            val bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/settings-history-row.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test fun distributionWithoutAppUpdaterStillOffersMapPackDownloadAndImport() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            var downloads = 0
            var imports = 0
            val panel = SettingsPanel(context, Fonts(context.assets), ScreenState(), { "מוכן" },
                { downloads++ }, { imports++ }, {})
            val view = panel.buildView()
            context.setContentView(view)
            panel.open()
            fun children(v: View): List<View> = listOf(v) + if (v is ViewGroup)
                (0 until v.childCount).flatMap { children(v.getChildAt(it)) } else emptyList()
            fun texts() = children(view).filterIsInstance<TextView>()
            fun click(label: String) {
                val title = texts().single { it.text == label }
                val row = generateSequence(title as View) { it.parent as? View }.first { it.isClickable }
                assertTrue(row.performClick())
            }
            assertFalse(texts().any { it.text == "עדכון אפליקציה" })
            click("מפות ונתוני אופליין")
            click("הורדת חבילת הנתונים")
            click("ייבוא חבילה מהמכשיר")
            assertEquals(1, downloads)
            assertEquals(1, imports)
        }
    }

    @Test fun appUpdateProgressChangesInPlaceAndCannotBeStartedTwice() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            var updates = 0
            var state = AppUpdateState()
            val panel = SettingsPanel(context, Fonts(context.assets), ScreenState(), { "מוכן" },
                {}, {}, {}, onCheckAppUpdate = { updates++ }, appUpdateState = { state })
            val view = panel.buildView()
            context.setContentView(view)
            panel.open()
            fun children(v: View): List<View> = listOf(v) + if (v is ViewGroup)
                (0 until v.childCount).flatMap { children(v.getChildAt(it)) } else emptyList()
            val update = children(view).filterIsInstance<TextView>().single { it.text == "עדכון אפליקציה" }
            val row = generateSequence(update as View) { it.parent as? View }.first { it.isClickable }
            val bar = children(view).filterIsInstance<ProgressBar>().single()
            assertEquals(View.GONE, bar.visibility)
            row.performClick()
            assertEquals(1, updates)
            state = AppUpdateState("מוריד עדכון", "51%", busy = true, progress = 51)
            panel.refreshMain()
            assertFalse(row.isEnabled)
            assertEquals(View.VISIBLE, bar.visibility)
            assertEquals(51, bar.progress)
            state = AppUpdateState("התקנת העדכון", waiting = true)
            panel.refreshMain()
            assertTrue(row.isEnabled)
            assertEquals("התקנת העדכון", update.text.toString())
            assertEquals(View.GONE, bar.visibility)
        }
    }
}
