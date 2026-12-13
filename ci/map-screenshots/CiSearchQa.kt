package io.github.jcool_j.pocketil.map

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.EditText

/** QA-only search scene: waits for the seeded directory, types one fixture
 * query, then signals once the results list, pins and camera settle.
 * Copied only into the disposable QA build. */
internal object CiSearchQa {
    private const val TAG = "PocketILSearchQA"
    private const val QUERY = "קפה"
    private val main = Handler(Looper.getMainLooper())

    fun verifyDirectory(db: io.github.jcool_j.pocketil.data.DirectoryDb) {
        try {
            check(db.isOpen && db.hasFts5 && db.hasRtree) { "native DB or indexes unavailable" }
            val hits = db.search(QUERY, 32.0809, 34.7806)
            val nearby = db.nearby(32.0809, 34.7806, radiusMeters = 1_000.0)
            val categories = db.nearbyCategories(setOf("restaurant"), 32.0809, 34.7806, limit = 10)
            check(hits.isNotEmpty() && nearby.isNotEmpty() && categories.isNotEmpty()) { "fixture query empty" }
            Log.i(TAG, "SEARCH_NATIVE_DB_OK fts5=${db.hasFts5} rtree=${db.hasRtree} text=${hits.size} nearby=${nearby.size} category=${categories.size}")
        } catch (t: Throwable) {
            Log.e(TAG, "SEARCH_QA_FAILED native directory verification", t)
        }
    }

    fun start(searchBox: EditText, dataReady: () -> Boolean, resultsVisible: () -> Boolean) {
        awaitData(searchBox, dataReady, resultsVisible, 0)
    }

    private fun awaitData(searchBox: EditText, dataReady: () -> Boolean,
                          resultsVisible: () -> Boolean, waited: Int) {
        when {
            dataReady() -> {
                // No focus request: the IME stays closed so the capture shows
                // the results list and map pins, not the keyboard.
                searchBox.setText(QUERY)
                Log.i(TAG, "SEARCH_QUERY_SET $QUERY")
                awaitResults(resultsVisible, 0)
            }
            waited > 20_000 -> Log.e(TAG, "SEARCH_QA_FAILED directory never became ready")
            else -> main.postDelayed({ awaitData(searchBox, dataReady, resultsVisible, waited + 250) }, 250)
        }
    }

    private fun awaitResults(resultsVisible: () -> Boolean, waited: Int) {
        when {
            resultsVisible() -> {
                Log.i(TAG, "SEARCH_RESULTS_VISIBLE")
                // The camera fit animates and the pins layer needs one more
                // fully rendered frame; hold, then let capture.sh screenshot.
                main.postDelayed({ Log.i(TAG, "SEARCH_PINS_READY") }, 4_500)
            }
            waited > 20_000 -> Log.e(TAG, "SEARCH_QA_FAILED results never appeared")
            else -> main.postDelayed({ awaitResults(resultsVisible, waited + 250) }, 250)
        }
    }
}
