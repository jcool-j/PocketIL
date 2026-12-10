package io.github.jcool_j.pocketil.map

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap

/** The Google-Maps-style location puck: a blue dot with a light accuracy
 * ring, fed manually from the app's own provider (no Google Play Services on
 * the device, so no FusedLocationProvider; [useDefaultLocationEngine] stays
 * off and every fix is pushed with forceLocationUpdate).
 *
 * Permission timing is owned by LocationController/MainActivity and does not
 * change here: the component only activates once [hasPermission] is true, and
 * activates lazily on the first fix, which also covers the user granting the
 * permission mid-session.
 *
 * The component's layers live inside the map style, so they vanish on every
 * style reload (PMTiles install, style re-apply). MapController's
 * style-finished listener calls [onStyleFinished] LAST (after the markers and
 * route layers re-attach), so the dot always ends up on top again. */
class LocationPuckController(private val context: Context) {

    /** Wired to LocationController.hasPermission by MapController. */
    var hasPermission: () -> Boolean = { false }

    private var map: MapLibreMap? = null
    private var lastLocation: Location? = null
    private var activated = false

    fun onMapReady(m: MapLibreMap) {
        map = m
        push()
    }

    /** Called by MapController after the style finishes reloading, once the
     * other overlay layers (markers, route) are back, so the puck's layers
     * are re-added on top of them. Re-activates and re-pushes the last fix. */
    fun onStyleFinished() {
        activated = false
        push()
    }

    /** Called with each raw fix (carries accuracy for the ring). */
    fun onNewLocation(location: Location) {
        lastLocation = location
        push()
    }

    @SuppressLint("MissingPermission")
    private fun push() {
        val m = map ?: return
        if (!activated && !tryActivate(m)) return
        val fix = lastLocation ?: return
        try {
            m.locationComponent.forceLocationUpdate(fix)
        } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("LocationPuckController.push", e)
        }
    }

    @SuppressLint("MissingPermission")
    private fun tryActivate(m: MapLibreMap): Boolean {
        if (activated) return true
        if (!hasPermission()) return false
        val style = m.style ?: return false
        if (!style.isFullyLoaded) return false
        return try {
            val options = LocationComponentOptions.builder(context)
                .pulseEnabled(false)
                .accuracyColor(PUCK_BLUE)
                .accuracyAlpha(ACCURACY_ALPHA)
                .foregroundTintColor(PUCK_BLUE)
                .backgroundTintColor(android.graphics.Color.WHITE)
                .elevation(6f)
                .enableStaleState(true)
                .staleStateTimeout(STALE_TIMEOUT_MS)
                .build()
            val component = m.locationComponent
            component.activateLocationComponent(
                LocationComponentActivationOptions.builder(context, style)
                    .locationComponentOptions(options)
                    .useDefaultLocationEngine(false)
                    .build())
            component.isLocationComponentEnabled = true
            component.cameraMode = CameraMode.NONE
            component.renderMode = RenderMode.NORMAL
            activated = true
            true
        } catch (e: Exception) {
            // Never crash the app for a visual aid: worst case there is no dot.
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("LocationPuckController.activate", e)
            false
        }
    }

    companion object {
        private const val PUCK_BLUE = 0xFF1A73E8.toInt()
        private const val ACCURACY_ALPHA = 0.15f

        /** Grey the dot only after a full minute without a fix; provider
         * updates arrive ~every 10 s, so a shorter timeout would flicker. */
        private const val STALE_TIMEOUT_MS = 60_000L
    }
}
