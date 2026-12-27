package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.VectorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** One selected category at most. Off-screen chips can be reached by scrolling or focus. */
class CategoryChipsView(context: Context, private val fonts: Fonts) {
    data class Category(val label: String, val dbCategories: Set<String>, val iconRes: Int = 0)

    var onSelectionChanged: ((Category?) -> Unit)? = null

    /** When set, a trailing "More" action chip (not selectable) is appended
     * to the row and tapping it fires this callback. */
    var onMore: (() -> Unit)? = null
    var moreIconRes: Int = 0

    val view = HorizontalScrollView(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPaddingRelative(context.dp(2), 0, context.dp(2), 0)
    }
    private var selected: TextView? = null

    var selectedCategory: Category? = null
        private set

    init {
        view.addView(row)
        // HorizontalScrollView stores the distance from the physical left.
        // Preserve the reader's position from START when the column resizes.
        view.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
            val oldWidth = oldR - oldL
            val delta = oldWidth - (r - l)
            if (oldWidth > 0 && delta != 0 && view.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                view.scrollTo((view.scrollX + delta).coerceAtLeast(0), 0)
            }
        }
    }

    fun setCategories(categories: List<Category>) {
        val previous = selectedCategory
        clearSelection()
        row.removeAllViews()
        val ctx = view.context
        categories.forEachIndexed { i, cat ->
            val active = cat == previous
            val chip = baseChip(ctx, cat.label, cat.iconRes).apply {
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.ToggleButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = host.isSelected
                        info.isSelected = false // Avoid reading the selection state twice.
                    }
                }
                setOnClickListener { toggle(cat, this) }
            }
            style(chip, active)
            if (active) {
                selected = chip
                selectedCategory = cat
            }
            row.addView(chip, chipLayout(ctx, spaced = i > 0))
        }
        onMore?.let { more ->
            val chip = baseChip(ctx, "עוד", moreIconRes).apply {
                contentDescription = "עוד קטגוריות"
                setOnClickListener { more() }
            }
            style(chip, active = false)
            row.addView(chip, chipLayout(ctx, spaced = true))
        }
    }

    private fun baseChip(ctx: Context, label: String, iconRes: Int): TextView =
        TextView(ctx).apply {
            text = label
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            textSize = 14f
            typeface = fonts.medium
            gravity = Gravity.CENTER
            minWidth = ctx.dp(48)
            minHeight = ctx.dp(48)
            setPaddingRelative(ctx.dp(12), ctx.dp(7), ctx.dp(12), ctx.dp(7))
            isFocusable = true
            if (iconRes != 0) {
                androidx.core.content.ContextCompat.getDrawable(ctx, iconRes)?.mutate()?.let { d ->
                    val size = ctx.dp(18)
                    d.setBounds(0, 0, size, size)
                    setCompoundDrawablesRelative(d, null, null, null)
                    compoundDrawablePadding = ctx.dp(6)
                }
                setPaddingRelative(ctx.dp(11), ctx.dp(7), ctx.dp(12), ctx.dp(7))
            }
        }

    private fun chipLayout(ctx: Context, spaced: Boolean) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { marginStart = if (spaced) ctx.dp(8) else 0 }

    /** Reset without launching a query or dismissing a newer text results panel. */
    fun clearSelection() {
        selected?.let { style(it, active = false) }
        selected = null
        selectedCategory = null
    }

    private fun toggle(cat: Category, chip: TextView) {
        if (selectedCategory == cat) {
            clearSelection()
            onSelectionChanged?.invoke(null)
        } else {
            clearSelection()
            selected = chip
            selectedCategory = cat
            style(chip, active = true)
            onSelectionChanged?.invoke(cat)
        }
    }

    private fun style(chip: TextView, active: Boolean) {
        val ctx = chip.context
        val palette = ctx.palette
        // A compact visible pill inside the full 48dp interactive band.
        val inset = ctx.dp(5)
        val fill = ctx.rounded(if (active) palette.accentSurface else palette.surface, 28f)
        if (active) fill.setStroke(ctx.dp(1), palette.accent)
        val ink = if (active) palette.accent else palette.textPrimary
        (chip.compoundDrawablesRelative[0] as? VectorDrawable)?.setTint(ink)
        val start = chip.paddingStart
        val end = chip.paddingEnd
        chip.background = InsetDrawable(
            RippleDrawable(ColorStateList.valueOf(palette.ripple), fill, null), 0, inset, 0, inset)
        chip.setPaddingRelative(start, ctx.dp(7), end, ctx.dp(7))
        chip.setTextColor(ink)
        chip.elevation = ctx.dp(2).toFloat()
        chip.isSelected = active
    }
}
