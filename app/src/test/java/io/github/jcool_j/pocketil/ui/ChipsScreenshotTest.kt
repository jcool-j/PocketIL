package io.github.jcool_j.pocketil.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.R
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "iw-rIL-ldrtl-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChipsScreenshotTest {
    @Test fun chipsWithIcons() {
        Robolectric.buildActivity(Activity::class.java).setup().use { c ->
            val ctx = c.get()
            val chips = CategoryChipsView(ctx, Fonts(ctx.assets))
            chips.moreIconRes = R.drawable.ic_expand_more_24
            chips.onMore = { }
            chips.setCategories(listOf(
                CategoryChipsView.Category("מסעדות", setOf("restaurant"), R.drawable.map_marker_food),
                CategoryChipsView.Category("תחנות דלק", setOf("fuel"), R.drawable.map_marker_transport),
                CategoryChipsView.Category("בתי מרקחת", setOf("pharmacy"), R.drawable.map_marker_health),
                CategoryChipsView.Category("בנקים וכספומטים", setOf("bank"), R.drawable.map_marker_money),
            ))
            val host = FrameLayout(ctx).apply {
                setBackgroundColor(Color.rgb(222, 226, 214)); layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(chips.view, FrameLayout.LayoutParams(-1, -2))
            }
            ctx.setContentView(host)
            host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            host.layout(0, 0, 320, host.measuredHeight)
            val bmp = Bitmap.createBitmap(320, host.measuredHeight, Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bmp))
            val out = File("build/outputs/ui-screenshots/chips-icons.png")
            check(out.parentFile!!.mkdirs() || out.parentFile!!.isDirectory)
            out.outputStream().use { assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }

            // Full row width: every chip including the trailing "עוד" action chip.
            val row = chips.view.getChildAt(0)
            row.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            val wide = Bitmap.createBitmap(row.measuredWidth, row.measuredHeight, Bitmap.Config.ARGB_8888)
            Canvas(wide).drawColor(Color.rgb(222, 226, 214))
            row.draw(Canvas(wide))
            val out2 = File("build/outputs/ui-screenshots/chips-icons-full.png")
            out2.outputStream().use { assertTrue(wide.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
