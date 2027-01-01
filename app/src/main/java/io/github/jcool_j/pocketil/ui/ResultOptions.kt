package io.github.jcool_j.pocketil.ui

import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.places.listedHours

/** Operates only on the local rows already returned by one search. Unknown
 * hours never imply a closed business, and listed hours do not imply open now. */
internal class ResultOptions(private val original: List<Place>) {
    enum class Option(val label: String) {
        DISTANCE("מיון לפי מרחק"),
        PHONE("עם טלפון"),
        HOURS("עם שעות פתיחה"),
    }

    val available = buildList {
        if (original.zipWithNext().any { (a, b) -> distance(a) > distance(b) }) add(Option.DISTANCE)
        if (original.any { !it.phone.isNullOrBlank() } && original.any { it.phone.isNullOrBlank() }) add(Option.PHONE)
        if (original.any { it.listedHours() != null } && original.any { it.listedHours() == null }) add(Option.HOURS)
    }
    private val selected = mutableSetOf<Option>()
    val active get() = selected.isNotEmpty()
    fun checked(option: Option): Boolean = option in selected
    fun toggle(option: Option) {
        if (option in available && !selected.remove(option)) selected.add(option)
    }

    fun rows(): List<Place> {
        if (!active) return original
        val visible = original.filter {
            (!checked(Option.PHONE) || !it.phone.isNullOrBlank()) &&
                (!checked(Option.HOURS) || it.listedHours() != null)
        }
        return if (checked(Option.DISTANCE)) visible.sortedBy(::distance) else visible
    }

    private fun distance(place: Place) =
        place.distanceMeters.takeIf { it >= 0 && it.isFinite() } ?: Double.POSITIVE_INFINITY
}
