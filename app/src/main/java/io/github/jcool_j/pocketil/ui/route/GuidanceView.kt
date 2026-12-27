package io.github.jcool_j.pocketil.ui.route

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.nav.NavigationSession
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.rounded

/** Active-guidance overlay: blue instruction banner on top, ETA strip at the bottom. */
class GuidanceView(private val context: Context, private val fonts: Fonts) {
    var onEnd: (() -> Unit)? = null
    lateinit var view: FrameLayout; private set
    private lateinit var distance: TextView
    private lateinit var instruction: TextView
    private lateinit var next: TextView
    private lateinit var eta: TextView
    private lateinit var banner: LinearLayout
    private lateinit var strip: LinearLayout

    fun build(): FrameLayout {
        banner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(Color.rgb(11, 87, 208), 16f)
            setPaddingRelative(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            elevation = context.dp(6).toFloat()
            distance = text(30f, Color.WHITE, bold = true)
            instruction = text(18f, Color.WHITE)
            next = text(14f, Color.rgb(200, 217, 250))
            addView(distance); addView(instruction); addView(next)
            isFocusable = true
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        eta = text(18f, context.palette.textPrimary, bold = true)
        strip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.rounded(context.palette.surface, 16f)
            setPaddingRelative(context.dp(16), context.dp(10), context.dp(12), context.dp(10))
            elevation = context.dp(6).toFloat()
            addView(eta, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(context.pillButton(fonts, "סיום", null, filled = true) { onEnd?.invoke() }.apply {
                minHeight = context.dp(48); minWidth = context.dp(64)
            },
                LinearLayout.LayoutParams(WRAP_CONTENT, context.dp(48)))
        }
        view = FrameLayout(context).apply {
            visibility = View.GONE
            addView(banner, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
                setMargins(context.dp(8), context.dp(8), context.dp(8), 0)
            })
            addView(strip, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                setMargins(context.dp(8), 0, context.dp(8), context.dp(8))
            })
        }
        // Wide screens: keep banner and strip phone-sized and centered.
        view.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val w = minOf(r - l - context.dp(16), context.dp(480))
            for (child in listOf(banner, strip)) {
                val lp = child.layoutParams as FrameLayout.LayoutParams
                if (w > 0 && (lp.width != w || lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK != Gravity.CENTER_HORIZONTAL)) {
                    lp.width = w
                    lp.gravity = (lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK.inv()) or Gravity.CENTER_HORIZONTAL
                    v.post { child.layoutParams = lp }
                }
            }
        }
        return view
    }

    /** [topInset] / [bottomInset] are system-bar insets in px. */
    fun show(topInset: Int, bottomInset: Int) {
        (banner.layoutParams as FrameLayout.LayoutParams).topMargin = context.dp(8) + topInset
        (strip.layoutParams as FrameLayout.LayoutParams).bottomMargin = context.dp(8) + bottomInset
        view.visibility = View.VISIBLE
        showWaiting("ממתין לאות GPS…")
    }

    fun hide() { view.visibility = View.GONE }
    val isShowing get() = view.visibility == View.VISIBLE

    fun showWaiting(message: String) {
        distance.text = ""; distance.visibility = View.GONE
        distance.setCompoundDrawablesRelative(null, null, null, null)
        instruction.text = message; next.visibility = View.GONE
    }

    val bottomOcclusion: Int
        get() = if (isShowing) strip.height + (strip.layoutParams as FrameLayout.LayoutParams).bottomMargin else 0

    fun onBottomOcclusionChanged(action: () -> Unit) {
        strip.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) action()
        }
    }

    fun showRerouting() {
        showWaiting("מחשב מסלול מחדש…")
        eta.text = ""
    }

    fun showArrived() {
        distance.visibility = View.GONE; next.visibility = View.GONE
        distance.setCompoundDrawablesRelative(null, null, null, null)
        instruction.text = "הגעתם ליעד"
        eta.text = ""
    }

    fun bind(s: NavigationSession.State, etaText: String) {
        distance.visibility = View.VISIBLE
        distance.text = NavigationSession.distanceHe(s.metersToManeuver)
        val icon = when (s.upcomingManeuver) {
            NavigationSession.Maneuver.LEFT -> R.drawable.ic_nav_left_24
            NavigationSession.Maneuver.RIGHT -> R.drawable.ic_nav_right_24
            NavigationSession.Maneuver.STRAIGHT -> R.drawable.ic_nav_straight_24
            NavigationSession.Maneuver.DESTINATION -> R.drawable.ic_nav_destination_24
            null -> 0
        }
        distance.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        distance.compoundDrawablePadding = context.dp(10)
        instruction.text = if (s.upcomingManeuver == NavigationSession.Maneuver.DESTINATION)
            "היעד לפניכם" else s.nextInstruction ?: s.instruction
        next.visibility = if (s.followingInstruction.isNullOrBlank()) View.GONE else View.VISIBLE
        next.text = s.followingInstruction?.let { "אחר כך: $it" }.orEmpty()
        eta.text = etaText
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        typeface = if (bold) fonts.bold else fonts.regular
        textDirection = View.TEXT_DIRECTION_RTL
        gravity = Gravity.START
    }
}
