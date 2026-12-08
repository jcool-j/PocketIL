package io.github.jcool_j.pocketil

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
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
import android.widget.ImageView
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
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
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
 * - Full-screen map, floating search bar with icons, my-location button
 * - Nearby businesses as markers (zoom >= 14.5); tap for a card with navigate / call
 * - Tap anywhere: point info + nearby businesses list
 * - Data downloads NEVER start by themselves - only from the settings screen.
 *
 * App language is Hebrew (RTL) regardless of the device locale.
 * UI font: Heebo (bundled). Map glyphs: Noto Sans (bundled ranges).
 * Icons: Material icons (Apache 2.0). No Google branding.
 */
class MainActivity : ComponentActivity(), LocationListener {

    private lateinit var mapView: MapView
    private var map: MapLibreMap? = null
    private lateinit var searchBox: EditText
    private lateinit var resultsScroll: ScrollView
    private lateinit var resultsList: LinearLayout
    private lateinit var businessCard: LinearLayout
    private lateinit var centerProgress: ProgressBar
    private lateinit var downloadPromptCard: LinearLayout
    private lateinit var settingsPanel: LinearLayout
    private lateinit var settingsContent: LinearLayout
    private lateinit var dataStatusText: TextView
    private lateinit var downloadProgressBar: ProgressBar
    private lateinit var downloadProgressText: TextView
    private lateinit var myLocationFab: FrameLayout
    private lateinit var directory: DirectoryDb

    private lateinit var fontRegular: Typeface
    private lateinit var fontMedium: Typeface
    private lateinit var fontBold: Typeface

    private var deviceLocation: LatLng? = null
    private val businessMarkers = mutableListOf<Marker>()
    private val markerPlaces = mutableMapOf<Long, Place>()
    private var shownBusiness: Place? = null
    private var downloading = false
    private var locationManager: LocationManager? = null
    private var markerJob: Job? = null
    private var tapJob: Job? = null
    private var searchJob: Job? = null

    private val googleBlue = Color.rgb(26, 115, 232)
    private val textPrimary = Color.rgb(32, 33, 36)
    private val textSecondary = Color.rgb(95, 99, 104)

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

