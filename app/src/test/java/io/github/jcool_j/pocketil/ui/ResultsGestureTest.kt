package io.github.jcool_j.pocketil.ui

import android.app.Application
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33], qualifiers = "he-rIL-ldrtl-mdpi")
class ResultsGestureTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var root: FrameLayout
    private lateinit var sheet: ResultsViewport
    private val rows get() = sheet.getChildAt(1)
    private val handle get() = sheet.getChildAt(0)
    private var taps = 0

    @Before fun setup() {
        root = FrameLayout(context).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL }
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            repeat(24) { index ->
                addView(TextView(context).apply {
                    text = "תוצאה $index"
                    setOnClickListener { taps++ }
                }, LinearLayout.LayoutParams(-1, 72))
            }
        }
        sheet = ResultsViewport(context).apply {
            setContent(list)
            heading.text = "24 תוצאות"
            setMode(true, false)
        }
        root.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { topMargin = 72 })
        layout()
    }

    private fun layout(width: Int = 320, height: Int = 568) {
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, width, height)
    }

    private fun swipe(at: Int, by: Int, cancel: Boolean = false) {
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, step: Int) {
            val event = MotionEvent.obtain(start, start + 25L * step, action, 140f, at + by * step / 6f, 0)
            root.dispatchTouchEvent(event)
            event.recycle()
            layout()
        }
        send(MotionEvent.ACTION_DOWN, 0)
        for (n in 1..5) send(MotionEvent.ACTION_MOVE, n)
        send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, 6)
    }

    @Test fun upwardDragFromFirstRowExpandsThenScrollsWithoutClick() {
        val half = sheet.height
        swipe(sheet.top + 78, -110)
        assertEquals(ResultsViewport.Stage.FULL, sheet.stage)
        assertTrue(sheet.height > half)
        assertEquals(0, rows.scrollY)
        swipe(sheet.top + 190, -100)
        assertTrue(rows.scrollY > 0)
        assertEquals(ResultsViewport.Stage.FULL, sheet.stage)
        assertEquals(0, taps)
    }

    @Test fun aDragInsideTheListStaysThereUntilAFreshDragFromTheTop() {
        rows.scrollTo(0, 125)
        swipe(sheet.top + 82, 85)
        assertEquals(ResultsViewport.Stage.HALF, sheet.stage)
        assertTrue(rows.scrollY < 125)
        rows.scrollTo(0, 0)
        swipe(sheet.top + 82, 85, cancel = true)
        assertEquals(ResultsViewport.Stage.HALF, sheet.stage)
        swipe(sheet.top + 82, 85)
        assertEquals(ResultsViewport.Stage.PEEK, sheet.stage)
        assertTrue(handle.height >= 48)
        assertEquals(handle.height, sheet.height)
        assertEquals(0, rows.height)
        assertEquals(0, rows.scrollY)
        assertEquals(0, taps)
    }

    @Test fun accessibilityCanResizeOrCloseWithoutGesture() {
        var closed = 0
        sheet.onClose = { closed++ }
        layout()
        assertTrue(handle.performAccessibilityAction(AccessibilityNodeInfo.ACTION_COLLAPSE, null))
        layout()
        assertEquals(ResultsViewport.Stage.PEEK, sheet.stage)
        assertFalse(handle.performAccessibilityAction(AccessibilityNodeInfo.ACTION_COLLAPSE, null))
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, rows.importantForAccessibility)
        assertTrue(handle.performAccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND, null))
        layout()
        assertEquals(ResultsViewport.Stage.HALF, sheet.stage)
        val close = sheet.descendants.first { it.contentDescription == "סגירת התוצאות" }
        assertTrue(close.isFocusable && close.width >= 48 && close.height >= 48)
        assertTrue(close.performClick())
        assertEquals(1, closed)
    }

    @Test fun suggestionsNeverResizeAndWideModeReusesTheSelectedStage() {
        sheet.setMode(false, false)
        layout()
        swipe(sheet.top + 175, -105)
        assertEquals(ResultsViewport.Stage.HALF, sheet.stage)
        assertTrue(rows.scrollY > 0)
        sheet.setMode(true, true)
        handle.performClick()
        sheet.sidePanel = true
        layout(280, 320)
        assertEquals(ResultsViewport.Stage.FULL, sheet.stage)
        assertEquals(72, sheet.top)
        assertTrue(sheet.canScrollVertically(1))
    }
}
