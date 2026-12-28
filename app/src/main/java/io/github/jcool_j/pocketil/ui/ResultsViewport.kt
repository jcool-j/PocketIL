package io.github.jcool_j.pocketil.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.doOnLayout
import kotlin.math.abs

/** An editor suggestion panel or a map sheet. At the beginning of the list a
 * vertical drag moves the sheet first. At full height rows own upward flings.
 * A gesture begun part-way through the list always stays with the ScrollView. */
class ResultsViewport(context: Context) : LinearLayout(context) {
    enum class Stage(val label: String) { PEEK("מצומצם"), HALF("חצי מסך"), FULL("מורחב") }

    var docked = false
        private set
    var stage = Stage.HALF
        private set
    var sidePanel = false
        set(value) {
            if (field == value) return
            field = value
            stopResize()
            requestLayout()
        }
    private var preserveMapCenter = false
    private val rows = ScrollView(context)
    private val body = LinearLayout(context).apply { orientation = VERTICAL }
    private var options: View? = null
    private var optionApplied = false
    internal val heading = TextView(context).apply {
        textSize = 17f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(context.palette.textPrimary)
        setPaddingRelative(context.dp(18), context.dp(8), context.dp(16), 0)
        maxLines = 1
        textDirection = View.TEXT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        ellipsize = android.text.TextUtils.TruncateAt.END
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val close = context.sheetCloseButton("סגירת התוצאות") { onClose?.invoke() }.apply {
        visibility = GONE
    }
    internal var onClose: (() -> Unit)? = null
        set(value) {
            field = value
            close.visibility = if (value == null) GONE else VISIBLE
            heading.setPaddingRelative(heading.paddingStart, heading.paddingTop,
                context.dp(if (value == null) 16 else 60), 0)
        }
    internal var onStageChanged: ((Stage) -> Unit)? = null

    private val handle = FrameLayout(context).apply {
        visibility = GONE
        foreground = context.ripple()
        isFocusable = true
        addView(heading, FrameLayout.LayoutParams(-1, -1))
        addView(View(context).apply {
            background = context.rounded(context.palette.handle, 2f)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(context.dp(36), context.dp(4), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = context.dp(6) })
        addView(close, FrameLayout.LayoutParams(context.dp(48), context.dp(48), Gravity.CENTER_VERTICAL or Gravity.END)
            .apply { marginEnd = context.dp(6) })
        setOnClickListener {
            settle(when (stage) {
                Stage.PEEK -> Stage.HALF
                Stage.HALF -> Stage.FULL
                Stage.FULL -> Stage.PEEK
            })
        }
    }

    init {
        orientation = VERTICAL
        addView(handle, LayoutParams(-1, context.dp(48)))
        rows.addView(body, FrameLayout.LayoutParams(-1, -2))
        addView(rows, LayoutParams(-1, -2))
    }

    fun setContent(list: LinearLayout) = body.addView(list, LayoutParams(-1, -2))

    internal fun setOptions(strip: View?) {
        options?.let { body.removeView(it) }
        options = strip
        if (strip != null) body.addView(strip, 0, LayoutParams(-1, -2))
        updateOptions(false)
    }

    internal fun updateOptions(active: Boolean) {
        optionApplied = active
        options?.visibility = if (docked && stage != Stage.PEEK &&
            (stage == Stage.FULL || optionApplied)) VISIBLE else GONE
    }

    override fun canScrollVertically(direction: Int) = rows.canScrollVertically(direction)

    private var startX = 0f
    private var startY = 0f
    private var startHeight = 0
    private var heightOverride: Int? = null
    private var resizing = false
    private var fromHandle = false
    private var eligible = false
    private var settling: ValueAnimator? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val limits = IntArray(Stage.entries.size)

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (!docked) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                startHeight = height
                fromHandle = event.y < handle.bottom
                eligible = fromHandle || !rows.canScrollVertically(-1)
            }
            MotionEvent.ACTION_POINTER_DOWN -> eligible = false
            MotionEvent.ACTION_MOVE -> {
                if (!eligible) return false
                val dy = startY - event.rawY
                val dx = abs(event.rawX - startX)
                if (dx > slop && dx > abs(dy)) eligible = false
                if (!eligible || abs(dy) <= slop) return false
                if (!fromHandle && (dy > 0 && stage == Stage.FULL || dy < 0 && stage == Stage.PEEK)) {
                    eligible = false
                    return false
                }
                // Framework interception sends ACTION_CANCEL to a pressed row.
                stopResize()
                resizing = true
                parent?.requestDisallowInterceptTouchEvent(true)
                dragTo(dy)
                return true
            }
        }
        return false
    }

    private fun dragTo(dy: Float) {
        heightOverride = startHeight + dy.toInt()
        requestLayout()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Taps use the native heading or child button. Only a drag with
        // movement past touch slop reaches the sheet itself.
        if (!resizing) return super.onTouchEvent(event)
        val dy = startY - event.rawY
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> dragTo(dy)
            MotionEvent.ACTION_UP -> {
                val elapsed = (event.eventTime - event.downTime).coerceAtLeast(1)
                val fling = abs(dy) * 1000 / elapsed > context.dp(400)
                val threshold = if (fling) slop else maxOf(slop, context.dp(18))
                settle(when {
                    dy > threshold -> nextStage(true)
                    dy < -threshold -> nextStage(false)
                    else -> stage
                })
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> settle(stage)
        }
        return true
    }

    override fun performClick(): Boolean = if (docked) handle.performClick() else super.performClick()

    private fun nextStage(up: Boolean) =
        Stage.entries[(stage.ordinal + if (up) 1 else -1).coerceIn(0, Stage.entries.lastIndex)]

    private fun stopResize() {
        val animation = settling
        settling = null
        animation?.cancel()
        if (resizing) parent?.requestDisallowInterceptTouchEvent(false)
        heightOverride = null
        resizing = false
    }

    override fun onDetachedFromWindow() {
        stopResize()
        super.onDetachedFromWindow()
    }

    private fun settle(value: Stage, animate: Boolean = true) {
        stopResize()
        val changed = stage != value
        stage = value
        syncHeading()
        updateOptions(optionApplied)
        if (stage == Stage.PEEK) rows.scrollTo(0, 0)
        if (changed) onStageChanged?.invoke(value)
        val target = limits[value.ordinal]
        if (!animate || !isAttachedToWindow || !isLaidOut || !isShown || !docked ||
            !ValueAnimator.areAnimatorsEnabled() || target <= 0 || target == height) {
            requestLayout()
            return
        }
        val animation = ValueAnimator.ofInt(height, target).apply {
            duration = 210L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                heightOverride = it.animatedValue as Int
                requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (settling !== animation) return
                    settling = null
                    heightOverride = null
                    requestLayout()
                }
            })
        }
        settling = animation
        animation.start()
    }

    internal fun syncHeading() {
        handle.contentDescription = "${heading.text}, ${stage.label}. לחיצה לשינוי גובה התוצאות"
        rows.importantForAccessibility = if (docked && stage == Stage.PEEK)
            IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        fun action(type: AccessibilityActionCompat, label: String, up: Boolean) {
            if (!docked || stage == nextStage(up)) ViewCompat.removeAccessibilityAction(handle, type.id)
            else ViewCompat.replaceAccessibilityAction(handle, type, label) { _, _ ->
                settle(nextStage(up))
                true
            }
        }
        action(AccessibilityActionCompat.ACTION_EXPAND, "הרחבת התוצאות", true)
        action(AccessibilityActionCompat.ACTION_COLLAPSE, "צמצום התוצאות", false)
    }

    internal fun rememberPosition(): () -> Unit {
        val previous = stage
        val offset = rows.scrollY
        stopResize()
        return {
            settle(previous, animate = false)
            doOnLayout { rows.scrollTo(0, offset) }
        }
    }

    fun resetSheet() {
        rows.scrollTo(0, 0)
        settle(Stage.HALF, animate = false)
    }

    fun setMode(docked: Boolean, preserveMapCenter: Boolean) {
        if (this.docked == docked && this.preserveMapCenter == preserveMapCenter) return
        this.docked = docked
        this.preserveMapCenter = preserveMapCenter
        handle.visibility = if (docked) VISIBLE else GONE
        resetSheet()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.AT_MOST) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val params = layoutParams as? ViewGroup.MarginLayoutParams
        val top = params?.topMargin ?: 0
        val bottom = params?.bottomMargin ?: 0
        val window = available + top + bottom
        val peek = minOf(maxOf(context.dp(48), heading.lineHeight + context.dp(14)), available)
        handle.layoutParams.height = peek
        val full = if (sidePanel) available else (available - context.dp(48))
            .coerceIn(minOf(context.dp(108), available), available)
        val half = when {
            sidePanel -> available * 4 / 5
            preserveMapCenter -> window / 2 - bottom - context.dp(16)
            else -> window * 2 / 5
        }.coerceIn(minOf(context.dp(108), full), full)
        limits[Stage.PEEK.ordinal] = peek
        limits[Stage.HALF.ordinal] = half
        limits[Stage.FULL.ordinal] = full
        val limit = if (docked) heightOverride?.coerceIn(peek, full) ?: limits[stage.ordinal]
            else (if (sidePanel) available else if (preserveMapCenter) window / 2 - top - context.dp(16) else window / 2)
                .coerceIn(minOf(context.dp(84), available), available)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}
