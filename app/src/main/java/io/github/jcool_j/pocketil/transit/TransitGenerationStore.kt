package io.github.jcool_j.pocketil.transit

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/** App-private store. All production mutations hold the process-wide
 * TransitFiles write lock. The shorter pointer lock also protects UI reads. */
internal class TransitGenerationStore(private val root: File) {
    private val active = AtomicFile(File(root, "active"))

    /** A real directory, not a link to one. Android's filesDir sits behind a
     * symlinked ancestor, so only the entry itself may be checked. */
    private fun isPlainDirectory(directory: File): Boolean =
        directory.isDirectory && !Files.isSymbolicLink(directory.toPath())

    // Both trusted digests live in one atomic record. Read legacy one-line
    // records too. Neither digest is taken from a generation directory.
    private companion object { val pointerLock = Any() }

    // A first-ever import can die before there is a pointer. Permit cleanup
    // of incomplete staging only, never of unreferenced published packages.
    private fun firstImportInterrupted() = isPlainDirectory(root) &&
        root.listFiles()?.none { it.name.startsWith("active") || it.name.startsWith("gen-") } == true

    fun storage() = TransitFiles.reading {
        val keep = selected()
        if (keep.isEmpty() && !firstImportInterrupted()) TransitFiles.Usage()
        else TransitFiles.inspect(root, keep)
    }

    fun cleanup() = TransitFiles.changing {
        val keep = selected()
        // Do not destroy alternatives if the selection or retained files broke.
        if (keep.isEmpty() && !firstImportInterrupted()) throw java.io.IOException("אין חבילה פעילה תקינה")
        keep.forEach { TransitPackManifest.verify(generation(it), it) }
        TransitFiles.inspect(root, keep, removeOld = true)
        Unit
    }

    private fun selected(): List<String> = synchronized(pointerLock) { readSelection() }

    private fun readSelection(): List<String> = try {
        active.openRead().buffered().use { input ->
            val buffer = ByteArray(130)
            val count = input.readNBytesCompat(buffer)
            if (count != 64 && count != 129) emptyList()
            else String(buffer, 0, count, Charsets.US_ASCII).split('\n')
                .takeIf { tokens -> tokens.all(::validToken) } ?: emptyList()
        }
    } catch (_: java.io.FileNotFoundException) {
        emptyList()
    }

    @Synchronized
    fun activeDigest(): String? = selected().firstOrNull()

    @Synchronized
    fun previousDigest(): String? = selected().getOrNull(1)?.takeIf { isPlainDirectory(generation(it)) }

    @Synchronized
    fun activeDirectory(): File? = activeDigest()?.let { generation(it).takeIf(::isPlainDirectory) }

    /** No local manifest is trusted to choose its own generation digest. */
    @Synchronized
    fun installPack(expectedDigest: String, staging: File, checkActive: () -> Unit = {}): File =
        publish(expectedDigest, staging) { TransitPackManifest.verify(it, expectedDigest, checkActive) }

    /** Reverify a retained, trusted generation before atomically selecting it.
     * An invalid or interrupted validation never displaces the current pack. */
    @Synchronized
    fun rollbackPack(expectedDigest: String, checkActive: () -> Unit = {}): File {
        val target = generation(expectedDigest)
        check(!Files.isSymbolicLink(target.toPath())) { "Invalid rollback generation location: $target" }
        TransitPackManifest.verify(target, expectedDigest, checkActive)
        select(expectedDigest, target)
        return target
    }

    /** The active generation's manifest, without hashing its files. */
    @Synchronized
    fun describeActivePack(expectedDigest: String): TransitPackManifest? {
        val target = activeDirectory() ?: return null
        if (target.name != generation(expectedDigest).name) return null
        return TransitPackManifest.describe(target, expectedDigest)
    }

    @Synchronized
    fun verifiedActivePack(expectedDigest: String, checkActive: () -> Unit = {}): TransitPackManifest.Verified? {
        val target = activeDirectory() ?: return null
        require(target.name == generation(expectedDigest).name) { "Active transit generation is not the expected generation" }
        return TransitPackManifest.verify(target, expectedDigest, checkActive)
    }

    /** The supplied staging directory must be app-private and on this same
     * filesystem. Validate every required file before the switch; never point
     * at a partial directory. A failed pointer write retains the old pointer. */
    @Synchronized
    fun publish(token: String, staging: File, verify: (File) -> Unit): File {
        val target = generation(token)
        require(root.isDirectory) { "transit store root is missing: $root" }
        require(staging.isDirectory) { "staging directory is missing: $staging" }
        require(staging.canonicalFile.parentFile == root.canonicalFile) {
            "staging $staging is not inside the transit store $root"
        }
        // Android hands out filesDir as /data/user/0/<pkg> while its canonical
        // path is /data/data/<pkg>, so canonical and absolute differ for every
        // legitimate staging directory. What must never happen is a link.
        require(!Files.isSymbolicLink(staging.toPath())) {
            "staging path is a symbolic link: $staging -> ${staging.canonicalPath}"
        }
        require(staging.name.startsWith("stage-")) { "unexpected staging name: ${staging.name}" }
        verify(staging)
        require(!Files.isSymbolicLink(target.toPath())) { "Invalid generation location" }
        if (target.exists()) {
            require(isPlainDirectory(target))
            // Importing a pack this device already has is not an error: the same
            // file can be imported twice. Keep the verified copy that is already in
            // place, drop the duplicate the import just unpacked, and select it.
            try {
                verify(target)
            } catch (_: IllegalArgumentException) {
                // Only a verified replacement with the same manifest can repair
                // a damaged generation. Preserve damaged bytes until the user
                // requests cleanup. Cancellation and I/O failures propagate.
                val damaged = File(root, "damaged-" + java.util.UUID.randomUUID())
                Files.move(target.toPath(), damaged.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                try {
                    Files.move(staging.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } catch (failure: Exception) {
                    try {
                        Files.move(damaged.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                    } catch (restore: Exception) { failure.addSuppressed(restore) }
                    throw failure
                }
                select(token, target)
                return target
            }
            staging.deleteRecursively()
            select(token, target)
            return target
        }
        require(staging.renameTo(target)) { "Failed to move verified transit generation" }
        select(token, target)
        return target
    }

    private fun select(token: String, target: File) = synchronized(pointerLock) {
        var output: FileOutputStream? = null
        try {
            val old = selected()
            val previous = if (old.firstOrNull() == token) old.getOrNull(1) else old.firstOrNull()
            val record = listOfNotNull(token, previous).joinToString("\n")
            output = active.startWrite()
            output.write(record.toByteArray(Charsets.US_ASCII))
            output.fd.sync()
            active.finishWrite(output)
            output = null
            check(activeDirectory()?.canonicalFile == target.canonicalFile) { "Transit generation switch not confirmed" }
        } finally {
            output?.let(active::failWrite)
        }
    }

    private fun generation(token: String): File {
        require(validToken(token)) { "Invalid transit generation identifier" }
        return File(root, "gen-$token")
    }

    private fun validToken(token: String) = token.matches(Regex("[a-f0-9]{64}"))

    private fun java.io.InputStream.readNBytesCompat(buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val read = read(buffer, offset, buffer.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset
    }
}
