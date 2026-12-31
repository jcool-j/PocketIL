package io.github.jcool_j.pocketil.transit

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitPackManifestTest {
    @get:Rule val tmp = TemporaryFolder()

    private val files = listOf("fares.pifr", "geometry.bin", "timetable.sqlite", "foot/edges", "foot/edgekv_keys",
        "foot/edgekv_vals", "foot/geometry", "foot/location_index", "foot/nodes", "foot/nodes_ch_foot",
        "foot/properties", "foot/shortcuts_foot").sorted()

    private fun ByteArray.sha(): String = MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }

    private fun pack(root: File, name: String, generation: String): Pair<File, String> {
        val path = File(root, "stage-$name").apply { check(mkdir()); check(File(this,"foot").mkdir()) }
        files.forEach { File(path,it).writeText("synthetic $generation component $it\n") }
        val manifest = File(path, TransitPackManifest.MANIFEST)
        manifest.writeText(buildString {
            append("PocketIL-Transit-Pack 1\ntimetable-schema 3\ncoverage 2026-12-13 2026-12-17\nstops 2\n")
            for (file in files) {
                val bytes = File(path,file).readBytes()
                append("file $file ${bytes.size} ${bytes.sha()}\n")
            }
        })
        return path to manifest.readBytes().sha()
    }

    @Test fun authenticatesManifestAndEveryByteOfEachComponent() {
        val (path, digest) = pack(tmp.root,"valid","A")
        val m = TransitPackManifest.verify(path,digest)
        assertEquals(LocalDate.of(2026,12,13),m.manifest.first)
        assertEquals(LocalDate.of(2026,12,17),m.manifest.last)
        assertEquals(2,m.manifest.stopCount)
        val (other, _) = pack(tmp.root,"other","B")
        for (name in files) {
            val component = File(path,name)
            val good = component.readBytes()
            val switched = File(other,name).readBytes()
            assertEquals(good.size,switched.size)
            component.writeBytes(switched)
            val failure = assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(path,digest) }
            assertTrue(failure.message.orEmpty().contains("digest mismatch: $name"))
            component.writeBytes(good)
        }
        val (wrong, _) = pack(tmp.root,"rewritten","B")
        assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(wrong,digest) }
        assertNotNull(TransitPackManifest.verify(path,digest))
    }

    @Test fun rejectsMalformedMissingExtraAndSymlinkComponents() {
        val (path, digest) = pack(tmp.root,"valid","A")
        val manifest = File(path,TransitPackManifest.MANIFEST)
        val valid = manifest.readText()
        for (malformed in listOf(valid.replace("timetable-schema 3","timetable-schema 4"),
            valid.replace("foot/edges","../edges"), valid + valid.lineSequence().drop(4).first() + "\n",
            valid.replace("2026-12-17","2027-12-17"), valid.replace("stops 2","stops 0"),
            valid.replace("\n","\r\n"), valid.lineSequence().filterNot { it.startsWith("file geometry.bin ") }.joinToString("\n"))) {
            manifest.writeText(malformed)
            assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(path,manifest.readBytes().sha()) }
        }
        manifest.writeText(valid)
        val sidecar = File(path,"timetable.sqlite-wal").apply { writeText("extra") }
        assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(path,digest) }
        check(sidecar.delete())
        val geometry = File(path,"geometry.bin")
        val outside = File(tmp.root,"outside").apply { writeBytes(geometry.readBytes()) }
        check(geometry.delete())
        assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(path,digest) }
        Files.createSymbolicLink(geometry.toPath(),outside.toPath())
        assertThrows(IllegalArgumentException::class.java) { TransitPackManifest.verify(path,digest) }
    }

    @Test fun activatesAtomicallyAndOnlyRollsBackToAnIntactTrustedGeneration() {
        val root = tmp.newFolder("private-store")
        val store = TransitGenerationStore(root)
        val (a, idA) = pack(root,"first","A")
        val (b, idB) = pack(root,"second","B")
        assertNull(store.verifiedActivePack(idA))
        val dirA = store.installPack(idA,a)
        val held = checkNotNull(store.verifiedActivePack(idA))
        val geometry = File(b,"geometry.bin")
        val goodB = geometry.readBytes()
        geometry.writeBytes(held.geometry.readBytes())
        assertThrows(IllegalArgumentException::class.java) { store.installPack(idB,b) }
        assertEquals(dirA,store.activeDirectory())
        geometry.writeBytes(goodB)
        assertThrows(CancellationException::class.java) { store.installPack(idB,b) { throw CancellationException() } }
        assertEquals(dirA,store.activeDirectory())
        val dirB = store.installPack(idB,b)
        assertEquals(dirB,TransitGenerationStore(root).verifiedActivePack(idB)?.directory)
        assertThrows(IllegalArgumentException::class.java) { store.verifiedActivePack(idA) }
        assertTrue(held.geometry.readText().contains("synthetic A"))
        val prior = held.geometry.readBytes()
        held.geometry.writeBytes(goodB)
        assertThrows(IllegalArgumentException::class.java) { store.rollbackPack(idA) }
        assertEquals(dirB,store.activeDirectory())
        held.geometry.writeBytes(prior)
        assertThrows(CancellationException::class.java) { store.rollbackPack(idA) { throw CancellationException() } }
        assertEquals(dirB,store.activeDirectory())
        assertEquals(dirA,store.rollbackPack(idA))
        assertEquals(dirA,TransitGenerationStore(root).verifiedActivePack(idA)?.directory)
        assertTrue(File(dirB,"geometry.bin").readText().contains("synthetic B"))
    }

    @Test fun installerReopensReplacesAndRechecksRollbackWithoutASplitPin() {
        val filesDir = tmp.newFolder("files")
        val installer = TransitPackInstaller(filesDir)
        fun install(component: Pair<File, String>) {
            val bytes = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bytes).use { zip ->
                for (name in files + TransitPackManifest.MANIFEST) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    zip.write(File(component.first, name).readBytes())
                    zip.closeEntry()
                }
            }
            installer.importPack(bytes.toByteArray().inputStream(), {}, {})
        }
        val a = pack(tmp.root, "one", "A")
        val b = pack(tmp.root, "two", "B")
        install(a)
        assertFalse(installer.canRollback())
        install(b)
        install(b)
        val reopened = TransitPackInstaller(filesDir)
        assertTrue(reopened.canRollback())
        assertEquals(b.second, reopened.pin())
        val old = File(filesDir, "transit-store/gen-${a.second}/geometry.bin")
        val data = old.readBytes()
        old.writeText("broken")
        assertThrows(IllegalArgumentException::class.java) { reopened.rollback() }
        assertEquals(b.second, reopened.pin())
        old.writeBytes(data)
        reopened.rollback()
        assertEquals(a.second, installer.pin())
        assertTrue(installer.status().installed)
        installer.rollback()
        assertEquals(b.second, installer.pin())
    }

    @Test fun cleanupRechecksRetainedGenerationsAndWillNotRaceReadersOrFollowLinks() {
        val root = tmp.newFolder("transit-store")
        val store = TransitGenerationStore(root)
        fun install(name: String): File {
            val (dir, pin) = pack(root, name, name)
            return store.installPack(pin, dir)
        }
        val unused = install("A")
        val previous = install("B")
        val current = install("C")
        val other = tmp.newFolder("outside")
        val keep = File(other, "do-not-delete").apply { writeText("saved") }
        Files.createSymbolicLink(File(unused, "link").toPath(), other.toPath())
        Files.createSymbolicLink(File(root, "gen-" + "e".repeat(64)).toPath(), other.toPath())
        assertEquals(1, store.storage().count)
        assertTrue(store.storage().old > 0)
        TransitFiles.reading {
            assertThrows(java.io.IOException::class.java) { TransitPackInstaller(tmp.root).cleanup() }
            assertThrows(java.io.IOException::class.java) { TransitPackInstaller(tmp.root).delete() }
        }
        val before = File(previous, "geometry.bin").readBytes()
        File(previous, "geometry.bin").writeText("bad")
        assertThrows(IllegalArgumentException::class.java) { store.cleanup() }
        assertTrue(unused.exists())
        File(previous, "geometry.bin").writeBytes(before)
        store.cleanup()
        assertEquals("saved", keep.readText())
        assertEquals(0, store.storage().count)
        assertFalse(unused.exists())
        assertEquals(current, store.activeDirectory())
        assertEquals(previous, store.rollbackPack(checkNotNull(store.previousDigest())))
        assertEquals(current, store.rollbackPack(checkNotNull(store.previousDigest())))
    }

    @Test fun cleanupOfInterruptedFirstImportTouchesOnlyInstallerStaging() {
        val root = tmp.newFolder("transit-store")
        val stage = File(root, "stage-1801000000000").apply { mkdir() }
        File(stage, "partial").writeText("unfinished")
        val untouched = File(root, "stage-unknown").apply { mkdir() }
        val installer = TransitPackInstaller(tmp.root)
        assertEquals(1, installer.storage().count)
        TransitFiles.reading {
            assertThrows(java.io.IOException::class.java) { installer.cleanup() }
        }
        assertTrue(stage.exists())
        installer.cleanup()
        assertFalse(stage.exists())
        assertTrue(untouched.exists())
    }

    @Test fun samePackageRepairsDamageWithoutLosingRollbackOrDeletingDamagedBytes() {
        val root = tmp.newFolder("transit-store")
        val store = TransitGenerationStore(root)
        val (a, prior) = pack(root, "old", "A")
        store.installPack(prior, a)
        val (b, active) = pack(root, "new", "B")
        val selected = store.installPack(active, b)
        File(selected, "geometry.bin").writeText("broken")
        val (invalid, _) = pack(root, "wrong", "C")
        assertThrows(IllegalArgumentException::class.java) { store.installPack(active, invalid) }
        assertEquals("broken", File(selected, "geometry.bin").readText())
        val (repair, _) = pack(root, "repair", "B")
        store.installPack(active, repair)
        assertNotNull(store.verifiedActivePack(active))
        assertEquals(prior, store.previousDigest())
        val broken = root.listFiles()!!.single { it.name.startsWith("damaged-") }
        assertEquals("broken", File(broken, "geometry.bin").readText())
        assertEquals(1, store.storage().count)
        store.cleanup()
        assertFalse(broken.exists())
        store.rollbackPack(prior)
        assertNotNull(store.verifiedActivePack(prior))
    }

    @Test fun lowSpaceAndUnreadableSelectionDoNotDiscardPreviousFiles() {
        val root = tmp.newFolder("transit-store")
        val store = TransitGenerationStore(root)
        val (staging, pin) = pack(root, "before", "A")
        val selected = store.installPack(pin, staging)
        val installer = TransitPackInstaller(tmp.root) { 1L }
        assertThrows(java.io.IOException::class.java) {
            installer.importPack(byteArrayOf(1).inputStream(), {}, {})
        }
        assertEquals(pin, installer.pin())
        assertFalse(root.listFiles()!!.any { it.name.startsWith("stage-") })
        File(root, "active").writeText("bad pointer")
        assertThrows(java.io.IOException::class.java) { installer.cleanup() }
        assertTrue(selected.isDirectory)
    }

    @Test fun timetableUpdateRequiresAnExactGraphAndExportsACompletePack() {
        val installer = TransitPackInstaller(tmp.root)
        val (base, pin) = pack(tmp.root, "base", "A")
        val (next, _) = pack(tmp.root, "next", "B")
        fun zip(dir: File, scheduleOnly: Boolean): ByteArray {
            val bytes = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bytes).use { out ->
                if (scheduleOnly) {
                    out.putNextEntry(java.util.zip.ZipEntry("schedule-only"))
                    out.closeEntry()
                }
                for (name in files + TransitPackManifest.MANIFEST) {
                    if (scheduleOnly && name.startsWith("foot/")) continue
                    out.putNextEntry(java.util.zip.ZipEntry(name))
                    out.write(File(dir, name).readBytes())
                    out.closeEntry()
                }
            }
            return bytes.toByteArray()
        }
        fun install(bytes: ByteArray) = installer.importPack(bytes.inputStream(), {}, {})
        assertThrows(java.io.IOException::class.java) { install(zip(next, true)) }
        install(zip(base, false))
        assertThrows(java.io.IOException::class.java) { install(zip(next, true)) }
        assertEquals(pin, installer.pin())
        val baseLines = File(base, TransitPackManifest.MANIFEST).readLines()
        val manifest = File(next, TransitPackManifest.MANIFEST)
        manifest.writeText(manifest.readLines().mapIndexed { i, line ->
            if (line.startsWith("file foot/")) baseLines[i] else line
        }.joinToString("\n", postfix = "\n"))
        install(zip(next, true))
        val updated = checkNotNull(installer.pin())
        assertNotEquals(pin, updated)
        fun nodes(id: String) = File(tmp.root, "transit-store/gen-$id/foot/nodes")
        assertTrue(Files.isSameFile(nodes(pin).toPath(), nodes(updated).toPath()))
        installer.rollback()
        assertEquals(pin, installer.pin())
        installer.rollback()
        val bytes = java.io.ByteArrayOutputStream()
        installer.exportPack(bytes)
        installer.delete()
        install(bytes.toByteArray())
        assertEquals(updated, installer.pin())
    }
}
