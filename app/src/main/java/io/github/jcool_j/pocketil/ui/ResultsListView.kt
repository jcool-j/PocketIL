package io.github.jcool_j.pocketil.ui

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import java.util.Locale

/**
 * The floating results list under the search bar (report stage 4). Renders:
 *  - rich place rows: name, then category / address / city / distance,
 *  - search-history rows: tap to search again, X to forget one entry,
 *  - a single message row for "no results" / "database not installed".
 *
 * [content] records what produced the visible rows, so a tap handler can
 * tell a search result from a map-tap result (only the former updates the
 * search history). The list height is capped at half the screen so results
 * never cover the whole map.
 */
class ResultsListView(
    private val scroll: ScrollView,
    private val list: LinearLayout,
    private val fonts: Fonts,
) {
    /** What the list currently shows. */
    enum class Content { NONE, SEARCH, GENERIC, HISTORY, MESSAGE }

    var content: Content = Content.NONE
        private set

    /** Called when a place row is tapped. */
    var onPlaceSelected: ((Place) -> Unit)? = null
    /** Called when a history row is tapped (not its remove button). */
    var onHistorySelected: ((String) -> Unit)? = null
    /** Called when a history row's remove button is tapped. */
    var onHistoryRemoved: ((String) -> Unit)? = null

    /** Called whenever the list card appears or disappears (stage 3: lets the
     * main shell hide the category chips while results are up and track the
     * RESULTS screen layer). */
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    /** Generic place list with an optional header (map-tap results). */
    fun show(header: String?, places: List<Place>) =
        showPlaces(header, places, Content.GENERIC)

    /** Live search results: rich rows tagged so taps can update history. */
    fun showSearchResults(places: List<Place>) =
        showPlaces(null, places, Content.SEARCH)

    /** Recent searches, most recent first. */
    fun showHistory(entries: List<String>) {
        list.removeAllViews()
        if (entries.isEmpty()) { hide(); return }
        content = Content.HISTORY
        scroll.visibility = View.VISIBLE
        list.addView(headerView("חיפושים אחרונים"))
        entries.forEachIndexed { i, entry ->
            if (i > 0) list.addView(divider())
            list.addView(historyRow(entry))
        }
        capHeight()
        onVisibilityChanged?.invoke(true)
    }

    /** One status line, e.g. "no results" or "database not installed". */
    fun showMessage(text: String) {
        list.removeAllViews()
        content = Content.MESSAGE
        scroll.visibility = View.VISIBLE
        val ctx = list.context
        list.addView(TextView(ctx).apply {
            this.text = text
            typeface = fonts.regular
            textSize = 14f
            setTextColor(Palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(ctx.dp(16), ctx.dp(18), ctx.dp(16), ctx.dp(18))
            textDirection = View.TEXT_DIRECTION_RTL
        })
        capHeight()
        onVisibilityChanged?.invoke(true)
    }

    fun hide() {
        val wasVisible = scroll.visibility == View.VISIBLE
        list.removeAllViews()
        content = Content.NONE
        scroll.visibility = View.GONE
        if (wasVisible) onVisibilityChanged?.invoke(false)
    }

    // ---- rows ----------------------------------------------------------------

    private fun showPlaces(header: String?, places: List<Place>, tag: Content) {
        list.removeAllViews()
        if (places.isEmpty()) { hide(); return }
        content = tag
        scroll.visibility = View.VISIBLE
        if (header != null) list.addView(headerView(header))
        places.forEachIndexed { i, p ->
            if (i > 0) list.addView(divider())
            list.addView(placeRow(p))
        }
        capHeight()
        onVisibilityChanged?.invoke(true)
    }

    private fun placeRow(p: Place): View {
        val ctx = list.context
        val sub = (listOfNotNull(
            p.category?.takeIf { it.isNotBlank() },
            p.street?.takeIf { it.isNotBlank() },
            p.city?.takeIf { it.isNotBlank() },
        ) + distanceText(p.distanceMeters)).joinToString(" · ")
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
            background = ripple()
            setOnClickListener { onPlaceSelected?.invoke(p) }
            addView(TextView(ctx).apply {
                text = p.name
                typeface = fonts.medium
                textSize = 15f
                setTextColor(Palette.textPrimary)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                textDirection = View.TEXT_DIRECTION_RTL
            })
            if (sub.isNotBlank()) {
                addView(TextView(ctx).apply {
                    text = sub
                    typeface = fonts.regular
                    textSize = 13f
                    setTextColor(Palette.textSecondary)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_RTL
                    setPadding(0, ctx.dp(2), 0, 0)
                })
            }
        }
    }

    private fun historyRow(entry: String): View {
        val ctx = list.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ripple()
            setOnClickListener { onHistorySelected?.invoke(entry) }
        }
        row.addView(ctx.iconView(R.drawable.ic_search_24, Palette.textSecondary, 18).apply {
            val p = ctx.dp(14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(p, p, p, p)
        })
        row.addView(TextView(ctx).apply {
            text = entry
            typeface = fonts.regular
            textSize = 15f
            setTextColor(Palette.textPrimary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_RTL
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ctx.iconView(R.drawable.ic_close_24, Palette.textSecondary, 16).apply {
            val p = ctx.dp(14)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setPadding(p, p, p, p)
            contentDescription = "הסרה מההיסטוריה"
            setOnClickListener { onHistoryRemoved?.invoke(entry) }
        })
        return row
    }

    private fun headerView(text: String): View {
        val ctx = list.context
        return TextView(ctx).apply {
            this.text = text
            typeface = fonts.bold
            textSize = 13f
            setTextColor(Palette.textSecondary)
            setPadding(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(4))
            textDirection = View.TEXT_DIRECTION_RTL
        }
    }

    private fun divider(): View {
        val ctx = list.context
        return View(ctx).apply {
            setBackgroundColor(DIVIDER_COLOR)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1
            ).apply { setMargins(ctx.dp(16), 0, ctx.dp(16), 0) }
        }
    }

    // ---- helpers --------------------------------------------------------------

    private fun ripple(): android.graphics.drawable.Drawable? {
        val ta = list.context.obtainStyledAttributes(
            intArrayOf(android.R.attr.selectableItemBackground)
        )
        val d = ta.getDrawable(0)
        ta.recycle()
        return d
    }

    private fun distanceText(meters: Double): String =
        if (meters < 1000) "${meters.toInt()} מ׳"
        else String.format(Locale.US, "%.1f ק״מ", meters / 1000)

    /** Reset to wrap-content, then cap at half the parent height so a long
     * list never covers the whole map. */
    private fun capHeight() {
        scroll.layoutParams = scroll.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        scroll.post {
            val parent = scroll.parent as? View ?: return@post
            val max = (parent.height * 0.5).toInt()
            if (max > 0 && scroll.height > max) {
                scroll.layoutParams = scroll.layoutParams.apply { height = max }
            }
        }
    }

    private companion object {
        val DIVIDER_COLOR = Color.argb(0x14, 0, 0, 0)
    }
}
