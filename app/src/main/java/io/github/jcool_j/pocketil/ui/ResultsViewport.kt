package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import androidx.core.view.doOnLayout

/** Only the pinned heading resizes the drawer. Rows retain native scrolling and flings. */
class ResultsViewport(context: Context) : LinearLayout(context) {
    enum class Stage(val label: String) { PEEK("מצומצם"), HALF("חצי מסך"), FULL("מורחב") }

    var docked = false
        private set
    var stage = Stage.HALF
        private set
    private var preserveMapCenter = false
    private val rows = ScrollView(context)
    internal val heading = TextView(context).apply {
        textSize = 16f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(context.palette.textPrimary)
        setPaddingRelative(context.dp(18), context.dp(8), context.dp(16), 0)
        maxLines = 1
        textDirection = View.TEXT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val handle = FrameLayout(context).apply {
        visibility = GONE
        foreground = context.ripple()
        isFocusable = true
        addView(heading, FrameLayout.LayoutParams(-1, -1))
        addView(View(context).apply {
            background = context.rounded(context.palette.textSecondary, 2f)
        }, FrameLayout.LayoutParams(context.dp(36), context.dp(4), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            .apply { topMargin = context.dp(6) })
        setOnClickListener {
            settle(when (stage) {
                Stage.PEEK -> Stage.HALF
                Stage.HALF -> Stage.FULL
                Stage.FULL -> Stage.PEEK
            })
        }
        setOnTouchListener { _, event -> drag(event) }
    }

    init {
        orientation = VERTICAL
        addView(handle, LayoutParams(-1, context.dp(48)))
        addView(rows, LayoutParams(-1, -2))
    }

    fun setContent(list: LinearLayout) = rows.addView(list)
    override fun canScrollVertically(direction: Int) = rows.canScrollVertically(direction)

    private var startY = 0f
    private var startHeight = 0
    private var dragHeight: Int? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private fun drag(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = event.rawY
                startHeight = height
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = startY - event.rawY
                if (abs(dy) > slop || dragHeight != null) {
                    dragHeight = startHeight + dy.toInt()
                    requestLayout()
                }
            }
            MotionEvent.ACTION_CANCEL -> settle(stage)
            MotionEvent.ACTION_UP -> {
                val dy = startY - event.rawY
                if (dragHeight == null && abs(dy) <= slop) handle.performClick()
                else settle(when {
                    dy > slop -> if (stage == Stage.PEEK) Stage.HALF else Stage.FULL
                    dy < -slop -> if (stage == Stage.FULL) Stage.HALF else Stage.PEEK
                    else -> stage
                })
            }
        }
        return true
    }

    private fun settle(value: Stage) {
        stage = value
        dragHeight = null
        syncHeading()
        if (stage == Stage.PEEK) rows.scrollTo(0, 0)
        requestLayout()
    }

    internal fun syncHeading() {
        handle.contentDescription = "${heading.text}, ${stage.label}. לחיצה לשינוי גובה התוצאות"
    }

    internal fun rememberPosition(): () -> Unit {
        val previous = stage
        val offset = rows.scrollY
        return {
            settle(previous)
            doOnLayout { rows.scrollTo(0, offset) }
        }
    }

    fun resetSheet() {
        rows.scrollTo(0, 0)
        settle(Stage.HALF)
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
        val peek = minOf(context.dp(48), available)
        val full = (available - context.dp(72)).coerceIn(minOf(context.dp(108), available), available)
        val half = (if (preserveMapCenter) window / 2 - bottom - context.dp(16) else window * 2 / 5)
            .coerceIn(minOf(context.dp(108), full), full)
        val limit = if (docked) dragHeight?.coerceIn(peek, full) ?: when (stage) {
            Stage.PEEK -> peek
            Stage.HALF -> half
            Stage.FULL -> full
        } else (if (preserveMapCenter) window / 2 - top - context.dp(16) else window / 2)
            .coerceIn(minOf(context.dp(84), available), available)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}
