package io.github.jcool_j.pocketil.places

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PointActionsTest {
    private fun labels(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun droppedPointCanBeRoutedToAndSaved() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            val card = sheet.buildView()
            val host = FrameLayout(context).apply {
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(12, 0, 12, 16) })
            }
            context.setContentView(host)
            val point = LatLng(32.0853, 34.7818)
            var routed: Place? = null
            var saved: Place? = null
            sheet.onRouteTo = { routed = it }
            sheet.onSaveToggle = { p -> saved = p; true }
            sheet.isSaved = { false }
            sheet.showPoint(point)
            repeat(4) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 360, 640)
            }
            val texts = labels(card)
            assertEquals("נקודה במפה", texts.first { it.textSize > 20f }.text.toString())
            val route = texts.firstOrNull { it.text.toString() == "מסלול" }
            val save = card.descendants.firstOrNull { it.isShown && it.contentDescription == "שמירת מקום" }
            assertNotNull("route button must be offered for a dropped point", route)
            assertNotNull("save button must be offered for a dropped point", save)
            val call = texts.first { it.text.toString() == "חיוג" }
            assertEquals("a bare point has no phone to call", View.GONE, call.visibility)
            assertEquals(View.VISIBLE, route!!.visibility)
            assertEquals(View.VISIBLE, save!!.visibility)
            route.performClick()
            assertNotNull(routed)
            assertEquals(point.latitude, routed!!.lat, 1e-9)
            assertEquals(point.longitude, routed!!.lon, 1e-9)
            assertTrue("synthetic point ids must not collide with DB ids", routed!!.id < 0)
            assertEquals("נקודה במפה", routed!!.name)
            save.performClick()
            assertEquals(routed!!.id, saved!!.id)
            assertTrue(save.isSelected)
            assertEquals("הסרה מהמקומות השמורים", save.contentDescription)
            // The id is deterministic per coordinate cell and distinct per cell.
            val again = sheet.pointPlace(LatLng(32.0853, 34.7818))
            val other = sheet.pointPlace(LatLng(32.0853, 34.7819))
            assertEquals(routed!!.id, again.id)
            assertNotEquals(routed!!.id, other.id)
            val bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/point-actions.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
