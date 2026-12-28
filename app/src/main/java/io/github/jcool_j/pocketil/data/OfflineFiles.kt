package io.github.jcool_j.pocketil.data

import java.io.File

/** A settings snapshot of local files, independent of update availability.
 * Opening a page must never start recovery, replacement or a download. */
data class OfflineFiles(
    val directoryBytes: Long? = null,
    val mapBytes: Long? = null,
    val routingPresent: Boolean = false,
    val version: String? = null,
) {
    val count: Int get() = listOf(directoryBytes != null, mapBytes != null, routingPresent).count { it }

    companion object {
        internal fun read(root: File, version: String?): OfflineFiles {
            fun bytes(name: String) = File(root, name).takeIf { it.isFile }?.length()?.takeIf { it > 0 }
            return OfflineFiles(bytes("israel_directory.db"), bytes("israel_map.pmtiles"),
                File(root, "israel_routing/properties").isFile, version?.trim()?.ifEmpty { null })
        }
    }
}
