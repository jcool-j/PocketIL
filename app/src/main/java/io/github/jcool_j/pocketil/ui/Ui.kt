package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.widget.LinearLayout

/** Shared colors (Google-Maps palette). Single source for every screen component. */
object Palette {
    val googleBlue = Color.rgb(26, 115, 232)
    val textPrimary = Color.rgb(32, 33, 36)
    val textSecondary = Color.rgb(95, 99, 104)
}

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
