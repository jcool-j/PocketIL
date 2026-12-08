package io.github.jcool_j.pocketil

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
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
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.io.File
import java.util.Locale

/**
 * PocketIL main screen, Google-Maps style:
 * - Full-screen map with nearby businesses shown as markers (zoom >= 14.5)
 * - Floating rounded search bar; results ordered by distance from the device GPS
 * - Tap a business marker or search result: bottom card with navigate / call
 * - Tap anywhere on the map: info about that point + nearby businesses list
 *
 * App language is Hebrew (RTL) regardless of the device locale.
 * UI font: Heebo (bundled). Map label glyphs: Noto Sans (bundled ranges).
 * Offline data lives in filesDir: israel_map.pmtiles + israel_directory.db.
 */
class MainActivity : ComponentActivity(), LocationListener {

    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private lateinit var searchBox: EditText
    private lateinit var resultsScroll: ScrollView
    private lateinit var resultsList: LinearLayout
    private lateinit var businessCard: LinearLayout
    private lateinit var downloadProgress: ProgressBar
    private lateinit var directory: DirectoryDb

    private lateinit var fontRegular: Typeface
    private lateinit var fontMedium: Typeface
    private lateinit var fontBold: Typeface

    private var deviceLocation: LatLng? = null
    private val businessMarkers = mutableListOf<Marker>()
    private val markerPlaces = mutableMapOf<Long, Place>()
    private var shownBusiness: Place? = null

