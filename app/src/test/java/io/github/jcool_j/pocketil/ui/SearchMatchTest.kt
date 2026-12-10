package io.github.jcool_j.pocketil.ui

import android.text.Spanned
import android.text.style.StyleSpan
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SearchMatchTest {
    @Test fun highlightsLiteralHebrewAndLatinMatchesWithoutChangingText() {
        val label = "קפה Cafe בשדרה 104"
        val result = matchHighlighter("קפה CAFE 10")(label) as Spanned
        assertEquals(label, result.toString())
        val parts = result.getSpans(0, result.length, StyleSpan::class.java)
            .map { result.subSequence(result.getSpanStart(it), result.getSpanEnd(it)).toString() }
        assertEquals(listOf("קפה", "Cafe", "10"), parts)
    }

    @Test fun unmatchedCorrectionLeavesTextUnchanged() {
        assertEquals("בתי קפה", matchHighlighter("efv")("בתי קפה"))
    }
}
