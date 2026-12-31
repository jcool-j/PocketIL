package io.github.jcool_j.pocketil.transit

import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import io.github.jcool_j.pocketil.transit.build.AndroidDb
import io.github.jcool_j.pocketil.transit.build.TransitPackBuilder
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Downloads, builds, verifies, installs and exports the offline transit pack.
 *
 * The walking graph is OpenStreetMap data and is fetched from the project's own
 * release. The ministry feed is always fetched from the ministry and processed
 * here on the device: this app never stores or republishes it as data. The zip
 * is deleted as soon as the pack is built.
 *
 * Nothing becomes active until the assembled directory has been sealed, its
 * manifest digest computed locally, and every file verified by the store.
 */
internal class TransitPackInstaller(filesDir: File) {

    enum class Phase { GRAPH, FEED, BUILD, SEAL, DONE }

    data class Progress(val phase: Phase, val label: String, val percent: Int)

    data class Status(val installed: Boolean, val first: String?, val last: String?, val bytes: Long, val stops: Int)

    private val root = File(filesDir, STORE)
    private val store = TransitGenerationStore(root)
    private val pinFile = AtomicFile(File(root, PIN))

    fun pin(): String? = try {
        pinFile.openRead().buffered().use { input ->
            val text = input.readBytes().toString(Charsets.US_ASCII).trim()
            text.takeIf { it.matches(DIGEST) }
        }
    } catch (_: IOException) {
        null
    }

    fun status(): Status {
        val digest = pin() ?: return Status(false, null, null, 0, 0)
        // Cheap on purpose: this runs on the UI thread. Hashing every pack file
        // here froze the settings page for seconds; the full verification stays
        // with install and with opening the pack for routing.
        val manifest = store.describeActivePack(digest) ?: return Status(false, null, null, 0, 0)
        val directory = store.activeDirectory() ?: return Status(false, null, null, 0, 0)
        return Status(true, manifest.first.toString(), manifest.last.toString(),
            sizeOf(directory), manifest.stopCount)
    }

    /** One action: the walking graph, the ministry feed, the build and the switch.
     *
     * Downloads survive a failed attempt so a retry does not spend his data
     * again: the walking graph stays in the store's cache, and once the pack has
     * been built the staging directory is kept so a retry only repeats the step
     * that failed. The ministry feed itself is deleted as soon as it is parsed. */
    fun install(onProgress: (Progress) -> Unit, checkActive: () -> Unit) {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("cannot create the transit store")
        val cache = File(root, CACHE).apply { if (!isDirectory && !mkdirs()) throw IOException("cannot create the download cache") }
        val staging = File(root, STAGING).apply { if (!isDirectory && !mkdir()) throw IOException("cannot create a staging directory") }
        val graphZip = File(cache, GRAPH_TEMP)
        val feedZip = File(cache, FEED_TEMP)
        val info = File(cache, BUILD_INFO)
        var built = false
        var installed = false
        try {
            if (!File(staging, TIMETABLE).isFile) {
                if (!graphZip.isFile) {
                    onProgress(Progress(Phase.GRAPH, "מוריד את נתוני הניווט", 0))
                    download(GRAPH_URL, graphZip) { pct -> onProgress(Progress(Phase.GRAPH, "מוריד את נתוני הניווט", pct)) }
                }
                checkActive()
                val foot = File(staging, FOOT)
                if (!foot.isDirectory) {
                    if (!foot.mkdir()) throw IOException("cannot create the graph directory")
                    extractGraph(graphZip, foot)
                }
                if (!feedZip.isFile) {
                    onProgress(Progress(Phase.FEED, "מוריד את נתוני משרד התחבורה", 0))
                    download(FEED_URL, feedZip) { pct -> onProgress(Progress(Phase.FEED, "מוריד את נתוני משרד התחבורה", pct)) }
                }
                checkActive()
                onProgress(Progress(Phase.BUILD, "בונה את לוחות הזמנים", 0))
                val pack = build(feedZip, staging, onProgress)
                feedZip.delete()
                info.writeText("${pack.firstDay} ${pack.lastDay} ${pack.stops}")
            }
            built = true
            checkActive()
            linkTransfers(staging, onProgress)
            checkActive()
            val parts = info.readText().split(' ')
            if (parts.size != 3) throw IOException("the build record is missing")
            onProgress(Progress(Phase.SEAL, "בודק את החבילה", 100))
            removeSidecars(staging)
            val digest = TransitPackBuilder.seal(staging, parts[0], parts[1], parts[2].toLong())
            store.installPack(digest, staging, checkActive)
            installed = true
            writePin(digest)
            info.delete()
            onProgress(Progress(Phase.DONE, "מוכן", 100))
        } catch (error: Exception) {
            if (!built) {
                // A build that never finished cannot be resumed: start clean next time.
                staging.deleteRecursively()
                feedZip.delete()
                info.delete()
            }
            throw error
        } finally {
            feedZip.delete()
            if (installed) staging.deleteRecursively()
        }
    }

