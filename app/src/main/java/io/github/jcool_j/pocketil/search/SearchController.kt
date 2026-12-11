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
import io.github.jcool_j.pocketil.ui.CategoryChipsView
import io.github.jcool_j.pocketil.ui.Palette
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
    }

    private var activeRequest: Request? = null
    private var searchJob: Job? = null
    private var requestId = 0L
    private var history: SearchHistoryStore? = null
    private var searchBox: EditText? = null
    private var clearButton: View? = null
    private var updatingText = false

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
            if (focused) resumeTextSearch()
        }
        // A tap must reopen history/results even when Back hid the IME but left focus in the box.
        searchBox.setOnClickListener {
            if (resultsView.content == ResultsListView.Content.NONE) resumeTextSearch()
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

    /** Route category-chip taps here instead of launching a separate query in the activity. */
    fun selectCategory(category: CategoryChipsView.Category?) {
        if (category == null) {
            if (activeRequest is Request.Category) dismiss()
            return
        }
        setText("")
        hideKeyboard()
        runSearch(Request.Category(category))
    }

    /** Cancel pending work before leaving results (Back, map tap, place/saved/settings). */
    /** Wipes the stored recent queries (settings row). */
    fun clearHistory() {
        history?.clear()
    }

    fun dismiss() {
        cancelSearch()
        hideKeyboard()
        resultsView.hide()
        // Leaving search mode also leaves the focused state, so the shell's
        // back arrow becomes a magnifier again.
        searchBox?.clearFocus()
    }

    /** Data finished installing or was replaced. Retry only if a search still owns the panel. */
    fun refreshActiveRequest() {
        activeRequest?.let { runSearch(it) }
    }

    private fun resumeTextSearch() = showTextSearch(searchBox?.text?.toString().orEmpty())

    private fun showTextSearch(rawQuery: String, debounce: Boolean = false) {
        val query = rawQuery.trim()
        when {
            query.isEmpty() -> showHistory()
            query.length < MIN_LENGTH -> {
                cancelSearch()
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
        val category = (request as? Request.Category)?.value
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
        val ref = refPoint()
        resultsView.showLoading(categoryLabel)
        searchJob = scope.launch {
            if (debounce > 0) delay(debounce)
            val places = try {
                when (request) {
                    is Request.Text -> repository.search(request.query, ref.latitude, ref.longitude)
                    is Request.Category -> repository.byCategory(request.value.dbCategories, ref.latitude, ref.longitude)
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
            if (places.isEmpty()) {
                if (category == null) {
                    resultsView.showMessage("לא נמצאו תוצאות", "כדאי לבדוק את הכתיב או לנסות חיפוש קצר יותר.")
                } else {
                    resultsView.showMessage("לא נמצאו מקומות בקרבת נקודת החיפוש", categoryLabel = categoryLabel)
                }
            } else when (request) {
                is Request.Text -> resultsView.showSearchResults(places, request.query, ::pickTextResult)
                is Request.Category -> resultsView.showCategoryResults(request.value.label, places)
            }
        }
    }

    private fun pickTextResult(place: Place) {
        val request = activeRequest as? Request.Text ?: return
        history?.record(request.query)
        dismiss()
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
            setColorFilter(Palette.textSecondary)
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
