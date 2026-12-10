package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders real PocketIL Views, without the MapLibre JNI dependency. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiScreenshotTest {
    @Test fun bottomBarOnCompactHebrewScreen() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val bar = BottomNavBar(context, Fonts(context.assets)).apply {
                build(listOf(
                    BottomNavBar.TabSpec(BottomNavBar.Tab.EXPLORE, "גילוי", R.drawable.ic_explore_24),
                    BottomNavBar.TabSpec(BottomNavBar.Tab.SAVED, "שמורים", R.drawable.ic_bookmark_24),
                    BottomNavBar.TabSpec(BottomNavBar.Tab.SETTINGS, "הגדרות", R.drawable.ic_settings_24),
                ))
                setSelected(BottomNavBar.Tab.SAVED)
                setBadge(BottomNavBar.Tab.SETTINGS, true)
            }
            val host = FrameLayout(context).apply {
                setBackgroundColor(Color.WHITE)
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(bar.view, FrameLayout.LayoutParams(-1, -2))
            }
            context.setContentView(host)
            host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            host.layout(0, 0, host.measuredWidth, host.measuredHeight)
            assertEquals(320, bar.view.width)
            assertTrue(bar.view.height >= 48)
            assertEquals(View.LAYOUT_DIRECTION_RTL, bar.view.layoutDirection)
            assertTrue(bar.view.getChildAt(0).left > bar.view.getChildAt(2).left)
            assertTrue(bar.view.getChildAt(1).isSelected)
            val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bitmap))
            val output = File("build/outputs/ui-screenshots/compact-nav-rtl.png")
            val parent = requireNotNull(output.parentFile)
            check(parent.mkdirs() || parent.isDirectory)
            output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
    @Test fun modalReplacesContentWithoutReportingDismissal() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val context = controller.get()
            val sheet = ModalSheet(context, Fonts(context.assets))
            val host = sheet.buildView()
            context.setContentView(host)
            var dismissed = 0
            sheet.onDismiss = { dismissed++ }
            sheet.show(sheet.titleView("שכבות מפה"))
            val next = sheet.titleView("אפשרויות תצוגה")
            sheet.show(next)
            assertTrue(sheet.isShowing)
            assertTrue(next.parent != null)
            assertEquals(0, dismissed)
        }
    }
}
