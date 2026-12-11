package io.github.jcool_j.pocketil

import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.ui.CategoryChipsView
import io.github.jcool_j.pocketil.ui.Fonts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The trailing "עוד" action chip: appended when onMore is set, fires the
 * callback, and never becomes a selected category. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoreCategoriesChipTest {

    private fun chipsView(withMore: Boolean): Pair<CategoryChipsView, IntArray> {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val fonts = Fonts(ctx.assets)
        val chips = CategoryChipsView(ctx, fonts)
        val taps = IntArray(1)
        if (withMore) {
            chips.moreIconRes = R.drawable.ic_expand_more_24
            chips.onMore = { taps[0]++ }
        }
        chips.setCategories(listOf(
            CategoryChipsView.Category("מסעדות", setOf("restaurant")),
            CategoryChipsView.Category("קפה", setOf("cafe")),
        ))
        return chips to taps
    }

    private fun row(chips: CategoryChipsView) =
        (chips.view.getChildAt(0) as LinearLayout)

    @Test
    fun moreChipAppendedAfterCategories() {
        val (chips, _) = chipsView(withMore = true)
        val row = row(chips)
        assertEquals(3, row.childCount)
        val more = row.getChildAt(2) as TextView
        assertEquals("עוד", more.text.toString())
        assertEquals("עוד קטגוריות", more.contentDescription.toString())
    }

    @Test
    fun noMoreChipWithoutCallback() {
        val (chips, _) = chipsView(withMore = false)
        assertEquals(2, row(chips).childCount)
    }

    @Test
    fun moreChipFiresCallbackWithoutSelecting() {
        val (chips, taps) = chipsView(withMore = true)
        row(chips).getChildAt(2).performClick()
        assertEquals(1, taps[0])
        assertNull(chips.selectedCategory)
    }

    @Test
    fun moreChipDoesNotDisturbCategorySelection() {
        val (chips, taps) = chipsView(withMore = true)
        val row = row(chips)
        row.getChildAt(0).performClick()
        assertEquals("מסעדות", chips.selectedCategory?.label)
        row.getChildAt(2).performClick()
        assertEquals(1, taps[0])
        assertEquals("מסעדות", chips.selectedCategory?.label)
        assertTrue(row.getChildAt(0).isSelected)
    }
}
