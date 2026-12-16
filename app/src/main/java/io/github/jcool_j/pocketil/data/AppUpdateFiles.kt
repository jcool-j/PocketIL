package io.github.jcool_j.pocketil.data

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Only the repo's published per-ABI release APKs can enter the installer path. */
internal object AppUpdateFiles {
    private const val REPO = "jcool-j/PocketIL"
    private const val TAG = "app-latest"
    private const val MAX_APK_BYTES = 100L * 1024 * 1024
    private val perAbi = setOf("arm64-v8a", "armeabi-v7a")
    private val sha256 = Regex("sha256:([a-f0-9]{64})")

    data class Asset(val url: String, val size: Long, val digest: String)
    data class Release(val name: String, val code: Long?, val asset: Asset?, val universal: Asset?) {
        fun newerThan(installedCode: Long, installedName: String): Boolean =
            code?.let { it > installedCode } ?: newerName(name, installedName)
    }

    internal fun parseRelease(json: JSONObject, abis: List<String>): Release? {
        if (json.optString("tag_name") != TAG || json.optBoolean("draft")) return null
        val body = json.optString("body")
        val name = Regex("""\bversionName=([0-9]+(?:\.[0-9]+)*)""").find(body)?.groupValues?.get(1) ?: return null
        val code = Regex("""\bversionCode=([0-9]+)\b""").find(body)?.groupValues?.get(1)?.toLongOrNull()
        val assets = json.optJSONArray("assets")
        fun verifiedAsset(filename: String): Asset? {
            val expectedUrl = "https://github.com/$REPO/releases/download/$TAG/$filename"
            for (i in 0 until (assets?.length() ?: 0)) {
                val file = assets?.optJSONObject(i) ?: continue
                if (file.optString("name") != filename || file.optString("state") != "uploaded" ||
                    file.optString("browser_download_url") != expectedUrl) continue
                val size = file.optLong("size")
                val digest = sha256.matchEntire(file.optString("digest"))?.groupValues?.get(1) ?: continue
                if (size in 1L..MAX_APK_BYTES) return Asset(expectedUrl, size, digest)
            }
            return null
        }
        val exact = abis.filter { it in perAbi }
            .firstNotNullOfOrNull { verifiedAsset("app-$it-release.apk") }
        // Never hand universal to the automatic selection path.
        val universal = if (exact == null) verifiedAsset("app-universal-release.apk") else null
        return Release(name, code, exact, universal)
    }

    private fun newerName(latest: String, current: String): Boolean {
        val a = latest.split('.').map { it.toIntOrNull() ?: return false }
        val b = current.split('.').map { it.toIntOrNull() ?: return false }
        for (i in 0 until maxOf(a.size, b.size)) {
            val cmp = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (cmp != 0) return cmp > 0
        }
        return false
    }

    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        val conn = open("https://api.github.com/repos/$REPO/releases/tags/$TAG")
        try {
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) throw IOException("Release metadata HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseRelease(JSONObject(body), Build.SUPPORTED_ABIS.toList())
        } finally {
            conn.disconnect()
        }
    }

    suspend fun download(context: Context, release: Release, asset: Asset, progress: suspend (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            val directory = staging(context)
            if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Update cache unavailable")
            val tmp = File(directory, "update.part.apk")
            val ready = File(directory, "pocketil-update.apk")
            val marker = AtomicFile(File(directory, "verified.json"))
            val conn = open(asset.url)
            try {
                if (conn.responseCode != 200 || conn.url.protocol != "https") throw IOException("APK download failed")
                if (conn.contentLengthLong >= 0 && conn.contentLengthLong != asset.size)
                    throw IOException("Unexpected APK length")
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        copyVerified(input, output, asset) { percent ->
                            ensureActive()
                            progress(percent)
                        }
                    }
                }
                val code = validateApk(context, tmp, release.name, release.code)
                marker.delete()
                if (!tmp.renameTo(ready)) throw IOException("Could not stage update")
                val handle = marker.startWrite()
                try {
                    handle.write(JSONObject().put("name", release.name).put("code", code)
                        .put("size", asset.size).put("digest", asset.digest).toString().toByteArray(Charsets.UTF_8))
                    marker.finishWrite(handle)
                } catch (e: IOException) {
                    marker.failWrite(handle)
                    ready.delete()
                    throw e
                }
                ready
            } finally {
                tmp.delete()
                conn.disconnect()
            }
        }

    /** Recover only a complete staged download, and revalidate it before reuse. */
    suspend fun recover(context: Context): File? = withContext(Dispatchers.IO) {
        val directory = staging(context)
        val ready = File(directory, "pocketil-update.apk")
        val marker = AtomicFile(File(directory, "verified.json"))
        if (!ready.isFile && !marker.baseFile.isFile) return@withContext null
        try {
            val meta = JSONObject(marker.readFully().toString(Charsets.UTF_8))
            val size = meta.getLong("size")
            val digest = meta.getString("digest")
            if (size !in 1L..MAX_APK_BYTES || ready.length() != size ||
                !sha256.matches("sha256:$digest")) throw IOException("Invalid staged download")
            ready.inputStream().use { input ->
                copyVerified(input, object : OutputStream() {
                    override fun write(b: Int) = Unit
                    override fun write(b: ByteArray, off: Int, len: Int) = Unit
                }, Asset("", size, digest)) { ensureActive() }
            }
            validateApk(context, ready, meta.getString("name"), meta.getLong("code"))
            ready
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            marker.delete()
            ready.delete()
            null
        }
    }

    private fun staging(context: Context) = File(context.cacheDir, "app-update")

    internal suspend fun copyVerified(input: InputStream, output: OutputStream, asset: Asset,
                                      progress: suspend (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var written = 0L
        var previous = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            written += count
            if (written > asset.size) throw IOException("APK is larger than expected")
            output.write(buffer, 0, count)
            digest.update(buffer, 0, count)
            val current = minOf(99, (written * 100L / asset.size).toInt())
            if (current != previous) {
                progress(current)
                previous = current
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (written != asset.size || hex != asset.digest) throw IOException("APK integrity check failed")
    }

    @Suppress("DEPRECATION")
    private fun validateApk(context: Context, file: File, name: String, expectedCode: Long?): Long {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("Invalid APK")
        val code = PackageInfoCompat.getLongVersionCode(apk)
        if (apk.packageName != installed.packageName || code <= PackageInfoCompat.getLongVersionCode(installed) ||
            (expectedCode != null && code != expectedCode) || apk.versionName != name)
            throw IOException("APK package/version mismatch")
        fun signers(info: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
            else info.signatures
        val expected = signers(installed)?.toSet().orEmpty()
        if (expected.isEmpty() || signers(apk)?.toSet() != expected) throw IOException("APK signature mismatch")
        return code
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000
        readTimeout = 30_000
    }
}
