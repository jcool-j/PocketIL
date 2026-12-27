package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.os.Looper
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.data.OfflineFiles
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
@Config(sdk = [26, 33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineFilesTest {
    @Test fun settingsShowsOnlyPresentFilesAndUpdatesWithoutDownloading() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val activity = c.get()
            val local = File(activity.cacheDir, "test-offline").apply { mkdirs() }
            var downloads = 0
            var imports = 0
            val panel = SettingsPanel(activity, Fonts(activity.assets), ScreenState(),
                { OfflineFiles.read(local, " data-7 ") }, { downloads++ }, { imports++ }, { fail() })
            val root = panel.buildView()
            activity.setContentView(root)
            fun layout() {
                shadowOf(Looper.getMainLooper()).idle()
                root.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(568, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 320, 568)
            }
            fun text(part: String) = root.descendants.filterIsInstance<TextView>()
                .first { it.isShown && it.text.contains(part) }
            fun row(part: String) = generateSequence(text(part) as View) { it.parent as? View }.first { it.isClickable }
            panel.openOfflineData()
            layout()
            text("מפה · חסרה")
            text("מאגר עסקים · חסר")
            text("נתוני ניווט · חסרים")
            assertFalse(root.descendants.filterIsInstance<TextView>().any { it.isShown && it.text.contains("data-7") })
            File(local, "israel_directory.db").writeBytes(ByteArray(5000))
            File(local, "israel_map.pmtiles").writeBytes(ByteArray(0))
            panel.refreshStatus()
            layout()
            text("ק״ב")
            text("מפה · חסרה")
            assertEquals(1, OfflineFiles.read(local, null).count)
            File(local, "israel_map.pmtiles").writeBytes(ByteArray(200))
            File(local, "israel_routing").mkdirs()
            File(local, "israel_routing/properties").writeText("fixture")
            panel.refreshStatus()
            layout()
            text("בתים")
            text("data-7")
            text("נתוני ניווט · במכשיר")
            assertEquals(3, OfflineFiles.read(local, null).count)
            assertEquals(0, downloads + imports)
            val download = row("הורדת חבילת הנתונים")
            val load = row("ייבוא חבילה")
            val delete = row("מחיקת הנתונים")
            download.performClick()
            assertEquals(1, downloads)
            panel.setProgress(true, "מפה", 42)
            layout()
            assertFalse(download.isEnabled || load.isEnabled || delete.isEnabled)
            val progress = root.descendants.filterIsInstance<ProgressBar>().single { it.isShown }
            assertEquals(42, progress.progress)
            panel.setProgress(true, "מפה", 100)
            assertTrue(progress.isIndeterminate)
            panel.setTransferError("העברה נכשלה")
            panel.setProgress(false, null, 0)
            layout()
            text("העברה נכשלה")
            assertTrue(download.isEnabled && load.isEnabled && delete.isEnabled)
            load.performClick()
            assertEquals(1, imports)
            panel.setImportInProgress(true)
            assertFalse(delete.isEnabled)
            panel.setImportInProgress(false)
            assertTrue(delete.isEnabled)
            panel.back()
            layout()
            text("מפה, עסקים וניווט במכשיר")
            assertEquals(1, downloads)
            assertEquals(1, imports)
        }
    }
}
