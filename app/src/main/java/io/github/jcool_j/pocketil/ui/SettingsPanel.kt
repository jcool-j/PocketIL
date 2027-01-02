package io.github.jcool_j.pocketil.ui

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.text.BidiFormatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.AppUpdateState
import io.github.jcool_j.pocketil.data.OfflineFiles
import java.text.NumberFormat

/** What the transit row shows: whether a pack is installed and its coverage. */
data class TransitPanelStatus(val installed: Boolean, val first: String?, val last: String?, val bytes: Long, val canRollback: Boolean = false)

/** Settings and offline data. Data work remains owned by the host. */
class SettingsPanel(
    private val context: Context,
    private val fonts: Fonts,
    private val screenState: ScreenState,
    private val installedFiles: () -> OfflineFiles,
    private val onDownload: () -> Unit,
    private val onImportPack: () -> Unit,
    private val onDelete: () -> Unit,
    private val onCheckDataUpdate: () -> Unit = {},
    private val dataUpdateText: () -> String? = { null },
    private val onCheckAppUpdate: () -> Unit = {},
    private val appUpdateState: () -> AppUpdateState = { AppUpdateState() },
    private val onShortcut: ((io.github.jcool_j.pocketil.data.SavedStore.Shortcut) -> Unit)? = null,
    private val onBackup: (() -> Unit)? = null,
    private val onRestore: (() -> Unit)? = null,
    private val onDiagnosticsExport: (() -> Unit)? = null,
    private val onShareCrashLog: (() -> Unit)? = null,
    private val onClearSearchHistory: (() -> Unit)? = null,
    private val hasCrashLog: () -> Boolean = { false },
    private val diagnosticsText: () -> String = { "" },
    private val transitStatus: () -> TransitPanelStatus = { TransitPanelStatus(false, null, null, 0) },
    private val onDepartures: (() -> Unit)? = null,
    private val onTransitHistory: (() -> Unit)? = null,
    private val onTransitImport: () -> Unit = {},
    private val onTransitExport: () -> Unit = {},
    private val onTransitRollback: () -> Unit = {},
    private val onStorageDetails: () -> Unit = {},
    private val onTransitDelete: () -> Unit = {},
) {
    lateinit var panel: LinearLayout
        private set
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private lateinit var titleView: TextView
    private var page: Page = Page.MAIN
    private var mainScrollY = 0
    private var renderFiles: ((OfflineFiles) -> Unit)? = null
    private var updateRow: UpdateRow? = null
    private var appUpdateRow: AppUpdateRow? = null
    private var transferView: TransferView? = null
    private var transferError: String? = null
    private var download: OfflineDownload? = null
    private var importing = false
    private var confirmation: AlertDialog? = null
    private var transitRow: Row? = null
    private var transitBusy = false
    private var transitError: String? = null
    private var transitLabelView: TextView? = null
    private var transitProgressView: ProgressBar? = null
    private var transitDetailView: TextView? = null
    private var transitExportRow: View? = null
    private var transitRollbackRow: View? = null
    private var transitDeleteRow: View? = null

    private enum class Page(val title: String) {
        MAIN("הגדרות"), OFFLINE("נתוני אופליין"), TRANSIT("ניווט ותחבורה ציבורית"),
        ABOUT("אודות PocketIL"),
        DIAGNOSTICS("אבחון מסד הנתונים"),
    }

    val isOpen: Boolean get() = ::panel.isInitialized && panel.visibility == View.VISIBLE
    var onClose: (() -> Unit)? = null

    fun buildView(): LinearLayout {
        panel = context.panelSurface()
        val (header, title) = context.panelHeader(fonts, Page.MAIN.title, "חזרה") { back() }
        titleView = title
        panel.addView(header)
        panel.addView(context.divider())
        scroll = ScrollView(context).apply { isFillViewport = true }
        content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(8), 0, context.dp(24))
        }
        scroll.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { confirmation?.dismiss() }
        })
        return panel
    }

    /** Optional host route for first-run prompts or update badges. It never starts a transfer. */
    fun openOfflineData() {
        open()
        if (page != Page.OFFLINE) show(Page.OFFLINE)
    }

    fun open() {
        if (isOpen) return
        mainScrollY = 0
        show(Page.MAIN)
        panel.visibility = View.VISIBLE
        screenState.enter(ScreenState.Layer.SETTINGS)
    }

    fun close() {
        if (!isOpen) return
        confirmation?.dismiss()
        panel.visibility = View.GONE
        screenState.exit(ScreenState.Layer.SETTINGS)
        onClose?.invoke()
    }

    /** Back arrow / system back: return from a subpage before closing the tab. */
    fun back(): Boolean = if (page != Page.MAIN) {
        show(Page.MAIN)
        true
    } else {
        close()
        false
    }

    private fun transitSubtitle(): String {
        val status = transitStatus()
        return when {
            status.installed && status.last != null -> "מותקן · תוקף עד ${status.last}"
            status.installed -> "מותקן במכשיר"
            else -> "לא מותקן · ייבוא מקובץ"
        }
    }

    fun refreshStatus() {
        renderFiles?.invoke(installedFiles())
        transitRow?.subtitle?.text = transitSubtitle()
    }

    /** Safe before build or while the panel is closed or on another subpage. */
    fun setProgress(visible: Boolean, label: String?, pct: Int) {
        download = if (visible) OfflineDownload.from(label, pct) else null
        if (visible) {
            transferError = null
            confirmation?.dismiss()
        }
        renderTransfer()
    }

    /** Optional host hooks. The current import result remains exposed by DataManager's toast. */
    fun setImportInProgress(visible: Boolean) {
        importing = visible
        if (visible) {
            transferError = null
            confirmation?.dismiss()
        }
        renderTransfer()
    }

    fun setTransferError(message: String?) {
        transferError = message?.takeIf { it.isNotBlank() }
        renderTransfer()
    }

    /** Existing update-check callback; update the visible row without stealing scroll or focus. */
    fun refreshMain() {
        when (page) {
            Page.MAIN -> appUpdateRow?.show(appUpdateState())
            Page.OFFLINE -> updateRow?.show(dataUpdateText())
            Page.TRANSIT -> refreshTransit()
            else -> Unit
        }
    }

    private fun show(next: Page) {
        if (page == Page.MAIN && next != Page.MAIN) mainScrollY = scroll.scrollY
        page = next
        titleView.text = next.title
        ViewCompat.setAccessibilityPaneTitle(panel, next.title)
        content.removeAllViews()
        renderFiles = null
        updateRow = null
        appUpdateRow = null
        transferView = null
        transitDetailView = null
        transitLabelView = null
        transitProgressView = null
        transitExportRow = null
        transitRollbackRow = null
        transitDeleteRow = null
        when (next) {
            Page.MAIN -> showMain()
            Page.OFFLINE -> showOffline()
            Page.TRANSIT -> showTransit()
            Page.ABOUT -> showAbout()
            Page.DIAGNOSTICS -> showDiagnostics()
        }
        scroll.scrollTo(0, 0)
        if (next == Page.MAIN && mainScrollY != 0) {
            scroll.post { if (page == Page.MAIN) scroll.scrollTo(0, mainScrollY) }
        }
    }

    private fun heading(label: String) {
        content.addView(context.sectionHeader(fonts, label).apply { ViewCompat.setAccessibilityHeading(this, true) })
    }

    private fun settingsGroup(label: String): LinearLayout {
        heading(label)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(context.palette.menuSurface, 20f)
            clipToOutline = true
            content.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = context.dp(12)
                marginEnd = context.dp(12)
                bottomMargin = context.dp(4)
            })
        }
    }

    private fun showMain() {
        val offline = settingsGroup("שימוש ללא אינטרנט")
        val local = createRow(R.drawable.ic_layers_24, "מפות ונתוני אופליין", "",
            context.palette.textPrimary, true) { show(Page.OFFLINE) }
        offline.addView(local.row)
        renderFiles = { files ->
            local.subtitle.text = when (files.count) {
                0 -> "אין קבצים במכשיר · הורדה או ייבוא"
                3 -> "מפה, עסקים וניווט במכשיר · ניהול ועדכון"
                else -> "${files.count} מתוך 3 רכיבים במכשיר · ניהול הנתונים"
            }
        }
        val transit = createRow(R.drawable.ic_route_24, "ניווט ותחבורה ציבורית", "",
            context.palette.textPrimary, true) { show(Page.TRANSIT) }
        offline.addView(transit.row)
        transitRow = transit
        refreshStatus()

        val app = settingsGroup("אפליקציה")
        val fallback = "גרסה מותקנת: ${versionName()}"
        val update = createRow(R.drawable.ic_refresh_24, "עדכון אפליקציה", fallback,
            context.palette.textPrimary, false, onCheckAppUpdate)
        update.subtitle.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        app.addView(update.row)
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            contentDescription = "התקדמות הורדת העדכון"
            progressTintList = ColorStateList.valueOf(context.palette.accent)
            indeterminateTintList = progressTintList
        }
        app.addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(12)).apply {
            setMargins(context.dp(16), 0, context.dp(16), context.dp(10))
        })
        appUpdateRow = AppUpdateRow(update.row, update.title, update.subtitle, progress, fallback)
            .also { it.show(appUpdateState()) }

        if (onBackup != null && onRestore != null) {
            val saved = settingsGroup("מקומות שמורים")
            onShortcut?.let { choose ->
                for (slot in io.github.jcool_j.pocketil.data.SavedStore.Shortcut.values())
                    saved.addView(settingsRow(R.drawable.ic_route_24, slot.title,
                        "פתיחה או בחירה מהמקומות השמורים") { choose(slot) })
            }
            saved.addView(settingsRow(R.drawable.ic_share_24, "גיבוי שמורים לקובץ",
                "קובץ מקומי הכולל שמות וכתובות של מקומות", onTap = onBackup))
            saved.addView(settingsRow(R.drawable.ic_import_24, "שחזור שמורים מקובץ",
                "הוספת מקומות חדשים בלי להחליף את הקיימים", onTap = onRestore))
        }
        if (onClearSearchHistory != null) {
            settingsGroup("פרטיות").addView(settingsRow(R.drawable.ic_delete_24, "ניקוי היסטוריית חיפוש",
                "מחיקת החיפושים האחרונים מהמכשיר") {
                onClearSearchHistory.invoke()
                Toast.makeText(context, "היסטוריית החיפוש נוקתה", Toast.LENGTH_SHORT).show()
            })
        }

        val support = settingsGroup("מידע ותמיכה")
        support.addView(settingsRow(R.drawable.ic_info_24, "אודות PocketIL",
            "פרטי גרסה, רישיונות וקרדיטים", subpage = true) { show(Page.ABOUT) })
        support.addView(settingsRow(R.drawable.ic_settings_24, "אבחון מסד הנתונים",
            "פרטים טכניים ובדיקת חיפוש", subpage = true) { show(Page.DIAGNOSTICS) })
        onDiagnosticsExport?.let { export ->
            support.addView(settingsRow(R.drawable.ic_share_24, "שמירת דוח אבחון מקומי",
                "גרסאות ומצב החבילות בלבד, ללא מיקום או היסטוריה", onTap = export))
        }
        if (hasCrashLog() && onShareCrashLog != null) {
            support.addView(settingsRow(R.drawable.ic_share_24, "שמירת דוח קריסה מסונן",
                "שמירה מקומית של שמות פונקציות ומספרי שורות בלבד", onTap = onShareCrashLog))
        }
    }

    private fun showOffline() {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(context.palette.accentSurface, 20f)
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        }
        card.addView(context.panelText(fonts, "מצב הנתונים במכשיר", 16f, context.palette.textPrimary).apply {
            typeface = fonts.bold
            ViewCompat.setAccessibilityHeading(this, true)
        })
        fun component(icon: Int): TextView {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, context.dp(6), 0, context.dp(2))
                addView(context.iconView(icon, context.palette.accent, 20).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            val description = context.panelText(fonts, "", 14f, context.palette.textPrimary)
            row.addView(description, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = context.dp(10) })
            card.addView(row)
            return description
        }
        val map = component(R.drawable.ic_layers_24)
        val directory = component(R.drawable.ic_search_24)
        val routing = component(R.drawable.ic_route_24)
        val version = context.panelText(fonts, "", 13f, context.palette.textSecondary).apply {
            setPadding(0, context.dp(8), 0, 0)
        }
        card.addView(version)
        card.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        renderFiles = { files ->
            map.text = files.mapBytes?.let { context.getString(R.string.offline_map_present, fileSize(it)) }
                ?: context.getString(R.string.offline_map_missing)
            directory.text = files.directoryBytes?.let { context.getString(R.string.offline_directory_present, fileSize(it)) }
                ?: context.getString(R.string.offline_directory_missing)
            routing.setText(if (files.routingPresent) R.string.offline_routing_present else R.string.offline_routing_missing)
            version.visibility = if (files.version != null && files.count > 0) View.VISIBLE else View.GONE
            version.text = files.version?.let {
                context.getString(R.string.offline_pack_version, BidiFormatter.getInstance(true).unicodeWrap(it))
            }.orEmpty()
        }
        content.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = context.dp(16)
            marginEnd = context.dp(16)
            topMargin = context.dp(8)
            bottomMargin = context.dp(8)
        })
        refreshStatus()

        val transferLabel = context.panelText(fonts, "", 14f, context.palette.textPrimary).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(context.palette.accent)
            indeterminateTintList = ColorStateList.valueOf(context.palette.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            max = 100
        }
        val transferContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(12))
            addView(transferLabel)
            addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        content.addView(transferContainer, 0)

        val actions = settingsGroup("הורדה ועדכון")
        updateRow = updateCheck("בדיקת עדכון נתונים", "בדיקה בלבד, ללא הורדה",
            dataUpdateText(), onCheckDataUpdate, parent = actions)
        val downloadAction = settingsRow(R.drawable.ic_download_24, "הורדת חבילת הנתונים",
            "מפה, מאגר עסקים וניווט. נדרש חיבור לאינטרנט.", titleColor = context.palette.accent) {
            if (!transferBusy) {
                setTransferError(null)
                onDownload()
            }
        }
        actions.addView(downloadAction)
        val importAction = settingsRow(R.drawable.ic_import_24, "ייבוא חבילה מהמכשיר",
            "בחירת קובץ החבילה, ללא אינטרנט") {
            if (!transferBusy) {
                setTransferError(null)
                onImportPack()
            }
        }
        actions.addView(importAction)

        val storage = settingsGroup("ניהול אחסון")
        storage.addView(settingsRow(R.drawable.ic_layers_24, "פירוט שטח אחסון",
            "מפה, מאגר עסקים, ניווט וחבילות תחבורה ישנות") { if (!transferBusy) onStorageDetails() })
        val deleteAction = settingsRow(R.drawable.ic_delete_24, "מחיקת הנתונים מהמכשיר",
            "מסירה את חבילת האופליין. מקומות שמורים לא יימחקו.", titleColor = context.palette.destructive) {
            confirmDelete()
        }
        storage.addView(deleteAction)
        transferView = TransferView(downloadAction, importAction, deleteAction,
            transferContainer, transferLabel, progress)
        renderTransfer()
    }

    private fun showTransit() {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.rounded(context.palette.accentSurface, 20f)
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        }
        card.addView(context.panelText(fonts, "מצב נתוני התחבורה", 16f, context.palette.textPrimary).apply {
            typeface = fonts.bold
            ViewCompat.setAccessibilityHeading(this, true)
        })
        val detail = context.panelText(fonts, "", 14f, context.palette.textPrimary).apply {
            setPadding(0, context.dp(6), 0, 0)
        }
        card.addView(detail)
        transitDetailView = detail
        content.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = context.dp(16)
            marginEnd = context.dp(16)
            topMargin = context.dp(8)
            bottomMargin = context.dp(8)
        })

        val label = context.panelText(fonts, "", 14f, context.palette.textPrimary).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(context.palette.accent)
            indeterminateTintList = ColorStateList.valueOf(context.palette.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            max = 100
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(12))
            addView(label)
            addView(progress, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        content.addView(container, 0)
        transitLabelView = label
        transitProgressView = progress

        content.addView(context.panelText(fonts,
            "נתוני התחבורה לא נבנים בתוך PocketIL. בונים אותם בכלי הנפרד למחשב או בכלי לאנדרואיד, " +
                "ומייבאים לכאן את הקובץ שהם יוצרים. תכנון מסלול בתחבורה ציבורית יפעל רק " +
                "אחרי שהחבילה מיובאת ומותקנת.", 13f, context.palette.textSecondary).apply {
            setPadding(context.dp(16), 0, context.dp(16), context.dp(4))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val trips = settingsGroup("נסיעות")
        onDepartures?.let { departures ->
            trips.addView(settingsRow(R.drawable.ic_route_24, "יציאות מתחנות קרובות",
                "לוח זמנים שמור ל־90 הדקות הקרובות", onTap = { if (!transitBusy) departures() }))
        }
        onTransitHistory?.let { history ->
            trips.addView(settingsRow(R.drawable.ic_history_24, "נסיעות אחרונות",
                "תכנון מחדש מהמיקום הנוכחי · שמירה רק לפי בחירה", onTap = history))
        }
        val actions = settingsGroup("ייבוא מקובץ")
        actions.addView(settingsRow(R.drawable.ic_import_24, "ייבוא חבילת תחבורה מקובץ",
            "קובץ ה-ZIP שכלי המחשב או כלי האנדרואיד יצרו", titleColor = context.palette.accent) {
            if (!transitBusy) {
                setTransitError(null)
                onTransitImport()
            }
        })

        val storage = settingsGroup("ניהול")
        val export = settingsRow(R.drawable.ic_share_24, "ייצוא החבילה לקובץ",
            "שמירת עותק לשימוש אישי") {
            if (!transitBusy) onTransitExport()
        }
        storage.addView(settingsRow(R.drawable.ic_layers_24, "ניהול שטח אחסון",
            "בדיקת נפח ומחיקת גרסאות ישנות בלבד") { if (!transitBusy) onStorageDetails() })
        val delete = settingsRow(R.drawable.ic_delete_24, "מחיקת נתוני התחבורה",
            "מסירה את החבילה מהמכשיר. שאר האפליקציה ממשיכה לעבוד.", titleColor = context.palette.destructive) {
            if (!transitBusy) onTransitDelete()
        }
        storage.addView(export)
        val rollback = settingsRow(R.drawable.ic_history_24, "חזרה לחבילה הקודמת",
            "בדיקת תקינות והפעלה מחדש של החבילה הקודמת") {
            if (!transitBusy) onTransitRollback()
        }
        storage.addView(rollback)
        transitRollbackRow = rollback
        storage.addView(delete)
        transitExportRow = export
        transitDeleteRow = delete
        refreshTransit()
    }

    /** Called by the host while a download, build or import is running. */
    fun setTransitProgress(visible: Boolean, text: String?, percent: Int) {
        transitBusy = visible
        val label = transitLabelView ?: return
        val bar = transitProgressView ?: return
        label.visibility = if (visible) View.VISIBLE else View.GONE
        bar.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            label.text = text.orEmpty()
            if (percent in 0..100) {
                bar.isIndeterminate = false
                bar.progress = percent
            } else {
                bar.isIndeterminate = true
            }
        }
        renderTransitRows()
    }

    fun setTransitError(message: String?) {
        transitError = message
        val detail = transitDetailView ?: return
        if (message == null) {
            refreshTransit()
        } else {
            detail.text = message
            detail.setTextColor(context.palette.destructive)
        }
    }

    fun refreshTransit() {
        val status = transitStatus()
        val detail = transitDetailView
        val failure = transitError
        if (detail != null && failure != null) {
            // A failure stays on screen until the next action clears it.
            detail.setTextColor(context.palette.destructive)
            detail.text = failure
        } else if (detail != null) {
            detail.setTextColor(context.palette.textPrimary)
            detail.text = when {
                status.installed && status.first != null && status.last != null ->
                    "מותקן · תוקף ${status.first} עד ${status.last} · ${fileSize(status.bytes)}"
                status.installed -> "מותקן · ${fileSize(status.bytes)}"
                else -> "לא מותקן · תכנון מסלול בתחבורה ציבורית כבוי"
            }
        }
        renderTransitRows()
        // refreshMain() routes a transit refresh back here, so calling it while
        // this page is the visible one recursed until the stack ran out.
        if (page != Page.TRANSIT) refreshMain()
    }

    private fun renderTransitRows() {
        val status = transitStatus()
        val installed = status.installed
        transitRollbackRow?.visibility = if (status.canRollback && !transitBusy) View.VISIBLE else View.GONE
        val visible = if (installed && !transitBusy) View.VISIBLE else View.GONE
        transitExportRow?.visibility = visible
        transitDeleteRow?.visibility = visible
    }

    private fun fileSize(bytes: Long): String {
        val (divisor, unit) = when {
            bytes >= (1L shl 30) -> (1L shl 30) to "ג״ב"
            bytes >= (1L shl 20) -> (1L shl 20) to "מ״ב"
            bytes >= 1024 -> 1024L to "ק״ב"
            else -> 1L to "בתים"
        }
        val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            .format(bytes.toDouble() / divisor)
        return "${BidiFormatter.getInstance(true).unicodeWrap(number)} $unit"
    }

    private val transferBusy: Boolean get() = download != null || importing

    private fun renderTransfer() {
        val ui = transferView ?: return
        val busy = transferBusy
        listOf(ui.download, ui.import, ui.delete).forEach { action ->
            action.isEnabled = !busy
            action.alpha = if (busy) 0.55f else 1f
        }
        val operation = download
        val label = when {
            importing -> "מייבא ובודק את חבילת הנתונים…"
            operation == null -> transferError
            operation.label == null -> "מכין את ההורדה…"
            operation.isFinishing -> "מסיים את ההורדה ומכין את הקבצים…"
            else -> {
                val pct = NumberFormat.getPercentInstance().format(operation.percent / 100.0)
                val isolatedPct = BidiFormatter.getInstance(true).unicodeWrap(pct)
                "בהורדה: ${operation.label} ($isolatedPct)"
            }
        }
        val firstFeedback = label != null && (ui.container.visibility != View.VISIBLE ||
            (!busy && ui.label.text.toString() != label))
        ui.container.visibility = if (label == null) View.GONE else View.VISIBLE
        if (firstFeedback && isOpen) scroll.post {
            if (transferView === ui && ui.container.isShown) scroll.scrollTo(0, 0)
        }
        ui.progress.visibility = if (busy) View.VISIBLE else View.GONE
        ui.label.setTextColor(if (busy) context.palette.textPrimary else context.palette.destructive)
        // TalkBack should announce phase/error changes, not every incoming percentage.
        ui.label.accessibilityLiveRegion = if (operation?.label != null && !operation.isFinishing)
            View.ACCESSIBILITY_LIVE_REGION_NONE else View.ACCESSIBILITY_LIVE_REGION_POLITE
        if (ui.label.text.toString() != label.orEmpty()) ui.label.text = label.orEmpty()
        ui.progress.isIndeterminate = importing || operation?.label == null || operation.isFinishing
        if (!ui.progress.isIndeterminate && operation != null) ui.progress.progress = operation.percent
    }

    private fun confirmDelete() {
        if (transferBusy || confirmation?.isShowing == true) return
        confirmation = context.panelConfirmation(
            fonts = fonts,
            title = "למחוק את נתוני האופליין?",
            message = "המפה, מאגר העסקים ונתוני הניווט שהורדו או יובאו יימחקו. " +
                "כדי להשתמש בהם שוב צריך להוריד או לייבא אותם. המקומות השמורים יישארו.",
            positive = "מחיקת הנתונים",
            onDismiss = { confirmation = null },
        ) {
            if (!transferBusy) {
                setTransferError(null)
                onDelete()
                refreshStatus()
            }
        }
    }

    private fun settingsRow(
        icon: Int, title: String, subtitle: String, titleColor: Int = context.palette.textPrimary,
        subpage: Boolean = false, onTap: () -> Unit,
    ): View = createRow(icon, title, subtitle, titleColor, subpage, onTap).row

    private fun createRow(icon: Int, title: String, subtitle: String, titleColor: Int,
                          subpage: Boolean, onTap: () -> Unit): Row {
        val titleView = context.panelText(fonts, title, 16f, titleColor)
        val subtitleView = context.panelText(fonts, subtitle, 13f, context.palette.textSecondary)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(64)
            setPaddingRelative(context.dp(16), context.dp(6), context.dp(16), context.dp(6))
            foreground = context.ripple()
            addView(context.iconView(icon, context.palette.textSecondary).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPaddingRelative(context.dp(16), 0, if (subpage) context.dp(12) else 0, 0)
                addView(titleView)
                addView(subtitleView)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (subpage) {
                addView(context.iconView(R.drawable.ic_arrow_back_24, context.palette.textSecondary, 18).apply {
                    // The vector auto-mirrors. Rotate a back arrow to point into the subpage.
                    rotation = 180f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            isFocusable = true
            setOnClickListener { onTap() }
        }
        return Row(row, titleView, subtitleView)
    }

    private data class Row(val row: View, val title: TextView, val subtitle: TextView)

    private fun updateCheck(title: String, fallback: String, value: String?, onTap: () -> Unit,
                            parent: LinearLayout = content): UpdateRow {
        val views = createRow(R.drawable.ic_refresh_24, title, fallback, context.palette.textPrimary, false, onTap)
        views.subtitle.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        parent.addView(views.row)
        return UpdateRow(views.row, views.title, title, views.subtitle, fallback).also { it.show(value) }
    }

    private class UpdateRow(val row: View, val title: TextView, val baseTitle: String,
                            val subtitle: TextView, val fallback: String) {
        fun show(value: String?) {
            val state = offlineUpdateState(value)
            row.isEnabled = state != OfflineUpdateState.CHECKING
            title.text = when {
                state == OfflineUpdateState.ERROR -> "בדיקת עדכון מחדש"
                else -> baseTitle
            }
            subtitle.text = value ?: fallback
            subtitle.setTextColor(if (state == OfflineUpdateState.ERROR) row.context.palette.destructive
                else row.context.palette.textSecondary)
        }
    }

    private class AppUpdateRow(
        private val row: View, private val title: TextView, private val subtitle: TextView,
        private val bar: ProgressBar, private val fallback: String,
    ) {
        fun show(state: AppUpdateState) {
            row.isEnabled = !state.busy
            if (title.text != state.title) title.text = state.title
            val colors = row.context.palette
            title.setTextColor(when {
                state.error -> colors.destructive
                state.waiting -> colors.accent
                else -> colors.textPrimary
            })
            title.paint.isFakeBoldText = state.waiting
            subtitle.text = state.message ?: fallback
            // Announce state changes, not every single percentage tick.
            subtitle.accessibilityLiveRegion = if (state.progress == null)
                View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            subtitle.setTextColor(if (state.error) row.context.palette.destructive else row.context.palette.textSecondary)
            bar.visibility = if (state.progress != null || state.busy) View.VISIBLE else View.GONE
            bar.isIndeterminate = state.busy && state.progress == null
            if (!bar.isIndeterminate) bar.progress = state.progress?.coerceIn(0, 100) ?: 0
        }
    }

    private class TransferView(val download: View, val import: View, val delete: View, val container: View,
                               val label: TextView, val progress: ProgressBar)

    private fun showDiagnostics() {
        val text = try {
            diagnosticsText().ifBlank { "אין נתוני אבחון להצגה." }
        } catch (_: Exception) {
            "לא ניתן לקרוא את האבחון. חזרו להגדרות ונסו שוב."
        }
        content.addView(context.panelText(fonts, text, 15f, context.palette.textPrimary).apply {
            setPadding(context.dp(16), context.dp(14), context.dp(16), 0)
            setTextIsSelectable(true)
        })
    }

    // ---- About sub-page ----------------------------------------------------------

    private fun showAbout() {

        fun paragraph(text: String, paddingTop: Int = 10): TextView = TextView(context).apply {
            this.text = text
            textSize = 15f; typeface = fonts.regular; setTextColor(context.palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(context.dp(16), context.dp(paddingTop), context.dp(16), 0)
        }

        content.addView(paragraph("גרסה ${versionName()}", paddingTop = 14))
        content.addView(paragraph("פותח באהבה לקהילת מתמחים טופ, ע״י @הבריסקער-רב"))
        content.addView(linkRow("הפרופיל שלי במתמחים טופ",
            "https://mitmachim.top/user/%D7%94%D7%91%D7%A8%D7%99%D7%A1%D7%A7%D7%A2%D7%A8-%D7%A8%D7%91"))
        content.addView(linkRow("עקבו / תנו כוכב בגיטהאב - זה עוזר להמשיך!",
            "https://github.com/jcool-j/PocketIL"))

        content.addView(supportCard(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = context.dp(12)
            marginEnd = context.dp(12)
            topMargin = context.dp(8)
        })

        content.addView(context.sectionHeader(fonts, "רישיונות ותודות"))
        listOf(
            "מפה, כתובות וגרפי ניווט · © OpenStreetMap contributors, רישיון ODbL",
            "אריחי המפה: © OpenMapTiles, רישיון CC-BY 4.0",
            "מאגר העסקים · Overture Maps Foundation וספקי המידע, לפי המקור (CDLA-Permissive 2.0, Apache 2.0 או CC0)",
            "נתוני data.gov.il כשהם נכללים במאגר · לפי תנאי המקור",
            "שעות פתיחה של רשתות · AllThePlaces, רישיון CC0",
            "לוחות זמנים לתחבורה ציבורית · משרד התחבורה, מייבוא מקומי בלבד",
            "סמלי מפה · Maki מאת Mapbox, רישיון CC0",
            "גופני Heebo ו-Noto Sans: SIL Open Font License 1.1",
            "אייקונים: Material Icons, רישיון Apache 2.0",
            "מנוע מפה: MapLibre GL Native, רישיון BSD",
            "ניווט: GraphHopper, רישיון Apache 2.0",
            "האפליקציה: קוד פתוח, רישיון GPL-3.0",
        ).forEach {
            content.addView(TextView(context).apply {
                text = context.getString(R.string.about_credit, it)
                textSize = 14f; typeface = fonts.regular; setTextColor(context.palette.textSecondary)
                textDirection = View.TEXT_DIRECTION_RTL
                setPadding(context.dp(16), context.dp(4), context.dp(16), 0)
            })
        }
    }

    private fun supportCard(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.rounded(context.palette.menuSurface, 20f)
        setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
        addView(context.panelText(fonts, "תומכים ב־PocketIL ☕", 17f, context.palette.textPrimary).apply {
            typeface = fonts.medium
            ViewCompat.setAccessibilityHeading(this, true)
        })
        addView(context.panelText(fonts,
            "PocketIL היא אפליקציה חינמית בקוד פתוח. אם היא שימושית לכם, תוכלו לתמוך בהמשך הפיתוח והשיפור שלה באמצעות תרומה לבחירתכם. תודה על התמיכה!",
            14f, context.palette.textSecondary).apply {
            setPadding(0, context.dp(4), 0, context.dp(12))
            setLineSpacing(context.dp(2).toFloat(), 1f)
        })
        addView(context.pillButton(fonts, "תמיכה בפיתוח", R.drawable.ic_category_coffee, filled = false) {
            // Use the same browser selector as the business website action.
            openAboutLink(Intent(Intent.ACTION_VIEW, Uri.parse("https://buymeacoffee.com/pocketil")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            })
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }

    private fun linkRow(title: String, url: String): View =
        context.listRow(fonts, R.drawable.ic_share_24, title, titleColor = context.palette.accent) {
            openAboutLink(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }

    private fun openAboutLink(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "אין אפליקציה לפתיחת הקישור", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, "לא ניתן לפתוח את הקישור במכשיר זה", Toast.LENGTH_SHORT).show()
        }
    }

    private fun versionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }
}

/** Normalizes out-of-range values; a file at 100% can still be validating or unpacking. */
internal class OfflineDownload private constructor(val label: String?, val percent: Int) {
    val isFinishing: Boolean get() = label != null && percent == 100

    companion object {
        fun from(label: String?, pct: Int) = OfflineDownload(label?.takeUnless { it.isBlank() }, pct.coerceIn(0, 100))
    }
}

internal enum class OfflineUpdateState { CHECKING, ERROR, READY }

/** The existing host supplies localized status text, not a typed result. */
internal fun offlineUpdateState(text: String?): OfflineUpdateState = when {
    text == "בודק..." || text == "בודק…" -> OfflineUpdateState.CHECKING
    text?.startsWith("בדיקת העדכון נכשלה") == true -> OfflineUpdateState.ERROR
    else -> OfflineUpdateState.READY
}

// The two top-level menu panels use the same header and confirmation styling.
internal fun Context.panelSurface() = object : LinearLayout(this) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Keep the background and input surface full width while centering the
        // content on wide windows. Insets recalculate on split-screen/rotation.
        val gutter = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            ((MeasureSpec.getSize(widthMeasureSpec) - context.dp(520)) / 2).coerceAtLeast(0)
        } else 0
        if (paddingLeft != gutter || paddingRight != gutter) {
            setPadding(gutter, paddingTop, gutter, paddingBottom)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}.apply {
    orientation = LinearLayout.VERTICAL
    layoutDirection = View.LAYOUT_DIRECTION_RTL
    setBackgroundColor(palette.surface)
    visibility = View.GONE
}

internal fun Context.panelText(fonts: Fonts, label: String, sizeSp: Float, color: Int) = TextView(this).apply {
    text = label
    textSize = sizeSp
    typeface = fonts.regular
    setTextColor(color)
    textDirection = View.TEXT_DIRECTION_RTL
    gravity = Gravity.START
}

internal fun Context.panelHeader(fonts: Fonts, title: String, backLabel: String,
                                 onBack: () -> Unit): Pair<LinearLayout, TextView> {
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(8), dp(8), dp(16), dp(8))
    }
    // MainActivity already places the panel inside the safe area.
    val button = FrameLayout(this).apply {
        contentDescription = backLabel
        foreground = ripple()
        addView(iconView(R.drawable.ic_arrow_back_24, palette.textPrimary),
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        setOnClickListener { onBack() }
    }
    val heading = panelText(fonts, title, 21f, palette.textPrimary).apply {
        typeface = fonts.bold
        ViewCompat.setAccessibilityHeading(this, true)
        setPaddingRelative(dp(8), 0, 0, 0)
    }
    header.addView(button, LinearLayout.LayoutParams(dp(48), dp(48)))
    header.addView(heading, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    return header to heading
}

internal fun Context.panelConfirmation(fonts: Fonts, title: String, message: CharSequence, positive: String,
                                       onDismiss: () -> Unit, positiveColor: Int = palette.destructive,
                                       onConfirm: () -> Unit): AlertDialog =
    AlertDialog.Builder(this)
        .setCustomTitle(panelText(fonts, title, 20f, palette.textPrimary).apply {
            typeface = fonts.bold
            ViewCompat.setAccessibilityHeading(this, true)
            setPaddingRelative(dp(24), dp(20), dp(24), dp(8))
        })
        .setMessage(message)
        .setNegativeButton("ביטול", null)
        .setPositiveButton(positive) { _, _ -> onConfirm() }
        .create().also { dialog ->
            dialog.setOnDismissListener { onDismiss() }
            dialog.show()
            dialog.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(palette.accent)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(positiveColor)
            dialog.findViewById<TextView>(android.R.id.message)?.apply {
                typeface = fonts.regular
                textDirection = View.TEXT_DIRECTION_RTL
                gravity = Gravity.START
            }
        }
