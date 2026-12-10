package io.github.jcool_j.pocketil.search

import org.junit.Assert.*
import org.junit.Test

class QueryVariantsTest {
    @Test fun literalFirstAndBlankEmpty() {
        assertEquals("קפה", QueryVariants.variants("קפה").first())
        assertTrue(QueryVariants.variants("   ").isEmpty())
    }
    @Test fun hebrewTypedOnEnglishKeyboard() {
        assertEquals("שלום", QueryVariants.swapLayout("akuo"))
        assertTrue("שלום" in QueryVariants.variants("akuo"))
        assertTrue("שלום עולם" in QueryVariants.variants("akuo guko"))
    }
    @Test fun englishTypedOnHebrewKeyboard() {
        assertEquals("cafe", QueryVariants.swapLayout("בשכק"))
        assertTrue("cafe" in QueryVariants.variants("בשכק"))
    }
    @Test fun mixedScriptIsNotSwapped() {
        assertNull(QueryVariants.swapLayout("cafe אלמה"))
        assertFalse(QueryVariants.variants("Cafe אלמה").any { it.any { c -> c == '/' } })
    }
    @Test fun nikudAndQuotesRemoved() {
        assertEquals("שלום", QueryVariants.clean("שָׁלוֹם"))
        assertEquals("מבשרת ציון", QueryVariants.clean("  מבשרת   ציון "))
        assertEquals("תא", QueryVariants.clean("ת\"א"))
        assertEquals("ג'ירף", QueryVariants.clean("ג׳ירף"))
    }
    @Test fun typoFallbacksShortenLastWordOnly() {
        val v = QueryVariants.variants("מסעדת")
        assertTrue("מסעד" in v)
        assertFalse(QueryVariants.variants("קפה").any { it.length < 3 })
    }
    @Test fun noDuplicates() {
        val v = QueryVariants.variants("קפה")
        assertEquals(v.size, v.toSet().size)
    }
}