    // Offline file import from device storage (settings screen).
    private val importDbLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { importDataFile(it, "israel_directory.db") }
        }
    private val importMapLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { importDataFile(it, "israel_map.pmtiles") }
        }

    /** Force Hebrew + RTL as the app's language, whatever the device locale is. */
    override fun attachBaseContext(newBase: Context) {
        val hebrew = Locale("he", "IL")
        Locale.setDefault(hebrew)
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(hebrew)
        config.setLayoutDirection(hebrew)
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        directory = DirectoryDb(this)

        fontRegular = Typeface.createFromAsset(assets, "fonts/heebo_regular.ttf")
        fontMedium = Typeface.createFromAsset(assets, "fonts/heebo_medium.ttf")
        fontBold = Typeface.createFromAsset(assets, "fonts/heebo_bold.ttf")

        val root = FrameLayout(this)
        mapView = MapView(this)
        root.addView(mapView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Floating search bar (top, rounded white card) - Google Maps style
        searchBox = EditText(this).apply {
            hint = "חפש עסק, כתובת או טלפון"
            typeface = fontRegular
            setSingleLine()
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(dp(16), 0, dp(16), 0)
            background = rounded(Color.WHITE, 28f)
            elevation = dp(4).toFloat()
        }
        root.addView(searchBox, FrameLayout.LayoutParams(MATCH_PARENT, dp(52)).apply {
            setMargins(dp(12), dp(40), dp(12), 0)
        })

        // Results / nearby list under the search bar
        resultsScroll = ScrollView(this)
        resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.addView(resultsList)
        resultsScroll.background = rounded(Color.WHITE, 16f)
        resultsScroll.elevation = dp(2).toFloat()
        resultsScroll.visibility = View.GONE
        root.addView(resultsScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12), dp(100), dp(12), 0)
        })

        businessCard = buildBusinessCard()
        businessCard.visibility = View.GONE
        root.addView(businessCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // Settings button (top corner, Google-Maps style round button)
        val settingsButton = TextView(this).apply {
            text = "⚙"
            textSize = 22f
            gravity = Gravity.CENTER
            background = rounded(Color.WHITE, 26f)
            elevation = dp(4).toFloat()
            setOnClickListener { showSettings() }
        }
        root.addView(settingsButton, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(104), 0, 0)
        })

        downloadProgress = ProgressBar(this)
        root.addView(downloadProgress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        mapView.onCreate(savedInstanceState)
        setupMap()
        setupSearch()
        ensureDataFiles()
        startLocationUpdates()
    }

    // ---- GPS -----------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            lm.getLastKnownLocation(provider)?.let {
                if (deviceLocation == null) deviceLocation = LatLng(it.latitude, it.longitude)
            }
            try { lm.requestLocationUpdates(provider, 10_000L, 10f, this) } catch (_: Exception) {}
        }
        deviceLocation?.let { loc ->
            map?.moveCamera(CameraUpdateFactory.newLatLngZoom(loc, 14.0))
        }
    }

    override fun onLocationChanged(location: Location) {
        deviceLocation = LatLng(location.latitude, location.longitude)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startLocationUpdates()
    }

    /** Reference point for distance ordering: device GPS, falling back to map center. */
    private fun refPoint(): LatLng =
        deviceLocation ?: map?.cameraPosition?.target ?: LatLng(31.5, 34.9)

    // ---- Map -----------------------------------------------------------------

    private fun setupMap() {
        mapView.getMapAsync { m ->
            map = m
            // TODO(verify): PMTiles-from-file support on MapLibre Android; fall back
            // to converting to MBTiles in the pipeline if unsupported. Noto Sans
            // glyph ranges (incl. Hebrew) ship in app assets for offline labels.
            applyMapStyle(m)
            m.uiSettings.isCompassEnabled = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(refPoint(), 7.0))

            // Businesses on the map: when zoomed in, show nearby ones as markers
            m.addOnCameraIdleListener {
                val cam = m.cameraPosition
                val target = cam.target
                if (cam.zoom >= 14.5 && directory.isReady && target != null) {
                    val radius = 20_000.0 / Math.pow(2.0, cam.zoom - 14.5) + 150.0
                    showBusinessMarkers(directory.nearby(target.latitude, target.longitude,
                        radiusMeters = radius.coerceAtMost(1200.0), limit = 60))
                } else if (cam.zoom < 13.5) {
                    clearBusinessMarkers()
                }
            }

            // Tap a marker: business card. Tap the map: point info + nearby list.
            m.setOnMarkerClickListener { marker ->
                markerPlaces[marker.id]?.let { showBusiness(it) }
                true
            }
            m.addOnMapClickListener { point ->
                onMapTapped(point)
                true
            }
        }
    }

    private fun clearBusinessMarkers() {
        businessMarkers.forEach { map?.removeMarker(it) }
        businessMarkers.clear()
        markerPlaces.clear()
    }

    private fun showBusinessMarkers(places: List<Place>) {
        val m = map ?: return
        clearBusinessMarkers()
        for (p in places) {
            val marker = m.addMarker(MarkerOptions()
                .position(LatLng(p.lat, p.lon))
                .title(p.name))
            markerPlaces[marker.id] = p
            businessMarkers.add(marker)
        }
    }

    /** Tap on the map: show the point's info and the businesses around it. */
    private fun onMapTapped(point: LatLng) {
        if (!directory.isReady) return
        val nearest = directory.nearby(point.latitude, point.longitude,
            radiusMeters = 200.0, limit = 1).firstOrNull()
        if (nearest != null && nearest.distanceMeters <= 60.0) {
            showBusiness(nearest)
            return
        }
        // Plain point: show coordinates in the card, nearby POIs in the list.
        shownBusiness = null
        (businessCard.getChildAt(0) as TextView).text = "נקודה במפה"
        (businessCard.getChildAt(1) as TextView).text = String.format(
            Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
        businessCard.visibility = View.VISIBLE
        showResults("עסקים ונקודות עניין באזור",
            directory.nearby(point.latitude, point.longitude, radiusMeters = 500.0, limit = 30))
    }

    /** Applies the map style; called on map ready and again after a map import. */
    private fun applyMapStyle(m: MapLibreMap) {
        // TODO(verify): PMTiles-from-file support on MapLibre Android; fall back
        // to converting to MBTiles in the pipeline if unsupported. Noto Sans
        // glyph ranges (incl. Hebrew) ship in app assets for offline labels.
        val pmtiles = File(filesDir, "israel_map.pmtiles")
        val styleJson = """
        {
          "version": 8,
          "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
          "sources": {
            "israel": {
              "type": "vector",
              "url": "pmtiles://file://${pmtiles.absolutePath}",
              "attribution": "© OpenMapTiles © OpenStreetMap contributors"
            }
          },
          "layers": [
            { "id": "bg", "type": "background",
              "paint": { "background-color": "#f2efe9" } },
            { "id": "landcover", "type": "fill", "source": "israel", "source-layer": "landcover",
              "filter": ["in", ["get", "class"], ["literal", ["grass", "wood", "scrub", "wetland"]]],
              "paint": { "fill-color": "#cdebb0", "fill-opacity": 0.6 } },
            { "id": "park", "type": "fill", "source": "israel", "source-layer": "park",
              "paint": { "fill-color": "#c8facc", "fill-opacity": 0.6 } },
            { "id": "water", "type": "fill", "source": "israel", "source-layer": "water",
              "paint": { "fill-color": "#aad3df" } },
            { "id": "waterway", "type": "line", "source": "israel", "source-layer": "waterway",
              "paint": { "line-color": "#aad3df",
                "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.5, 15, 3] } },
            { "id": "roads-minor", "type": "line", "source": "israel", "source-layer": "transportation",
              "minzoom": 13,
              "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": { "line-color": "#ffffff",
                "line-width": ["interpolate", ["linear"], ["zoom"], 13, 1, 17, 5] } },
            { "id": "roads-major", "type": "line", "source": "israel", "source-layer": "transportation",
              "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": {
                "line-color": ["match", ["get", "class"],
                  ["motorway", "trunk"], "#fc8", "#fdd8a8"],
                "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.7, 17, 9] } },
            { "id": "building", "type": "fill", "source": "israel", "source-layer": "building",
              "minzoom": 14,
              "paint": { "fill-color": "#d9d0c9", "fill-outline-color": "#c4bcb4" } },
            { "id": "place-label", "type": "symbol", "source": "israel", "source-layer": "place",
              "layout": {
                "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
                "text-font": ["NotoSans-Bold"],
                "text-size": ["match", ["get", "class"],
                  ["city"], 16, ["town"], 14, 11],
                "text-anchor": "center" },
              "paint": { "text-color": "#333333",
                "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
            { "id": "poi-label", "type": "symbol", "source": "israel", "source-layer": "poi",
              "minzoom": 15,
              "layout": {
                "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
                "text-font": ["NotoSans-Regular"],
                "text-size": 11,
                "text-anchor": "top",
                "text-offset": [0, 0.4] },
              "paint": { "text-color": "#555555",
                "text-halo-color": "#ffffff", "text-halo-width": 1 } }
          ]
        }
        """.trimIndent()
        m.setStyle(Style.Builder().fromJson(styleJson))
    }

    // ---- Settings: offline file import ----------------------------------------

    private fun showSettings() {
        val items = arrayOf(
            "ייבוא מסד נתונים מהמכשיר (israel_directory.db)",
            "ייבוא קובץ מפה מהמכשיר (israel_map.pmtiles)",
            "הורדת הנתונים מחדש מהאינטרנט",
            "אודות PocketIL",
        )
        AlertDialog.Builder(this)
            .setTitle("הגדרות")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> importDbLauncher.launch(arrayOf("*/*"))
                    1 -> importMapLauncher.launch(arrayOf("*/*"))
                    2 -> redownloadData()
                    3 -> showAbout()
                }
            }
            .show()
    }

    /** Deletes the local data files and downloads them again. */
    private fun redownloadData() {
        directory.close()
        File(filesDir, "israel_directory.db").delete()
        File(filesDir, "israel_map.pmtiles").delete()
        ensureDataFiles()
    }

    // ---- About: developer, star request, licenses ------------------------------

    private fun showAbout() {
        val profileUrl = "https://mitmachim.top/user/%D7%94%D7%91%D7%A8%D7%99%D7%A1%D7%A7%D7%A2%D7%A8-%D7%A8%D7%91"
        val repoUrl = "https://github.com/jcool-j/PocketIL"
        val devLine = "פותח באהבה לקהילת מתמחים טופ, ע״י @הבריסקער-רב"
        val starLine = "אם אהבתם תנו לי כוכב בגיטהאב, זה יעזור לי להמשיך!"
        val licenses = "רישיונות ותודות:\n" +
            "• נתוני המפה: © OpenStreetMap contributors, רישיון ODbL\n" +
            "• אריחי המפה: © OpenMapTiles, רישיון CC-BY 4.0\n" +
            "• מאגר העסקים: Overture Maps Foundation, רישיון CDLA-Permissive 2.0\n" +
            "• נתוני data.gov.il: רישיון הנתונים הפתוחים של ממשלת ישראל\n" +
            "• גופן Heebo וגופני Noto Sans: SIL Open Font License 1.1\n" +
            "• מנוע המפה: MapLibre GL Native, רישיון BSD\n" +
            "• האפליקציה: קוד פתוח, רישיון MIT"
        val full = "$devLine\n$starLine\n\n$licenses"
        val text = SpannableString(full)
        link(text, full, "@הבריסקער-רב", profileUrl)
        link(text, full, "תנו לי כוכב בגיטהאב", repoUrl)
        val view = TextView(this).apply {
            this.text = text
            typeface = fontRegular
            textSize = 15f
            textDirection = View.TEXT_DIRECTION_RTL
            movementMethod = LinkMovementMethod.getInstance()
            setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("אודות PocketIL")
            .setView(view)
            .setPositiveButton("סגור", null)
            .show()
    }

    private fun link(text: SpannableString, full: String, anchor: String, url: String) {
        val i = full.indexOf(anchor)
        if (i >= 0) text.setSpan(URLSpan(url), i, i + anchor.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Copies a user-picked file into filesDir - fully offline, no download. */
    private fun importDataFile(uri: Uri, name: String) {
        downloadProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    if (name == "israel_directory.db") directory.close()
                    val copied = contentResolver.openInputStream(uri)?.use { input ->
                        val tmp = File(filesDir, "$name.part")
                        tmp.outputStream().use { output -> input.copyTo(output) }
                        tmp.renameTo(File(filesDir, name))
                    }
                    copied != null
                } catch (_: Exception) { false }
            }
            downloadProgress.visibility = View.GONE
            if (ok) {
                if (name == "israel_directory.db") directory.open()
                else map?.let { applyMapStyle(it) }
                Toast.makeText(this@MainActivity, "הקובץ יובא בהצלחה", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "ייבוא הקובץ נכשל", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- Search --------------------------------------------------------------

    private fun setupSearch() {
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable) {
                val q = s.toString()
                if (q.length < 2 || !directory.isReady) { hideResults(); return }
                val ref = refPoint()
                showResults(null, directory.search(q, ref.latitude, ref.longitude))
            }
        })
    }

    private fun showResults(header: String?, places: List<Place>) {
        resultsList.removeAllViews()
        if (places.isEmpty()) { hideResults(); return }
        resultsScroll.visibility = View.VISIBLE
        if (header != null) {
            resultsList.addView(TextView(this).apply {
                text = header
                typeface = fontBold
                setPadding(dp(16), dp(12), dp(16), dp(4))
                textDirection = View.TEXT_DIRECTION_RTL
            })
        }
        for (p in places) {
            resultsList.addView(TextView(this).apply {
                text = buildString {
                    append(p.name)
                    val sub = listOfNotNull(
                        p.street?.takeIf { it.isNotBlank() } ?: p.city?.takeIf { it.isNotBlank() },
                        if (p.distanceMeters < 1000) "${p.distanceMeters.toInt()} מ׳"
                        else String.format(Locale.US, "%.1f ק״מ", p.distanceMeters / 1000),
                    ).joinToString(" · ")
                    if (sub.isNotBlank()) append("\n$sub")
                }
                typeface = fontRegular
                setPadding(dp(16), dp(10), dp(16), dp(10))
                textDirection = View.TEXT_DIRECTION_RTL
                setOnClickListener { showBusiness(p) }
            })
        }
    }

    private fun hideResults() {
        resultsList.removeAllViews()
        resultsScroll.visibility = View.GONE
    }

    // ---- Business card: navigate or call --------------------------------------

    private fun buildBusinessCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(Color.WHITE, 20f)
            elevation = dp(6).toFloat()
        }
        card.addView(TextView(this).apply {
            textSize = 18f; typeface = fontBold
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(this).apply {
            textSize = 14f; typeface = fontRegular; setTextColor(Color.DKGRAY)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.addView(actionButton("ניווט") { p -> openNavigation(p) })
        buttons.addView(actionButton("חיוג") { p -> callBusiness(p) })
        card.addView(buttons)
        return card
    }

    private fun actionButton(label: String, onTap: (Place) -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = fontMedium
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
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), 16.0))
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

    // ---- Offline data download (first launch, Wi-Fi) --------------------------

    private fun ensureDataFiles() {
        val needed = listOf("israel_directory.db", "israel_map.pmtiles")
            .filter { !File(filesDir, it).exists() }
        if (needed.isEmpty()) {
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
            for (name in needed) {
                val url = release.files[name] ?: continue
                ok = ok && DataDownloader.download(this@MainActivity, url, name) { }
            }
            downloadProgress.visibility = View.GONE
            if (ok) directory.open()
        }
    }

    // ---- Helpers & lifecycle --------------------------------------------------

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * resources.displayMetrics.density
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() { super.onResume(); mapView.onResume() }
    override fun onPause() { super.onPause(); mapView.onPause() }
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() { super.onDestroy(); directory.close(); mapView.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
}
