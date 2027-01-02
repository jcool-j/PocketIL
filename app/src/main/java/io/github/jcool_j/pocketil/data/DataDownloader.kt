package io.github.jcool_j.pocketil.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Only an explicit Settings action downloads offline assets. */
object DataDownloader {

    private const val REPO = "jcool-j/PocketIL"

    data class DataVersion(val tag: String, val files: Map<String, String>,
                           val sizes: Map<String, Long> = emptyMap(),
                           val hashes: Map<String, String> = emptyMap())

    /**
     * Latest DATA release: tag + asset name -> browser download URL.
     * Picks the newest release whose tag starts with "data-": /releases/latest
     * can point at an app release, which must never break data downloads.
     */
    suspend fun latestRelease(): DataVersion? = latestRelease {
        URL("https://api.github.com/repos/$REPO/releases?per_page=30")
            .openConnection() as HttpURLConnection
    }

    internal suspend fun latestRelease(open: () -> HttpURLConnection): DataVersion? =
        withContext(Dispatchers.IO) {
            try {
                val conn = open()
                try {
                    conn.connectTimeout = 15000
                    conn.readTimeout = 30000
                    conn.setRequestProperty("Accept", "application/vnd.github+json")
                    if (conn.responseCode != 200) return@withContext null
                    val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    for (i in 0 until releases.length()) {
                        val json = releases.getJSONObject(i)
                        if (!json.getString("tag_name").startsWith("data-")) continue
                        if (json.optBoolean("draft") || json.optBoolean("prerelease")) continue
                        val hashes = mutableMapOf<String, String>()
                        val assets = json.getJSONArray("assets")
                        val files = mutableMapOf<String, String>()
                        val sizes = mutableMapOf<String, Long>()
                        for (j in 0 until assets.length()) {
                            val a = assets.getJSONObject(j)
                            val name = a.getString("name")
                            if (name in files) return@withContext null
                            val digest = a.optString("digest")
                            if (digest.matches(Regex("sha256:[0-9a-f]{64}"))) hashes[name] = digest.substringAfter(':')
                            else if (digest.isNotEmpty() && digest != "null") return@withContext null
                            files[name] = a.getString("browser_download_url")
                            sizes[a.getString("name")] = a.optLong("size", 0L)
                        }
                        return@withContext DataVersion(json.getString("tag_name"), files, sizes, hashes)
                    }
                    null
                } finally {
                    conn.disconnect()
                }
            } catch (_: org.json.JSONException) {
                null
            } catch (_: IOException) {
                // The startup check is optional, including when the device has no DNS.
                // Catch only I/O errors; coroutine cancellation still propagates.
                null
            }
        }

    internal suspend fun downloadTo(url: String, out: File, onProgress: (Int) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            require(url.startsWith("https://") && !out.exists())
            val tmp = File(out.parentFile, out.name + ".part")
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                if (conn.responseCode != 200) return@withContext false
                val expected = conn.contentLengthLong
                PackSpace.requireRoom(out.parentFile!!.usableSpace, expected.coerceAtLeast(0))
                var read = 0L
                var last = -1
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            if (read % (4L shl 20) < n) PackSpace.requireRoom(tmp.usableSpace, 4L shl 20)
                            output.write(buf, 0, n)
                            read += n
                            val pct = if (expected > 0) ((read * 100L) / expected).toInt().coerceIn(0, 100) else 0
                            if (pct != last) { last = pct; onProgress(pct) }
                        }
                    }
                }
                read > 0 && (expected < 0 || read == expected) && tmp.renameTo(out)
            } finally {
                conn.disconnect()
                tmp.delete()
            }
        }
}
