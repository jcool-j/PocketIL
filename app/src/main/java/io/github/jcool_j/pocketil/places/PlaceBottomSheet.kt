package io.github.jcool_j.pocketil.places

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.rounded
import org.maplibre.android.geometry.LatLng
import java.util.Locale
import kotlin.math.abs

/**
 * Google-Maps-style place sheet (report stage 4): a draggable bottom card
 * with three states - PEEK (name + actions), HALF (+ details), FULL (all
 * details, scrollable). Replaces the old fixed bottom card while keeping the
 * exact controller contract MainActivity wires up: [shownBusiness],
 * [onFocusPlace], [onShown], [card]/[buildView], [showPlace], [showPoint].
 *
 * No Material/CoordinatorLayout dependency: the sheet resizes itself inside
 * whatever parent it is added to (bottom-anchored FrameLayout today), so the
 * existing MainActivity wiring keeps working unchanged. A later wiring pass
 * can add it MATCH_PARENT x MATCH_PARENT without margins for an edge-to-edge
 * sheet; nothing here depends on the parent's exact bounds.
 *
 * Offline only: navigate opens a geo: intent in the user's installed
 * navigation app; call uses ACTION_DIAL (no CALL_PHONE permission request,
 * direct ACTION_CALL only if the permission was already granted).
 */
