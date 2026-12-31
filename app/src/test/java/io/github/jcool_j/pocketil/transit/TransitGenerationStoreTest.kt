package io.github.jcool_j.pocketil.transit

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TransitGenerationStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun verifiedReplacementPreservesExistingGenerationUntilReadersClose() {
        val root = tmp.newFolder()
        val store = TransitGenerationStore(root)
        val prior = "a".repeat(64)
        val next = "b".repeat(64)
        fun stage(id: String, body: String) = File(root, "stage-$id").apply {
            check(mkdir()); File(this, "fixture").writeText(body)
        }
        fun validate(folder: File) {
            require(File(folder, "fixture").readText() == "valid")
        }
        assertNull(store.activeDirectory())
        val oldReader = store.publish(prior, stage("old", "valid"), ::validate)
        assertThrows(IllegalArgumentException::class.java) { store.publish(next, stage("bad", "bad"), ::validate) }
        assertEquals(oldReader, store.activeDirectory())
        val replacement = store.publish(next, stage("new", "valid"), ::validate)
        assertEquals(replacement, TransitGenerationStore(root).activeDirectory())
        assertEquals("valid", File(oldReader, "fixture").readText())
    }
    /** Importing the same file twice is something a user does: the second import
     * must succeed and land on the pack that is already there. */
    @Test fun theSamePackCanBeImportedTwice() {
        val root = tmp.newFolder()
        val store = TransitGenerationStore(root)
        val token = "d".repeat(64)
        fun stage(name: String) = File(root, name).apply {
            check(mkdir()); File(this, "fixture").writeText("valid")
        }
        fun validate(folder: File) {
            require(File(folder, "fixture").readText() == "valid")
        }
        val first = store.publish(token, stage("stage-one"), ::validate)
        val second = store.publish(token, stage("stage-two"), ::validate)
        assertEquals(first, second)
        assertEquals(second, store.activeDirectory())
        assertEquals("valid", File(second, "fixture").readText())
        assertFalse("the duplicate import was left behind", File(root, "stage-two").exists())
    }


    /** Android hands out filesDir as /data/user/0/<pkg> while the canonical
     * path is /data/data/<pkg>. A store behind that alias is normal, and it
     * used to be refused as "not canonical" on every real device. */
    @Test fun aStoreBehindASymlinkedAncestorPublishes() {
        val real = tmp.newFolder("data-data")
        val alias = File(tmp.root, "data-user-0")
        Files.createSymbolicLink(alias.toPath(), real.toPath())
        val root = File(alias, "transit-store").apply { check(mkdir()) }
        val store = TransitGenerationStore(root)
        val token = "c".repeat(64)
        val staging = File(root, "stage-resume").apply {
            check(mkdir()); File(this, "fixture").writeText("valid")
        }
        val published = store.publish(token, staging) { folder ->
            require(File(folder, "fixture").readText() == "valid")
        }
        assertEquals(published, store.activeDirectory())
    }

    /** The entry itself may never be a link, even one that stays inside the store. */
    @Test fun aSymlinkedStagingEntryIsRefused() {
        val root = tmp.newFolder()
        val store = TransitGenerationStore(root)
        val real = File(root, "stage-real").apply { check(mkdir()); File(this, "fixture").writeText("valid") }
        val link = File(root, "stage-link")
        Files.createSymbolicLink(link.toPath(), real.toPath())
        val failure = assertThrows(IllegalArgumentException::class.java) {
            store.publish("d".repeat(64), link) { }
        }
        assertTrue(failure.message.orEmpty().contains("symbolic link"))
    }
}
