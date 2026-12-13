package io.github.jcool_j.pocketil.ui.route

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.divider
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.ripple
import io.github.jcool_j.pocketil.ui.rounded

/** Full-overlay route panel for a FrameLayout. To be called on the main thread. */
class RoutePanel(private val context: Context, private val fonts: Fonts) {
    var onDismiss: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null
    var onClearRoute: (() -> Unit)? = null
    var onStartNavigation: (() -> Unit)? = null

    private lateinit var root: FrameLayout
    private lateinit var scrim: View
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var title: TextView
    private lateinit var destination: TextView

    val isShowing: Boolean get() = ::root.isInitialized && root.visibility == View.VISIBLE
    val visibleSheetHeight: Int get() = if (isShowing) scroll.height else 0

    fun buildView(): FrameLayout {
        if (::root.isInitialized) return root
        root = FrameLayout(context).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            elevation = context.dp(24).toFloat()
            visibility = View.GONE
        }
        scrim = View(context).apply {
            setBackgroundColor(Color.argb(0x66, 0, 0, 0))
            setOnClickListener { dismiss() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        body = column().apply {
            setPaddingRelative(context.dp(20), context.dp(12), context.dp(20), context.dp(20))
        }
        scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = MeasureSpec.getSize(heightMeasureSpec)
                val wide = MeasureSpec.getSize(widthMeasureSpec)
                // Landscape gets more height so the Start button stays reachable;
                // wide screens get a bottom sheet capped at 520dp instead of edge to edge.
                val fraction = if (wide > available) 0.9f else 0.54f
                val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST && available > 0)
                    MeasureSpec.makeMeasureSpec((available * fraction).toInt(), MeasureSpec.AT_MOST)
                else heightMeasureSpec
                val capW = context.dp(520)
                val width = if (wide > capW && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED)
                    MeasureSpec.makeMeasureSpec(capW, MeasureSpec.EXACTLY) else widthMeasureSpec
                super.onMeasure(width, height)
            }
        }.apply {
            isClickable = true // Taps on empty panel space must not hit the scrim.
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                val radius = context.dp(24).toFloat()
                cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            }
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = context.dp(24)
        })
        ViewCompat.setAccessibilityPaneTitle(scroll, "מסלול אופליין")

        title = label("", 23f, strong = true).also { ViewCompat.setAccessibilityHeading(it, true) }
        title.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        destination = label("", 15f, Palette.textSecondary)
        val headerText = column().apply {
            addView(title)
            addView(destination)
        }
        body.addView(LinearLayout(context).apply {
            gravity = Gravity.TOP
            addView(headerText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(ImageButton(context).apply {
                background = context.ripple()
                setImageResource(R.drawable.ic_close_24)
                imageTintList = ColorStateList.valueOf(Palette.textSecondary)
                contentDescription = "סגירת המסלול"
                setOnClickListener { dismiss() }
            }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(4) })
        })
        content = column()
        body.addView(content, topMargin(16))
        return root
    }

    fun show(state: RouteUiState) {
        buildView()
        scrim.setBackgroundColor(Color.argb(0x66, 0, 0, 0))
        val name = state.destination.trim().ifEmpty { "יעד במפה" }
        destination.text = "יעד: \u2068$name\u2069"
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
    internal fun showTransit(name: String, render: TransitRoutePresentation, legend: String? = null) {
        buildView()
        destination.text = "יעד: \u2068$name\u2069"
        title.text = render.header
        // Keep ride and walking lines readable above a transit result.
        scrim.setBackgroundColor(Color.argb(if (legend == null) 0x66 else 0x22, 0, 0, 0))
        content.removeAllViews()
        render.warning?.let { warning ->
            content.addView(label(warning, 16f, Palette.textPrimary, strong = true).apply {
                setPaddingRelative(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
                background = context.rounded(Palette.activeBlueBg, 12f)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        legend?.let { content.addView(label(it, 13f, Palette.textSecondary), topMargin(8)) }
        render.lines.forEach { content.addView(label(it, 15f), topMargin(8)) }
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
                indeterminateTintList = ColorStateList.valueOf(Palette.googleBlue)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply {
                marginEnd = context.dp(14)
            })
            addView(label(if (waiting) "נדרש מיקום נוכחי כדי לחשב מסלול." else "מחשבים בעזרת המפות השמורות במכשיר.",
                15f, Palette.textSecondary), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
    }

    private fun bindReady(state: RouteUiState.Ready) {
        title.text = "מסלול נסיעה באופליין"
        val summary = column().apply {
            background = context.rounded(Palette.activeBlueBg, 18f)
            setPaddingRelative(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            val duration = state.duration.trim()
            val distance = state.distance.trim()
            if (duration.isNotEmpty()) addView(label(duration, 24f, Palette.googleBlue, strong = true))
            if (distance.isNotEmpty()) addView(label(distance, 16f, Palette.textPrimary))
        }
        if (summary.childCount > 0) content.addView(summary)
        onStartNavigation?.let { start ->
            content.addView(button("התחלת ניווט", filled = true) { dismiss(); start() }, topMargin(12))
            content.addView(button("הצגה במפה", filled = false, ::dismiss), topMargin(8))
        } ?: content.addView(button("הצגה במפה", filled = true, ::dismiss), topMargin(12))
        onClearRoute?.let { clear ->
            content.addView(button("ניקוי המסלול מהמפה", filled = false) {
                clear()
                dismiss()
            }, topMargin(8))
        }
        content.addView(label("הוראות נסיעה", 17f, strong = true).also {
            ViewCompat.setAccessibilityHeading(it, true)
        }, topMargin(20))
        val steps = state.steps.map(String::trim).filter(String::isNotEmpty)
        if (steps.isEmpty()) {
            content.addView(label("לא התקבלו הוראות מפורטות. אפשר להציג את המסלול במפה.",
                15f, Palette.textSecondary), topMargin(8))
        } else {
            steps.forEachIndexed { index, step ->
                content.addView(LinearLayout(context).apply {
                    gravity = Gravity.TOP
                    setPadding(0, context.dp(10), 0, context.dp(10))
                    addView(label("${index + 1}.", 14f, Palette.textSecondary, strong = true).apply {
                        textDirection = View.TEXT_DIRECTION_LTR
                    }, LinearLayout.LayoutParams(context.dp(36), WRAP_CONTENT))
                    addView(label(step, 15f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                })
                if (index < steps.lastIndex) content.addView(context.divider())
            }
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
        content.addView(label(message, 16f, Palette.textSecondary))
        if (state.reason == RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING) {
            onOpenSettings?.let { open ->
                content.addView(button("פתיחת ההגדרות", filled = true) {
                    dismiss()
                    open()
                }, topMargin(12))
            }
        } else {
            onRetry?.let { retry -> content.addView(button("ניסיון חוזר", filled = true, retry), topMargin(12)) }
        }
    }

    private fun button(text: String, filled: Boolean, tap: () -> Unit) =
        context.pillButton(fonts, text, null, filled, tap).apply {
            minHeight = context.dp(48)
            setPaddingRelative(context.dp(16), context.dp(6), context.dp(16), context.dp(6))
            isFocusable = true
        }

    private fun topMargin(dp: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = context.dp(dp)
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun label(value: String, size: Float, color: Int = Palette.textPrimary, strong: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            typeface = if (strong) fonts.bold else fonts.regular
            setTextColor(color)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
}
