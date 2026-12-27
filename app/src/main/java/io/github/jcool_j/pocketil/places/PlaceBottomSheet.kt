package io.github.jcool_j.pocketil.places

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.divider
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.ripple
import io.github.jcool_j.pocketil.ui.rounded
import org.maplibre.android.geometry.LatLng
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Persistent, map-anchored place sheet. The host owns map focus, route and saved places. */
open class PlaceBottomSheet(private val context: Context, private val fonts: Fonts) {
    enum class State { PEEK, HALF, FULL }

    var shownBusiness: Place? = null
        private set
    var state: State = State.PEEK
        private set

    var onFocusPlace: ((Place) -> Unit)? = null
    var onShown: (() -> Unit)? = null
    var onDismissed: (() -> Unit)? = null
    var onStateChanged: ((State) -> Unit)? = null
    var onRouteTo: ((Place) -> Unit)? = null
    var isSaved: ((Place) -> Boolean)? = null
    var onSaveToggle: ((Place) -> Boolean)? = null

    /** Reference point for the peek line's distance label (camera/user),
     * same source the results list uses. Null hides the distance. */
    var refPoint: (() -> LatLng?)? = null

    lateinit var card: LinearLayout
        private set
    private lateinit var sheet: Sheet
    private lateinit var scroll: ScrollView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var actions: LinearLayout
    private lateinit var routeButton: TextView
    private lateinit var saveButton: TextView
    private lateinit var shareButton: TextView
    private lateinit var callButton: TextView
    private lateinit var websiteButton: TextView
    private lateinit var externalButton: TextView
    private lateinit var routeActions: LinearLayout
    private lateinit var savedActions: LinearLayout
    private lateinit var secondaryActions: LinearLayout
    private lateinit var details: LinearLayout
    private lateinit var handle: FrameLayout
    private var hasDetails = false
    private var pointCoordsText: String? = null

