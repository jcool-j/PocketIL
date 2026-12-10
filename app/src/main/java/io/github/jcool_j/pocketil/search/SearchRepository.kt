package io.github.jcool_j.pocketil.search

import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface SearchSource {
    val isReady: Boolean
    val isOpen: Boolean
    val openError: String?
    suspend fun search(query: String, lat: Double, lon: Double, limit: Int = 20): List<Place>
    suspend fun byCategory(categories: Set<String>, lat: Double, lon: Double, limit: Int = 30): List<Place>
}

/**
 * Query side of search (report stage 4): pulls a wide candidate pool from
 * the FTS index off the main thread and re-ranks it with [SearchRanker], so
 * the suggestions list shows the best text matches first and then the
 * nearest ones. Wraps [DirectoryDb] without changing it.
 */
class SearchRepository(private val directory: DirectoryDb) : SearchSource {

    override val isReady: Boolean get() = directory.isReady
    override val isOpen: Boolean get() = directory.isOpen

    /** Why the db failed to open (device SQLite problem), or null when fine. */
    override val openError: String? get() = directory.openError

    /**
     * A pool wider than [limit] is fetched first, so ranking never trims
     * good matches before scoring them.
     */
    override suspend fun search(query: String, lat: Double, lon: Double, limit: Int): List<Place> =
        withContext(Dispatchers.IO) {
            // Literal query first; only when it finds nothing try cleaned, layout-swapped
            // and shortened variants (see QueryVariants).
            var used = query
            var pool = emptyList<Place>()
            for (v in QueryVariants.variants(query)) {
                pool = directory.search(v, lat, lon, limit = POOL_SIZE)
                if (pool.isNotEmpty()) { used = v; break }
            }
            SearchRanker.rank(pool, used, limit)
        }

    /** Nearest places in one of the given stored category ids (category chips,
     * report stage 3). Distance-ordered, no text ranking involved. */
    override suspend fun byCategory(categories: Set<String>, lat: Double, lon: Double,
                                    limit: Int): List<Place> =
        withContext(Dispatchers.IO) {
            directory.nearbyCategories(categories, lat, lon, limit = limit)
        }

    private companion object {
        const val POOL_SIZE = 100
    }
}
