package io.github.jcool_j.pocketil.search

import io.github.jcool_j.pocketil.data.Place
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for the stage-4 ranking strategy (report finding 2.1):
 * match-quality tiers first, distance inside a tier.
 *
 * Requires `testImplementation("junit:junit:4.13.2")` in app/build.gradle.kts
 * (wiring owned by the MainActivity agent; verified locally with a temporary
 * dependency before commit).
 */
class SearchRankerTest {

    private fun place(id: Long, name: String, distanceMeters: Double, category: String? = null) =
        Place(id, name, category, null, null, null, null, 32.0, 34.8, distanceMeters)

    @Test
    fun `exact match beats prefix match regardless of distance`() {
        val ranked = SearchRanker.rank(
            listOf(
                place(1, "סופר פארם חיפה", 100.0),
                place(2, "סופר פארם", 5000.0),
            ), "סופר פארם", 10
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
    }

    @Test
    fun `prefix match beats weak contains match even when farther`() {
        val ranked = SearchRanker.rank(
            listOf(
                place(1, "הסופר של דוד", 50.0),
                place(2, "סופר דוד", 3000.0),
            ), "סופר דוד", 10
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
    }

    @Test
    fun `distance breaks ties inside a tier`() {
        val ranked = SearchRanker.rank(
            listOf(
                place(1, "קפה גג", 900.0),
                place(2, "קפה הלל", 100.0),
            ), "קפה", 10
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
    }

    @Test
    fun `multi word query matches on word prefixes`() {
        val ranked = SearchRanker.rank(
            listOf(
                place(1, "מסעדת הים", 10.0),
                place(2, "סופר שף רמת גן", 800.0),
            ), "סופר שף", 10
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.id })
    }

    @Test
    fun `niqqud in the query is ignored`() {
        val ranked = SearchRanker.rank(
            listOf(place(1, "שוק הכרמל", 100.0)),
            "שׁוֹק", 10
        )
        assertEquals(listOf(1L), ranked.map { it.id })
    }

    @Test
    fun `niqqud in the place name is ignored`() {
        val ranked = SearchRanker.rank(
            listOf(place(1, "שׁוֹק הכרמל", 100.0)),
            "שוק", 10
        )
        assertEquals(listOf(1L), ranked.map { it.id })
    }

    @Test
    fun `extra whitespace and case do not change the tier`() {
        val ranked = SearchRanker.rank(
            listOf(place(1, "Pizza Hut", 100.0), place(2, "פיצה", 50.0)),
            "  pizza   hut ", 10
        )
        assertEquals(1L, ranked.first().id)
    }

    @Test
    fun `limit is applied after ranking`() {
        val pool = (1L..50L).map { place(it, "סניף $it", it * 100.0) }
        val ranked = SearchRanker.rank(pool, "סניף", 5)
        assertEquals(5, ranked.size)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), ranked.map { it.id })
    }

    @Test
    fun `duplicate ids are removed`() {
        val ranked = SearchRanker.rank(
            listOf(place(1, "קפה", 100.0), place(1, "קפה", 100.0)),
            "קפה", 10
        )
        assertEquals(1, ranked.size)
    }

    @Test
    fun `blank query returns nothing`() {
        assertEquals(emptyList<Place>(), SearchRanker.rank(listOf(place(1, "קפה", 1.0)), "  ", 10))
    }

    @Test fun denseResultsPreserveTiesAndIgnoreLaterDuplicateRows() {
        val pool = List(100) { place(it.toLong(), if (it % 2 == 0) "בית קפה" else "קָפֶה", 50.0) } +
            listOf(place(0, "קפה", 0.0), place(3, "קפה", 0.0))
        assertEquals((1L..39L step 2).toList(), SearchRanker.rank(pool, "קפה", 20).map { it.id })
    }
}
