package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.descendants
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.OfflineFiles
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "he-rIL-ldrtl-w360dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutSupportTest {
    private val title = "תומכים ב־PocketIL ☕"
    private val body = "PocketIL היא אפליקציה חינמית בקוד פתוח. אם היא שימושית לכם, תוכלו לתמוך בהמשך הפיתוח והשיפור שלה באמצעות תרומה לבחירתכם. תודה על התמיכה!"
    private val button = "תמיכה בפרויקט"

    private fun render(w: Int, h: Int, scale: Float, night: Boolean, error: RuntimeException? = null) {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val config = Configuration(activity.resources.configuration).apply {
                fontScale = scale
                uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or
                    (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            val c = object : ContextThemeWrapper(activity, R.style.Theme_PocketIL) {
                override fun startActivity(intent: Intent) {
                    if (error != null) throw error
                    super.startActivity(intent)
                }
            }
            c.applyOverrideConfiguration(config)
            val panel = SettingsPanel(c, Fonts(c.assets), ScreenState(), { OfflineFiles() },
                { fail("No download") }, { fail("No import") }, { fail("No delete") })
            val root = FrameLayout(c).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(panel.buildView(), FrameLayout.LayoutParams(-1, -1))
            }
            activity.setContentView(root)
            fun layout() {
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, w, h)
            }
            fun find(value: String) = root.descendants.filterIsInstance<TextView>().single { it.text.toString() == value }
            panel.open()
            layout()
            assertTrue(root.descendants.filterIsInstance<TextView>().none { it.text == button })
            generateSequence(find("אודות PocketIL") as View) { it.parent as? View }.first { it.isClickable }.performClick()
            layout()
            val scroll = root.descendants.filterIsInstance<ScrollView>().single()
            fun screenshot(suffix: String) {
                val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(image))
                val output = File("build/outputs/ui-screenshots/about-$w-$h-$scale-$night$suffix.png")
                output.parentFile!!.mkdirs()
                output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                image.recycle()
            }
            screenshot("")
            assertNotNull(find("רישיונות ותודות"))
            assertNull(shadowOf(activity).nextStartedActivity)
            assertTrue(find(title).isAccessibilityHeading)
            assertEquals(View.TEXT_DIRECTION_RTL, find(body).textDirection)
            val action = find(button)
            assertEquals(View.LAYOUT_DIRECTION_RTL, action.layoutDirection)
            assertNotNull(action.compoundDrawablesRelative[0])
            assertTrue(action.height >= 48 && action.width >= 48)
            val region = Rect(0, 0, action.width, action.height)
            action.requestRectangleOnScreen(region, true)
            layout()
            assertTrue(action.getGlobalVisibleRect(region))
            assertEquals(action.width, region.width())
            assertEquals(action.height, region.height())
            if (scale > 1) {
                assertTrue(scroll.scrollY > 0)
                screenshot("-scrolled")
            }
            assertTrue(action.performClick())
            val outgoing = shadowOf(activity).nextStartedActivity
            if (error != null) {
                assertNull(outgoing)
                val feedback = if (error is SecurityException) "לא ניתן לפתוח את הקישור במכשיר זה"
                    else "אין אפליקציה לפתיחת הקישור"
                assertEquals(feedback, ShadowToast.getTextOfLatestToast())
            } else {
                assertEquals(Intent.ACTION_VIEW, outgoing.action)
                assertTrue(outgoing.hasCategory(Intent.CATEGORY_BROWSABLE))
                assertEquals(Intent.ACTION_MAIN, outgoing.selector?.action)
                assertTrue(outgoing.selector?.hasCategory(Intent.CATEGORY_APP_BROWSER) == true)
                assertEquals("https://buymeacoffee.com/pocketil", outgoing.dataString)
                assertNull(outgoing.extras)
                assertNull(shadowOf(activity).nextStartedActivity)
            }
            assertTrue(panel.back())
            assertNotNull(find("אודות PocketIL"))
            assertFalse(panel.back())
            assertFalse(panel.isOpen)
        }
    }

    @Test fun aboutViaSettings() = render(360, 640, 1f, false)
    @Test fun noExternalHandler() = render(360, 640, 1f, false, ActivityNotFoundException())
    @Test fun restrictedDevice() = render(360, 640, 1f, false, SecurityException())
    @Test fun enlargedNightAbout() = render(320, 568, 1.6f, true)
}
