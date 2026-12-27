package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets

/** Paint only behind the system bars. The map itself keeps the entire window. */
internal class MapSystemBars(context: Context) : View(context) {
    private val colors = context.palette
    private val mapTint = ColorUtils.setAlphaComponent(colors.surface, 155)
    private val paint = Paint()
    private var panel = false
    private var tabs = false
    private var dockedSheet = false
    var safe = Insets.NONE
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setSurfaces(panel: Boolean, tabs: Boolean, dockedSheet: Boolean) {
        if (this.panel == panel && this.tabs == tabs && this.dockedSheet == dockedSheet) return
        this.panel = panel
        this.tabs = tabs
        this.dockedSheet = dockedSheet
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = if (panel) colors.surface else mapTint
        if (safe.top > 0) canvas.drawRect(0f, 0f, w, safe.top.toFloat(), paint)
        if (safe.left > 0) canvas.drawRect(0f, safe.top.toFloat(), safe.left.toFloat(), h - safe.bottom, paint)
        if (safe.right > 0) canvas.drawRect(w - safe.right, safe.top.toFloat(), w, h - safe.bottom, paint)
        if (tabs) paint.color = colors.menuSurface
        else if (dockedSheet) paint.color = colors.surface
        if (safe.bottom > 0) canvas.drawRect(0f, h - safe.bottom, w, h, paint)
    }
}
