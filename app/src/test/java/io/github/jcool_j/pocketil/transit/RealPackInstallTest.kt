package io.github.jcool_j.pocketil.transit

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Takes a pack built from the real ministry feed and the real walking graph and
 * runs the app's own install path on it: publish, verify, pin, status, and the
 * store's reopen. Synthetic fixtures cannot reach this.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RealPackInstallTest {

    @Test fun theRealPackInstallsAndIsReportedInstalled() {
        val path = System.getenv("REAL_PACK")
        assumeTrue("REAL_PACK is not set", !path.isNullOrBlank())
        val source = File(path!!)
        assumeTrue("REAL_PACK is not a pack directory", File(source, "generation.manifest").isFile)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val files = context.filesDir
        File(files, "transit-store").deleteRecursively()
        val installer = TransitPackInstaller(files)
        val archive = System.getenv("REAL_PACK_ZIP")
        if (!archive.isNullOrBlank()) {
            File(archive).inputStream().use { installer.importPack(it, {}, {}) }
        } else {
            val root = File(files, "transit-store").apply { mkdirs() }
            val staging = File(root, "stage-resume")
            source.copyRecursively(staging, overwrite = true)
            val manifest = File(staging, "generation.manifest").readBytes()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(manifest)
                .joinToString("") { "%02x".format(it) }
            TransitGenerationStore(root).installPack(digest, staging)
        }
        System.getenv("REAL_SCHEDULE_ZIP")?.let { path ->
            File(path).inputStream().use { installer.importPack(it, {}, {}) }
        }
        assertTrue("the real pack did not report as installed", installer.status().installed)
        assertTrue("routing did not open the real pack", OfflineTransitRoute.forInstalled(files) != null)
    }
}
