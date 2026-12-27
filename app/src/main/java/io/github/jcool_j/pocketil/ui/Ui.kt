package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Bundled Heebo faces; loaded once in MainActivity and handed to components. */
class Fonts(assets: AssetManager) {
    val regular: Typeface = Typeface.createFromAsset(assets, "fonts/heebo_regular.ttf")
    val medium: Typeface = Typeface.createFromAsset(assets, "fonts/heebo_medium.ttf")
    val bold: Typeface = Typeface.createFromAsset(assets, "fonts/heebo_bold.ttf")
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radiusDp * resources.displayMetrics.density
}

fun Context.iconView(res: Int, tint: Int, sizeDp: Int = 24): ImageView =
    ImageView(this).apply {
        setImageResource(res)
        setColorFilter(tint)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

/** Standard ripple for tappable rows and buttons. */
fun Context.ripple(): android.graphics.drawable.Drawable? {
    val tv = TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
    return androidx.core.content.ContextCompat.getDrawable(this, tv.resourceId)
}

/** One physical pixel, including on high density screens. */
fun Context.divider(): View = View(this).apply {
    setBackgroundColor(palette.hairline)
    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
}

/**
 * Menu row with a 24dp leading icon, title (16sp) + optional subtitle
 * (13sp), 56dp min height, ripple, RTL. Used by settings, saved places and
 * the layers sheet so every menu in the app shares one look.
 */
fun Context.listRow(fonts: Fonts, iconRes: Int?, title: String, subtitle: String? = null,
                    titleColor: Int = palette.textPrimary, onTap: (() -> Unit)? = null): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        setPadding(dp(16), dp(6), dp(16), dp(6))
        textDirection = View.TEXT_DIRECTION_RTL
        if (onTap != null) {
            foreground = ripple()
            setOnClickListener { onTap() }
        }
    }
    if (iconRes != null) {
        row.addView(iconView(iconRes, palette.textSecondary))
    }
    val texts = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (iconRes != null) setPaddingRelative(dp(16), 0, 0, 0)
    }
    texts.addView(TextView(this).apply {
        text = title
        textSize = 16f; typeface = fonts.regular; setTextColor(titleColor)
        textDirection = View.TEXT_DIRECTION_RTL
    })
    if (subtitle != null) {
        texts.addView(TextView(this).apply {
            text = subtitle
            textSize = 13f; typeface = fonts.regular; setTextColor(palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
    }
    row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    return row
}

/** Filled or tonal actions grow past 48dp when the label needs more space. */
fun Context.pillButton(fonts: Fonts, label: String, iconRes: Int?, filled: Boolean,
                       onTap: () -> Unit): TextView =
    TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 14f
        typeface = fonts.medium
        isFocusable = true
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(palette.ripple),
            rounded(if (filled) palette.accent else palette.accentSurface, 32f), null)
        val fg = if (filled) palette.onAccent else palette.accent
        setTextColor(fg)
        if (iconRes != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(fg)
            compoundDrawablePadding = dp(6)
        }
        setPadding(dp(14), 0, dp(14), 0)
        minHeight = dp(48)
        minWidth = dp(48)
        setOnClickListener { onTap() }
    }

/** Section header for menu screens (Google settings style). */
fun Context.sectionHeader(fonts: Fonts, text: String): TextView = TextView(this).apply {
    this.text = text
    textSize = 14f; typeface = fonts.medium; setTextColor(palette.textSecondary)
    setPadding(dp(16), dp(18), dp(16), dp(6))
    textDirection = View.TEXT_DIRECTION_RTL
}

/** Native button semantics and a visible focus ring for keyboard/D-pad users. */
internal fun Context.mapControlButton(icon: Int, label: String, onTap: () -> Unit) =
    android.widget.ImageButton(this).apply {
        contentDescription = label
        tooltipText = label
        setImageResource(icon)
        setColorFilter(palette.textSecondary)
        scaleType = ImageView.ScaleType.CENTER
        setPadding(0, 0, 0, 0)
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        isFocusable = true
        elevation = dp(3).toFloat()
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(palette.ripple),
            android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rounded(palette.surface, 28f).apply {
                    setStroke(dp(2), palette.accent)
                })
                addState(intArrayOf(), rounded(palette.surface, 28f))
            }, null)
        setOnClickListener { onTap() }
    }

/** A small tonal dismiss affordance with a full-sized hit rectangle. */
internal fun Context.sheetCloseButton(label: String, onClose: () -> Unit) =
    sheetIconButton(io.github.jcool_j.pocketil.R.drawable.ic_close_24, label, onClose)

internal fun Context.sheetIconButton(icon: Int, label: String, onTap: () -> Unit) =
    android.widget.ImageButton(this).apply {
        contentDescription = label
        tooltipText = label
        setImageResource(icon)
        setColorFilter(palette.textPrimary)
        scaleType = ImageView.ScaleType.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        background = android.graphics.drawable.InsetDrawable(
            android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),
                rounded(palette.menuSurface, 24f), null), dp(6))
        setPadding(0, 0, 0, 0)
        isFocusable = true
        setOnClickListener { onTap() }
    }
