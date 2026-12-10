package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Google-Maps-style modal bottom sheet (stage 3): dimmed background, white
 * sheet with rounded top corners and a drag handle, slide-up animation,
 * tap-outside to dismiss. Used for the layers panel and the route steps,
 * replacing plain AlertDialogs so every menu shares the sheet look.
 */
class ModalSheet(private val context: Context, private val fonts: Fonts) {

    var onDismiss: (() -> Unit)? = null

    lateinit var root: FrameLayout
        private set
    private lateinit var sheet: LinearLayout
    private lateinit var contentHost: LinearLayout
    private var transition = 0
    private var dismissing = false

    val isShowing: Boolean get() = ::root.isInitialized && root.visibility == View.VISIBLE

    /** Builds the sheet container; the host activity adds [root] on top of
     * everything else. Hidden until [show]. */
    fun buildView(): FrameLayout {
        val root = FrameLayout(context)
        root.setBackgroundColor(Color.argb(0x66, 0, 0, 0))
        root.setOnClickListener { dismiss() }
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        root.visibility = View.GONE

        sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawableTopRounded()
            elevation = context.dp(8).toFloat()
            isClickable = true
            isFocusableInTouchMode = true
        }
        val handle = View(context).apply {
            background = context.rounded(Color.rgb(218, 220, 224), 2f)
        }
        val handleZone = FrameLayout(context)
        handleZone.addView(handle, FrameLayout.LayoutParams(
            context.dp(36), context.dp(4), Gravity.CENTER))
        sheet.addView(handleZone, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, context.dp(22)))

        contentHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, context.dp(16))
        }
        sheet.addView(contentHost, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(sheet, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM))
        this.root = root
        return root
    }

    /** Sheet title in the Google style (18sp medium, padded). */
    fun titleView(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 18f
        typeface = fonts.medium
        setTextColor(Palette.textPrimary)
        textDirection = View.TEXT_DIRECTION_RTL
        setPadding(context.dp(20), 0, context.dp(20), context.dp(8))
    }

    fun show(content: View) {
        val showing = isShowing && !dismissing
        val token = ++transition
        dismissing = false
        sheet.animate().cancel()
        contentHost.removeAllViews()
        contentHost.addView(content)
        root.visibility = View.VISIBLE
        sheet.requestFocus()
        if (showing) {
            sheet.translationY = 0f
            return
        }
        sheet.post {
            if (token != transition || dismissing || !isShowing) return@post
            sheet.translationY = sheet.height.toFloat()
            sheet.animate().translationY(0f).setDuration(220).start()
        }
    }

    fun dismiss() {
        if (!isShowing || dismissing) return
        val token = ++transition
        dismissing = true
        sheet.animate().cancel()
        sheet.animate().translationY(sheet.height.toFloat()).setDuration(180).withEndAction {
            if (token == transition) {
                dismissing = false
                root.visibility = View.GONE
                sheet.translationY = 0f
                onDismiss?.invoke()
            }
        }.start()
    }

    /** White background rounded only at the top corners (28dp). */
    private fun GradientDrawableTopRounded() = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.WHITE)
        val r = context.dp(24).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
}
