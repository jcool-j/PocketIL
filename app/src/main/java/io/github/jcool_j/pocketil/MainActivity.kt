package io.github.jcool_j.pocketil

import android.app.AlertDialog
import android.widget.Toast
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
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
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import io.github.jcool_j.pocketil.data.AppUpdater
import io.github.jcool_j.pocketil.data.DataManager
import io.github.jcool_j.pocketil.data.Geo
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.SavedStore
import io.github.jcool_j.pocketil.location.LocationController
import io.github.jcool_j.pocketil.location.TransitCadence
import io.github.jcool_j.pocketil.map.MapController
import io.github.jcool_j.pocketil.map.OfflineMapView
import io.github.jcool_j.pocketil.map.MapStyleManager
import io.github.jcool_j.pocketil.map.MarkerManager
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.nav.RoutingManager
import io.github.jcool_j.pocketil.ui.panelConfirmation
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.RouteUiState
import io.github.jcool_j.pocketil.places.PlaceBottomSheet
import io.github.jcool_j.pocketil.places.PlaceCorrection
import io.github.jcool_j.pocketil.search.SearchController
import io.github.jcool_j.pocketil.ui.buildDownloadPrompt
import io.github.jcool_j.pocketil.ui.CategoryChipsView
import io.github.jcool_j.pocketil.ui.BottomNavBar
import io.github.jcool_j.pocketil.ui.ModalSheet
import io.github.jcool_j.pocketil.ui.ResultsListView
import io.github.jcool_j.pocketil.ui.ResultsViewport
import io.github.jcool_j.pocketil.ui.SavedPanel
import io.github.jcool_j.pocketil.ui.ScreenState
import io.github.jcool_j.pocketil.ui.SettingsPanel
import io.github.jcool_j.pocketil.ui.Fonts
import io.github.jcool_j.pocketil.ui.palette
import io.github.jcool_j.pocketil.ui.isNight
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.iconView
import io.github.jcool_j.pocketil.ui.listRow
import io.github.jcool_j.pocketil.ui.sectionHeader
import io.github.jcool_j.pocketil.ui.MapControls
import io.github.jcool_j.pocketil.ui.rounded
import io.github.jcool_j.pocketil.ui.MapSearchBar
import io.github.jcool_j.pocketil.ui.mapOverlayHost
import io.github.jcool_j.pocketil.ui.MapSystemBars
import io.github.jcool_j.pocketil.ui.searchColumnWidth
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.jcool_j.pocketil.transit.OfflineTransitRoute
import io.github.jcool_j.pocketil.transit.TransitGuidance
import io.github.jcool_j.pocketil.transit.TransitGuidanceEvents
import io.github.jcool_j.pocketil.transit.TransitGuidanceService
import io.github.jcool_j.pocketil.transit.TransitPackInstaller
import io.github.jcool_j.pocketil.transit.TransitFootAccess
import io.github.jcool_j.pocketil.transit.TransitTripLeg
import io.github.jcool_j.pocketil.transit.TransitTripPlan
import io.github.jcool_j.pocketil.transit.TransitTripPoint
import io.github.jcool_j.pocketil.transit.TransitCoordinate
import io.github.jcool_j.pocketil.ui.route.TransitRoutePresentation
import java.time.Clock
import org.maplibre.android.MapLibre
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
    private lateinit var systemBars: MapSystemBars
    private lateinit var chromeRoot: FrameLayout
    private lateinit var topChrome: View
    private lateinit var searchBar: MapSearchBar
    private lateinit var searchBox: EditText
    private lateinit var resultsScroll: ResultsViewport
    private lateinit var resultsList: LinearLayout
    private lateinit var centerProgress: ProgressBar
    private lateinit var downloadPromptCard: ScrollView
    private lateinit var mapControls: MapControls
    private lateinit var chips: CategoryChipsView
    private lateinit var bottomBar: BottomNavBar
    private lateinit var savedPanel: SavedPanel
    private var restoreExplore: (() -> Unit)? = null
    private lateinit var savedStore: SavedStore
    private lateinit var layersSheet: ModalSheet
    private lateinit var moreSheet: ModalSheet
    private lateinit var routePanel: RoutePanel
    private lateinit var crashReporter: CrashReporter
    private lateinit var directory: DirectoryDb

    private lateinit var fonts: Fonts

    private val screenState = ScreenState()
    private lateinit var locationController: LocationController
    private lateinit var styleManager: MapStyleManager
    private lateinit var markerManager: MarkerManager
    private lateinit var mapController: MapController
    private lateinit var resultsView: ResultsListView
    private lateinit var searchController: SearchController
    private lateinit var searchAreaButton: TextView
    private lateinit var resumeRoute: TextView
    private var resultFrameId = 0L
    private var mappedResults: List<Place> = emptyList()
    private lateinit var placeCard: PlaceBottomSheet
    private lateinit var dataManager: DataManager
    private lateinit var routingManager: RoutingManager
    private var transitJob: Job? = null
    private var transitRouteShowing = false
    /** True while the plan being followed is a walk-only trip. */
    private var walkOnlyGuidance = false
    private var routeRequestId = 0
    private var routeDestination: Place? = null
    private var displayedRoute: RoutingManager.Route? = null
    private lateinit var guidanceView: io.github.jcool_j.pocketil.ui.route.GuidanceView
    private var navSession: io.github.jcool_j.pocketil.nav.NavigationSession? = null
    private var navDestination: Place? = null
    private var navRerouting = false
    private var navLastReroute = 0L
    private var isImeVisible = false
    private class PendingMarker(val place: Place, val focus: Boolean)
    private var pendingMarker: PendingMarker? = null
    private var returnToList: (() -> Unit)? = null
    private var offlineDataMissing = false
    private lateinit var settings: SettingsPanel

    private val transitHistory by lazy { io.github.jcool_j.pocketil.transit.TransitHistory(this) }
    private lateinit var transitInstaller: TransitPackInstaller
    private var transitBusy = false
    @Volatile private var transitEngine: OfflineTransitRoute? = null

    private val transitImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            runTransitWork("קורא את הקובץ") { report ->
                val input = contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot open the file")
                input.use {
                    transitInstaller.importPack(it, { progress -> report(progress.label, progress.percent) }, kotlin.coroutines.coroutineContext::ensureActive)
                }
                requireTransitInstalled()
            }
        }

    private val transitExportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@registerForActivityResult
            runTransitWork("שומר את הקובץ") { report ->
                val output = contentResolver.openOutputStream(uri) ?: throw java.io.IOException("cannot open the file")
                output.use { transitInstaller.exportPack(it) }
                report("הקובץ נשמר", 100)
            }
        }

    private fun localFile(name: String?, mime: String) =
        Intent(if (name == null) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            if (name != null) putExtra(Intent.EXTRA_TITLE, name)
        }

    private fun privateDataAction(block: suspend () -> Unit) {
        lifecycleScope.launch {
            try { block() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                Toast.makeText(this@MainActivity, "הפעולה נכשלה. בדקו את הקובץ ואת המקום הפנוי.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun saveLocal(bytes: () -> ByteArray) =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data?.takeIf { result.resultCode == RESULT_OK && it.scheme == "content" }
                ?: return@registerForActivityResult
            privateDataAction {
                withContext(Dispatchers.IO) {
                    val data = bytes()
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(data) }
                }
                Toast.makeText(this, "הקובץ נשמר", Toast.LENGTH_SHORT).show()
            }
        }

    // Keep the preview in RAM only. If Android reclaims this activity while
    // the picker is open, never write stale data from another place.
    private var correctionDraft: String? = null
    private val correctionFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = correctionDraft
        correctionDraft = null
        val uri = result.data?.data?.takeIf { result.resultCode == RESULT_OK && it.scheme == "content" }
            ?: return@registerForActivityResult
        if (text == null) {
            Toast.makeText(this, "הטיוטה כבר אינה זמינה. הכינו אותה שוב.", Toast.LENGTH_LONG).show()
        } else privateDataAction {
            withContext(Dispatchers.IO) {
                checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
            }
            Toast.makeText(this, "הטיוטה נשמרה במכשיר בלבד", Toast.LENGTH_SHORT).show()
        }
    }

    private val diagnosticsFile = saveLocal {
        val parts = dataManager.installedFiles()
        @Suppress("DEPRECATION")
        val code = packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
        LocalDiagnostics(code, android.os.Build.VERSION.SDK_INT,
            getSystemService(android.app.ActivityManager::class.java).isLowRamDevice,
            parts.mapBytes != null, parts.directoryBytes != null, parts.routingPresent,
            transitInstaller.status().installed, directory.isOpen, directory.hasFts5, directory.hasRtree).encode()
    }

    private val backupFile = saveLocal { savedStore.backup() }
    private val reportFile = saveLocal { crashReporter.sanitized() }
    private val restoreFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data?.takeIf { result.resultCode == RESULT_OK && it.scheme == "content" }
            ?: return@registerForActivityResult
        privateDataAction {
            val incoming = withContext(Dispatchers.IO) {
                checkNotNull(contentResolver.openInputStream(uri)).use { savedStore.readBackup(it) }
            }
            AlertDialog.Builder(this).setTitle("הוספה למקומות השמורים")
                .setMessage("בקובץ ${incoming.size} מקומות. שמורים קיימים יישארו ללא שינוי. המשיכו רק אם הקובץ מוכר לכם.")
                .setNegativeButton("ביטול", null).setPositiveButton("הוספה") { _, _ ->
                    privateDataAction {
                        val count = withContext(Dispatchers.IO) { savedStore.merge(incoming) }
                        if (savedPanel.isOpen) savedPanel.refresh()
                        Toast.makeText(this, "נוספו $count מקומות", Toast.LENGTH_SHORT).show()
                    }
                }.show()
        }
    }

    private val importPackLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { dataManager.importPack(it) }
        }

    // Update-check results shown as the settings row subtitles (inform only;
    // downloads start only from the user's own tap).
    private var dataUpdateStatus: String? = null
    private lateinit var appUpdater: AppUpdater
    private val appInstallPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (::appUpdater.isInitialized) appUpdater.onPermissionResult()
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
        crashReporter = CrashReporter.install(this)
        MapLibre.getInstance(this)
        directory = DirectoryDb(this)

        fonts = Fonts(assets)
        locationController = LocationController(this)
        // A grant can deliver the first usable GPS fix after the map is ready.
        // Once the camera has moved, resuming or receiving GPS must not hijack it.
        var awaitingFirstFix = savedInstanceState == null
        locationController.onLocationFix = { fix ->
            if (::mapControls.isInitialized) mapControls.locationButton.setColorFilter(palette.accent)
            if (awaitingFirstFix && screenState.top == ScreenState.Layer.MAP) {
                mapController.centerOn(fix, 14.0, animate = false)
            }
            awaitingFirstFix = false
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }
        val windowRoot = FrameLayout(this)
        mapView = OfflineMapView(this)
        windowRoot.addView(mapView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        systemBars = MapSystemBars(this)
        windowRoot.addView(systemBars, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val root = mapOverlayHost { width, height ->
            if (::savedPanel.isInitialized) savedPanel.placeInHost(width, height)
        }
        chromeRoot = root
        windowRoot.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout())
            systemBars.safe = safe
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (isImeVisible != imeVisible) {
                isImeVisible = imeVisible
                if (!imeVisible) searchController.keyboardDismissed()
                updateChrome()
                if (!imeVisible) revealPendingMarker()
            }
            val params = root.layoutParams as FrameLayout.LayoutParams
            val bottom = maxOf(safe.bottom, keyboard.bottom)
            if (params.leftMargin != safe.left || params.topMargin != safe.top ||
                params.rightMargin != safe.right || params.bottomMargin != bottom) {
                params.setMargins(safe.left, safe.top, safe.right, bottom)
                root.layoutParams = params
            }
            insets
        }

        val topContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        topChrome = topContainer
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val params = topContainer.layoutParams as FrameLayout.LayoutParams
            val column = searchColumnWidth(root.width, mapView.width > mapView.height)
            if (params.width != column) {
                params.width = column
                topContainer.layoutParams = params
            }
            updateResultsPlacement()
            updateFabOffset()
            updateMapChrome()
        }
        searchBar = MapSearchBar(this, fonts, { searchController.dismiss() }, ::openOfflineData)
        searchBox = searchBar.input
        topContainer.addView(searchBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // Category chips under the search bar (hidden while results are up)
        chips = CategoryChipsView(this, fonts)
        chips.moreIconRes = R.drawable.ic_more_categories
        chips.onMore = { showMoreCategories() }
        chips.setCategories(defaultCategories())
        topContainer.addView(chips.view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        searchAreaButton = pillButton(fonts, "חפש באזור הזה", R.drawable.ic_refresh_24, false) {
            mapController.visibleArea(searchAreaInsets())?.let { (area, center) ->
                mapController.clearAddressPoint()
                searchController.searchArea(area, center)
            }
        }.apply {
            visibility = View.GONE
            isFocusable = true
            elevation = dp(3).toFloat()
        }
        topContainer.addView(searchAreaButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })
        resumeRoute = pillButton(fonts, "פרטי המסלול", R.drawable.ic_route_24, false) {
            val route = displayedRoute ?: return@pillButton
            val place = navDestination ?: return@pillButton
            showRoutePreview(place, route)
        }.apply {
            visibility = View.GONE
            elevation = dp(3).toFloat()
        }
        topContainer.addView(resumeRoute, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })
        root.addView(topContainer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(8), dp(12), 0)
        })

        // ---- Search suggestions above the map; settled results dock below it
        resultsScroll = ResultsViewport(this)
        resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.setContent(resultsList)
        resultsScroll.background = rounded(palette.surface, 16f)
        resultsScroll.elevation = dp(2).toFloat()
        resultsScroll.visibility = View.GONE
        root.addView(resultsScroll, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12), dp(68), dp(12), dp(8))
        })

        topContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateResultsPlacement()
            updateFabOffset()
            updateMapChrome()
        }
        resultsScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateFabOffset()
            updateMapChrome()
        }

        mapControls = MapControls(this, ::showLayersDialog) {
            // Ask for the permission on first tap instead of just toasting.
            try {
                if (!locationController.hasPermission) locationController.start()
                else mapController.goToMyLocation()
            } catch (e: Exception) {
                CrashReporter.logNonFatal("MainActivity.myLocationFab", e)
                android.widget.Toast.makeText(this, "לא ניתן לגשת למיקום כרגע",
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(mapControls, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ---- Business card
        placeCard = PlaceBottomSheet(this, fonts)
        placeCard.refPoint = { mapController.refPoint() }
        placeCard.buildView()
        placeCard.card.visibility = View.GONE
        root.addView(placeCard.card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- First-run card: data missing (NO auto-download - user chooses)
        val prompt = buildDownloadPrompt(fonts, ::confirmFirstRunDownload, ::openOfflineData)
        downloadPromptCard = ScrollView(this).apply {
            background = rounded(palette.surface, 24f)
            clipToOutline = true
            elevation = dp(6).toFloat()
            addView(prompt, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        downloadPromptCard.visibility = View.GONE
        downloadPromptCard.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateFabOffset()
            updateMapChrome()
        }
        root.addView(downloadPromptCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), dp(72), dp(12), dp(82))
        })

        appUpdater = AppUpdater(this, appInstallPermission::launch) {
            settings.refreshMain()
            updateBadges()
        }
        // ---- Settings panel (full screen, own "tab" for data downloads)
        settings = SettingsPanel(this, fonts, screenState,
            installedFiles = { dataManager.installedFiles() },
            onDownload = { dataManager.startDownload() },
            onImportPack = { importPackLauncher.launch(arrayOf("*/*")) },
            onCheckDataUpdate = {
                dataUpdateStatus = "בודק..."
                settings.refreshMain()
                dataManager.checkDataUpdate { msg ->
                    dataUpdateStatus = msg
                    settings.refreshMain()
                    updateBadges()
                }
            },
            dataUpdateText = { dataUpdateStatus },
            onCheckAppUpdate = { appUpdater.check(silent = false) },
            appUpdateState = { appUpdater.state },
            onDelete = { dataManager.delete() },
            transitStatus = {
                val status = transitInstaller.status()
                io.github.jcool_j.pocketil.ui.TransitPanelStatus(
                    status.installed, status.first, status.last, status.bytes, transitInstaller.canRollback())
            },
            onDepartures = ::showDepartures,
            onTransitHistory = ::showTransitHistory,
            onTransitImport = { transitImportLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            onTransitExport = { transitExportLauncher.launch("pocketil-transit.zip") },
            onTransitRollback = {
                runTransitWork("בודק את החבילה הקודמת") {
                    transitInstaller.rollback(kotlin.coroutines.coroutineContext::ensureActive)
                    requireTransitInstalled()
                }
            },
            onStorageDetails = ::showStorageDetails,
            onTransitDelete = { deleteTransitPack() },
            onClearSearchHistory = { searchController.clearHistory() },
            onShortcut = ::showShortcut,
            onBackup = {
                AlertDialog.Builder(this).setTitle("גיבוי מקומות שמורים")
                    .setMessage("הקובץ אינו מוצפן וכולל מיקומים ופרטי קשר. שמרו אותו בתיקייה פרטית במכשיר.")
                    .setNegativeButton("ביטול", null).setPositiveButton("בחירת קובץ") { _, _ ->
                        backupFile.launch(localFile("pocketil-favorites.json", "application/json"))
                    }.show()
            },
            onRestore = { restoreFile.launch(localFile(null, "*/*")) },
            onDiagnosticsExport = {
                AlertDialog.Builder(this).setTitle("שמירת דוח אבחון?")
                    .setMessage("הדוח כולל את גרסאות האפליקציה ואנדרואיד, סיווג זיכרון, מצב החבילות ואינדקסי החיפוש. אין בו מיקום או היסטוריה. הדוח לא יישלח.")
                    .setNegativeButton("ביטול", null)
                    .setPositiveButton("בחירת קובץ") { _, _ ->
                        diagnosticsFile.launch(localFile("pocketil-diagnostics.txt", "text/plain"))
                    }.show()
            },
            onShareCrashLog = { reportFile.launch(localFile("pocketil-crash.txt", "text/plain")) },
            hasCrashLog = { crashReporter.hasLog },
            diagnosticsText = { directory.diagnostics() })
        val settingsView = settings.buildView()
        settingsView.visibility = View.GONE
        settingsView.setPadding(0, 0, 0, dp(66))
        root.addView(settingsView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        settings.onClose = { updateChrome() }

        // ---- Bottom navigation bar (stage 3): Explore / Saved / Settings.
        // The tab set is a plain list - renaming or reordering is trivial.
        bottomBar = BottomNavBar(this, fonts)
        bottomBar.build(listOf(
            BottomNavBar.TabSpec(BottomNavBar.Tab.EXPLORE, "גילוי", R.drawable.ic_explore_24),
            BottomNavBar.TabSpec(BottomNavBar.Tab.SAVED, "שמורים", R.drawable.ic_bookmark_24),
            BottomNavBar.TabSpec(BottomNavBar.Tab.SETTINGS, "הגדרות", R.drawable.ic_settings_24),
        ))
        bottomBar.onTabSelected = { tab -> onTabSelected(tab) }

        // ---- Saved places tab
        savedStore = SavedStore(this)
        savedPanel = SavedPanel(this, fonts, savedStore, refPoint = { mapController.refPoint() },
            onOpen = { openSavedPlace(it, focus = true) })
        val savedView = savedPanel.buildView()
        savedView.visibility = View.GONE
        savedView.setPadding(0, 0, 0, dp(66))
        root.addView(savedView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        savedPanel.onClose = {
            ++resultFrameId
            mapController.clearResultPins()
            screenState.exit(ScreenState.Layer.SAVED)
            restoreExplore?.invoke()
            restoreExplore = null
            updateChrome()
        }
        savedPanel.onContentsChanged = { showSavedMap(frame = true) }
        savedPanel.onResize = { updateChrome() }
        savedView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (savedPanel.isOpen && (l != ol || t != ot || r != or || b != ob)) {
                updateMapChrome()
                if (savedPanel.exposesMap) frameResultsOnMap(savedPanel.places)
            }
        }

        root.addView(bottomBar.view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        bottomBar.view.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            for (panel in listOf(settingsView, savedView)) {
                if (panel.paddingBottom != view.height) {
                    panel.setPadding(panel.paddingLeft, panel.paddingTop, panel.paddingRight, view.height)
                }
            }
            val promptParams = downloadPromptCard.layoutParams as FrameLayout.LayoutParams
            val promptBottom = view.height + dp(12)
            if (promptParams.bottomMargin != promptBottom) {
                promptParams.bottomMargin = promptBottom
                downloadPromptCard.layoutParams = promptParams
            }
            updateFabOffset()
            updateMapChrome()
        }

        // ---- Modal sheets (layers, route steps) - above everything
        layersSheet = ModalSheet(this, fonts)
        root.addView(layersSheet.buildView(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        moreSheet = ModalSheet(this, fonts)
        root.addView(moreSheet.buildView(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        routePanel = RoutePanel(this, fonts)
        root.addView(routePanel.buildView(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        guidanceView = io.github.jcool_j.pocketil.ui.route.GuidanceView(this, fonts)
        root.addView(guidanceView.build(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        transitCard = io.github.jcool_j.pocketil.ui.route.TransitGuidanceCard(this, fonts)
        root.addView(transitCard.build(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        transitCard.onStop = ::stopTransitGuidance
        guidanceView.onEnd = ::stopNavigation
        guidanceView.onRecenter = {
            locationController.deviceLocation?.let { mapController.centerOn(it, 17.0, true) }
        }
        guidanceView.onBottomOcclusionChanged(::updateMapChrome)

        centerProgress = ProgressBar(this)
        centerProgress.visibility = View.GONE
        root.addView(centerProgress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        styleManager = MapStyleManager(this)
        markerManager = MarkerManager(isNight)
        mapController = MapController(this, lifecycleScope, mapView, directory,
            styleManager, markerManager, locationController)
        resultsView = ResultsListView(resultsScroll, resultsList, fonts)
        resultsScroll.onClose = { searchController.dismiss() }
        resultsView.onPlaceSelected = { place -> openSearchResult(place, focus = true) }
        searchController = SearchController(lifecycleScope, directory,
            refPoint = { mapController.refPoint() }, resultsView = resultsView)
        placeCard.onFocusPlace = { place ->
            pendingMarker = PendingMarker(place, focus = true)
            revealPendingMarker()
        }
        placeCard.onShown = {
            pendingMarker = null
            if (returnToList == null) searchController.dismiss()
            mapController.selectMarker(placeCard.shownBusiness)
            chips.view.visibility = View.GONE
            screenState.enter(ScreenState.Layer.PLACE)
            updateChrome()
        }
        placeCard.onStateChanged = { updateFabOffset() }
        placeCard.onDismissed = {
            pendingMarker = null
            // The highlight belongs to the card, including a direct map tap
            // with no list to restore. Keep the underlying business layer.
            mapController.selectMarker(null)
            val restore = returnToList
            returnToList = null
            if (screenState.top == ScreenState.Layer.PLACE) {
                screenState.exit(ScreenState.Layer.PLACE)
                restore?.invoke()
            }
            if (resultsView.content == ResultsListView.Content.NONE) chips.view.visibility = View.VISIBLE
            updateChrome()
        }
        placeCard.card.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateFabOffset()
            updateMapChrome()
        }
        mapController.onEmptyMapTap = searchController::dismissForEmptyMapTap
        mapController.onMapGesture = {
            routePanel.offerOverview()
            if (navActive()) guidanceView.pauseFollowing()
        }
        mapController.onViewportMoving = {
            awaitingFirstFix = false
            searchController.onMapMoved(false)
        }
        mapController.onViewportChangedByGesture = {
            searchController.onMapMoved(searchAreaAvailable())
        }
        searchController.onAreaActionVisibility = ::updateSearchAreaButton
        searchController.onAddressSelected = { address ->
            placeCard.hide()
            val point = LatLng(address.lat, address.lon)
            mapController.showAddressPoint(point)
            mapController.centerOn(point, if (address.number == null) 15.0 else 16.0, animate = true)
        }
        mapController.onPlaceSelected = { place ->
            val match = mappedResults.firstOrNull { it.id == place.id }
            if (savedPanel.isOpen) {
                openSavedPlace(place, focus = false)
            } else if (match != null && (resultsScroll.isShown || returnToList != null)) {
                if (resultsScroll.isShown) openSearchResult(match, focus = false)
                else placeCard.showPlace(match, focus = false)
            } else {
                returnToList = null
                placeCard.showPlace(place, focus = false)
            }
            pendingMarker = placeCard.shownBusiness?.let { PendingMarker(it, focus = false) }
            revealPendingMarker()
        }
        mapController.onPointSelected = { point ->
            returnToList = null
            placeCard.showPoint(point)
        }
        mapController.onAreaResults = { header, places ->
            if (screenState.top == ScreenState.Layer.PLACE && resultsView.content == ResultsListView.Content.NONE) {
                resultsView.show(header, places)
            }
            // A dropped point gets its "near <address>" line from the same
            // nearby lookup (sorted by distance, so first is closest).
            val nearest = places.firstOrNull()
            placeCard.updatePointVicinity(nearest?.let {
                "ליד " + (io.github.jcool_j.pocketil.places.PlaceDetails(it).address ?: it.name)
            })
        }
        resultsView.onPlacesShown = { places ->
            mappedResults = places
            mapController.showResultPins(places)
            if (!resultsView.keepCamera && resultsView.isDocked) frameResultsOnMap(places)
        }
        resultsView.onOptionsApplied = { places ->
            mappedResults = places
            mapController.showResultPins(places)
        }
        resultsView.onVisibilityChanged = { visible ->
            if (visible && resultsView.content != ResultsListView.Content.GENERIC) mapController.selectMarker(null)
            returnToList = null
            if (visible && resultsView.content != ResultsListView.Content.GENERIC) placeCard.hide()
            ++resultFrameId
            mappedResults = emptyList()
            if (!searchController.showingAddress) mapController.clearAddressPoint()
            mapController.clearResultPins()
            if (visible) screenState.enter(ScreenState.Layer.RESULTS)
            else {
                screenState.exit(ScreenState.Layer.RESULTS)
            }
            val categoryVisible = resultsView.categoryLabel != null
            if (!categoryVisible) chips.clearSelection()
            chips.view.visibility = if ((!visible || categoryVisible) && !placeCard.card.isShown) View.VISIBLE else View.GONE
            updateChrome()
        }
        // A free-text query takes over from the chips, and vice versa.
        searchBox.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable) {
                if (s.isNotEmpty()) chips.clearSelection()
            }
        })
        chips.onSelectionChanged = searchController::selectCategory
        transitInstaller = TransitPackInstaller(filesDir)
        dataManager = DataManager(this, lifecycleScope, directory)
        dataManager.onMissingData = { missing ->
            offlineDataMissing = missing
            updateChrome()
        }
        dataManager.onDataChanged = { reapplyStyle ->
            if (returnToList != null) discardPlaceOrigin()
            offlineDataMissing = false
            settings.setTransferError(null)
            updateChrome()
            if (reapplyStyle) mapController.reapplyStyle()
            searchController.refreshActiveRequest()
        }
        dataManager.onProgress = { visible, label, pct -> settings.setProgress(visible, label, pct) }
        dataManager.onStatusChanged = { settings.refreshStatus() }
        dataManager.onTransferFailure = settings::setTransferError
        dataManager.onCenterProgress = { show ->
            settings.setImportInProgress(show)
            centerProgress.visibility = if (show) View.VISIBLE else View.GONE
        }

        // In-app offline routing (nav/ package). The only MainActivity wiring:
        // place-card "מסלול" tap -> route from the device location -> draw +
        // summary dialog. DataManager unpacks the graph with the main download.
        routingManager = RoutingManager(filesDir, lifecycleScope)
        routePanel.onBoundsChanged = {
            updateMapChrome()
            if (routePanel.isShowing) displayedRoute?.let { frameRouteOnMap(it.points) }
        }
        routePanel.onOverview = { displayedRoute?.let { frameRouteOnMap(it.points) } }
        routePanel.onDismiss = {
            routeRequestId++
            transitJob?.cancel()
            // Closing the transit panel ends the trip it was showing, card included.
            if (transitGuidance != null) stopTransitGuidance()
            transitPlan = null
            transitDestination = null
            if (transitRouteShowing) clearRoute()
            transitRouteShowing = false
            routeDestination = null
            updateChrome()
            displayedRoute?.let { frameRouteOnMap(it.points) }
        }
        routePanel.onRetry = { routeDestination?.let(::onRouteToPlace) }
        routePanel.onClearRoute = ::clearRoute
        routePanel.onStartNavigation = ::startNavigation
        locationController.onGuidanceFix = { loc -> onGuidanceFix(loc) }
        routePanel.onOpenSettings = ::openOfflineData
        placeCard.onRouteTo = ::onRouteToPlace
        // The ordinary route UI can be validated locally with a separately
        // pinned private pack. Release builds expose no unready option.
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        applyTransitAvailability()
        if (placeCard.onTransitRouteTo == null) {
            OfflineTransitRoute.forLocalDebug(filesDir, debuggable)?.let { engine ->
                placeCard.onTransitRouteTo = { place -> onTransitRouteToPlace(place, engine) }
                placeCard.onWalkRouteTo = { place -> onWalkRouteToPlace(place, engine) }
            }
        }
        placeCard.onReport = { place ->
            PlaceCorrection.show(this, place) { preview ->
                correctionDraft = preview
                try {
                    correctionFile.launch(localFile("pocketil-correction.txt", "text/plain"))
                } catch (_: android.content.ActivityNotFoundException) {
                    correctionDraft = null
                    Toast.makeText(this, "אין בורר קבצים זמין במכשיר", Toast.LENGTH_LONG).show()
                }
            }
        }
        placeCard.isSaved = { p -> savedStore.contains(p.id) }
        placeCard.onSaveToggle = { p ->
            val nowSaved = savedStore.toggle(p)
            if (savedPanel.isOpen) savedPanel.refresh()
            nowSaved
        }

        setContentView(windowRoot)
        root.requestFocus()
        ViewCompat.requestApplyInsets(windowRoot)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        mapView.onCreate(savedInstanceState)
        mapController.setup(restoreCamera = savedInstanceState != null)
        searchController.attach(searchBox)
        searchController.onFocusChanged = { focused ->
            searchBar.setEditing(focused || screenState.top == ScreenState.Layer.RESULTS)
            updateResultsPlacement()
        }
        installBackHandling()
        updateChrome()
        dataManager.checkFiles()
        locationController.start()
        // Auto update check LAST: it reads dataManager/bottomBar, so it must
        // run only after every lateinit above is assigned.
        maybeAutoCheckUpdates()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4711 && transitGuidanceActive) {
            if (grantResults.firstOrNull() != android.content.pm.PackageManager.PERMISSION_GRANTED)
                Toast.makeText(this, "ללא הרשאת התראות שלבי הניווט יוצגו רק באפליקציה", Toast.LENGTH_LONG).show()
            else TransitGuidanceService.refresh()
        }
        if (requestCode == LocationController.REQUEST_CODE) locationController.onRequestPermissionsResult(grantResults)
    }

    // ---- First-run prompt: check only, never auto-download ---------------------

    // ---- Stage 3 shell: category chips, layers FAB, sheet-aware buttons -----

    /** List rows and map pins share an origin. Preserve the exact sheet,
     * scroll offset and viewport. A later gesture on the card wins. */
    private fun openSearchResult(place: Place, focus: Boolean) {
        ++resultFrameId
        val restoreCamera = if (resultsView.isDocked) mapController.rememberCamera() else null
        val restore = resultsView.pauseForPlace()
        returnToList = {
            screenState.enter(ScreenState.Layer.RESULTS)
            restore()
            chips.view.visibility = if (resultsView.categoryLabel != null) View.VISIBLE else View.GONE
            restoreCamera?.invoke()
        }
        placeCard.showPlace(place, focus)
    }

    private fun showSavedMap(frame: Boolean) {
        updateChrome()
        val places = savedPanel.places
        mapController.selectMarker(null)
        mapController.showResultPins(places, saved = true)
        if (frame && savedPanel.exposesMap && places.isNotEmpty()) frameResultsOnMap(places)
    }

    private fun openSavedPlace(place: Place, focus: Boolean) {
        ++resultFrameId
        val explore = restoreExplore
        restoreExplore = null
        val savedCamera = mapController.rememberCamera()
        val restore = savedPanel.pauseForPlace()
        returnToList = {
            restore()
            restoreExplore = explore
            screenState.enter(ScreenState.Layer.SAVED)
            showSavedMap(frame = false)
            savedCamera()
        }
        placeCard.showPlace(place, focus)
    }

    private fun discardPlaceOrigin() {
        if (returnToList != null) mapController.selectMarker(null)
        returnToList = null
        searchController.dismiss()
        placeCard.hide()
    }

    private fun onTabSelected(tab: BottomNavBar.Tab) {
        discardPlaceOrigin()
        when (tab) {
            BottomNavBar.Tab.EXPLORE -> {
                if (settings.isOpen) settings.close()
                if (savedPanel.isOpen) savedPanel.close()
            }
            BottomNavBar.Tab.SAVED -> {
                if (settings.isOpen) settings.close()
                if (!savedPanel.isOpen) restoreExplore = mapController.rememberCamera()
                screenState.enter(ScreenState.Layer.SAVED)
                savedPanel.open()
            }
            BottomNavBar.Tab.SETTINGS -> {
                if (savedPanel.isOpen) savedPanel.close()
                settings.open()
            }
        }
        updateChrome()
    }

    private var firstRunConfirm: android.app.AlertDialog? = null

    /** The only way the welcome card starts a download: an explicit confirm tap. */
    private fun confirmFirstRunDownload() {
        if (firstRunConfirm?.isShowing == true) return
        firstRunConfirm = this.run {
            panelConfirmation(fonts,
                "להוריד את נתוני המפה?",
                "ההורדה חד-פעמית, דורשת חיבור לאינטרנט ותופסת נפח אחסון משמעותי בטלפון. כדאי להתחבר ל-Wi-Fi. אפשר לעקוב אחרי ההתקדמות במסך נתוני אופליין.",
                "התחלת ההורדה", onDismiss = { firstRunConfirm = null }, positiveColor = palette.accent) {
                openOfflineData(); dataManager.startDownload()
            }
        }
    }

    private fun openOfflineData() {
        discardPlaceOrigin()
        if (savedPanel.isOpen) savedPanel.close()
        settings.openOfflineData()
        updateChrome()
    }

    // Closing the IME is asynchronous. The first frame with a place card can
    // still have keyboard-sized insets, making a visible marker appear covered.
    private fun revealPendingMarker() {
        val request = pendingMarker ?: return
        if (isImeVisible) return
        chromeRoot.doOnPreDraw {
            if (pendingMarker !== request || isImeVisible) return@doOnPreDraw
            pendingMarker = null
            val place = request.place
            if (placeCard.shownBusiness === place && placeCard.card.isShown) {
                updateMapChrome()
                mapController.revealMarker(LatLng(place.lat, place.lon), request.focus)
            }
        }
    }

    /** Bar visible on the three tabs; hidden under place sheet / results /
     * modal sheets. Also re-parks the floating buttons. */
    private fun updateChrome() {
        savedPanel.placeInHost(chromeRoot.width, chromeRoot.height)
        val saved = screenState.top == ScreenState.Layer.SAVED
        val panel = saved || screenState.top == ScreenState.Layer.SETTINGS
        searchBar.setEditing(searchBox.hasFocus() || screenState.top == ScreenState.Layer.RESULTS)
        val routing = navActive() || transitGuidanceActive || routePanel.isShowing
        topChrome.visibility = if (panel || routing) View.GONE else View.VISIBLE
        val modal = layersSheet.isShowing || moreSheet.isShowing
        mapController.placeSelectionEnabled = !routing
        val behind = if (panel || modal) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        mapView.importantForAccessibility = if (saved && savedPanel.exposesMap && !modal)
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else behind
        topChrome.importantForAccessibility = behind
        resultsScroll.importantForAccessibility = behind
        placeCard.card.importantForAccessibility = behind
        val tabLayer = when (screenState.top) {
            ScreenState.Layer.MAP, ScreenState.Layer.SETTINGS, ScreenState.Layer.SAVED -> true
            else -> false
        }
        bottomBar.view.visibility =
            if (tabLayer && !isImeVisible && !modal && !routing) View.VISIBLE else View.GONE
        when (screenState.top) {
            ScreenState.Layer.MAP -> bottomBar.setSelected(BottomNavBar.Tab.EXPLORE)
            ScreenState.Layer.SETTINGS -> bottomBar.setSelected(BottomNavBar.Tab.SETTINGS)
            ScreenState.Layer.SAVED -> bottomBar.setSelected(BottomNavBar.Tab.SAVED)
            else -> Unit
        }
        downloadPromptCard.visibility = if (offlineDataMissing && screenState.top == ScreenState.Layer.MAP &&
            !isImeVisible && !modal && !routing) View.VISIBLE else View.GONE
        updateResultsPlacement()
        updateSearchAreaButton()
        updateFabOffset()
        updateMapChrome()
    }

    private fun updateResultsPlacement() {
        if (!::resultsView.isInitialized || returnToList != null) return
        val passive = !searchBox.hasFocus() && !isImeVisible
        val dock = resultsView.content.docksToMap(passive)
        val justDocked = dock && !resultsView.isDocked
        val top = topChrome.bottom + dp(8)
        val params = resultsScroll.layoutParams as FrameLayout.LayoutParams
        val side = chromeRoot.width >= dp(520) && (mapView.width > mapView.height || chromeRoot.width >= dp(760))
        resultsScroll.sidePanel = side
        val width = if (side) searchColumnWidth(chromeRoot.width, mapView.width > mapView.height)
            else if (dock) MATCH_PARENT else searchColumnWidth(chromeRoot.width, false)
        val gravity = (if (dock && !side) Gravity.BOTTOM else Gravity.TOP) or
            (if (side) Gravity.START else Gravity.CENTER_HORIZONTAL)
        val margin = if (dock && !side) 0 else dp(12)
        val bottomMargin = if (dock && !side) 0 else dp(8)
        if (params.gravity != gravity || params.topMargin != top || params.width != width ||
            params.leftMargin != margin || params.bottomMargin != bottomMargin) {
            params.width = width
            params.setMargins(margin, top, margin, bottomMargin)
            params.gravity = gravity
            params.topMargin = top
            resultsScroll.layoutParams = params
        }
        resultsView.setDocked(dock)
        if (justDocked && !resultsView.keepCamera && mappedResults.isNotEmpty()) {
            frameResultsOnMap(mappedResults)
        }
    }

    private fun resultsOnSide() = resultsScroll.visibility == View.VISIBLE && resultsScroll.sidePanel

    private fun reserveResultsColumn(insets: android.graphics.Rect) {
        if (!resultsOnSide()) return
        val occupied = resultsScroll.width + dp(12)
        if (chromeRoot.layoutDirection == View.LAYOUT_DIRECTION_RTL) insets.right += occupied
        else insets.left += occupied
    }

    private fun topResultsOcclusion(): Int =
        if (resultsScroll.visibility == View.VISIBLE && !resultsView.isDocked && !resultsOnSide()) resultsScroll.bottom else 0

    private fun bottomResultsOcclusion(): Int =
        if (resultsScroll.visibility == View.VISIBLE && resultsView.isDocked && !resultsOnSide())
            resultsScroll.height else 0

    /** Google-Maps-style chip categories, mapped to the category ids stored
     * in israel_directory.db (data-2026-12). */
    private fun defaultCategories(): List<CategoryChipsView.Category> = listOf(
        CategoryChipsView.Category("מסעדות", setOf("restaurant", "casual_eatery"), R.drawable.ic_category_restaurant),
        CategoryChipsView.Category("בתי קפה", setOf("cafe", "coffee_shop"), R.drawable.ic_category_coffee),
        CategoryChipsView.Category("תחנות דלק", setOf("gas_station", "fuel", "gas", "fueling_station"), R.drawable.ic_category_fuel),
        CategoryChipsView.Category("בתי מלון", setOf("hotel"), R.drawable.ic_category_hotel),
        CategoryChipsView.Category("סופרמרקט", setOf("supermarket", "grocery", "greengrocer"), R.drawable.ic_category_market),
        CategoryChipsView.Category("בתי מרקחת", setOf("pharmacy", "pharmacy_and_drug_store"), R.drawable.ic_category_pharmacy),
        CategoryChipsView.Category("בנקים וכספומטים", setOf("bank", "bank_or_credit_union", "atm"), R.drawable.ic_category_bank),
        CategoryChipsView.Category("חניה", setOf("parking", "parking_entrance"), R.drawable.ic_category_parking),
        CategoryChipsView.Category("קניונים", setOf("shopping_mall", "mall"), R.drawable.ic_category_shopping),
        CategoryChipsView.Category("חופים", setOf("beach"), R.drawable.ic_category_beach),
    )

    /** Extra categories behind the trailing "עוד" chip: ids the Hebrew label
     * map covers, each with its marker-family icon. */
    private fun moreCategories(): List<CategoryChipsView.Category> = listOf(
        CategoryChipsView.Category("מזון מהיר", setOf("fast_food_restaurant"), R.drawable.map_marker_food),
        CategoryChipsView.Category("מאפיות", setOf("bakery"), R.drawable.map_marker_food),
        CategoryChipsView.Category("גלידריות וקינוחים", setOf("ice_cream_shop", "dessert_shop"), R.drawable.map_marker_food),
        CategoryChipsView.Category("ברים ופאבים", setOf("bar", "pub"), R.drawable.map_marker_food),
        CategoryChipsView.Category("מכולת ומיני מרקט", setOf("grocery", "grocery_store", "convenience_store"), R.drawable.map_marker_retail),
        CategoryChipsView.Category("מרפאות ורופאים", setOf("clinic", "doctor", "health_and_medical"), R.drawable.map_marker_health),
        CategoryChipsView.Category("בתי חולים", setOf("hospital"), R.drawable.map_marker_health),
        CategoryChipsView.Category("וטרינר", setOf("veterinarian"), R.drawable.map_marker_health),
        CategoryChipsView.Category("בתי ספר", setOf("school", "elementary_school"), R.drawable.map_marker_education),
        CategoryChipsView.Category("גני ילדים", setOf("kindergarten"), R.drawable.map_marker_education),
        CategoryChipsView.Category("ספריות", setOf("library"), R.drawable.map_marker_education),
        CategoryChipsView.Category("בתי כנסת", setOf("synagogue", "place_of_worship"), R.drawable.map_marker_worship),
        CategoryChipsView.Category("חדרי כושר", setOf("gym", "fitness_center"), R.drawable.map_marker_leisure),
        CategoryChipsView.Category("פארקים וגני שעשועים", setOf("park", "playground"), R.drawable.map_marker_leisure),
        CategoryChipsView.Category("מוזיאונים", setOf("museum"), R.drawable.map_marker_leisure),
        CategoryChipsView.Category("מוסכים", setOf("car_repair", "automotive_repair"), R.drawable.map_marker_transport),
        CategoryChipsView.Category("עמדות טעינה לרכב חשמלי", setOf("ev_charging_station"), R.drawable.map_marker_transport),
        CategoryChipsView.Category("דואר", setOf("post_office"), R.drawable.map_marker_civic),
    )

    /** "More categories" bottom sheet: one row per extra category; a tap runs
     * that category search exactly like a chip does. */
    private fun showMoreCategories() {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(moreSheet.titleView("קטגוריות נוספות"))
        val groups = moreCategories().groupBy { category ->
            when (category.iconRes) {
                R.drawable.map_marker_food, R.drawable.map_marker_retail -> "אוכל וקניות"
                R.drawable.map_marker_health -> "בריאות"
                R.drawable.map_marker_education, R.drawable.map_marker_worship -> "קהילה וחינוך"
                R.drawable.map_marker_leisure -> "פנאי"
                else -> "תחבורה ושירותים"
            }
        }
        groups.forEach { (label, categories) ->
            column.addView(sectionHeader(fonts, label).apply { ViewCompat.setAccessibilityHeading(this, true) })
            categories.forEach { category ->
                column.addView(listRow(fonts, category.iconRes, category.label) {
                    moreSheet.dismiss()
                    searchController.selectCategory(category)
                }.apply {
                    isFocusable = true
                    contentDescription = "חיפוש ${category.label}"
                    if (android.os.Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
                })
            }
        }
        moreSheet.onDismiss = ::updateChrome
        moreSheet.show(column)
        updateChrome()
    }

    /** Only surface the business layer available in the installed offline map. */
    private fun showLayersDialog() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(layersSheet.titleView("שכבות מפה"))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
            background = rounded(palette.menuSurface, 16f)
        }
        row.addView(iconView(R.drawable.ic_location_on_24, palette.accent, 40).apply {
            background = rounded(palette.accentSurface, 14f)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        row.addView(TextView(this).apply {
            text = "סמני עסקים על המפה"
            textSize = 16f; typeface = fonts.regular; setTextColor(palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPaddingRelative(dp(12), 0, dp(12), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val toggle = android.widget.Switch(this).apply {
            isChecked = markersEnabled
            contentDescription = "סמני עסקים על המפה"
            minHeight = dp(48)
            minWidth = dp(48)
            setOnCheckedChangeListener { _, checked ->
                markersEnabled = checked
                mapController.setMarkersEnabled(checked)
            }
        }
        row.addView(toggle)
        row.setOnClickListener { toggle.performClick() }
        row.isFocusable = false
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        body.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(12)
            marginEnd = dp(12)
            bottomMargin = dp(12)
        })
        layersSheet.onDismiss = { updateChrome() }
        layersSheet.show(body)
        updateChrome()
    }

    private var markersEnabled = true

    private fun placeCardOnSide(): Boolean = mapView.width > mapView.height

    /** Keep controls above bottom overlays, never above a side panel. */
    private fun updateFabOffset() {
        if (navActive() || isImeVisible || layersSheet.isShowing || moreSheet.isShowing || routePanel.isShowing ||
            screenState.top == ScreenState.Layer.SAVED || screenState.top == ScreenState.Layer.SETTINGS) {
            mapControls.visibility = View.INVISIBLE
            return
        }
        // Measure in the same inset host as the controls. A side card occupies
        // START, leaving END available for the compact row.
        val cardVisible = placeCard.card.visibility == View.VISIBLE
        val side = cardVisible && placeCardOnSide()
        var bottom = if (bottomBar.view.visibility == View.VISIBLE) bottomBar.view.height else 0
        if (downloadPromptCard.visibility == View.VISIBLE) {
            bottom = maxOf(bottom, chromeRoot.height - downloadPromptCard.top)
        }
        if (cardVisible && !side) bottom = maxOf(bottom, chromeRoot.height - placeCard.card.top)
        if (::resultsView.isInitialized) bottom = maxOf(bottom, bottomResultsOcclusion())
        // A narrow search column leaves the opposite edge usable even in
        // split-screen. Results still reserve their own measured bounds.
        val freeEdge = chromeRoot.width - topChrome.width - dp(24)
        val top = if (freeEdge >= dp(152)) 0 else topChrome.bottom
        mapControls.position(maxOf(top, topResultsOcclusion()), bottom, side)
    }

    // ---- In-app routing (nav/) -----------------------------------------------

    private fun onRouteToPlace(place: Place) {
        transitJob?.cancel()
        // A car route replaces the transit trip; its card must not keep running
        // and must not swallow the fixes the car guidance needs.
        if (transitGuidance != null) stopTransitGuidance()
        transitPlan = null
        transitDestination = null
        transitRouteShowing = false
        val requestId = ++routeRequestId
        routeDestination = place
        discardPlaceOrigin()
        clearRoute()
        val from = locationController.deviceLocation.takeIf { locationController.hasPermission }
        if (!routingManager.isAvailable || from == null) {
            val reason = if (!routingManager.isAvailable) RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING
                else RouteUiState.Failure.Reason.LOCATION_UNAVAILABLE
            routePanel.show(RouteUiState.Failure(place.name, reason))
            updateChrome()
            return
        }
        routePanel.show(RouteUiState.Loading(place.name))
        updateChrome()
        routingManager.route(from, LatLng(place.lat, place.lon)) { route, _ ->
            if (requestId != routeRequestId || !routePanel.isShowing) return@route
            if (route == null) {
                val reason = if (!routingManager.isAvailable) RouteUiState.Failure.Reason.OFFLINE_DATA_MISSING
                    else RouteUiState.Failure.Reason.NO_ROUTE
                routePanel.show(RouteUiState.Failure(place.name, reason))
                return@route
            }
            displayedRoute = route
            navDestination = place
            mapController.showRoute(route.points)
            showRoutePreview(place, route)
        }
    }

    private fun showRoutePreview(place: Place, route: RoutingManager.Route) {
        routePanel.show(RouteUiState.Ready(place.name, route.durationText, route.distanceText,
            route.instructions, canNavigate = route.steps.isNotEmpty()))
        updateChrome()
        frameRouteOnMap(route.points)
    }

    /** The import reported success; make sure the pack is really there and usable. */
    private fun requireTransitInstalled() {
        val status = transitInstaller.status()
        if (!status.installed) {
            throw java.io.IOException("הקובץ יובא אבל האפליקציה לא מזהה אותו כמותקן")
        }
    }

    private var departureJob: Job? = null

    private fun showDepartures() {
        if (departureJob?.isActive == true || transitBusy) return
        val fix = locationController.deviceLocation
        if (!transitInstaller.status().installed || fix == null) {
            Toast.makeText(this, "נדרשים חבילת תחבורה מותקנת ומיקום עדכני", Toast.LENGTH_LONG).show()
            return
        }
        val progress = AlertDialog.Builder(this).setMessage("מחפש יציאות לפי לוח הזמנים במכשיר…")
            .setNegativeButton("ביטול") { _, _ -> departureJob?.cancel() }
            .setOnCancelListener { departureJob?.cancel() }.show()
        departureJob = lifecycleScope.launch {
            val stations = try {
                withContext(Dispatchers.IO) {
                    io.github.jcool_j.pocketil.transit.TransitDepartures.nearby(filesDir,
                        TransitCoordinate(fix.latitude, fix.longitude), transitClock.instant(), coroutineContext::ensureActive)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "לא ניתן לקרוא את לוח הזמנים לתאריך זה", Toast.LENGTH_LONG).show()
                return@launch
            } finally { progress.dismiss() }
            if (isFinishing || isDestroyed || !settings.isOpen) return@launch
            val list = AlertDialog.Builder(this@MainActivity).setTitle("תחנות קרובות").setNegativeButton("סגירה", null)
            if (stations.isEmpty()) list.setMessage("לא נמצאו תחנות בטווח קילומטר")
            else list.setItems(stations.map { it.label }.toTypedArray()) { _, index ->
                val stop = stations[index]
                AlertDialog.Builder(this@MainActivity).setTitle(stop.label).setMessage(stop.details)
                    .setPositiveButton("סגירה", null).show()
            }
            list.show()
        }
    }

    private fun showShortcut(slot: SavedStore.Shortcut) = privateDataAction {
        val (assigned, places) = withContext(Dispatchers.IO) { savedStore.shortcut(slot) to savedStore.list() }
        if (places.isEmpty()) {
            Toast.makeText(this, "שמרו מקום מכרטיס המקום כדי להוסיף קיצור דרך", Toast.LENGTH_LONG).show()
            return@privateDataAction
        }
        fun choose() {
            val names = places.map { listOfNotNull(it.name, it.street, it.city).distinct().joinToString(" · ") }
            AlertDialog.Builder(this).setTitle("בחירה עבור ${slot.title}").setNegativeButton("ביטול", null)
                .setItems(names.toTypedArray()) { _, index ->
                    privateDataAction {
                        withContext(Dispatchers.IO) { savedStore.assign(slot, places[index]) }
                        Toast.makeText(this, "קיצור הדרך נשמר במכשיר", Toast.LENGTH_SHORT).show()
                    }
                }.show()
        }
        if (assigned == null) choose()
        else AlertDialog.Builder(this).setTitle(slot.title).setMessage(assigned.name)
            .setPositiveButton("פתיחת מקום") { _, _ ->
                onTabSelected(BottomNavBar.Tab.EXPLORE)
                placeCard.showPlace(assigned, focus = true)
            }.setNeutralButton("שינוי") { _, _ -> choose() }
            .setNegativeButton("הסרת קיצור בלבד") { _, _ -> savedStore.assign(slot, null) }.show()
    }

    private fun showTransitHistory() {
        if (!transitHistory.enabled) {
            AlertDialog.Builder(this).setTitle("שמירת נסיעות אחרונות?")
                .setMessage("אם תבחרו להפעיל שמירה, יישמרו במכשיר עד עשרה יעדים וקווי נסיעה לאחר התחלת ניווט. מיקום המוצא והמסלול שעברתם לא יישמרו. כיבוי השמירה ימחק את הרשימה.")
                .setNegativeButton("ביטול", null).setPositiveButton("הפעלת שמירה") { _, _ ->
                    transitHistory.configure(true)
                    showTransitHistory()
                }.show()
            return
        }
        val recent = transitHistory.entries()
        val dialog = AlertDialog.Builder(this).setTitle("נסיעות אחרונות")
            .setNegativeButton("סגירה", null)
            .setNeutralButton("כיבוי ומחיקה") { _, _ ->
                AlertDialog.Builder(this).setTitle("כיבוי השמירה ומחיקת הרשימה?")
                    .setMessage("המקומות השמורים לא יימחקו.")
                    .setNegativeButton("ביטול", null)
                    .setPositiveButton("כיבוי ומחיקה") { _, _ -> transitHistory.configure(false) }.show()
            }
        if (recent.isEmpty()) dialog.setMessage("השמירה פעילה. לאחר התחלת ניווט יופיעו כאן יעדים לתכנון מחדש.")
        else dialog.setItems(recent.map { it.name + "\n" + it.lines }.toTypedArray()) { _, index ->
            if (!transitInstaller.status().installed || transitBusy || locationController.deviceLocation == null) {
                Toast.makeText(this, "לתכנון מסלול נדרשים חבילה מותקנת ומיקום עדכני", Toast.LENGTH_LONG).show()
            } else {
                onTabSelected(BottomNavBar.Tab.EXPLORE)
                withTransitEngine { engine -> onTransitRouteToPlace(recent[index].destination(), engine) }
            }
        }
        dialog.show()
    }

    private fun showStorageDetails() {
        if (transitBusy) return
        lifecycleScope.launch {
            val snapshot = try {
                withContext(Dispatchers.IO) {
                    val offline = dataManager.installedFiles()
                    val route = java.io.File(filesDir, "israel_routing")
                    val routingBytes = route.walkTopDown().onEnter {
                        !java.nio.file.Files.isSymbolicLink(it.toPath())
                    }.filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() }
                    Triple(offline, routingBytes, transitInstaller.storage())
                }
            } catch (_: java.io.IOException) {
                Toast.makeText(this@MainActivity, "לא ניתן לבדוק את האחסון כעת", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (isFinishing || isDestroyed || transitBusy) return@launch
            val (offline, routingBytes, usage) = snapshot
            fun size(n: Long?) = android.text.format.Formatter.formatFileSize(this@MainActivity, n ?: 0L)
            val details = listOf("מפה · ${size(offline.mapBytes)}", "מאגר עסקים · ${size(offline.directoryBytes)}",
                "ניווט ברכב · ${size(routingBytes)}", "תחבורה ציבורית · ${size(usage.current)}",
                "גרסה קודמת לשחזור · ${size(usage.rollback)}",
                "גרסאות ישנות וקבצים זמניים (${usage.count}) · ${size(usage.old)}",
                "מקום פנוי · ${size(filesDir.usableSpace)}").joinToString("\n")
            val dialog = AlertDialog.Builder(this@MainActivity).setTitle("שטח אחסון במכשיר")
                .setMessage(details).setNegativeButton("סגירה", null)
            if (usage.count > 0) dialog.setPositiveButton("ניקוי גרסאות ישנות") { _, _ ->
                AlertDialog.Builder(this@MainActivity).setTitle("מחיקת גרסאות ישנות?")
                    .setMessage("יוסרו גרסאות ישנות, עותקים פגומים שהוחלפו וקובצי ייבוא שלא הושלם. החבילה הפעילה, הגרסה הקודמת ומקומות שמורים יישמרו.")
                    .setNegativeButton("ביטול", null).setPositiveButton("מחיקה") { _, _ ->
                        runTransitWork("בודק ומנקה גרסאות ישנות") { transitInstaller.cleanup() }
                    }.show()
            }
            dialog.show()
        }
    }

    private fun deleteTransitPack() {
        if (transitBusy) return
        AlertDialog.Builder(this)
            .setTitle("מחיקת נתוני התחבורה")
            .setMessage("כל חבילות התחבורה, כולל הגרסה הקודמת לשחזור, יוסרו מהמכשיר ותכנון מסלול בתחבורה ציבורית ייכבה. אפשר לייבא אותה שוב מהקובץ.")
            .setNegativeButton("ביטול", null)
            .setPositiveButton("מחיקה") { _, _ ->
                runTransitWork("מוחק את חבילות התחבורה", "חבילות התחבורה הוסרו") { transitInstaller.delete() }
            }
            .show()
    }

    /** Runs a pack operation off the main thread and reports its progress in Settings. */
    private fun runTransitWork(startLabel: String, success: String = "נתוני התחבורה מוכנים", block: suspend (report: (String, Int) -> Unit) -> Unit) {
        if (transitBusy) return
        if (transitGuidanceActive || transitRouteShowing || transitJob?.isActive == true) {
            Toast.makeText(this, "יש לסגור את מסלול התחבורה לפני הפעולה", Toast.LENGTH_LONG).show()
            return
        }
        transitBusy = true
        var lastLabel = startLabel
        settings.setTransitProgress(true, startLabel, -1)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    block { label, percent ->
                        lastLabel = label
                        runOnUiThread { settings.setTransitProgress(true, label, percent) }
                    }
                }
                withContext(Dispatchers.Main) {
                    settings.setTransitError(null)
                    Toast.makeText(this@MainActivity, success, Toast.LENGTH_SHORT).show()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    settings.setTransitError(
                        "הפעולה נכשלה בשלב \"$lastLabel\": " +
                            (error.message ?: error.javaClass.simpleName))
                }
            } finally {
                withContext(Dispatchers.Main) {
                    transitBusy = false
                    settings.setTransitProgress(false, null, 0)
                    applyTransitAvailability()
                    settings.refreshTransit()
                }
            }
        }
    }

    /** Turns the place-card transit action on when a pack is installed. The pack
     * itself is opened off the main thread, on first use, because opening it
     * verifies every file and that is far too slow for a UI thread. */
    private fun applyTransitAvailability() {
        val installed = transitInstaller.status().installed
        // Replacement changes the pinned digest even though installed stays true.
        transitEngine = null
        placeCard.onTransitRouteTo = if (installed) {
            { place -> withTransitEngine { engine -> onTransitRouteToPlace(place, engine) } }
        } else {
            null
        }
        // Walking needs the pedestrian graph, which ships inside the pack.
        placeCard.onWalkRouteTo = if (installed) {
            { place -> withTransitEngine { engine -> onWalkRouteToPlace(place, engine) } }
        } else {
            null
        }
    }

    private fun withTransitEngine(then: (OfflineTransitRoute) -> Unit) {
        if (transitBusy) return
        transitEngine?.let { then(it); return }
        lifecycleScope.launch {
            val engine = withContext(Dispatchers.IO) { OfflineTransitRoute.forInstalled(filesDir) }
            if (engine == null) {
                settings.setTransitError("הנתונים מותקנים אבל לא נטענו. אפשר לייבא את הקובץ שוב.")
                return@launch
            }
            transitEngine = engine
            then(engine)
        }
    }

    /** Walk-only: the same pedestrian graph the transit legs use, drawn the
     * same way, with the distance and time the graph itself produced. */
    private fun onWalkRouteToPlace(place: Place, engine: OfflineTransitRoute) {
        transitJob?.cancel()
        if (transitGuidance != null) stopTransitGuidance()
        val requestId = ++routeRequestId
        transitRouteShowing = true
        routeDestination = null
        placeCard.hide()
        clearRoute()
        val from = locationController.deviceLocation.takeIf { locationController.hasPermission }
        if (from == null) {
            routePanel.showTransit(place.name, TransitRoutePresentation("המיקום לא זמין",null,emptyList()))
            updateChrome()
            return
        }
        routePanel.showTransit(place.name, TransitRoutePresentation("מחשב מסלול הליכה…",null,emptyList()))
        updateChrome()
        transitJob = lifecycleScope.launch {
            val walk = try {
                withContext(Dispatchers.IO) {
                    val context = coroutineContext
                    engine.walk(TransitCoordinate(from.latitude,from.longitude),
                        TransitCoordinate(place.lat,place.lon),context::ensureActive)
                }
            } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                null
            }
            if (requestId != routeRequestId || !routePanel.isShowing) return@launch
            if (walk == null) {
                routePanel.showTransit(place.name,
                    TransitRoutePresentation("לא נמצא מסלול הליכה ליעד הזה",null,emptyList()))
                return@launch
            }
            val geometry = io.github.jcool_j.pocketil.transit.TransitMapGeometry(
                emptyList(), listOf(walk.points))
            mapController.showTransitRoute(geometry)
            val minutes = ((walk.seconds + 59) / 60).coerceAtLeast(1)
            val plan = walkPlan(walk, TransitTripPoint(from.latitude, from.longitude), place.name)
            transitPlan = plan
            transitGuidance = TransitGuidance(plan)
            transitDestination = TransitCoordinate(place.lat, place.lon)
            transitDestinationName = place.name
            walkOnlyGuidance = true
            routePanel.showTransit(place.name,
                TransitRoutePresentation("מסלול הליכה", null,
                    listOf("הליכה של ${Geo.distanceText(walk.meters)} · כ־$minutes דקות")),
                geometry.legend(), onStart = { startWalkGuidance() })
            frameRouteOnMap(walk.points.map { LatLng(it.lat,it.lon) })
        }
    }

    /** The whole walking trip as a plan the existing guidance can follow. Times
     * are anchored to the real clock now, so remaining minutes move with it. */
    private fun walkPlan(walk: TransitFootAccess.WalkRoute, origin: TransitTripPoint,
                         name: String): TransitTripPlan {
        val start = transitNow()
        val end = start + walk.seconds
        val destination = walk.points.lastOrNull()?.let { TransitTripPoint(it.lat, it.lon) }
            ?: TransitTripPoint(origin.lat, origin.lon)
        return TransitTripPlan(origin, destination, name, end,
            listOf(TransitTripLeg.Walk(start, end, origin, destination, null,
                walk.points.map { TransitTripPoint(it.lat, it.lon) })))
    }

    private fun startWalkGuidance() {
        walkOnlyGuidance = true
        startTransitGuidance()
    }

    private fun onTransitRouteToPlace(place: Place, engine: OfflineTransitRoute) {
        walkOnlyGuidance = false
        transitJob?.cancel()
        if (transitGuidance != null) stopTransitGuidance()
        transitEngine = engine
        val requestId = ++routeRequestId
        transitRouteShowing = true
        routeDestination = null
        placeCard.hide()
        clearRoute()
        val from = locationController.deviceLocation.takeIf { locationController.hasPermission }
        if (from == null) {
            routePanel.showTransit(place.name, TransitRoutePresentation("המיקום לא זמין",null,emptyList()))
            updateChrome()
            return
        }
        routePanel.showTransit(place.name, TransitRoutePresentation("מחפש מסלול תחבורה ציבורית…",null,emptyList()))
        updateChrome()
        transitJob = lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val context = coroutineContext
                    engine.plan(TransitCoordinate(from.latitude,from.longitude),TransitCoordinate(place.lat,place.lon),
                        transitClock.instant(),context::ensureActive,destinationName = place.name)
                }
            } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                null
            }
            if (requestId != routeRequestId || !routePanel.isShowing) return@launch
            if (result == null) {
                routePanel.showTransit(place.name,TransitRoutePresentation("נתוני תחבורה אופליין אינם זמינים",null,emptyList()))
                return@launch
            }
            mapController.showTransitRoute(result.map)
            transitPlan = result.trip
            transitGuidance = result.trip?.let { TransitGuidance(it) }
            transitDestination = TransitCoordinate(place.lat, place.lon)
            transitDestinationName = place.name
            routePanel.showTransit(place.name,result.panel,result.map.legend(),
                onStart = if (result.trip != null) ({ startTransitGuidance() }) else null)
            frameRouteOnMap((result.map.rides+result.map.walks).flatten().map { LatLng(it.lat,it.lon) })
        }
    }

    // ---- Live guidance --------------------------------------------------------

    // ---- Transit guidance ----------------------------------------------------

    private var transitPlan: TransitTripPlan? = null
    private var transitGuidance: TransitGuidance? = null

    /** True only between "התחלת ניווט" and its end. The plan exists before that,
     * so following it must wait: otherwise the card appears on its own and a fix
     * can start a re-plan the user never asked for. */
    private var transitGuidanceActive = false

    private var transitRerouteJob: Job? = null
    private var transitEvents = TransitGuidanceEvents()
    private var transitDestination: TransitCoordinate? = null
    private var transitDestinationName = ""
    private lateinit var transitCard: io.github.jcool_j.pocketil.ui.route.TransitGuidanceCard

    private fun navActive() = ::guidanceView.isInitialized && guidanceView.isShowing

    private fun startNavigation() {
        val route = displayedRoute ?: return
        if (route.steps.isEmpty()) return
        beginSession(route)
        showGuidanceChrome()
        locationController.setGuidanceRate(true)
        locationController.deviceLocation?.let { onGuidanceFix(android.location.Location("last").apply {
            latitude = it.latitude; longitude = it.longitude }) }
    }

    private fun showGuidanceChrome() {
        // Move focus off search before hiding it, so the IME cannot keep the
        // navigation map squeezed into the top half of the screen.
        chromeRoot.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
        try {
            chromeRoot.requestFocus()
            searchController.dismiss()
        } finally {
            chromeRoot.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        ViewCompat.getWindowInsetsController(chromeRoot)?.hide(WindowInsetsCompat.Type.ime())
        topChrome.visibility = View.GONE
        // The overlay is already a child of the inset chrome root.
        guidanceView.show(0, 0)
        updateChrome()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun beginSession(route: RoutingManager.Route) {
        navSession = io.github.jcool_j.pocketil.nav.NavigationSession(
            route.points.map { doubleArrayOf(it.latitude, it.longitude) },
            route.steps.map { io.github.jcool_j.pocketil.nav.NavigationSession.Step(it.text, it.startIndex, it.distanceMeters, it.maneuver) },
            route.timeMillis)
        navRerouting = false
    }

    private fun stopNavigation() {
        navSession = null
        guidanceView.hide()
        topChrome.visibility = View.VISIBLE
        locationController.setGuidanceRate(false)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        clearRoute()
        updateChrome()
    }

    private fun startTransitGuidance() {
        val guidance = transitGuidance ?: return
        if (transitGuidanceActive) return
        transitGuidanceActive = true
        transitHistory.remember(guidance.plan)
        transitEvents = TransitGuidanceEvents()
        updateChrome()
        locationController.setGuidanceRate(true)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val state = guidance.update(transitPoint(), transitNow())
        // Start while visible. Subsequent fixes update the running service
        // without trying to launch a new foreground service in the background.
        if (!TransitGuidanceService.start(this, state)) {
            Toast.makeText(this, "ניווט ברקע לא זמין. יש להשאיר את האפליקציה פתוחה.", Toast.LENGTH_LONG).show()
        }
        renderTransitStep(state)
        askForNotificationPermission()
    }

    private fun renderTransitStep(state: TransitGuidance.State) {
        transitPlan?.let { plan ->
            locationController.requestRate(TransitCadence.intervalMs(plan, state, transitPoint(), transitNow()))
        }
        transitCard.show(state)
        TransitGuidanceService.update(state)
        if (transitEvents.shouldVibrate(state)) buzzForGetOff()
    }

    /** Android 13 and later ask before an app may post a notification. */
    private fun askForNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4711)
    }

    /** The get-off prompt is the one step a rider cannot miss, and the phone may be
     * in a pocket with the screen off. */
    private fun buzzForGetOff() {
        val vibrator = getSystemService(android.os.Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        val pattern = longArrayOf(0, 400, 200, 400)
        val effect = android.os.VibrationEffect.createWaveform(pattern, -1)
        // Explicit notification usage lets the system apply the user's alert
        // preferences when the activity is in the background.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(effect, android.os.VibrationAttributes.Builder()
                .setUsage(android.os.VibrationAttributes.USAGE_NOTIFICATION).build())
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build())
        }
    }

    private fun stopTransitGuidance() {
        transitGuidance = null
        transitGuidanceActive = false
        transitRerouteJob?.cancel()
        transitRerouteJob = null
        transitPlan = null
        transitDestination = null
        TransitGuidanceService.stop(this)
        transitCard.hide()
        if (transitRouteShowing) clearRoute()
        transitRouteShowing = false
        updateChrome()
        if (!navActive()) {
            locationController.setGuidanceRate(false)
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun transitPoint(): TransitTripPoint {
        val fix = locationController.deviceLocation
        return if (fix == null) transitPlan?.origin ?: TransitTripPoint(0.0, 0.0)
        else TransitTripPoint(fix.latitude, fix.longitude)
    }

    internal var transitClock: Clock = Clock.systemUTC()
    private fun transitNow(): Int = transitClock.instant().epochSecond.toInt()

    private fun updateTransitGuidance(loc: android.location.Location) {
        if (!transitGuidanceActive) return
        val guidance = transitGuidance ?: return
        val destination = transitDestination ?: return
        val state = guidance.update(TransitTripPoint(loc.latitude, loc.longitude), transitNow())
        renderTransitStep(state)
        if (!transitEvents.beginReplan(state.offCourse, transitRerouteJob?.isActive == true,
                android.os.SystemClock.elapsedRealtime())) return
        val engine = transitEngine ?: return
        val name = transitDestinationName
        transitRerouteJob = lifecycleScope.launch {
            if (walkOnlyGuidance) {
                val walk = try {
                    withContext(Dispatchers.IO) {
                        engine.walk(TransitCoordinate(loc.latitude, loc.longitude), destination,
                            coroutineContext::ensureActive)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (!transitGuidanceActive || transitGuidance !== guidance) return@launch
                val plan = walk?.let { walkPlan(it, TransitTripPoint(loc.latitude, loc.longitude), name) }
                    ?: return@launch
                val geometry = io.github.jcool_j.pocketil.transit.TransitMapGeometry(
                    emptyList(), listOf(walk.points))
                transitPlan = plan
                transitGuidance = TransitGuidance(plan)
                mapController.showTransitRoute(geometry)
                renderTransitStep(TransitGuidance(plan).update(transitPoint(), transitNow()))
                return@launch
            }
            val result = try {
                withContext(Dispatchers.IO) {
                    engine.plan(TransitCoordinate(loc.latitude, loc.longitude), destination,
                        transitClock.instant(), coroutineContext::ensureActive, name)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!transitGuidanceActive || transitGuidance !== guidance) return@launch
            val trip = result?.trip ?: return@launch
            transitPlan = trip
            val next = TransitGuidance(trip)
            transitGuidance = next
            transitEvents.routeChanged()
            mapController.showTransitRoute(result.map)
            renderTransitStep(next.update(transitPoint(), transitNow()))
        }
    }

    private fun onGuidanceFix(loc: android.location.Location) {
        if (transitGuidanceActive && transitGuidance != null) { updateTransitGuidance(loc); return }
        val session = navSession ?: return
        if (!guidanceView.isShowing || navRerouting) return
        val st = session.update(loc.latitude, loc.longitude)
        if (st.arrived) {
            guidanceView.showArrived()
            if (guidanceView.following) mapController.centerOn(LatLng(st.snappedLat, st.snappedLon), 17.0, true)
            return
        }
        if (st.offRoute) { rerouteFrom(LatLng(loc.latitude, loc.longitude)); return }
        val etaText = io.github.jcool_j.pocketil.nav.RoutingManager.Route(
            st.remainingMeters, st.remainingMillis, emptyList(), emptyList()).let { "${it.durationText} · ${it.distanceText}" }
        guidanceView.bind(st, etaText)
        if (guidanceView.following) mapController.centerOn(LatLng(st.snappedLat, st.snappedLon), 17.0, true)
    }

    private fun rerouteFrom(from: LatLng) {
        val dest = navDestination ?: return
        val session = navSession ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - navLastReroute < 10_000L) return
        navLastReroute = now
        navRerouting = true
        guidanceView.showRerouting()
        routingManager.route(from, LatLng(dest.lat, dest.lon)) { route, _ ->
            if (navSession !== session) return@route
            if (route == null || route.steps.isEmpty()) {
                navRerouting = false
                guidanceView.showWaiting("לא נמצא מסלול חדש. חזרו לכביש")
                return@route
            }
            displayedRoute = route
            mapController.showRoute(route.points)
            beginSession(route)
        }
    }

    private fun clearRoute() {
        mapController.clearRoute()
        displayedRoute = null
        navDestination = null
    }

    private fun searchAreaInsets(): android.graphics.Rect = mapBaseInsets().apply {
        // The floating action sits below the chips and above a small portion
        // of the map. It does not make that entire horizontal strip invisible.
        val lastBar = if (chips.view.visibility == View.VISIBLE) chips.view else searchBox.parent as View
        if (resultsOnSide()) reserveResultsColumn(this)
        else top += topChrome.top + lastBar.bottom
        if (bottomBar.view.visibility == View.VISIBLE) bottom += bottomBar.view.height
        bottom += bottomResultsOcclusion()
    }

    private fun searchAreaAvailable(): Boolean =
        ::searchController.isInitialized &&
            (screenState.top == ScreenState.Layer.MAP ||
                (screenState.top == ScreenState.Layer.RESULTS && resultsView.isDocked)) && !isImeVisible &&
            !layersSheet.isShowing && !moreSheet.isShowing && !routePanel.isShowing && !navActive() &&
            mapController.visibleArea(searchAreaInsets()) != null

    private fun updateSearchAreaButton() {
        if (!::searchAreaButton.isInitialized || !::searchController.isInitialized) return
        searchAreaButton.visibility = if (searchController.canSearchArea && searchAreaAvailable()) View.VISIBLE else View.GONE
        resumeRoute.visibility = if (displayedRoute != null && screenState.top == ScreenState.Layer.MAP &&
            topChrome.isShown && !searchBox.hasFocus() && !isImeVisible && searchAreaButton.visibility != View.VISIBLE)
            View.VISIBLE else View.GONE
    }

    private fun mapBaseInsets(): android.graphics.Rect {
        if (!::chromeRoot.isInitialized || !::mapView.isInitialized) return android.graphics.Rect()
        return android.graphics.Rect(chromeRoot.left.coerceAtLeast(0), chromeRoot.top.coerceAtLeast(0),
            (mapView.width - chromeRoot.right).coerceAtLeast(0),
            (mapView.height - chromeRoot.bottom).coerceAtLeast(0))
    }

    private fun updateMapChrome() {
        if (!::mapController.isInitialized || !::topChrome.isInitialized || !::bottomBar.isInitialized ||
            !::resultsView.isInitialized) return
        val edge = mapBaseInsets()
        reserveResultsColumn(edge)
        val top = maxOf(if (topChrome.visibility == View.VISIBLE && !resultsOnSide()) topChrome.bottom else 0,
            topResultsOcclusion())
        val side = placeCardOnSide()
        savedPanel.placeInHost(chromeRoot.width, chromeRoot.height)
        val panel = (screenState.top == ScreenState.Layer.SAVED && !savedPanel.exposesMap) ||
            screenState.top == ScreenState.Layer.SETTINGS
        systemBars.setSurfaces(panel, bottomBar.view.visibility == View.VISIBLE,
            dockedSheet = (placeCard.card.visibility == View.VISIBLE && !side) ||
                routePanel.visibleSheetHeight > 0 || navActive())
        if (placeCard.layoutInHost(chromeRoot.width, top, side)) updateFabOffset()
        var bottom = if (bottomBar.view.visibility == View.VISIBLE) bottomBar.view.height else 0
        bottom = maxOf(bottom, bottomResultsOcclusion())
        if (placeCard.card.visibility == View.VISIBLE) {
            if (side) {
                // MapLibre's compass/credit should also stay out of the side panel.
                val params = placeCard.card.layoutParams as FrameLayout.LayoutParams
                val occupied = params.width.coerceAtLeast(0) + params.leftMargin
                if (chromeRoot.layoutDirection == View.LAYOUT_DIRECTION_RTL) edge.right += occupied
                else edge.left += occupied
            } else {
                bottom = maxOf(bottom, chromeRoot.height - placeCard.card.top)
            }
        }
        if (downloadPromptCard.visibility == View.VISIBLE) bottom += downloadPromptCard.height + dp(12)
        if (savedPanel.isOpen && savedPanel.exposesMap) {
            edge.right += savedPanel.sideWidth
            if (savedPanel.sideWidth == 0) bottom = maxOf(bottom, chromeRoot.height - savedPanel.panel.top)
        }
        if (routePanel.isShowing) {
            bottom = maxOf(bottom, routePanel.visibleSheetHeight)
            edge.right += routePanel.sideWidth
        }
        if (navActive()) bottom = maxOf(bottom, guidanceView.bottomOcclusion)
        mapController.setChromeInsets(edge.left + dp(8), edge.top + top + dp(8),
            edge.right + dp(8), edge.bottom + bottom + dp(8))
    }

    private var routeFrameId = 0L

    private fun frameRouteOnMap(points: List<LatLng>) {
        val first = points.firstOrNull() ?: return
        val guard = routeRequestId
        val frame = ++routeFrameId
        chromeRoot.doOnPreDraw {
            // Showing the panel and measuring its final bounds can both
            // request a fit before this frame. Only apply the latest one.
            if (guard != routeRequestId || frame != routeFrameId ||
                isFinishing || isDestroyed || navActive()) return@doOnPreDraw
            val edge = mapBaseInsets()
            val side = dp(32)
            val bar = if (topChrome.visibility == View.VISIBLE) topChrome.bottom else 0
            val top = edge.top + bar + dp(24)
            edge.right += routePanel.sideWidth
            // Keep the line away from the credit and the start/end markers.
            val bottom = edge.bottom + dp(48) + if (routePanel.isShowing) routePanel.visibleSheetHeight
                else bottomBar.view.height
            if (mapView.width <= edge.left + edge.right + side * 2 || mapView.height <= top + bottom + dp(48)) return@doOnPreDraw
            if (points.all { it == first }) mapController.centerOn(first, 16.0, animate = true)
            else mapController.frameRoute(points, edge.left + side, top, edge.right + side, bottom)
        }
    }

    /** Frames pins in the part of the map not covered by search chrome or results. */
    private fun frameResultsOnMap(places: List<Place>) {
        val frameId = ++resultFrameId
        chromeRoot.doOnPreDraw {
            if (frameId != resultFrameId || isFinishing || isDestroyed) return@doOnPreDraw
            val edge = mapBaseInsets()
            reserveResultsColumn(edge)
            val side = dp(32)
            val saved = savedPanel.isOpen
            if (saved && !savedPanel.exposesMap) return@doOnPreDraw
            if (saved) edge.right += savedPanel.sideWidth
            val top = edge.top + if (resultsOnSide() || saved) dp(24)
                else maxOf(topResultsOcclusion() + dp(8), topChrome.bottom + dp(24))
            val bottom = edge.bottom + (if (saved) dp(56) else dp(32)) + maxOf(bottomResultsOcclusion(),
                if (saved && savedPanel.sideWidth == 0) chromeRoot.height - savedPanel.panel.top
                else if (bottomBar.view.visibility == View.VISIBLE) bottomBar.view.height else 0)
            if (mapView.width <= edge.left + edge.right + side * 2 ||
                mapView.height <= top + bottom + dp(48)) return@doOnPreDraw
            when (val target = io.github.jcool_j.pocketil.map.ResultPins.targetFor(places)) {
                null -> Unit
                is io.github.jcool_j.pocketil.map.ResultPins.Target.Center ->
                    mapController.centerInViewport(target.point, target.zoom,
                        android.graphics.Rect(edge.left + side, top, edge.right + side, bottom))
                is io.github.jcool_j.pocketil.map.ResultPins.Target.Box ->
                    mapController.frameBounds(target.bounds, edge.left + side, top, edge.right + side, bottom)
            }
        }
    }

    // ---- Helpers & lifecycle --------------------------------------------------

    private fun installBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    transitGuidanceActive -> stopTransitGuidance()
                    guidanceView.isShowing -> stopNavigation()
                    routePanel.isShowing -> routePanel.back()
                    layersSheet.isShowing -> layersSheet.dismiss()
                    moreSheet.isShowing -> moreSheet.dismiss()
                    else -> when (screenState.top) {
                        ScreenState.Layer.SETTINGS -> { settings.back(); updateChrome() }
                        ScreenState.Layer.SAVED -> savedPanel.back()
                        ScreenState.Layer.PLACE -> placeCard.hide()
                        ScreenState.Layer.RESULTS -> {
                            searchController.dismiss()
                        }
                        ScreenState.Layer.MAP -> {
                            if (searchBox.hasFocus()) {
                                searchController.dismiss()
                            } else if (displayedRoute != null) {
                                clearRoute()
                                updateChrome()
                            } else {
                                isEnabled = false
                                try { onBackPressedDispatcher.onBackPressed() }
                                finally { isEnabled = true }
                            }
                        }
                    }
                }
            }
        })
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
        // A followed trip is the one thing that must survive the screen going off:
        // the foreground service keeps the process and its location updates alive.
        if (!transitGuidanceActive) locationController.stop()
    }

    /** Rotation and window resizes keep the activity (search, route, guidance
     * and the camera survive); only the chrome insets need recomputing. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::chromeRoot.isInitialized) chromeRoot.post {
            if (!isFinishing && !isDestroyed) { updateChrome(); updateMapChrome() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView.onSaveInstanceState(outState)
    }

    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() {
        if (transitGuidanceActive) TransitGuidanceService.stop(this)
        if (::locationController.isInitialized) locationController.stop()
        if (::appUpdater.isInitialized) appUpdater.close()
        super.onDestroy()
        directory.close()
        mapView.onDestroy()
    }
    override fun onLowMemory() { super.onLowMemory(); mapView.onLowMemory() }

    /** Red dot on the settings tab while any update is waiting. */
    private fun updateBadges() {
        val waiting = dataUpdateStatus?.startsWith("יש עדכון") == true ||
            appUpdater.state.waiting
        bottomBar.setBadge(BottomNavBar.Tab.SETTINGS, waiting)
    }

    /** P4: automatic, INFORM-ONLY update check on app open, at most once per
     * 24h. Never downloads; failures stay silent; installed data keeps
     * working offline whatever the result is. */
    private fun maybeAutoCheckUpdates() {
        // Guard against any future reordering: this touches lateinit state.
        if (!::dataManager.isInitialized || !::bottomBar.isInitialized || !::settings.isInitialized) return
        val prefs = getSharedPreferences("update_checks", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_auto_check", 0L) < 24L * 60 * 60 * 1000) {
            appUpdater.check(silent = true, checkNetwork = false)
            return
        }
        prefs.edit().putLong("last_auto_check", now).apply()
        dataManager.checkDataUpdate { msg ->
            if (msg.startsWith("יש עדכון")) {
                dataUpdateStatus = msg
                settings.refreshMain()
                updateBadges()
            }
        }
        appUpdater.check(silent = true)
    }
}
