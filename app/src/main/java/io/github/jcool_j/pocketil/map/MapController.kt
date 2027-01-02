package io.github.jcool_j.pocketil.map

import android.content.Context
import android.graphics.PointF
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.data.VisibleMapArea
import io.github.jcool_j.pocketil.location.LocationController
import io.github.jcool_j.pocketil.ui.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/** Owns the map itself: camera, gestures, camera-idle marker refreshes and the
 * tap flow. All DB queries run off the main thread; a newer event cancels the
 * stale job. UI results are delivered through the callbacks below. */
class MapController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val mapView: MapView,
    private val directory: DirectoryDb,
    private val styleManager: MapStyleManager,
    private val markerManager: MarkerManager,
    private val location: LocationController,
) {
    var map: MapLibreMap? = null
        private set

    /** A place was picked on the map (marker tap or tap-near-a-place). */
    var onPlaceSelected: ((Place) -> Unit)? = null

    /** A bare map point was tapped (no place within 60 m). */
    var onPointSelected: ((LatLng) -> Unit)? = null

    /** Returns true when a confirmed tap on empty map space dismissed search.
     * In that case, don't open a dropped-point card for the same tap. */
    var onEmptyMapTap: (() -> Boolean)? = null

    /** Businesses around a tapped point, for the results list. */
    var onAreaResults: ((String, List<Place>) -> Unit)? = null

    internal var onViewportMoving: (() -> Unit)? = null
    internal var onMapGesture: (() -> Unit)? = null
    internal var placeSelectionEnabled = true
        set(value) {
            field = value
            if (!value) tapJob?.cancel()
        }
    internal var onViewportChangedByGesture: (() -> Unit)? = null
    private var gestureMove = false
    private var gestureId = 0L
    private var savedOnly = false
    private var resultsById: Map<Long, Place> = emptyMap()

    /** The unobscured map rectangle, projected at the instant of the tap. */
    internal fun visibleArea(insets: Rect): Pair<VisibleMapArea, LatLng>? {
        val m = map ?: return null
        val l = insets.left.toFloat()
        val t = insets.top.toFloat()
        val r = (mapView.width - insets.right).toFloat()
        val b = (mapView.height - insets.bottom).toFloat()
        if (r - l < 2 || b - t < 2) return null
        val p = m.projection
        val corners = listOf(PointF(l, t), PointF(r, t), PointF(r, b), PointF(l, b)).map {
            val spot = p.fromScreenLocation(it)
            VisibleMapArea.Point(spot.latitude, spot.longitude)
        }
        if (corners.any { !it.lat.isFinite() || !it.lon.isFinite() }) return null
        val area = VisibleMapArea(corners)
        val center = p.fromScreenLocation(PointF((l + r) / 2, (t + b) / 2))
        return if (area.searchable && center.latitude.isFinite() && center.longitude.isFinite()) area to center else null
    }

    internal fun showAddressPoint(point: LatLng) {
        tapJob?.cancel()
        map?.let { markerManager.showAddress(it, point) }
    }

    internal fun clearAddressPoint() {
        markerManager.clearAddress(map)
    }

    private var markerJob: Job? = null
    private var tapJob: Job? = null

    /** Blue dot + accuracy ring, fed manually from LocationController fixes. */
    private val locationPuck = LocationPuckController(context)

    /** Google-style route line (blue with white casing). */
    private val routeRenderer = RouteRenderer()

    /** Chrome insets (px: left, top, right, bottom) for the compass,
     * attribution and logo; applied once the map exists. */
    private var chromeInsets: IntArray? = null

    /** Master switch for the business-marker layer (layers FAB, stage 3). */
    private var markersEnabled = true

    fun setup(restoreCamera: Boolean = false) {
        // Let the base map and circles render while category artwork decodes.
        scope.launch {
            try {
                val artwork = withContext(Dispatchers.Default) { CategoryIcons.load(context) }
                markerManager.installArtwork(map, artwork)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.icons", e)
            }
        }
        locationPuck.hasPermission = { location.hasPermission }
        location.onLocationFixRaw = { locationPuck.onNewLocation(it) }
        mapView.getMapAsync { m ->
            map = m
            styleManager.apply(m)
            locationPuck.onMapReady(m)
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.logoGravity = Gravity.START or Gravity.BOTTOM
            m.uiSettings.attributionGravity = Gravity.START or Gravity.BOTTOM
            m.uiSettings.setAttributionDialogManager(OfflineMapCredits(context, m))
            m.uiSettings.compassGravity = Gravity.START or Gravity.TOP
            if (!restoreCamera) {
                val fix = location.deviceLocation
                // A new MapLibre camera can report (0, 0) before any interaction.
                m.moveCamera(CameraUpdateFactory.newLatLngZoom(fix ?: LatLng(31.5, 34.9),
                    if (fix == null) 7.0 else 14.0))
            }

            m.addOnCameraMoveStartedListener { reason ->
                markerJob?.cancel()
                gestureMove = reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
                if (gestureMove) {
                    gestureId++
                    onMapGesture?.invoke()
                }
                onViewportMoving?.invoke()
            }
            m.addOnCameraIdleListener {
                refreshMarkers(m)
                if (gestureMove) {
                    gestureMove = false
                    onViewportChangedByGesture?.invoke()
                }
            }

            // Marker sources/layers live inside the style: re-attach them
            // (with the last feature set) after every style load.
            mapView.addOnDidFinishLoadingStyleListener {
                markerManager.reattach(m)
                routeRenderer.reattach(m)
                // The puck re-activates last so its layers land on top of
                // the route and marker layers.
                locationPuck.onStyleFinished()
                refreshMarkers(m)
            }
            applyChromeInsets()

            // Prefer a rendered result. The local nearest lookup is the
            // fallback for an ordinary map tap without a matching result.
            m.addOnMapClickListener { point ->
                gestureMove = false
                if (placeSelectionEnabled) onTap(point)
                true
            }

            // Leave single taps and multi-touch gestures with MapLibre. This
            // listener intercepts only the custom street-level double tap.
            // A double-tap at street-level zoom returns to the full area; the
            // whole second-tap sequence is consumed so MapLibre does not also
            // zoom in. Other zoom levels keep the default double-tap zoom.
            var swallow = false
            val doubleTap = android.view.GestureDetector(context,
                object : android.view.GestureDetector.SimpleOnGestureListener() {
                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        if (placeSelectionEnabled && DoubleTapZoom.shouldReset(m.cameraPosition.zoom)) {
                            swallow = true
                            gestureMove = false
                            val a = DoubleTapZoom.FULL_AREA
                            m.animateCamera(CameraUpdateFactory.newLatLngBounds(
                                LatLngBounds.from(a[2], a[3], a[0], a[1]), 0), 600)
                        }
                        return false
                    }
                })
            mapView.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) swallow = false
                try { doubleTap.onTouchEvent(event) } catch (_: Exception) {}
                val consume = swallow
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) swallow = false
                consume
            }
        }
    }

    /** Reference point for distance ordering: device GPS, falling back to map center. */
    fun refPoint(): LatLng =
        location.deviceLocation ?: map?.cameraPosition?.target ?: LatLng(31.5, 34.9)

    fun goToMyLocation() {
        try {
            val loc = location.deviceLocation
            if (loc == null) {
                Toast.makeText(context, "המיקום עדיין לא זמין", Toast.LENGTH_SHORT).show()
                return
            }
            centerOn(loc, 15.5, animate = true)
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.goToMyLocation", e)
            Toast.makeText(context, "לא ניתן לגשת למיקום כרגע", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun selectMarker(place: Place?) {
        val m = map ?: return
        if (place == null) markerManager.clearSelection(m) else markerManager.select(m, place)
    }

    /** The card and keyboard have settled. Center list selections in the
     * exposed map. A direct tap keeps its zoom and only clears covered edges. */
    internal fun revealMarker(point: LatLng, focus: Boolean) {
        val m = map ?: return
        val (left, top, right, bottom) = chromeInsets ?: return
        if (focus) {
            centerInViewport(point, 16.0, Rect(left, top, right, bottom))
            return
        }
        val xMax = mapView.width - right
        val yMax = mapView.height - bottom
        if (xMax <= left || yMax <= top) return
        val pin = m.projection.toScreenLocation(point)
        fun overflow(value: Float, low: Int, high: Int): Float {
            val clearance = minOf(context.dp(16), (high - low) / 2)
            return value - value.coerceIn((low + clearance).toFloat(), (high - clearance).toFloat())
        }
        val dx = overflow(pin.x, left, xMax)
        val dy = overflow(pin.y, top, yMax)
        if (dx == 0f && dy == 0f) return
        val center = PointF(mapView.width / 2f + dx, mapView.height / 2f + dy)
        m.easeCamera(CameraUpdateFactory.newLatLng(m.projection.fromScreenLocation(center)))
    }

    fun centerOn(point: LatLng, zoom: Double, animate: Boolean) {
        val m = map ?: return
        // newLatLngZoom retains native padding from an earlier bounds fit.
        // Absolute targets (including GPS) belong in the physical viewport.
        val update = CameraUpdateFactory.newCameraPosition(CameraPosition.Builder()
            .target(point).zoom(zoom).padding(0.0, 0.0, 0.0, 0.0).build())
        if (animate) m.animateCamera(update) else m.moveCamera(update)
    }

    /** A user pan or pinch on the place card owns the camera from then on. */
    internal fun rememberCamera(): () -> Unit {
        val camera = map?.cameraPosition
        val revision = gestureId
        return {
            if (camera != null && gestureId == revision) {
                map?.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 260)
            }
        }
    }

    /** Shift the target into the visible map without persisting the sheet
     * as camera padding. Use the final zoom even during another animation. */
    internal fun centerInViewport(point: LatLng, zoom: Double, insets: Rect, animate: Boolean = true) {
        val m = map ?: return
        val camera = m.cameraPosition
        val target = if (camera.tilt == 0.0) ViewportCenter.offset(point, zoom,
            mapView.pixelRatio, camera.bearing, (insets.right - insets.left) / 2.0,
            (insets.bottom - insets.top) / 2.0) else point
        centerOn(target, zoom, animate)
    }

    /** Re-applies the style, e.g. after the PMTiles file was installed. */
    fun reapplyStyle() {
        markerJob?.cancel()
        markerManager.clear(map)
        map?.let { styleManager.apply(it) }
    }

    /** Physical insets for camera calculations. Native controls use relative margins. */
    fun setChromeInsets(left: Int, top: Int, right: Int, bottom: Int) {
        val next = intArrayOf(left, top, right, bottom, mapView.width, mapView.height, mapView.layoutDirection)
        if (next.contentEquals(chromeInsets)) return
        chromeInsets = next
        // Camera calculations need the new insets immediately. Native view
        // margins must change after, not inside, the parent's layout pass.
        if (!applyingInsets) {
            applyingInsets = true
            mapView.post {
                applyingInsets = false
                if (mapView.isAttachedToWindow) applyChromeInsets()
            }
        }
    }

    private var applyingInsets = false

    private fun applyChromeInsets() {
        val m = map ?: return
        val (l, t, r, b) = chromeInsets ?: return
        // In 11.13.5 UiSettings also writes marginStart and marginEnd.
        // In Hebrew the first argument therefore protects the right edge.
        val rtl = mapView.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val maxW = (mapView.width - context.dp(104)).coerceAtLeast(0)
        val inline = mapView.width - l - r >= context.dp(280)
        val maxH = (mapView.height - context.dp(if (inline) 48 else 76)).coerceAtLeast(0)
        val start = (if (rtl) r else l).coerceIn(0, maxW)
        val end = (if (rtl) l else r).coerceIn(0, maxW - start)
        val bottom = b.coerceIn(0, maxH)
        val top = t.coerceIn(0, maxH - bottom)
        try {
            val ui = m.uiSettings
            ui.setCompassMargins(start, top, end, 0)
            ui.setAttributionMargins(start, 0, end, bottom)
            if (inline) ui.setLogoMargins(start + context.dp(48), 0, end, bottom + context.dp(14))
            else ui.setLogoMargins(start, 0, end, bottom + context.dp(48))
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.chromeInsets", e)
        }
    }

    /** Frames the bounds with per-side pixel padding, so the caller can pass
     * the real top bar and bottom sheet heights. */
    fun frameBounds(bounds: LatLngBounds, paddingLeft: Int, paddingTop: Int,
                    paddingRight: Int, paddingBottom: Int, animate: Boolean = true) {
        val m = map ?: return
        try {
            if (m.cameraPosition.tilt == 0.0) {
                // A native asymmetric fit leaves the optical center shifted
                // even after results close or the device rotates. Fit the same
                // usable size symmetrically, then shift only the target.
                val x = (paddingLeft + paddingRight + 1) / 2
                val y = (paddingTop + paddingBottom + 1) / 2
                val fit = m.getCameraForLatLngBounds(bounds, intArrayOf(x, y, x, y)) ?: return
                centerInViewport(fit.target ?: return, fit.zoom,
                    Rect(paddingLeft, paddingTop, paddingRight, paddingBottom), animate)
            } else {
                // A perspective view needs the native fit for its four corners.
                val update = CameraUpdateFactory.newLatLngBounds(bounds,
                    paddingLeft, paddingTop, paddingRight, paddingBottom)
                if (animate) m.animateCamera(update) else m.moveCamera(update)
            }
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.frameBounds", e)
        }
    }

    /** Pins search/category results on the map (survives style reloads and
     * the zoom-based nearby-business refresh). */
    fun showResultPins(places: List<Place>, saved: Boolean = false) {
        savedOnly = saved
        if (saved) tapJob?.cancel()
        resultsById = places.associateBy { it.id }
        map?.let { markerManager.showResults(it, places, saved) }
    }

    fun clearResultPins() {
        savedOnly = false
        resultsById = emptyMap()
        map?.let { markerManager.clearResults(it) }
    }

    /** Draws (or replaces) the route line: Google-style blue with a white
     * casing. Survives style reloads. Needs at least 2 points. */
    fun showRoute(points: List<LatLng>) {
        map?.let { routeRenderer.showRoute(it, points) }
    }

    internal fun showTransitRoute(geometry: io.github.jcool_j.pocketil.transit.TransitMapGeometry) {
        transitWalkPoints = geometry.walks.sumOf { it.size }
        map?.let { routeRenderer.showTransit(it,geometry) }
    }

    /** How many walking points the last transit or walking route handed to the
     * renderer. Used by the device test to prove a walk was drawn, not a line. */
    internal fun transitWalkPointCount(): Int = transitWalkPoints

    private var transitWalkPoints = 0

    /** Frames the whole route with per-side pixel padding (e.g. the real
     * bottom-sheet height as paddingBottom). */
    fun frameRoute(points: List<LatLng>, paddingLeft: Int, paddingTop: Int,
                   paddingRight: Int, paddingBottom: Int, animate: Boolean = true) {
        if (points.size < 2) return
        val builder = LatLngBounds.Builder()
        points.forEach { builder.include(it) }
        frameBounds(builder.build(), paddingLeft, paddingTop, paddingRight, paddingBottom, animate)
    }

    fun clearRoute() {
        map?.let { routeRenderer.clearRoute(it) }
    }

    /** Layers FAB: show/hide the business markers. Hidden means no marker
     * queries at all, not just invisible layers. */
    fun setMarkersEnabled(enabled: Boolean) {
        if (markersEnabled == enabled) return
        markersEnabled = enabled
        val m = map ?: return
        if (enabled) refreshMarkers(m)
        else {
            markerJob?.cancel()
            markerManager.clear(m)
        }
    }

    /** Reloads the business markers for the current camera position. */
    private fun refreshMarkers(m: MapLibreMap) {
        if (!markersEnabled) return
        val cam = m.cameraPosition
        val target = cam.target
        if (cam.zoom >= 12.0 && directory.isReady && target != null) {
            // Clustering handles density, so markers show from a lower
            // zoom with a wider query than the old unclustered markers.
            val radius = when {
                cam.zoom >= 14.5 -> (20_000.0 / Math.pow(2.0, cam.zoom - 14.5) + 150.0)
                    .coerceAtMost(1200.0)
                cam.zoom >= 13.0 -> 1800.0
                else -> 3000.0
            }
            val limit = if (cam.zoom >= 14.5) 150 else 400
            val lat = target.latitude
            val lon = target.longitude
            // DB query off the main thread; a newer idle event cancels the stale one.
            markerJob?.cancel()
            markerJob = scope.launch {
                // A DB error here must never reach lifecycleScope's uncaught
                // handler: it would crash the app from a mere camera move.
                try {
                    val places = withContext(Dispatchers.IO) {
                        directory.nearby(lat, lon, radiusMeters = radius, limit = limit)
                    }
                    markerManager.prepare(places) { snapshot ->
                        if (isActive && markersEnabled) markerManager.show(m, snapshot)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.refreshMarkers", e)
                    return@launch
                }
            }
        } else if (cam.zoom < 11.5) {
            markerJob?.cancel()
            markerManager.clear(m)
        }
    }

    /** Match the small target to a rendered result by id before consulting
     * the full directory. At low zoom the nearest unfiltered shop can differ. */
    private fun resultAt(point: LatLng): Place? {
        val m = map ?: return null
        if (resultsById.isEmpty() || m.style == null) return null
        return try {
            val p = m.projection.toScreenLocation(point)
            val r = context.dp(21)
            val hit = android.graphics.RectF(p.x - r, p.y - r, p.x + r, p.y + r)
            m.queryRenderedFeatures(hit, "result-pins")
                .mapNotNull { it.getNumberProperty("place_id")?.toLong()?.let(resultsById::get) }
                .minByOrNull { point.distanceTo(LatLng(it.lat, it.lon)) }
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.resultAt", e)
            null
        }
    }

    /** Tap on the map: show the point's info and the businesses around it. */
    private fun onTap(point: LatLng) {
        tapJob?.cancel()
        resultAt(point)?.let { place ->
            onPlaceSelected?.invoke(place)
            return
        }
        if (savedOnly) return
        clearAddressPoint()
        if (!directory.isReady) {
            onEmptyMapTap?.invoke()
            return
        }
        tapJob = scope.launch {
            val nearest = try {
                withContext(Dispatchers.IO) {
                    directory.nearby(point.latitude, point.longitude,
                        radiusMeters = 200.0, limit = 1).firstOrNull()
                }
            } catch (e: Exception) {
                io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.onTap.nearest", e)
                return@launch
            }
            if (!isActive) return@launch
            if (nearest != null && nearest.distanceMeters <= 60.0) {
                onPlaceSelected?.invoke(nearest)
                return@launch
            }
            if (onEmptyMapTap?.invoke() == true) return@launch
            map?.let { markerManager.clearSelection(it) }
            onPointSelected?.invoke(point)
            val around = try {
                withContext(Dispatchers.IO) {
                    directory.nearby(point.latitude, point.longitude,
                        radiusMeters = 500.0, limit = 30)
                }
            } catch (e: Exception) {
                io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.onTap.around", e)
                return@launch
            }
            if (isActive) onAreaResults?.invoke("עסקים ונקודות עניין באזור", around)
        }
    }
}
