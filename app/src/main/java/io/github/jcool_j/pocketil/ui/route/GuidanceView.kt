package io.github.jcool_j.pocketil.ui.route

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.nav.NavigationSession
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.isNight
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.rounded
import io.github.jcool_j.pocketil.ui.sheetIconButton

/** The maneuver and the stop control stay independent even when text is enlarged. */
class GuidanceView(private val context: Context, private val fonts: Fonts) {
    var onEnd: (() -> Unit)? = null
    var onRecenter: (() -> Unit)? = null
    lateinit var view: FrameLayout
        private set
    private lateinit var distance: TextView
    private lateinit var instruction: TextView
    private lateinit var next: TextView
    private lateinit var eta: TextView
    private lateinit var remaining: TextView
    private lateinit var arrow: ImageView
    private lateinit var banner: ScrollView
    private lateinit var strip: LinearLayout
    private lateinit var recenter: View
    var following = true
        private set

    fun build(): FrameLayout {
        distance = text(18f, Color.WHITE)
        instruction = text(21f, Color.WHITE, bold = true)
        ViewCompat.setAccessibilityHeading(instruction, true)
        next = text(14f, 0xffd4f7ef.toInt())
        arrow = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // A physical right turn must remain right in a mirrored interface.
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val maneuver = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPaddingRelative(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
            addView(arrow, LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply {
                marginEnd = context.dp(12)
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(distance)
                addView(instruction)
                addView(next)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        banner = ScrollView(context).apply {
            val color = if (context.isNight) 0xff064b49.toInt() else 0xff006260.toInt()
            background = context.rounded(color, 18f)
            clipToOutline = true
            elevation = context.dp(6).toFloat()
            addView(maneuver, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        eta = text(21f, context.palette.textPrimary, bold = true)
        remaining = text(14f, context.palette.textSecondary)
        recenter = context.sheetIconButton(R.drawable.ic_my_location_24, "חזרה למיקום שלי בניווט") {
            setFollowing(true)
            onRecenter?.invoke()
        }
        strip = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            background = context.rounded(context.palette.surface, 20f)
            elevation = context.dp(6).toFloat()
            setPaddingRelative(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            addView(recenter, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(eta)
                addView(remaining)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(8)
                marginEnd = context.dp(8)
            })
            addView(context.pillButton(fonts, "סיום", R.drawable.ic_close_24, false) { onEnd?.invoke() }.apply {
                contentDescription = "סיום הניווט"
                setPaddingRelative(context.dp(10), context.dp(4), context.dp(10), context.dp(4))
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        view = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                val height = MeasureSpec.getSize(heightMeasureSpec)
                val maxWidth = minOf((width - context.dp(16)).coerceAtLeast(0), context.dp(480))
                val upper = banner.layoutParams as FrameLayout.LayoutParams
                val lower = strip.layoutParams as FrameLayout.LayoutParams
                upper.width = maxWidth
                lower.width = maxWidth
                // Keep long bilingual instructions scrollable above the exit
                // action. Short landscape windows still expose a map strip.
                measureChildWithMargins(strip, widthMeasureSpec, 0, heightMeasureSpec, 0)
                val gap = minOf(context.dp(88), height / 4)
                upper.bottomMargin = strip.measuredHeight + lower.bottomMargin + gap
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            visibility = View.GONE
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(banner, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(strip, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
        return view
    }

    fun show(topInset: Int, bottomInset: Int) {
        (banner.layoutParams as FrameLayout.LayoutParams).topMargin = context.dp(8) + topInset
        (strip.layoutParams as FrameLayout.LayoutParams).bottomMargin = context.dp(8) + bottomInset
        setFollowing(true)
        view.visibility = View.VISIBLE
        showWaiting("ממתין לאות GPS…")
    }

    fun hide() { view.visibility = View.GONE }
    val isShowing get() = view.visibility == View.VISIBLE

    private fun setFollowing(value: Boolean) {
        following = value
        recenter.visibility = if (value) View.GONE else View.VISIBLE
    }

    /** A map gesture suspends only the camera. GPS and instructions continue. */
    fun pauseFollowing() {
        if (isShowing) setFollowing(false)
    }

    fun showWaiting(message: String) {
        banner.scrollTo(0, 0)
        distance.visibility = View.GONE
        arrow.visibility = View.GONE
        instruction.text = message
        next.visibility = View.GONE
        eta.text = ""
        remaining.visibility = View.GONE
    }

    val bottomOcclusion: Int
        get() = if (isShowing) strip.height + (strip.layoutParams as FrameLayout.LayoutParams).bottomMargin else 0

    fun onBottomOcclusionChanged(action: () -> Unit) {
        strip.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) action()
        }
    }

    fun showRerouting() = showWaiting("מחשב מסלול מחדש…")

    fun showArrived() = showWaiting("הגעתם ליעד")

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
        arrow.visibility = if (icon == 0) View.GONE else View.VISIBLE
        arrow.setImageResource(icon)
        val turn = if (s.upcomingManeuver == NavigationSession.Maneuver.DESTINATION)
            "היעד לפניכם" else s.nextInstruction ?: s.instruction
        if (instruction.text.toString() != turn) banner.scrollTo(0, 0)
        instruction.text = turn
        next.visibility = if (s.followingInstruction.isNullOrBlank()) View.GONE else View.VISIBLE
        next.text = s.followingInstruction?.let { "אחר כך: $it" }.orEmpty()
        eta.text = etaText.substringBefore(" · ")
        remaining.text = etaText.substringAfter(" · ", "")
        remaining.visibility = if (remaining.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        typeface = if (bold) fonts.bold else fonts.regular
        textDirection = View.TEXT_DIRECTION_RTL
        gravity = Gravity.START
    }
}
