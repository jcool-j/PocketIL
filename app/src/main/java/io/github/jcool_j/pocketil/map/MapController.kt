package io.github.jcool_j.pocketil.map

import android.content.Context
import android.widget.Toast
import io.github.jcool_j.pocketil.data.DirectoryDb
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.location.LocationController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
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

    /** Businesses around a tapped point, for the results list. */
    var onAreaResults: ((String, List<Place>) -> Unit)? = null

    private var markerJob: Job? = null
    private var tapJob: Job? = null

    /** Blue dot + accuracy ring, fed manually from LocationController fixes. */
    private val locationPuck = LocationPuckController(context)

    /** Master switch for the business-marker layer (layers FAB, stage 3). */
    private var markersEnabled = true

    fun setup() {
        markerManager.categoryIcons = CategoryIcons.load(context)
        locationPuck.hasPermission = { location.hasPermission }
        location.onLocationFixRaw = { locationPuck.onNewLocation(it) }
        mapView.getMapAsync { m ->
            map = m
            styleManager.apply(m)
            locationPuck.onMapReady(mapView, m)
            m.uiSettings.isCompassEnabled = true
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(refPoint(), 7.0))

            m.addOnCameraIdleListener { refreshMarkers(m) }

            // Marker sources/layers live inside the style: re-attach them
            // (with the last feature set) after every style load.
            mapView.addOnDidFinishLoadingStyleListener { markerManager.reattach(m) }

            // Business taps are resolved against the DB in onTap (nearest
            // place within 60 m), which matches the rendered marker points.
            m.addOnMapClickListener { point ->
                onTap(point)
                true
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
            map?.animateCamera(CameraUpdateFactory.newLatLngZoom(loc, 15.5))
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.goToMyLocation", e)
            Toast.makeText(context, "לא ניתן לגשת למיקום כרגע", Toast.LENGTH_SHORT).show()
        }
    }

    fun centerOn(point: LatLng, zoom: Double, animate: Boolean) {
        val m = map ?: return
        if (animate) m.animateCamera(CameraUpdateFactory.newLatLngZoom(point, zoom))
        else m.moveCamera(CameraUpdateFactory.newLatLngZoom(point, zoom))
    }

    /** Re-applies the style, e.g. after the PMTiles file was installed. */
    fun reapplyStyle() {
        map?.let { styleManager.apply(it) }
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
                val places = try {
                    withContext(Dispatchers.IO) {
                        directory.nearby(lat, lon, radiusMeters = radius, limit = limit)
                    }
                } catch (e: Exception) {
                    io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MapController.refreshMarkers", e)
                    return@launch
                }
                if (isActive) markerManager.show(m, places)
            }
        } else if (cam.zoom < 11.5) {
            markerJob?.cancel()
            markerManager.clear(m)
        }
    }

    /** Tap on the map: show the point's info and the businesses around it. */
    private fun onTap(point: LatLng) {
        if (!directory.isReady) return
        tapJob?.cancel()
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
                map?.let { markerManager.select(it, nearest) }
                onPlaceSelected?.invoke(nearest)
                return@launch
            }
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
