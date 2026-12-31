package io.github.jcool_j.pocketil.ui.route

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.jcool_j.pocketil.transit.TransitGuidance
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.panelText
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.rounded

/**
 * The card that follows a transit trip: the current step, the next stop and how
 * long is left, turning into the get-off prompt when the stop arrives. Same
 * cards, colours and type as the rest of the app.
 */
internal class TransitGuidanceCard(private val context: Context, private val fonts: Fonts) {

    var onStop: (() -> Unit)? = null

    private lateinit var layer: FrameLayout
    private lateinit var card: LinearLayout
    private lateinit var title: TextView
    private lateinit var detail: TextView

    val isShowing: Boolean get() = ::layer.isInitialized && layer.visibility == View.VISIBLE

    fun build(): View {
        layer = FrameLayout(context)
        layer.visibility = View.GONE
        card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        }
        title = context.panelText(fonts, "", 17f, context.palette.textPrimary).apply {
            typeface = fonts.bold
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        detail = context.panelText(fonts, "", 14f, context.palette.textSecondary)
        card.addView(title)
        card.addView(detail, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(4)
        })
        card.addView(context.pillButton(fonts, "סיום", null, false) { onStop?.invoke() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(10)
                gravity = Gravity.START
            })
        layer.addView(card, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply {
            setMargins(context.dp(12), context.dp(12), context.dp(12), context.dp(86))
        })
        return layer
    }

    fun show(state: TransitGuidance.State) {
        title.text = state.title
        detail.text = state.detail
        val alert = state.getOffNow
        card.background = context.rounded(
            if (alert) context.palette.accent else context.palette.accentSurface, 20f)
        title.setTextColor(if (alert) context.palette.onAccent else context.palette.textPrimary)
        detail.setTextColor(if (alert) context.palette.onAccent else context.palette.textSecondary)
        layer.visibility = View.VISIBLE
    }

    fun hide() {
        if (::layer.isInitialized) layer.visibility = View.GONE
    }
}
