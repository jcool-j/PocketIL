package io.github.jcool_j.pocketil.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

/**
 * Saved places ("שמורים" tab): a small JSON file in the app's private
 * storage. No DB migration needed; entries carry everything the place sheet
 * needs to reopen a place offline.
 */
class SavedStore(context: Context) {

    enum class Shortcut(val title: String) { HOME("בית"), WORK("עבודה") }
    private val shortcuts = context.getSharedPreferences("favorite_shortcuts", Context.MODE_PRIVATE)

    // References only. Assignment is always explicit, and backup excludes
    // the association between an address and the user's home or workplace.
    fun shortcut(slot: Shortcut): Place? {
        if (!shortcuts.contains(slot.name)) return null
        val id = shortcuts.getLong(slot.name, 0)
        return list().find { it.id == id }
    }

    fun assign(slot: Shortcut, place: Place?) = synchronized(lock) {
        if (place == null) shortcuts.edit().remove(slot.name).apply()
        else {
            require(list().any { it.id == place.id && it.lat == place.lat && it.lon == place.lon })
            shortcuts.edit().putLong(slot.name, place.id).apply()
        }
    }

    private val file = File(context.filesDir, "saved_places.json")

    fun list(): List<Place> {
        val bytes = try {
            Files.readAllBytes(file.toPath())
        } catch (_: NoSuchFileException) {
            return emptyList()
        }
        return try {
            val arr = JSONArray(String(bytes, Charsets.UTF_8))
            decode(arr)
        } catch (e: Exception) {
            throw IOException("לא ניתן לקרוא את המקומות השמורים", e)
        }
    }

    private fun decode(arr: JSONArray): List<Place> =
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
                    website = o.optString("website").ifBlank { null },
                )
            }

    private companion object {
        const val LIMIT = 4 * 1024 * 1024
        const val COUNT = 10000
        val lock = Any()
    }

    /** The file picker opens only after explicit consent. No history or GPS trail. */
    internal fun backup(): ByteArray {
        val items = list()
        val content = JSONObject().put("type", "PocketIL favorites").put("version", 1)
            .put("places", encode(items)).toString().toByteArray(Charsets.UTF_8)
        require(content.size <= LIMIT)
        // Refuse to export a file that cannot be restored by this version.
        readBackup(content.inputStream())
        return content
    }

    internal fun readBackup(input: InputStream): List<Place> {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(bytes.size() + n <= LIMIT)
            bytes.write(buffer, 0, n)
        }
        val data = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray()))
        val reader = org.json.JSONTokener(data.toString())
        val json = reader.nextValue() as JSONObject
        require(reader.nextClean() == 0.toChar() && json.get("type") == "PocketIL favorites" && json.get("version") == 1)
        val array = json.getJSONArray("places")
        require(array.length() <= COUNT)
        val ids = hashSetOf<Long>()
        for (i in 0 until array.length()) {
            val row = array.getJSONObject(i)
            val id = row.get("id")
            require((id is Int || id is Long) && ids.add(row.getLong("id")))
            require(row.get("name") is String && row.getString("name").isNotBlank())
            require(row.get("lat") is Number && row.getDouble("lat") in -90.0..90.0)
            require(row.get("lon") is Number && row.getDouble("lon") in -180.0..180.0)
            for (field in listOf("name", "category", "city", "street", "opening_hours", "phone", "website")) {
                if (!row.has(field)) continue
                val text = row.get(field)
                require(text is String && text.length <= 8192 && '\u0000' !in text)
            }
        }
        return decode(array)
    }

    /** Re-read at confirmation. Local edits always win on duplicate IDs. */
    internal fun merge(incoming: List<Place>): Int = synchronized(lock) {
        val current = list()
        val seen = current.mapTo(hashSetOf()) { it.id }
        val additions = incoming.filter { seen.add(it.id) }
        if (additions.isNotEmpty()) {
            val result = current + additions
            require(result.size <= COUNT && encode(result).toString().toByteArray().size <= LIMIT - 128)
            write(result)
        }
        additions.size
    }

    fun contains(id: Long): Boolean = list().any { it.id == id }

    /** Toggles the place; returns true when it is now saved. */
    fun toggle(p: Place): Boolean = synchronized(lock) {
        val items = list().toMutableList()
        val existing = items.indexOfFirst { it.id == p.id }
        if (existing >= 0) {
            items.removeAt(existing)
            write(items)
            false
        } else {
            items.add(0, p)
            write(items)
            true
        }
    }

    fun remove(id: Long) = synchronized(lock) { write(list().filterNot { it.id == id }) }

    private fun encode(items: List<Place>): JSONArray {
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
                put("website", p.website)
                put("lat", p.lat)
                put("lon", p.lon)
            })
        }
        return arr
    }

    private fun write(items: List<Place>) {
        val arr = encode(items)
        val pending = File(file.parentFile, file.name + ".tmp")
        try {
            pending.outputStream().use {
                it.write(arr.toString().toByteArray())
                it.fd.sync()
            }
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE)
            for (slot in Shortcut.values()) {
                if (shortcuts.contains(slot.name) && items.none { it.id == shortcuts.getLong(slot.name, 0) })
                    shortcuts.edit().remove(slot.name).apply()
            }
        } finally {
            pending.delete()
        }
    }
}
