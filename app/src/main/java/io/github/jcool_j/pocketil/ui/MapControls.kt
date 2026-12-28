package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import io.github.jcool_j.pocketil.R

/** Non-clickable overlay in the inset map host. Both buttons always have a
 * measured 52dp target. Switching between a row and a column during layout
 * must never place the second child outside a previously measured strip. */
internal class MapControls(context: Context, layers: () -> Unit, locate: () -> Unit) :
    FrameLayout(context) {
    private val layersButton = context.mapControlButton(R.drawable.ic_layers_24, "שכבות מפה", layers).apply {
        // A lighter layer selector with the same measured target as recenter.
        background = android.graphics.drawable.InsetDrawable(background, context.dp(5))
        setPadding(0, 0, 0, 0)
    }
    val locationButton = context.mapControlButton(R.drawable.ic_my_location_24, "המיקום שלי", locate)
    private val sizePx = context.dp(52)
    private val spacing = sizePx + context.dp(12)

    init {
        for (button in listOf(layersButton, locationButton)) {
            addView(button, LayoutParams(sizePx, sizePx, Gravity.END or Gravity.BOTTOM).apply {
                marginEnd = context.dp(12)
            })
        }
    }

    fun position(top: Int, bottom: Int, sideCard: Boolean) {
        val available = height - top - bottom
        val gap = context.dp(6)
        if (available < sizePx + 2 * gap) {
            visibility = View.INVISIBLE
            return
        }
        visibility = View.VISIBLE
        val compact = available < sizePx + spacing + context.dp(24)
        val offset = bottom + minOf(context.dp(16), (available - sizePx) / 2)
        locationButton.translationY = -offset.toFloat()
        // A side sheet and the search field occupy START, leaving END free.
        val layerTop = top + if (sideCard) gap else context.dp(8)
        layersButton.translationY = if (compact) locationButton.translationY
            else (layerTop + sizePx - height).toFloat()
        layersButton.translationX = when {
            !compact -> 0f
            layoutDirection == View.LAYOUT_DIRECTION_RTL -> spacing.toFloat()
            else -> -spacing.toFloat()
        }
    }
}
