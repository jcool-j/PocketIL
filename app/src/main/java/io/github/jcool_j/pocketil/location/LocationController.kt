package io.github.jcool_j.pocketil.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.maplibre.android.geometry.LatLng

/** Owns GPS: permission flow, provider updates, and lifecycle stop/resume.
 * The Activity forwards onRequestPermissionsResult and calls start/stop from
 * its lifecycle. Active transit guidance continues while in the background. */
class LocationController(private val activity: ComponentActivity) : LocationListener {

    private var latestFix: Location? = null
    val deviceLocation: LatLng?
        get() = latestFix?.takeIf { hasPermission && isUsableFix(it, SystemClock.elapsedRealtimeNanos()) }
            ?.let { LatLng(it.latitude, it.longitude) }

    /** Called on the main thread with each fresh fix (e.g. to tint the FAB). */
    var onLocationFix: ((LatLng) -> Unit)? = null

    /** Raw fixes, including accuracy and bearing, for the map location puck.
     * Also fires with the last-known fix at start(), so the dot appears
     * immediately instead of waiting up to 10 s for the first live update. */
    var onLocationFixRaw: ((Location) -> Unit)? = null

    /** Every accepted fix, for live guidance (separate from the map puck callback). */
    var onGuidanceFix: ((Location) -> Unit)? = null

    private var locationManager: LocationManager? = null
    private var intervalMs = 10_000L
    // A distance threshold can expire a stationary user's "current" fix after
    // 60s, leaving Start and nearby departures unavailable until they move.
    private val minDistanceM = 0f

    fun setGuidanceRate(on: Boolean) = requestRate(if (on) 1000L else 10000L)

    @SuppressLint("MissingPermission")
    internal fun requestRate(interval: Long) {
        if (interval == intervalMs) return
        intervalMs = interval
        val lm = locationManager ?: return
        // A repeated request for this provider and listener replaces its
        // previous interval. Avoid dropping both registrations on a failed change.
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try { lm.requestLocationUpdates(provider, intervalMs, minDistanceM, this) } catch (_: Exception) {}
        }
    }

    /** Fine OR coarse ("approximate") counts: Android 12+ lets the user pick
     * approximate only, and we must not keep re-prompting in that case. */
    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Starts updates; asks for the permission first when it is missing.
     * Every provider call is guarded: some devices (notably MIUI) throw
     * SecurityException from getLastKnownLocation even when the permission
     * check passes, and a missing provider throws IllegalArgumentException.
     * Location must never crash the app - worst case we simply have no fix. */
    @SuppressLint("MissingPermission")
    fun start() {
        try {
            if (!hasPermission) {
                ActivityCompat.requestPermissions(activity,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST_CODE)
                return
            }
            val lm = activity.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return
            if (locationManager === lm) return
            locationManager = lm
            var cached: Location? = null
            val now = SystemClock.elapsedRealtimeNanos()
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    val fix = lm.getLastKnownLocation(provider)
                    if (fix != null && isUsableFix(fix, now) &&
                        fix.elapsedRealtimeNanos > (cached?.elapsedRealtimeNanos ?: 0L)) cached = fix
                } catch (_: SecurityException) {
                    // MIUI and approximate-only grants can reject individual providers.
                } catch (_: IllegalArgumentException) {
                    // Provider is not installed.
                }
                try {
                    lm.requestLocationUpdates(provider, intervalMs, minDistanceM, this)
                } catch (_: Exception) {}
            }
            cached?.let(::acceptFix)
        } catch (_: Exception) {}
    }

    fun stop() {
        val lm = locationManager
        locationManager = null
        try { lm?.removeUpdates(this) } catch (_: Exception) {}
    }

    /** Forwarded from Activity.onRequestPermissionsResult. */
    fun onRequestPermissionsResult(grantResults: IntArray) {
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } && hasPermission) start()
    }

    override fun onLocationChanged(location: Location) {
        try { if (locationManager != null) acceptFix(location) } catch (_: Exception) {}
    }

    private fun acceptFix(location: Location): Boolean {
        if (!hasPermission || !isUsableFix(location, SystemClock.elapsedRealtimeNanos()) ||
            location.elapsedRealtimeNanos <= (latestFix?.elapsedRealtimeNanos ?: 0L)) return false
        latestFix = Location(location)
        val fix = LatLng(location.latitude, location.longitude)
        onLocationFix?.invoke(fix)
        onLocationFixRaw?.invoke(location)
        try { onGuidanceFix?.invoke(location) } catch (_: Exception) {}
        return true
    }

    companion object {
        const val REQUEST_CODE = 1
        private const val MAX_AGE_NANOS = 60_000_000_000L

        internal fun isUsableFix(fix: Location, nowNanos: Long): Boolean {
            val at = fix.elapsedRealtimeNanos
            return at > 0L && at <= nowNanos && nowNanos - at < MAX_AGE_NANOS &&
                fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0
        }
    }
}
