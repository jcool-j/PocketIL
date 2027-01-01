package io.github.jcool_j.pocketil.map

import io.github.jcool_j.pocketil.data.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property.TEXT_ANCHOR_TOP
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Owns the business markers on the map.
 *
 * Businesses are rendered as a clustered GeoJSON source instead of native
 * annotation markers, so dense areas collapse into count bubbles and expand
 * smoothly while zooming (report stage 5: clustering + transition
 * animations). Each point is a circle colored by its Google-Maps-style
 * category family with its Hebrew name under it; a selected place gets a
 * separate highlight circle.
 *
 * The layers live inside the map style, so they must be re-attached after
 * every style reload: [reattach] restores them and re-applies the last
 * feature set. Tap dispatch stays with MapController's DB-nearest-place
 * lookup, which keeps working because the visual points sit on the same
 * coordinates. */
class MarkerManager(private val night: Boolean = false) {

    /** Optional category artwork, layered above the geographic point. */
    private var categoryIcons: CategoryIcons.CategoryIconSet? = null

    internal fun installArtwork(map: MapLibreMap?, icons: CategoryIcons.CategoryIconSet) = guard {
        categoryIcons = icons
        map?.style?.let(::applyArtwork)
    }

    private fun applyArtwork(style: Style) {
        val icons = categoryIcons ?: return
        if (style.getLayer(LAYER_POINT_LABEL) == null || style.getLayer(LAYER_POINT_ICONS) != null) return
        for ((name, bmp) in icons.images) {
            if (style.getImage(name) == null) style.addImage(name, bmp)
        }
        style.addLayerBelow(SymbolLayer(LAYER_POINT_ICONS, SRC_BUSINESSES)
            .withProperties(iconImage(Expression.get(PROP_ICON)), iconSize(1f))
            .withFilter(Expression.not(Expression.has("point_count"))), LAYER_POINT_LABEL)
    }

    /** Last places shown, kept so a style reload can restore them. */
    private var lastFeatures: FeatureCollection = FeatureCollection.fromFeatures(emptyArray())
    private var selectedId: Long? = null
    private var selectedFeature: Feature? = null

    /** Search/category results pinned on the map, kept for style reloads.
     * A separate layer above the business markers: red, Google-style, and
     * independent of the zoom-based nearby-business refresh, so a camera
     * move while results are up never wipes them. */
    private var lastResultFeatures: FeatureCollection = FeatureCollection.fromFeatures(emptyArray())

    private var addressFeature: Feature? = null

