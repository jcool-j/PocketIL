package io.github.jcool_j.pocketil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Saved places ("שמורים" tab): a small JSON file in the app's private
 * storage. No DB migration needed; entries carry everything the place sheet
 * needs to reopen a place offline.
 */
class SavedStore(context: Context) {

    private val file = File(context.filesDir, "saved_places.json")

    fun list(): List<Place> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Place(
                    id = o.getLong("id"),
                    name = o.getString("name"),
                    category = o.optString("category").ifBlank { null },
                    city = o.optString("city").ifBlank { null },
                    street = o.optString("street").ifBlank { null },
                    phone = o.optString("phone").ifBlank { null },
                    openingHours = o.optString("opening_hours").ifBlank { null },
                    lat = o.getDouble("lat"),
                    lon = o.getDouble("lon"),
                    distanceMeters = 0.0,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun contains(id: Long): Boolean = list().any { it.id == id }

    /** Toggles the place; returns true when it is now saved. */
    fun toggle(p: Place): Boolean {
        val items = list().toMutableList()
        val existing = items.indexOfFirst { it.id == p.id }
        return if (existing >= 0) {
            items.removeAt(existing)
            write(items)
            false
        } else {
            items.add(0, p)
            write(items)
            true
        }
    }

    fun remove(id: Long) = write(list().filterNot { it.id == id })

    private fun write(items: List<Place>) {
        val arr = JSONArray()
        items.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("category", p.category)
                put("city", p.city)
                put("street", p.street)
                put("phone", p.phone)
                put("opening_hours", p.openingHours)
                put("lat", p.lat)
                put("lon", p.lon)
            })
        }
        file.writeText(arr.toString())
    }
}
