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
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.places.PlaceDetails
import io.github.jcool_j.pocketil.search.AddressCandidate
import java.util.Locale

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
    private var title = "תוצאות"

    fun setDocked(value: Boolean) {
        if (isDocked != value) {
            scroll.background = ctx.rounded(ctx.palette.surface, if (value) 24f else 16f)
            scroll.elevation = ctx.dp(if (value) 6 else 2).toFloat()
        }
        scroll.setMode(value, content == Content.ON_MAP)
        scroll.heading.text = title
        scroll.syncHeading()
    }

    var content: Content = Content.NONE
        private set

    /** Also set for category loading and status panels; lets the shell keep the chips available. */
    var categoryLabel: String? = null
        private set

    internal var onAddressCard: ((AddressCandidate) -> Unit)? = null
    var onPlaceSelected: ((Place) -> Unit)? = null
    internal var onOptionsApplied: ((List<Place>) -> Unit)? = null
    private val expandedInfo = mutableListOf<TextView>()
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
        scroll.heading.typeface = fonts.medium
        scroll.onStageChanged = { stage ->
            expandedInfo.forEach { it.visibility = if (stage == ResultsViewport.Stage.FULL) View.VISIBLE else View.GONE }
        }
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
        list.addView(headerView("כתובות במאגר המקומי"))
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
                addView(label(address.source.detail, 13f, maxLines = 2))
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

    internal fun showAddressArea(address: AddressCandidate, places: List<Place>) {
        val title = address.label + " (" + address.source.short + ")"
        showPlaces(title, places, Content.ON_MAP, address = address)
    }

    internal fun showOnMap(header: String, places: List<Place>, categoryLabel: String? = null,
                           query: String = "", fromAreaCenter: Boolean = false, onPlace: ((Place) -> Unit)? = null) {
        showPlaces(header, places, Content.ON_MAP, categoryLabel, query, onPlace, fromAreaCenter)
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

    internal fun showEmptyArea(category: String?) {
        begin(Content.ON_MAP, category)
        keepCamera = true
        title = "לא נמצאו תוצאות באזור המוצג"
        // The heading is only visible when docked.
        list.addView(label("אפשר להזיז את המפה ולחפש שוב.", 15f).apply {
            setPaddingRelative(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(16))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        finish()
    }

    internal fun pauseForPlace(): () -> Unit {
        val restore = scroll.rememberPosition()
        scroll.visibility = View.GONE
        return {
            scroll.visibility = View.VISIBLE
            restore()
        }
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
        val hadContent = content != Content.NONE
        content = Content.NONE
        keepCamera = false
        categoryLabel = null
        title = "תוצאות"
        list.removeAllViews()
        expandedInfo.clear()
        scroll.setOptions(null)
        scroll.visibility = View.GONE
        if (hadContent) onVisibilityChanged?.invoke(false)
    }

    private fun showPlaces(
        header: String?, places: List<Place>, tag: Content, categoryLabel: String? = null,
        query: String = "", onSelected: ((Place) -> Unit)? = null, fromAreaCenter: Boolean = false,
        address: AddressCandidate? = null,
    ) {
        if (places.isEmpty() && address == null) { hide(); return }
        begin(tag, categoryLabel)
        keepCamera = tag == Content.ON_MAP
        val emphasize = matchHighlighter(query)
        fun render(matches: List<Place>) {
            expandedInfo.clear()
            list.removeAllViews()
            val count = if (matches.size == 1) "תוצאה אחת" else "${matches.size} תוצאות"
            title = when {
                address != null -> header.orEmpty()
                fromAreaCenter && categoryLabel == null -> "$count באזור המוצג"
                header == null -> count
                else -> "$header · $count"
            }
            if (header != null && tag == Content.GENERIC) list.addView(headerView(header))
            scroll.heading.text = title
            scroll.syncHeading()
            if (address != null) {
                list.addView(label("מסלול ושמירה · ${address.source.short}", 15f, prominent = true, maxLines = 2).apply {
                    minHeight = ctx.dp(48)
                    gravity = Gravity.CENTER_VERTICAL
                    setPaddingRelative(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(8))
                    setTextColor(ctx.palette.accent)
                    background = ctx.ripple()
                    isFocusable = true
                    setOnClickListener { onAddressCard?.invoke(address) }
                })
                if (matches.isNotEmpty()) list.addView(headerView("עסקים ליד הכתובת"))
            }
            if (matches.isEmpty()) list.addView(headerView(if (places.isEmpty()) "לא נמצאו עסקים ליד הכתובת."
                else "אין תוצאות עם הסינון שנבחר. אפשר להסיר מסנן."))
            matches.forEachIndexed { i, place ->
                if (i > 0) list.addView(rowDivider())
                list.addView(placeRow(place, emphasize, fromAreaCenter) { (onSelected ?: onPlaceSelected)?.invoke(place) })
            }
        }
        if (tag != Content.GENERIC && places.size > 1) {
            val options = ResultOptions(places)
            if (options.available.isNotEmpty()) scroll.setOptions(optionStrip(options) {
                val matches = options.rows()
                render(matches)
                scroll.updateOptions(options.active)
                onOptionsApplied?.invoke(matches)
            })
        }
        render(places)
        finish()
        onPlacesShown?.invoke(places)
    }

    private fun optionStrip(options: ResultOptions, applyOptions: () -> Unit): View {
        val row = LinearLayout(ctx).apply { setPaddingRelative(ctx.dp(16), 0, ctx.dp(8), 0) }
        for (option in options.available) {
            val chip = label(option.label, 14f, prominent = true).apply {
                gravity = Gravity.CENTER
                minHeight = ctx.dp(48)
                setPaddingRelative(ctx.dp(12), ctx.dp(6), ctx.dp(12), ctx.dp(6))
                isFocusable = true
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.ToggleButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = host.isSelected
                        info.isSelected = false
                    }
                }
                fun update() {
                    isSelected = options.checked(option)
                    text = if (isSelected) "✓ ${option.label}" else option.label
                    setTextColor(if (isSelected) ctx.palette.accent else ctx.palette.textPrimary)
                    val fill = ctx.rounded(if (isSelected) ctx.palette.accentSurface else ctx.palette.menuSurface, 10f)
                    if (isSelected) fill.setStroke(ctx.dp(1), ctx.palette.accent)
                    background = android.graphics.drawable.InsetDrawable(
                        android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ctx.palette.ripple),
                            fill, null), 0, ctx.dp(5), 0, ctx.dp(5))
                }
                update()
                setOnClickListener {
                    options.toggle(option)
                    update()
                    applyOptions()
                }
            }
            row.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = ctx.dp(8) })
        }
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    private fun placeRow(place: Place, emphasize: (String) -> CharSequence,
                         fromAreaCenter: Boolean = false, onClick: () -> Unit): View {
        val details = PlaceDetails(place)
        val category = details.category
        val address = listOfNotNull(place.street, place.city).map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString(", ") { bidi.unicodeWrap(it) }
        val distance = place.distanceMeters.takeIf { it.isFinite() && it >= 0 }?.let {
            if (fromAreaCenter) "${distanceText(it)} ממרכז האזור" else distanceText(it)
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = place
            minimumHeight = ctx.dp(76)
            setPaddingRelative(ctx.dp(16), ctx.dp(10), ctx.dp(16), ctx.dp(10))
            background = ctx.ripple()
            isFocusable = true
            if (Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
            setOnClickListener { onClick() }
            val labels = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(label(emphasize(details.name), 16f, prominent = true, maxLines = 2))
                listOfNotNull(category, distance?.let { bidi.unicodeWrap(it) }).joinToString(" · ")
                    .takeIf { it.isNotEmpty() }?.let { summary ->
                        addView(label(summary, 13f, maxLines = 2).apply { setPadding(0, ctx.dp(2), 0, 0) })
                    }
                if (address.isNotEmpty()) addView(label(emphasize(address), 13f, maxLines = 2).apply {
                    textDirection = View.TEXT_DIRECTION_RTL
                })
                details.hours?.let { hours ->
                    val info = label(hours, 13f, maxLines = 2).apply {
                        setPadding(0, ctx.dp(3), 0, 0)
                        textDirection = View.TEXT_DIRECTION_RTL
                        visibility = if (scroll.stage == ResultsViewport.Stage.FULL) View.VISIBLE else View.GONE
                    }
                    expandedInfo.add(info)
                    addView(info)
                }
            }
            addView(android.widget.ImageView(ctx).apply {
                setImageResource(markerRes(place.category))
                background = ctx.rounded(ctx.palette.menuSurface, 20f)
                val inset = ctx.dp(5)
                setPadding(inset, inset, inset, inset)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)).apply { marginEnd = ctx.dp(14) })
            addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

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
            addView(ctx.iconView(R.drawable.ic_history_24, ctx.palette.textSecondary, 20).apply {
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
            setColorFilter(ctx.palette.textSecondary)
            contentDescription = "הסרת ${bidi.unicodeWrap(entry)} מהיסטוריית החיפוש"
            setOnClickListener { onHistoryRemoved?.invoke(entry) }
        }, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
    }

    private fun label(value: CharSequence, size: Float, prominent: Boolean = false, maxLines: Int = Int.MAX_VALUE) =
        TextView(ctx).apply {
            text = value
            typeface = if (prominent) fonts.medium else fonts.regular
            textSize = size
            setTextColor(if (prominent) ctx.palette.textPrimary else ctx.palette.textSecondary)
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
        setBackgroundColor(ctx.palette.hairline)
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
        title = "תוצאות"
        list.removeAllViews()
        expandedInfo.clear()
        scroll.setOptions(null)
        scroll.resetSheet()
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