    internal fun showAddress(map: MapLibreMap, point: LatLng) = guard {
        addressFeature = Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude))
        applyAddress(map.style)
    }

    internal fun clearAddress(map: MapLibreMap?) = guard {
        addressFeature = null
        (map?.style?.getSourceAs<GeoJsonSource>("address-point"))?.setGeoJson(FeatureCollection.fromFeatures(emptyArray()))
    }

    private fun applyAddress(style: Style?) {
        if (style == null) return
        val address = addressFeature ?: return
        val source = style.getSourceAs<GeoJsonSource>("address-point") ?: GeoJsonSource("address-point").also {
            style.addSource(it)
            style.addLayer(CircleLayer("address-point-marker", "address-point").withProperties(
                circleRadius(9f), circleColor("#185ABC"), circleStrokeWidth(3f), circleStrokeColor("#FFFFFF")))
        }
        source.setGeoJson(FeatureCollection.fromFeature(address))
    }

    /** Pins the given search/category results on the map. */
    fun showResults(map: MapLibreMap, places: List<Place>, saved: Boolean = false) = guard {
        val features = places.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addNumberProperty(PROP_ID, p.id)
                addStringProperty(PROP_NAME, p.name)
                addStringProperty(PROP_COLOR, if (saved) "#006575" else RESULT_COLOR)
                val label = if (saved) (if (night) "#8edfeb" else "#005663")
                    else (if (night) "#ffb7aa" else RESULT_LABEL_COLOR)
                addStringProperty("label_color", label)
            }
        }
        lastResultFeatures = FeatureCollection.fromFeatures(features)
        val style = map.style ?: return
        ensureResultLayers(style)
        (style.getSourceAs<GeoJsonSource>(SRC_RESULTS))?.setGeoJson(lastResultFeatures)
    }

    fun clearResults(map: MapLibreMap?) = guard {
        lastResultFeatures = FeatureCollection.fromFeatures(emptyArray())
        (map?.style?.getSourceAs<GeoJsonSource>(SRC_RESULTS))?.setGeoJson(lastResultFeatures)
    }

    /** Database results are nearest first. Present a small, immutable center
     * preview while the worker prepares the rest. The same clustered source
     * receives one complete snapshot next, with no duplicates or extra query. */
    internal suspend fun prepare(
        places: List<Place>,
        nextFrame: suspend () -> Unit = { awaitFrame() },
        display: (FeatureCollection) -> Unit,
    ) {
        val features = ArrayList<Feature>(places.size)
        val families = HashMap<String?, Family>()
        suspend fun through(limit: Int) = withContext(Dispatchers.Default) {
            for (i in features.size until limit) {
                ensureActive()
                val p = places[i]
                val family = families.getOrPut(p.category) { familyFor(p.category) }
                features.add(Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                    addNumberProperty(PROP_ID, p.id)
                    addStringProperty(PROP_NAME, p.name)
                    addStringProperty(PROP_COLOR, colorFor(family))
                    addStringProperty(PROP_ICON, iconFor(family))
                })
            }
            FeatureCollection.fromFeatures(features.toList())
        }
        if (places.size >= 2 * PREVIEW) {
            display(through(PREVIEW))
            nextFrame()
        }
        display(through(places.size))
    }

    internal fun show(map: MapLibreMap, features: FeatureCollection) = guard {
        lastFeatures = features
        val style = map.style ?: return
        ensureLayers(style)
        style.getSourceAs<GeoJsonSource>(SRC_BUSINESSES)?.setGeoJson(lastFeatures)
    }

    fun clear(map: MapLibreMap?) = guard {
        lastFeatures = FeatureCollection.fromFeatures(emptyArray())
        selectedId = null
        selectedFeature = null
        val style = map?.style ?: return
        (style.getSourceAs<GeoJsonSource>(SRC_BUSINESSES))?.setGeoJson(lastFeatures)
        (style.getSourceAs<GeoJsonSource>(SRC_SELECTED))?.setGeoJson(
            FeatureCollection.fromFeatures(emptyArray()))
    }

    /** Highlights one place (e.g. after it was selected). */
    fun select(map: MapLibreMap, place: Place) = guard {
        selectedId = place.id
        selectedFeature = Feature.fromGeometry(Point.fromLngLat(place.lon, place.lat)).apply {
            addNumberProperty(PROP_ID, place.id)
        }
        val style = map.style ?: return
        ensureLayers(style)
        (style.getSourceAs<GeoJsonSource>(SRC_SELECTED))?.setGeoJson(
            FeatureCollection.fromFeature(selectedFeature!!))
    }

    fun clearSelection(map: MapLibreMap) = guard {
        selectedId = null
        selectedFeature = null
        (map.style?.getSourceAs<GeoJsonSource>(SRC_SELECTED))?.setGeoJson(
            FeatureCollection.fromFeatures(emptyArray()))
    }

    /** Re-adds the marker sources/layers after the style was (re)loaded and
     * re-applies the last feature set. Called by MapController when the style
     * finishes loading. */
    fun reattach(map: MapLibreMap) = guard {
        val style = map.style ?: return@guard
        ensureLayers(style)
        ensureResultLayers(style)
        applyAddress(style)
        (style.getSourceAs<GeoJsonSource>(SRC_BUSINESSES))?.setGeoJson(lastFeatures)
        (style.getSourceAs<GeoJsonSource>(SRC_SELECTED))?.setGeoJson(
            selectedFeature?.let { FeatureCollection.fromFeature(it) }
                ?: FeatureCollection.fromFeatures(emptyArray()))
        (style.getSourceAs<GeoJsonSource>(SRC_RESULTS))?.setGeoJson(lastResultFeatures)
    }

    private fun ensureResultLayers(style: Style) {
        if (style.getSource(SRC_RESULTS) == null) {
            style.addSource(GeoJsonSource(SRC_RESULTS,
                FeatureCollection.fromFeatures(emptyArray())))
            val circles = CircleLayer(LAYER_RESULTS, SRC_RESULTS)
                .withProperties(
                    circleColor(Expression.get(PROP_COLOR)),
                    circleStrokeColor("#ffffff"),
                    circleStrokeWidth(2.5f),
                    circleRadius(9f))
            val labels = SymbolLayer(LAYER_RESULT_LABEL, SRC_RESULTS)
                .withProperties(
                    textField("{$PROP_NAME}"),
                    textFont(arrayOf("NotoSans-Bold")),
                    textAnchor(TEXT_ANCHOR_TOP),
                    textSize(11.5f),
                    textColor(Expression.get("label_color")),
                    textHaloColor(if (night) "#17232c" else "#ffffff"),
                    textHaloWidth(1.5f),
                    textOffset(arrayOf(0f, 1.4f)))
            // A selected row can share its coordinates with a result circle.
            // Keep the larger highlighted marker above both result layers.
            for (layer in listOf(circles, labels)) {
                if (style.getLayer(LAYER_SELECTED) != null) style.addLayerBelow(layer, LAYER_SELECTED)
                else style.addLayer(layer)
            }
        }
    }

    /** Marker failures (GeoJSON serialization, style state) must never
     * crash the app: worst case the map shows no businesses for a beat. */
    private inline fun guard(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            io.github.jcool_j.pocketil.CrashReporter.logNonFatal("MarkerManager", e)
        }
    }

    private fun ensureLayers(style: Style) {
        if (style.getSource(SRC_BUSINESSES) == null) {
            style.addSource(GeoJsonSource(SRC_BUSINESSES,
                FeatureCollection.fromFeatures(emptyArray()),
                GeoJsonOptions()
                    .withCluster(true)
                    .withClusterRadius(48)
                    .withClusterMaxZoom(14)))

            // Cluster bubbles: Google-blue, sized by point count.
            style.addLayer(CircleLayer(LAYER_CLUSTERS, SRC_BUSINESSES)
                .withProperties(
                    circleColor(CLUSTER_COLOR),
                    circleStrokeColor("#ffffff"),
                    circleStrokeWidth(2f),
                    circleRadius(Expression.step(Expression.get("point_count"),
                        13f, Expression.stop(25, 16f), Expression.stop(100, 20f))))
                .withFilter(Expression.has("point_count")))

            style.addLayer(SymbolLayer(LAYER_CLUSTER_COUNT, SRC_BUSINESSES)
                .withProperties(
                    textField("{point_count_abbreviated}"),
                    textFont(arrayOf("NotoSans-Bold")),
                    textSize(12f),
                    textColor("#ffffff"),
                    textHaloColor("#ffffff"),
                    textHaloWidth(0f))
                .withFilter(Expression.has("point_count")))

            // Icon collision and text placement are independent of whether a
            // shop exists. Keep a small center below the 26 dp Maki artwork,
            // sharing the same clustered source and visibility switch. An
            // ordinary point stays smaller than a result or selected pin.
            val unclustered = Expression.not(Expression.has("point_count"))
            style.addLayer(CircleLayer(LAYER_POINTS, SRC_BUSINESSES)
                .withProperties(
                    circleColor(Expression.get(PROP_COLOR)),
                    circleStrokeColor(if (night) "#17232c" else "#ffffff"),
                    circleStrokeWidth(1.5f),
                    circleRadius(Expression.interpolate(Expression.linear(), Expression.zoom(),
                        Expression.stop(12, 3f), Expression.stop(15, 4.5f), Expression.stop(18, 7f))))
                .withFilter(unclustered))

            style.addLayer(SymbolLayer(LAYER_POINT_LABEL, SRC_BUSINESSES)
                .withProperties(
                    textField("{$PROP_NAME}"),
                    textFont(arrayOf("NotoSans-Regular")),
                    textAnchor(TEXT_ANCHOR_TOP),
                    textSize(11f),
                    textColor(if (night) "#e2edf2" else "#31434f"),
                    textHaloColor(if (night) "#17232c" else "#ffffff"),
                    textHaloWidth(1.2f),
                    textOffset(arrayOf(0f, 1.3f)))
                .withFilter(unclustered))
            applyArtwork(style)
        }
        if (style.getSource(SRC_SELECTED) == null) {
            style.addSource(GeoJsonSource(SRC_SELECTED,
                FeatureCollection.fromFeatures(emptyArray())))
            style.addLayer(CircleLayer(LAYER_SELECTED, SRC_SELECTED)
                .withProperties(
                    circleColor(SELECTED_COLOR),
                    circleStrokeColor("#ffffff"),
                    circleStrokeWidth(3f),
                    circleRadius(13f)))
            style.addLayer(CircleLayer("biz-selected-center", SRC_SELECTED)
                .withProperties(circleColor("#83170f"), circleRadius(5f)))
        }
    }

    companion object {
        private const val PREVIEW = 32
        private const val SRC_BUSINESSES = "businesses"
        private const val SRC_SELECTED = "business-selected"
        private const val SRC_RESULTS = "search-results"
        private const val LAYER_CLUSTERS = "biz-clusters"
        private const val LAYER_CLUSTER_COUNT = "biz-cluster-count"
        private const val LAYER_POINTS = "biz-points"
        private const val LAYER_POINT_ICONS = "biz-point-icons"
        private const val LAYER_POINT_LABEL = "biz-point-label"
        private const val LAYER_SELECTED = "biz-selected"
        private const val LAYER_RESULTS = "result-pins"
        private const val LAYER_RESULT_LABEL = "result-pin-label"
        private const val PROP_ID = "place_id"
        private const val PROP_NAME = "name"
        private const val PROP_COLOR = "color"
        private const val PROP_ICON = "icon"

        private const val CLUSTER_COLOR = "#1a73e8"
        private const val SELECTED_COLOR = "#d93025"
        private const val RESULT_COLOR = "#ea4335"
        private const val RESULT_LABEL_COLOR = "#b3261e"

        private val COLOR_FOOD = "#b35c14"
        private val COLOR_HEALTH = "#c0392b"
        private val COLOR_MONEY = "#00695c"
        private val COLOR_LODGING = "#8e5ea2"
        private val COLOR_EDUCATION = "#455a64"
        private val COLOR_LEISURE = "#2e7d32"
        private val COLOR_CIVIC = "#795548"
        private val COLOR_TRANSPORT = "#546e7a"
        private val COLOR_RETAIL = "#3b7bd4"
        private val COLOR_DEFAULT = "#70757a"

        /** Category family behind both the marker color and the marker glyph.
         * Worship is its own family here (own glyph) but shares the civic color. */
        internal enum class Family {
            FOOD, HEALTH, MONEY, LODGING, EDUCATION, WORSHIP, CIVIC,
            TRANSPORT, RETAIL, LEISURE, OTHER
        }

        /** Maps a free-text Overture/OSM category string to a category family.
         * Token-based: category strings are snake_case mixes of both sources.
         * Order matters: the first matching family wins (e.g.
         * food_and_beverage_store is food, pharmacy_and_drug_store is health,
         * before the retail "store"). */
        internal fun familyFor(category: String?): Family {
            if (category == null) return Family.OTHER
            val tokens = category.lowercase()
                .split('_', ' ', ';', '-', ',', '/')
                .filter { it.isNotEmpty() }
                .toSet()
            fun any(vararg words: String) = words.any { it in tokens }
            return when {
                any("restaurant", "eatery", "food", "cafe", "coffee", "bakery",
                    "bar", "pub", "brewery", "winery", "ice", "cream", "deli",
                    "butcher", "pizza", "juice", "pastry", "confectionery",
                    "pasta", "seafood", "hookah", "lounge", "nightclub",
                    "smoothie", "beer", "caterer") -> Family.FOOD
                any("clinic", "hospital", "dental", "dentist", "pharmacy",
                    "doctor", "doctors", "medical", "health", "optician",
                    "optometrist", "veterinary", "ambulance", "emergency",
                    "lab", "diagnostics", "rehabilitation") -> Family.HEALTH
                any("bank", "atm", "financial", "insurance", "bureau",
                    "money", "accountant") -> Family.MONEY
                any("hotel", "lodging", "hostel", "guest", "resort", "motel",
                    "camp", "camping", "campground", "chalet", "apartment",
                    "inn", "breakfast", "bed") -> Family.LODGING
                any("school", "education", "college", "university",
                    "kindergarten", "preschool", "library", "tutoring") -> Family.EDUCATION
                any("worship", "mikveh", "mikvah", "monastery", "religion",
                    "synagogue", "church", "mosque") -> Family.WORSHIP
                any("police", "government", "courthouse", "embassy",
                    "townhall", "post", "prison", "military", "community",
                    "public", "fire") -> Family.CIVIC
                any("gas", "fuel", "charging", "automotive", "car", "auto",
                    "vehicle", "parking", "taxi", "bus", "train", "platform",
                    "stop", "station", "ferry", "airport", "transport",
                    "travel") -> Family.TRANSPORT
                any("store", "shop", "shopping", "mall", "supermarket",
                    "market", "boutique", "kiosk", "minimarket", "greengrocer",
                    "florist", "gift", "books", "clothes", "shoes", "fashion",
                    "jewelry", "jewellery", "toys", "electronics", "furniture",
                    "hardware", "convenience", "flowers", "gifts", "fabric",
                    "watches", "houseware", "stationery") -> Family.RETAIL
                any("park", "museum", "beach", "attraction", "zoo", "sport",
                    "sports", "gym", "fitness", "swimming", "theatre",
                    "theater", "cinema", "movie", "gallery", "stadium",
                    "playground", "viewpoint", "nature", "garden", "amusement",
                    "music", "art", "event", "historic", "monument", "castle",
                    "aquarium", "bowling", "arcade", "dance", "pool") -> Family.LEISURE
                else -> Family.OTHER
            }
        }

        /** Google-Maps-style category family color. */
        private fun colorFor(family: Family): String = when (family) {
            Family.FOOD -> COLOR_FOOD
            Family.HEALTH -> COLOR_HEALTH
            Family.MONEY -> COLOR_MONEY
            Family.LODGING -> COLOR_LODGING
            Family.EDUCATION -> COLOR_EDUCATION
            Family.WORSHIP, Family.CIVIC -> COLOR_CIVIC
            Family.TRANSPORT -> COLOR_TRANSPORT
            Family.RETAIL -> COLOR_RETAIL
            Family.LEISURE -> COLOR_LEISURE
            Family.OTHER -> COLOR_DEFAULT
        }

        /** Style-image key of the family's marker bitmap (see CategoryIcons). */
        internal fun iconFor(category: String?): String = iconFor(familyFor(category))

        private fun iconFor(family: Family): String = when (family) {
            Family.FOOD -> CategoryIcons.FOOD
            Family.HEALTH -> CategoryIcons.HEALTH
            Family.MONEY -> CategoryIcons.MONEY
            Family.LODGING -> CategoryIcons.LODGING
            Family.EDUCATION -> CategoryIcons.EDUCATION
            Family.WORSHIP -> CategoryIcons.WORSHIP
            Family.CIVIC -> CategoryIcons.CIVIC
            Family.TRANSPORT -> CategoryIcons.TRANSPORT
            Family.RETAIL -> CategoryIcons.RETAIL
            Family.LEISURE -> CategoryIcons.LEISURE
            Family.OTHER -> CategoryIcons.DEFAULT
        }
    }
}
