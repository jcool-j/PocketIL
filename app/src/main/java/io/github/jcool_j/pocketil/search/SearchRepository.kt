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

    /**
     * A pool wider than [limit] is fetched first, so ranking never trims
     * good matches before scoring them.
     */
    suspend fun search(query: String, lat: Double, lon: Double, limit: Int = DEFAULT_LIMIT): List<Place> =
        withContext(Dispatchers.IO) {
            val pool = directory.search(query, lat, lon, limit = POOL_SIZE)
            SearchRanker.rank(pool, query, limit)
        }

    private companion object {
        const val DEFAULT_LIMIT = 20
        const val POOL_SIZE = 100
    }
}
