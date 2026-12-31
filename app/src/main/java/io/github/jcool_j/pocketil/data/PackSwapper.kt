package io.github.jcool_j.pocketil.data

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/** A durable list of the original members makes rollback repeatable, even if
 * the process stops after only some of the originals have been restored.
 * Removing the marker commits the install. Only then may cleanup start. */
internal object PackSwapper {
    const val DB = "israel_directory.db"
    const val MAP = "israel_map.pmtiles"
    const val ROUTING = "israel_routing"
    const val COMPONENTS = "data_components.txt"
    const val VERSION = "data_version.txt"
    const val STAGING = "data_pack_tmp"
    const val BACKUP = "data_pack_backup"
    const val MARKER = "data_pack_swap.inprogress"
    private val required = listOf(DB, MAP, ROUTING)
    private val members = required + listOf(VERSION, COMPONENTS)

    private fun complete(root: File) = File(root, DB).isFile && File(root, MAP).isFile &&
        File(root, "$ROUTING/properties").isFile

    private fun record(root: File, originals: List<String>) {
        val pending = File(root, "$MARKER.tmp")
        pending.outputStream().use {
            it.write(("originals:" + originals.joinToString(",")).toByteArray())
            it.fd.sync()
        }
        Files.move(pending.toPath(), File(root, MARKER).toPath(), ATOMIC_MOVE)
    }

    fun swapIn(filesDir: File, staging: File, usableSpace: () -> Long = { filesDir.usableSpace }): Boolean =
        try {
            install(filesDir, staging, null, usableSpace)
        } catch (_: IOException) { false }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
    }

    @Synchronized
    fun install(root: File, staging: File, version: String?,
                usableSpace: () -> Long = { root.usableSpace },
                rename: (File, File) -> Unit = ::move): Boolean {
        val marker = File(root, MARKER)
        val backup = File(root, BACKUP)
        try {
            if (!repair(root) || !complete(staging)) return false
            // All payload bytes are already allocated on this filesystem.
            PackSpace.requireRoom(usableSpace(), 0)
            if (version != null) File(staging, VERSION).writeText(version)
            if (!backup.mkdir()) return false
            val originals = members.filter { File(root, it).exists() }
            record(root, originals)
            for (name in originals) {
                rename(File(root, name), File(backup, name))
            }
            for (name in members) {
                if (name == VERSION && version == null) continue
                if (name == COMPONENTS && !File(staging, name).isFile) continue
                rename(File(staging, name), File(root, name))
            }
            if (!complete(root) || !marker.delete()) throw IOException("Cannot commit offline pack")
            // The new set is authoritative even if cleanup fails or is interrupted.
            runCatching { backup.deleteRecursively() }
            return true
        } catch (e: Exception) {
            runCatching { repair(root, rename) }
            if (PackSpace.isFull(e)) throw PackSpace.Full()
            return false
        } finally {
            staging.deleteRecursively()
        }
    }

    /** A confirmed removal has the same rollback boundary as an install. */
    @Synchronized
    fun remove(root: File, rename: (File, File) -> Unit = ::move): Boolean {
        val backup = File(root, BACKUP)
        return try {
            if (!repair(root) || !backup.mkdir()) return false
            val originals = members.filter { File(root, it).exists() }
            record(root, originals)
            for (name in originals) rename(File(root, name), File(backup, name))
            if (!File(root, MARKER).delete()) throw IOException("Cannot commit removal")
            backup.deleteRecursively()
            true
        } catch (_: Exception) {
            runCatching { repair(root) }
            false
        }
    }

    @Synchronized
    fun recover(filesDir: File): Boolean = try {
        File(filesDir, STAGING).deleteRecursively()
        repair(filesDir)
    } catch (_: Exception) { false }

    private fun repair(root: File, rename: (File, File) -> Unit = ::move): Boolean {
        val marker = File(root, MARKER)
        val backup = File(root, BACKUP)
        if (Files.isSymbolicLink(marker.toPath()) || Files.isSymbolicLink(backup.toPath())) return false
        if (!marker.exists()) return backup.deleteRecursively()
        if (!marker.isFile || marker.length() !in 1L..1024L) return false
        val phase = marker.readText().trim()
        if (!phase.startsWith("originals:")) {
            if (phase != "backup" && phase != "backup_done") return false
            // Legacy cleanup removed the backup before removing its marker.
            // A complete live set plus partially deleted backup must survive.
            if (!backup.exists() || (phase == "backup_done" && complete(root) && !complete(backup))) {
                if (phase == "backup_done" && !File(root, VERSION).deleteRecursively()) return false
                return marker.delete() && backup.deleteRecursively()
            }
            // Migrate before moving anything, so another interruption is safe.
            record(root, members.filter { name ->
                File(backup, name).exists() ||
                    ((phase != "backup_done" || name == VERSION) && File(root, name).exists())
            })
        }
        val names = marker.readText().trim().removePrefix("originals:")
        val original = if (names.isEmpty()) emptyList() else names.split(",")
        // A damaged record cannot safely authorize removal of a live member.
        if (original.any { it !in members } || original.distinct().size != original.size) return false
        if (!backup.isDirectory || backup.listFiles()?.all {
                it.name in original && !Files.isSymbolicLink(it.toPath())
            } != true) return false
        if (original.any { !File(root, it).exists() && !File(backup, it).exists() }) return false
        for (name in members) {
            val saved = File(backup, name)
            val live = File(root, name)
            if (saved.exists()) {
                if (!live.deleteRecursively()) return false
                rename(saved, live)
            } else if (name !in original) {
                if (!live.deleteRecursively()) return false
            } else if (!live.exists()) return false
        }
        return marker.delete() && backup.deleteRecursively()
    }
}
