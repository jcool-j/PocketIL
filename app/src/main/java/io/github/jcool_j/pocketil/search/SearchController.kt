package io.github.jcool_j.pocketil.search

import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.jcool_j.pocketil.CrashReporter
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.VisibleMapArea
import io.github.jcool_j.pocketil.ui.CategoryChipsView
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.ResultsListView
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.ripple
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.maplibre.android.geometry.LatLng

/** Coordinates one text or category search at a time. All methods run on the UI thread. */
class SearchController internal constructor(
    private val scope: CoroutineScope,
    private val refPoint: () -> LatLng,
    private val resultsView: ResultsListView,
    private val repository: SearchSource,
) {
    constructor(scope: CoroutineScope, directory: DirectoryDb, refPoint: () -> LatLng, resultsView: ResultsListView) :
        this(scope, refPoint, resultsView, SearchRepository(directory))

    private sealed interface Request {
        data class Text(val query: String) : Request
        data class Category(val value: CategoryChipsView.Category) : Request
        data class Address(val value: AddressCandidate) : Request
        data class Area(val filter: Request?, val area: VisibleMapArea, val center: LatLng) : Request
    }

    private var activeRequest: Request? = null
    private var searchJob: Job? = null
    private var requestId = 0L
    private var history: SearchHistoryStore? = null
    private var searchBox: EditText? = null
    private var clearButton: View? = null
    private var updatingText = false
    private var mapFilter: Request? = null

    internal var onAddressSelected: ((AddressCandidate) -> Unit)? = null
    internal var onAreaActionVisibility: (() -> Unit)? = null
    private var moved = false
    internal val showingAddress get() = activeRequest is Request.Address
    internal val canSearchArea get() = moved && repository.isOpen && searchBox?.hasFocus() != true

    /** A confirmed tap on empty map space dismisses search, not a pan or pinch. */
    internal fun dismissForEmptyMapTap(): Boolean {
        if (resultsView.content == ResultsListView.Content.NONE && searchBox?.hasFocus() != true) return false
        dismiss()
        return true
    }

    internal fun onMapMoved(searchable: Boolean) {
        moved = searchable
        onAreaActionVisibility?.invoke()
    }

    internal fun searchArea(area: VisibleMapArea, center: LatLng) {
        if (!area.searchable || !canSearchArea) return
        hideKeyboard()
        onMapMoved(false)
        runSearch(Request.Area(mapFilter, area, center))
    }

    /** Lets the shell swap the search bar's leading icon (magnifier <-> back
     * arrow, Google-style) when the box gains or loses focus. */
    var onFocusChanged: ((Boolean) -> Unit)? = null

    fun attach(searchBox: EditText) {
        check(this.searchBox == null) { "SearchController is already attached" }
        this.searchBox = searchBox
        history = SearchHistoryStore(searchBox.context)
        searchBox.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        searchBox.textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        searchBox.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        resultsView.onHistorySelected = { query ->
            setText(query)
            submit(query)
        }
        resultsView.onHistoryRemoved = { query ->
            history?.remove(query)
            if (searchBox.text.isNullOrBlank()) showHistory()
        }
        searchBox.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event?.let {
                it.keyCode == KeyEvent.KEYCODE_ENTER || it.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
            } == true
            if (isEnter || actionId == EditorInfo.IME_ACTION_SEARCH) {
                if (event == null || (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)) {
                    submit(searchBox.text.toString())
                }
                true
            } else false
        }
        searchBox.setOnFocusChangeListener { _, focused ->
            onFocusChanged?.invoke(focused)
            onAreaActionVisibility?.invoke()
            if (focused) resumeTextSearch()
        }
        // A tap must reopen history/results even when Back hid the IME but left focus in the box.
        searchBox.setOnClickListener {
            if (resultsView.content == ResultsListView.Content.NONE) resumeTextSearch()
            searchBox.post {
                if (searchBox.hasFocus() && searchBox.hasWindowFocus()) {
                    searchBox.context.getSystemService(InputMethodManager::class.java)
                        ?.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                updateClearButton()
                if (!updatingText) showTextSearch(s.toString(), debounce = true)
            }
        })
        installClearButton()
        updateClearButton()
    }

    /** Android Back may dismiss only the IME, keeping the editor focused.
     * Dock existing results in that case without starting another query. */
    internal fun keyboardDismissed() {
        val editor = searchBox ?: return
        if (!editor.hasFocus()) return
        if (editor.text.isNullOrBlank()) dismiss() else editor.clearFocus()
    }

    /** Route category-chip taps here instead of launching a separate query in the activity. */
    fun selectCategory(category: CategoryChipsView.Category?) {
        if (category == null) {
            if (mapFilter is Request.Category) dismiss()
            return
        }
        setText("")
        hideKeyboard()
        runSearch(Request.Category(category))
    }

    /** Wipes the stored recent queries (settings row). */
    fun clearHistory() {
        history?.clear()
    }

    /** Back and the close controls leave the query in local history only
     * after it has actually been submitted. Clear inside the editor stays there. */
    fun dismiss() {
        mapFilter = null
        onMapMoved(false)
        cancelSearch()
        hideKeyboard()
        if (!searchBox?.text.isNullOrEmpty()) setText("")
        resultsView.hide()
    }

    /** Data finished installing or was replaced. Retry only if a search still owns the panel. */
    fun refreshActiveRequest() {
        activeRequest?.let { runSearch(it) }
        onAreaActionVisibility?.invoke()
    }

    private fun resumeTextSearch() = showTextSearch(searchBox?.text?.toString().orEmpty())

    private fun showTextSearch(rawQuery: String, debounce: Boolean = false) {
        val query = rawQuery.trim()
        when {
            query.isEmpty() -> showHistory()
            query.length < MIN_LENGTH -> {
                cancelSearch()
                mapFilter = null
                onMapMoved(false)
                resultsView.showMessage(TOO_SHORT)
            }
            else -> runSearch(Request.Text(query), if (debounce) DEBOUNCE_MS else 0L)
        }
    }

    private fun submit(rawQuery: String) {
        val query = rawQuery.trim()
        if (query.length >= MIN_LENGTH) {
            history?.record(query)
            hideKeyboard()
            if (activeRequest == Request.Text(query) && resultsView.content == ResultsListView.Content.SEARCH) return
        }
        showTextSearch(query)
    }

    private fun runSearch(request: Request, debounce: Long = 0L) {
        cancelSearch()
        activeRequest = request
        if (request !is Request.Area) onMapMoved(false)
        if (request is Request.Text || request is Request.Category) mapFilter = request
        val area = request as? Request.Area
        val category = ((area?.filter ?: request) as? Request.Category)?.value
        val categoryLabel = category?.label
        if (!repository.isReady || !repository.isOpen) {
            val title = when {
                !repository.isReady -> DB_MISSING
                repository.openError != null -> DB_ERROR
                else -> DB_NOT_READY
            }
            resultsView.showMessage(title, categoryLabel = categoryLabel)
            return
        }
        val id = requestId
        val ref = area?.center ?: refPoint()
        resultsView.showLoading(categoryLabel)
        searchJob = scope.launch {
            if (debounce > 0) delay(debounce)
            var addresses = emptyList<AddressCandidate>()
            val places = try {
                when (request) {
                    is Request.Text -> {
                        val businesses = repository.search(request.query, ref.latitude, ref.longitude)
                        ensureActive()
                        addresses = try {
                            repository.addresses(request.query, ref.latitude, ref.longitude)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Address suggestions must not break ordinary business search.
                            ensureActive()
                            CrashReporter.logNonFatal("SearchController.addresses", e)
                            emptyList()
                        }
                        businesses
                    }
                    is Request.Category -> repository.byCategory(request.value.dbCategories, ref.latitude, ref.longitude)
                    is Request.Address -> repository.nearAddress(request.value)
                    is Request.Area -> repository.inArea(request.area, ref.latitude, ref.longitude,
                        (request.filter as? Request.Text)?.query, category?.dbCategories.orEmpty())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                CrashReporter.logNonFatal("SearchController.query", e)
                if (id == requestId) {
                    resultsView.showMessage("החיפוש לא הצליח", "אפשר לנסות שוב.", categoryLabel = categoryLabel,
                        retry = { if (id == requestId) runSearch(request) })
                }
                return@launch
            }
            ensureActive()
            if (id != requestId) return@launch
            when (request) {
                is Request.Address -> {
                    val label = request.value.label + " (מיקום משוער)"
                    if (places.isEmpty()) resultsView.showMessage(label, "לא נמצאו עסקים ליד הכתובת.")
                    else resultsView.showOnMap("עסקים ליד $label", places)
                }
                is Request.Area -> {
                    val text = (request.filter as? Request.Text)?.query.orEmpty()
                    if (places.isEmpty()) resultsView.showEmptyArea(categoryLabel)
                    else resultsView.showOnMap(categoryLabel?.let { "$it באזור המוצג" } ?: "תוצאות באזור המוצג",
                        places, categoryLabel, text, fromAreaCenter = true)
                }
                is Request.Text -> when {
                    addresses.isNotEmpty() -> resultsView.showAddressChoices(addresses, places, request.query,
                        { pickAddress(it, request) }, ::pickTextResult)
                    places.isEmpty() -> resultsView.showMessage("לא נמצאו תוצאות", "כדאי לבדוק את הכתיב או לנסות חיפוש קצר יותר.")
                    else -> resultsView.showSearchResults(places, request.query, ::pickTextResult)
                }
                is Request.Category -> if (places.isEmpty()) {
                    resultsView.showMessage("לא נמצאו מקומות בקרבת נקודת החיפוש", categoryLabel = categoryLabel)
                } else resultsView.showCategoryResults(request.value.label, places)
            }
        }
    }

    private fun pickAddress(address: AddressCandidate, request: Request.Text) {
        if (activeRequest != request) return
        history?.record(request.query)
        mapFilter = null
        hideKeyboard()
        onAddressSelected?.invoke(address)
        runSearch(Request.Address(address))
    }

    private fun pickTextResult(place: Place) {
        val request = activeRequest as? Request.Text ?: return
        history?.record(request.query)
        hideKeyboard()
        resultsView.onPlaceSelected?.invoke(place)
    }

    private fun cancelSearch() {
        requestId++
        searchJob?.cancel()
        searchJob = null
        activeRequest = null
    }

    private fun showHistory() {
        cancelSearch()
        mapFilter = null
        onMapMoved(false)
        resultsView.showHistory(history?.entries().orEmpty())
    }

    private fun setText(query: String) {
        val box = searchBox ?: return
        updatingText = true
        try {
            box.setText(query)
            box.setSelection(box.length())
        } finally {
            updatingText = false
        }
    }

    private fun installClearButton() {
        val box = searchBox ?: return
        val bar = box.parent as? LinearLayout ?: return
        if (bar.orientation != LinearLayout.HORIZONTAL) return
        val ctx = bar.context
        val clear = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(ctx.palette.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
            background = ctx.ripple()
            contentDescription = "ניקוי החיפוש"
            setOnClickListener {
                setText("")
                if (box.requestFocus()) {
                    showHistory()
                    ctx.getSystemService(InputMethodManager::class.java)?.showSoftInput(box, InputMethodManager.SHOW_IMPLICIT)
                } else {
                    dismiss()
                }
            }
        }
        bar.addView(clear, bar.indexOfChild(box) + 1, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
        clearButton = clear
    }

    private fun updateClearButton() {
        clearButton?.visibility = if (searchBox?.text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun hideKeyboard() {
        val box = searchBox ?: return
        box.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(box.windowToken, 0)
        box.clearFocus()
    }

    private companion object {
        const val MIN_LENGTH = 2
        const val DEBOUNCE_MS = 250L
        const val TOO_SHORT = "כדי לחפש, יש להקליד לפחות שני תווים."
        const val DB_MISSING = "מאגר העסקים לא מותקן. אפשר להוריד אותו מההגדרות."
        const val DB_ERROR = "לא ניתן לפתוח את מאגר העסקים. אפשר לבדוק את מצב המאגר בהגדרות."
        const val DB_NOT_READY = "מאגר העסקים עדיין לא מוכן לחיפוש."
    }
}
