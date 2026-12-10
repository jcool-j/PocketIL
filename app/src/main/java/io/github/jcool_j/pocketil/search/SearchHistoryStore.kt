package io.github.jcool_j.pocketil.search

import android.content.Context

/** Recent searches stay on the device. Retains the existing preference format. */
class SearchHistoryStore(context: Context, private val maxEntries: Int = 10) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun entries(): List<String> = prefs.getString(KEY, "").orEmpty().lineSequence()
        .map(::oneLine)
        .filter { key(it).length >= 2 }
        .distinctBy(::key)
        .take(maxEntries)
        .toList()

    /** Move a submitted query to the front without keeping case/spacing duplicates. */
    fun record(query: String) {
        val entry = oneLine(query)
        val entryKey = key(entry)
        if (entryKey.length < 2) return
        save(listOf(entry) + entries().filterNot { key(it) == entryKey })
    }

    fun remove(query: String) = save(entries().filterNot { key(it) == key(query) })

    fun clear() = save(emptyList())

    private fun save(list: List<String>) {
        prefs.edit().putString(KEY, list.take(maxEntries).joinToString("\n")).apply()
    }

    private fun key(query: String) = oneLine(query).lowercase()
    private fun oneLine(query: String) = SPACES.replace(query, " ").trim()

    private companion object {
        const val PREFS = "search_history"
        const val KEY = "entries"
        val SPACES = Regex("[\\s\\p{Z}]+")
    }
}
