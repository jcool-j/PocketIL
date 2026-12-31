package io.github.jcool_j.pocketil.ui.route

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.rounded
import io.github.jcool_j.pocketil.ui.divider
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.sheetCloseButton
import io.github.jcool_j.pocketil.ui.sheetIconButton

/** A route summary over a pannable map. The activity owns the route and GPS. */
class RoutePanel(private val context: Context, private val fonts: Fonts) {
    var onBoundsChanged: (() -> Unit)? = null
    var onOverview: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null
    var onClearRoute: (() -> Unit)? = null
    var onStartNavigation: (() -> Unit)? = null

    private lateinit var root: FrameLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var title: TextView
    private lateinit var destination: TextView

    val isShowing: Boolean get() = ::root.isInitialized && root.visibility == View.VISIBLE
    private lateinit var overview: View
    private var toggleSteps: (() -> Unit)? = null
    internal var expanded = false
        private set
    private var side = false
    val visibleSheetHeight get() = if (isShowing && !side) scroll.height else 0
    val sideWidth get() = if (isShowing && side) scroll.width + context.dp(12) else 0

    fun buildView(): FrameLayout {
        if (::root.isInitialized) return root
        root = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val h = MeasureSpec.getSize(heightMeasureSpec)
                val wide = w > h && w >= context.dp(520)
                val margin = if (wide) context.dp(12) else 0
                val params = scroll.layoutParams as FrameLayout.LayoutParams
                params.width = if (wide) minOf(context.dp(360), w / 2 - margin) else MATCH_PARENT
                params.gravity = if (wide) Gravity.TOP or Gravity.START else Gravity.BOTTOM
                val top = if (wide) margin else (h * if (expanded) .24f else .46f).toInt()
                params.setMargins(margin, top, margin, margin)
                if (wide != side) {
                    side = wide
                    scroll.background = panelBackground()
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            visibility = View.GONE
            elevation = context.dp(12).toFloat()
        }
        // Leave the rest of the map bright and reachable for pan and zoom.
        body = column().apply {
            setPaddingRelative(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
        }
        scroll = ScrollView(context).apply {
            isClickable = true
            clipToOutline = true
            background = panelBackground()
            elevation = context.dp(6).toFloat()
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (l != ol || t != ot || r != or || b != ob) onBoundsChanged?.invoke()
            }
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        overview = context.sheetIconButton(R.drawable.ic_route_24, "הצגת כל המסלול") {
            overview.visibility = View.GONE
            onOverview?.invoke()
        }.apply {
            visibility = View.GONE
            elevation = context.dp(4).toFloat()
        }
        root.addView(overview, FrameLayout.LayoutParams(context.dp(48), context.dp(48),
            Gravity.TOP or Gravity.END).apply {
            marginEnd = context.dp(8)
            topMargin = context.dp(8)
        })
        ViewCompat.setAccessibilityPaneTitle(scroll, "מסלול אופליין")

        title = label("", 23f, strong = true).also { ViewCompat.setAccessibilityHeading(it, true) }
        title.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        destination = label("", 15f, context.palette.textSecondary)
        val headerText = column().apply {
            addView(title)
            addView(destination)
        }
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.TOP
            addView(headerText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(context.sheetCloseButton("סגירת המסלול", ::dismiss), LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(4) })
        })
        content = column()
        body.addView(content, topMargin(16))
        return root
    }

    private fun panelBackground() = GradientDrawable().apply {
        setColor(context.palette.surface)
        val r = context.dp(24).toFloat()
        val bottom = if (side) r else 0f
        cornerRadii = floatArrayOf(r, r, r, r, bottom, bottom, bottom, bottom)
    }

    fun offerOverview() {
        if (isShowing && toggleSteps != null) overview.visibility = View.VISIBLE
    }

    fun back() {
        if (expanded) toggleSteps?.invoke() else dismiss()
    }

    fun show(state: RouteUiState) {
        buildView()
        expanded = false
        toggleSteps = null
        overview.visibility = View.GONE
        val name = state.destination.trim().ifEmpty { "יעד במפה" }
        val label = if (state is RouteUiState.Ready) R.string.route_driving_destination else R.string.route_destination
        destination.text = context.getString(label, name)
        content.removeAllViews()
        when (state) {
            is RouteUiState.Loading -> bindLoading(state)
            is RouteUiState.Ready -> bindReady(state)
            is RouteUiState.Failure -> bindFailure(state)
        }
        scroll.scrollTo(0, 0)
        root.visibility = View.VISIBLE
    }

    /** Keep warnings before leg details in the same scroll and reading order. */
    internal fun showTransit(name: String, render: TransitRoutePresentation, legend: String? = null,
                             onStart: (() -> Unit)? = null) {
        buildView()
        destination.text = "יעד: \u2068$name\u2069"
        title.text = render.header
        // 0.8.0's panel no longer dims the map behind it, so the ride and walking
        // lines stay readable without a scrim.
        content.removeAllViews()
        render.warning?.let { warning ->
            content.addView(label(warning, 16f, context.palette.textPrimary, strong = true).apply {
                setPaddingRelative(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
                background = context.rounded(context.palette.accentSurface, 12f)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        legend?.let { content.addView(label(it, 13f, context.palette.textSecondary), topMargin(8)) }
        render.lines.forEach { content.addView(label(it, 15f), topMargin(8)) }
        onStart?.let { start ->
            content.addView(button("התחלת ניווט", true, R.drawable.ic_navigation_24) {
                // Dismissal discards the trip. Starting must preserve it and the map.
                root.visibility = View.GONE
                start()
                onBoundsChanged?.invoke()
            }, topMargin(12))
        }
        scroll.scrollTo(0, 0)
        root.visibility = View.VISIBLE
    }

    /** Closing hides the panel only. Clearing the map line is a separate action. */
    fun dismiss() {
        if (!isShowing) return
        root.visibility = View.GONE
        onDismiss?.invoke()
    }

    private fun bindLoading(state: RouteUiState.Loading) {
        val waiting = state.phase == RouteUiState.Loading.Phase.WAITING_FOR_LOCATION
        title.text = if (waiting) "ממתינים למיקום" else "מחשבים מסלול"
        content.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ProgressBar(context).apply {
                indeterminateTintList = ColorStateList.valueOf(context.palette.accent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply {
                marginEnd = context.dp(14)
            })
            addView(label(if (waiting) "נדרש מיקום נוכחי כדי לחשב מסלול." else "מחשבים בעזרת המפות השמורות במכשיר.",
                15f, context.palette.textSecondary), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
    }

    private fun bindReady(state: RouteUiState.Ready) {
        val metrics = listOf(state.duration, state.distance).map(String::trim).filter(String::isNotEmpty)
        title.text = metrics.joinToString(" · ") { "\u2068$it\u2069" }.ifEmpty { "מסלול נסיעה" }
        val actions = LinearLayout(context).apply { isBaselineAligned = false }
        val wideLabels = context.resources.configuration.fontScale > 1.2f ||
            context.resources.configuration.screenWidthDp < 320
        if (wideLabels) actions.orientation = LinearLayout.VERTICAL
        fun actionParams(second: Boolean) = LinearLayout.LayoutParams(
            if (wideLabels) MATCH_PARENT else 0, WRAP_CONTENT, if (wideLabels) 0f else 1f
        ).apply {
            if (second && actions.childCount > 0) {
                if (wideLabels) topMargin = context.dp(8) else marginStart = context.dp(8)
            }
        }
        onStartNavigation?.takeIf { state.canNavigate }?.let { start ->
            actions.addView(button("התחלת ניווט", true, R.drawable.ic_navigation_24) { dismiss(); start() },
                actionParams(false))
        }
        // Defer potentially long GraphHopper lists until the driver asks.
        val steps by lazy(LazyThreadSafetyMode.NONE) { column().also { bindSteps(state, it) } }
        val toggle = button("הוראות", false, R.drawable.ic_route_24) { toggleSteps?.invoke() }
        toggleSteps = {
            expanded = !expanded
            toggle.text = if (expanded) "סגירת הוראות" else "הוראות"
            ViewCompat.setStateDescription(toggle, if (expanded) "מורחב" else "מצומצם")
            if (expanded) content.addView(steps) else content.removeView(steps)
            scroll.scrollTo(0, 0)
            root.requestLayout()
        }
        actions.addView(toggle, actionParams(true))
        content.addView(actions)
    }

    private fun bindSteps(state: RouteUiState.Ready, steps: LinearLayout) {
        steps.addView(label("הוראות נסיעה", 17f, strong = true).also {
            ViewCompat.setAccessibilityHeading(it, true)
        }, topMargin(16))
        val instructions = state.steps.map(String::trim).filter(String::isNotEmpty)
        if (instructions.isEmpty()) {
            steps.addView(label("לא התקבלו הוראות מפורטות. אפשר להציג את המסלול במפה.",
                15f, context.palette.textSecondary), topMargin(8))
        }
        instructions.forEachIndexed { index, step ->
            steps.addView(LinearLayout(context).apply {
                gravity = Gravity.TOP
                setPadding(0, context.dp(10), 0, context.dp(10))
                addView(label("${index + 1}.", 14f, context.palette.accent, strong = true).apply {
                    textDirection = View.TEXT_DIRECTION_LTR
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginEnd = context.dp(16)
                })
                addView(label(step, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
            if (index < instructions.lastIndex) steps.addView(context.divider())
        }
        steps.addView(button("הצגה במפה", filled = false, tap = ::dismiss), topMargin(8))
        onClearRoute?.let { clear ->
            steps.addView(button("ניקוי המסלול מהמפה", filled = false) {
                clear()
                dismiss()
            }, topMargin(8))
        }
    }

    private fun bindFailure(state: RouteUiState.Failure) {
        val (heading, message) = when (state.reason) {
            RouteUiState.Failure.Reason.LOCATION_UNAVAILABLE ->
                "אין מיקום נוכחי" to "ודאו שהמיקום מופעל ושניתנה לאפליקציה הרשאה, ואז נסו שוב."
            RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING ->
                "נתוני הניווט לא מותקנים" to "כדי לחשב מסלול אופליין, הורידו את נתוני הניווט במסך ההגדרות."
            RouteUiState.Failure.Reason.NO_ROUTE ->
                "לא נמצא מסלול ליעד" to "בדקו שנקודת המוצא והיעד קרובים לכביש."
        }
        title.text = heading
        content.addView(label(message, 16f, context.palette.textSecondary))
        if (state.reason == RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING) {
            onOpenSettings?.let { open ->
                content.addView(button("פתיחת ההגדרות", filled = true) {
                    dismiss()
                    open()
                }, topMargin(12))
            }
        } else {
            onRetry?.let { retry -> content.addView(button("ניסיון חוזר", filled = true, tap = retry), topMargin(12)) }
        }
    }

    private fun button(text: String, filled: Boolean, icon: Int? = null, tap: () -> Unit) =
        context.pillButton(fonts, text, icon, filled, tap).apply {
            minHeight = context.dp(48)
            setPaddingRelative(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
            isFocusable = true
        }

    private fun topMargin(dp: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = context.dp(dp)
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, size: Float, color: Int = context.palette.textPrimary, strong: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            typeface = if (strong) fonts.bold else fonts.regular
            setTextColor(color)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
}
