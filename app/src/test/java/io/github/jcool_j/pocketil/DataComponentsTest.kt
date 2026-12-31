package io.github.jcool_j.pocketil

import io.github.jcool_j.pocketil.data.DataComponents
import io.github.jcool_j.pocketil.data.DataDownloader
import io.github.jcool_j.pocketil.data.PackSwapper
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataComponentsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(out: File, name: String) {
        ZipOutputStream(out.outputStream()).use {
            it.putNextEntry(ZipEntry(name))
            it.write("graph".toByteArray())
            it.closeEntry()
        }
    }

    @Test fun upgradesLegacySetReusesUnchangedAssetsAndRollsBackVersions() = runBlocking {
        val root = tmp.newFolder("device")
        val remote = tmp.newFolder("release")
        val db = File(remote, PackSwapper.DB).apply { writeText("db1") }
        val map = File(remote, PackSwapper.MAP).apply { writeText("map") }
        map.copyTo(File(root, map.name))
        File(root, PackSwapper.VERSION).writeText("legacy")
        zip(File(remote, DataComponents.ROUTE_ZIP), "properties")
        val requests = mutableListOf<String>()
        suspend fun prepare(tag: String, broken: Boolean = false): File {
            val stage = tmp.newFolder(tag)
            val release = DataDownloader.DataVersion(tag, DataComponents.names.associateWith { it },
                hashes = DataComponents.names.associateWith { DataComponents.sha(File(remote, it)) })
            requests.clear()
            DataComponents.stage(root, stage, release) { name, dest ->
                requests.add(name)
                if (broken) dest.writeText("bad") else File(remote, name).copyTo(dest)
                true
            }
            return stage
        }
        assertTrue(PackSwapper.install(root, prepare("initial"), "one"))
        assertEquals(listOf(db.name, DataComponents.ROUTE_ZIP), requests)
        val versions = File(root, PackSwapper.COMPONENTS).readText()
        db.writeText("db2")
        try { prepare("bad", true); fail() } catch (_: IOException) { }
        assertEquals("db1", File(root, db.name).readText())
        val update = prepare("update")
        assertEquals(listOf(db.name), requests)
        assertFalse(PackSwapper.install(root, update, "two") { from, to ->
            if (from.parentFile == update && from.name == PackSwapper.COMPONENTS) throw IOException("interrupted")
            check(from.renameTo(to))
        })
        assertEquals(versions, File(root, PackSwapper.COMPONENTS).readText())
        assertEquals("one", File(root, PackSwapper.VERSION).readText())
        assertEquals("db1", File(root, db.name).readText())
        assertTrue(PackSwapper.install(root, prepare("retry"), "two"))
        assertEquals(listOf(db.name), requests)
        assertTrue(PackSwapper.install(root, prepare("identical"), "three"))
        assertTrue(requests.isEmpty())
        File(root, "israel_routing/properties").writeText("bad")
        assertTrue(PackSwapper.install(root, prepare("repair"), "four"))
        assertEquals(listOf(DataComponents.ROUTE_ZIP), requests)
        val fav = File(root, "favorites").apply { writeText("private") }
        assertFalse(PackSwapper.remove(root) { from, to ->
            if (from.name == PackSwapper.MAP) throw IOException("interrupted")
            check(from.renameTo(to))
        })
        assertEquals("db2", File(root, db.name).readText())
        assertTrue(PackSwapper.remove(root))
        assertFalse(File(root, PackSwapper.VERSION).exists())
        assertFalse(File(root, PackSwapper.COMPONENTS).exists())
        assertEquals("private", fav.readText())
    }

    @Test fun rejectsSiblingTraversalAndInjectedMetadata() {
        val stage = tmp.newFolder("data_pack_tmp")
        val sibling = tmp.newFolder("data_pack_tmp2")
        val archive = tmp.newFile("input.zip")
        for (entry in listOf("../data_pack_tmp2/file", "israel_routing/../../data_pack_tmp2/file",
            "data_components.txt", "data_version.txt", "/absolute")) {
            zip(archive, entry)
            assertThrows(IOException::class.java) { DataComponents.extract(archive, stage) }
            assertTrue(sibling.list()!!.isEmpty())
        }
    }
}
