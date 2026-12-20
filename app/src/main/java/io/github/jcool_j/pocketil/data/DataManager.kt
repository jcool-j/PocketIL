package io.github.jcool_j.pocketil.data

import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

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
            val msg = when {
                release == null -> "בדיקת העדכון נכשלה - בדקו חיבור לאינטרנט"
                installed == null -> "גרסת הנתונים הזמינה: ${release.tag} (הגרסה המותקנת לא ידועה)"
                release.tag == installed -> "הנתונים מעודכנים ($installed)"
                else -> {
                    val mb = (release.sizes["israel_data_pack.zip"] ?: 0L) / 1048576
                    val sizeText = if (mb > 0) " - הורדה של כ-$mb מ\"ב" else ""
                    "יש עדכון נתונים: ${release.tag} (מותקן: $installed)$sizeText"
                }
            }
            activity.runOnUiThread { onResult(msg) }
        }
    }

    fun checkFiles() {
        if (!PackSwapper.recover(activity.filesDir)) {
            reportTransferFailure("שחזור נתוני האופליין לא הושלם. נסו לפתוח את היישום מחדש.")
            return
        }
        val dbFile = File(activity.filesDir, "israel_directory.db")
        val mapFile = File(activity.filesDir, "israel_map.pmtiles")
        if (dbFile.exists()) directory.open()
        onMissingData?.invoke(!dbFile.exists() || !mapFile.exists())
    }

    fun statusText(): String {
        val db = File(activity.filesDir, "israel_directory.db")
        val mapF = File(activity.filesDir, "israel_map.pmtiles")
        val routing = File(activity.filesDir, "israel_routing")
        fun mb(f: File) = String.format(Locale.US, "%.0f מ״ב", f.length() / 1048576.0)
        return buildString {
            append("מסד נתונים: "); append(if (db.exists()) "מותקן (${mb(db)})" else "לא מותקן")
            append("   ·   ")
            append("מפה: "); append(if (mapF.exists()) "מותקנת (${mb(mapF)})" else "לא מותקנת")
            append("   ·   ")
            append("ניווט: "); append(if (File(routing, "properties").isFile) "מותקן" else "לא מותקן")
        }
    }

    /** The ONLY place downloads start - the user tapped it in settings.
     * One pack zip (db + map + routing) when the release has it; the legacy
     * three-file flow stays for data releases that predate the pack. */
    fun startDownload() {
        if (downloading) return
        downloading = true
        onProgress?.invoke(true, null, 0)
        scope.launch {
            val release = DataDownloader.latestRelease()
            if (release == null) {
                downloading = false
                onProgress?.invoke(false, null, 0)
                reportTransferFailure("לא נמצא קובץ נתונים להורדה. בדקו חיבור ונסו שוב.")
                return@launch
            }
            var ok = true
            var failure: String? = null
            val packUrl = release.files["israel_data_pack.zip"]
            if (packUrl != null) {
                val zip = File(activity.filesDir, "israel_data_pack.zip")
                try {
                    PackSpace.requireRoom(activity.filesDir.usableSpace, release.sizes[zip.name] ?: 0L)
                    val got = DataDownloader.download(activity, packUrl, zip.name) { pct ->
                        activity.runOnUiThread { onProgress?.invoke(true, "חבילת הנתונים", pct) }
                    }
                    ok = got && withContext(Dispatchers.IO) { unpackPack(zip, release.tag) }
                    if (!ok) failure = if (got) "לא ניתן להתקין את חבילת הנתונים" else "ההורדה של חבילת הנתונים נכשלה"
                } catch (_: PackSpace.Full) {
                    ok = false
                    failure = PackSpace.MESSAGE
                } finally {
                    zip.delete()
                }
            } else {
                // Legacy flow for releases without the pack.
                for (name in listOf("israel_directory.db", "israel_map.pmtiles")) {
                    if (File(activity.filesDir, name).exists()) continue
                    val url = release.files[name]
                    if (url == null) { ok = false; failure = "חסר קובץ $name במהדורת הנתונים"; break }
                    val label = if (name.endsWith(".db")) "מסד הנתונים" else "קובץ המפה"
                    if (!DataDownloader.download(activity, url, name) { pct ->
                        activity.runOnUiThread { onProgress?.invoke(true, label, pct) }
                    }) { ok = false; failure = "ההורדה של $label נכשלה"; break }
                }
                if (ok && !File(activity.filesDir, "israel_routing/properties").isFile) {
                    val url = release.files["israel_routing.zip"]
                    if (url != null) {
                        if (DataDownloader.download(activity, url, "israel_routing.zip") { pct ->
                            activity.runOnUiThread { onProgress?.invoke(true, "נתוני הניווט", pct) }
                        }) {
                            val okUnzip = withContext(Dispatchers.IO) {
                                unzipRouting(File(activity.filesDir, "israel_routing.zip"))
                            }
                            File(activity.filesDir, "israel_routing.zip").delete()
                            if (!okUnzip) { ok = false; failure = "נתוני הניווט שהתקבלו פגומים" }
                        } else {
                            ok = false; failure = "ההורדה של נתוני הניווט נכשלה"
                        }
                    }
                }
                // A short/truncated file must fail loudly, never "succeeded".
                if (ok) {
                    val bad = withContext(Dispatchers.IO) {
                        when {
                            !validateDirectoryDb(File(activity.filesDir, "israel_directory.db")) -> "db"
                            !validatePmtiles(File(activity.filesDir, "israel_map.pmtiles")) -> "map"
                            else -> null
                        }
                    }
                    if (bad != null) {
                        ok = false
                        failure = if (bad == "db") "קובץ מסד הנתונים שהתקבל פגום"
                            else "קובץ המפה שהתקבל פגום"
                    }
                }
                if (ok) { try { versionFile.writeText(release.tag) } catch (_: Exception) {} }
            }
            downloading = false
            onProgress?.invoke(false, null, 0)
            if (ok) {
                directory.open()
                onDataChanged?.invoke(true)
                Toast.makeText(activity, "הנתונים הורדו בהצלחה", Toast.LENGTH_SHORT).show()
            } else {
                reportTransferFailure(failure ?: "ההורדה נכשלה, נסו שוב")
            }
            onStatusChanged?.invoke()
        }
    }

    /**
     * Unpacks an israel_data_pack.zip into filesDir: validates EVERY part
     * before replacing anything (corrupt pack leaves the old data working),
     * guards against zip-slip, and swaps the files in only at the end.
     */
    private fun unpackPack(zip: File, version: String?): Boolean {
        val tmp = File(activity.filesDir, "data_pack_tmp")
        return try {
            tmp.deleteRecursively()
            tmp.mkdirs()
            val canonical = tmp.canonicalPath
            ZipFile(zip).use { zf ->
                val available = tmp.usableSpace
                var total = 0L
                for (entry in zf.entries()) {
                    if (!entry.isDirectory && entry.size >= 0) {
                        PackSpace.requireRoom(available - total, entry.size)
                        total += entry.size
                    }
                }
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    val out = File(tmp, e.name)
                    if (!out.canonicalPath.startsWith(canonical)) return false  // zip-slip
                    if (e.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        zf.getInputStream(e).use { input ->
                            out.outputStream().use { input.copyTo(it) }
                        }
                    }
                }
            }
            val newDb = File(tmp, "israel_directory.db")
            val newMap = File(tmp, "israel_map.pmtiles")
            if (!validateDirectoryDb(newDb)) return false
            if (!validatePmtiles(newMap)) return false
            if (!File(tmp, "israel_routing/properties").isFile) return false
            // All parts valid: atomic-ish swap with rollback (P2). Close the
            // db BEFORE its file can be replaced.
            directory.close()
            PackSwapper.install(activity.filesDir, tmp, version)
        } catch (e: Exception) {
            if (PackSpace.isFull(e)) throw PackSpace.Full()
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("DataManager.unpackPack", e)
            false
        } finally {
            tmp.deleteRecursively()
            // An incomplete rollback must be retried before exposing any members.
            if (!File(activity.filesDir, PackSwapper.MARKER).exists()) directory.open()
        }
    }

    /** Single-file import: a user-picked israel_data_pack.zip. Fully offline. */
    fun importPack(uri: Uri) {
        onCenterProgress?.invoke(true)
        scope.launch {
            var failure = "לא ניתן לייבא את חבילת הנתונים. בדקו שהקובץ תקין."
            val ok = withContext(Dispatchers.IO) {
                val tmp = File(activity.filesDir, "israel_data_pack.import")
                try {
                    PackSpace.requireRoom(activity.filesDir.usableSpace, 0)
                    activity.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    } ?: return@withContext false
                    unpackPack(tmp, null)
                } catch (e: Exception) {
                    if (PackSpace.isFull(e)) failure = PackSpace.MESSAGE
                    else io.github.jcool_j.pocketil.CrashReporter.logNonFatal("DataManager.importPack", e)
                    false
                } finally {
                    tmp.delete()
                }
            }
            onCenterProgress?.invoke(false)
            if (ok) {
                onDataChanged?.invoke(true)
                Toast.makeText(activity, "חבילת הנתונים יובאה בהצלחה", Toast.LENGTH_SHORT).show()
            } else {
                reportTransferFailure(failure)
            }
            onStatusChanged?.invoke()
        }
    }

    fun delete() {
        directory.close()
        File(activity.filesDir, "israel_directory.db").delete()
        File(activity.filesDir, "israel_map.pmtiles").delete()
        File(activity.filesDir, "israel_routing.zip").delete()
        File(activity.filesDir, "israel_routing").deleteRecursively()
        versionFile.delete()
        onStatusChanged?.invoke()
        checkFiles()
        Toast.makeText(activity, "הנתונים נמחקו", Toast.LENGTH_SHORT).show()
    }

    /** Unpacks israel_routing.zip into filesDir/israel_routing/ and validates
     * the GraphHopper graph (the "properties" file must exist). A partial or
     * hostile zip leaves no broken graph behind. */
    private fun unzipRouting(zip: File): Boolean = try {
        val dest = File(activity.filesDir, "israel_routing")
        dest.deleteRecursively()
        dest.mkdirs()
        val canonical = dest.canonicalPath
        ZipFile(zip).use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val out = File(dest, e.name)
                if (!out.canonicalPath.startsWith(canonical)) return false  // zip-slip
                if (e.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    zf.getInputStream(e).use { input ->
                        out.outputStream().use { input.copyTo(it) }
                    }
                }
            }
        }
        File(dest, "properties").isFile
    } catch (_: Exception) {
        File(activity.filesDir, "israel_routing").deleteRecursively()
        false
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

    /** PMTiles v3 archives start with the magic "PMTiles" followed by version byte 3. */
    private fun validatePmtiles(f: File): Boolean = try {
        if (!f.exists() || f.length() < 127) {
            false
        } else {
            f.inputStream().use { s ->
                val head = ByteArray(8)
                s.read(head) == 8 && String(head, 0, 7) == "PMTiles" && head[7] == 3.toByte()
            }
        }
    } catch (_: Exception) { false }
}
