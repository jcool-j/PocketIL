package io.github.jcool_j.pocketil.transit

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate

/** On-disk generation contract. The expected manifest digest must come from
 * a trusted catalog (or a local test pin), never from the staged directory.
 * Integrity does not prove licensing, provenance, or timetable semantics. */
internal class TransitPackManifest private constructor(
    val first: LocalDate,
    val last: LocalDate,
    val stopCount: Int,
    private val entries: Map<String, Entry>,
) {
    private data class Entry(val size: Long, val sha256: String)

    fun sameGraph(other: TransitPackManifest) =
        entries.filterKeys { it.startsWith("foot/") } == other.entries.filterKeys { it.startsWith("foot/") }

    class Verified internal constructor(val directory: File, val manifest: TransitPackManifest) {
        val timetable get() = File(directory, "timetable.sqlite")
        val fares get() = File(directory, "fares.pifr")
        val geometry get() = File(directory, "geometry.bin")
        val foot get() = File(directory, "foot")
    }

    private fun verifyFiles(directory: File, checkActive: () -> Unit) {
        val listed = children(directory).associateBy { it.name }
        require(listed.keys == ROOT_FILES + setOf(MANIFEST, "foot")) { "Unexpected transit generation contents" }
        val foot = children(checkNotNull(listed["foot"])).associateBy { "foot/${it.name}" }
        val files = listed.filterKeys { it in ROOT_FILES } + foot
        require(files.keys == entries.keys) { "Transit generation file list mismatch" }
        val buffer = ByteArray(128 * 1024)
        for ((path, entry) in entries) {
            checkActive()
            val file = checkNotNull(files[path])
            require(!Files.isSymbolicLink(file.toPath()) && file.isFile && file.length() == entry.size) {
                "Transit generation size or file type mismatch: $path"
            }
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            file.inputStream().use { input ->
                while (true) {
                    checkActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= entry.size) { "Transit generation file grew: $path" }
                    md.update(buffer, 0, count)
                }
            }
            require(total == entry.size && MessageDigest.isEqual(md.digest(), entry.sha256.decodeHex())) {
                "Transit generation digest mismatch: $path"
            }
        }
    }

    companion object {
        internal const val MANIFEST = "generation.manifest"
        const val MAX_MANIFEST = 16 * 1024
        const val MAX_FILE = 4L * 1024 * 1024 * 1024
        const val MAX_TOTAL = 8L * 1024 * 1024 * 1024
        private val ROOT_FILES = setOf("timetable.sqlite", "fares.pifr", "geometry.bin")
        private val REQUIRED_GRAPH_FILES = setOf("nodes", "edges", "properties", "location_index", "geometry",
            "edgekv_keys", "edgekv_vals", "nodes_ch_foot", "shortcuts_foot").map { "foot/$it" }.toSet()
        private val OPTIONAL_GRAPH_FILES = setOf("foot/turn_costs")
        private val DIGEST = Regex("[0-9a-f]{64}")
        private val DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
        private val DIGITS = Regex("[1-9][0-9]{0,9}")

        /** Reads the trusted manifest without hashing the pack files. Cheap enough
         * for a status line; the full check stays for install and for opening
         * the pack for routing. */
        fun describe(directory: File, expectedDigest: String): TransitPackManifest? {
            if (!DIGEST.matches(expectedDigest)) return null
            val file = File(directory, MANIFEST)
            if (Files.isSymbolicLink(file.toPath()) || !file.isFile) return null
            if (file.length() !in 1L..MAX_MANIFEST.toLong()) return null
            return try {
                val bytes = file.inputStream().use { it.readBounded() }
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                if (!MessageDigest.isEqual(hash, expectedDigest.decodeHex())) return null
                parse(bytes)
            } catch (_: Exception) {
                null
            }
        }

        fun verify(directory: File, expectedDigest: String, checkActive: () -> Unit = {}): Verified {
            require(DIGEST.matches(expectedDigest)) { "Expected a trusted transit manifest digest" }
            children(directory)
            val file = File(directory, MANIFEST)
            require(!Files.isSymbolicLink(file.toPath()) && file.isFile && file.length() in 1L..MAX_MANIFEST.toLong()) {
                "Missing or oversized transit generation manifest"
            }
            val bytes = file.inputStream().use { it.readBounded() }
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
            require(MessageDigest.isEqual(hash, expectedDigest.decodeHex())) { "Untrusted transit generation manifest" }
            val manifest = parse(bytes)
            manifest.verifyFiles(directory, checkActive)
            return Verified(directory, manifest)
        }

        private fun parse(bytes: ByteArray): TransitPackManifest {
            require(bytes.all { it == 10.toByte() || it in 32..126 } && bytes.lastOrNull() == 10.toByte()) {
                "Noncanonical transit generation manifest"
            }
            val lines = bytes.toString(Charsets.US_ASCII).dropLast(1).split('\n')
            require(lines.size >= 4 && lines[0] == "PocketIL-Transit-Pack 1" && lines[1] == "timetable-schema 3") {
                "Unsupported transit generation manifest or timetable schema"
            }
            val coverage = lines[2].split(' ')
            require(coverage.size == 3 && coverage[0] == "coverage" && coverage.drop(1).all { DATE.matches(it) })
            val first = LocalDate.parse(coverage[1]); val last = LocalDate.parse(coverage[2])
            require(last.toEpochDay() - first.toEpochDay() in 0L..99L) { "Invalid generation coverage" }
            val stopCount = lines[3].removePrefix("stops ").takeIf { DIGITS.matches(it) }?.toIntOrNull()
            require(lines[3].startsWith("stops ") && stopCount != null && stopCount in 2..1_000_000)
            val entries = linkedMapOf<String, Entry>()
            var prior = ""
            var total = 0L
            val required = ROOT_FILES + REQUIRED_GRAPH_FILES
            for (line in lines.drop(4)) {
                val parts = line.split(' ')
                require(parts.size == 4 && parts[0] == "file" && DIGITS.matches(parts[2]) && DIGEST.matches(parts[3]))
                val path = parts[1]
                require(path > prior && (path in required || path in OPTIONAL_GRAPH_FILES)) {
                    "Invalid, duplicate or out-of-order transit component"
                }
                val size = parts[2].toLong()
                total += size
                require(size <= MAX_FILE && total <= MAX_TOTAL) { "Transit generation exceeds size limit" }
                entries[path] = Entry(size, parts[3]); prior = path
            }
            require(entries.keys.containsAll(required)) { "Missing required transit components" }
            return TransitPackManifest(first, last, stopCount, entries)
        }

        private fun children(directory: File): Array<File> {
            require(!Files.isSymbolicLink(directory.toPath()) && directory.isDirectory) { "Invalid transit directory" }
            return requireNotNull(directory.listFiles()) { "Could not list transit directory" }
        }

        private fun InputStream.readBounded(): ByteArray {
            val bytes = ByteArray(MAX_MANIFEST + 1)
            var size = 0
            while (size < bytes.size) {
                val count = read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            require(size in 1..MAX_MANIFEST)
            return bytes.copyOf(size)
        }

        private fun String.decodeHex() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
