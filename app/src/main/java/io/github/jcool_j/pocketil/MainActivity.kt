package io.github.jcool_j.pocketil

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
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
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.SavedStore
import io.github.jcool_j.pocketil.location.LocationController
import io.github.jcool_j.pocketil.map.MapController
import io.github.jcool_j.pocketil.map.MapStyleManager
import io.github.jcool_j.pocketil.map.MarkerManager
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.nav.RoutingManager
import io.github.jcool_j.pocketil.ui.panelConfirmation
import io.github.jcool_j.pocketil.ui.pillButton
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.RouteUiState
import io.github.jcool_j.pocketil.places.PlaceBottomSheet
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
import io.github.jcool_j.pocketil.ui.Palette
import io.github.jcool_j.pocketil.ui.dp
import io.github.jcool_j.pocketil.ui.iconView
import io.github.jcool_j.pocketil.ui.listRow
import io.github.jcool_j.pocketil.ui.sectionHeader
import io.github.jcool_j.pocketil.ui.mapControlButton
import io.github.jcool_j.pocketil.ui.rounded
import io.github.jcool_j.pocketil.ui.ripple
import kotlinx.coroutines.launch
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
    private lateinit var chromeRoot: FrameLayout
    private lateinit var topChrome: View
    private lateinit var searchBox: EditText
    private lateinit var resultsScroll: ResultsViewport
    private lateinit var resultsList: LinearLayout
    private lateinit var centerProgress: ProgressBar
    private lateinit var downloadPromptCard: LinearLayout
    private lateinit var myLocationFab: ImageButton
    private lateinit var fabColumn: LinearLayout
    private lateinit var chips: CategoryChipsView
    private lateinit var bottomBar: BottomNavBar
    private lateinit var savedPanel: SavedPanel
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
    private var resultFrameId = 0L
    private var mappedResults: List<Place> = emptyList()
    private lateinit var placeCard: PlaceBottomSheet
    private lateinit var dataManager: DataManager
    private lateinit var routingManager: RoutingManager
    private var routeRequestId = 0
    private var routeDestination: Place? = null
    private var displayedRoute: RoutingManager.Route? = null
    private lateinit var guidanceView: io.github.jcool_j.pocketil.ui.route.GuidanceView
    private var navSession: io.github.jcool_j.pocketil.nav.NavigationSession? = null
    private var navDestination: Place? = null
    private var navRerouting = false
    private var navLastReroute = 0L
    private var isImeVisible = false
    private var pendingMarker: Place? = null
    private var returnToList: (() -> Unit)? = null
    private var offlineDataMissing = false
    private lateinit var settings: SettingsPanel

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
        locationController.onLocationFix = {
            if (::myLocationFab.isInitialized) myLocationFab.setColorFilter(Palette.googleBlue)
        }
        locationController.onLastKnown = { loc ->
            mapController.centerOn(loc, 14.0, animate = false)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        val windowRoot = FrameLayout(this)
        mapView = MapView(this)
        windowRoot.addView(mapView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val root = FrameLayout(this).apply {
            isFocusableInTouchMode = true
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        chromeRoot = root
        windowRoot.addView(root, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        ViewCompat.setOnApplyWindowInsetsListener(windowRoot) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (isImeVisible != imeVisible) {
                isImeVisible = imeVisible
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

        // ---- Top: floating search bar + category chips row (stage 3 shell)
        val topContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topChrome = topContainer
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateFabOffset()
            updateMapChrome()
        }
        val searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.WHITE, 26f)
            elevation = dp(4).toFloat()
            setPaddingRelative(dp(4), 0, dp(4), 0)
        }
        val searchLeadingIcon = android.widget.ImageButton(this).apply {
            setImageResource(R.drawable.ic_search_24)
            setColorFilter(Palette.googleBlue)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            background = ripple()
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        searchBar.addView(searchLeadingIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        searchBox = EditText(this).apply {
            hint = "חיפוש ב־PocketIL"
            typeface = fonts.regular
            textSize = 16f
            setTextColor(Palette.textPrimary)
            setHintTextColor(Palette.textSecondary)
            setSingleLine()
            background = null
            textDirection = View.TEXT_DIRECTION_RTL
            setPaddingRelative(dp(2), 0, dp(8), 0)
        }
        searchBar.addView(searchBox, LinearLayout.LayoutParams(0, dp(52), 1f))
        // No trailing gear: settings lives in the bottom navigation bar now.
        topContainer.addView(searchBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(52)))

        // Category chips under the search bar (hidden while results are up)
        chips = CategoryChipsView(this, fonts)
        chips.moreIconRes = R.drawable.ic_expand_more_24
        chips.onMore = { showMoreCategories() }
        chips.setCategories(defaultCategories())
        topContainer.addView(chips.view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(8)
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
        root.addView(topContainer, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(12), dp(8), dp(12), 0)
        })

        // ---- Search suggestions above the map; settled results dock below it
        resultsScroll = ResultsViewport(this)
        resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll.setContent(resultsList)
        resultsScroll.background = rounded(Color.WHITE, 16f)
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

        // ---- Floating map buttons, end side: layers above my-location.
        // The column rides above the portrait sheet; in landscape it stays on the map side.
        fabColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val layersFab = mapControlButton(R.drawable.ic_layers_24, "שכבות מפה", ::showLayersDialog)
        fabColumn.addView(layersFab, LinearLayout.LayoutParams(dp(52), dp(52)))
        myLocationFab = mapControlButton(R.drawable.ic_my_location_24, "המיקום שלי") {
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
        fabColumn.addView(myLocationFab, LinearLayout.LayoutParams(dp(52), dp(52)).apply {
            topMargin = dp(12)
        })
        root.addView(fabColumn, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            marginEnd = dp(16)
            bottomMargin = dp(24)
        })

        // ---- Business card
        placeCard = PlaceBottomSheet(this, fonts)
        placeCard.refPoint = { mapController.refPoint() }
        placeCard.buildView()
        placeCard.card.visibility = View.GONE
        root.addView(placeCard.card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })

        // ---- First-run card: data missing (NO auto-download - user chooses)
        downloadPromptCard = this.buildDownloadPrompt(fonts, ::confirmFirstRunDownload, ::openOfflineData)
        downloadPromptCard.visibility = View.GONE
        root.addView(downloadPromptCard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(82))
        })

        appUpdater = AppUpdater(this, appInstallPermission::launch) {
            settings.refreshMain()
            updateBadges()
        }
        // ---- Settings panel (full screen, own "tab" for data downloads)
        settings = SettingsPanel(this, fonts, screenState,
            statusText = { dataManager.statusText() },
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
            onClearSearchHistory = { searchController.clearHistory() },
            onShareCrashLog = {
                crashReporter.shareIntent()?.let {
                    startActivity(Intent.createChooser(it, "שיתוף דוח קריסה"))
                }
            },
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
        savedPanel = SavedPanel(this, fonts, savedStore, refPoint = { mapController.refPoint() }, onOpen = { p ->
            val restore = savedPanel.pauseForPlace()
            returnToList = {
                restore()
                screenState.enter(ScreenState.Layer.SAVED)
            }
            placeCard.showPlace(p)
        })
        val savedView = savedPanel.buildView()
        savedView.visibility = View.GONE
        savedView.setPadding(0, 0, 0, dp(66))
        root.addView(savedView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        savedPanel.onClose = { screenState.exit(ScreenState.Layer.SAVED); updateChrome() }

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
        guidanceView.onEnd = ::stopNavigation
        guidanceView.onBottomOcclusionChanged(::updateMapChrome)

        centerProgress = ProgressBar(this)
        centerProgress.visibility = View.GONE
        root.addView(centerProgress, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        styleManager = MapStyleManager(this)
        markerManager = MarkerManager()
        mapController = MapController(this, lifecycleScope, mapView, directory,
            styleManager, markerManager, locationController)
        resultsView = ResultsListView(resultsScroll, resultsList, fonts)
        resultsView.onPlaceSelected = { place ->
            ++resultFrameId
            val restore = resultsView.pauseForPlace()
            returnToList = {
                screenState.enter(ScreenState.Layer.RESULTS)
                restore()
                chips.view.visibility = if (resultsView.categoryLabel != null) View.VISIBLE else View.GONE
            }
            placeCard.showPlace(place)
        }
        searchController = SearchController(lifecycleScope, directory,
            refPoint = { mapController.refPoint() }, resultsView = resultsView)
        placeCard.onFocusPlace = { pl ->
            mapController.centerOn(LatLng(pl.lat, pl.lon), 16.0, animate = true)
        }
        placeCard.onShown = {
            pendingMarker = null
            if (returnToList == null) searchController.dismiss()
            chips.view.visibility = View.GONE
            screenState.enter(ScreenState.Layer.PLACE)
            updateChrome()
        }
        placeCard.onStateChanged = { updateFabOffset() }
        placeCard.onDismissed = {
            pendingMarker = null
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
        mapController.onViewportMoving = { searchController.onMapMoved(false) }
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
            returnToList = null
            placeCard.showPlace(place, focus = false)
            pendingMarker = place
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
            if (!resultsView.keepCamera) frameResultsOnMap(places)
        }
        resultsView.onVisibilityChanged = { visible ->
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
        routePanel.onDismiss = {
            routeRequestId++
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
        // Save pill on the place sheet toggles the שמורים store.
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
        mapController.setup()
        searchController.attach(searchBox)
        // Google-style search mode: the leading magnifier becomes a back
        // arrow while the box is focused, and tapping it exits search.
        searchController.onFocusChanged = { focused ->
            if (focused) {
                searchLeadingIcon.setImageResource(R.drawable.ic_arrow_back_24)
                searchLeadingIcon.contentDescription = "חזרה למפה"
                searchLeadingIcon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                searchLeadingIcon.isClickable = true
                searchLeadingIcon.isFocusable = true
                searchLeadingIcon.setOnClickListener { searchController.dismiss() }
            } else {
                searchLeadingIcon.setImageResource(R.drawable.ic_search_24)
                searchLeadingIcon.contentDescription = null
                searchLeadingIcon.setOnClickListener(null)
                searchLeadingIcon.isClickable = false
                searchLeadingIcon.isFocusable = false
                searchLeadingIcon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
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
        if (requestCode == LocationController.REQUEST_CODE) locationController.onRequestPermissionsResult(grantResults)
    }

    // ---- First-run prompt: check only, never auto-download ---------------------

    // ---- Stage 3 shell: category chips, layers FAB, sheet-aware buttons -----

    private fun discardPlaceOrigin() {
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
                savedPanel.open()
                screenState.enter(ScreenState.Layer.SAVED)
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
                "התחלת ההורדה", onDismiss = { firstRunConfirm = null }, positiveColor = Palette.googleBlue) {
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
        val place = pendingMarker ?: return
        if (isImeVisible) return
        chromeRoot.doOnPreDraw {
            if (pendingMarker !== place || isImeVisible) return@doOnPreDraw
            pendingMarker = null
            if (placeCard.shownBusiness === place && placeCard.card.isShown) {
                mapController.revealMarker(LatLng(place.lat, place.lon))
            }
        }
    }

    /** Bar visible on the three tabs; hidden under place sheet / results /
     * modal sheets. Also re-parks the floating buttons. */
    private fun updateChrome() {
        val tabLayer = when (screenState.top) {
            ScreenState.Layer.MAP, ScreenState.Layer.SETTINGS, ScreenState.Layer.SAVED -> true
            else -> false
        }
        bottomBar.view.visibility =
            if (tabLayer && !isImeVisible && !layersSheet.isShowing && !routePanel.isShowing && !navActive()) View.VISIBLE else View.GONE
        when (screenState.top) {
            ScreenState.Layer.MAP -> bottomBar.setSelected(BottomNavBar.Tab.EXPLORE)
            ScreenState.Layer.SETTINGS -> bottomBar.setSelected(BottomNavBar.Tab.SETTINGS)
            ScreenState.Layer.SAVED -> bottomBar.setSelected(BottomNavBar.Tab.SAVED)
            else -> Unit
        }
        downloadPromptCard.visibility = if (offlineDataMissing && screenState.top == ScreenState.Layer.MAP &&
            !isImeVisible && !layersSheet.isShowing && !routePanel.isShowing && !navActive()) View.VISIBLE else View.GONE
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
        val gravity = (if (dock) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        if (params.gravity != gravity || params.topMargin != top) {
            params.gravity = gravity
            params.topMargin = top
            resultsScroll.layoutParams = params
        }
        resultsView.setDocked(dock)
        if (justDocked && !resultsView.keepCamera && mappedResults.isNotEmpty()) {
            frameResultsOnMap(mappedResults)
        }
    }

    private fun topResultsOcclusion(): Int =
        if (resultsScroll.visibility == View.VISIBLE && !resultsView.isDocked) resultsScroll.bottom else 0

    private fun bottomResultsOcclusion(): Int =
        if (resultsScroll.visibility == View.VISIBLE && resultsView.isDocked)
            resultsScroll.height + dp(8) else 0

    /** Google-Maps-style chip categories, mapped to the category ids stored
     * in israel_directory.db (data-2026-12). */
    private fun defaultCategories(): List<CategoryChipsView.Category> = listOf(
        CategoryChipsView.Category("מסעדות", setOf("restaurant", "casual_eatery"), R.drawable.map_marker_food),
        CategoryChipsView.Category("בתי קפה", setOf("cafe", "coffee_shop"), R.drawable.map_marker_food),
        CategoryChipsView.Category("תחנות דלק", setOf("gas_station", "fuel", "gas", "fueling_station"), R.drawable.map_marker_transport),
        CategoryChipsView.Category("בתי מלון", setOf("hotel"), R.drawable.map_marker_lodging),
        CategoryChipsView.Category("סופרמרקט", setOf("supermarket", "grocery", "greengrocer"), R.drawable.map_marker_retail),
        CategoryChipsView.Category("בתי מרקחת", setOf("pharmacy", "pharmacy_and_drug_store"), R.drawable.map_marker_health),
        CategoryChipsView.Category("בנקים וכספומטים", setOf("bank", "bank_or_credit_union", "atm"), R.drawable.map_marker_money),
        CategoryChipsView.Category("חניה", setOf("parking", "parking_entrance"), R.drawable.map_marker_transport),
        CategoryChipsView.Category("קניונים", setOf("shopping_mall", "mall"), R.drawable.map_marker_retail),
        CategoryChipsView.Category("חופים", setOf("beach"), R.drawable.map_marker_leisure),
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
        val scroll = android.widget.ScrollView(this).apply {
            addView(column)
            // The sheet wraps content; cap very tall lists near half the screen.
            maximumHeight(dp(420))
        }
        moreSheet.show(scroll)
    }

    private fun View.maximumHeight(px: Int) {
        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.height > px) v.layoutParams = v.layoutParams.apply { height = px }
        }
    }

    /** Layers bottom sheet: only toggles for layers the data actually has
     * (report 3.6). Today that is the business-marker layer. */
    private fun showLayersDialog() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(layersSheet.titleView("שכבות מפה"))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPaddingRelative(dp(16), dp(6), dp(16), dp(6))
            background = rounded(Palette.menuSurface, 16f)
        }
        row.addView(iconView(R.drawable.ic_layers_24, Palette.textSecondary).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        row.addView(TextView(this).apply {
            text = "סמני עסקים על המפה"
            textSize = 16f; typeface = fonts.regular; setTextColor(Palette.textPrimary)
            textDirection = View.TEXT_DIRECTION_RTL
            setPaddingRelative(dp(12), 0, dp(12), 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val toggle = android.widget.Switch(this).apply {
            isChecked = markersEnabled
            contentDescription = "סמני עסקים על המפה"
            minHeight = dp(48)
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
        val barUp = bottomBar.view.visibility == View.VISIBLE
        val cardVisible = placeCard.card.visibility == View.VISIBLE
        val sideCard = cardVisible && placeCardOnSide()
        // A single row keeps both buttons below the search chrome on short
        // landscape screens, on the opposite side from the card.
        val freeHeight = chromeRoot.height - topChrome.bottom - when {
            sideCard -> 0
            cardVisible -> placeCard.card.height + dp(8)
            barUp -> bottomBar.view.height
            ::resultsView.isInitialized -> bottomResultsOcclusion()
            else -> 0
        }
        val compact = sideCard || freeHeight < dp(144)
        fabColumn.visibility = when {
            navActive() -> View.GONE
            isImeVisible || freeHeight < dp(76) -> View.INVISIBLE
            else -> View.VISIBLE
        }
        val orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (fabColumn.orientation != orientation) {
            fabColumn.orientation = orientation
            val params = myLocationFab.layoutParams as LinearLayout.LayoutParams
            params.topMargin = if (compact) 0 else dp(12)
            params.marginStart = if (compact) dp(12) else 0
            myLocationFab.layoutParams = params
        }
        var target = if (barUp) -bottomBar.view.height.toFloat() else 0f
        if (sideCard || (!cardVisible && !barUp)) {
            if (!sideCard && ::resultsView.isInitialized) target -= bottomResultsOcclusion()
            // On rotation, don't animate from the old portrait offset, which
            // may now be entirely above the shorter window.
            fabColumn.animate().cancel()
            fabColumn.translationY = target
        } else {
            if (cardVisible) target -= (placeCard.card.height + dp(8)).toFloat()
            else if (::resultsView.isInitialized) target -= bottomResultsOcclusion().toFloat()
            fabColumn.animate().translationY(target).setDuration(120).start()
        }
    }

    // ---- In-app routing (nav/) -----------------------------------------------

    private fun onRouteToPlace(place: Place) {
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
            routePanel.show(RouteUiState.Ready(place.name, route.durationText, route.distanceText, route.instructions))
            frameRouteOnMap(route.points)
        }
    }

    // ---- Live guidance --------------------------------------------------------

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
        fabColumn.visibility = View.GONE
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
        fabColumn.visibility = View.VISIBLE
        locationController.setGuidanceRate(false)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        clearRoute()
        updateChrome()
    }

    private fun onGuidanceFix(loc: android.location.Location) {
        val session = navSession ?: return
        if (!guidanceView.isShowing || navRerouting) return
        val st = session.update(loc.latitude, loc.longitude)
        if (st.arrived) {
            guidanceView.showArrived()
            mapController.centerOn(LatLng(st.snappedLat, st.snappedLon), 17.0, true)
            return
        }
        if (st.offRoute) { rerouteFrom(LatLng(loc.latitude, loc.longitude)); return }
        val etaText = io.github.jcool_j.pocketil.nav.RoutingManager.Route(
            st.remainingMeters, st.remainingMillis, emptyList(), emptyList()).let { "${it.durationText} · ${it.distanceText}" }
        guidanceView.bind(st, etaText)
        mapController.centerOn(LatLng(st.snappedLat, st.snappedLon), 17.0, true)
    }

    private fun rerouteFrom(from: LatLng) {
        val dest = navDestination ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - navLastReroute < 10_000L) return
        navLastReroute = now
        navRerouting = true
        guidanceView.showRerouting()
        routingManager.route(from, LatLng(dest.lat, dest.lon)) { route, _ ->
            if (navSession == null) return@route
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
    }

    private fun searchAreaInsets(): android.graphics.Rect = mapBaseInsets().apply {
        // The floating action sits below the chips and above a small portion
        // of the map. It does not make that entire horizontal strip invisible.
        val lastBar = if (chips.view.visibility == View.VISIBLE) chips.view else searchBox.parent as View
        top += topChrome.top + lastBar.bottom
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
        val top = maxOf(if (topChrome.visibility == View.VISIBLE) topChrome.bottom else 0,
            topResultsOcclusion())
        val side = placeCardOnSide()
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
        if (navActive()) bottom = maxOf(bottom, guidanceView.bottomOcclusion)
        mapController.setChromeInsets(edge.left + dp(8), edge.top + top + dp(8),
            edge.right + dp(8), edge.bottom + bottom + dp(8))
    }

    private fun frameRouteOnMap(points: List<LatLng>) {
        val first = points.firstOrNull() ?: return
        val guard = routeRequestId
        chromeRoot.doOnPreDraw {
            if (guard != routeRequestId || isFinishing || isDestroyed || navActive()) return@doOnPreDraw
            val edge = mapBaseInsets()
            val side = dp(32)
            val top = edge.top + topChrome.bottom + dp(12)
            val bottom = edge.bottom + dp(16) + if (routePanel.isShowing) routePanel.visibleSheetHeight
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
            val side = dp(32)
            val top = edge.top + maxOf(topResultsOcclusion() + dp(8), topChrome.bottom + dp(12))
            val bottom = edge.bottom + dp(16) + maxOf(bottomResultsOcclusion(),
                if (bottomBar.view.visibility == View.VISIBLE) bottomBar.view.height else 0)
            if (mapView.width <= edge.left + edge.right + side * 2 ||
                mapView.height <= top + bottom + dp(48)) return@doOnPreDraw
            when (val target = io.github.jcool_j.pocketil.map.ResultPins.targetFor(places)) {
                null -> Unit
                is io.github.jcool_j.pocketil.map.ResultPins.Target.Center ->
                    mapController.centerOn(target.point, target.zoom, animate = true)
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
                    guidanceView.isShowing -> stopNavigation()
                    routePanel.isShowing -> routePanel.dismiss()
                    layersSheet.isShowing -> layersSheet.dismiss()
                    else -> when (screenState.top) {
                        ScreenState.Layer.SETTINGS -> { settings.back(); updateChrome() }
                        ScreenState.Layer.SAVED -> savedPanel.close()
                        ScreenState.Layer.PLACE -> placeCard.hide()
                        ScreenState.Layer.RESULTS -> {
                            searchController.dismiss()
                        }
                        ScreenState.Layer.MAP -> {
                            if (searchBox.hasFocus()) {
                                searchController.dismiss()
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
        locationController.stop()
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
