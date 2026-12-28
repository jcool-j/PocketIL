package io.github.jcool_j.pocketil.map

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.maplibre.android.maps.AttributionDialogManager
import org.maplibre.android.maps.MapLibreMap

/** URL-backed PMTiles use their embedded TileJSON, which can omit credits.
 * Keep every native entry and add PocketIL's known sources only when absent. */
internal class OfflineMapCredits(private val host: Context, map: MapLibreMap) :
    AttributionDialogManager(host, map) {
    private var nativeCount = 0
    private var extra = emptyList<Credit>()

    override fun showAttributionDialog(titles: Array<out String>) {
        nativeCount = titles.size
        extra = missingFrom(titles.asList())
        super.showAttributionDialog((titles.asList() + extra.map { it.title }).toTypedArray())
    }

    override fun onClick(dialog: DialogInterface, which: Int) {
        if (which in 0 until nativeCount) return super.onClick(dialog, which)
        val credit = extra.getOrNull(which - nativeCount) ?: return
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(credit.link)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(host, "אין אפליקציה לפתיחת הקישור", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(host, "לא ניתן לפתוח את הקישור", Toast.LENGTH_SHORT).show()
        }
    }

    internal data class Credit(val title: String, val link: String)

    companion object {
        private val sources = listOf(
            Credit("© OpenMapTiles", "https://openmaptiles.org/"),
            Credit("© OpenStreetMap contributors", "https://www.openstreetmap.org/copyright"),
        )
        val html = sources.joinToString(" ") { "<a href='${it.link}'>${it.title}</a>" }

        fun missingFrom(titles: List<String>): List<Credit> = sources.filter { source ->
            val key = source.title.removePrefix("© ").substringBefore(' ')
            titles.none { it.contains(key, ignoreCase = true) }
        }
    }
}
