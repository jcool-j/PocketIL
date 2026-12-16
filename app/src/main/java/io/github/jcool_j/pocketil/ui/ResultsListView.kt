package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.os.Build
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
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
import io.github.jcool_j.pocketil.search.AddressCandidate
import java.util.Locale

/** Constrains the sheet during measurement, before pins are framed on the map. */
class ResultsViewport(context: Context) : ScrollView(context) {
    var docked = false
        private set
    private var preserveMapCenter = false

    fun setMode(docked: Boolean, preserveMapCenter: Boolean) {
        if (this.docked == docked && this.preserveMapCenter == preserveMapCenter) return
        this.docked = docked
        this.preserveMapCenter = preserveMapCenter
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.AT_MOST) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val params = layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val top = params?.topMargin ?: 0
        val bottom = params?.bottomMargin ?: 0
        val windowHeight = available + top + bottom
        val maxHeight = when {
            docked && preserveMapCenter -> windowHeight / 2 - bottom - context.dp(16)
            docked -> minOf(windowHeight * 2 / 5, available - context.dp(64))
            preserveMapCenter -> windowHeight / 2 - top - context.dp(16)
            else -> windowHeight / 2
        }.coerceIn(minOf(context.dp(84), available), available)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
    }
}

/** Suggestions below the search bar, or a results sheet docked over the map. */
class ResultsListView(
    private val scroll: ResultsViewport,
    private val list: LinearLayout,
    private val fonts: Fonts,
) {
    enum class Content {
        NONE, SEARCH, CATEGORY, GENERIC, HISTORY, LOADING, MESSAGE, ON_MAP;

        fun docksToMap(passive: Boolean): Boolean =
            passive && (this == SEARCH || this == CATEGORY || this == ON_MAP)
    }

    val isDocked get() = scroll.docked
    private var resultHeading: View? = null

    fun setDocked(value: Boolean) {
        if (isDocked != value) {
            scroll.background = ctx.rounded(android.graphics.Color.WHITE, if (value) 24f else 16f)
            scroll.elevation = ctx.dp(if (value) 6 else 2).toFloat()
        }
        scroll.setMode(value, content == Content.ON_MAP)
        syncResultHeading()
    }

    private fun syncResultHeading() {
        val heading = resultHeading ?: return
        if (isDocked && heading.parent == null) list.addView(heading, 0)
        if (!isDocked && heading.parent === list) list.removeView(heading)
    }

    var content: Content = Content.NONE
        private set

    /** Also set for category loading and status panels; lets the shell keep the chips available. */
    var categoryLabel: String? = null
        private set

    var onPlaceSelected: ((Place) -> Unit)? = null
    var onHistorySelected: ((String) -> Unit)? = null
    var onHistoryRemoved: ((String) -> Unit)? = null

    /** Called on every panel change, even if visibility stays the same. */
    var onVisibilityChanged: ((Boolean) -> Unit)? = null
    /** Fired with the places whenever a non-empty result list is shown. */
    var onPlacesShown: ((List<Place>) -> Unit)? = null

    var keepCamera: Boolean = false
        private set

    private val ctx get() = list.context
    private val bidi = BidiFormatter.getInstance(true)
    init {
        scroll.layoutDirection = View.LAYOUT_DIRECTION_RTL
        scroll.clipToOutline = true
        list.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    fun show(header: String?, places: List<Place>) =
        showPlaces(header, places, Content.GENERIC)

    fun showSearchResults(places: List<Place>, query: String = "", onSelected: ((Place) -> Unit)? = null) =
        showPlaces(null, places, Content.SEARCH, query = query, onSelected = onSelected)

    fun showCategoryResults(categoryLabel: String, places: List<Place>) =
        showPlaces(categoryLabel, places, Content.CATEGORY, categoryLabel)

    internal fun showAddressChoices(addresses: List<AddressCandidate>, places: List<Place>, query: String,
                                    onAddress: (AddressCandidate) -> Unit, onPlace: (Place) -> Unit) {
        begin(Content.SEARCH)
        keepCamera = true
        list.addView(headerView("כתובות במאגר העסקים"))
        addresses.forEach { address ->
            list.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = ctx.dp(58)
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
                background = ctx.ripple()
                isFocusable = true
                if (Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
                setOnClickListener { onAddress(address) }
                addView(label(bidi.unicodeWrap(address.label), 16f, prominent = true, maxLines = 2))
                addView(label("מיקום משוער לפי מאגר העסקים", 13f))
            })
            list.addView(rowDivider())
        }
        if (places.isNotEmpty()) {
            list.addView(headerView("עסקים ונקודות עניין"))
            val emphasize = matchHighlighter(query)
            places.forEachIndexed { i, place ->
                if (i > 0) list.addView(rowDivider())
                list.addView(placeRow(place, emphasize) { onPlace(place) })
            }
        }
        finish()
    }

    internal fun showOnMap(header: String, places: List<Place>, categoryLabel: String? = null,
                           query: String = "", onPlace: ((Place) -> Unit)? = null) {
        showPlaces(header, places, Content.ON_MAP, categoryLabel, query, onPlace)
    }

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
        keepCamera = false
        categoryLabel = null
        resultHeading = null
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
        keepCamera = tag == Content.ON_MAP
        if (header != null) {
            list.addView(headerView(header))
        } else if (tag == Content.SEARCH) {
            resultHeading = headerView(if (places.size == 1) "תוצאה אחת" else "${places.size} תוצאות")
            syncResultHeading()
        }
        val emphasize = matchHighlighter(query)
        places.forEachIndexed { i, place ->
            if (i > 0) list.addView(rowDivider())
            list.addView(placeRow(place, emphasize) { (onSelected ?: onPlaceSelected)?.invoke(place) })
        }
        finish()
        onPlacesShown?.invoke(places)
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
        keepCamera = false
        categoryLabel = category
        resultHeading = null
        list.removeAllViews()
        scroll.scrollTo(0, 0)
    }

    private fun finish() {
        scroll.visibility = View.VISIBLE
        onVisibilityChanged?.invoke(true)
    }

    private fun distanceText(meters: Double): String = if (meters < 1000) "${meters.toInt()} מ׳"
        else String.format(Locale.forLanguageTag("he-IL"), "%.1f ק״מ", meters / 1000)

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
