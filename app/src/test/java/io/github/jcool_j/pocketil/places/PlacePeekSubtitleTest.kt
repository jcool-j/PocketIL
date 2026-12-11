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
import io.github.jcool_j.pocketil.data.Geo
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The peek line under the place title: Google-style "קטגוריה · מרחק". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacePeekSubtitleTest {

    private val place = Place(7, "בית קפה בשדרה", "cafe", "תל אביב", "הרצל 14", "03-5551234",
        "Mo-Fr 08:00-17:00", 32.0, 34.0, 100.0)

    private fun texts(root: View): List<String> = when (root) {
        is ViewGroup -> (0 until root.childCount).flatMap { texts(root.getChildAt(it)) }
        is TextView -> listOf(root.text.toString())
        else -> emptyList()
    }

    private fun render(context: Activity, sheet: PlaceBottomSheet, name: String): List<String> {
        val card = sheet.buildView()
        val host = FrameLayout(context).apply {
            setBackgroundColor(Color.rgb(225, 232, 218))
            addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(12, 0, 12, 16) })
        }
        context.setContentView(host)
        repeat(4) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            host.forceLayout()
            host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 360, 640)
        }
        val bmp = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bmp))
        val out = File("build/outputs/ui-screenshots/$name.png")
        out.parentFile!!.mkdirs()
        out.outputStream().use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        return texts(card)
    }

    @Test fun peekShowsCategoryAndDistanceWhenRefPointKnown() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            sheet.refPoint = { org.maplibre.android.geometry.LatLng(32.01, 34.0) }
            sheet.buildView()
            sheet.showPlace(place)
            val all = render(context, sheet, "place-peek-distance")
            val meters = Geo.distanceMeters(32.01, 34.0, 32.0, 34.0)
            val expected = "בית קפה · ${Geo.distanceText(meters)}"
            assertTrue("expected subtitle '$expected' in $all", all.any { it == expected })
            // The address keeps its own detail row, not the peek line.
            assertTrue(all.any { it.contains("הרצל 14") })
        }
    }

    @Test fun peekFallsBackToAddressWithoutRefPoint() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            sheet.buildView()
            sheet.showPlace(place)
            val all = render(context, sheet, "place-peek-no-distance")
            assertTrue(all.any { it == "בית קפה · הרצל 14, תל אביב" })
        }
    }

    @Test fun droppedPointShowsVicinityThenFallsBackToCoordinates() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            sheet.buildView()
            sheet.showPoint(org.maplibre.android.geometry.LatLng(32.0, 34.0))
            val all = render(context, sheet, "point-vicinity")
            val coords = "32.00000, 34.00000"
            assertTrue(all.any { it == coords })
            sheet.updatePointVicinity("ליד הרצל 14, תל אביב")
            assertTrue(texts(sheet.buildView()).any { it == "ליד הרצל 14, תל אביב" })
            sheet.updatePointVicinity(null)
            assertTrue(texts(sheet.buildView()).any { it == coords })
            // Ignored while a real business is shown.
            sheet.showPlace(place)
            sheet.updatePointVicinity("ליד לא רלוונטי")
            assertFalse(texts(sheet.buildView()).any { it == "ליד לא רלוונטי" })
        }
    }

    @Test fun actionPillsMeet48dpTouchTarget() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            sheet.onRouteTo = {}
            sheet.buildView()
            sheet.showPlace(place)
            val card = sheet.buildView()
            val host = FrameLayout(context).apply { addView(card) }
            context.setContentView(host)
            repeat(3) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 360, 640)
            }
            fun pills(v: View): List<View> = when (v) {
                is ViewGroup -> listOf(v) + (0 until v.childCount).flatMap { pills(v.getChildAt(it)) }
                else -> listOf(v)
            }
            val route = pills(card).filterIsInstance<TextView>().first { it.text.toString() == "מסלול" }
            val d = context.resources.displayMetrics.density
            assertTrue("route pill height ${route.height} < 48dp", route.height >= 48 * d - 0.5)
        }
    }
}
