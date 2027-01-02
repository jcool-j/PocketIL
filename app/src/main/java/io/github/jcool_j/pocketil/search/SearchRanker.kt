package io.github.jcool_j.pocketil.search

import io.github.jcool_j.pocketil.data.Place

/**
 * Ranks a pool of FTS matches for the suggestions list (report stage 4,
 * finding 2.1): match-quality tiers first, distance inside each tier, so a
 * common term can no longer hide the nearest exact/prefix match behind a
 * far weak match.
 *
 * Tiers:
 *   0 - name equals the query (after normalization)
 *   1 - name starts with the query
 *   2 - every query word prefixes some name word
 *   3 - name contains the query
 *   4 - any other FTS hit (e.g. matched on category or address text)
 *
 * Normalization strips Hebrew niqqud and unifies case/whitespace, so typed
 * queries match DB content regardless of vowel marks or spacing.
 */
object SearchRanker {

    private val NIQQUD = Regex("[\\u0591-\\u05C7]")
    private val SPACES = Regex("\\s+")

    fun normalize(s: String): String =
        NIQQUD.replace(s, "").lowercase().trim().replace(SPACES, " ")

    fun rank(pool: List<Place>, query: String, limit: Int): List<Place> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        val words = q.split(' ')
        // Normalization is substantially dearer than comparing two numbers.
        // Compute each unique candidate's tier once, keeping stable order on ties.
        val unique = pool.distinctBy { it.id }
        val scored = unique.map { Ranked(it, tier(it, q, words)) }
        return scored.sortedWith(compareBy({ it.tier }, { it.place.distanceMeters }))
            .take(limit).map { it.place }
    }

    private class Ranked(val place: Place, val tier: Int)

    private fun tier(p: Place, q: String, words: List<String>): Int {
        val name = normalize(p.name)
        return when {
            name == q -> 0
            name.startsWith(q) -> 1
            wordsMatch(name, words) -> 2
            name.contains(q) -> 3
            else -> 4
        }
    }

    /** Every query word prefixes some word of the name ("סופר שף" matches
     * "סופר שף רמת גן" even though the full string is not a prefix). */
    private fun wordsMatch(name: String, words: List<String>): Boolean {
        val nameWords = name.split(' ')
        return words.all { w -> nameWords.any { it.startsWith(w) } }
    }
}
