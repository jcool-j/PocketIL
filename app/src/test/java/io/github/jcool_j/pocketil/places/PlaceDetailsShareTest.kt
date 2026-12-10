package io.github.jcool_j.pocketil.places

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceDetailsShareTest {
    @Test fun detailRowsHaveIconsShareSendsPlaceAndAddressCopies() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = PlaceBottomSheet(context, Fonts(context.assets))
            val card = sheet.buildView()
            val host = FrameLayout(context).apply {
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(12, 0, 12, 16) })
            }
            context.setContentView(host)
            val place = Place(7, "בית קפה בשדרה", "cafe", "תל אביב", "הרצל 14", "03-5551234",
                "Mo-Fr 08:00-17:00", 32.0, 34.0, 100.0)
            sheet.showPlace(place)
            repeat(4) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 360, 640)
            }
            sheet.setState(PlaceBottomSheet.State.HALF, animate = false)
            repeat(4) {
                shadowOf(android.os.Looper.getMainLooper()).idle()
                host.forceLayout()
                host.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 360, 640)
            }
            fun rows(view: View): List<View> = when (view) {
                is ViewGroup -> listOf(view) + (0 until view.childCount).flatMap { rows(view.getChildAt(it)) }
                else -> listOf(view)
            }
            val all = rows(card)
            // Every detail row carries a leading icon.
            val detailRows = all.filter { it.contentDescription?.startsWith("כתובת:") == true ||
                it.contentDescription?.startsWith("טלפון:") == true }
            assertEquals(2, detailRows.size)
            // Share sends the place as text with a geo link.
            val share = all.filterIsInstance<TextView>().first { it.text.toString() == "שיתוף" }
            share.performClick()
            val intent = shadowOf(context).nextStartedActivity
            assertEquals(Intent.ACTION_SEND, intent.action)
            val body = intent.getStringExtra(Intent.EXTRA_TEXT)!!
            assertTrue(body.contains("בית קפה בשדרה"))
            assertTrue(body.contains("הרצל 14, תל אביב"))
            assertTrue(body.contains("geo:32.0,34.0"))
            // Tapping the address row copies it.
            detailRows.first { it.contentDescription?.startsWith("כתובת:") == true }.performClick()
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals("הרצל 14, תל אביב", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            val bitmap = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/place-details-share.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
