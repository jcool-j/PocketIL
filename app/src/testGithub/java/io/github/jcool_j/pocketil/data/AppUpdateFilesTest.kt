package io.github.jcool_j.pocketil.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppUpdateFilesTest {
    @Test fun selectsOnlyAnExactAssetInDeviceAbiOrder() {
        val files = release(asset("arm64-v8a"), asset("armeabi-v7a"), asset("universal"))
        fun apk(vararg abis: String) = AppUpdateFiles.parseRelease(files, abis.toList())?.asset?.url
        assertTrue(apk("arm64-v8a", "armeabi-v7a")!!.endsWith("app-arm64-v8a-release.apk"))
        assertTrue(apk("armeabi-v7a", "arm64-v8a")!!.endsWith("app-armeabi-v7a-release.apk"))
        assertNull(apk("x86_64", "x86"))
        assertNull(AppUpdateFiles.parseRelease(files, listOf("arm64-v8a"))?.universal)
        val fallback = AppUpdateFiles.parseRelease(release(asset("universal")), listOf("arm64-v8a"))!!
        assertNull(fallback.asset) // Can't slip into the automatic download path.
        assertTrue(fallback.universal!!.url.endsWith("app-universal-release.apk"))
    }

    @Test fun skipsWrongOriginAndUnverifiedAssets() {
        val unsafe = asset("arm64-v8a").put("browser_download_url", "https://example.org/update.apk")
        val pending = asset("arm64-v8a").put("state", "new")
        val noChecksum = asset("arm64-v8a").apply { remove("digest") }
        assertNull(AppUpdateFiles.parseRelease(release(unsafe, pending, noChecksum), listOf("arm64-v8a"))?.asset)
        assertNull(AppUpdateFiles.parseRelease(release(asset("arm64-v8a")).put("draft", true), listOf("arm64-v8a")))
    }

    @Test fun comparesVersionCodeAndReadsLegacyReleaseNotes() {
        val withCode = AppUpdateFiles.parseRelease(release(), emptyList())!!
        assertTrue(withCode.newerThan(14, "0.7.0"))
        assertFalse(withCode.newerThan(15, "0.7.0"))
        val legacy = AppUpdateFiles.parseRelease(release().put("body", "versionName=0.7.1 (build 1234567)"), emptyList())!!
        assertTrue(legacy.newerThan(14, "0.7.0"))
        assertFalse(legacy.newerThan(15, "0.7.1"))
    }

    @Test fun progressIsReportedAndTruncationOrWrongDigestIsRejected() = runBlocking {
        val bytes = ByteArray(128 * 1024) { (it % 251).toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val asset = AppUpdateFiles.Asset("", bytes.size.toLong(), digest)
        val updates = mutableListOf<Int>()
        val out = ByteArrayOutputStream()
        AppUpdateFiles.copyVerified(bytes.inputStream(), out, asset) { updates += it }
        assertEquals(listOf(50, 99), updates)
        assertArrayEquals(bytes, out.toByteArray())
        for ((input, expected) in listOf(bytes.copyOf(bytes.size - 1) to asset,
            bytes to asset.copy(digest = "0".repeat(64)), bytes to asset.copy(size = 1))) {
            var rejected = false
            try {
                AppUpdateFiles.copyVerified(input.inputStream(), ByteArrayOutputStream(), expected) {}
            } catch (_: IOException) {
                rejected = true
            }
            assertTrue(rejected)
        }
    }

    private fun release(vararg assets: JSONObject) = JSONObject().put("tag_name", "app-latest")
        .put("body", "versionName=0.7.1 (build 1234567). versionCode=15")
        .put("assets", JSONArray(assets.toList()))

    private fun asset(abi: String): JSONObject {
        val name = "app-$abi-release.apk"
        return JSONObject().put("name", name).put("state", "uploaded").put("size", 1024)
            .put("digest", "sha256:" + "a".repeat(64))
            .put("browser_download_url", "https://github.com/jcool-j/PocketIL/releases/download/app-latest/$name")
    }
}
