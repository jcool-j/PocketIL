package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.jcool_j.pocketil.R

/**
 * Google-Maps-style bottom navigation bar (stage 3): white bar, hairline top
 * border, icon-over-label tabs. The active tab gets the blue pill highlight
 * behind its icon and blue text, inactive tabs are gray.
 *
 * Tabs today: Explore (map), Saved, Settings. The set is a plain list, so
 * renaming/reordering tabs later is a one-line change in MainActivity.
 */
class BottomNavBar(context: Context, private val fonts: Fonts) {

    enum class Tab { EXPLORE, SAVED, SETTINGS }

    data class TabSpec(val tab: Tab, val label: String, val iconRes: Int)

    var onTabSelected: ((Tab) -> Unit)? = null

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(Color.WHITE)
        elevation = context.dp(8).toFloat()
    }

    private val cellByTab = mutableMapOf<Tab, LinearLayout>()
    private val pillByTab = mutableMapOf<Tab, FrameLayout>()
    private val badgeByTab = mutableMapOf<Tab, android.view.View>()
    private val iconByTab = mutableMapOf<Tab, android.widget.ImageView>()
    private val labelByTab = mutableMapOf<Tab, TextView>()
    private var selected: Tab = Tab.EXPLORE

    fun build(specs: List<TabSpec>) {
        val ctx = view.context
        view.removeAllViews()
        cellByTab.clear()
        pillByTab.clear()
        badgeByTab.clear()
        iconByTab.clear()
        labelByTab.clear()
        specs.forEach { spec ->
            val pill = FrameLayout(ctx)
            val icon = ctx.iconView(spec.iconRes, Palette.textSecondary)
            pill.addView(icon, FrameLayout.LayoutParams(ctx.dp(24), ctx.dp(24), Gravity.CENTER))
            val badge = android.view.View(ctx).apply {
                background = ctx.rounded(Palette.destructive, 5f)
                visibility = android.view.View.GONE
            }
            pill.addView(badge, FrameLayout.LayoutParams(ctx.dp(10), ctx.dp(10),
                Gravity.TOP or Gravity.END))
            badgeByTab[spec.tab] = badge

            val label = TextView(ctx).apply {
                text = spec.label
                textSize = 11f
                typeface = fonts.medium
                setTextColor(Palette.textSecondary)
                gravity = Gravity.CENTER
            }
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, ctx.dp(8), 0, ctx.dp(10))
                foreground = ctx.ripple()
                addView(pill, LinearLayout.LayoutParams(ctx.dp(52), ctx.dp(28)))
                addView(label)
                contentDescription = spec.label
                isFocusable = true
                pill.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                label.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener {
                    setSelected(spec.tab)
                    onTabSelected?.invoke(spec.tab)
                }
            }
            cellByTab[spec.tab] = cell
            pillByTab[spec.tab] = pill
            iconByTab[spec.tab] = icon
            labelByTab[spec.tab] = label
            view.addView(cell, LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        setSelected(selected)
    }

    /** Small red dot on a tab (e.g. "an update is waiting in settings"). */
    fun setBadge(tab: Tab, show: Boolean) {
        badgeByTab[tab]?.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
    }

    fun setSelected(tab: Tab) {
        selected = tab
        pillByTab.forEach { (t, pill) ->
            val active = t == tab
            cellByTab[t]?.isSelected = active
            pill.background = if (active) pill.context.rounded(Palette.activeBlueBg, 14f) else null
            iconByTab[t]?.setColorFilter(if (active) Palette.googleBlue else Palette.textSecondary)
            labelByTab[t]?.setTextColor(if (active) Palette.googleBlue else Palette.textSecondary)
        }
    }
}
