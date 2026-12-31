package io.github.jcool_j.pocketil

import io.github.jcool_j.pocketil.data.PackSpace
import io.github.jcool_j.pocketil.data.PackSwapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** P2 regression: the data-pack swap must never leave a partial or lost install. */
class PackSwapperTest {

    @get:Rule val tmp = TemporaryFolder()
    private lateinit var filesDir: File
    private lateinit var staging: File

    @Before fun setUp() {
        filesDir = tmp.newFolder("files")
        staging = tmp.newFolder("staging")
    }

    private fun fakePack(dir: File, tag: String) {
        File(dir, PackSwapper.DB).writeText("db-$tag")
        File(dir, PackSwapper.MAP).writeText("map-$tag")
        File(dir, PackSwapper.ROUTING).mkdirs()
        File(dir, "${PackSwapper.ROUTING}/properties").writeText("routing-$tag")
    }

    private fun assertPack(dir: File, tag: String) {
        assertEquals("db-$tag", File(dir, PackSwapper.DB).readText())
        assertEquals("map-$tag", File(dir, PackSwapper.MAP).readText())
        assertEquals("routing-$tag", File(dir, "${PackSwapper.ROUTING}/properties").readText())
    }

    @Test fun damagedRecordNeverDiscardsLiveOrSavedFiles() {
        fakePack(filesDir, "live")
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdir() }
        fakePack(backup, "saved")
        val marker = File(filesDir, PackSwapper.MARKER)
        for (invalid in listOf("invalid", "originals:unknown", "originals:", "originals:${PackSwapper.DB}",
                "originals:${PackSwapper.DB},${PackSwapper.DB}", "x".repeat(1025))) {
            marker.writeText(invalid)
            assertFalse(PackSwapper.recover(filesDir))
            assertPack(filesDir, "live")
            assertPack(backup, "saved")
            assertTrue(marker.exists())
        }
    }

    @Test fun `clean swap replaces old pack and cleans up`() {
        fakePack(filesDir, "old")
        fakePack(staging, "new")
        assertTrue(PackSwapper.swapIn(filesDir, staging))
        assertPack(filesDir, "new")
        assertFalse(File(filesDir, PackSwapper.BACKUP).exists())
        assertFalse(File(filesDir, PackSwapper.MARKER).exists())
        assertFalse(File(filesDir, PackSwapper.STAGING).exists())
    }

    @Test fun `fresh install swaps in with no old data`() {
        fakePack(staging, "new")
        assertTrue(PackSwapper.swapIn(filesDir, staging))
        assertPack(filesDir, "new")
    }

    @Test fun `out of space keeps old data fully intact`() {
        fakePack(filesDir, "old")
        fakePack(staging, "new")
        assertFalse(PackSwapper.swapIn(filesDir, staging) { 0L })
        assertPack(filesDir, "old")
        assertFalse(File(filesDir, PackSwapper.MARKER).exists())
    }

    @Test fun `crash mid-move restores the old pack on next start`() {
        // Simulate: phase backup_done, db+map moved in, routing not yet; crash.
        fakePack(filesDir, "old")
        fakePack(staging, "new")
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdirs() }
        File(filesDir, PackSwapper.MARKER).writeText("backup_done")
        File(filesDir, PackSwapper.DB).renameTo(File(backup, PackSwapper.DB))
        File(filesDir, PackSwapper.MAP).renameTo(File(backup, PackSwapper.MAP))
        File(filesDir, PackSwapper.ROUTING).renameTo(File(backup, PackSwapper.ROUTING))
        File(staging, PackSwapper.DB).renameTo(File(filesDir, PackSwapper.DB))
        File(staging, PackSwapper.MAP).renameTo(File(filesDir, PackSwapper.MAP))
        // crash here: new db+map, no routing
        PackSwapper.recover(filesDir)
        assertPack(filesDir, "old")
        assertFalse(File(filesDir, PackSwapper.BACKUP).exists())
        assertFalse(File(filesDir, PackSwapper.MARKER).exists())
    }

    @Test fun `crash during backup restores the old pack on next start`() {
        // Simulate: phase "backup", only the db parked; crash.
        fakePack(filesDir, "old")
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdirs() }
        File(filesDir, PackSwapper.MARKER).writeText("backup")
        File(filesDir, PackSwapper.DB).renameTo(File(backup, PackSwapper.DB))
        PackSwapper.recover(filesDir)
        assertPack(filesDir, "old")
    }

    @Test fun `marker without backup means the swap had finished`() {
        fakePack(filesDir, "new")
        File(filesDir, PackSwapper.MARKER).writeText("backup_done")
        PackSwapper.recover(filesDir)
        assertPack(filesDir, "new")
        assertFalse(File(filesDir, PackSwapper.MARKER).exists())
    }

    @Test fun `crash mid-move on fresh install leaves no partial pack`() {
        fakePack(staging, "new")
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdirs() }
        File(filesDir, PackSwapper.MARKER).writeText("backup_done")
        File(staging, PackSwapper.DB).renameTo(File(filesDir, PackSwapper.DB))
        // crash: only the new db in place, nothing backed up (fresh install)
        PackSwapper.recover(filesDir)
        assertFalse(File(filesDir, PackSwapper.DB).exists())
        assertFalse(File(filesDir, PackSwapper.MAP).exists())
    }

    private val members = listOf(PackSwapper.DB, PackSwapper.MAP, PackSwapper.ROUTING, PackSwapper.VERSION)

    @Test fun everyInterruptedMoveRestoresOriginalPackIncludingVersion() {
        for (moves in 0..8) {
            val root = tmp.newFolder("cut-$moves")
            fakePack(root, "old")
            File(root, PackSwapper.VERSION).writeText("old")
            val backup = File(root, PackSwapper.BACKUP).apply { mkdir() }
            File(root, PackSwapper.MARKER).writeText("originals:" + members.joinToString(","))
            members.take(moves).forEach { assertTrue(File(root, it).renameTo(File(backup, it))) }
            fakePack(staging, "new")
            File(staging, PackSwapper.VERSION).writeText("new")
            members.take((moves - 4).coerceAtLeast(0)).forEach {
                assertTrue(File(staging, it).renameTo(File(root, it)))
            }
            repeat(2) {
                assertTrue(PackSwapper.recover(root))
                assertPack(root, "old")
                assertEquals("old", File(root, PackSwapper.VERSION).readText())
            }
        }
    }

    @Test fun interruptedBackupCleanupPreservesCommittedPackAndVersion() {
        for (deleted in 0..4) {
            val root = tmp.newFolder("cleanup-$deleted")
            fakePack(root, "new")
            File(root, PackSwapper.VERSION).writeText("new")
            val backup = File(root, PackSwapper.BACKUP).apply { mkdir() }
            fakePack(backup, "old")
            File(backup, PackSwapper.VERSION).writeText("old")
            members.take(deleted).forEach { File(backup, it).deleteRecursively() }
            repeat(2) {
                assertTrue(PackSwapper.recover(root))
                assertPack(root, "new")
                assertEquals("new", File(root, PackSwapper.VERSION).readText())
            }
        }
    }

    @Test fun partialLegacyCleanupKeepsCompleteNewSet() {
        fakePack(filesDir, "new")
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdir() }
        fakePack(backup, "old")
        File(backup, PackSwapper.DB).delete()
        File(filesDir, PackSwapper.MARKER).writeText("backup_done")
        repeat(2) {
            assertTrue(PackSwapper.recover(filesDir))
            assertPack(filesDir, "new")
        }
    }

    @Test fun interruptedRollbackLeavesAlreadyRestoredMembersAlone() {
        val backup = File(filesDir, PackSwapper.BACKUP).apply { mkdir() }
        fakePack(backup, "old")
        File(filesDir, PackSwapper.MARKER).writeText("originals:" + members.joinToString(","))
        assertTrue(File(backup, PackSwapper.DB).renameTo(File(filesDir, PackSwapper.DB)))
        // Missing original means recovery cannot finish. Never forget the transaction.
        assertFalse(PackSwapper.recover(filesDir))
        assertTrue(File(filesDir, PackSwapper.MARKER).exists())
        File(backup, PackSwapper.VERSION).writeText("old")
        assertTrue(PackSwapper.recover(filesDir))
        assertPack(filesDir, "old")
    }

    @Test fun firstInstallationRollbackRemovesEveryPartialSet() {
        for (moved in 0..4) {
            val root = tmp.newFolder("fresh-$moved")
            File(root, PackSwapper.BACKUP).mkdir()
            File(root, PackSwapper.MARKER).writeText("originals:")
            fakePack(staging, "new")
            File(staging, PackSwapper.VERSION).writeText("new")
            members.take(moved).forEach { assertTrue(File(staging, it).renameTo(File(root, it))) }
            repeat(2) {
                assertTrue(PackSwapper.recover(root))
                assertTrue(members.none { File(root, it).exists() })
            }
        }
    }

    @Test fun stagedBytesAreNotChargedTwiceAndStorageFailurePreservesOldSet() {
        val reserve = 32L * 1024 * 1024
        fakePack(filesDir, "old")
        fakePack(staging, "new")
        val error = runCatching { PackSwapper.install(filesDir, staging, "new", { reserve - 1 }) }.exceptionOrNull()
        assertTrue(error is PackSpace.Full)
        assertPack(filesDir, "old")
        staging.mkdirs()
        fakePack(staging, "new")
        assertTrue(PackSwapper.install(filesDir, staging, "new", { reserve }))
        assertPack(filesDir, "new")
        assertEquals("new", File(filesDir, PackSwapper.VERSION).readText())
        staging.mkdirs()
        fakePack(staging, "manual")
        assertTrue(PackSwapper.install(filesDir, staging, null))
        assertFalse(File(filesDir, PackSwapper.VERSION).exists())
        assertTrue(PackSpace.isFull(java.io.IOException("copy", java.io.IOException("ENOSPC"))))
        assertFalse(PackSpace.isFull(java.io.IOException("truncated zip")))
        assertTrue(runCatching { PackSpace.requireRoom(reserve + 10, 11) }.exceptionOrNull() is PackSpace.Full)
    }

    @Test fun failedInstallAndFailedRestorePreserveOnlyBackupForNextAttempt() {
        fakePack(filesDir, "old")
        fakePack(staging, "new")
        File(filesDir, PackSwapper.VERSION).writeText("old")
        val result = PackSwapper.install(filesDir, staging, "new") { from, to ->
            if (from.parentFile == staging && from.name == PackSwapper.MAP ||
                from.parentFile.name == PackSwapper.BACKUP && from.name == PackSwapper.DB) {
                throw java.io.IOException("rename failed")
            }
            java.nio.file.Files.move(from.toPath(), to.toPath())
        }
        assertFalse(result)
        assertTrue(File(filesDir, PackSwapper.MARKER).isFile)
        assertPack(File(filesDir, PackSwapper.BACKUP), "old")
        repeat(2) {
            assertTrue(PackSwapper.recover(filesDir))
            assertPack(filesDir, "old")
            assertEquals("old", File(filesDir, PackSwapper.VERSION).readText())
        }
    }
}
