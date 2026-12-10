package io.github.jcool_j.pocketil.places

import org.junit.Assert.*
import org.junit.Test

class CategoryLabelsTest {
    @Test fun knownAndCompound() {
        assertEquals("מסעדה", CategoryLabels.label("restaurant"))
        assertEquals("מסעדה", CategoryLabels.label("Thai_Restaurant"))
        assertEquals("חנות", CategoryLabels.label("toy_store"))
    }
    @Test fun neverEnglish() {
        assertNull(CategoryLabels.label("zzz_unknown"))
        assertNull(CategoryLabels.label(null))
        assertNull(CategoryLabels.label("  "))
    }
}
