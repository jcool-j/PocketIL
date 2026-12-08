package io.github.jcool_j.pocketil

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.app.Activity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import java.io.File

/**
 * PocketIL main screen. Google-Maps-style layout:
 * full-screen map, floating rounded search bar on top, result list below it,
 * and a bottom business card with two actions - navigate or call.
 *
 * Offline data lives in filesDir: israel_map.pmtiles + israel_directory.db.
 * On first launch (Wi-Fi) they are downloaded from the latest data release.
 */
class MainActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var searchBox: EditText
    private lateinit var resultsList: LinearLayout
    private lateinit var businessCard: LinearLayout
    private lateinit var downloadProgress: ProgressBar
    private lateinit var directory: DirectoryDb

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        directory = DirectoryDb(this)

        val root = FrameLayout(this)
        mapView = MapView(this)
        root.addView(mapView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Floating search bar (top, rounded white card) - Google Maps style
        searchBox = EditText(this).apply {
            hint = "חפש עסק, כתובת או טלפון"
            setSingleLine()
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(dp(16), 0, dp(16), 0)
            background = rounded(Color.WHITE, 28f, elevationDp = 4)
        }
        val searchParams = FrameLayout.LayoutParams(MATCH_PARENT, dp(52)).apply {
            setMargins(dp(12), dp(40), dp(12), 0)
        }
        root.addView(searchBox, searchParams)

        // Search results drop-down under the search bar
        val resultsScroll = ScrollView(this)
        resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.addView(resultsList)
        resultsScroll.background = rounded(Color.WHITE, 16f, elevationDp = 2)
        resultsScroll.visibility = View.GONE
        val resultsParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12), dp(100), dp(12), 0)
        }
        root.addView(resultsScroll, resultsParams)

        // Bottom business card: name/address/phone + navigate/call buttons
        businessCard = buildBusinessCard()
        businessCard.visibility = View.GONE
        val cardParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        }
        root.addView(businessCard, cardParams)

        downloadProgress = ProgressBar(this)
        val progParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
        root.addView(downloadProgress, progParams)

        setContentView(root)
        mapView.onCreate(savedInstanceState)
        setupMap()
        setupSearch()
        ensureDataFiles()
        maybeAskLocationPermission()
    }

    // ---- Map ---------------------------------------------------------------

    private fun setupMap() {
        mapView.getMapAsync { map ->
            // Style built around the local PMTiles file. Glyph + sprite assets for
            // Hebrew labels ship in app assets (added with the map styling task).
            // TODO(verify): PMTiles-from-file support on MapLibre Android; fall back
            // to converting to MBTiles in the pipeline if unsupported.
            val pmtiles = File(filesDir, "israel_map.pmtiles")
            val styleJson = """
            {
              "version": 8,
              "sources": {
                "israel": { "type": "vector", "url": "pmtiles://${pmtiles.absolutePath}" }
              },
              "layers": [
                { "id": "bg", "type": "background",
                  "paint": { "background-color": "#f2efe9" } }
              ]
            }
            """.trimIndent()
            map.setStyle(org.maplibre.android.maps.Style.Builder().fromJson(styleJson))
            map.uiSettings.isCompassEnabled = true
            // Center on Israel
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(31.5, 34.9), 7.0))
        }
    }

    // ---- Search ------------------------------------------------------------

    private fun setupSearch() {
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                val q = s.toString()
                if (q.length < 2 || !directory.isReady) { hideResults(); return }
                showResults(directory.search(q, 31.5, 34.9))
            }
        })
    }

    private fun showResults(places: List<Place>) {
        resultsList.removeAllViews()
        if (places.isEmpty()) { hideResults(); return }
        (businessCard.parent as? FrameLayout)?.getChildAt(1)?.visibility = View.VISIBLE
        resultsList.parent.let { (it as View).visibility = View.VISIBLE }
        for (p in places) {
            val row = TextView(this).apply {
                text = buildString {
                    append(p.name)
                    p.street?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                        ?: p.city?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
                }
                setPadding(dp(16), dp(10), dp(16), dp(10))
                textDirection = View.TEXT_DIRECTION_RTL
                setOnClickListener { showBusiness(p) }
            }
            resultsList.addView(row)
        }
    }

    private fun hideResults() {
        resultsList.removeAllViews()
        (resultsList.parent as View).visibility = View.GONE
    }

    // ---- Business card: navigate or call -----------------------------------

    private var shownBusiness: Place? = null

    private fun buildBusinessCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(Color.WHITE, 20f, elevationDp = 6)
        }
        card.addView(TextView(this).apply {
            id = View.generateViewId(); tag = "title"
            textSize = 18f; setTypeface(typeface, Typeface.BOLD)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(this).apply {
            tag = "subtitle"; textSize = 14f; setTextColor(Color.DKGRAY)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.addView(actionButton("ניווט לעסק") { p -> openNavigation(p) })
        buttons.addView(actionButton("חיוג לעסק") { p -> callBusiness(p) })
        card.addView(buttons)
        return card
    }

    private fun actionButton(label: String, onTap: (Place) -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = rounded(Color.rgb(26, 115, 232), 24f) // Google blue
            val lp = LinearLayout.LayoutParams(0, dp(44), 1f)
            lp.setMargins(dp(6), dp(10), dp(6), 0)
            layoutParams = lp
            setOnClickListener { shownBusiness?.let(onTap) }
        }

    private fun showBusiness(p: Place) {
        shownBusiness = p
        hideResults()
        (businessCard.getChildAt(0) as TextView).text = p.name
        (businessCard.getChildAt(1) as TextView).text = listOfNotNull(
            p.street?.takeIf { it.isNotBlank() },
            p.city?.takeIf { it.isNotBlank() },
            p.phone?.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        businessCard.visibility = View.VISIBLE
        mapView.getMapAsync { m ->
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), 16.0))
        }
    }

    /** Navigate: opens the user's installed navigation app (Waze/Google Maps). */
    private fun openNavigation(p: Place) {
        val uri = Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(p.name)})")
        startActivity(Intent(Intent.ACTION_VIEW, uri))
    }

    /** Call: dials the business. Direct call if CALL_PHONE granted, else dialer. */
    private fun callBusiness(p: Place) {
        val phone = p.phone?.takeIf { it.isNotBlank() } ?: run {
            Toast.makeText(this, "אין מספר טלפון לעסק הזה", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = Uri.parse("tel:$phone")
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE)
            == PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(Intent.ACTION_CALL, uri))
        } else {
            startActivity(Intent(Intent.ACTION_DIAL, uri))
        }
    }

    // ---- Offline data download (first launch, Wi-Fi) ------------------------

    private fun ensureDataFiles() {
        val dbFile = File(filesDir, "israel_directory.db")
        val mapFile = File(filesDir, "israel_map.pmtiles")
        if (dbFile.exists() && mapFile.exists()) {
            directory.open()
            return
        }
        downloadProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val release = DataDownloader.latestRelease()
            if (release == null) {
                downloadProgress.visibility = View.GONE
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("PocketIL")
                    .setMessage("לא נמצא קובץ נתונים להורדה. בדקו חיבור ונסו שוב.")
                    .setPositiveButton("אישור", null)
                    .show()
                return@launch
            }
            var ok = true
            for (name in listOf("israel_directory.db", "israel_map.pmtiles")) {
                val url = release.files[name] ?: continue
                ok = ok && DataDownloader.download(this@MainActivity, url, name) { }
            }
            downloadProgress.visibility = View.GONE
            if (ok) directory.open()
        }
    }

    private fun maybeAskLocationPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
        }
    }

    // ---- Helpers & lifecycle ------------------------------------------------

    private fun rounded(color: Int, radiusDp: Float, elevationDp: Int = 0) =
        GradientDrawable().apply {
            setColor(color); cornerRadius = radiusDp * resources.displayMetrics.density
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { super.onPause(); mapView.onPause() }
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() { super.onDestroy(); directory.close(); mapView.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
}
