package io.github.jcool_j.pocketil.transit

import java.io.File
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
}
