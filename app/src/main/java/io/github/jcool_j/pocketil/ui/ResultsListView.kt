package io.github.jcool_j.pocketil.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.data.Place
import java.util.Locale

/** The floating results list under the search bar. Owns row rendering;
 * callers supply an optional header and the places to show. */
class ResultsListView(
    private val scroll: ScrollView,
    private val list: LinearLayout,
    private val fonts: Fonts,
) {
    /** Called when a result row is tapped. */
    var onPlaceSelected: ((Place) -> Unit)? = null

    fun show(header: String?, places: List<Place>) {
        list.removeAllViews()
        if (places.isEmpty()) { hide(); return }
        scroll.visibility = View.VISIBLE
        val ctx = list.context
        if (header != null) {
            list.addView(TextView(ctx).apply {
                text = header
                typeface = fonts.bold
                setTextColor(Palette.textPrimary)
                setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(4))
                textDirection = View.TEXT_DIRECTION_RTL
            })
        }
        for (p in places) {
            list.addView(TextView(ctx).apply {
                text = buildString {
                    append(p.name)
                    val sub = listOfNotNull(
                        p.street?.takeIf { it.isNotBlank() } ?: p.city?.takeIf { it.isNotBlank() },
                        if (p.distanceMeters < 1000) "${p.distanceMeters.toInt()} מ׳"
                        else String.format(Locale.US, "%.1f ק״מ", p.distanceMeters / 1000),
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) append("\n$sub")
                }
                typeface = fonts.regular
                setTextColor(Palette.textPrimary)
                setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
                textDirection = View.TEXT_DIRECTION_RTL
                setOnClickListener { onPlaceSelected?.invoke(p) }
            })
        }
    }

    fun hide() {
        list.removeAllViews()
        scroll.visibility = View.GONE
    }
}
