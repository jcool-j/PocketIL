package io.github.jcool_j.pocketil.ui

import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.ui.ResultOptions.Option
import org.junit.Assert.*
import org.junit.Test

class ResultOptionsTest {
    private val first = Place(1, "סופר", "supermarket", null, null, "03", null, 32.0, 34.0, 240.0)
    private val second = first.copy(id = 2, phone = " ", openingHours = "Mo-Fr 09:00-18:00", distanceMeters = 80.0)
    private val third = first.copy(id = 3, phone = "555", openingHours = "בתיאום", distanceMeters = Double.NaN)

    @Test fun controlsOnlyExistForUsefulLocalChoices() {
        assertTrue(ResultOptions(emptyList()).available.isEmpty())
        val same = ResultOptions(listOf(first, first.copy(phone = "01")))
        assertTrue(same.available.isEmpty())
        same.toggle(Option.PHONE)
        assertFalse(same.active)
        assertEquals(listOf(Option.PHONE, Option.HOURS), ResultOptions(listOf(second, first)).available)
    }

    @Test fun combinedOptionsHandleUnknownDistancesAndRestoreRelevance() {
        val order = listOf(first, third, second)
        val options = ResultOptions(order)
        options.toggle(Option.DISTANCE)
        assertEquals(listOf(second, first, third), options.rows())
        options.toggle(Option.PHONE)
        assertEquals(listOf(first, third), options.rows())
        options.toggle(Option.HOURS)
        assertEquals(listOf(third), options.rows())
        options.available.forEach { options.toggle(it) }
        assertSame(order, options.rows())
    }

    @Test fun disjointFieldsCanBeRestoredWithoutAnotherQuery() {
        val options = ResultOptions(listOf(first, second))
        options.toggle(Option.PHONE)
        options.toggle(Option.HOURS)
        assertTrue(options.rows().isEmpty())
        options.toggle(Option.PHONE)
        assertEquals(listOf(second), options.rows())
    }
}