        // ---- Top search bar (Google Maps style): search icon, text, settings icon
        val searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.WHITE, 28f)
            elevation = dp(4).toFloat()
            setPadding(dp(16), 0, dp(16), 0)
        }
        searchBar.addView(iconView(R.drawable.ic_search_24, textSecondary))
        searchBox = EditText(this).apply {
            hint = "חפש עסק, כתובת או טלפון"
            typeface = fontRegular
            textSize = 16f
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            setSingleLine()
            background = null
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(dp(12), 0, dp(12), 0)
        }
        searchBar.addView(searchBox, LinearLayout.LayoutParams(0, dp(52), 1f))
        val settingsButton = iconView(R.drawable.ic_settings_24, textSecondary).apply {
            setOnClickListener { openSettings() }
        }
        searchBar.addView(settingsButton)
        root.addView(searchBar, FrameLayout.LayoutParams(MATCH_PARENT, dp(52)).apply {
            setMargins(dp(12), dp(40), dp(12), 0)
        })

        // ---- Results list under the search bar
        resultsScroll = ScrollView(this)
        resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.addView(resultsList)
        resultsScroll.background = rounded(Color.WHITE, 16f)
        resultsScroll.elevation = dp(2).toFloat()
        resultsScroll.visibility = View.GONE
        root.addView(resultsScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12), dp(100), dp(12), 0)
        })

        // ---- My-location FAB (Google Maps style, end side above the bottom card)
        myLocationFab = FrameLayout(this).apply {
            background = rounded(Color.WHITE, 28f)
            elevation = dp(4).toFloat()
            val iv = iconView(R.drawable.ic_my_location_24, textSecondary)
            addView(iv, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            tag = iv
            setOnClickListener { goToMyLocation() }
        }
        root.addView(myLocationFab, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(16), dp(150))
        })

        // ---- Business card
        businessCard = buildBusinessCard()
        businessCard.visibility = View.GONE
        root.addView(businessCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- First-run card: data missing (NO auto-download - user chooses)
        downloadPromptCard = buildDownloadPrompt()
        downloadPromptCard.visibility = View.GONE
        root.addView(downloadPromptCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- Settings panel (full screen, own "tab" for data downloads)
        settingsPanel = buildSettingsPanel()
        settingsPanel.visibility = View.GONE
        root.addView(settingsPanel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        centerProgress = ProgressBar(this)
        centerProgress.visibility = View.GONE
        root.addView(centerProgress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        mapView.onCreate(savedInstanceState)
        setupMap()
        setupSearch()
        checkDataFiles()
        startLocationUpdates()
    }

    // ---- Icons & views ---------------------------------------------------------

    private fun iconView(res: Int, tint: Int, sizeDp: Int = 24): ImageView =
        ImageView(this).apply {
            setImageResource(res)
            setColorFilter(tint)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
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
        locationManager = lm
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
        (myLocationFab.tag as? ImageView)?.setColorFilter(googleBlue)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startLocationUpdates()
    }

    private fun goToMyLocation() {
        val loc = deviceLocation
        if (loc == null) {
            Toast.makeText(this, "המיקום עדיין לא זמין", Toast.LENGTH_SHORT).show()
            return
        }
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(loc, 15.5))
    }

    /** Reference point for distance ordering: device GPS, falling back to map center. */
    private fun refPoint(): LatLng =
        deviceLocation ?: map?.cameraPosition?.target ?: LatLng(31.5, 34.9)

    // ---- Map -----------------------------------------------------------------

    private fun setupMap() {
        mapView.getMapAsync { m ->
            map = m
            applyMapStyle(m)
            m.uiSettings.isCompassEnabled = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(refPoint(), 7.0))

            m.addOnCameraIdleListener {
                val cam = m.cameraPosition
                val target = cam.target
                if (cam.zoom >= 14.5 && directory.isReady && target != null) {
                    val radius = (20_000.0 / Math.pow(2.0, cam.zoom - 14.5) + 150.0)
                        .coerceAtMost(1200.0)
                    val lat = target.latitude
                    val lon = target.longitude
                    // DB query off the main thread; a newer idle event cancels the stale one.
                    markerJob?.cancel()
                    markerJob = lifecycleScope.launch {
                        val places = withContext(Dispatchers.IO) {
                            directory.nearby(lat, lon, radiusMeters = radius, limit = 60)
                        }
                        if (isActive) showBusinessMarkers(places)
                    }
                } else if (cam.zoom < 13.5) {
                    markerJob?.cancel()
                    clearBusinessMarkers()
                }
            }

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

    /** Applies the map style; called on map ready and again after data install. */
    private fun applyMapStyle(m: MapLibreMap) {
        // Noto Sans glyph ranges (incl. Hebrew) ship in app assets for offline labels.
        val pmtiles = File(filesDir, "israel_map.pmtiles")
        val sourceUrl = if (pmtiles.exists())
            "pmtiles://file://${pmtiles.absolutePath}" else "pmtiles://file:///nonexistent"
        val styleJson = """
        {
          "version": 8,
          "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
          "sources": {
            "israel": {
              "type": "vector",
              "url": "$sourceUrl",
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
        tapJob?.cancel()
        tapJob = lifecycleScope.launch {
            val nearest = withContext(Dispatchers.IO) {
                directory.nearby(point.latitude, point.longitude,
                    radiusMeters = 200.0, limit = 1).firstOrNull()
            }
            if (!isActive) return@launch
            if (nearest != null && nearest.distanceMeters <= 60.0) {
                showBusiness(nearest)
                return@launch
            }
            shownBusiness = null
            (businessCard.getChildAt(0) as TextView).text = "נקודה במפה"
            (businessCard.getChildAt(1) as TextView).text = String.format(
                Locale.US, "%.5f, %.5f", point.latitude, point.longitude)
            (businessCard.getChildAt(2) as TextView).visibility = View.GONE
            businessCard.visibility = View.VISIBLE
            val around = withContext(Dispatchers.IO) {
                directory.nearby(point.latitude, point.longitude,
                    radiusMeters = 500.0, limit = 30)
            }
            if (isActive) showResults("עסקים ונקודות עניין באזור", around)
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
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        directory.search(q, ref.latitude, ref.longitude)
                    }
                    if (isActive) showResults(null, res)
                }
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
                setTextColor(textPrimary)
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
                setTextColor(textPrimary)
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
            textSize = 18f; typeface = fontBold; setTextColor(textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(this).apply {
            textSize = 14f; typeface = fontRegular; setTextColor(textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        // Opening hours row (hidden when the business has none in the data)
        card.addView(TextView(this).apply {
            textSize = 13f; typeface = fontMedium; setTextColor(googleBlue)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, dp(4), 0, 0)
        })
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.addView(actionButton("ניווט", R.drawable.ic_navigation_24, true) { p -> openNavigation(p) })
        buttons.addView(actionButton("חיוג", R.drawable.ic_call_24, false) { p -> callBusiness(p) })
        card.addView(buttons)
        return card
    }

    /** Google-Maps style chip button: icon + label, filled or outlined. */
    private fun actionButton(label: String, iconRes: Int, filled: Boolean, onTap: (Place) -> Unit): TextView =
        TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            typeface = fontMedium
            if (filled) {
                setTextColor(Color.WHITE)
                background = rounded(googleBlue, 24f)
                compoundDrawableTintList = ColorStateList.valueOf(Color.WHITE)
            } else {
                setTextColor(googleBlue)
                background = rounded(googleBlue, 24f).apply {
                    setColor(Color.WHITE)
                    setStroke(dp(1), googleBlue)
                }
                compoundDrawableTintList = ColorStateList.valueOf(googleBlue)
            }
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
            compoundDrawablePadding = dp(8)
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
        val hoursView = businessCard.getChildAt(2) as TextView
        val hours = p.openingHours?.takeIf { it.isNotBlank() }
        if (hours != null) {
            hoursView.text = "שעות פתיחה: $hours"
            hoursView.visibility = View.VISIBLE
        } else {
            hoursView.visibility = View.GONE
        }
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

    // ---- Data files: check only, never auto-download ---------------------------

    private fun checkDataFiles() {
        val dbFile = File(filesDir, "israel_directory.db")
        val mapFile = File(filesDir, "israel_map.pmtiles")
        if (dbFile.exists()) directory.open()
        if (!dbFile.exists() || !mapFile.exists()) {
            downloadPromptCard.visibility = View.VISIBLE
        }
    }

    private fun buildDownloadPrompt(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = rounded(Color.WHITE, 20f)
            elevation = dp(6).toFloat()
        }
        card.addView(TextView(this).apply {
            text = "ברוכים הבאים ל-PocketIL"
            textSize = 17f; typeface = fontBold; setTextColor(textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(this).apply {
            text = "לשימוש באפליקציה צריך להוריד פעם אחת את קבצי הנתונים (מסד עסקים + מפה), או לייבא אותם מהמכשיר. ההורדה מתבצעת רק בבחירתך, ממסך ההגדרות."
            textSize = 14f; typeface = fontRegular; setTextColor(textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, dp(4), 0, 0)
        })
        val open = TextView(this).apply {
            text = "פתיחת ההגדרות"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = fontMedium
            background = rounded(googleBlue, 24f)
            setOnClickListener {
                downloadPromptCard.visibility = View.GONE
                openSettings()
            }
        }
        card.addView(open, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)).apply {
            setMargins(0, dp(10), 0, 0)
        })
        return card
    }

    // ---- Settings screen --------------------------------------------------------

    private fun buildSettingsPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        // Header: back arrow + title
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(48), dp(16), dp(12))
        }
        val back = iconView(R.drawable.ic_close_24, textSecondary).apply {
            setOnClickListener { closeSettings() }
        }
        header.addView(back)
        header.addView(TextView(this).apply {
            text = "הגדרות"
            textSize = 20f; typeface = fontBold; setTextColor(textPrimary)
            setPadding(dp(16), 0, 0, 0)
        })
        panel.addView(header)

        val scroll = ScrollView(this)
        settingsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        scroll.addView(settingsContent)
        panel.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        return panel
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f; typeface = fontBold; setTextColor(googleBlue)
        setPadding(0, dp(20), 0, dp(8))
        textDirection = View.TEXT_DIRECTION_RTL
    }

    private fun settingsRow(iconRes: Int, title: String, subtitle: String?, onTap: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            textDirection = View.TEXT_DIRECTION_RTL
            setOnClickListener { onTap() }
        }
        row.addView(iconView(iconRes, textSecondary))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
        }
        texts.addView(TextView(this).apply {
            this.text = title
            textSize = 16f; typeface = fontMedium; setTextColor(textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        if (subtitle != null) {
            texts.addView(TextView(this).apply {
                this.text = subtitle
                textSize = 13f; typeface = fontRegular; setTextColor(textSecondary)
                textDirection = View.TEXT_DIRECTION_RTL
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return row
    }

    private fun openSettings() {
        settingsContent.removeAllViews()

        settingsContent.addView(sectionTitle("נתונים ומפות"))
        dataStatusText = TextView(this).apply {
            textSize = 13f; typeface = fontRegular; setTextColor(textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, 0, 0, dp(4))
        }
        settingsContent.addView(dataStatusText)
        updateDataStatus()

        settingsContent.addView(settingsRow(R.drawable.ic_download_24, "הורדת קבצי הנתונים",
            "מסד עסקים + מפת ישראל, הורדה חד-פעמית מהאינטרנט") { startDownload() })

        // Inline download progress (visible only while downloading)
        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), 0, 0, dp(8))
        }
        downloadProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressRow.addView(downloadProgressBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        downloadProgressText = TextView(this).apply {
            textSize = 13f; typeface = fontRegular; setTextColor(textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
        }
        progressRow.addView(downloadProgressText)
        progressRow.visibility = View.GONE
        downloadProgressBar.tag = progressRow
        settingsContent.addView(progressRow)

        settingsContent.addView(settingsRow(R.drawable.ic_import_24, "ייבוא מסד נתונים מהמכשיר",
            "קובץ israel_directory.db מהאחסון, בלי אינטרנט") { importDbLauncher.launch(arrayOf("*/*")) })
        settingsContent.addView(settingsRow(R.drawable.ic_import_24, "ייבוא קובץ מפה מהמכשיר",
            "קובץ israel_map.pmtiles מהאחסון, בלי אינטרנט") { importMapLauncher.launch(arrayOf("*/*")) })
        settingsContent.addView(settingsRow(R.drawable.ic_delete_24, "מחיקת הנתונים מהמכשיר",
            "מסיר את הקבצים שהורדו או יובאו") { deleteData() })

        settingsContent.addView(sectionTitle("אודות"))
        settingsContent.addView(settingsRow(R.drawable.ic_info_24, "אודות PocketIL",
            "רישיונות, קרדיטים ומידע על המפתח") { showAbout() })

        settingsPanel.visibility = View.VISIBLE
    }

    private fun closeSettings() {
        settingsPanel.visibility = View.GONE
    }

    private fun updateDataStatus() {
        if (!::dataStatusText.isInitialized) return
        val db = File(filesDir, "israel_directory.db")
        val mapF = File(filesDir, "israel_map.pmtiles")
        fun mb(f: File) = String.format(Locale.US, "%.0f מ״ב", f.length() / 1048576.0)
        dataStatusText.text = buildString {
            append("מסד נתונים: "); append(if (db.exists()) "מותקן (${mb(db)})" else "לא מותקן")
            append("   ·   ")
            append("מפה: "); append(if (mapF.exists()) "מותקנת (${mb(mapF)})" else "לא מותקנת")
        }
    }

    /** The ONLY place downloads start - user tapped it in settings. */
    private fun startDownload() {
        if (downloading) return
        downloading = true
        val progressRow = downloadProgressBar.tag as View
        progressRow.visibility = View.VISIBLE
        lifecycleScope.launch {
            val release = DataDownloader.latestRelease()
            if (release == null) {
                downloading = false
                progressRow.visibility = View.GONE
                Toast.makeText(this@MainActivity,
                    "לא נמצא קובץ נתונים להורדה. בדקו חיבור ונסו שוב.", Toast.LENGTH_LONG).show()
                return@launch
            }
            var ok = true
            var failure: String? = null
            for (name in listOf("israel_directory.db", "israel_map.pmtiles")) {
                if (File(filesDir, name).exists()) continue
                val url = release.files[name]
                if (url == null) { ok = false; failure = "חסר קובץ $name במהדורת הנתונים"; break }
                val label = if (name.endsWith(".db")) "מסד הנתונים" else "קובץ המפה"
                if (!DataDownloader.download(this@MainActivity, url, name) { pct ->
                    runOnUiThread {
                        downloadProgressBar.progress = pct
                        downloadProgressText.text = "מוריד $label: $pct%"
                    }
                }) { ok = false; failure = "ההורדה של $label נכשלה"; break }
            }
            // A short/truncated file must fail loudly here, never "download succeeded".
            if (ok) {
                val bad = withContext(Dispatchers.IO) {
                    when {
                        !validateDirectoryDb(File(filesDir, "israel_directory.db")) -> "db"
                        !validatePmtiles(File(filesDir, "israel_map.pmtiles")) -> "map"
                        else -> null
                    }
                }
                if (bad != null) {
                    ok = false
                    failure = if (bad == "db") "קובץ מסד הנתונים שהתקבל פגום"
                        else "קובץ המפה שהתקבל פגום"
                }
            }
            downloading = false
            progressRow.visibility = View.GONE
            if (ok) {
                directory.open()
                map?.let { applyMapStyle(it) }
                downloadPromptCard.visibility = View.GONE
                Toast.makeText(this@MainActivity, "הנתונים הורדו בהצלחה", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity,
                    failure ?: "ההורדה נכשלה, נסו שוב", Toast.LENGTH_LONG).show()
            }
            updateDataStatus()
        }
    }

    /** Integrity check for an imported/downloaded directory DB:
     * quick_check passes and the required tables exist. */
    private fun validateDirectoryDb(f: File): Boolean = try {
        if (!f.exists() || f.length() == 0L) {
            false
        } else {
            SQLiteDatabase.openDatabase(f.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val ok = db.rawQuery("PRAGMA quick_check", null)
                    .use { it.moveToFirst() && it.getString(0) == "ok" }
                ok && db.rawQuery(
                    "SELECT count(*) FROM sqlite_master WHERE name IN ('places','places_fts','places_rtree')",
                    null).use { it.moveToFirst() && it.getInt(0) == 3 }
            }
        }
    } catch (_: Exception) { false }

    /** PMTiles v3 archives start with the magic "PMTiles" followed by version byte 3. */
    private fun validatePmtiles(f: File): Boolean = try {
        if (!f.exists() || f.length() < 127) {
            false
        } else {
            f.inputStream().use { s ->
                val head = ByteArray(8)
                s.read(head) == 8 && String(head, 0, 7) == "PMTiles" && head[7] == 3.toByte()
            }
        }
    } catch (_: Exception) { false }

    private fun deleteData() {
        directory.close()
        File(filesDir, "israel_directory.db").delete()
        File(filesDir, "israel_map.pmtiles").delete()
        updateDataStatus()
        checkDataFiles()
        Toast.makeText(this, "הנתונים נמחקו", Toast.LENGTH_SHORT).show()
    }

    /** Copies a user-picked file into filesDir - fully offline, no download. */
    private fun importDataFile(uri: Uri, name: String) {
        centerProgress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val tmp = File(filesDir, "$name.part")
                    val copied = contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (copied == null) { tmp.delete(); return@withContext false }
                    // Validate BEFORE replacing the working copy: a corrupt or
                    // wrong file is rejected and the old data keeps working.
                    val valid = if (name.endsWith(".db")) validateDirectoryDb(tmp)
                        else validatePmtiles(tmp)
                    if (!valid) { tmp.delete(); return@withContext false }
                    if (name == "israel_directory.db") directory.close()
                    if (!tmp.renameTo(File(filesDir, name))) { tmp.delete(); false } else true
                } catch (_: Exception) { false }
            }
            centerProgress.visibility = View.GONE
            if (ok) {
                if (name == "israel_directory.db") directory.open()
                else map?.let { applyMapStyle(it) }
                downloadPromptCard.visibility = View.GONE
                Toast.makeText(this@MainActivity, "הקובץ יובא בהצלחה", Toast.LENGTH_SHORT).show()
            } else {
                directory.open()  // reopen the previous copy if it was closed
                Toast.makeText(this@MainActivity,
                    "ייבוא הקובץ נכשל - הקובץ פגום או שאינו קובץ נתונים תקין", Toast.LENGTH_LONG).show()
            }
            updateDataStatus()
        }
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
            "• שעות פתיחה של רשתות: AllThePlaces, רישיון CC0\n" +
            "• גופן Heebo וגופני Noto Sans: SIL Open Font License 1.1\n" +
            "• האייקונים: Material Icons, רישיון Apache 2.0\n" +
            "• מנוע המפה: MapLibre GL Native, רישיון BSD\n" +
            "• האפליקציה: קוד פתוח, רישיון GPL-3.0"
        val full = "$devLine\n$starLine\n\n$licenses"
        val text = SpannableString(full)
        link(text, full, "@הבריסקער-רב", profileUrl)
        link(text, full, "תנו לי כוכב בגיטהאב", repoUrl)
        val view = TextView(this).apply {
            this.text = text
            typeface = fontRegular
            textSize = 15f
            setTextColor(textPrimary)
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

    // ---- Helpers & lifecycle --------------------------------------------------

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * resources.displayMetrics.density
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (settingsPanel.visibility == View.VISIBLE) closeSettings()
        else super.onBackPressed()
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() {
        super.onResume()
        mapView.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED) startLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        locationManager?.removeUpdates(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() { super.onDestroy(); directory.close(); mapView.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
}
