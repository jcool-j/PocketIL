package io.github.jcool_j.pocketil.data

import java.io.File

/**
 * Atomic-ish replacement of the offline data pack (P2): the validated new
 * files in a staging dir are swapped for the old ones WITHOUT a window in
 * which the device holds no usable data, and an interrupted swap is repaired
 * on the next app start.
 *
 * Protocol (all renames stay inside one filesystem, so each is atomic):
 *   1. [swapIn]: free-space check -> marker file -> old files moved to
 *      backup/ -> new files moved in -> verify -> delete backup + marker.
 *   2. Any failure after the marker: [rollback] restores the old set.
 *   3. [recover] runs at startup: a leftover marker means a swap was cut
 *      mid-way; with a backup present the old (consistent) set is restored,
 *      otherwise the new set was fully in place and only cleanup is owed.
 *
 * The data pack is versioned as ONE unit: a half-new set is never accepted.
 */
internal object PackSwapper {

    const val DB = "israel_directory.db"
    const val MAP = "israel_map.pmtiles"
    const val ROUTING = "israel_routing"
    const val STAGING = "data_pack_tmp"
    const val BACKUP = "data_pack_backup"
    const val MARKER = "data_pack_swap.inprogress"

    /** Spare headroom required on top of the incoming pack size. */
    private const val HEADROOM_BYTES = 32L * 1024 * 1024

    private val members = listOf(DB, MAP, ROUTING)

    /**
     * Moves the (already extracted and validated) contents of [staging] into
     * [filesDir]. Returns false - with the previous data fully intact - when
     * anything fails. [usableSpace] is injectable for tests.
     */
    fun swapIn(filesDir: File, staging: File, usableSpace: () -> Long = { filesDir.usableSpace }): Boolean {
        val marker = File(filesDir, MARKER)
        val backup = File(filesDir, BACKUP)
        return try {
            val needed = members.sumOf { m ->
                val f = File(staging, m)
                if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                else f.length()
            }
            if (usableSpace() < needed + HEADROOM_BYTES) return false

            // Prepare backup/ BEFORE writing the marker: recover() treats
            // a marker without a backup dir as "swap finished".
            backup.deleteRecursively()
            backup.mkdirs()
            marker.writeText("backup")
            for (m in members) {
                val old = File(filesDir, m)
                if (old.exists() && !old.renameTo(File(backup, m))) {
                    rollback(filesDir); return false
                }
            }
            // Phase 2: the old set (if any) is fully parked in backup/. From
            // here a rollback restores it, or - on a fresh install - removes
            // any half-moved new files so no partial pack is left behind.
            marker.writeText("backup_done")
            for (m in members) {
                if (!File(staging, m).renameTo(File(filesDir, m))) {
                    rollback(filesDir); return false
                }
            }
            val complete = members.all { m ->
                val f = File(filesDir, m)
                if (m == ROUTING) File(f, "properties").isFile else f.isFile
            }
            if (!complete) { rollback(filesDir); return false }
            backup.deleteRecursively()
            marker.delete()
            true
        } catch (_: Exception) {
            rollback(filesDir)
            false
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Startup repair after a crash mid-swap. Safe to call on every launch. */
    fun recover(filesDir: File) {
        try {
            val marker = File(filesDir, MARKER)
            val backup = File(filesDir, BACKUP)
            File(filesDir, STAGING).deleteRecursively()  // leftover staging is always droppable
            if (!marker.exists()) return
            if (backup.exists()) rollback(filesDir)  // half-new set: back to the old consistent one
            marker.delete()
        } catch (_: Exception) {}
    }

    /** Restore the backup set over whatever (partial) new set is in place.
     * Phase "backup_done" means every old file is parked in backup/, so a
     * member WITHOUT a backup copy is a fresh-install leftover to delete;
     * in the earlier "backup" phase such a member is still its intact old
     * file and must be kept. */
    private fun rollback(filesDir: File) {
        val backup = File(filesDir, BACKUP)
        val phase2 = try {
            File(filesDir, MARKER).readText().trim() == "backup_done"
        } catch (_: Exception) { false }
        try {
            for (m in members) {
                val b = File(backup, m)
                if (b.exists()) {
                    File(filesDir, m).deleteRecursively()
                    b.renameTo(File(filesDir, m))
                } else if (phase2) {
                    File(filesDir, m).deleteRecursively()
                }
            }
        } catch (_: Exception) {}
        backup.deleteRecursively()
        File(filesDir, MARKER).delete()
    }
}
