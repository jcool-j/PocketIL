package io.github.jcool_j.pocketil.ui

import android.app.AlertDialog
import android.content.Context
import android.text.BidiFormatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Geo
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.SavedStore
import io.github.jcool_j.pocketil.places.CategoryLabels
import java.text.NumberFormat

/** The Saved tab reuses rows and lets the user open or explicitly remove individual places. */
class SavedPanel(
    private val context: Context,
    private val fonts: Fonts,
    private val store: SavedStore,
    private val onOpen: (Place) -> Unit,
    /** Reference for distance ordering/labels; null keeps insertion order. */
    private val refPoint: (() -> org.maplibre.android.geometry.LatLng?)? = null,
) {
    lateinit var panel: LinearLayout
        private set
    private lateinit var placesList: ListView
    private lateinit var countView: TextView
    private lateinit var empty: View
    private val adapter = PlacesAdapter()
    private var confirmation: AlertDialog? = null
    private var refSnapshot: org.maplibre.android.geometry.LatLng? = null

    private lateinit var order: TextView
    private lateinit var resize: View
    private var savedOrder = emptyList<Place>()
    private var nearestFirst = true
    private var expanded = false
    internal var onContentsChanged: (() -> Unit)? = null
    internal var onResize: (() -> Unit)? = null
    internal val places get() = adapter.places
    internal var sideWidth = 0
        private set
    internal var exposesMap = false
        private set
    internal val shownCount: Int get() = adapter.count
    internal fun shownPlace(index: Int): Place = adapter.getItem(index)

    val isOpen: Boolean get() = ::panel.isInitialized && panel.visibility == View.VISIBLE
    var onClose: (() -> Unit)? = null

    fun buildView(): LinearLayout {
        panel = context.panelSurface().apply { isClickable = true }
        val (header, _) = context.panelHeader(fonts, "מקומות שמורים", "חזרה למפה") { close() }
        resize = context.sheetIconButton(R.drawable.ic_expand_more_24, "הרחבת רשימת השמורים") {
            expanded = !expanded
            onResize?.invoke()
        }.apply { visibility = View.GONE }
        header.addView(resize, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        panel.addView(header)
        panel.addView(context.divider())
        ViewCompat.setAccessibilityPaneTitle(panel, "מקומות שמורים")

        countView = context.panelText(fonts, "", 14f, context.palette.textSecondary).apply {
            visibility = View.GONE
            setPaddingRelative(context.dp(4), context.dp(12), context.dp(8), context.dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        order = context.pillButton(fonts, "לפי מרחק", null, false) {
            nearestFirst = !nearestFirst
            bindRows()
            placesList.setSelection(0)
        }.apply { visibility = View.GONE }
        panel.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
            addView(countView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(order, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        })

        val stack = FrameLayout(context)
        panel.addView(stack, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        placesList = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(context.palette.hairline)
            dividerHeight = 1
            itemsCanFocus = true
            // Clicks are handled by the separate open and remove targets in each row.
            selector = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        }
        stack.addView(placesList, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        empty = emptyView()
        stack.addView(empty, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        placesList.adapter = adapter
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { confirmation?.dismiss() }
        })
        return panel
    }

    /** The bottom bar already occupies panel.paddingBottom. Keep a scrollable
     * list on short phones and let landscape use a separate map column. */
    internal fun placeInHost(width: Int, height: Int) {
        if (!isOpen || width <= 0 || height <= 0) return
        val params = panel.layoutParams as? FrameLayout.LayoutParams ?: return
        val wide = width > height && width >= context.dp(520)
        val space = height - panel.paddingBottom
        val split = shownCount > 0 && (wide || space >= context.dp(396))
        resize.visibility = if (split && !wide) View.VISIBLE else View.GONE
        resize.rotation = if (expanded) 0f else 180f
        val label = if (expanded) "הצגת השמורים במפה" else "הרחבת רשימת השמורים"
        if (resize.contentDescription != label) {
            resize.contentDescription = label
            resize.tooltipText = label
        }
        exposesMap = split && (wide || !expanded)
        sideWidth = if (split && wide) minOf(context.dp(360), width / 2) else 0
        val w = if (sideWidth > 0) sideWidth else MATCH_PARENT
        val h = if (exposesMap && !wide)
            maxOf(context.dp(236), space * 55 / 100) + panel.paddingBottom else MATCH_PARENT
        val gravity = Gravity.BOTTOM or Gravity.START
        if (params.width == w && params.height == h && params.gravity == gravity) return
        params.width = w
        params.height = h
        params.gravity = gravity
        val radius = if (h == MATCH_PARENT) 0f else context.dp(24).toFloat()
        panel.background = context.rounded(context.palette.surface, 0f).apply {
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        panel.elevation = if (exposesMap) context.dp(2).toFloat() else 0f
        panel.layoutParams = params
    }

    fun open() {
        if (isOpen) return
        expanded = false
        panel.visibility = View.VISIBLE
        refresh()
    }

    internal fun back() {
        if (expanded && resize.visibility == View.VISIBLE) {
            expanded = false
            onResize?.invoke()
        } else close()
    }

    fun close() {
        if (!isOpen) return
        confirmation?.dismiss()
        panel.visibility = View.GONE
        onClose?.invoke()
    }

    // Preserve the distance reference and visible row across camera focus.
    internal fun pauseForPlace(): () -> Unit {
        val index = placesList.firstVisiblePosition
        val top = placesList.getChildAt(0)?.top ?: 0
        val anchor = adapter.places.getOrNull(index)?.id
        val ref = refSnapshot
        close()
        return {
            refreshFrom(ref)
            panel.visibility = View.VISIBLE
            val row = adapter.places.indexOfFirst { it.id == anchor }
            if (adapter.count > 0) placesList.setSelectionFromTop(
                if (row >= 0) row else index.coerceIn(0, adapter.count - 1), top)
        }
    }

    fun refresh() = refreshFrom(refPoint?.invoke())

    private fun refreshFrom(ref: org.maplibre.android.geometry.LatLng?) {
        if (!::panel.isInitialized) return
        refSnapshot = ref
        savedOrder = try {
            store.list()
        } catch (_: java.io.IOException) {
            savedOrder = emptyList()
            adapter.places = emptyList()
            adapter.notifyDataSetChanged()
            order.visibility = View.GONE
            placesList.visibility = View.GONE
            empty.visibility = View.GONE
            countView.visibility = View.VISIBLE
            countView.text = "לא ניתן לקרוא את המקומות השמורים. הקובץ לא שונה."
            if (isOpen) onContentsChanged?.invoke()
            return
        }
        bindRows()
        if (isOpen) onContentsChanged?.invoke()
    }

    /** Sorting should neither touch disk nor move a map a user has panned. */
    private fun bindRows() {
        val ref = refSnapshot
        adapter.places = if (ref == null || !nearestFirst) savedOrder
            else savedOrder.sortedBy { Geo.distanceMeters(ref.latitude, ref.longitude, it.lat, it.lon) }
        adapter.notifyDataSetChanged()
        val count = adapter.count
        order.visibility = if (count > 1 && ref != null) View.VISIBLE else View.GONE
        order.text = if (nearestFirst) "לפי מרחק" else "לפי שמירה"
        order.contentDescription = if (nearestFirst) "מיון לפי מרחק, מעבר לסדר שמירה" else "מיון לפי שמירה, מעבר לסדר מרחק"
        placesList.visibility = if (count == 0) View.GONE else View.VISIBLE
        empty.visibility = if (count == 0) View.VISIBLE else View.GONE
        countView.visibility = if (count == 0) View.GONE else View.VISIBLE
        countView.text = if (count == 1) "מקום שמור אחד" else {
            val number = BidiFormatter.getInstance(true).unicodeWrap(NumberFormat.getIntegerInstance().format(count))
            "$number מקומות שמורים"
        }
    }

    private fun emptyView(): View {
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(28), context.dp(24), context.dp(28), context.dp(24))
            addView(FrameLayout(context).apply {
                background = context.rounded(context.palette.accentSurface, 36f)
                addView(context.iconView(R.drawable.ic_bookmark_border_24, context.palette.accent, 36).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(context.dp(36), context.dp(36), Gravity.CENTER))
            }, LinearLayout.LayoutParams(context.dp(72), context.dp(72)))
            addView(context.panelText(fonts, "עדיין אין מקומות שמורים", 20f, context.palette.textPrimary).apply {
                gravity = Gravity.CENTER
                typeface = fonts.bold
                ViewCompat.setAccessibilityHeading(this, true)
                setPadding(0, context.dp(16), 0, context.dp(6))
            })
            addView(context.panelText(fonts, "פתחו כרטיס של מקום במפה והקישו על סמל הסימנייה. המקומות יישמרו במכשיר הזה.",
                15f, context.palette.textSecondary).apply { gravity = Gravity.CENTER })
            addView(context.pillButton(fonts, "פתיחת המפה", null, true) { close() }.apply {
                minHeight = context.dp(48)
                setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = context.dp(20) })
        }
        return ScrollView(context).apply {
            isFillViewport = true
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun confirmRemove(place: Place) {
        if (confirmation?.isShowing == true) return
        val name = BidiFormatter.getInstance(true).unicodeWrap(place.name)
        confirmation = context.panelConfirmation(
            fonts = fonts,
            title = "להסיר מהמקומות השמורים?",
            message = "המקום $name יוסר מהשמורים. אפשר לשמור אותו שוב מכרטיס המקום.",
            positive = "הסרה",
            onDismiss = { confirmation = null },
        ) {
            try {
                store.remove(place.id)
                refresh()
            } catch (_: java.io.IOException) {
                Toast.makeText(context, "לא ניתן להסיר את המקום. נסו שוב.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private inner class PlacesAdapter : BaseAdapter() {
        var places: List<Place> = emptyList()
        override fun getCount(): Int = places.size
        override fun getItem(position: Int): Place = places[position]
        override fun getItemId(position: Int): Long = places[position].id
        override fun hasStableIds(): Boolean = true
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
            ((convertView as? SavedRow) ?: SavedRow()).apply { bind(getItem(position)) }
    }

    private inner class SavedRow : LinearLayout(context) {
        private val titleView = context.panelText(fonts, "", 16f, context.palette.textPrimary).apply {
            typeface = fonts.medium
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        }
        private val addressView = context.panelText(fonts, "", 14f, context.palette.textSecondary)
        private val openButton = LinearLayout(context).apply {
            orientation = HORIZONTAL
            minimumHeight = context.dp(68)
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(context.dp(16), context.dp(10), context.dp(8), context.dp(10))
            foreground = context.ripple()
            addView(FrameLayout(context).apply {
                background = context.rounded(context.palette.accentSurface, 20f)
                addView(context.iconView(R.drawable.ic_bookmark_24, context.palette.accent, 20).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER))
            }, LinearLayout.LayoutParams(context.dp(40), context.dp(40)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPaddingRelative(context.dp(12), 0, 0, 0)
                addView(titleView)
                addView(addressView)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        private val removeButton = FrameLayout(context).apply {
            foreground = context.ripple()
            addView(context.iconView(R.drawable.ic_delete_24, context.palette.textSecondary, 20),
                FrameLayout.LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER))
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(0, 0, context.dp(8), 0)
            addView(openButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(removeButton, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
        }

        fun bind(place: Place) {
            titleView.text = place.name
            val bidi = BidiFormatter.getInstance(true)
            val address = listOfNotNull(place.street, place.city).filter { it.isNotBlank() }
                .joinToString(", ") { bidi.unicodeWrap(it) }
            val ref = refSnapshot
            val distance = ref?.let { Geo.distanceText(Geo.distanceMeters(it.latitude, it.longitude, place.lat, place.lon)) }
            val category = CategoryLabels.label(place.category)?.takeUnless { it == place.name }
            val subtitle = listOfNotNull(distance, category, address.ifBlank { null }).joinToString(" · ")
            addressView.visibility = if (subtitle.isBlank()) View.GONE else View.VISIBLE
            addressView.text = subtitle
            openButton.contentDescription = if (subtitle.isBlank()) place.name else "${bidi.unicodeWrap(place.name)}, $subtitle"
            openButton.isFocusable = true
            removeButton.isFocusable = true
            openButton.setOnClickListener { onOpen(place) }
            removeButton.contentDescription = "הסרת ${bidi.unicodeWrap(place.name)} מהשמורים"
            removeButton.setOnClickListener { confirmRemove(place) }
        }
    }
}
