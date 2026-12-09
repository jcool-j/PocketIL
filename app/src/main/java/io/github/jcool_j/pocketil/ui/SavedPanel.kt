package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.SavedStore

/**
 * The "שמורים" tab: saved places as Google-Maps-style rows (leading bookmark
 * icon, name + address, trailing remove button). Empty state matches the
 * maps look: centered icon + hint text.
 */
class SavedPanel(
    private val context: Context,
    private val fonts: Fonts,
    private val store: SavedStore,
    private val onOpen: (Place) -> Unit,
) {
    lateinit var panel: LinearLayout
        private set
    private lateinit var list: LinearLayout
    private lateinit var emptyState: LinearLayout
    private lateinit var scroll: ScrollView

    val isOpen: Boolean get() = panel.visibility == View.VISIBLE

    var onClose: (() -> Unit)? = null

    fun buildView(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(8), context.dp(48), context.dp(20), context.dp(10))
        }
        header.addView(FrameLayout(context).apply {
            contentDescription = "חזרה למפה"
            foreground = context.ripple()
            val iv = context.iconView(R.drawable.ic_arrow_back_24, Palette.textPrimary)
            addView(iv, FrameLayout.LayoutParams(context.dp(24), context.dp(24), Gravity.CENTER))
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        header.addView(TextView(context).apply {
            text = "מקומות שמורים"
            textSize = 20f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            setPadding(context.dp(12), 0, 0, 0)
        })
        panel.addView(header)
        panel.addView(context.divider())

        val scroll = ScrollView(context)
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        this.scroll = scroll

        emptyState = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            val icon = context.iconView(R.drawable.ic_bookmark_border_24, Palette.hairline, 72)
            addView(icon)
            addView(TextView(context).apply {
                text = "עוד לא שמרת מקומות"
                textSize = 16f; typeface = fonts.medium; setTextColor(Palette.textPrimary)
                gravity = Gravity.CENTER
                setPadding(0, context.dp(16), 0, context.dp(6))
            })
            addView(TextView(context).apply {
                text = "פתח כרטיס של עסק ולחץ על \"שמירה\""
                textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
                gravity = Gravity.CENTER
            })
        }
        panel.addView(emptyState, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        this.panel = panel
        return panel
    }

    fun open() {
        refresh()
        panel.visibility = View.VISIBLE
    }

    fun close() {
        panel.visibility = View.GONE
        onClose?.invoke()
    }

    fun refresh() {
        val places = store.list()
        list.removeAllViews()
        val empty = places.isEmpty()
        emptyState.visibility = if (empty) View.VISIBLE else View.GONE
        scroll.visibility = if (empty) View.GONE else View.VISIBLE
        places.forEachIndexed { i, p ->
            if (i > 0) list.addView(context.divider())
            list.addView(savedRow(p))
        }
    }

    private fun savedRow(p: Place): View {
        val row = context.listRow(fonts, R.drawable.ic_bookmark_24, p.name,
            subtitle = listOfNotNull(p.street, p.city).joinToString(", ").ifBlank { null }) {
            onOpen(p)
        }
        val remove = FrameLayout(context).apply {
            contentDescription = "הסרה מהשמורים"
            foreground = context.ripple()
            val iv = context.iconView(R.drawable.ic_close_24, Palette.textSecondary, 20)
            addView(iv, FrameLayout.LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER))
            setOnClickListener {
                store.remove(p.id)
                refresh()
            }
        }
        row.addView(remove, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        return row
    }
}
