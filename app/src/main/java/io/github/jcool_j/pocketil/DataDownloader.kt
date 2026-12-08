package io.github.jcool_j.pocketil

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Downloads the offline data files (israel_directory.db, israel_map.pmtiles)
 * from the latest data-* GitHub Release, over Wi-Fi on first launch.
 * After that the app is 100% offline. */
object DataDownloader {

    private const val REPO = "jcool-j/PocketIL"

    data class DataVersion(val tag: String, val files: Map<String, String>)

    /** Latest data release: tag + asset name -> browser download URL. */
    suspend fun latestRelease(): DataVersion? = withContext(Dispatchers.IO) {
        val conn = URL("https://api.github.com/repos/$REPO/releases/latest")
            .openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        if (conn.responseCode != 200) return@withContext null
        val json = JSONObject(conn.inputStream.bufferedReader().readText())
        val assets = json.getJSONArray("assets")
        val files = mutableMapOf<String, String>()
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            files[a.getString("name")] = a.getString("browser_download_url")
        }
        DataVersion(json.getString("tag_name"), files)
    }

    suspend fun download(context: Context, url: String, name: String,
                         onProgress: (Int) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val out = File(context.filesDir, name)
        val tmp = File(context.filesDir, "$name.part")
        val conn = URL(url).openConnection() as HttpURLConnection
        if (conn.responseCode != 200) return@withContext false
        val total = conn.contentLengthLong.coerceAtLeast(1)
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
        tmp.renameTo(out)
        true
    }
}
