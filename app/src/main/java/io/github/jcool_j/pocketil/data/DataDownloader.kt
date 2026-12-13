package io.github.jcool_j.pocketil.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Downloads the offline data files (israel_directory.db, israel_map.pmtiles)
 * from the latest data-* GitHub Release, over Wi-Fi on first launch.
 * After that the app is 100% offline. */
object DataDownloader {

    private const val REPO = "jcool-j/PocketIL"

    data class DataVersion(val tag: String, val files: Map<String, String>,
                           val sizes: Map<String, Long> = emptyMap())

    data class AppVersion(val tag: String, val versionName: String?, val url: String)

    /** The rolling app-latest release, with the version the CI wrote into
     * its notes ("versionName=X.Y.Z"). Used for the settings update CHECK
     * only - nothing here downloads or installs anything. */
    suspend fun latestAppRelease(): AppVersion? = withContext(Dispatchers.IO) {
        try {
            val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=30")
                .openConnection() as HttpURLConnection
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return@withContext null
            val releases = JSONArray(conn.inputStream.bufferedReader().readText())
            for (i in 0 until releases.length()) {
                val json = releases.getJSONObject(i)
                if (json.getString("tag_name") != "app-latest") continue
                val body = json.optString("body", "")
                val version = Regex("versionName=([0-9.]+)").find(body)?.groupValues?.get(1)
                return@withContext AppVersion("app-latest", version,
                    json.getString("html_url"))
            }
            null
        } catch (_: Exception) { null }
    }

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
                    conn.setRequestProperty("Accept", "application/vnd.github+json")
                    if (conn.responseCode != 200) return@withContext null
                    val releases = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    for (i in 0 until releases.length()) {
                        val json = releases.getJSONObject(i)
                        if (!json.getString("tag_name").startsWith("data-")) continue
                        val assets = json.getJSONArray("assets")
                        val files = mutableMapOf<String, String>()
                        val sizes = mutableMapOf<String, Long>()
                        for (j in 0 until assets.length()) {
                            val a = assets.getJSONObject(j)
                            files[a.getString("name")] = a.getString("browser_download_url")
                            sizes[a.getString("name")] = a.optLong("size", 0L)
                        }
                        return@withContext DataVersion(json.getString("tag_name"), files, sizes)
                    }
                    null
                } finally {
                    conn.disconnect()
                }
            } catch (_: IOException) {
                // The startup check is optional, including when the device has no DNS.
                // Catch only I/O errors; coroutine cancellation still propagates.
                null
            }
        }

    suspend fun download(context: Context, url: String, name: String,
                         onProgress: (Int) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val out = File(context.filesDir, name)
        val tmp = File(context.filesDir, "$name.part")
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            if (conn.responseCode != 200) return@withContext false
            val expected = conn.contentLengthLong
            val total = expected.coerceAtLeast(1)
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read: Long = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        onProgress(((read * 100) / total).toInt())
                    }
                }
            }
            // Fail loudly on a truncated body or a failed rename - never report
            // success for a file that is not fully in place.
            if (expected > 0 && tmp.length() != expected) return@withContext false
            tmp.renameTo(out)
        } catch (_: Exception) {
            false
        } finally {
            tmp.delete()  // no-op after a successful rename
        }
    }
}
