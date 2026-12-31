package io.github.jcool_j.pocketil.transit

import android.util.AtomicFile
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
internal class TransitPackInstaller(filesDir: File) {

    enum class Phase { SEAL, DONE }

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

    companion object {
        private const val STORE = "transit-store"
        private const val PIN = "pin"
        private const val FOOT = "foot"
        private const val TURN_COSTS = "turn_costs"
        private const val TIMETABLE = "timetable.sqlite"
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
