package io.github.jcool_j.pocketil.search

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ApplicationProvider
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.VisibleMapArea
import io.github.jcool_j.pocketil.data.VisibleMapArea.Point
import io.github.jcool_j.pocketil.ui.CategoryChipsView
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.ResultsListView
import io.github.jcool_j.pocketil.ui.ResultsViewport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "he-rIL-ldrtl-mdpi")
class SearchUiTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var list: LinearLayout
    private lateinit var scroll: ResultsViewport
    private lateinit var root: FrameLayout
    private lateinit var result: ResultsListView
    private lateinit var input: EditText
    private lateinit var scope: CoroutineScope
    private lateinit var source: FakeSearch
    private lateinit var controller: SearchController
    private val restaurant = CategoryChipsView.Category("מסעדות", setOf("restaurant"))
    private val coffee = CategoryChipsView.Category("בתי קפה", setOf("cafe"))
    private val sample = Place(1, "Cafe Alma אלמה", "cafe", "ירושלים", "יפו 12A", null, null, 31.8, 35.2, 1460.0)

    @Before fun setup() {
        assumeTrue("Enable Android unit-test resources for search UI checks",
            ctx.assets.list("fonts")?.contains("heebo_regular.ttf") == true)
        SearchHistoryStore(ctx).clear()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        root = FrameLayout(ctx).apply { isFocusableInTouchMode = true; requestFocus() }
        list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll = ResultsViewport(ctx).apply { visibility = View.GONE; setContent(list) }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -2).apply { topMargin = 120 })
        result = ResultsListView(scroll, list, Fonts(ctx.assets))
        input = EditText(ctx).apply { setSingleLine() }
        root.addView(LinearLayout(ctx).apply { addView(input, LinearLayout.LayoutParams(0, 52, 1f)) })
        source = FakeSearch()
        controller = SearchController(scope, { LatLng(31.8, 35.2) }, result, source)
        controller.attach(input)
    }

    @After fun teardown() { if (::scope.isInitialized) scope.cancel() }

    @Test fun recentQueriesStayLocalOrderedAndUnique() {
        val history = SearchHistoryStore(ctx, 2)
        history.record("  CAFE\t Alma ")
        history.record("מסעדות")
        history.record(" cafe  Alma ")
        history.record("א")
        assertEquals(listOf("cafe Alma", "מסעדות"), SearchHistoryStore(ctx, 2).entries())
        history.record("ירושלים\nמרכז")
        assertEquals(listOf("ירושלים מרכז", "cafe Alma"), history.entries())
        history.remove("CAFE Alma")
        assertEquals(listOf("ירושלים מרכז"), history.entries())
        history.clear()
        assertTrue(history.entries().isEmpty())
    }

    @Test fun imeSubmitsImmediatelyAndOnlyValidQueriesEnterHistory() {
        input.requestFocus()
        assertEquals(ResultsListView.Content.MESSAGE, result.content)
        input.setText("א")
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertTrue(input.hasFocus())
        assertEquals(0, source.textCalls.size)
        input.setText("  קפה  ")
        assertEquals(0, source.textCalls.size)
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertFalse(input.hasFocus())
        assertEquals(listOf(Triple("קפה", 31.8, 35.2)), source.textCalls)
        assertEquals(listOf("קפה"), SearchHistoryStore(ctx).entries())
        assertEquals(ResultsListView.Content.SEARCH, result.content)
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertEquals(1, source.textCalls.size)
    }

    @Test fun recalledQueryRunsWithoutKeyboardAndAPlaceTapClosesResults() {
        SearchHistoryStore(ctx).record("קפה אלמה")
        input.requestFocus()
        assertEquals(ResultsListView.Content.HISTORY, result.content)
        val recent = list.getChildAt(1) as LinearLayout
        recent.getChildAt(0).performClick()
        assertEquals("קפה אלמה", input.text.toString())
        assertFalse(input.hasFocus())
        assertEquals(ResultsListView.Content.SEARCH, result.content)
        var selected: Place? = null
        lateinit var restore: () -> Unit
        val row = list.getChildAt(0)
        val calls = source.textCalls.size
        result.onPlaceSelected = { selected = it; restore = result.pauseForPlace() }
        row.performClick()
        assertEquals(sample, selected)
        assertEquals(View.GONE, scroll.visibility)
        restore()
        assertEquals(View.VISIBLE, scroll.visibility)
        assertTrue(row === list.getChildAt(0))
        assertEquals(calls, source.textCalls.size)
    }

    @Test fun lateCategoryCannotReplaceTextOrReopenDismissedPanel() {
        val pending = CompletableDeferred<List<Place>>()
        source.categories = { withContext(NonCancellable) { pending.await() } }
        controller.selectCategory(restaurant)
        assertEquals(restaurant.label, result.categoryLabel)
        assertEquals(ResultsListView.Content.LOADING, result.content)
        input.setText("קפה")
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertNull(result.categoryLabel)
        assertEquals(ResultsListView.Content.SEARCH, result.content)
        pending.complete(listOf(sample))
        assertEquals(ResultsListView.Content.SEARCH, result.content)
        val second = CompletableDeferred<List<Place>>()
        source.categories = { withContext(NonCancellable) { second.await() } }
        controller.selectCategory(coffee)
        controller.dismiss()
        second.complete(listOf(sample))
        assertEquals(ResultsListView.Content.NONE, result.content)
    }

    @Test fun missingDataCanRefreshAndEmptyCategoryKeepsItsContext() {
        source.isReady = false
        controller.selectCategory(coffee)
        assertEquals(ResultsListView.Content.MESSAGE, result.content)
        assertEquals(coffee.label, result.categoryLabel)
        assertTrue(source.categoryCalls.isEmpty())
        source.isReady = true
        source.categories = { emptyList() }
        controller.refreshActiveRequest()
        assertEquals(listOf(Triple(coffee.dbCategories, 31.8, 35.2)), source.categoryCalls)
        assertEquals(ResultsListView.Content.MESSAGE, result.content)
        assertEquals(coffee.label, result.categoryLabel)
        controller.selectCategory(null)
        assertEquals(ResultsListView.Content.NONE, result.content)
        assertNull(result.categoryLabel)
    }

    @Test fun failedCategoryCanRetryWithoutLosingSelection() {
        source.categories = { error("test query failure") }
        controller.selectCategory(coffee)
        assertEquals(ResultsListView.Content.MESSAGE, result.content)
        assertEquals(coffee.label, result.categoryLabel)
        assertEquals(2, list.childCount)
        source.categories = { listOf(sample) }
        list.getChildAt(1).performClick()
        assertEquals(ResultsListView.Content.CATEGORY, result.content)
        assertEquals(coffee.label, result.categoryLabel)
        assertEquals(2, source.categoryCalls.size)
    }

    @Test fun chipsHaveCheckableStateAndSilentResetDoesNotEmitSelection() {
        val chips = CategoryChipsView(ctx, Fonts(ctx.assets))
        chips.setCategories(listOf(restaurant, coffee))
        val row = chips.view.getChildAt(0) as LinearLayout
        val first = row.getChildAt(0) as TextView
        val second = row.getChildAt(1) as TextView
        val changes = mutableListOf<CategoryChipsView.Category?>()
        chips.onSelectionChanged = { changes.add(it) }
        first.performClick()
        assertTrue(first.isSelected)
        val node = first.createAccessibilityNodeInfo()
        assertTrue(node.isCheckable)
        assertTrue(node.isChecked)
        assertTrue(first.minHeight >= 48)
        second.performClick()
        assertFalse(first.isSelected)
        assertTrue(second.isSelected)
        second.performClick()
        assertNull(chips.selectedCategory)
        first.performClick()
        chips.setCategories(listOf(restaurant, coffee))
        assertEquals(restaurant, chips.selectedCategory)
        chips.clearSelection()
        assertEquals(listOf(restaurant, coffee, null, restaurant), changes)
    }

    @Test fun resultsCapRecalculatesWhenInputReducesAvailableHeight() {
        result.showSearchResults(List(20) { sample.copy(id = it.toLong()) })
        layout(root, 340, 680)
        assertEquals(340, scroll.height)
        layout(root, 340, 340)
        assertEquals(170, scroll.height)
        result.showMessage("אין תוצאות")
        layout(root, 340, 340)
        assertTrue(scroll.height in 1..169)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderRepresentativeStatesOnDemand() {
        val folder = System.getenv("POCKETIL_SEARCH_PREVIEWS")?.let(::File) ?: return
        folder.mkdirs()
        root.setBackgroundColor(Color.rgb(234, 242, 236))
        val chips = CategoryChipsView(ctx, Fonts(ctx.assets))
        chips.setCategories(listOf(restaurant, coffee, CategoryChipsView.Category("סופרמרקט", setOf("supermarket"))))
        root.addView(chips.view, FrameLayout.LayoutParams(-1, -2).apply { topMargin = 62 })
        val row = chips.view.getChildAt(0) as LinearLayout
        row.getChildAt(1).performClick()
        scroll.setBackgroundColor(Color.WHITE)
        fun capture(name: String) {
            layout(root, 328, 590)
            Bitmap.createBitmap(328, 590, Bitmap.Config.ARGB_8888).apply {
                root.draw(Canvas(this))
                File(folder, "$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        result.showCategoryResults(coffee.label, listOf(sample, sample.copy(id = 2, name = "בית קפה בפינת הרחוב", street = "King George 24", distanceMeters = 1820.0)))
        capture("pocketil-search-category-rtl")
        chips.view.visibility = View.GONE
        result.showHistory(listOf("ירושלים מרכז", "Cafe Alma אלמה", "02-555-1234"))
        capture("pocketil-search-history-rtl")
    }

    @Test fun addressClickUsesExplicitPointAndDoesNotFrameNearbyBusinessResults() {
        val address = AddressCandidate("יפו", "12A", "ירושלים", 31.8, 35.2)
        source.addresses = { listOf(address) }
        var centered: AddressCandidate? = null
        controller.onAddressSelected = { centered = it }
        input.setText("יפו 12A ירושלים")
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        assertEquals(ResultsListView.Content.SEARCH, result.content)
        assertTrue(result.keepCamera)
        val row = list.getChildAt(1) as LinearLayout
        assertTrue((row.getChildAt(1) as TextView).text.contains("משוער"))
        assertNull(centered)
        row.performClick()
        assertEquals(address, centered)
        assertEquals(address, source.nearAddressCalls.single())
        assertEquals(ResultsListView.Content.ON_MAP, result.content)
        assertTrue(result.keepCamera)
        assertFalse(input.hasFocus())
    }

    @Test fun addressCanOpenItsOwnDestinationWithoutANearbyBusiness() {
        for (kind in listOf(AddressSource.TAG, AddressSource.ESTIMATE)) {
            val address = AddressCandidate("המבחן", "12", "עיר דוגמה", 32.0, 34.0, kind)
            var selected: AddressCandidate? = null
            result.onAddressCard = { selected = it }
            result.showAddressChoices(listOf(address), emptyList(), "המבחן 12",
                { result.showAddressArea(it, emptyList()) }, {})
            val choice = list.getChildAt(1) as LinearLayout
            assertEquals(kind.detail, (choice.getChildAt(1) as TextView).text.toString())
            assertTrue(choice.performClick())
            assertTrue(result.keepCamera)
            val open = list.getChildAt(0) as TextView
            assertTrue(open.text.contains(kind.short))
            assertTrue(open.performClick())
            assertEquals(address, selected)
        }
    }

    @Test fun areaActionRetainsCategoryAndCancelsLateViewportResults() {
        val bounds = VisibleMapArea(listOf(Point(31.81, 35.19), Point(31.81, 35.21), Point(31.79, 35.21), Point(31.79, 35.19)))
        val center = LatLng(31.80, 35.20)
        controller.selectCategory(coffee)
        controller.onMapMoved(false)
        controller.onMapMoved(true)
        assertEquals(ResultsListView.Content.CATEGORY, result.content)
        assertEquals(coffee.label, result.categoryLabel)
        assertFalse(list.descendants.filterIsInstance<TextView>().any { it.text.contains("ממרכז האזור") })
        assertTrue(controller.canSearchArea)
        controller.searchArea(bounds, center)
        assertEquals(listOf(null to coffee.dbCategories), source.areaCalls)
        assertEquals(ResultsListView.Content.ON_MAP, result.content)
        assertTrue(list.descendants.filterIsInstance<TextView>().any { it.text.contains("ממרכז האזור") })
        assertTrue(result.keepCamera)
        assertFalse(controller.canSearchArea)
        val late = CompletableDeferred<List<Place>>()
        source.areaResults = { withContext(NonCancellable) { late.await() } }
        controller.onMapMoved(false)
        controller.onMapMoved(true)
        controller.searchArea(bounds, center)
        controller.dismiss()
        late.complete(listOf(sample))
        assertEquals(ResultsListView.Content.NONE, result.content)
        controller.onMapMoved(true)
        controller.searchArea(bounds, center)
        assertEquals(null to emptySet<String>(), source.areaCalls.last())
    }

    @Test fun onlyTheEmptyMapTapDismissesResults() {
        controller.selectCategory(coffee)
        controller.onMapMoved(false)
        assertEquals(ResultsListView.Content.CATEGORY, result.content)
        controller.onMapMoved(true)
        assertEquals(ResultsListView.Content.CATEGORY, result.content)
        assertTrue(controller.canSearchArea)
        assertTrue(controller.dismissForEmptyMapTap())
        assertEquals(ResultsListView.Content.NONE, result.content)
        assertFalse(controller.dismissForEmptyMapTap())
        controller.onMapMoved(true)
        controller.searchArea(area(), LatLng(31.80, 35.20))
        assertEquals(null to emptySet<String>(), source.areaCalls.single())
    }

    private fun area() = VisibleMapArea(listOf(Point(31.81, 35.19), Point(31.81, 35.21),
        Point(31.79, 35.21), Point(31.79, 35.19)))

    @Test fun emptyAreaAllowsAnotherGestureWithSameTextOrCategory() {
        source.areaResults = { emptyList() }
        controller.selectCategory(coffee)
        fun moveAndRetry() {
            controller.onMapMoved(false)
            controller.onMapMoved(true)
            assertTrue(controller.canSearchArea)
            controller.searchArea(area(), LatLng(31.8, 35.2))
            assertTrue(result.content.docksToMap(true))
            assertTrue(result.keepCamera)
        }
        repeat(2) { moveAndRetry() }
        assertEquals(coffee.label, result.categoryLabel)
        assertEquals(List(2) { null to coffee.dbCategories }, source.areaCalls)
        input.setText("קפה")
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        repeat(2) { moveAndRetry() }
        assertEquals(List(2) { "קפה" to emptySet<String>() }, source.areaCalls.takeLast(2))
        result.showMessage("שגיאה")
        assertFalse(result.content.docksToMap(true))
    }

    @Test fun returningToCategoryRestoresExpandedDrawerAndScrollWithoutQuery() {
        source.categories = { List(25) { sample.copy(id = it.toLong()) } }
        controller.selectCategory(coffee)
        result.setDocked(true)
        scroll.getChildAt(0).performClick()
        layout(root, 360, 640)
        val rows = scroll.getChildAt(1)
        rows.scrollTo(0, 180)
        assertTrue(rows.scrollY > 0)
        val offset = rows.scrollY
        lateinit var restore: () -> Unit
        result.onPlaceSelected = { restore = result.pauseForPlace() }
        list.getChildAt(6).performClick()
        assertEquals(View.GONE, scroll.visibility)
        layout(root, 360, 640)
        restore()
        layout(root, 360, 640)
        assertEquals(ResultsViewport.Stage.FULL, scroll.stage)
        assertEquals(offset, rows.scrollY)
        assertEquals(1, source.categoryCalls.size)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderAddressAndAreaStatesOnDemand() {
        val folder = System.getenv("POCKETIL_SEARCH_PREVIEWS")?.let(::File) ?: return
        folder.mkdirs()
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Color.rgb(234, 242, 236))
        scroll.setBackgroundColor(Color.WHITE)
        fun capture(name: String) {
            layout(root, 360, 720)
            Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888).apply {
                root.draw(Canvas(this))
                File(folder, "$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        val address = AddressCandidate("יפו", "12A", "ירושלים", 31.8, 35.2)
        result.showAddressChoices(listOf(address, address.copy(city = "חיפה")), listOf(sample), "יפו 12A", {}, {})
        capture("pocketil-address-results")
        result.showOnMap("עסקים ליד יפו 12A, ירושלים (מיקום משוער)", listOf(sample))
        capture("pocketil-address-nearby")
        result.showOnMap("בתי קפה באזור המוצג", listOf(sample), categoryLabel = "בתי קפה")
        capture("pocketil-visible-area-results")
    }

    private fun layout(view: View, width: Int, height: Int) {
        repeat(3) {
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private inner class FakeSearch : SearchSource {
        override var isReady = true
        override var isOpen = true
        override var openError: String? = null
        val textCalls = mutableListOf<Triple<String, Double, Double>>()
        val categoryCalls = mutableListOf<Triple<Set<String>, Double, Double>>()
        var categories: suspend () -> List<Place> = { listOf(sample) }
        var addresses: suspend () -> List<AddressCandidate> = { emptyList() }
        val nearAddressCalls = mutableListOf<AddressCandidate>()
        val areaCalls = mutableListOf<Pair<String?, Set<String>>>()
        var areaResults: suspend () -> List<Place> = { listOf(sample) }
        override suspend fun addresses(query: String, lat: Double, lon: Double) = addresses()
        override suspend fun nearAddress(address: AddressCandidate): List<Place> {
            nearAddressCalls += address
            return listOf(sample)
        }
        override suspend fun inArea(area: VisibleMapArea, lat: Double, lon: Double, query: String?, categories: Set<String>): List<Place> {
            areaCalls += query to categories
            return areaResults()
        }
        override suspend fun search(query: String, lat: Double, lon: Double, limit: Int): List<Place> {
            textCalls.add(Triple(query, lat, lon))
            return listOf(sample)
        }
        override suspend fun byCategory(categories: Set<String>, lat: Double, lon: Double, limit: Int): List<Place> {
            categoryCalls.add(Triple(categories, lat, lon))
            return this.categories()
        }
    }
}
