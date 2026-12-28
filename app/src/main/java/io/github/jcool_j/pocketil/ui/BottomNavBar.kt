package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat

/** PocketIL destinations. Each cell is one named, selectable accessibility target. */
class BottomNavBar(context: Context, private val fonts: Fonts) {

    enum class Tab { EXPLORE, SAVED, SETTINGS }

    data class TabSpec(val tab: Tab, val label: String, val iconRes: Int)

    var onTabSelected: ((Tab) -> Unit)? = null

    private val colors = context.palette
    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(colors.menuSurface)
        elevation = context.dp(3).toFloat()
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
            val icon = ctx.iconView(spec.iconRes, colors.textSecondary)
            pill.addView(icon, FrameLayout.LayoutParams(ctx.dp(24), ctx.dp(24), Gravity.CENTER))
            val badge = android.view.View(ctx).apply {
                background = ctx.rounded(colors.destructive, 5f)
                visibility = android.view.View.GONE
            }
            pill.addView(badge, FrameLayout.LayoutParams(ctx.dp(10), ctx.dp(10),
                Gravity.TOP or Gravity.END))
            badgeByTab[spec.tab] = badge

            val label = TextView(ctx).apply {
                text = spec.label
                textSize = 12f
                typeface = fonts.medium
                setTextColor(colors.textSecondary)
                gravity = Gravity.CENTER
            }
            val cell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, ctx.dp(8), 0, ctx.dp(10))
                foreground = ctx.ripple()
                addView(pill, LinearLayout.LayoutParams(ctx.dp(64), ctx.dp(32)))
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
        cellByTab[tab]?.let { ViewCompat.setStateDescription(it, if (show) "יש עדכון זמין" else null) }
    }

    fun setSelected(tab: Tab) {
        val changed = selected != tab
        selected = tab
        pillByTab.forEach { (t, pill) ->
            val active = t == tab
            val cell = cellByTab.getValue(t)
            if (cell.isSelected == active && !changed) return@forEach
            cell.isSelected = active
            pill.animate().cancel()
            pill.scaleX = 1f
            pill.scaleY = 1f
            pill.background = if (active) pill.context.rounded(colors.accentSurface, 16f) else null
            if (active && changed && pill.isLaidOut && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                pill.scaleX = .88f
                pill.scaleY = .88f
                pill.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            iconByTab[t]?.setColorFilter(if (active) colors.accent else colors.textSecondary)
            labelByTab[t]?.setTextColor(if (active) colors.accent else colors.textSecondary)
        }
    }
}
