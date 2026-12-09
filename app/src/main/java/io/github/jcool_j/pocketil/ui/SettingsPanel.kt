package io.github.jcool_j.pocketil.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.github.jcool_j.pocketil.R

/**
 * The settings tab, Google-Maps style: a back-arrow app bar, section headers,
 * list rows with leading icons and hairline dividers, ripples, and the
 * destructive row in red. "אודות ורישיונות" opens as a sub-page with its own
 * back arrow (no AlertDialogs anywhere in the menus).
 *
 * Actions are supplied as callbacks; this class owns only the views.
 */
class SettingsPanel(
    private val context: Context,
    private val fonts: Fonts,
    private val screenState: ScreenState,
    private val statusText: () -> String,
    private val onDownload: () -> Unit,
    private val onImportPack: () -> Unit,
    private val onDelete: () -> Unit,
    private val onCheckDataUpdate: () -> Unit = {},
    private val dataUpdateText: () -> String? = { null },
    private val onCheckAppUpdate: () -> Unit = {},
    private val appUpdateText: () -> String? = { null },
    private val onShareCrashLog: (() -> Unit)? = null,
    private val hasCrashLog: () -> Boolean = { false },
    private val diagnosticsText: () -> String = { "" },
) {
    lateinit var panel: LinearLayout
        private set
    private lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private lateinit var progressRow: View
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView

    private var page: Page = Page.MAIN

    private enum class Page { MAIN, ABOUT, DIAGNOSTICS }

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
            contentDescription = "חזרה"
            foreground = context.ripple()
            val iv = context.iconView(R.drawable.ic_arrow_back_24, Palette.textPrimary)
            addView(iv, FrameLayout.LayoutParams(context.dp(24), context.dp(24), Gravity.CENTER))
            setOnClickListener { onBackArrow() }
        }, LinearLayout.LayoutParams(context.dp(44), context.dp(44)))
        titleView = TextView(context).apply {
            text = "הגדרות"
            textSize = 20f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            setPadding(context.dp(12), 0, 0, 0)
        }
        header.addView(titleView)
        panel.addView(header)
        panel.addView(context.divider())

        val scroll = ScrollView(context)
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, context.dp(24))
        }
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        this.panel = panel
        return panel
    }

    fun open() {
        showMain()
        panel.visibility = View.VISIBLE
        screenState.enter(ScreenState.Layer.SETTINGS)
    }

    fun close() {
        panel.visibility = View.GONE
        screenState.exit(ScreenState.Layer.SETTINGS)
        onClose?.invoke()
    }

    /** Back arrow / hardware back while open: closes the sub-page first.
     * Returns false when the whole panel closed (caller resets the tab). */
    fun back(): Boolean {
        return if (page != Page.MAIN) {
            showMain()
            true
        } else {
            close()
            false
        }
    }

    private fun onBackArrow() {
        back()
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

    // ---- Main page -------------------------------------------------------------

    private fun showMain() {
        page = Page.MAIN
        titleView.text = "הגדרות"
        content.removeAllViews()

        // Google Maps settings style: icon-less rows, 16sp title + gray
        // subtitle, sections separated by dividers, chevrons on sub-pages.
        content.addView(context.sectionHeader(fonts, "נתונים אופליין"))
        statusView = TextView(context).apply {
            textSize = 13f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(context.dp(16), 0, context.dp(16), context.dp(6))
        }
        content.addView(statusView)
        refreshStatus()

        content.addView(context.listRow(fonts, null, "בדיקת עדכון נתונים",
            dataUpdateText() ?: "משווה את הנתונים המותקנים מול הגרסה העדכנית") { onCheckDataUpdate() })
        content.addView(context.listRow(fonts, null, "הורדת נתוני אופליין",
            "מסד עסקים + מפת ישראל + ניווט בקובץ אחד (~260 מ\"ב)") { onDownload() })

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), 0, context.dp(16), context.dp(8))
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

        content.addView(context.listRow(fonts, null, "ייבוא חבילת נתונים מהמכשיר",
            "קובץ israel_data_pack.zip אחד עם כל הנתונים, בלי אינטרנט") { onImportPack() })
        content.addView(context.listRow(fonts, null, "מחיקת הנתונים מהמכשיר",
            "מסיר את הקבצים שהורדו או יובאו", titleColor = Palette.destructive) { onDelete() })

        content.addView(context.divider())
        content.addView(context.sectionHeader(fonts, "אפליקציה"))
        content.addView(context.listRow(fonts, null, "בדיקת עדכון אפליקציה",
            appUpdateText() ?: "גרסה מותקנת ${versionName()} - לחצו לבדיקה") { onCheckAppUpdate() })

        content.addView(context.divider())
        content.addView(context.sectionHeader(fonts, "אודות"))
        content.addView(context.listRow(fonts, null, "אודות PocketIL",
            "רישיונות, קרדיטים ומידע על המפתח") { showAbout() })
        if (hasCrashLog() && onShareCrashLog != null) {
            content.addView(context.listRow(fonts, null, "שיתוף דוח קריסה",
                "נשמר מהקריסה האחרונה - שלחו אותו אלינו לתיקון") { onShareCrashLog.invoke() })
        }
        content.addView(context.listRow(fonts, null, "אבחון מסד הנתונים",
            "גרסת SQLite, מדדי החיפוש ובדיקת שאילתה חיה") { showDiagnostics() })
    }

    /** Re-renders the main page in place (update-check results arriving). */
    fun refreshMain() {
        if (page == Page.MAIN) showMain()
    }

    // ---- Diagnostics sub-page --------------------------------------------------

    private fun showDiagnostics() {
        page = Page.DIAGNOSTICS
        titleView.text = "אבחון מסד הנתונים"
        content.removeAllViews()
        content.addView(TextView(context).apply {
            text = diagnosticsText()
            textSize = 15f; typeface = fonts.regular; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(context.dp(16), context.dp(14), context.dp(16), 0)
            setTextIsSelectable(true)
        })
    }

    // ---- About sub-page ----------------------------------------------------------

    private fun showAbout() {
        page = Page.ABOUT
        titleView.text = "אודות PocketIL"
        content.removeAllViews()

        fun paragraph(text: String, paddingTop: Int = 10): TextView = TextView(context).apply {
            this.text = text
            textSize = 15f; typeface = fonts.regular; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(context.dp(16), context.dp(paddingTop), context.dp(16), 0)
        }

        content.addView(paragraph("גרסה ${versionName()}", paddingTop = 14))
        content.addView(paragraph("פותח באהבה לקהילת מתמחים טופ, ע״י @הבריסקער-רב"))
        content.addView(linkRow("הפרופיל שלי במתמחים טופ",
            "https://mitmachim.top/user/%D7%94%D7%91%D7%A8%D7%99%D7%A1%D7%A7%D7%A2%D7%A8-%D7%A8%D7%91"))
        content.addView(linkRow("עקבו / תנו כוכב בגיטהאב - זה עוזר להמשיך!",
            "https://github.com/jcool-j/PocketIL"))

        content.addView(context.sectionHeader(fonts, "רישיונות ותודות"))
        listOf(
            "נתוני המפה: © OpenStreetMap contributors, רישיון ODbL",
            "אריחי המפה: © OpenMapTiles, רישיון CC-BY 4.0",
            "מאגר העסקים: Overture Maps Foundation, רישיון CDLA-Permissive 2.0",
            "נתוני data.gov.il: רישיון הנתונים הפתוחים של ממשלת ישראל",
            "שעות פתיחה של רשתות: AllThePlaces, רישיון CC0",
            "גופני Heebo ו-Noto Sans: SIL Open Font License 1.1",
            "אייקונים: Material Icons, רישיון Apache 2.0",
            "מנוע מפה: MapLibre GL Native, רישיון BSD",
            "ניווט: GraphHopper, רישיון Apache 2.0",
            "האפליקציה: קוד פתוח, רישיון GPL-3.0",
        ).forEach {
            content.addView(TextView(context).apply {
                text = "• $it"
                textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
                textDirection = View.TEXT_DIRECTION_RTL
                setPadding(context.dp(16), context.dp(4), context.dp(16), 0)
            })
        }
    }

    private fun linkRow(title: String, url: String): View =
        context.listRow(fonts, R.drawable.ic_share_24, title, titleColor = Palette.googleBlue) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }

    private fun versionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }
}
