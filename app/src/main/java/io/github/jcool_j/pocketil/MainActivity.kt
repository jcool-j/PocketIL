package io.github.jcool_j.pocketil

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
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
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import io.github.jcool_j.pocketil.data.DataManager
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.location.LocationController
import io.github.jcool_j.pocketil.map.MapController
import io.github.jcool_j.pocketil.map.MapStyleManager
import io.github.jcool_j.pocketil.map.MarkerManager
import io.github.jcool_j.pocketil.nav.RoutingManager
import io.github.jcool_j.pocketil.places.PlaceCardController
import io.github.jcool_j.pocketil.search.SearchController
import io.github.jcool_j.pocketil.ui.ResultsListView
import io.github.jcool_j.pocketil.ui.ScreenState
import io.github.jcool_j.pocketil.ui.SettingsPanel
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.iconView
import io.github.jcool_j.pocketil.ui.rounded
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.Polyline
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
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
class MainActivity : ComponentActivity() {

    private lateinit var mapView: MapView
    private lateinit var searchBox: EditText
    private lateinit var resultsScroll: ScrollView
    private lateinit var resultsList: LinearLayout
    private lateinit var centerProgress: ProgressBar
    private lateinit var downloadPromptCard: LinearLayout
    private lateinit var myLocationFab: FrameLayout
    private lateinit var directory: DirectoryDb

    private lateinit var fonts: Fonts

    private val screenState = ScreenState()
    private lateinit var locationController: LocationController
    private lateinit var styleManager: MapStyleManager
    private lateinit var markerManager: MarkerManager
    private lateinit var mapController: MapController
    private lateinit var resultsView: ResultsListView
    private lateinit var searchController: SearchController
    private lateinit var placeCard: PlaceCardController
    private lateinit var dataManager: DataManager
    private lateinit var routingManager: RoutingManager
    private var routeLine: Polyline? = null
    private lateinit var settings: SettingsPanel

