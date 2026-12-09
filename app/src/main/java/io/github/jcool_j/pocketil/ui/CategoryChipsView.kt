package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Google-Maps-style category chip row (report stage 3): a horizontal strip
 * of pill chips under the search bar. Single-select: tapping a chip filters
 * to that category; tapping the active chip again clears it. Hebrew labels
 * are display-only; each chip carries the stored DB category ids it queries
 * (values as they appear in israel_directory.db).
 *
 * Styling follows the familiar maps pill: white background, hairline border,
 * blue-tinted background + blue border + blue text when active. The chip text
 * doubles as the accessibility label; touch target is 38dp+ tall.
 */
class CategoryChipsView(context: Context, private val fonts: Fonts) {

    data class Category(val label: String, val dbCategories: Set<String>)

    /** Called when the selection changes; null when nothing is selected. */
    var onSelectionChanged: ((Category?) -> Unit)? = null

    val view: HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
    }

    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    private var selected: TextView? = null
    private var selectedCategory: Category? = null

    init {
        view.addView(row)
    }

    fun setCategories(categories: List<Category>) {
        row.removeAllViews()
        clearSelection()
        val ctx = view.context
        categories.forEachIndexed { i, cat ->
            val chip = TextView(ctx).apply {
                text = cat.label
                textSize = 14f
                typeface = fonts.medium
                gravity = Gravity.CENTER
                setPadding(ctx.dp(14), 0, ctx.dp(14), 0)
                setOnClickListener { toggle(cat, this) }
            }
            style(chip, active = false)
            row.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, ctx.dp(38)).apply {
                marginStart = if (i == 0) ctx.dp(12) else ctx.dp(8)
                marginEnd = if (i == categories.lastIndex) ctx.dp(12) else 0
            })
        }
    }

    /** Clears the active chip (e.g. when a free-text search takes over). */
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
            selected?.let { style(it, active = false) }
            selected = chip
            selectedCategory = cat
            style(chip, active = true)
            onSelectionChanged?.invoke(cat)
        }
    }

    private fun style(chip: TextView, active: Boolean) {
        val ctx = chip.context
        chip.background = GradientDrawable().apply {
            cornerRadius = ctx.dp(19).toFloat()
            setColor(if (active) Color.rgb(232, 240, 254) else Color.WHITE)
            setStroke(ctx.dp(1), if (active) Palette.googleBlue else Color.rgb(218, 220, 224))
        }
        chip.setTextColor(if (active) Palette.googleBlue else Palette.textPrimary)
        chip.elevation = ctx.dp(1).toFloat()
    }
}
