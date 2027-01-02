package io.github.jcool_j.pocketil.transit

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read

/** App-private files are accessed by multiple activities, workers and installer
 * instances in the same process. A lease spans the whole operation, including
 * closing native graph handles. Never wait on the UI thread for a running plan. */
internal object TransitFiles {
    private val access = ReentrantReadWriteLock()
    fun <T> reading(block: () -> T) = access.read(block)
    fun <T> changing(block: () -> T): T {
        val lock = access.writeLock()
        if (!lock.tryLock()) throw IOException("נתוני התחבורה בשימוש. נסו שוב בסיום הפעולה.")
        return try { block() } finally { lock.unlock() }
    }

    // No symlink traversal, even in a damaged or partially removed generation.
    fun remove(file: File) {
        if (Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)) {
            val children = file.listFiles() ?: throw IOException("לא ניתן לקרוא את תיקיית התחבורה")
            children.forEach(::remove)
        }
        Files.deleteIfExists(file.toPath())
    }

    data class Usage(val current: Long = 0, val rollback: Long = 0, val old: Long = 0, val count: Int = 0)

    private val name = Regex("gen-[a-f0-9]{64}")

    private val staging = Regex("stage-[0-9]{13}")
    private val damaged = Regex("damaged-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")

    fun inspect(root: File, selected: List<String>, removeOld: Boolean = false): Usage {
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) return Usage()
        val retained = selected.map { File(root, "gen-$it") }
        if (retained.any { !Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }) return Usage()
        val old = root.listFiles().orEmpty().filter {
            val unused = retained.isNotEmpty() && it !in retained && (name.matches(it.name) || damaged.matches(it.name))
            (unused || staging.matches(it.name)) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS)
        }
        if (removeOld) {
            old.forEach(::remove)
            return Usage()
        }
        // Attribute bytes shared through hard links to the first retained copy.
        val seen = HashSet<Any>()
        fun bytes(file: File): Long {
            val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            if (attrs.isDirectory) return file.listFiles().orEmpty().sumOf(::bytes)
            val key = attrs.fileKey()
            return if (attrs.isRegularFile && (key == null || seen.add(key))) attrs.size() else 0L
        }
        return Usage(retained.firstOrNull()?.let(::bytes) ?: 0L, retained.getOrNull(1)?.let(::bytes) ?: 0L,
            old.sumOf(::bytes), old.size)
    }
}