    private val importDbLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { dataManager.import(it, "israel_directory.db") }
        }
    private val importMapLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { dataManager.import(it, "israel_map.pmtiles") }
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

        fonts = Fonts(assets)
        locationController = LocationController(this)
        locationController.onLocationFix = {
            (myLocationFab.tag as? ImageView)?.setColorFilter(Palette.googleBlue)
        }
        locationController.onLastKnown = { loc ->
            mapController.centerOn(loc, 14.0, animate = false)
        }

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
        searchBar.addView(iconView(R.drawable.ic_search_24, Palette.textSecondary))
        searchBox = EditText(this).apply {
            hint = "חפש עסק, כתובת או טלפון"
            typeface = fonts.regular
            textSize = 16f
            setTextColor(Palette.textPrimary)
            setHintTextColor(Palette.textSecondary)
            setSingleLine()
            background = null
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(dp(12), 0, dp(12), 0)
        }
        searchBar.addView(searchBox, LinearLayout.LayoutParams(0, dp(52), 1f))
        val settingsButton = iconView(R.drawable.ic_settings_24, Palette.textSecondary).apply {
            setOnClickListener { settings.open() }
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
            val iv = iconView(R.drawable.ic_my_location_24, Palette.textSecondary)
            addView(iv, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            tag = iv
            setOnClickListener { mapController.goToMyLocation() }
        }
        root.addView(myLocationFab, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(16), dp(150))
        })

        // ---- Business card
        placeCard = PlaceCardController(this, fonts)
        placeCard.buildView()
        placeCard.card.visibility = View.GONE
        root.addView(placeCard.card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- First-run card: data missing (NO auto-download - user chooses)
        downloadPromptCard = buildDownloadPrompt()
        downloadPromptCard.visibility = View.GONE
        root.addView(downloadPromptCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- Settings panel (full screen, own "tab" for data downloads)
        settings = SettingsPanel(this, fonts, screenState,
            statusText = { dataManager.statusText() },
            onDownload = { dataManager.startDownload() },
            onImportDb = { importDbLauncher.launch(arrayOf("*/*")) },
            onImportMap = { importMapLauncher.launch(arrayOf("*/*")) },
            onDelete = { dataManager.delete() })
        val settingsView = settings.buildView()
        settingsView.visibility = View.GONE
        root.addView(settingsView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        centerProgress = ProgressBar(this)
        centerProgress.visibility = View.GONE
        root.addView(centerProgress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        styleManager = MapStyleManager(this)
        markerManager = MarkerManager()
        mapController = MapController(this, lifecycleScope, mapView, directory,
            styleManager, markerManager, locationController)
        resultsView = ResultsListView(resultsScroll, resultsList, fonts)
        resultsView.onPlaceSelected = { placeCard.showPlace(it) }
        searchController = SearchController(lifecycleScope, directory,
            refPoint = { mapController.refPoint() }, resultsView = resultsView)
        placeCard.onFocusPlace = { pl ->
            mapController.centerOn(LatLng(pl.lat, pl.lon), 16.0, animate = true)
        }
        placeCard.onShown = { resultsView.hide() }
        mapController.onPlaceSelected = { placeCard.showPlace(it) }
        mapController.onPointSelected = { point -> placeCard.showPoint(point) }
        mapController.onAreaResults = { header, places -> resultsView.show(header, places) }
        dataManager = DataManager(this, lifecycleScope, directory)
        dataManager.onMissingData = { missing ->
            downloadPromptCard.visibility = if (missing) View.VISIBLE else View.GONE
        }
        dataManager.onDataChanged = { reapplyStyle ->
            downloadPromptCard.visibility = View.GONE
            if (reapplyStyle) mapController.reapplyStyle()
        }
        dataManager.onProgress = { visible, label, pct -> settings.setProgress(visible, label, pct) }
        dataManager.onStatusChanged = { settings.refreshStatus() }
        dataManager.onCenterProgress = { show ->
            centerProgress.visibility = if (show) View.VISIBLE else View.GONE
        }

        // In-app offline routing (nav/ package). The only MainActivity wiring:
        // place-card "מסלול" tap -> route from the device location -> draw +
        // summary dialog. DataManager unpacks the graph with the main download.
        routingManager = RoutingManager(filesDir, lifecycleScope)
        placeCard.onRouteTo = { place -> onRouteToPlace(place) }

        setContentView(root)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        mapView.onCreate(savedInstanceState)
        mapController.setup()
        searchController.attach(searchBox)
        dataManager.checkFiles()
        locationController.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        locationController.onRequestPermissionsResult(grantResults)
    }

    // ---- First-run prompt: check only, never auto-download ---------------------

    private fun buildDownloadPrompt(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            background = rounded(Color.WHITE, 20f)
            elevation = dp(6).toFloat()
        }
        card.addView(TextView(this).apply {
            text = "ברוכים הבאים ל-PocketIL"
            textSize = 17f; typeface = fonts.bold; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
        })
        card.addView(TextView(this).apply {
            text = "לשימוש באפליקציה צריך להוריד פעם אחת את קבצי הנתונים (מסד עסקים + מפה + ניווט), או לייבא אותם מהמכשיר. ההורדה מתבצעת רק בבחירתך, ממסך ההגדרות."
            textSize = 14f; typeface = fonts.regular; setTextColor(Palette.textSecondary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(0, dp(4), 0, 0)
        })
        val open = TextView(this).apply {
            text = "פתיחת ההגדרות"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = fonts.medium
            background = rounded(Palette.googleBlue, 24f)
            setOnClickListener {
                downloadPromptCard.visibility = View.GONE
                settings.open()
            }
        }
        card.addView(open, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)).apply {
            setMargins(0, dp(10), 0, 0)
        })
        return card
    }

    // ---- In-app routing (nav/) -----------------------------------------------

    private fun onRouteToPlace(place: io.github.jcool_j.pocketil.data.Place) {
        val from = locationController.deviceLocation
        if (from == null) {
            android.widget.Toast.makeText(this, "אין מיקום נוכחי עדיין", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        android.widget.Toast.makeText(this, "מחשב מסלול…", android.widget.Toast.LENGTH_SHORT).show()
        routingManager.route(from, LatLng(place.lat, place.lon)) { route, err ->
            if (route == null) {
                android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show()
            } else {
                showRoute(route)
            }
        }
    }

    /** Draws the route polyline and shows the distance/ETA + Hebrew steps. */
    private fun showRoute(route: RoutingManager.Route) {
        val m = mapController.map ?: return
        routeLine?.let { m.removePolyline(it) }
        routeLine = m.addPolyline(PolylineOptions()
            .addAll(route.points)
            .color(Palette.googleBlue)
            .width(5f))
        AlertDialog.Builder(this)
            .setTitle("מסלול · ${route.distanceText} · ${route.durationText}")
            .setMessage(route.instructions.joinToString("\n"))
            .setPositiveButton("סגור", null)
            .setNeutralButton("ניקוי המסלול") { _, _ ->
                routeLine?.let { mapController.map?.removePolyline(it) }
                routeLine = null
            }
            .show()
    }

    // ---- Helpers & lifecycle --------------------------------------------------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (screenState.top == ScreenState.Layer.SETTINGS) settings.close()
        else super.onBackPressed()
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onResume() {
        super.onResume()
        mapView.onResume()
        if (locationController.hasPermission) locationController.start()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
        locationController.stop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() { super.onDestroy(); directory.close(); mapView.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }
}
