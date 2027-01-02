package io.github.jcool_j.pocketil.places

import io.github.jcool_j.pocketil.data.Geo
import io.github.jcool_j.pocketil.data.Place

// Older directories and saved places may contain source placeholders.
private val missingHours = setOf("", "?", "-", "—", "n/a", "na", "none", "null", "unknown", "no data",
    "לא ידוע", "לא ידועות", "לא זמין", "אין מידע", "אין נתונים")
internal fun Place.listedHours() = openingHours?.trim()?.takeUnless { it.lowercase() in missingHours }

internal class PlaceDetails(place: Place, distanceMeters: Double? = null) {
    val name = place.name.trim().ifEmpty { "מקום ללא שם" }
    val address = listOfNotNull(place.street.present(), place.city.present()).distinct()
        .joinToString(", ").ifEmpty { null }
    val category = CategoryLabels.label(place.category.present())
    val phone = place.phone.present()
    val hours = place.listedHours()?.let(::formatHours)
    // Google-style peek line: "קטגוריה · מרחק" when a reference point is
    // known (the address keeps its own detail row below); otherwise fall
    // back to "קטגוריה · כתובת".
    val subtitle = if (distanceMeters != null)
        listOfNotNull(category, Geo.distanceText(distanceMeters)).joinToString(" · ")
            .ifEmpty { "אין סיווג במאגר" }
    else
        listOfNotNull(category, address).joinToString(" · ")
            .ifEmpty { "אין סיווג או כתובת במאגר" }

    private fun String?.present(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    // Translate only simple OSM intervals. Preserve source text for holidays, comments or other rules.
    private fun formatHours(value: String): String {
        if (value == "24/7") return "24 שעות ביממה, כל השבוע"
        return value.split(';').map { rule ->
            val (days, intervals) = simpleHours.matchEntire(rule.trim())?.destructured ?: return value
            val friendlyDays = days.split(',').joinToString(", ") { group ->
                group.trim().split('-').joinToString("–") { day -> dayLabels.getValue(day) }
            }
            val times = intervals.split(',').joinToString(", ") { range ->
                "\u2066${range.trim().replace('-', '–')}\u2069"
            }
            "$friendlyDays: $times"
        }.joinToString("\n")
    }

    companion object {
        private val dayLabels = mapOf("Su" to "א׳", "Mo" to "ב׳", "Tu" to "ג׳", "We" to "ד׳",
            "Th" to "ה׳", "Fr" to "ו׳", "Sa" to "שבת")
        private val day = dayLabels.keys.joinToString("|", "(?:", ")")
        private val dayGroup = "$day(?:-$day)?"
        private const val interval = "[0-9]{2}:[0-9]{2}-[0-9]{2}:[0-9]{2}"
        private val simpleHours = Regex("($dayGroup(?:, *$dayGroup)*) +($interval(?:, *$interval)*)")

    }
}
