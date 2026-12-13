package io.github.jcool_j.pocketil

import io.github.jcool_j.pocketil.data.DataDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DataReleaseLookupTest {
    private class Connection(private val response: () -> Int) :
        HttpURLConnection(URL("https://example.invalid/")) {
        var disconnected = false
        override fun getResponseCode(): Int = response()
        override fun getInputStream() = """[
            {"tag_name":"app-latest"},
            {"tag_name":"data-fixture","assets":[{"name":"pack.zip","browser_download_url":"https://example.invalid/pack.zip","size":42}]}
        ]""".byteInputStream()
        override fun disconnect() { disconnected = true }
        override fun connect() = Unit
        override fun usingProxy(): Boolean = false
    }

    @Test fun optionalStartupCheckReturnsNormallyWhenDnsFails() = runBlocking {
        val offline = Connection { throw UnknownHostException("fixture DNS failure") }
        assertNull(DataDownloader.latestRelease { offline })
        assertTrue(offline.disconnected)
        assertNull(DataDownloader.latestRelease { throw IOException("connection setup failed") })
    }

    @Test fun successfulLookupStillSelectsTheDataRelease() = runBlocking {
        val online = Connection { 200 }
        val release = requireNotNull(DataDownloader.latestRelease { online })
        assertEquals("data-fixture", release.tag)
        assertEquals("https://example.invalid/pack.zip", release.files["pack.zip"])
        assertEquals(42L, release.sizes["pack.zip"])
        assertTrue(online.disconnected)
    }

    @Test fun cancellationIsNotTurnedIntoAnOfflineResult() = runBlocking {
        val cancelled = CancellationException("fixture cancellation")
        val connection = Connection { throw cancelled }
        var returned = false
        try {
            DataDownloader.latestRelease { connection }
            returned = true
        } catch (e: CancellationException) {
            assertEquals(cancelled.message, e.message)
        }
        assertFalse(returned)
        assertTrue(connection.disconnected)
    }
}
