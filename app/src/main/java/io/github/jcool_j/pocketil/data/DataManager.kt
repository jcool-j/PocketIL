package io.github.jcool_j.pocketil.data

import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.ensureActive

/** Owns the offline data files: presence checks, download, import, validation,
 * replacement and deletion. Downloads NEVER start by themselves - startDownload
 * is only wired to the settings row the user taps. UI is notified through the
 * callbacks below; this class holds no view references. */
class DataManager(
    private val activity: ComponentActivity,
    private val scope: CoroutineScope,
    private val directory: DirectoryDb,
) {
    /** Data files are missing (true) or complete (false): show the first-run prompt. */
    var onMissingData: ((Boolean) -> Unit)? = null

    /** Data changed: hide the prompt; reapply the map style when reapplyStyle is set. */
    var onDataChanged: ((reapplyStyle: Boolean) -> Unit)? = null

    /** Download progress: visible flag, current file label, percent. */
    var onProgress: ((visible: Boolean, label: String?, pct: Int) -> Unit)? = null

    /** Installed-status text changed (settings screen refreshes). */
    var onStatusChanged: (() -> Unit)? = null

    /** Import is copying/validating: show the centered spinner. */
    var onCenterProgress: ((Boolean) -> Unit)? = null

    /** Terminal import or download failure, also shown as a fallback toast. */
    var onTransferFailure: ((String) -> Unit)? = null

    private fun reportTransferFailure(message: String) {
        onTransferFailure?.invoke(message)
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    var downloading = false
        private set

    private val versionFile get() = File(activity.filesDir, PackSwapper.VERSION)

    /** The data-* release tag the installed data came from, or null when
     * unknown (manual import, or installed before version tracking). */
    fun installedDataVersion(): String? = try {
        versionFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) { null }

    /**
     * Update CHECK only - never downloads. Reports a human-readable result:
     * current installed tag vs the newest data-* release tag.
     */
    fun checkDataUpdate(onResult: (String) -> Unit) {
        scope.launch {
            val release = DataDownloader.latestRelease()
            val installed = installedDataVersion()
            val pending = release?.let {
                withContext(Dispatchers.IO) {
                    try { DataComponents.pending(activity.filesDir, it) } catch (_: java.io.IOException) { null }
                }
            }
            val msg = when {
                release == null -> "בדיקת העדכון נכשלה - בדקו חיבור לאינטרנט"
                pending != null && pending.isNotEmpty() -> {
                    val parts = pending.joinToString(", ") {
                        when (it) {
                            PackSwapper.DB -> "עסקים וכתובות"
                            PackSwapper.MAP -> "מפה"
                            else -> "ניווט"
                        }
                    }
                    "יש עדכון נתונים: ${release.tag} ($parts). הקבצים ייבדקו לפני ההורדה."
                }
                pending != null -> "כל רכיבי הנתונים מעודכנים (${release.tag})"
                installed == null -> "גרסת הנתונים הזמינה: ${release.tag} (הגרסה המותקנת לא ידועה)"
                release.tag == installed -> "הנתונים מעודכנים ($installed)"
                else -> "יש עדכון נתונים: ${release.tag} (מותקן: $installed). הקבצים ייבדקו לפני ההורדה."
            }
            activity.runOnUiThread { onResult(msg) }
        }
    }

    fun checkFiles() {
        if (inUse.get() || !PackSwapper.recover(activity.filesDir)) {
            reportTransferFailure("שחזור נתוני האופליין לא הושלם. נסו לפתוח את היישום מחדש.")
            return
        }
        val dbFile = File(activity.filesDir, "israel_directory.db")
        val mapFile = File(activity.filesDir, "israel_map.pmtiles")
        if (dbFile.exists()) directory.open()
        onMissingData?.invoke(!dbFile.exists() || !mapFile.exists())
    }

    fun installedFiles(): OfflineFiles = OfflineFiles.read(activity.filesDir, installedDataVersion())

    /** Stage exactly one release. Legacy downloads and manual ZIP imports use
     * the same validation and crash-recoverable commit as component updates. */
    internal var withClosedRouting: (() -> Boolean) -> Boolean = { change -> change() }

    private fun commit(staging: File, tag: String?): Boolean {
        if (!validateDirectoryDb(File(staging, PackSwapper.DB)) ||
            !DataComponents.validMap(File(staging, PackSwapper.MAP)) ||
            !DataComponents.validCarGraph(File(staging, PackSwapper.ROUTING))) return false
        return withClosedRouting {
            directory.close()
            PackSwapper.install(activity.filesDir, staging, tag)
        }
    }

    private fun progress(label: String, pct: Int) = activity.runOnUiThread {
        if (downloading) onProgress?.invoke(true, label, pct)
    }

    fun startDownload() = change("הנתונים הורדו בהצלחה") { root ->
        val release = DataDownloader.latestRelease() ?: return@change false
        val stage = File(root, PackSwapper.STAGING)
        check(stage.mkdir())
        val pack = "israel_data_pack.zip"
        val combined = release.files[pack]
        val hasInstalledData = File(root, PackSwapper.DB).isFile || File(root, PackSwapper.MAP).isFile
        suspend fun fetch(name: String, dest: File): Boolean {
            val label = when (name) {
                PackSwapper.DB -> "מאגר עסקים וכתובות"
                PackSwapper.MAP -> "מפה"
                DataComponents.ROUTE_ZIP -> "נתוני ניווט"
                else -> "חבילת הנתונים"
            }
            val url = release.files[name] ?: return false
            progress(label, 0)
            return DataDownloader.downloadTo(url, dest) { progress(label, it) }
        }
        if (DataComponents.supported(release) && (hasInstalledData || combined == null)) {
            progress("בודק אילו קבצים השתנו", 0)
            DataComponents.stage(root, stage, release, ::fetch)
        } else if (combined != null) {
            val archive = File(stage, pack)
            if (!fetch(pack, archive)) return@change false
            release.hashes[pack]?.let { if (DataComponents.sha(archive) != it) return@change false }
            DataComponents.extract(archive, stage)
            check(archive.delete())
        } else {
            // Older releases have no digests. Never mix files from two tags.
            for (name in DataComponents.names) {
                val asset = File(stage, name)
                if (!fetch(name, asset)) return@change false
                release.hashes[name]?.let { if (DataComponents.sha(asset) != it) return@change false }
                if (name == DataComponents.ROUTE_ZIP) {
                    val dir = File(stage, PackSwapper.ROUTING)
                    check(dir.mkdir())
                    DataComponents.extract(asset, dir, graphOnly = true)
                    check(asset.delete())
                }
            }
        }
        progress("בודק את הקבצים", 100)
        commit(stage, release.tag)
    }

    fun importPack(uri: Uri) = change("חבילת הנתונים יובאה בהצלחה", importing = true) { root ->
        val stage = File(root, PackSwapper.STAGING)
        check(stage.mkdir())
        val zip = File(stage, "import.zip")
        activity.contentResolver.openInputStream(uri)?.use { input ->
            zip.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                var copied = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (copied % (4L shl 20) < n) PackSpace.requireRoom(root.usableSpace, 4L shl 20)
                    output.write(buffer, 0, n)
                    copied += n
                }
            }
        } ?: return@change false
        DataComponents.extract(zip, stage)
        check(zip.delete())
        commit(stage, null)
    }

    fun delete() = change("הנתונים נמחקו", removing = true) { root ->
        withClosedRouting {
            directory.close()
            PackSwapper.remove(root)
        }
    }

    private fun change(success: String, importing: Boolean = false, removing: Boolean = false,
                       operation: suspend CoroutineScope.(File) -> Boolean) {
        if (!inUse.compareAndSet(false, true)) return
        downloading = true
        if (importing) onCenterProgress?.invoke(true) else onProgress?.invoke(true, null, 0)
        scope.launch {
            val root = activity.filesDir
            var failure = if (removing) "מחיקת הנתונים נכשלה" else
                "עדכון הנתונים נכשל. בדקו את החיבור, הקובץ והמקום הפנוי."
            val ok = try {
                withContext(Dispatchers.IO) {
                    if (!PackSwapper.recover(root)) return@withContext false
                    try { operation(root) } finally {
                        File(root, PackSwapper.STAGING).deleteRecursively()
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (PackSpace.isFull(error)) failure = PackSpace.MESSAGE
                false
            } finally {
                downloading = false
                if (importing) onCenterProgress?.invoke(false) else onProgress?.invoke(false, null, 0)
            }
            if (!File(root, PackSwapper.MARKER).exists() && File(root, PackSwapper.DB).isFile) directory.open()
            if (ok) {
                onDataChanged?.invoke(true)
                onMissingData?.invoke(removing)
                Toast.makeText(activity, success, Toast.LENGTH_SHORT).show()
            } else reportTransferFailure(failure)
            onStatusChanged?.invoke()
        }.invokeOnCompletion { inUse.set(false) }
    }

    private companion object {
        val inUse = java.util.concurrent.atomic.AtomicBoolean()
    }

    /** Integrity check for an imported/downloaded directory DB, run on the
     * SAME engine the app queries with (bundled SQLite - P1): quick_check,
     * required tables, and a full integrity pass plus FTS/R-Tree probes.
     * Only ever called after a download/import, never on the UI thread. */
    private fun validateDirectoryDb(f: File): Boolean = try {
        if (!f.exists() || f.length() == 0L) {
            false
        } else {
            BundledDbHandle.openReadOnly(f.absolutePath).use { h -> DbValidation.full(h) }
        }
    } catch (e: Exception) {
        io.github.jcool_j.pocketil.CrashReporter.logNonFatal("DataManager.validateDb", e)
        false
    }
}
