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

    /** The supplied staging directory must be app-private and on this same
     * filesystem. Validate every required file before the switch; never point
     * at a partial directory. A failed pointer write retains the old pointer. */
    @Synchronized
    fun publish(token: String, staging: File, verify: (File) -> Unit): File {
        val target = generation(token)
        require(root.isDirectory && staging.canonicalFile.parentFile == root.canonicalFile && staging.isDirectory && staging.canonicalFile == staging.absoluteFile)
        require(staging.name.startsWith("stage-") && !target.exists())
        verify(staging)
        require(staging.renameTo(target)) { "Failed to move verified transit generation" }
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
        return target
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
