package io.github.jcool_j.pocketil.search

import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Query side of search (report stage 4): pulls a wide candidate pool from
 * the FTS index off the main thread and re-ranks it with [SearchRanker], so
 * the suggestions list shows the best text matches first and then the
 * nearest ones. Wraps [DirectoryDb] without changing it.
 */
class SearchRepository(private val directory: DirectoryDb) {

    val isReady: Boolean get() = directory.isReady

    /** Why the db failed to open (device SQLite problem), or null when fine. */
    val openError: String? get() = directory.openError

    /**
     * A pool wider than [limit] is fetched first, so ranking never trims
     * good matches before scoring them.
     */
    suspend fun search(query: String, lat: Double, lon: Double, limit: Int = DEFAULT_LIMIT): List<Place> =
        withContext(Dispatchers.IO) {
            val pool = directory.search(query, lat, lon, limit = POOL_SIZE)
            SearchRanker.rank(pool, query, limit)
        }

    /** Nearest places in one of the given stored category ids (category chips,
     * report stage 3). Distance-ordered, no text ranking involved. */
    suspend fun byCategory(categories: Set<String>, lat: Double, lon: Double,
                           limit: Int = CATEGORY_LIMIT): List<Place> =
        withContext(Dispatchers.IO) {
            directory.nearbyCategories(categories, lat, lon, limit = limit)
        }

    private companion object {
        const val CATEGORY_LIMIT = 30
        const val DEFAULT_LIMIT = 20
        const val POOL_SIZE = 100
    }
}
