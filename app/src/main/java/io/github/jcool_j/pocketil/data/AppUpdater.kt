package io.github.jcool_j.pocketil.data

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Status for the app update row, independent of the offline-data transfer. */
data class AppUpdateState(
    val title: String = "עדכון אפליקציה",
    val message: String? = null,
    val busy: Boolean = false,
    val progress: Int? = null,
    val waiting: Boolean = false,
    val error: Boolean = false,
)

internal class AppUpdater(
    private val activity: ComponentActivity,
    private val requestPermission: (Intent) -> Unit,
    private val changed: () -> Unit,
) {
    var state = AppUpdateState()
        private set
    private var work: Job? = null
    private var downloadAfterCheck = false
    private var permissionPending = false
    private var candidate: AppUpdateFiles.Release? = null
    private var ready: File? = null
    private var universalDialog: AlertDialog? = null

    fun check(silent: Boolean) {
        if (universalDialog?.isShowing == true) return
        if (!silent && ready?.isFile == true) {
            if (!permissionPending) install()
            return
        }
        if (work?.isActive == true) {
            if (!silent && !state.busy) {
                downloadAfterCheck = true
                checking()
            }
            return
        }
        if (silent && (candidate != null || ready != null)) return
        downloadAfterCheck = !silent
        if (!silent) checking()
        work = activity.lifecycleScope.launch {
            try {
                val selected = candidate?.takeIf { downloadAfterCheck } ?: AppUpdateFiles.latest()
                val installed = activity.packageManager.getPackageInfo(activity.packageName, 0)
                val name = installed.versionName.orEmpty()
                val code = PackageInfoCompat.getLongVersionCode(installed)
                if (selected == null) {
                    if (downloadAfterCheck) error("לא נמצא מידע על העדכון. נסו שוב.")
                    return@launch
                }
                if (!selected.newerThan(code, name)) {
                    if (downloadAfterCheck) show(AppUpdateState(message = "האפליקציה מעודכנת ($name)"))
                    return@launch
                }
                val asset = selected.asset
                if (asset == null) {
                    if (selected.universal == null) {
                        if (downloadAfterCheck) error("לא נמצא קובץ עדכון שתואם למכשיר.")
                    } else {
                        candidate = selected
                        show(AppUpdateState("אפשרויות עדכון", "אין APK ייעודי תואם. זמינה גרסה אוניברסלית.",
                            waiting = true))
                        if (downloadAfterCheck) activity.lifecycle.withResumed { offerUniversal(selected) }
                    }
                    return@launch
                }
                if (!downloadAfterCheck) {
                    candidate = selected
                    show(AppUpdateState("הורדת גרסה ${selected.name}", "עדכון זמין. לחצו להורדה ולהתקנה.", waiting = true))
                    return@launch
                }
                transfer(selected, asset)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (downloadAfterCheck) error(if (state.progress != null)
                    "לא ניתן להוריד או לאמת את העדכון. נסו שוב." else
                    "בדיקת העדכון נכשלה. בדקו את החיבור ונסו שוב.")
            }
        }
    }

    private fun offerUniversal(release: AppUpdateFiles.Release) {
        val asset = release.universal ?: return
        if (universalDialog?.isShowing == true) return
        val size = (asset.size + 524_288L) / 1_048_576L
        val dialog = AlertDialog.Builder(activity)
            .setTitle("להוריד את הגרסה האוניברסלית?")
            .setMessage("לא נמצא APK ייעודי שתואם למכשיר. הקובץ האוניברסלי גדול יותר (כ־$size מ״ב).")
            .setNegativeButton("לא עכשיו", null)
            .setPositiveButton("הורדה") { _, _ ->
                work = activity.lifecycleScope.launch { transfer(release, asset) }
            }
            .create()
        universalDialog = dialog
        dialog.setOnDismissListener { universalDialog = null }
        dialog.show()
        dialog.window?.decorView?.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private suspend fun transfer(release: AppUpdateFiles.Release, asset: AppUpdateFiles.Asset) {
        candidate = null
        downloading(0)
        try {
            val file = AppUpdateFiles.download(activity, release, asset) { pct ->
                withContext(Dispatchers.Main) { downloading(pct) }
            }
            ready = file
            activity.lifecycle.withResumed { install() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error("לא ניתן להוריד או לאמת את העדכון. נסו שוב.")
        }
    }

    fun close() {
        universalDialog?.dismiss()
    }

    fun onPermissionResult() {
        if (!permissionPending) return
        permissionPending = false
        if (activity.packageManager.canRequestPackageInstalls()) {
            if (ready?.isFile == true) install()
            else error("קובץ העדכון כבר לא זמין. הורידו אותו שוב.")
        } else {
            ready("כדי להתקין, יש לאפשר ל־PocketIL להתקין אפליקציות. לחצו כדי לנסות שוב.")
        }
    }

    private fun install() {
        val file = ready?.takeIf(File::isFile) ?: return
        try {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                permissionPending = true
                show(AppUpdateState("ממתין לאישור התקנה", "אשרו ל־PocketIL להתקין אפליקציות בהגדרות אנדרואיד.",
                    busy = true, waiting = true))
                requestPermission(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", file)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ready("ההורדה הושלמה. אם ההתקנה בוטלה, לחצו כדי לפתוח אותה שוב.")
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            installUnavailable()
        } catch (_: SecurityException) {
            installUnavailable()
        }
    }

    private fun installUnavailable() {
        permissionPending = false
        ready("לא ניתן לפתוח את מסך ההתקנה במכשיר. לחצו כדי לנסות שוב.")
    }

    private fun checking() = show(AppUpdateState("בודק עדכון…", busy = true))
    private fun downloading(pct: Int) = show(AppUpdateState("מוריד עדכון", "$pct%", busy = true, progress = pct))
    private fun ready(message: String) = show(AppUpdateState("התקנת העדכון", message, waiting = true))
    private fun error(message: String) = show(AppUpdateState("ניסיון עדכון נוסף", message, error = true))
    private fun show(value: AppUpdateState) {
        state = value
        changed()
    }
}
