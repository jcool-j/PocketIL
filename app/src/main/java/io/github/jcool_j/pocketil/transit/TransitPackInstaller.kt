package io.github.jcool_j.pocketil.transit

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Verifies, installs and exports the offline transit pack.
 *
 * This app never downloads or builds the pack: the standalone Android tool and
 * the computer tool build it, and the pack is imported here as one file. Nothing
 * becomes active until the file has been unpacked, its manifest digest computed
 * locally, and every file verified by the store.
 */
internal class TransitPackInstaller(filesDir: File, private val available: () -> Long = { filesDir.usableSpace }) {

    enum class Phase { SEAL, DONE }

    data class Progress(val phase: Phase, val label: String, val percent: Int)

    data class Status(val installed: Boolean, val first: String?, val last: String?, val bytes: Long, val stops: Int)

    private val root = File(filesDir, STORE)
    private val store = TransitGenerationStore(root)

    fun pin(): String? = store.activeDigest()

    fun canRollback(): Boolean = store.previousDigest() != null

    fun storage() = store.storage()
    fun cleanup() = store.cleanup()

    fun rollback(checkActive: () -> Unit = {}) = TransitFiles.changing {
        rollbackLocked(checkActive)
    }

    private fun rollbackLocked(checkActive: () -> Unit) {
        val previous = store.previousDigest() ?: throw IOException("אין חבילה קודמת")
        store.rollbackPack(previous, checkActive)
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

    /** Installs a pack produced by the standalone app or the computer tool. */
    fun importPack(source: InputStream, onProgress: (Progress) -> Unit, checkActive: () -> Unit) = TransitFiles.changing {
        if (java.nio.file.Files.isSymbolicLink(root.toPath())) throw IOException("תיקייה לא תקינה")
        if (!root.isDirectory && !root.mkdirs()) throw IOException("cannot create the transit store")
        val staging = File(root, "stage-" + System.currentTimeMillis())
        if (!staging.mkdir()) throw IOException("cannot create a staging directory")
        var installed = false
        val incoming = File(staging, IMPORT_TEMP)
        try {
            onProgress(Progress(Phase.SEAL, "קורא את הקובץ", 0))
            FileOutputStream(incoming).use { output -> copyBounded(source, output, TransitPackManifest.MAX_TOTAL + (1L shl 24), checkActive) }
            extractPack(incoming, staging, checkActive)
            incoming.delete()
            checkActive()
            val manifest = File(staging, TransitPackManifest.MANIFEST)
            if (!manifest.isFile) throw IOException("the file has no pack manifest")
            val digest = sha256(manifest)
            onProgress(Progress(Phase.SEAL, "בודק את החבילה", 100))
            store.installPack(digest, staging, checkActive)
            installed = true
            onProgress(Progress(Phase.DONE, "מוכן", 100))
        } finally {
            if (!installed) staging.deleteRecursively()
        }
    }

    /** Writes the installed generation, manifest included, as one file. */
    fun exportPack(output: OutputStream) = TransitFiles.reading {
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

    fun delete() = TransitFiles.changing {
        if (root.exists()) {
            if (java.nio.file.Files.isSymbolicLink(root.toPath())) throw IOException("תיקייה לא תקינה")
            TransitFiles.remove(root)
        }
    }

    /** Only the files the pack format names are taken; a download may carry more. */
    private fun extractPack(zip: File, target: File, checkActive: () -> Unit) {
        ZipFile(zip).use { archive ->
            val marker = archive.getEntry("schedule-only")
            if (marker != null && marker.size != 0L) throw IOException("עדכון לוחות זמנים לא תקין")
            val graph = GRAPH_FILES.map { "$FOOT/$it" } + listOfNotNull(archive.getEntry("$FOOT/$TURN_COSTS")?.name)
            val wanted = ROOT_FILES + TransitPackManifest.MANIFEST + if (marker == null) graph else emptyList()
            val seen = mutableSetOf<String>()
            val entries = archive.entries()
            while (entries.hasMoreElements()) {
                val name = entries.nextElement().name
                if (marker != null && name !in wanted && name != "schedule-only")
                    throw IOException("רכיב לא צפוי בעדכון לוחות זמנים")
                if ((name in wanted || name == "schedule-only") && !seen.add(name))
                    throw IOException("רכיב כפול בחבילה")
            }
            if (!File(target, FOOT).mkdir()) throw IOException("cannot create the graph directory")
            var remaining = TransitPackManifest.MAX_TOTAL
            for (name in wanted) {
                checkActive()
                val entry = archive.getEntry(name) ?: throw IOException("the file is missing $name")
                val limit = if (name == TransitPackManifest.MANIFEST) TransitPackManifest.MAX_MANIFEST.toLong()
                    else minOf(remaining, TransitPackManifest.MAX_FILE)
                if (entry.size !in 1..limit) throw IOException("invalid component size: $name")
                if (name != TransitPackManifest.MANIFEST) remaining -= entry.size
                archive.getInputStream(entry).use { input ->
                    FileOutputStream(File(target, name)).use { output ->
                        if (copyBounded(input, output, entry.size, checkActive) != entry.size)
                            throw IOException("truncated component: $name")
                    }
                }
            }
            if (marker != null) {
                val fullRequired = "גרף ההליכה חסר או שונה. יש לייבא תחילה את החבילה המלאה המתאימה."
                val digest = pin() ?: throw IOException(fullRequired)
                val base = store.verifiedActivePack(digest, checkActive) ?: throw IOException(fullRequired)
                val fresh = TransitPackManifest.describe(target, sha256(File(target, TransitPackManifest.MANIFEST)))
                    ?: throw IOException("קובץ עדכון פגום")
                if (!fresh.sameGraph(base.manifest)) throw IOException(fullRequired)
                // The graph is immutable. Removing either generation only
                // releases its own reference. Full export remains self-contained.
                for (file in base.foot.listFiles() ?: throw IOException(fullRequired)) {
                    checkActive()
                    val to = File(target, "$FOOT/${file.name}")
                    try {
                        java.nio.file.Files.createLink(to.toPath(), file.toPath())
                    } catch (_: Exception) {
                        if (!to.createNewFile()) throw IOException(fullRequired)
                        file.inputStream().use { input ->
                            to.outputStream().use { copyBounded(input, it, file.length(), checkActive) }
                        }
                    }
                }
            }
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long,
                            checkActive: () -> Unit): Long {
        val buffer = ByteArray(128 * 1024)
        var count = 0L
        while (true) {
            checkActive()
            val n = input.read(buffer)
            if (n == -1) return count
            if (count % (4L shl 20) < n && available() < (20L shl 20))
                throw IOException("אין מספיק מקום פנוי. פנו מקום ונסו שוב.")
            count += n
            if (count > limit) throw IOException("transit pack exceeds size limit")
            output.write(buffer, 0, n)
        }
    }

    companion object {
        private const val STORE = "transit-store"
        private const val FOOT = "foot"
        private const val TURN_COSTS = "turn_costs"
        private const val TIMETABLE = "timetable.sqlite"
        private const val IMPORT_TEMP = "pack.zip"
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
