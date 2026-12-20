package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedPanelDistanceTest {
    @Test fun unreadableOrUnwritableStoreDoesNotSilentlyReplaceSavedPlaces() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val store = SavedStore(context)
            val place = Place(1, "מקום", null, null, null, null, null, 32.0, 34.0, 0.0)
            val file = File(context.filesDir, "saved_places.json")
            file.delete()
            assertTrue(store.toggle(place))
            val original = file.readText()
            val blocker = File(context.filesDir, "saved_places.json.tmp")
            blocker.mkdir()
            File(blocker, "block").writeText("cannot write")
            try {
                assertThrows(java.io.IOException::class.java) { store.toggle(place.copy(id = 2)) }
                assertThrows(java.io.IOException::class.java) { store.remove(place.id) }
                assertEquals(original, file.readText())
                assertTrue(store.contains(place.id))
            } finally { blocker.deleteRecursively() }
            file.writeText("[{")
            try {
                assertThrows(java.io.IOException::class.java) { store.list() }
                assertThrows(java.io.IOException::class.java) { store.toggle(place) }
                assertThrows(java.io.IOException::class.java) { store.remove(place.id) }
                assertEquals("[{", file.readText())
            } finally { file.delete() }
        }
    }

    @Test fun savedPlacesSortByProximityAndShowDistance() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val store = SavedStore(context)
            // Newest first in the file: the far one was saved last.
            store.toggle(Place(1, "קרוב", "cafe", "תל אביב", null, null, null, 32.080, 34.780, 0.0))
            store.toggle(Place(2, "רחוק", "cafe", "חיפה", null, null, null, 32.794, 34.989, 0.0))
            assertEquals("רחוק", store.list().first().name)
            var ref = LatLng(32.081, 34.781)
            val panel = SavedPanel(context, Fonts(context.assets), store, onOpen = {},
                refPoint = { ref })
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
            assertEquals(2, panel.shownCount)
            assertEquals("קרוב", panel.shownPlace(0).name)
            assertEquals("רחוק", panel.shownPlace(1).name)
            fun texts(view: View): List<TextView> = when (view) {
                is TextView -> listOf(view)
                is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
                else -> emptyList()
            }
            val labels = texts(view).map { it.text.toString() }
            assertTrue(labels.any { it.startsWith("1") && it.contains("מ׳") || it.contains("ק״מ") })
            assertTrue(labels.any { it.contains("ק״מ") })
            val restore = panel.pauseForPlace()
            assertFalse(panel.isOpen)
            ref = LatLng(32.794, 34.989)
            restore()
            assertTrue(panel.isOpen)
            assertEquals("קרוב", panel.shownPlace(0).name)
            val bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/saved-panel-distance.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
