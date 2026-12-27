package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import io.github.jcool_j.pocketil.R

/** Android restores default focus on first traversal and when an editor clears.
 * Anchor it on the map host. Touch and directional focus can still enter the field. */
internal fun Context.mapOverlayHost(
    beforeMeasure: ((width: Int, height: Int) -> Unit)? = null,
) = object : FrameLayout(this) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Child layout listeners can run during an already repeated layout.
        // Size the saved pane from this traversal's inset host bounds before
        // FrameLayout measures it, including the very first rotated frame.
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY &&
            MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            beforeMeasure?.invoke(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}.apply {
    isFocusableInTouchMode = true
    isFocusedByDefault = true
    descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
}

/** The offline shortcut occupies the same end slot as Clear, never a second slot. */
internal class MapSearchBar(
    context: Context,
    fonts: Fonts,
    dismiss: () -> Unit,
    openOffline: () -> Unit,
) : LinearLayout(context) {
    val input = EditText(context).apply {
        hint = if (resources.configuration.fontScale >= 1.4f) "חיפוש" else "חיפוש ב־PocketIL"
        typeface = fonts.regular
        textSize = 17f
        setTextColor(context.palette.textPrimary)
        setHintTextColor(context.palette.textSecondary)
        setSingleLine()
        background = null
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        setPaddingRelative(0, context.dp(4), context.dp(4), context.dp(4))
        minimumHeight = context.dp(52)
    }
    private var searchActive = false
    private val leading = ImageButton(context).apply {
        scaleType = ImageView.ScaleType.CENTER
        setColorFilter(context.palette.textPrimary)
        background = context.ripple()
        setOnClickListener {
            if (searchActive) dismiss()
            else if (input.requestFocus()) {
                context.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }
    private val offline = ImageButton(context).apply {
        contentDescription = "מפות ונתוני אופליין"
        tooltipText = contentDescription
        setImageResource(R.mipmap.ic_launcher_round)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val inset = context.dp(8)
        setPadding(inset, inset, inset, inset)
        background = context.ripple()
        setOnClickListener { openOffline() }
    }

    init {
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = context.rounded(context.palette.surface, 36f)
        elevation = context.dp(3).toFloat()
        clipToOutline = true
        setPaddingRelative(context.dp(4), 0, context.dp(3), 0)
        val size = context.dp(48)
        addView(leading, LayoutParams(size, size))
        addView(input, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(offline, LayoutParams(size, size))
        input.doAfterTextChanged { updateShortcut(searchActive) }
        setEditing(false)
    }

    fun setEditing(editing: Boolean) {
        searchActive = editing
        leading.setImageResource(if (editing) R.drawable.ic_arrow_back_24 else R.drawable.ic_search_24)
        leading.contentDescription = if (editing) "חזרה למפה" else null
        leading.isFocusable = editing
        // The adjacent EditText already announces Search. Expose Back only in edit mode.
        leading.importantForAccessibility = if (editing) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
        updateShortcut(editing)
    }

    private fun updateShortcut(editing: Boolean) {
        offline.visibility = if (!editing && input.text.isNullOrEmpty()) VISIBLE else GONE
    }
}

/** Width of the search column after system insets, including neither outer gutter. */
internal fun Context.searchColumnWidth(width: Int, landscape: Boolean): Int {
    val available = (width - dp(24)).coerceAtLeast(0)
    return when {
        width < dp(520) -> available
        landscape -> (width * 46 / 100).coerceIn(dp(272), dp(400))
        else -> minOf(available, dp(480))
    }
}
