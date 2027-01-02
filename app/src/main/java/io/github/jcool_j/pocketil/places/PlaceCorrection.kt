package io.github.jcool_j.pocketil.places

import android.app.AlertDialog
import android.content.Context
import android.text.InputFilter
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.dp

/** Build a plain-text correction for local review. No URI, recipient or network. */
internal object PlaceCorrection {
    enum class Issue(val label: String) {
        ADDRESS("כתובת או מיקום"), HOURS("שעות פתיחה"), CONTACT("פרטי קשר"),
        CLOSED("המקום נסגר"), OTHER("טעות אחרת")
    }

    private val control = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+")
    private fun field(value: String, max: Int = 200) = value.replace(control, " ").trim().take(max)

    fun draft(place: Place, issue: Issue, note: String, includeAddress: Boolean): String = buildString {
        appendLine("PocketIL · טיוטה לתיקון פרטי מקום")
        appendLine("שם המקום · ${field(place.name)}")
        if (includeAddress) PlaceDetails(place).address?.let { appendLine("כתובת במאגר · ${field(it)}") }
        appendLine("נושא · ${issue.label}")
        field(note, 500).takeIf { it.isNotBlank() }?.let { appendLine("הערה · $it") }
    }

    fun show(context: Context, place: Place, save: (String) -> Unit) {
        val issues = Issue.values()
        AlertDialog.Builder(context).setTitle("מה צריך לתקן?")
            .setItems(issues.map { it.label }.toTypedArray()) { _, index ->
                val note = EditText(context).apply {
                    hint = "תיאור התיקון (לא חובה)"
                    filters = arrayOf(InputFilter.LengthFilter(500))
                    minLines = 2
                    maxLines = 6
                    isSaveEnabled = false
                    imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
                val address = CheckBox(context).apply {
                    text = "הוספת הכתובת הרשומה במאגר"
                    isChecked = false
                    visibility = if (PlaceDetails(place).address == null) View.GONE else View.VISIBLE
                }
                val form = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    setPadding(context.dp(22), context.dp(8), context.dp(22), 0)
                    addView(TextView(context).apply {
                        text = "יישמר קובץ מקומי בלבד. אין להוסיף מידע אישי. דבר לא יישלח מהאפליקציה."
                    })
                    addView(note)
                    addView(address)
                }
                AlertDialog.Builder(context).setTitle(issues[index].label)
                    .setView(ScrollView(context).apply { addView(form) })
                    .setNegativeButton("ביטול", null)
                    .setPositiveButton("תצוגה מקדימה") { _, _ ->
                        val text = draft(place, issues[index], note.text.toString(), address.isChecked)
                        AlertDialog.Builder(context).setTitle("שמירת טיוטה במכשיר")
                            .setMessage(text).setNegativeButton("ביטול", null)
                            .setPositiveButton("שמירה לקובץ") { _, _ -> save(text) }.show()
                    }.show()
            }.setNegativeButton("ביטול", null).show()
    }
}
