package io.github.jcool_j.pocketil.map

import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString

/** Owns the route polyline on the map: a Google-style blue line with a white
 * casing, rendered as two LineLayers over one GeoJSON source. Like the
 * business markers, the layers live inside the style and must be re-attached
 * after every style reload; [reattach] restores them with the last route.
 * Drawing happens through MapController.showRoute/clearRoute; MainActivity
 * only supplies the point list. */
class RouteRenderer {

    /** Last route shown, kept so a style reload can restore it. */
    private var lastRoute: FeatureCollection = FeatureCollection.fromFeatures(emptyArray())

    /** Draws (or replaces) the route. Needs at least 2 points. */
    fun showRoute(map: MapLibreMap, points: List<LatLng>) = guard {
        lastRoute = if (points.size >= 2) {
            val path = points.map { org.maplibre.geojson.Point.fromLngLat(it.longitude, it.latitude) }
            // Mark the road endpoint computed by the offline router, even
            // after the original place selection or saved panel has closed.
            FeatureCollection.fromFeatures(listOf(
                Feature.fromGeometry(LineString.fromLngLats(path)),
                Feature.fromGeometry(path.last()).apply { addBooleanProperty("destination", true) },
            ))
        } else FeatureCollection.fromFeatures(emptyArray())
        val style = map.style ?: return
        ensureLayers(style)
        (style.getSourceAs<GeoJsonSource>(SRC_ROUTE))?.setGeoJson(lastRoute)
    }

    fun clearRoute(map: MapLibreMap) = guard {
        lastRoute = FeatureCollection.fromFeatures(emptyArray())
        (map.style?.getSourceAs<GeoJsonSource>(SRC_ROUTE))?.setGeoJson(lastRoute)
    }

    /** Re-adds the route source/layers after a style reload and re-applies
     * the last route. Called by MapController's style-finished listener,
     * before the location puck re-activates, so the dot stays above the line. */
    fun reattach(map: MapLibreMap) = guard {
        val style = map.style ?: return@guard
        ensureLayers(style)
        (style.getSourceAs<GeoJsonSource>(SRC_ROUTE))?.setGeoJson(lastRoute)
    }

    private inline fun guard(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("RouteRenderer", e)
        }
    }

    private fun ensureLayers(style: Style) {
        if (style.getSource(SRC_ROUTE) == null) {
            style.addSource(GeoJsonSource(SRC_ROUTE,
                FeatureCollection.fromFeatures(emptyArray())))

            // White casing first (renders under the blue line).
            style.addLayer(LineLayer(LAYER_ROUTE_CASING, SRC_ROUTE)
                .withProperties(
                    lineColor("#ffffff"),
                    lineOpacity(0.9f),
                    lineCap(org.maplibre.android.style.layers.Property.LINE_CAP_ROUND),
                    lineJoin(org.maplibre.android.style.layers.Property.LINE_JOIN_ROUND),
                    lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(),
                        Expression.stop(8, 3.5f), Expression.stop(14, 9f), Expression.stop(18, 16f)))))

            style.addLayer(LineLayer(LAYER_ROUTE_LINE, SRC_ROUTE)
                .withProperties(
                    lineColor(ROUTE_BLUE),
                    lineCap(org.maplibre.android.style.layers.Property.LINE_CAP_ROUND),
                    lineJoin(org.maplibre.android.style.layers.Property.LINE_JOIN_ROUND),
                    lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(),
                        Expression.stop(8, 2f), Expression.stop(14, 6f), Expression.stop(18, 11f)))))
            style.addLayer(CircleLayer("route-end", SRC_ROUTE)
                .withFilter(Expression.has("destination"))
                .withProperties(circleColor("#b42318"), circleRadius(9f),
                    circleStrokeColor("#ffffff"), circleStrokeWidth(3f)))
        }
    }

    companion object {
        private const val SRC_ROUTE = "route"
        private const val LAYER_ROUTE_CASING = "route-casing"
        private const val LAYER_ROUTE_LINE = "route-line"
        private const val ROUTE_BLUE = "#1a73e8"
    }
}
