package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.SavedStore
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedMapTest {
    private class Scene(val activity: Activity) {
        val store = SavedStore(activity)
        val file = File(activity.filesDir, "saved_places.json")
        val selected = mutableListOf<Place>()
        val panel = SavedPanel(activity, Fonts(activity.assets), store, onOpen = { selected.add(it) },
            refPoint = { LatLng(32.08, 34.78) })
        val root = FrameLayout(activity).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(panel.buildView(), FrameLayout.LayoutParams(-1, -1))
        }
        val list get() = panel.panel.descendants.filterIsInstance<ListView>().single()
        init {
            activity.setContentView(root)
            panel.panel.setPadding(0, 0, 0, 66)
            for (i in 1L..9L) store.toggle(Place(i, "מקום $i", "cafe", "עיר", null, null, null,
                32.08 + i * .001, 34.78, 0.0))
            panel.open()
        }
        fun layout(w: Int = 360, h: Int = 640) {
            panel.placeInHost(w, h)
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, h)
        }
        fun action(name: String): View = panel.panel.descendants.first {
            it.isShown && (it.contentDescription == name || (it as? TextView)?.text == name)
        }
    }

    private fun verify(block: Scene.() -> Unit) {
        Robolectric.buildActivity(Activity::class.java).setup().use { Scene(it.get()).block() }
    }

    @Test fun sortAndReturnKeepTheAnchorAndOriginalFile() = verify {
        val original = file.readText()
        layout()
        assertTrue(panel.exposesMap && panel.panel.top >= 200)
        assertEquals(1L, panel.shownPlace(0).id)
        action("לפי מרחק").performClick()
        layout()
        assertEquals(9L, panel.shownPlace(0).id)
        list.setSelectionFromTop(4, -7)
        layout()
        val before = list.firstVisiblePosition
        val top = list.getChildAt(0).top
        assertTrue(before > 0)
        val restore = panel.pauseForPlace()
        restore()
        layout()
        assertEquals(before, list.firstVisiblePosition)
        assertEquals(top, list.getChildAt(0).top)
        assertEquals(9L, panel.shownPlace(0).id)
        assertEquals(original, file.readText())
        action("הרחבת רשימת השמורים").performClick()
        layout()
        assertEquals(0, panel.panel.top)
        panel.back()
        layout()
        assertTrue(panel.exposesMap && panel.isOpen)
        panel.back()
        assertFalse(panel.isOpen)
    }

    @Test fun cancelRemovalKeepsEveryPlaceAndUnreadableFileClearsDisplayOnly() = verify {
        layout()
        panel.panel.descendants.first { it.isShown && it.contentDescription?.startsWith("הסרת ") == true }
            .performClick()
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        assertEquals(9, store.list().size)
        file.writeText("[{")
        panel.refresh()
        layout()
        assertEquals(0, panel.shownCount)
        assertFalse(panel.exposesMap)
        assertEquals("[{", file.readText())
    }

    @Config(qualifiers = "iw-rIL-ldrtl-w640dp-h360dp-land-night-mdpi")
    @Test fun rtlWideListLeavesHalfForPinsAndUsesStableRows() = verify {
        layout(640, 360)
        assertEquals(320, panel.sideWidth)
        assertEquals(320, panel.panel.left)
        assertTrue(list.adapter.hasStableIds())
        panel.panel.descendants.first { it.isShown && it.contentDescription?.contains("מקום 1") == true }
            .performClick()
        assertEquals(1L, selected.single().id)
    }
}
