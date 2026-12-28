package io.github.jcool_j.pocketil.ui

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.data.AppUpdateFiles
import io.github.jcool_j.pocketil.data.AppUpdater
import io.github.jcool_j.pocketil.data.OfflineFiles
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlertDialog

/** Exercise the Settings row and the real updater, keeping network and APK
 * operations outside the test. AppUpdateFilesTest checks the release parser. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-night-mdpi",
    shadows = [UpdateConsentTest.LocalFiles::class])
class UpdateConsentTest {
    @Implements(value = AppUpdateFiles::class, isInAndroidSdk = false)
    internal class LocalFiles {
        val universal = AppUpdateFiles.Asset("fixture/universal", 32L * 1024 * 1024, "a".repeat(64))
        var release = AppUpdateFiles.Release("99.0", 999L, null, universal)
        val attempts = mutableListOf<AppUpdateFiles.Asset>()

        @Implementation suspend fun recover(context: Context): File? = null
        @Implementation suspend fun latest(): AppUpdateFiles.Release = release

        @Implementation suspend fun download(context: Context, release: AppUpdateFiles.Release,
                                               asset: AppUpdateFiles.Asset, progress: suspend (Int) -> Unit): File {
            attempts += asset
            throw IOException("Simulated offline transfer")
        }
    }

    @Test fun cancellationAndAChangedUniversalAssetRequireNewConsent() {
        // Fail before clicking anything if the test double was not installed.
        val files = Shadow.extract<LocalFiles>(AppUpdateFiles)
        assertNotNull(files)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            lateinit var panel: SettingsPanel
            val updater = AppUpdater(activity, { fail("Unexpected installer") }) { panel.refreshMain() }
            panel = SettingsPanel(activity, Fonts(activity.assets), ScreenState(), { OfflineFiles() },
                { fail("Data download") }, { fail("Data import") }, { fail("Data delete") },
                onCheckAppUpdate = { updater.check(silent = false) }, appUpdateState = { updater.state })
            val root = panel.buildView()
            activity.setContentView(root)
            panel.open()
            fun idle() = shadowOf(Looper.getMainLooper()).idle()
            fun tapUpdate() {
                idle()
                val title = root.descendants.filterIsInstance<TextView>().single { it.isShown && it.text == updater.state.title }
                assertTrue(generateSequence(title as View) { it.parent as? View }.first { it.isClickable }.performClick())
                idle()
            }
            fun offer() = checkNotNull(ShadowAlertDialog.getLatestAlertDialog()).also {
                assertTrue(it.isShowing)
                assertEquals(View.LAYOUT_DIRECTION_RTL, it.window!!.decorView.layoutDirection)
                assertEquals("הורדה", it.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            }

            updater.check(silent = true)
            idle()
            assertTrue(updater.state.waiting)
            assertTrue(files.attempts.isEmpty())
            assertNull(ShadowAlertDialog.getLatestAlertDialog())
            tapUpdate()
            offer().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            idle()
            assertTrue(files.attempts.isEmpty())

            tapUpdate()
            val first = offer()
            val replacement = files.universal.copy(digest = "b".repeat(64))
            files.release = files.release.copy(universal = replacement)
            first.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            idle()
            assertTrue(files.attempts.isEmpty())
            assertTrue(updater.state.waiting)
            // The rolling release changed. Require a fresh explicit click.
            if (ShadowAlertDialog.getLatestAlertDialog()?.isShowing != true) tapUpdate()
            offer().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            idle()
            assertEquals(listOf(replacement), files.attempts)
            assertTrue(updater.state.error)

            val exact = files.universal.copy(url = "fixture/arm64-v8a")
            files.release = files.release.copy(asset = exact, universal = null)
            tapUpdate()
            assertEquals(listOf(replacement, exact), files.attempts)
            assertFalse(ShadowAlertDialog.getLatestAlertDialog().isShowing)
            updater.close()
        }
    }
}
