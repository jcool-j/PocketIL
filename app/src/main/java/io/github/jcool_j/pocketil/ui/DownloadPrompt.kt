package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R

internal fun Context.buildDownloadPrompt(fonts: Fonts, confirm: () -> Unit, options: () -> Unit) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    layoutDirection = View.LAYOUT_DIRECTION_RTL
    setPadding(dp(16), dp(14), dp(16), dp(12))
    background = rounded(Color.WHITE, 28f)
    elevation = dp(6).toFloat()
    addView(TextView(context).apply {
        text = "ברוכים הבאים ל-PocketIL"
        textSize = 17f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
        textDirection = View.TEXT_DIRECTION_RTL
        ViewCompat.setAccessibilityHeading(this, true)
    })
    addView(TextView(context).apply {
        text = "לשימוש באפליקציה צריך להוריד פעם אחת את קבצי הנתונים (עסקים, מפה וניווט), או לייבא אותם מהמכשיר. שום דבר לא יורד לפני שתאשרו."
        textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
        textDirection = View.TEXT_DIRECTION_RTL
        setPadding(0, dp(4), 0, 0)
    })
    fun action(label: String, icon: Int?, filled: Boolean, onClick: () -> Unit) {
        addView(pillButton(fonts, label, icon, filled, onClick).apply {
            minHeight = dp(48)
            isFocusable = true
            gravity = Gravity.CENTER
            setPaddingRelative(dp(14), dp(8), dp(14), dp(8))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(if (filled) 10 else 6) })
    }
    action("הורדת הנתונים", R.drawable.ic_download_24, true, confirm)
    action("ייבוא מהמכשיר ואפשרויות נוספות", null, false, options)
}
