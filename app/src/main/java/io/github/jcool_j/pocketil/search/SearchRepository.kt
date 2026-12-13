package io.github.jcool_j.pocketil.search

import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.VisibleMapArea
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface SearchSource {
    val isReady: Boolean
    val isOpen: Boolean
    val openError: String?
    suspend fun search(query: String, lat: Double, lon: Double, limit: Int = 20): List<Place>
    suspend fun byCategory(categories: Set<String>, lat: Double, lon: Double, limit: Int = 30): List<Place>
    suspend fun addresses(query: String, lat: Double, lon: Double): List<AddressCandidate> = emptyList()
    suspend fun nearAddress(address: AddressCandidate): List<Place> = emptyList()
    suspend fun inArea(area: VisibleMapArea, lat: Double, lon: Double, query: String?, categories: Set<String>): List<Place> = emptyList()
}

/**
 * Query side of search (report stage 4): pulls a wide candidate pool from
 * the FTS index off the main thread and re-ranks it with [SearchRanker], so
 * the suggestions list shows the best text matches first and then the
 * nearest ones. Wraps [DirectoryDb] without changing it.
 */
internal class SearchRepository(private val directory: DirectoryDb) : SearchSource {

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

    override suspend fun addresses(query: String, lat: Double, lon: Double) =
        withContext(Dispatchers.IO) { directory.addresses(query, lat, lon) }

    override suspend fun nearAddress(address: AddressCandidate) = withContext(Dispatchers.IO) {
        directory.nearby(address.lat, address.lon, radiusMeters = 500.0, limit = 30)
    }

    override suspend fun inArea(area: VisibleMapArea, lat: Double, lon: Double, query: String?,
                                categories: Set<String>): List<Place> = withContext(Dispatchers.IO) {
        for (variant in query?.let(QueryVariants::variants) ?: listOf(null)) {
            ensureActive()
            val found = directory.searchVisible(area, lat, lon, variant, categories, limit = 30, checkActive = { ensureActive() })
            if (found.isNotEmpty()) return@withContext found
        }
        emptyList()
    }

    private companion object {
        const val POOL_SIZE = 100
    }
}
