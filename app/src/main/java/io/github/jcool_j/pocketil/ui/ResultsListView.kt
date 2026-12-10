package io.github.jcool_j.pocketil.ui

import android.os.Build
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.os.Handler
import android.os.Looper
import android.text.BidiFormatter
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import java.util.Locale

/** The RTL panel below the search bar and category chips. */
class ResultsListView(
    private val scroll: ScrollView,
    private val list: LinearLayout,
    private val fonts: Fonts,
) {
    enum class Content { NONE, SEARCH, CATEGORY, GENERIC, HISTORY, LOADING, MESSAGE }

    var content: Content = Content.NONE
        private set

    /** Also set for category loading and status panels; lets the shell keep the chips available. */
    var categoryLabel: String? = null
        private set

    /** Variant: results take every pixel under the search bar and chips instead of at most half. */
    var fillScreen = false

    var onPlaceSelected: ((Place) -> Unit)? = null
    var onHistorySelected: ((String) -> Unit)? = null
    var onHistoryRemoved: ((String) -> Unit)? = null

    /** Called on every panel change, even if visibility stays the same. */
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    private val ctx get() = list.context
    private val bidi = BidiFormatter.getInstance(true)
    private val resizeHandler = Handler(Looper.getMainLooper())
    private var resizePending = false
    private val resizeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        // Do not change layout params during layout itself. Coalesce callbacks
        // from the root, scroll container and content into one size check.
        if (!resizePending) {
            resizePending = true
            resizeHandler.post {
                resizePending = false
                capHeight()
            }
        }
    }

    init {
        scroll.layoutDirection = View.LAYOUT_DIRECTION_RTL
        list.layoutDirection = View.LAYOUT_DIRECTION_RTL
        scroll.addOnLayoutChangeListener(resizeListener)
        list.addOnLayoutChangeListener(resizeListener)
        // MainActivity has already added the panel to its parent when creating this wrapper.
        (scroll.parent as? View)?.addOnLayoutChangeListener(resizeListener)
    }

    fun show(header: String?, places: List<Place>) =
        showPlaces(header, places, Content.GENERIC)

    fun showSearchResults(places: List<Place>, query: String = "", onSelected: ((Place) -> Unit)? = null) =
        showPlaces(null, places, Content.SEARCH, query = query, onSelected = onSelected)

    fun showCategoryResults(categoryLabel: String, places: List<Place>) =
        showPlaces(categoryLabel, places, Content.CATEGORY, categoryLabel)

    fun showHistory(entries: List<String>) {
        if (entries.isEmpty()) {
            showMessage("חיפוש במאגר העסקים", "אפשר לחפש לפי שם, כתובת או מספר טלפון.")
            return
        }
        begin(Content.HISTORY)
        list.addView(headerView("חיפושים אחרונים"))
        entries.forEachIndexed { i, entry ->
            if (i > 0) list.addView(rowDivider())
            list.addView(historyRow(entry))
        }
        finish()
    }

    fun showLoading(categoryLabel: String? = null) {
        if (content == Content.LOADING && this.categoryLabel == categoryLabel) return
        begin(Content.LOADING, categoryLabel)
        list.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(12))
            addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleSmall).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply { marginEnd = ctx.dp(12) })
            addView(label(if (categoryLabel == null) "מחפש במאגר העסקים…" else "מחפש ${bidi.unicodeWrap(categoryLabel)}…", 14f),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        finish()
    }

    fun showMessage(title: String, body: String? = null, categoryLabel: String? = null, retry: (() -> Unit)? = null) {
        begin(Content.MESSAGE, categoryLabel)
        val message = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(ctx.dp(16), ctx.dp(14), ctx.dp(16), ctx.dp(14))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(label(title, 16f, prominent = true))
            body?.let { addView(label(it, 14f).apply { setPadding(0, ctx.dp(4), 0, 0) }) }
        }
        list.addView(message)
        retry?.let { action ->
            list.addView(ctx.pillButton(fonts, "ניסיון נוסף", R.drawable.ic_refresh_24, false, action).apply {
                minHeight = ctx.dp(48)
                isFocusable = true
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = ctx.dp(16)
                bottomMargin = ctx.dp(12)
            })
        }
        finish()
    }

    fun hide() {
        val wasVisible = scroll.visibility == View.VISIBLE
        content = Content.NONE
        categoryLabel = null
        list.removeAllViews()
        scroll.visibility = View.GONE
        if (wasVisible) onVisibilityChanged?.invoke(false)
    }

    private fun showPlaces(
        header: String?, places: List<Place>, tag: Content, categoryLabel: String? = null,
        query: String = "", onSelected: ((Place) -> Unit)? = null,
    ) {
        if (places.isEmpty()) { hide(); return }
        begin(tag, categoryLabel)
        header?.let { list.addView(headerView(it)) }
        val emphasize = matchHighlighter(query)
        places.forEachIndexed { i, place ->
            if (i > 0) list.addView(rowDivider())
            list.addView(placeRow(place, emphasize) { (onSelected ?: onPlaceSelected)?.invoke(place) })
        }
        finish()
    }

    private fun placeRow(place: Place, emphasize: (String) -> CharSequence, onClick: () -> Unit): View {
        val category = io.github.jcool_j.pocketil.places.CategoryLabels.label(place.category)
        val address = listOfNotNull(place.street, place.city).map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString(", ") { bidi.unicodeWrap(it) }
        val distance = place.distanceMeters.takeIf { it.isFinite() && it >= 0 }?.let(::distanceText)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(60)
            setPaddingRelative(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
            background = ctx.ripple()
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
            setOnClickListener { onClick() }
            val labels = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(emphasize(place.name), 16f, prominent = true, maxLines = 2))
                category?.let { addView(label(it, 13f, maxLines = 1).apply { setPadding(0, ctx.dp(2), 0, 0) }) }
                if (address.isNotEmpty()) addView(label(emphasize(address), 13f, maxLines = 2).apply {
                    textDirection = View.TEXT_DIRECTION_RTL
                })
            }
            addView(android.widget.ImageView(ctx).apply {
                setImageResource(markerRes(place.category))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ctx.dp(32), ctx.dp(32)).apply { marginEnd = ctx.dp(14) })
            addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            distance?.let {
                addView(label(it, 12f, maxLines = 1), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginStart = ctx.dp(12)
                })
            }
        }
    }

    private fun historyRow(entry: String): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = ctx.dp(48)
        val recall = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ctx.dp(48)
            setPaddingRelative(ctx.dp(16), ctx.dp(4), 0, ctx.dp(4))
            background = ctx.ripple()
            isFocusable = true
            contentDescription = "חיפוש חוזר: ${bidi.unicodeWrap(entry)}"
            setOnClickListener { onHistorySelected?.invoke(entry) }
            addView(ctx.iconView(R.drawable.ic_search_24, Palette.textSecondary, 18).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = ctx.dp(12) })
            addView(label(entry, 15f, prominent = true, maxLines = 2).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        addView(recall, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_close_24)
            scaleType = ImageView.ScaleType.CENTER
            background = ctx.ripple()
            setColorFilter(Palette.textSecondary)
            contentDescription = "הסרת ${bidi.unicodeWrap(entry)} מהיסטוריית החיפוש"
            setOnClickListener { onHistoryRemoved?.invoke(entry) }
        }, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
    }

    private fun label(value: CharSequence, size: Float, prominent: Boolean = false, maxLines: Int = Int.MAX_VALUE) =
        TextView(ctx).apply {
            text = value
            typeface = if (prominent) fonts.medium else fonts.regular
            textSize = size
            setTextColor(if (prominent) Palette.textPrimary else Palette.textSecondary)
            gravity = Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
            this.maxLines = maxLines
            if (maxLines != Int.MAX_VALUE) ellipsize = TextUtils.TruncateAt.END
        }

    private fun headerView(title: String) = label(title, 14f, prominent = true).apply {
        setPaddingRelative(ctx.dp(16), ctx.dp(12), ctx.dp(16), ctx.dp(6))
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun rowDivider() = View(ctx).apply {
        setBackgroundColor(Palette.hairline)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 1).apply {
            marginStart = ctx.dp(16)
            marginEnd = ctx.dp(16)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun begin(tag: Content, category: String? = null) {
        content = tag
        categoryLabel = category
        list.removeAllViews()
        scroll.scrollTo(0, 0)
    }

    private fun finish() {
        scroll.visibility = View.VISIBLE
        onVisibilityChanged?.invoke(true)
    }

    private fun distanceText(meters: Double): String = if (meters < 1000) "${meters.toInt()} מ׳"
        else String.format(Locale.forLanguageTag("he-IL"), "%.1f ק״מ", meters / 1000)

    private fun capHeight() {
        if (scroll.visibility != View.VISIBLE) return
        val parent = scroll.parent as? View ?: return
        val margins = scroll.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val available = (parent.height - (margins?.topMargin ?: 0) - (margins?.bottomMargin ?: 0)).coerceAtLeast(0)
        val cap = if (fillScreen) available else minOf(parent.height / 2, available)
        if (cap <= 0) return
        val height = if (fillScreen) available else if (list.height > cap) cap else WRAP_CONTENT
        if (scroll.layoutParams.height != height) scroll.layoutParams = scroll.layoutParams.apply { this.height = height }
    }


    private fun markerRes(category: String?): Int =
        when (io.github.jcool_j.pocketil.map.MarkerManager.iconFor(category)) {
            io.github.jcool_j.pocketil.map.CategoryIcons.FOOD -> R.drawable.map_marker_food
            io.github.jcool_j.pocketil.map.CategoryIcons.HEALTH -> R.drawable.map_marker_health
            io.github.jcool_j.pocketil.map.CategoryIcons.MONEY -> R.drawable.map_marker_money
            io.github.jcool_j.pocketil.map.CategoryIcons.LODGING -> R.drawable.map_marker_lodging
            io.github.jcool_j.pocketil.map.CategoryIcons.EDUCATION -> R.drawable.map_marker_education
            io.github.jcool_j.pocketil.map.CategoryIcons.WORSHIP -> R.drawable.map_marker_worship
            io.github.jcool_j.pocketil.map.CategoryIcons.CIVIC -> R.drawable.map_marker_civic
            io.github.jcool_j.pocketil.map.CategoryIcons.TRANSPORT -> R.drawable.map_marker_transport
            io.github.jcool_j.pocketil.map.CategoryIcons.RETAIL -> R.drawable.map_marker_retail
            io.github.jcool_j.pocketil.map.CategoryIcons.LEISURE -> R.drawable.map_marker_leisure
            else -> R.drawable.map_marker_default
        }
}

/** Only emphasize literal visible matches: corrections must not imply an exact match. */
internal fun matchHighlighter(query: String): (String) -> CharSequence {
    val tokens = query.split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 2 }.distinct().sortedByDescending(String::length).take(8)
    if (tokens.isEmpty()) return { it }
    val pattern = Regex(tokens.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
    return { text ->
        val matches = pattern.findAll(text).iterator()
        if (!matches.hasNext()) text else SpannableString(text).apply {
            for (match in matches) {
                setSpan(StyleSpan(Typeface.BOLD), match.range.first, match.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
