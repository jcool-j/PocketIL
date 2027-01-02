package io.github.jcool_j.pocketil.transit

import android.content.Context
import io.github.jcool_j.pocketil.data.Place
import org.json.JSONArray
import org.json.JSONObject

/** Opt-in app-private history. Do not store origins, fixes, dates or full
 * itineraries. Reopening always requests fresh directions from the current fix. */
internal class TransitHistory(context: Context) {
    private val prefs = context.getSharedPreferences("transit_recent", Context.MODE_PRIVATE)
    val enabled get() = prefs.getBoolean("enabled", false)

    data class Entry(val name: String, val lat: Double, val lon: Double, val lines: String) {
        fun destination() = Place(-1L, name, null, null, null, null, null, lat, lon, 0.0)
    }

    fun configure(remember: Boolean) {
        prefs.edit().clear().putBoolean("enabled", remember).apply()
    }

    fun entries(): List<Entry> {
        if (!enabled) return emptyList()
        return try {
            val array = JSONArray(prefs.getString("items", "[]"))
            (0 until minOf(10, array.length())).map { index ->
                val item = array.getJSONObject(index)
                Entry(item.getString("name"), item.getDouble("lat"), item.getDouble("lon"), item.getString("lines"))
            }.filter { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
        } catch (_: org.json.JSONException) { emptyList() }
    }

    fun remember(plan: TransitTripPlan) {
        if (!enabled) return
        val lines = plan.legs.filterIsInstance<TransitTripLeg.Ride>().joinToString("\n") {
            "קו ${it.line} · לכיוון ${it.towards ?: it.alight.name}"
        }
        val current = Entry(plan.destinationName.take(256), plan.destination.lat, plan.destination.lon, lines.take(1024))
        val all = listOf(current) + entries().filter { it.lat != current.lat || it.lon != current.lon }
        val array = JSONArray()
        all.take(10).forEach {
            array.put(JSONObject().put("name", it.name).put("lat", it.lat).put("lon", it.lon).put("lines", it.lines))
        }
        prefs.edit().putString("items", array.toString()).apply()
    }
}
