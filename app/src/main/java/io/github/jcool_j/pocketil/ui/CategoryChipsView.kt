package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPaddingRelative(context.dp(4), context.dp(2), context.dp(4), context.dp(2))
    }
    private var selected: TextView? = null

    var selectedCategory: Category? = null
        private set

    init {
        view.addView(row)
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
            setPaddingRelative(ctx.dp(14), ctx.dp(6), ctx.dp(14), ctx.dp(6))
            isFocusable = true
            if (iconRes != 0) {
                androidx.core.content.ContextCompat.getDrawable(ctx, iconRes)?.let { d ->
                    val size = ctx.dp(20)
                    d.setBounds(0, 0, size, size)
                    setCompoundDrawablesRelative(d, null, null, null)
                    compoundDrawablePadding = ctx.dp(6)
                }
                setPaddingRelative(ctx.dp(10), ctx.dp(6), ctx.dp(14), ctx.dp(6))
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
        val fill = GradientDrawable().apply {
            cornerRadius = ctx.dp(24).toFloat()
            setColor(if (active) Palette.activeBlueBg else Color.WHITE)
            setStroke(ctx.dp(1), if (active) Palette.googleBlue else Palette.hairline)
        }
        chip.background = RippleDrawable(ColorStateList.valueOf(0x1A1A73E8), fill, null)
        chip.setTextColor(if (active) Color.rgb(23, 78, 166) else Palette.textPrimary)
        chip.elevation = ctx.dp(if (active) 1 else 3).toFloat()
        chip.isSelected = active
    }
}
