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
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.divider
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.ripple
import io.github.jcool_j.pocketil.ui.rounded
import io.github.jcool_j.pocketil.ui.sheetCloseButton
import io.github.jcool_j.pocketil.ui.sheetIconButton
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
    var onTransitRouteTo: ((Place) -> Unit)? = null
        set(value) {
            field = value
            if (::transitButton.isInitialized) transitButton.visibility = if (value == null) View.GONE else View.VISIBLE
        }
    var onWalkRouteTo: ((Place) -> Unit)? = null
        set(value) {
            field = value
            if (::walkButton.isInitialized) walkButton.visibility = if (value == null) View.GONE else View.VISIBLE
        }
    var onReport: ((Place) -> Unit)? = null
    var isSaved: ((Place) -> Boolean)? = null
    var onSaveToggle: ((Place) -> Boolean)? = null

    /** Device or map reference point for this card. An area search may
     * have a different, explicitly labeled origin. Null hides the distance. */
    var refPoint: (() -> LatLng?)? = null

    lateinit var card: LinearLayout
        private set
    private lateinit var sheet: Sheet
    private lateinit var scroll: ScrollView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var actions: LinearLayout
    private lateinit var routeButton: TextView
    private lateinit var transitButton: TextView
    private lateinit var walkButton: TextView
    private lateinit var saveButton: TextView
    private lateinit var shareButton: TextView
    private lateinit var callButton: TextView
    private lateinit var websiteButton: TextView
    private lateinit var externalButton: TextView
    private lateinit var routeActions: LinearLayout
    private lateinit var savedActions: LinearLayout
    private lateinit var secondaryActions: LinearLayout
    private lateinit var transitRow: LinearLayout
    private lateinit var quickSave: ImageButton
    private lateinit var quickShare: ImageButton
    private lateinit var headerText: LinearLayout
    private lateinit var rail: HorizontalScrollView
    private lateinit var railButtons: LinearLayout
    private var useRail: Boolean? = null
    private var onSide = false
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
        // Share the title's touch area with the grip. This preserves the
        // 48dp expansion target without putting a blank row above the name.
        title = text(22f, true)
        ViewCompat.setAccessibilityHeading(title, true)
        subtitle = text(14f, false, context.palette.textSecondary)
        headerText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(48)
            foreground = context.ripple()
            setOnClickListener { toggleDetails() }
            addView(title)
            addView(subtitle)
        }
        quickSave = context.sheetIconButton(R.drawable.ic_bookmark_border_24, "שמירת מקום") {
            shownBusiness?.let(::toggleSaved)
        }
        quickShare = context.sheetIconButton(R.drawable.ic_share_24, "שיתוף המקום") {
            shownBusiness?.let(::share)
        }
        val close = context.sheetCloseButton("סגירת כרטיס מקום") { dismiss() }
        handle = FrameLayout(context).apply {
            addView(View(context).apply {
                background = context.rounded(context.palette.handle, 2f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(context.dp(40), context.dp(4), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = context.dp(7) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.TOP
                isBaselineAligned = false
                setPadding(0, context.dp(16), 0, 0)
                addView(headerText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                for (action in listOf(quickSave, quickShare, close)) {
                    addView(action, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
                }
            }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        body.addView(handle)
        actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(8), 0, 0)
        }
        routeButton = action("מסלול", R.drawable.ic_route_24, true, "חישוב מסלול אופליין") {
            onRouteTo?.invoke(it)
        }
        transitButton = action("תחבורה ציבורית", R.drawable.ic_route_24, false, "חישוב מסלול תחבורה ציבורית אופליין") {
            onTransitRouteTo?.invoke(it)
        }.apply { visibility = if (onTransitRouteTo != null) View.VISIBLE else View.GONE }
        walkButton = action("הליכה ברגל", R.drawable.ic_route_24, false, "חישוב מסלול הליכה ברגל, בלי תחבורה") {
            onWalkRouteTo?.invoke(it)
        }.apply { visibility = if (onWalkRouteTo != null) View.VISIBLE else View.GONE }
        externalButton = action("ניווט חיצוני", R.drawable.ic_navigation_24, false, "פתיחת היעד באפליקציית ניווט חיצונית") {
            val p = it
            openIntent(Intent(Intent.ACTION_VIEW,
                Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})")),
                "לא נמצאה אפליקציית ניווט")
        }
        saveButton = action("שמירה", R.drawable.ic_bookmark_border_24, false, "שמירת מקום", ::toggleSaved)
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
        routeActions = LinearLayout(context).apply { isBaselineAligned = false }
        savedActions = LinearLayout(context).apply { isBaselineAligned = false }
        secondaryActions = LinearLayout(context).apply { isBaselineAligned = false }
        transitRow = LinearLayout(context).apply { isBaselineAligned = false }
        railButtons = LinearLayout(context).apply { isBaselineAligned = false }
        rail = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(railButtons)
        }
        body.addView(actions)
        details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(8), 0, 0)
            visibility = View.GONE
        }
        body.addView(details)
        // Attach the action rows once up front so every action exists in the
        // tree before the first layout pass. layoutActionRows() re-parents
        // them on the first measure; transit visibility still follows
        // onTransitRouteTo.
        routeActions.addView(routeButton)
        routeActions.addView(callButton)
        savedActions.addView(saveButton)
        savedActions.addView(shareButton)
        secondaryActions.addView(websiteButton)
        secondaryActions.addView(externalButton)
        transitRow.addView(transitButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        transitRow.addView(walkButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        actions.addView(routeActions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        actions.addView(savedActions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        actions.addView(secondaryActions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        actions.addView(transitRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        sheet.visibility = View.GONE
        return card
    }

    /** In a wide window the card sits at START (right in Hebrew), below the
     * search chrome. Keep at least half the width for browsing and controls. */
    internal fun layoutInHost(hostWidth: Int, topChromeBottom: Int, side: Boolean): Boolean {
        val params = card.layoutParams as? FrameLayout.LayoutParams ?: return false
        val margin = if (side) context.dp(12) else 0
        val width = if (side) {
            minOf(context.dp(360), maxOf(context.dp(224), hostWidth * 2 / 5),
                (hostWidth / 2 - margin).coerceAtLeast(1))
        } else MATCH_PARENT
        val gravity = if (side) Gravity.TOP or Gravity.START else Gravity.BOTTOM
        val top = topChromeBottom + context.dp(if (side) 8 else 64)
        val bottom = margin
        if (params.width == width && params.gravity == gravity && params.topMargin == top &&
            params.bottomMargin == bottom && params.leftMargin == margin && onSide == side) return false
        onSide = side
        card.background = context.rounded(context.palette.surface, 24f).apply {
            if (!side) {
                val r = context.dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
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
        val report = onReport?.takeIf { p.id > 0 }
        hasDetails = info.address != null || info.hours != null || info.phone != null || report != null
        pointCoordsText = null
        title.text = info.name
        subtitle.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        subtitle.text = if (p.id > 0 && !hasDetails) "שעות הפתיחה אינן ידועות" else info.subtitle
        subtitle.visibility = if (subtitle.text == info.name) View.GONE else View.VISIBLE
        actions.visibility = View.VISIBLE
        updateActionButtons(route = onRouteTo != null, call = info.phone != null, save = onSaveToggle != null)
        websiteButton.visibility = if (p.id > 0 && PlaceWebsite.parse(p.website) != null) View.VISIBLE else View.GONE
        loadSaved(p)
        resetRail()

        details.removeAllViews()
        if (hasDetails) details.addView(context.divider())
        info.address?.let { address ->
            detail("כתובת", address, R.drawable.ic_location_on_24) { copyAddress(address) }
        }
        if (info.hours != null) {
            detail("שעות פתיחה במאגר", info.hours, R.drawable.ic_schedule_24)
        } else if (p.id > 0 && hasDetails) {
            val number = info.phone
            if (number == null) detail("שעות פתיחה", "שעות הפתיחה אינן ידועות", R.drawable.ic_schedule_24)
            else detail("שעות הפתיחה אינן ידועות", "חיוג לבירור", R.drawable.ic_schedule_24) { dial(number) }
        }
        info.phone?.let { phone ->
            detail("טלפון", phone, R.drawable.ic_call_24, ltr = true) { dial(phone) }
        }
        report?.let { callback ->
            detail("תיקון פרטי המקום", "הכנת דיווח מקומי", R.drawable.ic_info_24) { callback(p) }
        }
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
        subtitle.visibility = View.VISIBLE
        actions.visibility = View.VISIBLE
        updateActionButtons(route = onRouteTo != null, call = false, save = onSaveToggle != null)
        websiteButton.visibility = View.GONE
        loadSaved(place)
        resetRail()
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
        headerText.isClickable = hasDetails
        headerText.isFocusable = hasDetails
        handle.setOnClickListener(if (hasDetails) View.OnClickListener { toggleDetails() } else null)
        handle.isClickable = hasDetails
        handle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        sheet.open()
        onShown?.invoke()
    }

    private fun toggleDetails() {
        if (hasDetails) setState(if (state == State.PEEK) State.HALF else State.PEEK)
    }

    private var expansionLabel: String? = null

    private fun bind(target: State) {
        state = target
        val peek = target == State.PEEK
        details.visibility = if (hasDetails && !peek) View.VISIBLE else View.GONE
        for (label in listOf(title, subtitle)) {
            label.maxLines = if (hasDetails && peek) 2 else Int.MAX_VALUE
            label.ellipsize = if (hasDetails && peek) TextUtils.TruncateAt.END else null
        }
        val label = when {
            !hasDetails -> null
            peek -> "הצגת פרטי המקום"
            else -> "צמצום פרטי המקום"
        }
        if (label != expansionLabel) {
            expansionLabel = label
            val action = AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK
            if (label == null) ViewCompat.removeAccessibilityAction(headerText, action.id)
            else ViewCompat.replaceAccessibilityAction(headerText, action, label) { _, _ ->
                toggleDetails()
                true
            }
        }
        if (peek) scroll.scrollTo(0, 0)
    }

    private fun toggleSaved(place: Place) {
        try {
            onSaveToggle?.invoke(place)?.let(::updateSaved)
        } catch (_: java.io.IOException) {
            Toast.makeText(context, "לא ניתן לעדכן את השמורים. בדקו את האחסון.", Toast.LENGTH_LONG).show()
        }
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
            quickSave.isEnabled = false
            quickSave.isSelected = false
            quickSave.setColorFilter(context.palette.textPrimary)
            quickSave.setImageResource(R.drawable.ic_bookmark_border_24)
            quickSave.contentDescription = saveButton.contentDescription
            quickSave.tooltipText = saveButton.contentDescription
            quickSave.alpha = .5f
        }
    }

    private fun updateSaved(saved: Boolean) {
        saveButton.text = if (saved) "שמור" else "שמירה"
        saveButton.contentDescription = if (saved) "הסרה מהמקומות השמורים" else "שמירת מקום"
        val icon = if (saved) R.drawable.ic_bookmark_24 else R.drawable.ic_bookmark_border_24
        saveButton.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        quickSave.setImageResource(icon)
        quickSave.isEnabled = true
        quickSave.alpha = 1f
        quickSave.isSelected = saved
        quickSave.setColorFilter(if (saved) context.palette.accent else context.palette.textPrimary)
        quickSave.contentDescription = saveButton.contentDescription
        quickSave.tooltipText = saveButton.contentDescription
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

    private fun resetRail() {
        rail.post {
            if (rail.isShown) rail.scrollTo((railButtons.width - rail.width).coerceAtLeast(0), 0)
        }
    }

    /** Normal phones use a compact row of actions and two header shortcuts.
     * Large text and narrow portrait screens retain their labeled grid. */
    private fun layoutActionRows(cardWidth: Int) {
        val gap = context.dp(8)
        val inline = context.resources.configuration.fontScale <= 1.2f &&
            cardWidth >= context.dp(if (onSide) 248 else 324)
        quickSave.visibility = if (inline && saveButton.visibility == View.VISIBLE) View.VISIBLE else View.GONE
        quickShare.visibility = if (inline) View.VISIBLE else View.GONE
        if (useRail != inline) {
            useRail = inline
            actions.removeAllViews()
            for (row in listOf(routeActions, savedActions, secondaryActions, transitRow, railButtons)) row.removeAllViews()
            if (inline) {
                for (button in listOf(routeButton, callButton, externalButton, websiteButton, transitButton, walkButton)) {
                    railButtons.addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        marginEnd = gap
                    })
                }
                actions.addView(rail, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                resetRail()
            } else {
                fun pair(row: LinearLayout, first: TextView, second: TextView) {
                    row.addView(first)
                    row.addView(second)
                    actions.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        if (row != routeActions) topMargin = gap
                    })
                }
                pair(routeActions, routeButton, callButton)
                pair(savedActions, saveButton, shareButton)
                pair(secondaryActions, websiteButton, externalButton)
                transitRow.addView(transitButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                transitRow.addView(walkButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                actions.addView(transitRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = gap
                })
            }
        }
        if (inline) return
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
        layout(transitRow, transitButton, walkButton)
    }

    private fun detail(label: String, value: String, icon: Int, ltr: Boolean = false,
                       onTap: (() -> Unit)? = null) {
        val valueView = text(15f, false, if (onTap != null) context.palette.accent else context.palette.textPrimary).apply {
            text = value
            if (ltr) textDirection = View.TEXT_DIRECTION_LTR
        }
        details.addView(LinearLayout(context).apply {
            // Keep three short fields above the compact sheet's lower edge.
            // Taller or wrapped text can still grow and scroll naturally.
            minimumHeight = context.dp(52)
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            setPadding(0, context.dp(4), 0, context.dp(4))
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
            if (durationMs == 0L || current == target || current == 0 || !ValueAnimator.areAnimatorsEnabled()) {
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