    /** The ministry feed carries no transfers.txt, so the transfer links are
     * derived from the walking graph the pack already has. A staging directory
     * built before this step existed gets the table filled on resume instead of
     * being thrown away. */
    private fun linkTransfers(staging: File, onProgress: (Progress) -> Unit) {
        val timetable = File(staging, TIMETABLE)
        if (TransitTransferBinder.hasLinks(timetable)) return
        onProgress(Progress(Phase.BUILD, "מחשב קישורי הליכה בין תחנות", 0))
        val foot = TransitFootAccess.open(File(staging, FOOT))
            ?: throw IOException("the walking graph did not open for the transfer links")
        foot.use {
            TransitTransferBinder.bind(timetable, { a, b -> it.transferSeconds(a, b) }) { percent ->
                onProgress(Progress(Phase.BUILD, "מחשב קישורי הליכה בין תחנות", percent))
            }
        }
    }

    /** Android leaves journal sidecars next to the database; the pack format has
     * no place for them and would reject the directory. */
    private fun removeSidecars(directory: File) {
        for (name in SIDECARS) File(directory, TIMETABLE + name).delete()
    }

    /** Installs a pack produced by the standalone app or the computer tool. */
    fun importPack(source: InputStream, onProgress: (Progress) -> Unit, checkActive: () -> Unit) {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("cannot create the transit store")
        val staging = File(root, "stage-" + System.currentTimeMillis())
        if (!staging.mkdir()) throw IOException("cannot create a staging directory")
        var installed = false
        val incoming = File(staging, IMPORT_TEMP)
        try {
            onProgress(Progress(Phase.SEAL, "קורא את הקובץ", 0))
            FileOutputStream(incoming).use { output -> source.copyTo(output, 1 shl 16) }
            extractPack(incoming, staging)
            incoming.delete()
            checkActive()
            val manifest = File(staging, TransitPackManifest.MANIFEST)
            if (!manifest.isFile) throw IOException("the file has no pack manifest")
            val digest = sha256(manifest)
            onProgress(Progress(Phase.SEAL, "בודק את החבילה", 100))
            store.installPack(digest, staging, checkActive)
            installed = true
            writePin(digest)
            onProgress(Progress(Phase.DONE, "מוכן", 100))
        } finally {
            if (!installed) staging.deleteRecursively()
        }
    }

