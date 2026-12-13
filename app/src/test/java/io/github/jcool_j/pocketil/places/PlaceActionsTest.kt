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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceActionsTest {
    @Test fun transitIsHiddenUntilEnabledAndDoesNotReplaceTheCarAction() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val ctx = controller.get()
            val sheet = PlaceBottomSheet(ctx,Fonts(ctx.assets))
            val card = sheet.buildView()
            ctx.setContentView(card)
            val place = Place(1,"יעד בדיקה","cafe","ספריה",null,null,null,32.0,34.0,100.0)
            var car: Place? = null
            var transit: Place? = null
            sheet.onRouteTo = { car = it }
            sheet.showPlace(place)
            fun button(view: View,text: String): TextView? = when (view) {
                is TextView -> view.takeIf { it.text.toString() == text }
                is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { button(view.getChildAt(it),text) }
                else -> null
            }
            val publicTransit = checkNotNull(button(card,"תחבורה ציבורית"))
            assertEquals(View.GONE,publicTransit.visibility)
            sheet.onTransitRouteTo = { transit = it }
            assertEquals(View.VISIBLE,publicTransit.visibility)
            publicTransit.performClick()
            assertEquals(place,transit)
            assertNull(car)
            checkNotNull(button(card,"מסלול")).performClick()
            assertEquals(place,car)
            sheet.onTransitRouteTo = null
            assertEquals(View.GONE,publicTransit.visibility)
        }
    }

    @Test fun routeAndExternalNavigationHaveDistinctReadableLabels() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            @Suppress("DEPRECATION")
            context.resources.displayMetrics.scaledDensity = 2f
            context.resources.configuration.fontScale = 2f
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            val card = sheet.buildView()
            val host = FrameLayout(context).apply {
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(12, 0, 12, 16) })
            }
            context.setContentView(host)
            val place = Place(1, "בית קפה בשדרה", "cafe", "תל אביב", "הרצל 14", null, null, 32.0, 34.0, 100.0)
            var internal: Place? = null
            sheet.onRouteTo = { internal = it }
            sheet.showPlace(place)
            repeat(4) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 320, 640)
            }
            fun labels(view: View): List<TextView> = when (view) {
                is TextView -> listOf(view)
                is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
                else -> emptyList()
            }
            val route = labels(card).first { it.text.toString() == "מסלול" }
            val external = labels(card).first { it.text.toString() == "ניווט חיצוני" }
            assertNotEquals(route.contentDescription, external.contentDescription)
            assertEquals(route.height, external.height)
            for (button in listOf(route, external)) {
                assertTrue(button.height >= 48 && button.width >= 48)
                assertEquals(button.text.length, button.layout.getLineEnd(button.layout.lineCount - 1))
            }
            assertNull(internal)
            route.performClick()
            assertEquals(place, internal)
            assertNull(shadowOf(context).nextStartedActivity)
            external.performClick()
            val intent = shadowOf(context).nextStartedActivity
            assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
            assertEquals("geo", intent.data?.scheme)
            val bitmap = Bitmap.createBitmap(320, 640, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/place-actions-large-text.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
