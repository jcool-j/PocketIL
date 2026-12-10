package io.github.jcool_j.pocketil.search

/** Fallback spellings of a search query, tried in order when the literal query
 *  finds nothing: cleaned text, keyboard-layout swap (Hebrew typed on an English
 *  keyboard and the reverse), then a shortened last word for small typos. */
object QueryVariants {

    // Standard Israeli layout, indexed by the English key at the same position.
    private val enToHe: Map<Char, Char> = mapOf(
        'q' to '/', 'w' to '\'', 'e' to 'ק', 'r' to 'ר', 't' to 'א', 'y' to 'ט', 'u' to 'ו', 'i' to 'ן',
        'o' to 'ם', 'p' to 'פ', 'a' to 'ש', 's' to 'ד', 'd' to 'ג', 'f' to 'כ', 'g' to 'ע', 'h' to 'י',
        'j' to 'ח', 'k' to 'ל', 'l' to 'ך', ';' to 'ף', 'z' to 'ז', 'x' to 'ס', 'c' to 'ב', 'v' to 'ה',
        'b' to 'נ', 'n' to 'מ', 'm' to 'צ', ',' to 'ת', '.' to 'ץ',
    )
    private val heToEn: Map<Char, Char> = enToHe.entries.associate { (k, v) -> v to k }

    private val marks = Regex("[\\u0591-\\u05C7]")           // nikud and cantillation
    private val quoteLike = Regex("[\"״“”„‟]")
    private val apostropheLike = Regex("[’‘׳`´]")
    private val spaces = Regex("\\s+")

    /** Cleans without changing meaning: nikud, typographic quotes, extra spaces. */
    fun clean(q: String): String = q
        .replace(marks, "")
        .replace(apostropheLike, "'")
        .replace(quoteLike, "")
        .replace(spaces, " ")
        .trim()

    private fun isHebrew(c: Char) = c in '\u05D0'..'\u05EA'

    /** Maps a layout-mismatched word, or null when it cannot be one. */
    fun swapLayout(word: String): String? {
        if (word.isEmpty()) return null
        val lower = word.lowercase()
        if (lower.all { it in enToHe && enToHe[it] != '/' }) {
            return lower.map { enToHe.getValue(it) }.joinToString("")
        }
        if (word.all { isHebrew(it) && it in heToEn }) return word.map { heToEn.getValue(it) }.joinToString("")
        return null
    }

    /** Ordered distinct variants, never including the blank query. The literal
     *  query is first so a good match is never replaced. */
    fun variants(query: String): List<String> {
        val out = linkedSetOf<String>()
        val raw = query.trim()
        if (raw.isEmpty()) return emptyList()
        out += raw
        val cleaned = clean(raw)
        if (cleaned.isNotEmpty()) out += cleaned
        val words = cleaned.split(' ').filter { it.isNotEmpty() }
        val swapped = words.map { swapLayout(it) }
        if (swapped.isNotEmpty() && swapped.all { it != null }) out += swapped.joinToString(" ")
        // Typo guard: drop the last one or two letters of the last word (prefix search still matches).
        val last = words.lastOrNull()
        if (last != null && last.length >= 5) {
            out += (words.dropLast(1) + last.dropLast(1)).joinToString(" ")
            if (last.length >= 6) out += (words.dropLast(1) + last.dropLast(2)).joinToString(" ")
        }
        return out.toList()
    }
}
