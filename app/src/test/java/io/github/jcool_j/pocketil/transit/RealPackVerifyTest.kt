package io.github.jcool_j.pocketil.transit

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Runs the app's own pack verification against a pack built from the real
 * ministry feed and the real walking graph, which is where synthetic fixtures
 * stop short. Point REAL_PACK at such a directory to run it.
 */
class RealPackVerifyTest {

    @Test fun theRealPackVerifies() {
        val path = System.getenv("REAL_PACK")
        assumeTrue("REAL_PACK is not set", !path.isNullOrBlank())
        val directory = File(path!!)
        assumeTrue("REAL_PACK is not a pack directory", File(directory, "generation.manifest").isFile)

        val manifest = File(directory, "generation.manifest")
        val digest = MessageDigest.getInstance("SHA-256").digest(manifest.readBytes())
            .joinToString("") { "%02x".format(it) }

        val verified = TransitPackManifest.verify(directory, digest)
        assertNotNull(verified)
        println("coverage ${verified.manifest.first}..${verified.manifest.last} stops=${verified.manifest.stopCount}")
    }
}
