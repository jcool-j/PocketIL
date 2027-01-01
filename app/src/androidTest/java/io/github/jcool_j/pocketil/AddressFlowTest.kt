package io.github.jcool_j.pocketil

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.places.PlaceBottomSheet
import org.junit.Test

/** Runs after the unmodified legacy fixture tests, with synthetic address rows. */
class AddressFlowTest {
    private val driver = InstrumentationRegistry.getInstrumentation()

    private fun await(label: String, condition: () -> Boolean) {
        repeat(120) {
            var done = false
            driver.runOnMainSync { done = condition() }
            if (done) return
            SystemClock.sleep(100)
        }
        error("Timed out waiting for $label")
    }

    @Test fun estimatedHouseNumberRemainsTheDestination() {
        val activity = driver.startActivitySync(Intent(driver.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try {
            val root = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
            fun field(name: String) = MainActivity::class.java.getDeclaredField(name).run {
                isAccessible = true
                get(activity)
            }
            await("directory") { root.hasWindowFocus() && (field("directory") as DirectoryDb).isOpen }
            driver.runOnMainSync {
                root.descendants.filterIsInstance<EditText>().first().apply {
                    requestFocus()
                    setText("המבחן 12")
                    onEditorAction(EditorInfo.IME_ACTION_SEARCH)
                }
            }
            fun choose(label: String) = await(label) {
                val text = root.descendants.filterIsInstance<TextView>().firstOrNull {
                    it.isShown && it.text.toString() == label && it.getGlobalVisibleRect(Rect())
                } ?: return@await false
                generateSequence<View>(text) { it.parent as? View }.first { it.isClickable }.performClick()
            }
            choose("מיקום משוער בין מספרי בתים ממופים")
            choose("מסלול ושמירה · מספר בית משוער")
            await("estimated destination card") {
                val shown = (field("placeCard") as PlaceBottomSheet).shownBusiness
                shown != null && shown.name.contains("מספר בית משוער") &&
                    shown.lat == 32.0802 && shown.lon == 34.7800 &&
                    root.descendants.any { it.isShown && it.contentDescription == "חישוב מסלול אופליין" }
            }
        } finally {
            driver.runOnMainSync { activity.finish() }
        }
    }
}
