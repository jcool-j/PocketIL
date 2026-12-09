package io.github.jcool_j.pocketil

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
}
