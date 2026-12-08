package io.github.jcool_j.pocketil.map

import io.github.jcool_j.pocketil.data.Place
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/** Owns the business markers on the map: add, replace, clear, and tap dispatch.
 * Clustering (report stage 5) plugs in here without touching MapController. */
class MarkerManager {

    /** Called when a marker that maps to a place is tapped. */
    var onMarkerClick: ((Place) -> Unit)? = null

    private val businessMarkers = mutableListOf<Marker>()
    private val markerPlaces = mutableMapOf<Long, Place>()

    fun clear(map: MapLibreMap?) {
        businessMarkers.forEach { map?.removeMarker(it) }
        businessMarkers.clear()
        markerPlaces.clear()
    }

    /** Replaces the current markers with the given places. */
    fun show(map: MapLibreMap, places: List<Place>) {
        clear(map)
        for (p in places) {
            val marker = map.addMarker(MarkerOptions()
                .position(LatLng(p.lat, p.lon))
                .title(p.name))
            markerPlaces[marker.id] = p
            businessMarkers.add(marker)
        }
    }

    /** MapLibre OnMarkerClickListener contract: always consumed. */
    fun handleClick(marker: Marker): Boolean {
        markerPlaces[marker.id]?.let { onMarkerClick?.invoke(it) }
        return true
    }
}
