package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import io.github.jcool_j.pocketil.R
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapControlTest {
    @Test fun rtlLocationTargetSurvivesResizeAndOverlayChanges() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            var taps = 0
            val controls = MapControls(controller.get(), {}, { taps++ })
            controls.layoutDirection = View.LAYOUT_DIRECTION_RTL
            controller.get().setContentView(controls)
            val locate = controls.locationButton
            val layers = controls.getChildAt(0)
            fun checkLayout(w: Int, h: Int, top: Int, bottom: Int, side: Boolean) {
                controls.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                controls.layout(0, 0, w, h)
                controls.position(top, bottom, side)
                assertEquals(View.VISIBLE, controls.visibility)
                for (button in listOf(layers, locate)) {
                    assertTrue(button.width >= 48 && button.height >= 48)
                    assertTrue(button.x >= 0 && button.x + button.width <= if (side) w / 2 else w)
                    assertTrue(button.y >= top && button.y + button.height <= h - bottom)
                }
                assertTrue(layers.y + layers.height <= locate.y || layers.x >= locate.x + locate.width)
                assertEquals("המיקום שלי", locate.contentDescription)
                assertTrue(locate.performClick())
            }
            checkLayout(320, 544, 120, 68, false)
            checkLayout(320, 544, 120, 356, false)
            checkLayout(544, 264, 60, 0, true)
            controls.position(100, 140, false)
            assertEquals(View.INVISIBLE, controls.visibility)
            checkLayout(320, 544, 120, 68, false)
            assertEquals(4, taps)
        }
    }

    @Test fun mapButtonHasNativeRoleNamedTargetAndFocus() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val c = controller.get()
            var actions = 0
            val button = c.mapControlButton(R.drawable.ic_layers_24, "שכבות מפה") { actions++ }
            val host = FrameLayout(c).apply {
                setBackgroundColor(Color.rgb(225, 232, 218))
                addView(button, FrameLayout.LayoutParams(52, 52, Gravity.CENTER))
            }
            c.setContentView(host)
            host.measure(View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 160, 100)
            assertTrue(button.isFocusable)
            // The test window starts in touch mode. Force focus only for the
            // visual fixture, not for production touch behavior.
            button.isFocusableInTouchMode = true
            assertTrue(button.requestFocus())
            assertTrue(button.hasFocus())
            val node = button.createAccessibilityNodeInfo()
            assertEquals(ImageButton::class.java.name, node.className)
            assertEquals("שכבות מפה", node.contentDescription)
            assertTrue(node.isClickable && node.isFocusable)
            assertTrue(button.width >= c.dp(48) && button.height >= c.dp(48))
            button.performClick()
            assertEquals(1, actions)
            val bitmap = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val out = File("build/outputs/ui-screenshots/map-control-focus.png")
            out.parentFile!!.mkdirs()
            out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