    /** Writes the installed generation, manifest included, as one file. */
    fun exportPack(output: OutputStream) {
        val digest = pin() ?: throw IOException("no transit pack is installed")
        val verified = store.verifiedActivePack(digest) ?: throw IOException("no transit pack is installed")
        ZipOutputStream(output.buffered()).use { zip ->
            for (file in verified.directory.listFiles().orEmpty().sortedBy { it.name }) {
                if (file.isDirectory) {
                    for (child in file.listFiles().orEmpty().sortedBy { it.name }) {
                        zip.putNextEntry(ZipEntry(file.name + "/" + child.name))
                        child.inputStream().use { it.copyTo(zip, 1 shl 16) }
                        zip.closeEntry()
                    }
                } else {
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(zip, 1 shl 16) }
                    zip.closeEntry()
                }
            }
        }
    }

    fun delete() {
        pinFile.delete()
        root.deleteRecursively()
    }

    private fun writePin(digest: String) {
        var output: FileOutputStream? = null
        try {
            output = pinFile.startWrite()
            output.write(digest.toByteArray(Charsets.US_ASCII))
            output.fd.sync()
            pinFile.finishWrite(output)
            output = null
        } finally {
            output?.let(pinFile::failWrite)
        }
    }

    private fun build(feed: File, directory: File, onProgress: (Progress) -> Unit): TransitPackBuilder.Pack {
        val database = File(directory, TIMETABLE)
        if (database.exists() && !database.delete()) throw IOException("cannot replace the timetable")
        val db = SQLiteDatabase.openOrCreateDatabase(database, null)
        val adapter = AndroidDb(db)
        return try {
            TransitPackBuilder.build(feed, adapter, directory) { text ->
                onProgress(Progress(Phase.BUILD, text, 0))
            }
        } finally {
            // A write-ahead log left behind would sit in the pack directory and
            // make the sealed layout invalid, so fold it into the database first.
            try {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            } catch (_: Exception) {
            }
            adapter.close()
        }
    }

    private fun extractGraph(zip: File, target: File) {
        ZipFile(zip).use { archive ->
            for (name in GRAPH_FILES) {
                copyEntry(archive, name, target)
            }
            if (archive.getEntry(TURN_COSTS) != null) copyEntry(archive, TURN_COSTS, target)
        }
    }

    /** Only the files the pack format names are taken; a download may carry more. */
    private fun extractPack(zip: File, target: File) {
        ZipFile(zip).use { archive ->
            for (name in ROOT_FILES + TransitPackManifest.MANIFEST) copyEntry(archive, name, target)
            val foot = File(target, FOOT).apply { if (!mkdir()) throw IOException("cannot create the graph directory") }
            for (name in GRAPH_FILES) copyEntry(archive, "$FOOT/$name", foot)
            if (archive.getEntry("$FOOT/$TURN_COSTS") != null) copyEntry(archive, "$FOOT/$TURN_COSTS", foot)
        }
    }

    private fun copyEntry(archive: ZipFile, name: String, target: File) {
        val entry: ZipEntry = archive.getEntry(name) ?: throw IOException("the file is missing $name")
        archive.getInputStream(entry).use { input ->
            FileOutputStream(File(target, entry.name.substringAfterLast('/'))).use { output ->
                input.copyTo(output, 1 shl 16)
            }
        }
    }

    /** Three attempts before giving up: a phone on mobile data drops a
     * connection often enough that one lost socket must not fail a build. */
    private fun download(url: String, target: File, onPercent: (Int) -> Unit) {
        var lastError: IOException? = null
        for (attempt in 1..3) {
            try {
                transfer(url, target, onPercent)
                return
            } catch (error: IOException) {
                lastError = error
                target.delete()
                if (attempt < 3) {
                    onPercent(0)
                    Thread.sleep(attempt * 5_000L)
                }
            }
        }
        throw IOException("the download failed 3 times: " + (lastError?.message ?: "no reason given"), lastError)
    }

    private fun transfer(url: String, target: File, onPercent: (Int) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PocketIL")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code from $url")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        if (total > 0) {
                            val percent = ((done * 100) / total).toInt()
                            if (percent != last) {
                                last = percent
                                onPercent(percent)
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** OpenStreetMap pedestrian graph, published by the project's own workflow. */
        const val GRAPH_URL = "https://github.com/jcool-j/pocketil-transit/releases/download/foot-latest/foot.zip"

        /** The ministry's nightly feed. Fetched here, processed here, never stored. */
        const val FEED_URL = "https://gtfs.mot.gov.il/gtfsfiles/israel-public-transportation.zip"

        private const val STORE = "transit-store"
        private const val PIN = "pin"
        private const val FOOT = "foot"
        private const val TURN_COSTS = "turn_costs"
        private const val TIMETABLE = "timetable.sqlite"
        private const val GRAPH_TEMP = "graph.zip"
        private const val FEED_TEMP = "feed.zip"
        private const val CACHE = "cache"
        private const val STAGING = "stage-resume"
        private const val BUILD_INFO = "build.txt"
        private val SIDECARS = listOf("-journal", "-wal", "-shm")
        private const val IMPORT_TEMP = "pack.zip"
        private val DIGEST = Regex("[0-9a-f]{64}")
        private val ROOT_FILES = listOf(TIMETABLE, "fares.pifr", "geometry.bin")
        private val GRAPH_FILES = listOf("nodes", "edges", "properties", "location_index", "geometry",
            "edgekv_keys", "edgekv_vals", "nodes_ch_foot", "shortcuts_foot")

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        private fun sizeOf(directory: File): Long = directory.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }
}
