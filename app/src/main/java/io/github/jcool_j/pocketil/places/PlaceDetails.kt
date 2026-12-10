package io.github.jcool_j.pocketil.places

import io.github.jcool_j.pocketil.data.Place

internal class PlaceDetails(place: Place) {
    val name = place.name.trim().ifEmpty { "מקום ללא שם" }
    val address = listOfNotNull(place.street.present(), place.city.present()).distinct()
        .joinToString(", ").ifEmpty { null }
    val category = place.category.present()?.let { label ->
        categoryLabels[label] ?: label.replace('_', ' ')
    }
    val phone = place.phone.present()
    val hours = place.openingHours.present()?.let(::formatHours)
    val subtitle = listOfNotNull(category, address).joinToString(" · ")
        .ifEmpty { "אין סיווג או כתובת במאגר" }

    private fun String?.present(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    // Translate only simple OSM intervals. Preserve source text for holidays, comments or other rules.
    private fun formatHours(value: String): String {
        if (value == "24/7") return "פתוח 24 שעות ביממה"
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

        private val categoryLabels = mapOf(
            "restaurant" to "מסעדה", "casual_eatery" to "מסעדה",
            "cafe" to "בית קפה", "coffee_shop" to "בית קפה",
            "gas_station" to "תחנת דלק", "fuel" to "תחנת דלק", "gas" to "תחנת דלק",
            "fueling_station" to "תחנת דלק", "hotel" to "בית מלון",
            "supermarket" to "סופרמרקט", "grocery" to "מכולת", "greengrocer" to "ירקן",
            "pharmacy" to "בית מרקחת", "pharmacy_and_drug_store" to "בית מרקחת",
            "bank" to "בנק", "bank_or_credit_union" to "בנק", "atm" to "כספומט",
            "parking" to "חניה", "parking_entrance" to "כניסה לחניה",
            "shopping_mall" to "קניון", "mall" to "קניון", "beach" to "חוף",
        )
    }
}
