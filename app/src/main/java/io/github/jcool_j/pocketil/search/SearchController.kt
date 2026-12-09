package io.github.jcool_j.pocketil.search

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import io.github.jcool_j.pocketil.CrashReporter
import io.github.jcool_j.pocketil.R
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.ResultsListView
import io.github.jcool_j.pocketil.ui.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.maplibre.android.geometry.LatLng

/**
 * Owns the search box and the flow around it (report stage 4):
 *  - suggestions while typing: debounced FTS queries off the main thread
 *    (via [SearchRepository]), rendered as rich rows,
 *  - stale-query cancellation: every keystroke cancels the pending query,
 *    and a request id guards against a late result rendering out of order,
 *  - local search history ([SearchHistoryStore]): shown when the box is
 *    empty, recorded on IME submit and when a search result is picked,
 *  - empty states: "no results" and "database not installed" messages,
 *  - a clear (X) affordance: empties the box and returns to the history/map.
 *
 * The constructor keeps the existing MainActivity wiring: the repository is
 * derived from the DirectoryDb and the history store is created lazily from
 * the search box context, so no wiring change is needed there.
 */
class SearchController(
    private val scope: CoroutineScope,
    directory: DirectoryDb,
    private val refPoint: () -> LatLng,
    private val resultsView: ResultsListView,
    private val repository: SearchRepository = SearchRepository(directory),
) {
    private var searchJob: Job? = null
    private var requestId = 0
    private var history: SearchHistoryStore? = null
    private var searchBox: EditText? = null
    private var clearButton: View? = null
    private var currentQuery: String = ""

    fun attach(searchBox: EditText) {
        this.searchBox = searchBox
        history = SearchHistoryStore(searchBox.context)
        wrapPlaceSelection()
        resultsView.onHistorySelected = { q ->
            searchBox.setText(q)
            searchBox.setSelection(q.length)
        }
        resultsView.onHistoryRemoved = { q ->
            history?.remove(q)
            if (searchBox.text.isNullOrBlank()) showHistory()
        }
        searchBox.imeOptions = EditorInfo.IME_ACTION_SEARCH
        searchBox.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submit(searchBox.text.toString())
                true
            } else false
        }
        searchBox.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && searchBox.text.isNullOrBlank()) showHistory()
        }
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) = onQueryChanged(s.toString())
        })
        installClearButton()
    }

    /** A small X inside the search bar, next to the box (report 3.3: "clear
     * the search and return to the map"). Inserted here so MainActivity's
     * layout stays untouched; a no-op if the box is not inside a horizontal
     * bar. Clearing the text re-triggers the watcher, which shows history. */
    private fun installClearButton() {
        val box = searchBox ?: return
        val bar = box.parent as? LinearLayout ?: return
        val ctx = bar.context
        val clear = android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(Palette.textSecondary)
            visibility = View.GONE
            contentDescription = "ניקוי החיפוש"
            val p = ctx.dp(8)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { box.setText("") }
        }
        bar.addView(clear, bar.indexOfChild(box) + 1)
        clearButton = clear
    }

    private fun onQueryChanged(q: String) {
        currentQuery = q
        searchJob?.cancel()
        val id = ++requestId
        clearButton?.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
        val query = q.trim()
        when {
            query.isEmpty() -> showHistory()
            query.length < 2 -> resultsView.hide()
            !repository.isReady -> resultsView.showMessage(DB_MISSING)
            repository.openError != null ->
                resultsView.showMessage("שגיאה בפתיחת מסד הנתונים: ${repository.openError}")
            else -> {
                val ref = refPoint()
                searchJob = scope.launch {
                    delay(DEBOUNCE_MS)
                    // A DB error here must never reach the uncaught handler.
                    val res = try {
                        repository.search(query, ref.latitude, ref.longitude)
                    } catch (e: Exception) {
                        CrashReporter.logNonFatal("SearchController.search", e)
                        emptyList()
                    }
                    if (isActive && id == requestId) {
                        if (res.isEmpty()) resultsView.showMessage(NO_RESULTS)
                        else resultsView.showSearchResults(res)
                    }
                }
            }
        }
    }

    /** IME search action: record the query and dismiss the keyboard. */
    private fun submit(query: String) {
        history?.record(query)
        hideKeyboard()
    }

    private fun showHistory() {
        val entries = history?.entries().orEmpty()
        if (entries.isEmpty()) resultsView.hide() else resultsView.showHistory(entries)
    }

    /** Chains history recording + keyboard dismissal onto the existing
     * selection callback, only for rows that came from a text search. */
    private fun wrapPlaceSelection() {
        val downstream = resultsView.onPlaceSelected
        resultsView.onPlaceSelected = { place ->
            if (resultsView.content == ResultsListView.Content.SEARCH) {
                history?.record(currentQuery)
            }
            hideKeyboard()
            downstream?.invoke(place)
        }
    }

    private fun hideKeyboard() {
        val box = searchBox ?: return
        val imm = box.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(box.windowToken, 0)
        box.clearFocus()
    }

    private companion object {
        const val DEBOUNCE_MS = 300L
        const val NO_RESULTS = "לא נמצאו תוצאות"
        const val DB_MISSING = "מסד הנתונים לא מותקן. אפשר להוריד אותו ממסך ההגדרות."
    }
}
