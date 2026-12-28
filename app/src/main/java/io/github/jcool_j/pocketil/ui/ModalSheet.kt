package io.github.jcool_j.pocketil.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw
import io.github.jcool_j.pocketil.R

/** Layers and categories share a dismissible header and a scrolling body. */
class ModalSheet(private val context: Context, private val fonts: Fonts) {
    var onDismiss: (() -> Unit)? = null
    lateinit var root: FrameLayout
        private set
    private lateinit var sheet: LinearLayout
    private lateinit var contentHost: ScrollView
    private var transition = 0
    private var dismissing = false
    private var startY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    val isShowing: Boolean get() = ::root.isInitialized && root.visibility == View.VISIBLE

    fun buildView(): FrameLayout {
        if (::root.isInitialized) return root
        root = FrameLayout(context).apply {
            setBackgroundColor(Color.argb(0x55, 0, 0, 0))
            setOnClickListener { dismiss() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            elevation = context.dp(16).toFloat()
            visibility = View.GONE
        }
        sheet = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(MeasureSpec.getSize(widthMeasureSpec), context.dp(520))
                val height = MeasureSpec.getSize(heightMeasureSpec)
                val gap = minOf(height / 8, context.dp(76))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(height - gap, MeasureSpec.AT_MOST))
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(context.palette.surface)
                val r = context.dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            clipToOutline = true
            isClickable = true
            isFocusableInTouchMode = true
        }
        sheet.addView(FrameLayout(context).apply {
            addView(View(context).apply {
                background = context.rounded(context.palette.handle, 2f)
            }, FrameLayout.LayoutParams(context.dp(36), context.dp(4), Gravity.CENTER))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, event -> drag(event) }
        }, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(22)))

        contentHost = ScrollView(context).apply {
            setPadding(0, 0, 0, context.dp(12))
            clipToPadding = false
        }
        sheet.addView(contentHost, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(sheet, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        return root
    }

    fun titleView(title: String) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(context.dp(20), 0, context.dp(8), context.dp(8))
        addView(TextView(context).apply {
            text = title
            textSize = 21f
            typeface = fonts.medium
            setTextColor(context.palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            ViewCompat.setAccessibilityHeading(this, true)
            setOnTouchListener { _, event -> drag(event) }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(ImageButton(context).apply {
            contentDescription = "סגירת $title"
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(context.palette.textSecondary)
            background = context.ripple()
            setOnClickListener { dismiss() }
        }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        ViewCompat.setAccessibilityPaneTitle(root, title)
    }

    private fun drag(event: MotionEvent): Boolean {
        if (dismissing) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sheet.animate().cancel()
                startY = event.rawY - sheet.translationY
            }
            MotionEvent.ACTION_MOVE -> {
                val distance = event.rawY - startY
                if (distance > slop) contentHost.requestDisallowInterceptTouchEvent(true)
                sheet.translationY = distance.coerceAtLeast(0f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    sheet.translationY > minOf(context.dp(56), sheet.height / 3)) dismiss()
                else sheet.animate().translationY(0f).setDuration(140).start()
            }
        }
        return true
    }

    fun show(content: View) {
        val showing = isShowing && !dismissing
        val token = ++transition
        dismissing = false
        sheet.animate().cancel()
        sheet.translationY = 0f
        contentHost.removeAllViews()
        contentHost.addView(content)
        contentHost.scrollTo(0, 0)
        root.visibility = View.VISIBLE
        sheet.requestFocus()
        if (showing || !ValueAnimator.areAnimatorsEnabled()) return
        sheet.doOnPreDraw {
            if (token != transition || dismissing || !isShowing) return@doOnPreDraw
            sheet.translationY = sheet.height.toFloat()
            sheet.animate().translationY(0f).setDuration(220).start()
        }
    }

    fun dismiss() {
        if (!isShowing || dismissing) return
        val token = ++transition
        dismissing = true
        sheet.animate().cancel()
        fun finish() {
            if (token != transition) return
            dismissing = false
            root.visibility = View.GONE
            sheet.translationY = 0f
            onDismiss?.invoke()
        }
        if (ValueAnimator.areAnimatorsEnabled() && sheet.isLaidOut) {
            sheet.animate().translationY(sheet.height.toFloat()).setDuration(180).withEndAction(::finish).start()
        } else finish()
    }
}
