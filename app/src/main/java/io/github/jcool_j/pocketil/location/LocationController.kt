package io.github.jcool_j.pocketil.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.maplibre.android.geometry.LatLng

/** Owns GPS: permission flow, provider updates, and lifecycle stop/resume.
 * The Activity forwards onRequestPermissionsResult and calls start/stop from
 * its lifecycle; updates never leak past onPause. */
class LocationController(private val activity: ComponentActivity) : LocationListener {

    var deviceLocation: LatLng? = null
        private set

    /** Called on the main thread with each fresh fix (e.g. to tint the FAB). */
    var onLocationFix: ((LatLng) -> Unit)? = null

    /** Called by start() with the last known fix, so callers can center the camera. */
    var onLastKnown: ((LatLng) -> Unit)? = null

    private var locationManager: LocationManager? = null

    val hasPermission: Boolean
        get() = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Starts updates; asks for the permission first when it is missing. */
    @SuppressLint("MissingPermission")
    fun start() {
        if (!hasPermission) {
            ActivityCompat.requestPermissions(activity,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQUEST_CODE)
            return
        }
        val lm = activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            lm.getLastKnownLocation(provider)?.let {
                if (deviceLocation == null) deviceLocation = LatLng(it.latitude, it.longitude)
            }
            try { lm.requestLocationUpdates(provider, 10_000L, 10f, this) } catch (_: Exception) {}
        }
        deviceLocation?.let { onLastKnown?.invoke(it) }
    }

    fun stop() {
        locationManager?.removeUpdates(this)
    }

    /** Forwarded from Activity.onRequestPermissionsResult. */
    fun onRequestPermissionsResult(grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) start()
    }

    override fun onLocationChanged(location: Location) {
        val fix = LatLng(location.latitude, location.longitude)
        deviceLocation = fix
        onLocationFix?.invoke(fix)
    }

    companion object {
        const val REQUEST_CODE = 1
    }
}
