package io.github.jcool_j.pocketil.search

import android.content.Context

/**
 * Local, offline search history (report stage 4): recent queries, most
 * recent first, persisted in SharedPreferences. Entries are single-line
 * (the search box is single-line), so a newline-joined string keeps the
 * order that a StringSet would lose. Nothing here touches the network.
 */
class SearchHistoryStore(context: Context, private val maxEntries: Int = 10) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun entries(): List<String> =
        prefs.getString(KEY, "").orEmpty().split("\n").filter { it.isNotBlank() }

    /** Moves [query] to the front; ignores very short input. */
    fun record(query: String) {
        val q = query.trim()
        if (q.length < 2) return
        save(listOf(q) + entries().filter { it != q })
    }

    fun remove(query: String) = save(entries().filter { it != query })

    fun clear() = save(emptyList())

    private fun save(list: List<String>) {
        prefs.edit().putString(KEY, list.take(maxEntries).joinToString("\n")).apply()
    }

    private companion object {
        const val PREFS = "search_history"
        const val KEY = "entries"
    }
}
