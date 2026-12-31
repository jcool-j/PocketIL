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
        fun current() = DataDownloader.DataVersion("one", DataComponents.names.associateWith { it },
            hashes = DataComponents.names.associateWith { DataComponents.sha(File(remote, it)) })
        assertEquals(emptyList<String>(), DataComponents.pending(root, current()))
        db.writeText("db2")
        assertEquals(listOf(db.name), DataComponents.pending(root, current()))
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

    /** Optional published map archives. The test operates only on temporary
     * copies and refuses any download that lacks a matching SHA-256. */
    @Test fun existingPublishedMapMigratesOnceThenReusesAllComponents() = runBlocking {
        val source = System.getenv("POCKETIL_MAP_FIXTURE")?.let(::File)
        org.junit.Assume.assumeNotNull(source)
        val hashes = File(source, "hashes").readLines().associate {
            it.substringAfter("  ") to it.substringBefore("  ")
        }
        val archive = File(source, "israel_data_pack.zip")
        check(DataComponents.sha(archive) == hashes[archive.name])
        val root = tmp.newFolder("legacy")
        DataComponents.extract(archive, root)
        val release = DataDownloader.DataVersion("published", DataComponents.names.associateWith { it },
            hashes = hashes)
        val requests = mutableListOf<String>()
        repeat(2) { attempt ->
            val stage = tmp.newFolder("new-$attempt")
            DataComponents.stage(root, stage, release) { name, output ->
                requests.add(name)
                File(source, name).copyTo(output)
                true
            }
            assertTrue(DataComponents.validMap(File(stage, PackSwapper.MAP)))
            assertTrue(DataComponents.validCarGraph(File(stage, PackSwapper.ROUTING)))
            assertTrue(PackSwapper.install(root, stage, release.tag))
            assertEquals(emptyList<String>(), DataComponents.pending(root, release))
            assertEquals(listOf(DataComponents.ROUTE_ZIP), requests)
        }
    }

    @Test fun validateCarAndMapFilesBeforeReplacement() {
        val root = tmp.newFolder("small")
        fun resource(name: String) = File(root, name).apply {
            checkNotNull(DataComponentsTest::class.java.getResourceAsStream("/$name")).use { input ->
                outputStream().use { input.copyTo(it) }
            }
        }
        val map = resource("district.pmtiles")
        assertTrue(DataComponents.validMap(map))
        java.io.RandomAccessFile(map, "rw").use { it.setLength(127) }
        assertFalse(DataComponents.validMap(map))
        val graph = tmp.newFolder("car")
        DataComponents.extract(resource("tiny_routing_graph.zip"), graph, true)
        assertTrue(DataComponents.validCarGraph(graph))
        File(graph, "nodes").appendText("x")
        assertFalse(DataComponents.validCarGraph(graph))
        assertTrue(File(graph, "edges").delete())
        assertFalse(DataComponents.validCarGraph(graph))
    }

    @Test fun corruptZipWithIntactEntrySizeIsRejected() {
        val archive = tmp.newFile("bad.zip")
        zip(archive, PackSwapper.DB)
        val bytes = archive.readBytes()
        val header = (0..bytes.size - 4).first { bytes[it] == 80.toByte() && bytes[it+1] == 75.toByte() &&
            bytes[it+2] == 1.toByte() && bytes[it+3] == 2.toByte() }
        bytes[header+16] = (bytes[header+16].toInt() xor 1).toByte()
        archive.writeBytes(bytes)
        assertThrows(IOException::class.java) { DataComponents.extract(archive, tmp.newFolder("extract")) }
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
