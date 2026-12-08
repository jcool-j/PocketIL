package io.github.jcool_j.pocketil.search

import android.text.Editable
import android.text.TextWatcher
import android.widget.EditText
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.ui.ResultsListView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng

/** Owns the search box: watches text changes, runs FTS queries off the main
 * thread with cancellation of stale queries, and renders into ResultsListView.
 * Debounce/history/rich results (report stage 4) plug in here. */
class SearchController(
    private val scope: CoroutineScope,
    private val directory: DirectoryDb,
    private val refPoint: () -> LatLng,
    private val resultsView: ResultsListView,
) {
    private var searchJob: Job? = null

    fun attach(searchBox: EditText) {
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                val q = s.toString()
                if (q.length < 2 || !directory.isReady) { resultsView.hide(); return }
                val ref = refPoint()
                searchJob?.cancel()
                searchJob = scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        directory.search(q, ref.latitude, ref.longitude)
                    }
                    if (isActive) resultsView.show(null, res)
                }
            }
        })
    }
}
