package io.github.jcool_j.pocketil.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.R

/** The full-screen settings panel: data rows (download / import / delete),
 * inline download progress, installed-status text, and the About dialog.
 * Actions are supplied as callbacks; this class owns only the views. */
class SettingsPanel(
    private val context: Context,
    private val fonts: Fonts,
    private val screenState: ScreenState,
    private val statusText: () -> String,
    private val onDownload: () -> Unit,
    private val onImportDb: () -> Unit,
    private val onImportMap: () -> Unit,
    private val onDelete: () -> Unit,
) {
    lateinit var panel: LinearLayout
        private set
    private lateinit var content: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var progressRow: View
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView

    val isOpen: Boolean get() = panel.visibility == View.VISIBLE

    /** Builds the panel shell (header + scroll container). Content is filled on open(). */
    fun buildView(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        // Header: back arrow + title
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(16), context.dp(48), context.dp(16), context.dp(12))
        }
        val back = context.iconView(R.drawable.ic_close_24, Palette.textSecondary).apply {
            setOnClickListener { close() }
        }
        header.addView(back)
        header.addView(TextView(context).apply {
            text = "הגדרות"
            textSize = 20f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            setPadding(context.dp(16), 0, 0, 0)
        })
        panel.addView(header)

        val scroll = ScrollView(context)
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), 0, context.dp(16), context.dp(24))
        }
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        this.panel = panel
        return panel
    }

    fun open() {
        content.removeAllViews()

        content.addView(sectionTitle("נתונים ומפות"))
        statusView = TextView(context).apply {
            textSize = 13f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, 0, 0, context.dp(4))
        }
        content.addView(statusView)
        refreshStatus()

        content.addView(settingsRow(R.drawable.ic_download_24, "הורדת קבצי הנתונים",
            "מסד עסקים + מפת ישראל, הורדה חד-פעמית מהאינטרנט") { onDownload() })

        // Inline download progress (visible only while downloading)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(40), 0, 0, context.dp(8))
        }
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
        row.addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        progressText = TextView(context).apply {
            textSize = 13f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
        }
        row.addView(progressText)
        row.visibility = View.GONE
        progressRow = row
        content.addView(row)

        content.addView(settingsRow(R.drawable.ic_import_24, "ייבוא מסד נתונים מהמכשיר",
            "קובץ israel_directory.db מהאחסון, בלי אינטרנט") { onImportDb() })
        content.addView(settingsRow(R.drawable.ic_import_24, "ייבוא קובץ מפה מהמכשיר",
            "קובץ israel_map.pmtiles מהאחסון, בלי אינטרנט") { onImportMap() })
        content.addView(settingsRow(R.drawable.ic_delete_24, "מחיקת הנתונים מהמכשיר",
            "מסיר את הקבצים שהורדו או יובאו") { onDelete() })

        content.addView(sectionTitle("אודות"))
        content.addView(settingsRow(R.drawable.ic_info_24, "אודות PocketIL",
            "רישיונות, קרדיטים ומידע על המפתח") { showAbout() })

        panel.visibility = View.VISIBLE
        screenState.enter(ScreenState.Layer.SETTINGS)
    }

    fun close() {
        panel.visibility = View.GONE
        screenState.exit(ScreenState.Layer.SETTINGS)
    }

    fun refreshStatus() {
        if (::statusView.isInitialized) statusView.text = statusText()
    }

    /** Download progress from DataManager; safe to call any time. */
    fun setProgress(visible: Boolean, label: String?, pct: Int) {
        if (!::progressRow.isInitialized) return
        progressRow.visibility = if (visible) View.VISIBLE else View.GONE
        if (label != null) {
            progressBar.progress = pct
            progressText.text = "מוריד $label: $pct%"
        }
    }

    private fun sectionTitle(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 14f; typeface = fonts.bold; setTextColor(Palette.googleBlue)
        setPadding(0, context.dp(20), 0, context.dp(8))
        textDirection = View.TEXT_DIRECTION_RTL
    }

    private fun settingsRow(iconRes: Int, title: String, subtitle: String?, onTap: () -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(12), 0, context.dp(12))
            textDirection = View.TEXT_DIRECTION_RTL
            setOnClickListener { onTap() }
        }
        row.addView(context.iconView(iconRes, Palette.textSecondary))
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), 0, 0, 0)
        }
        texts.addView(TextView(context).apply {
            this.text = title
            textSize = 16f; typeface = fonts.medium; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        if (subtitle != null) {
            texts.addView(TextView(context).apply {
                this.text = subtitle
                textSize = 13f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
                textDirection = View.TEXT_DIRECTION_RTL
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return row
    }

    // ---- About: developer, star request, licenses ------------------------------

    private fun showAbout() {
        val profileUrl = "https://mitmachim.top/user/%D7%94%D7%91%D7%A8%D7%99%D7%A1%D7%A7%D7%A2%D7%A8-%D7%A8%D7%91"
        val repoUrl = "https://github.com/jcool-j/PocketIL"
        val devLine = "פותח באהבה לקהילת מתמחים טופ, ע״י @הבריסקער-רב"
        val starLine = "אם אהבתם תנו לי כוכב בגיטהאב, זה יעזור לי להמשיך!"
        val licenses = "רישיונות ותודות:\n" +
            "• נתוני המפה: © OpenStreetMap contributors, רישיון ODbL\n" +
            "• אריחי המפה: © OpenMapTiles, רישיון CC-BY 4.0\n" +
            "• מאגר העסקים: Overture Maps Foundation, רישיון CDLA-Permissive 2.0\n" +
            "• נתוני data.gov.il: רישיון הנתונים הפתוחים של ממשלת ישראל\n" +
            "• שעות פתיחה של רשתות: AllThePlaces, רישיון CC0\n" +
            "• גופן Heebo וגופני Noto Sans: SIL Open Font License 1.1\n" +
            "• האייקונים: Material Icons, רישיון Apache 2.0\n" +
            "• מנוע המפה: MapLibre GL Native, רישיון BSD\n" +
            "• האפליקציה: קוד פתוח, רישיון GPL-3.0"
        val full = "$devLine\n$starLine\n\n$licenses"
        val text = SpannableString(full)
        link(text, full, "@הבריסקער-רב", profileUrl)
        link(text, full, "תנו לי כוכב בגיטהאב", repoUrl)
        val view = TextView(context).apply {
            this.text = text
            typeface = fonts.regular
            textSize = 15f
            setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            movementMethod = LinkMovementMethod.getInstance()
            setPadding(context.dp(24), context.dp(16), context.dp(24), context.dp(8))
        }
        AlertDialog.Builder(context)
            .setTitle("אודות PocketIL")
            .setView(view)
            .setPositiveButton("סגור", null)
            .show()
    }

    private fun link(text: SpannableString, full: String, anchor: String, url: String) {
        val i = full.indexOf(anchor)
        if (i >= 0) text.setSpan(URLSpan(url), i, i + anchor.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
