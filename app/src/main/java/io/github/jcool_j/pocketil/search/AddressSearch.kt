package io.github.jcool_j.pocketil.search

import kotlin.math.abs

/** A tagged house number can be attached to a building centroid. */
internal enum class AddressSource(val detail: String, val short: String) {
    TAG("מספר בית מדויק לפי תג במפה · הכניסה לא אומתה", "מספר בית ממופה"),
    BUSINESS("מיקום משוער לפי מאגר העסקים", "מיקום משוער"),
    ESTIMATE("מיקום משוער בין מספרי בתים ממופים", "מספר בית משוער"),
    STREET("מיקום משוער לאורך הרחוב", "מיקום משוער")
}

internal data class AddressCandidate(
    val street: String, val number: String?, val city: String?, val lat: Double, val lon: Double,
    val source: AddressSource = AddressSource.BUSINESS,
) {
    val label: String get() = listOfNotNull(listOfNotNull(street, number).joinToString(" "), city).joinToString(", ")
}

internal object AddressSearch {
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val marks = Regex("[\\u0591-\\u05BD\\u05BF\\u05C1-\\u05C2\\u05C4-\\u05C5\\u05C7]")
    private val quotes = Regex("[\"״'׳]")
    private val number = Regex("[0-9]{1,4}[א-תa-zA-Z]?(?:[/\\-][0-9]{1,4}[א-תa-zA-Z]?)?")
    private val part = "(?:^|\\s)(${number.pattern})(?=\\s|$)"
    private val separateNumber = Regex(part)
    private val prefix = Regex("^(?:רחוב\\s+|רח['׳.]?\\s+|street\\s+|st\\.\\s+)", RegexOption.IGNORE_CASE)

    internal data class Query(val terms: List<String>, val number: String?)
    internal data class Row(val street: String, val number: String?, val city: String?, val lat: Double, val lon: Double,
                            val source: AddressSource = AddressSource.BUSINESS)

    fun parse(raw: String): Query? {
        if (raw.length > 160) return null
        val canonical = prefix.replace(raw.trim(), "").replace(',', ' ').trim()
        val match = separateNumber.findAll(canonical).lastOrNull()
        val house = match?.groupValues?.get(1)?.lowercase()
        val text = if (match == null) canonical else canonical.replaceRange(match.range, " ")
        val terms = tokens(text)
        if (terms.none { t -> t.any(Char::isLetter) } || terms.size > 8 || terms.sumOf(String::length) < 2) return null
        return Query(terms, house)
    }

    fun tokens(text: String): List<String> = words.findAll(text
        .replace(marks, "").replace(quotes, "").lowercase()).map { it.value }.toList()

    fun rank(query: Query, rows: List<Row>, lat: Double, lon: Double, limit: Int): List<AddressCandidate> {
        data class Match(val item: AddressCandidate, val quality: Int, val distance: Double)
        return rows.asSequence().mapNotNull { row ->
            val city = row.city?.trim()?.takeIf(String::isNotEmpty)
            var street = prefix.replace(row.street.trim(), "").substringBefore(',').trim()
            var house = row.number?.trim()?.takeIf { number.matches(it) }
            // Overture rows may put the number in the freeform street field.
            // Only infer a number at an edge, and never remove a number from a
            // structured street when the pack already provides a house field.
            if (house == null) {
                val candidates = separateNumber.findAll(street).toList()
                val edge = candidates.singleOrNull()?.takeIf {
                    it.range.first == 0 || it.range.last == street.lastIndex
                }
                if (edge != null) {
                    house = edge.groupValues[1]
                    street = street.replaceRange(edge.range, "").trim()
                }
            }
            if (query.number != null && !query.number.equals(house, ignoreCase = true)) return@mapNotNull null
            val streetWords = tokens(street)
            val cityWords = tokens(city.orEmpty())
            val addressWords = streetWords + cityWords
            if (streetWords.isEmpty() || query.terms.none { t -> streetWords.any { it.startsWith(t) } } ||
                query.terms.any { t -> addressWords.none { it.startsWith(t) } }) return@mapNotNull null
            val source = if (query.number == null) AddressSource.STREET else row.source
            val item = AddressCandidate(street, house.takeIf { query.number != null }, city, row.lat, row.lon, source)
            val exact = query.terms.count { it in streetWords || it in cityWords }
            val dist = abs(row.lat - lat) * 1.2 + abs(row.lon - lon)
            Match(item, exact, dist)
        }.sortedWith(compareByDescending<Match> { it.quality }.thenBy { it.item.source }.thenBy { it.distance }
            .thenBy { it.item.label })
            .distinctBy { tokens(it.item.street) to (it.item.number?.lowercase() to tokens(it.item.city.orEmpty())) }
            .take(limit).map { it.item }.toList()
    }
}