open class PlaceBottomSheet(
    private val context: Context,
    private val fonts: Fonts,
) {
    /** Expansion states, collapsed to expanded. */
    enum class State { PEEK, HALF, FULL }

    var shownBusiness: Place? = null
        private set

    /** Current expansion state. */
    var state: State = State.PEEK
        private set

    /** Called when a place is shown, so the map can center on it. */
    var onFocusPlace: ((Place) -> Unit)? = null

    /** Called when the card appears, so overlapping UI (results list) hides. */
    var onShown: (() -> Unit)? = null

    /** Called when the sheet is dismissed (close button or swipe-down). */
    var onDismissed: (() -> Unit)? = null

    /** Called after the sheet settles into a new [State]; lets the host move
     * map buttons (FAB) out of the way. Wired up by MainActivity later. */
    var onStateChanged: ((State) -> Unit)? = null

    /** Called when the user taps "מסלול": in-app offline route to this place
     * (nav/RoutingManager, feature/navigation). */
    var onRouteTo: ((Place) -> Unit)? = null

    /** Saved-state provider and toggle for the "שמירה" pill (שמורים tab).
     * The toggle returns the new saved state so the pill can redraw. */
    var isSaved: ((Place) -> Boolean)? = null
    var onSaveToggle: ((Place) -> Boolean)? = null

    /** Card view contract kept from PlaceCardController: MainActivity adds
     * this view and toggles its visibility. Internally a [PlaceSheetView]. */
    lateinit var card: LinearLayout
        private set

    private lateinit var sheet: PlaceSheetView
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var actionsRow: LinearLayout
    private lateinit var callButton: TextView
    private lateinit var detailsColumn: LinearLayout

    fun buildView(): LinearLayout {
        val sheet = PlaceSheetView(context)
        this.sheet = sheet

        // Drag handle (also the visual affordance for the gesture)
        val handleZone = FrameLayout(context).apply {
            contentDescription = "כרטיס מקום - גרור להגדלה או לצמצום"
        }
        val handleBar = View(context).apply {
            background = context.rounded(Color.rgb(218, 220, 224), 2f)
        }
        handleZone.addView(handleBar, FrameLayout.LayoutParams(
            context.dp(36), context.dp(4), Gravity.CENTER))
        sheet.addView(handleZone, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, context.dp(22)))

        // Header: title + subtitle, with a close button at the end edge
        val headerText = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleView = TextView(context).apply {
            textSize = 18f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            maxLines = 2
        }
        subtitleView = TextView(context).apply {
            textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            maxLines = 2
        }
        headerText.addView(titleView)
        headerText.addView(subtitleView)
        val closeButton = FrameLayout(context).apply {
            contentDescription = "סגירה"
            val iv = ImageView(context).apply {
                setImageResource(R.drawable.ic_close_24)
                setColorFilter(Palette.textSecondary)
            }
            addView(iv, FrameLayout.LayoutParams(
                context.dp(20), context.dp(20), Gravity.CENTER))
            setOnClickListener { dismiss() }
        }
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, context.dp(4))
        }
        headerRow.addView(headerText, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(closeButton, LinearLayout.LayoutParams(
            context.dp(40), context.dp(40)))
        sheet.addView(headerRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Actions: Google-Maps pill row - navigate (filled), route, save, call
        actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        actionsScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(actionsRow)
        }
        rebuildActions()
        sheet.addView(actionsScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Details (visible in HALF/FULL; scrollable when space is tight)
        detailsColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(4), 0, context.dp(4))
        }
        val detailsScroll = NestedScrollView(context).apply {
            addView(detailsColumn, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        sheet.addView(detailsScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        this.card = sheet
        return sheet
    }

    /** Google-Maps action pill row: filled primary + outlined secondaries,
     * 36dp pills with hairline borders (stage 3 menu redesign). */
    private lateinit var actionsScroll: android.widget.HorizontalScrollView
    private lateinit var saveButton: TextView

    private fun rebuildActions() {
        actionsRow.removeAllViews()
        actionsRow.addView(actionPill("ניווט", R.drawable.ic_navigation_24, true) { p -> openNavigation(p) })
        actionsRow.addView(actionPill("מסלול", R.drawable.ic_route_24, false) { p -> onRouteTo?.invoke(p) })
        saveButton = actionPill("שמירה", R.drawable.ic_bookmark_border_24, false) { p ->
            val nowSaved = onSaveToggle?.invoke(p) ?: false
            refreshSavePill(nowSaved)
        }
        actionsRow.addView(saveButton)
        callButton = actionPill("חיוג", R.drawable.ic_call_24, false) { p -> callBusiness(p) }
        actionsRow.addView(callButton)
    }

    private fun refreshSavePill(saved: Boolean) {
        saveButton.text = if (saved) "שמור" else "שמירה"
        saveButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (saved) R.drawable.ic_bookmark_24 else R.drawable.ic_bookmark_border_24, 0, 0, 0)
    }

    private fun actionPill(label: String, iconRes: Int, filled: Boolean, onTap: (Place) -> Unit): TextView {
        val pill = context.pillButton(fonts, label, iconRes, filled) {
            shownBusiness?.let(onTap)
        }
        pill.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(36)).apply {
            setMargins(context.dp(6), context.dp(4), context.dp(6), context.dp(4))
        }
        return pill
    }

    private fun detailRow(text: String, colored: Boolean = false, ltr: Boolean = false): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
            typeface = if (colored) fonts.medium else fonts.regular
            setTextColor(if (colored) Palette.googleBlue else Palette.textSecondary)
            textDirection = if (ltr) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_RTL
            setPadding(0, context.dp(4), 0, context.dp(4))
        }

    /** Shows a business: name, address/category, opening hours, actions.
     * Opens in PEEK state like the Google Maps place sheet. */
    fun showPlace(p: Place) {
        shownBusiness = p
        onShown?.invoke()
        titleView.text = p.name
        titleView.textDirection = View.TEXT_DIRECTION_RTL
        subtitleView.textDirection = View.TEXT_DIRECTION_RTL
        subtitleView.text = listOfNotNull(
            p.category?.takeIf { it.isNotBlank() },
            p.street?.takeIf { it.isNotBlank() },
            p.city?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        subtitleView.visibility = if (subtitleView.text.isBlank()) View.GONE else View.VISIBLE

        // Never show a button for an action with no data behind it
        callButton.visibility =
            if (p.phone.isNullOrBlank()) View.GONE else View.VISIBLE
        actionsScroll.visibility = View.VISIBLE
        refreshSavePill(isSaved?.invoke(p) ?: false)

        detailsColumn.removeAllViews()
        p.openingHours?.takeIf { it.isNotBlank() }?.let {
            detailsColumn.addView(detailRow("שעות פתיחה: $it", colored = true))
        }
        val address = listOfNotNull(
            p.street?.takeIf { it.isNotBlank() },
            p.city?.takeIf { it.isNotBlank() },
        ).joinToString(", ")
        if (address.isNotBlank()) detailsColumn.addView(detailRow("כתובת: $address"))
        p.phone?.takeIf { it.isNotBlank() }?.let {
            detailsColumn.addView(detailRow(it, ltr = true))
        }
        p.category?.takeIf { it.isNotBlank() }?.let {
            detailsColumn.addView(detailRow("קטגוריה: $it"))
        }

        open(State.PEEK)
        onFocusPlace?.invoke(p)
    }

    /** Shows a bare map point (no business): coordinates only, no actions. */
    fun showPoint(point: LatLng) {
        shownBusiness = null
        onShown?.invoke()
        titleView.text = "נקודה במפה"
        // Coordinates and numbers keep a fixed LTR direction under RTL layout
        subtitleView.textDirection = View.TEXT_DIRECTION_LTR
        subtitleView.text = String.format(
            Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
        subtitleView.visibility = View.VISIBLE
        actionsScroll.visibility = View.GONE
        detailsColumn.removeAllViews()
        open(State.PEEK)
    }

    /** Hides the sheet (swipe-down / close button path, no animation). */
    fun hide() {
        dismiss(animate = false)
    }

    /** Expands/collapses to a state; used by the host wiring and by taps. */
    fun setState(target: State, animate: Boolean = true) {
        if (card.visibility != View.VISIBLE) return
        sheet.settleTo(target, animate)
    }

    internal fun dismiss(animate: Boolean = true) {
        shownBusiness = null
        sheet.dismiss(animate)
        onDismissed?.invoke()
    }

    private fun open(target: State) {
        card.visibility = View.VISIBLE
        sheet.show(target)
    }

    /** Navigate: opens the user's installed navigation app (Waze/Google Maps). */
    private fun openNavigation(p: Place) {
        val uri = Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})")
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    /** Call: dials the business. Direct call if CALL_PHONE granted, else dialer. */
    private fun callBusiness(p: Place) {
        val phone = p.phone?.takeIf { it.isNotBlank() } ?: run {
            Toast.makeText(context, "אין מספר טלפון לעסק הזה", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = Uri.parse("tel:$phone")
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CALL_PHONE)
            == PackageManager.PERMISSION_GRANTED) {
            context.startActivity(Intent(Intent.ACTION_CALL, uri))
        } else {
            context.startActivity(Intent(Intent.ACTION_DIAL, uri))
        }
    }

    /**
     * The sheet view itself: a vertical LinearLayout that owns its expanded
     * height and the drag gesture. Heights are derived from the parent's
     * measured height, so it works both in the current WRAP_CONTENT
     * bottom-anchored slot and in a future MATCH_PARENT container.
     */
    private inner class PlaceSheetView(context: Context) : LinearLayout(context) {

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var anchors: IntArray? = null // [peek, half, full] in px
        private var sheetH = LayoutParams.WRAP_CONTENT
        private var animator: ValueAnimator? = null
        private var velocityTracker: VelocityTracker? = null
        private var downRawY = 0f
        private var downHeight = 0
        private var dragCandidate = false
        private var dragging = false

        init {
            orientation = VERTICAL
            setPadding(context.dp(16), 0, context.dp(16), context.dp(12))
            background = context.rounded(Color.WHITE, 20f)
            elevation = context.dp(6).toFloat()
        }

        /** Visible right after show(): natural (wrap) height = PEEK, then the
         * anchors are computed once the parent has been laid out. */
        fun show(target: State) {
            animator?.cancel()
            sheetH = LayoutParams.WRAP_CONTENT
            layoutParams = layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
            state = State.PEEK
            post {
                computeAnchors()
                settleTo(target, animate = false)
            }
        }

        fun dismiss(animate: Boolean) {
            animator?.cancel()
            if (animate && visibility == View.VISIBLE) {
                animateHeightTo(0, 160) {
                    visibility = View.GONE
                    sheetH = LayoutParams.WRAP_CONTENT
                    layoutParams = layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
                    state = State.PEEK
                }
            } else {
                visibility = View.GONE
                sheetH = LayoutParams.WRAP_CONTENT
                layoutParams = layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
                state = State.PEEK
            }
        }

        fun settleTo(target: State, animate: Boolean) {
            val a = anchors ?: run { state = target; return }
            val targetH = a[target.ordinal]
            state = target
            if (animate) animateHeightTo(targetH, 240) { onStateChanged?.invoke(state) }
            else {
                setSheetHeight(targetH)
                onStateChanged?.invoke(state)
            }
        }

        /** peek = natural wrap height (handle + header + actions, details at
         * weight 0-height), half = 50% of the free parent height,
         * full = free parent height (sheet slides over the search bar). */
        private fun computeAnchors() {
            val parent = parent as? View ?: return
            val lp = layoutParams as? MarginLayoutParams
            val freeH = parent.height - (lp?.bottomMargin ?: 0)
            if (freeH <= 0) return
            val widthSpec = MeasureSpec.makeMeasureSpec(
                parent.width - (lp?.leftMargin ?: 0) - (lp?.rightMargin ?: 0),
                MeasureSpec.EXACTLY)
            measure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val peek = measuredHeight.coerceAtMost(freeH)
            anchors = intArrayOf(
                peek,
                maxOf(peek, freeH / 2),
                freeH,
            )
        }

        private fun setSheetHeight(h: Int) {
            sheetH = h
            layoutParams = layoutParams.apply { height = h }
        }

        private fun currentHeight(): Int =
            if (sheetH > 0) sheetH else height

        private fun animateHeightTo(target: Int, durationMs: Long, end: (() -> Unit)? = null) {
            animator?.cancel()
            val anim = ValueAnimator.ofInt(currentHeight(), target)
            animator = anim
            anim.duration = durationMs
            anim.interpolator = DecelerateInterpolator()
            anim.addUpdateListener { setSheetHeight(it.animatedValue as Int) }
            anim.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === anim) {
                        animator = null
                        setSheetHeight(target)
                        end?.invoke()
                    }
                }
            })
            anim.start()
        }

        /** Only the handle/header/actions zone drives the sheet; the details
         * area belongs to its scroll view. */
        private fun inDragZone(y: Float): Boolean {
            val zone = if (actionsRow.visibility == View.VISIBLE)
                actionsRow.bottom else getChildAt(1).bottom
            return y <= zone
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = ev.rawY
                    downHeight = currentHeight()
                    dragCandidate = inDragZone(ev.y)
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragCandidate && !dragging && abs(ev.rawY - downRawY) > touchSlop) {
                        dragging = true
                        animator?.cancel()
                        return true
                    }
                }
            }
            return dragging
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = ev.rawY
                    downHeight = currentHeight()
                    dragCandidate = inDragZone(ev.y)
                    dragging = false
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    if (!dragging && dragCandidate && abs(ev.rawY - downRawY) > touchSlop) {
                        dragging = true
                        animator?.cancel()
                    }
                    if (dragging) {
                        val a = anchors
                        val newH = (downHeight + (downRawY - ev.rawY)).toInt()
                        setSheetHeight(if (a != null) newH.coerceIn(a[0] / 2, a[2]) else newH.coerceAtLeast(0))
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val vt = velocityTracker
                    if (dragging) {
                        dragging = false
                        vt?.computeCurrentVelocity(1000)
                        settleAfterDrag(vt?.yVelocity ?: 0f)
                        vt?.recycle(); velocityTracker = null
                        return true
                    }
                    vt?.recycle(); velocityTracker = null
                    if (dragCandidate) {
                        dragCandidate = false
                        performClick()
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    dragCandidate = false
                    velocityTracker?.recycle(); velocityTracker = null
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }

        override fun performClick(): Boolean {
            super.performClick()
            // Tap on the header cycles peek -> half -> full -> peek,
            // like tapping the collapsed Google Maps sheet.
            settleTo(State.values()[(state.ordinal + 1) % State.values().size], animate = true)
            return true
        }

        private fun settleAfterDrag(yVelocityPxPerSec: Float) {
            val a = anchors ?: return
            val h = currentHeight()
            val flingDown = yVelocityPxPerSec > FLING_VELOCITY
            val flingUp = yVelocityPxPerSec < -FLING_VELOCITY

            if (flingDown && state == State.PEEK && h <= a[0] + touchSlop) {
                this@PlaceBottomSheet.dismiss(animate = true)
                return
            }
            if (h < a[0] * DISMISS_FRACTION && !flingUp) {
                this@PlaceBottomSheet.dismiss(animate = true)
                return
            }
            val target = when {
                flingUp -> State.values().firstOrNull { a[it.ordinal] > h + touchSlop } ?: State.FULL
                flingDown -> State.values().lastOrNull { a[it.ordinal] < h - touchSlop } ?: State.PEEK
                else -> State.values().minByOrNull { abs(a[it.ordinal] - h) } ?: State.PEEK
            }
            settleTo(target, animate = true)
        }

    }
}

/** Fling speed (px/s) that snaps the sheet to the next state. */
private const val FLING_VELOCITY = 600f

/** Drag below this fraction of peek height dismisses the sheet. */
private const val DISMISS_FRACTION = 0.55