    fun buildView(): LinearLayout {
        if (::card.isInitialized) return card
        sheet = Sheet()
        card = sheet
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(context.dp(16), 0, context.dp(16), context.dp(16))
        }
        scroll = ScrollView(context).apply {
            isFillViewport = false
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        sheet.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        handle = FrameLayout(context).apply {
            foreground = context.ripple()
            isFocusable = true
            setOnClickListener { toggleDetails() }
            addView(View(context).apply {
                background = context.rounded(context.palette.textSecondary, 2f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(context.dp(40), context.dp(4), Gravity.CENTER))
        }
        // The 48dp handle target overlaps no button and can be used by a keyboard or TalkBack.
        body.addView(handle, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(48)))
        title = text(23f, true)
        ViewCompat.setAccessibilityHeading(title, true)
        subtitle = text(14f, false, context.palette.textSecondary)
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(subtitle)
        }
        val close = ImageButton(context).apply {
            background = context.ripple()
            setImageResource(R.drawable.ic_close_24)
            imageTintList = ColorStateList.valueOf(context.palette.textSecondary)
            contentDescription = "סגירת כרטיס מקום"
            setOnClickListener { dismiss() }
        }
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.TOP
            addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(close, LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply {
                marginStart = context.dp(4)
            })
        })

        actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(8), 0, 0)
        }
        routeButton = action("מסלול", R.drawable.ic_route_24, true, "חישוב מסלול אופליין") {
            onRouteTo?.invoke(it)
        }
        externalButton = action("ניווט חיצוני", R.drawable.ic_navigation_24, false, "פתיחת היעד באפליקציית ניווט חיצונית") {
            val p = it
            openIntent(Intent(Intent.ACTION_VIEW,
                Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})")),
                "לא נמצאה אפליקציית ניווט")
        }
        saveButton = action("שמירה", R.drawable.ic_bookmark_border_24, false, "שמירת מקום") { p ->
            try {
                onSaveToggle?.invoke(p)?.let(::updateSaved)
            } catch (_: java.io.IOException) {
                Toast.makeText(context, "לא ניתן לעדכן את השמורים. בדקו את האחסון.", Toast.LENGTH_LONG).show()
            }
        }
        callButton = action("חיוג", R.drawable.ic_call_24, false, "חיוג לעסק") { p ->
            PlaceDetails(p).phone?.let(::dial)
        }
        websiteButton = action("אתר העסק", R.drawable.ic_public_24, false, "פתיחת אתר העסק בדפדפן") { p ->
            if (p.id > 0) PlaceWebsite.parse(p.website)?.let { website ->
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(website)).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
                }
                openIntent(intent, "לא נמצא דפדפן לפתיחת אתר העסק")
            }
        }
        shareButton = action("שיתוף", R.drawable.ic_share_24, false, "שיתוף המקום", ::share)
        routeActions = actionRow(routeButton, callButton)
        actions.addView(routeActions)
        savedActions = actionRow(saveButton, shareButton)
        actions.addView(savedActions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })
        secondaryActions = actionRow(websiteButton, externalButton)
        actions.addView(secondaryActions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })
        body.addView(actions)
        details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(16), 0, 0)
            visibility = View.GONE
        }
        body.addView(details)
        sheet.visibility = View.GONE
        return card
    }

    /** In a wide window the card sits at START (right in Hebrew), below the
     * search chrome. Keep at least half the width for browsing and controls. */
    internal fun layoutInHost(hostWidth: Int, topChromeBottom: Int, side: Boolean): Boolean {
        val params = card.layoutParams as? FrameLayout.LayoutParams ?: return false
        val margin = context.dp(12)
        val width = if (side) {
            minOf(context.dp(360), maxOf(context.dp(224), hostWidth * 2 / 5),
                (hostWidth / 2 - margin).coerceAtLeast(1))
        } else MATCH_PARENT
        val gravity = if (side) Gravity.TOP or Gravity.START else Gravity.BOTTOM
        val top = topChromeBottom + context.dp(if (side) 8 else 64)
        val bottom = if (side) margin else context.dp(24)
        if (params.width == width && params.gravity == gravity && params.topMargin == top &&
            params.bottomMargin == bottom) return false
        params.width = width
        params.gravity = gravity
        params.setMargins(margin, top, margin, bottom)
        card.layoutParams = params
        sheet.onPlacementChanged()
        return true
    }

    fun showPlace(p: Place, focus: Boolean = true) {
        val ref = try { refPoint?.invoke() } catch (_: Exception) { null }
        val meters = ref?.let {
            io.github.jcool_j.pocketil.data.Geo.distanceMeters(it.latitude, it.longitude, p.lat, p.lon)
        }
        val info = PlaceDetails(p, meters)
        shownBusiness = p
        hasDetails = true
        pointCoordsText = null
        title.text = info.name
        subtitle.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        subtitle.text = info.subtitle
        actions.visibility = View.VISIBLE
        updateActionButtons(route = onRouteTo != null, call = info.phone != null, save = onSaveToggle != null)
        websiteButton.visibility = if (p.id > 0 && PlaceWebsite.parse(p.website) != null) View.VISIBLE else View.GONE
        loadSaved(p)

        details.removeAllViews()
        details.addView(context.divider())
        detail("כתובת", info.address ?: "אין כתובת במאגר", R.drawable.ic_location_on_24,
            onTap = info.address?.let { address -> { copyAddress(address) } })
        detail("שעות פתיחה", info.hours ?: "אין שעות פתיחה במאגר", R.drawable.ic_schedule_24)
        detail("טלפון", info.phone ?: "אין מספר במאגר", R.drawable.ic_call_24, ltr = info.phone != null,
            onTap = info.phone?.let { phone -> { dial(phone) } })
        open()
        if (focus) onFocusPlace?.invoke(p)
    }

    /** Fills in "near <address>" for a dropped point once the tap's nearby
     * lookup lands (Google shows a close address, not raw coordinates).
     * Ignored while a real business is shown; null restores coordinates. */
    fun updatePointVicinity(label: String?) {
        if (hasDetails) return
        val coords = pointCoordsText ?: return
        if (label != null) {
            subtitle.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            subtitle.text = label
        } else {
            subtitle.textDirection = View.TEXT_DIRECTION_LTR
            subtitle.text = coords
        }
    }

    fun showPoint(point: LatLng) {
        // A dropped point is a real destination: it can be routed to and
        // saved, like in Google Maps. The synthetic Place gets a stable
        // negative id derived from its coordinates (DB ids are positive), so
        // the saved-places toggle works for it like for any business.
        val place = pointPlace(point)
        shownBusiness = place
        hasDetails = false
        title.text = place.name
        pointCoordsText = String.format(Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
        subtitle.textDirection = View.TEXT_DIRECTION_LTR
        subtitle.text = pointCoordsText
        actions.visibility = View.VISIBLE
        updateActionButtons(route = onRouteTo != null, call = false, save = onSaveToggle != null)
        websiteButton.visibility = View.GONE
        loadSaved(place)
        details.removeAllViews()
        open()
    }

    internal fun pointPlace(point: LatLng): Place {
        // ~1m resolution; lat fits 24 bits signed, lon fits 25, kept apart.
        val la = (point.latitude * 1e5).roundToInt().toLong() and 0xFFFFFF
        val lo = (point.longitude * 1e5).roundToInt().toLong() and 0xFFFFFF
        return Place(-1L - ((la shl 24) or lo), "נקודה במפה", null, null, null,
            null, null, point.latitude, point.longitude, 0.0)
    }

    private fun updateActionButtons(route: Boolean, call: Boolean, save: Boolean) {
        routeButton.visibility = if (route) View.VISIBLE else View.GONE
        callButton.visibility = if (call) View.VISIBLE else View.GONE
        saveButton.visibility = if (save) View.VISIBLE else View.GONE
        routeActions.visibility = if (route || call) View.VISIBLE else View.GONE
    }

    fun hide() = dismiss(animate = false)

    fun setState(target: State, animate: Boolean = true) {
        if (card.visibility == View.VISIBLE) sheet.settleTo(target, animate)
    }

    internal fun dismiss(animate: Boolean = true) {
        if (::card.isInitialized && card.visibility == View.VISIBLE) sheet.close(animate)
    }

    private fun open() {
        handle.isClickable = hasDetails
        handle.isFocusable = hasDetails
        handle.importantForAccessibility = if (hasDetails) View.IMPORTANT_FOR_ACCESSIBILITY_YES
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        sheet.open()
        onShown?.invoke()
    }

    private fun toggleDetails() {
        if (hasDetails) setState(if (state == State.PEEK) State.HALF else State.PEEK)
    }

    private fun bind(target: State) {
        state = target
        val peek = target == State.PEEK
        details.visibility = if (hasDetails && !peek) View.VISIBLE else View.GONE
        for (label in listOf(title, subtitle)) {
            label.maxLines = if (peek) 2 else Int.MAX_VALUE
            label.ellipsize = if (peek) TextUtils.TruncateAt.END else null
        }
        handle.contentDescription = if (peek) "הצגת פרטי המקום" else "צמצום פרטי המקום"
        if (peek) scroll.scrollTo(0, 0)
    }

    private fun loadSaved(place: Place) {
        saveButton.isEnabled = true
        try {
            updateSaved(isSaved?.invoke(place) ?: false)
        } catch (_: java.io.IOException) {
            saveButton.isEnabled = false
            saveButton.text = "שמורים לא זמינים"
            saveButton.contentDescription = "לא ניתן לקרוא את המקומות השמורים"
            saveButton.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
        }
    }

    private fun updateSaved(saved: Boolean) {
        saveButton.text = if (saved) "שמור" else "שמירה"
        saveButton.contentDescription = if (saved) "הסרה מהמקומות השמורים" else "שמירת מקום"
        saveButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (saved) R.drawable.ic_bookmark_24 else R.drawable.ic_bookmark_border_24, 0, 0, 0)
    }

    private fun action(label: String, icon: Int, filled: Boolean, description: String,
                       onTap: (Place) -> Unit): TextView = context.pillButton(fonts, label, icon, filled) {
        shownBusiness?.let(onTap)
    }.apply {
        minHeight = context.dp(48)
        setPaddingRelative(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
        contentDescription = description
        isFocusable = true
    }

    private fun actionRow(first: View, second: View) = LinearLayout(context).apply {
        // A fixed minimum touch height with WRAP_CONTENT leaves room for font scaling.
        isBaselineAligned = false
        addView(first, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        addView(second, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    private fun layoutActionRows(cardWidth: Int) {
        val gap = context.dp(8)
        val halfWidth = (cardWidth - context.dp(32) - gap) / 2
        // Do not squeeze a single label word onto multiple lines, even at large
        // system text sizes. Stacking plus the sheet's scroll keeps it readable.
        fun fitsHalf(button: TextView): Boolean {
            val iconWidth = button.compoundDrawablesRelative[0]?.intrinsicWidth?.plus(button.compoundDrawablePadding) ?: 0
            val textRoom = halfWidth - button.paddingStart - button.paddingEnd - iconWidth
            return halfWidth >= context.dp(48) &&
                button.text.toString().split(' ').all { button.paint.measureText(it) <= textRoom }
        }
        fun layout(row: LinearLayout, first: TextView, second: TextView, preferPair: Boolean = true) {
            val bothVisible = first.visibility == View.VISIBLE && second.visibility == View.VISIBLE
            val paired = preferPair && (!bothVisible || (fitsHalf(first) && fitsHalf(second)))
            val orientation = if (paired) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (row.orientation != orientation) row.orientation = orientation
            fun configure(button: View, gapEnd: Int, gapTop: Int) {
                val params = button.layoutParams as LinearLayout.LayoutParams
                val width = if (paired) 0 else MATCH_PARENT
                val height = if (paired) MATCH_PARENT else WRAP_CONTENT
                val weight = if (paired) 1f else 0f
                if (params.width == width && params.height == height && params.weight == weight &&
                    params.marginEnd == gapEnd && params.topMargin == gapTop) return
                params.width = width
                params.height = height
                params.weight = weight
                params.marginEnd = gapEnd
                params.topMargin = gapTop
                button.layoutParams = params
            }
            configure(first, if (paired && bothVisible) gap else 0, 0)
            configure(second, 0, if (!paired && bothVisible) gap else 0)
        }
        layout(routeActions, routeButton, callButton)
        layout(savedActions, saveButton, shareButton)
        layout(secondaryActions, websiteButton, externalButton, cardWidth <= context.dp(360))
    }

    private fun detail(label: String, value: String, icon: Int, ltr: Boolean = false,
                       onTap: (() -> Unit)? = null) {
        val valueView = text(15f, false, if (onTap != null) context.palette.accent else context.palette.textPrimary).apply {
            text = value
            if (ltr) textDirection = View.TEXT_DIRECTION_LTR
        }
        details.addView(LinearLayout(context).apply {
            minimumHeight = context.dp(56)
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(0, context.dp(8), 0, context.dp(8))
            if (onTap != null) {
                contentDescription = "$label: $value"
                foreground = context.ripple()
                isFocusable = true
                setOnClickListener { onTap() }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            }
            val labelView = text(13f, true, context.palette.textSecondary).apply { text = label }
            if (onTap != null) {
                labelView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                valueView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(android.widget.ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(context.palette.textSecondary)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply {
                marginEnd = context.dp(16)
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(labelView)
                addView(valueView)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        details.addView(context.divider())
    }

    private fun text(sp: Float, strong: Boolean, color: Int = context.palette.textPrimary) = TextView(context).apply {
        textSize = sp
        typeface = if (strong) fonts.bold else fonts.regular
        setTextColor(color)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun share(p: Place) {
        val info = PlaceDetails(p)
        val body = buildString {
            append(info.name)
            info.address?.let { append('\n').append(it) }
            append('\n').append("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(info.name)})")
        }
        openIntent(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
        }, "אין אפליקציה שיכולה לקבל שיתוף")
    }

    private fun copyAddress(address: String) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("כתובת", address))
            Toast.makeText(context, "הכתובת הועתקה", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("PlaceBottomSheet.copyAddress", e)
        }
    }

    // Open the dialer so a tap never places a call before the user sees the number.
    private fun dial(phone: String) = openIntent(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)),
        "לא נמצאה אפליקציית חיוג")

    private fun openIntent(intent: Intent, unavailable: String) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private inner class Sheet : LinearLayout(context) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var peek = 0
        private var full = 0
        private var expanded = 0
        private var desiredHeight = WRAP_CONTENT
        private var animator: ValueAnimator? = null
        private var tracker: VelocityTracker? = null
        private var downX = 0f
        private var downY = 0f
        private var downHeight = 0
        private var candidate = false
        private var dragging = false
        private var closing = false
        private var generation = 0
        private val parentLayoutListener = OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) {
                if (visibility == View.VISIBLE && !closing) invalidateAnchorsAfterResize()
            }
        }

        init {
            orientation = VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = context.rounded(context.palette.surface, 28f)
            clipToOutline = true
            elevation = context.dp(8).toFloat()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            (parent as? View)?.addOnLayoutChangeListener(parentLayoutListener)
            refreshAnchors()
        }

        override fun onDetachedFromWindow() {
            (parent as? View)?.removeOnLayoutChangeListener(parentLayoutListener)
            stopAnimation()
            resetGesture()
            super.onDetachedFromWindow()
        }

        fun open() {
            generation++
            closing = false
            stopAnimation()
            resetGesture()
            bind(State.PEEK)
            peek = 0
            full = 0
            expanded = 0
            assignHeight(WRAP_CONTENT)
            visibility = View.VISIBLE
            refreshAnchors()
        }

        fun onPlacementChanged() {
            if (visibility == View.VISIBLE && !closing) invalidateAnchorsAfterResize()
        }

        private fun invalidateAnchorsAfterResize() {
            resetGesture()
            stopAnimation()
            // Don't reuse the old panel's fixed height or its drag targets.
            peek = 0
            full = 0
            expanded = 0
            assignHeight(WRAP_CONTENT)
            refreshAnchors()
        }

        private fun refreshAnchors() {
            val version = generation
            post {
                if (version == generation && visibility == View.VISIBLE && !dragging && !closing && measureAnchors()) {
                    settleTo(state, animate = false)
                }
            }
        }

        private fun measureAnchors(): Boolean {
            val host = parent as? View ?: return false
            val margins = layoutParams as? MarginLayoutParams
            val room = host.height - host.paddingTop - host.paddingBottom -
                (margins?.topMargin ?: 0) - (margins?.bottomMargin ?: 0)
            val availableWidth = host.width - host.paddingLeft - host.paddingRight -
                (margins?.leftMargin ?: 0) - (margins?.rightMargin ?: 0)
            val width = margins?.width?.takeIf { it > 0 }?.coerceAtMost(availableWidth) ?: availableWidth
            if (room <= 0 || width <= 0) return false
            layoutActionRows(width)
            val compact = isCompactPortrait(width, room)
            val was = state
            val scrollY = scroll.scrollY
            bind(State.PEEK)
            val widthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            val peekLimit = if (compact) compactLimit(State.PEEK, room) else room
            scroll.measure(widthSpec, MeasureSpec.makeMeasureSpec(peekLimit, MeasureSpec.AT_MOST))
            peek = scroll.measuredHeight.coerceIn(1, peekLimit)
            if (hasDetails) {
                bind(State.HALF)
                // Limit the card, never the text or touch targets; the owned ScrollView
                // keeps every action and detail reachable at large system font sizes.
                val fullLimit = if (compact) compactLimit(State.FULL, room) else room
                scroll.measure(widthSpec, MeasureSpec.makeMeasureSpec(fullLimit, MeasureSpec.AT_MOST))
                full = scroll.measuredHeight.coerceIn(peek, fullLimit)
                val halfLimit = if (compact) compactLimit(State.HALF, room) else (room * .78f).toInt()
                expanded = full.coerceAtMost(maxOf(peek, halfLimit))
            } else {
                full = peek
                expanded = peek
            }
            bind(was)
            if (was != State.PEEK) scroll.scrollTo(0, scrollY)
            return true
        }

        private fun anchor(target: State): Int = when (target) {
            State.PEEK -> peek
            State.HALF -> expanded
            State.FULL -> full
        }

        fun settleTo(requested: State, animate: Boolean) {
            if (closing) return
            val next = if (hasDetails) requested else State.PEEK
            bind(next)
            if (peek == 0 && !measureAnchors()) return
            val target = anchor(next)
            resize(target, if (animate) 210 else 0) { onStateChanged?.invoke(state) }
        }

        fun close(animate: Boolean) {
            if (closing && animate) return
            closing = true
            generation++
            resetGesture()
            resize(0, if (animate) 160 else 0) {
                visibility = View.GONE
                shownBusiness = null
                bind(State.PEEK)
                assignHeight(WRAP_CONTENT)
                closing = false
                onDismissed?.invoke()
            }
        }

        private fun isCompactPortrait(width: Int, room: Int): Boolean {
            val gravity = (layoutParams as? FrameLayout.LayoutParams)?.gravity ?: return false
            return (gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM &&
                (width <= context.dp(360) || room <= context.dp(500))
        }

        private fun compactLimit(target: State, room: Int): Int {
            val fraction = when (target) {
                State.PEEK -> .62f
                State.HALF -> .70f
                State.FULL -> .78f
            }
            return (room * fraction).toInt().coerceAtLeast(1)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Keep the outer LayoutParams WRAP_CONTENT: a fixed height makes
            // FrameLayout ignore its available space on the first resize pass.
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val room = MeasureSpec.getSize(heightMeasureSpec)
            val unbounded = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED
            layoutActionRows(width)
            val cappedHeightSpec = if (desiredHeight >= 0) {
                val height = if (unbounded) desiredHeight else minOf(desiredHeight, room)
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            } else if (!unbounded && room > 0 && isCompactPortrait(width, room)) {
                // Apply the limit on the first layout, before the anchors are posted.
                MeasureSpec.makeMeasureSpec(compactLimit(state, room), MeasureSpec.AT_MOST)
            } else heightMeasureSpec
            super.onMeasure(widthMeasureSpec, cappedHeightSpec)
        }

        private fun assignHeight(value: Int) {
            if (desiredHeight != value) {
                desiredHeight = value
                requestLayout()
            }
        }

        private fun currentHeight() = desiredHeight.takeIf { it >= 0 } ?: height

        private fun stopAnimation() {
            animator?.apply { removeAllListeners(); removeAllUpdateListeners(); cancel() }
            animator = null
        }

        private fun resize(target: Int, durationMs: Long, end: () -> Unit) {
            stopAnimation()
            val current = currentHeight()
            if (durationMs == 0L || current == target || current == 0) {
                assignHeight(target)
                end()
                return
            }
            animator = ValueAnimator.ofInt(current, target).apply {
                duration = durationMs
                interpolator = DecelerateInterpolator()
                addUpdateListener { assignHeight(it.animatedValue as Int) }
                doOnEnd { animator = null; end() }
                start()
            }
        }

        private fun ValueAnimator.doOnEnd(end: () -> Unit) {
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = end()
            })
        }

        private fun resetGesture() {
            tracker?.recycle()
            tracker = null
            candidate = false
            dragging = false
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (!closing && ev.actionMasked == MotionEvent.ACTION_DOWN) {
                resetGesture()
                downX = ev.rawX
                downY = ev.rawY
                downHeight = currentHeight()
                candidate = ev.y + scroll.scrollY <= handle.bottom && peek > 0
                if (candidate) tracker = VelocityTracker.obtain()
            }
            // The sheet moves while the gesture is active. Track in screen coordinates.
            tracker?.let { velocity ->
                val sample = MotionEvent.obtain(ev)
                sample.offsetLocation(ev.rawX - ev.x, ev.rawY - ev.y)
                velocity.addMovement(sample)
                sample.recycle()
            }
            val handled = super.dispatchTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) resetGesture()
            return handled
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (candidate && ev.actionMasked == MotionEvent.ACTION_MOVE &&
                abs(ev.rawY - downY) > slop && abs(ev.rawY - downY) > abs(ev.rawX - downX)) {
                stopAnimation()
                dragging = true
            }
            return dragging
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (closing) return true
            if (candidate && !dragging && event.actionMasked == MotionEvent.ACTION_MOVE) onInterceptTouchEvent(event)
            if (dragging) when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val max = if (hasDetails) full else peek
                    assignHeight((downHeight + downY - event.rawY).toInt().coerceIn(peek / 2, max))
                }
                MotionEvent.ACTION_UP -> {
                    tracker?.computeCurrentVelocity(1000)
                    finishDrag(tracker?.yVelocity ?: 0f)
                }
                MotionEvent.ACTION_CANCEL -> settleTo(state, animate = true)
            }
            return candidate || dragging || super.onTouchEvent(event)
        }

        private fun finishDrag(velocity: Float) {
            val h = currentHeight()
            val fling = context.dp(650)
            if ((h < peek * .65 && velocity >= -fling) ||
                (state == State.PEEK && h <= peek && velocity > fling)) {
                this@PlaceBottomSheet.dismiss()
                return
            }
            val choices = if (hasDetails) State.values().toList().distinctBy(::anchor) else listOf(State.PEEK)
            val next = when {
                velocity < -fling -> choices.firstOrNull { anchor(it) > h + slop } ?: choices.last()
                velocity > fling -> choices.lastOrNull { anchor(it) < h - slop } ?: State.PEEK
                else -> choices.minByOrNull { abs(anchor(it) - h) } ?: State.PEEK
            }
            settleTo(next, animate = true)
        }
    }
}
