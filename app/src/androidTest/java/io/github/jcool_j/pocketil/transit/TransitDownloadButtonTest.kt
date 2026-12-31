package io.github.jcool_j.pocketil.transit

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jcool_j.pocketil.MainActivity
import io.github.jcool_j.pocketil.ui.SettingsPanel
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Taps the real download row in the real app UI on a device or emulator, with
 * the real ministry feed and the real walking graph, and captures the screen
 * before, during and after. Nothing here reaches into the installer: the button
 * the user presses is the one that runs.
 *
 * Run with:
 *   adb shell am instrument -w -e class \
 *     io.github.jcool_j.pocketil.transit.TransitDownloadButtonTest \
 *     io.github.jcool_j.pocketil.test/androidx.test.runner.AndroidJUnitRunner
 */
class TransitDownloadButtonTest {

    private val log = StringBuilder()
    private val shots = ArrayList<File>()

    private fun note(line: String) {
        log.append(line).append('\n')
    }

    @Test
    fun theDownloadRowBuildsAndInstallsTheRealPack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val external = context.getExternalFilesDir(null) ?: context.filesDir
        try {
            val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            instrumentation.waitForIdleSync()
            SystemClock.sleep(3_000)

            val settings = settingsPanel(activity)
            instrumentation.runOnMainSync { settings.openOfflineData() }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(1_500)

            // The transit controls live on their own settings page, one row in
            // from the offline data page: open it the way a person would.
            val transitPage = clickableRow(activity, "ניווט ותחבורה ציבורית")
            instrumentation.runOnMainSync { transitPage.performClick() }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(1_500)

            val detail = transitDetail(activity)
            note("before: " + detail)
            assertTrue("the transit row does not start out uninstalled: " + detail +
                " | screen: " + snapshot(activity).joinToString(" / "),
                detail.contains("לא מותקן"))
            shot(instrumentation, external, "transit-01-transit-page.png")

            val row = clickableRow(activity, "הורדה ועיבוד של נתוני התחבורה")
            note("tap: " + textOf(row))
            val started = System.currentTimeMillis()
            instrumentation.runOnMainSync { row.performClick() }

            var progressShot = false
            var installed = false
            var failure: String? = null
            var lastNote = ""
            val deadline = System.currentTimeMillis() + 40 * 60_000
            while (System.currentTimeMillis() < deadline) {
                SystemClock.sleep(2_000)
                instrumentation.waitForIdleSync()
                val lines = snapshot(activity)
                val current = lines.firstOrNull { it.startsWith("בהורדה") || it.startsWith("בונה") ||
                    it.startsWith("בודק") || it.startsWith("מוריד") || it.startsWith("מתחיל") ||
                    it.startsWith("מסיים") } ?: ""
                if (current.isNotEmpty() && current != lastNote) {
                    lastNote = current
                    note("progress: " + current)
                }
                if (!progressShot && current.isNotEmpty()) {
                    shot(instrumentation, external, "transit-02-download-progress.png")
                    progressShot = true
                }
                failure = lines.firstOrNull { it.startsWith("הפעולה נכשלה") }
                if (failure != null) break
                val detailNow = lines.firstOrNull { it.startsWith("מותקן") || it.startsWith("לא מותקן") }
                if (detailNow != null && detailNow.startsWith("מותקן")) {
                    installed = true
                    note("after: " + detailNow)
                    break
                }
            }
            val seconds = (System.currentTimeMillis() - started) / 1000
            if (failure != null) {
                note("FAILED after " + seconds + "s: " + failure)
                shot(instrumentation, external, "transit-03-failed.png")
            } else {
                note("installed in " + seconds + "s")
                shot(instrumentation, external, "transit-03-installed.png")
            }
            assertTrue("the app reported a failure: " + failure, failure == null)
            assertTrue("the pack never showed as installed in the UI", installed)
            note("PASSED")
        } catch (error: Throwable) {
            note("FAILED: " + (error.message ?: error.javaClass.name))
            throw error
        } finally {
            File(external, "transit-download-button.log").writeText(log.toString())
            shots.forEach { note("screenshot: " + it.name + " " + it.length() + " bytes") }
            File(external, "transit-download-button.log").writeText(log.toString())
        }
    }

    private fun settingsPanel(activity: Activity): SettingsPanel {
        val field = MainActivity::class.java.getDeclaredField("settings").apply { isAccessible = true }
        return field.get(activity) as SettingsPanel
    }

    private fun transitDetail(activity: Activity): String =
        snapshot(activity).firstOrNull { it.startsWith("מותקן") || it.startsWith("לא מותקן") || it.startsWith("הפעולה נכשלה") }
            ?: "no transit status line on screen"

    private fun textOf(view: View): String = when (view) {
        is TextView -> view.text.toString()
        is ViewGroup -> (0 until view.childCount).joinToString(" ") { textOf(view.getChildAt(it)) }
        else -> ""
    }

    private fun snapshot(activity: Activity): List<String> = ArrayList<String>().also { out ->
        collect(activity.window.decorView, out)
    }

    private fun collect(view: View, out: MutableList<String>) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) view.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index), out)
    }

    /** The real row the user taps: the clickable ancestor of its title. */
    private fun clickableRow(activity: Activity, title: String): View {
        var found: View? = null
        fun walk(view: View) {
            if (found != null || view.visibility != View.VISIBLE) return
            if (view is TextView && view.text.toString() == title) {
                var candidate: View? = view
                while (candidate != null && !candidate.isClickable) candidate = candidate.parent as? View
                found = candidate ?: view
                return
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) walk(view.getChildAt(index))
        }
        walk(activity.window.decorView)
        return checkNotNull(found) { "the transit download row is not on screen" }
    }

    private fun shot(instrumentation: Instrumentation, folder: File, name: String) {
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot()) { "no screenshot" }
        val file = File(folder, name)
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        image.recycle()
        shots.add(file)
    }
}
