package io.github.jcool_j.pocketil.transit

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream

/** App-private store only. All operations are serialized by the caller's
 * single repository instance; no component outside it may change the root.
 * Installation gives old readers stable generation directories. Retention is
 * deliberately external until a caller tracks active-reader lifetimes. */
internal class TransitGenerationStore(private val root: File) {
    private val active = AtomicFile(File(root, "active"))

    @Synchronized
    fun activeDirectory(): File? {
        val token = try {
            active.openRead().buffered().use { input ->
                val buffer = ByteArray(65)
                val count = input.readNBytesCompat(buffer)
                if (count != 64) return null
                buffer.copyOf(64).toString(Charsets.US_ASCII)
            }
        } catch (_: java.io.FileNotFoundException) {
            return null
        }
        if (!validToken(token)) return null
        return generation(token).takeIf { it.isDirectory && it.canonicalFile == it.absoluteFile }
    }

    /** No local manifest is trusted to choose its own generation digest. */
    @Synchronized
    fun installPack(expectedDigest: String, staging: File, checkActive: () -> Unit = {}): File =
        publish(expectedDigest, staging) { TransitPackManifest.verify(it, expectedDigest, checkActive) }

    /** Reverify a retained, trusted generation before atomically selecting it.
     * An invalid or interrupted validation never displaces the current pack. */
    @Synchronized
    fun rollbackPack(expectedDigest: String, checkActive: () -> Unit = {}): File {
        val target = generation(expectedDigest)
        check(target.canonicalFile == target.absoluteFile) { "Invalid rollback generation location" }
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
        require(staging.canonicalFile == staging.absoluteFile) {
            "staging path is not canonical: absolute=$staging canonical=${staging.canonicalFile}"
        }
        require(staging.name.startsWith("stage-")) { "unexpected staging name: ${staging.name}" }
        require(!target.exists()) { "a generation for this digest already exists: $target" }
        verify(staging)
        require(staging.renameTo(target)) { "Failed to move verified transit generation" }
        select(token, target)
        return target
    }

    private fun select(token: String, target: File) {
        var output: FileOutputStream? = null
        try {
            output = active.startWrite()
            output.write(token.toByteArray(Charsets.US_ASCII))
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
