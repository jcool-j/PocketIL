package io.github.jcool_j.pocketil.map

import android.content.Context
import io.github.jcool_j.pocketil.ui.isNight
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.io.File

/** Owns the map style: sources, layers, colors, label fonts.
 * Applied on map ready and again after the PMTiles data file is installed.
 *
 * Light and dark styles share the same offline sources and
 * road/place hierarchy. Every layer was verified against the actual
 * israel_map.pmtiles schema (OpenMapTiles 3.16 via planetiler, max zoom 14):
 * landuse, landcover, park, water, waterway, water_name, boundary, building,
 * housenumber, transportation, transportation_name, place and poi all exist.
 * Labels prefer Hebrew (name:he) and fall back to the default name. */
class MapStyleManager(private val context: Context) {

    fun apply(m: MapLibreMap) {
        val pmtiles = File(context.filesDir, "israel_map.pmtiles")
        val sourceUrl = if (pmtiles.exists())
            "pmtiles://file://${pmtiles.absolutePath}" else "pmtiles://file:///nonexistent"
        m.setStyle(Style.Builder().fromJson(buildStyleJson(sourceUrl)))
    }

    internal fun buildStyleJson(sourceUrl: String, night: Boolean = context.isNight): String {
        fun tone(light: String, dark: String) = if (night) dark else light
        // Keep zoom as the outer interpolation. At each stop use width
        // alongside color so an arterial remains distinct in grayscale.
        fun roadWidth(motorway: Number, primary: Number, other: Number) =
            """["match", ["get", "class"], ["motorway", "trunk"], $motorway, "primary", $primary, $other]"""
        val halo = tone("#ffffff", "#17232c")
        val poiColors = poiColors(night)
        return """
    {
      "version": 8,
      "name": "PocketIL ${if (night) "Dark" else "Light"}",
      "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
      "sources": {
        "israel": {
          "type": "vector",
          "url": "$sourceUrl",
          "attribution": "${OfflineMapCredits.html}"
        }
      },
      "layers": [
        { "id": "background", "type": "background",
          "paint": { "background-color": "${tone("#f6f8fa", "#171f26")}" } },

        { "id": "landuse-residential", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["==", ["get", "class"], "residential"],
          "paint": { "fill-color": "${tone("#eff2f5", "#202a33")}" } },
        { "id": "landuse-commercial", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["commercial", "retail"]]],
          "paint": { "fill-color": "${tone("#f7eed9", "#383630")}", "fill-opacity": 0.7 } },
        { "id": "landuse-industrial", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["industrial", "railway", "garages"]]],
          "paint": { "fill-color": "${tone("#ebeef0", "#272e38")}", "fill-opacity": 0.8 } },
        { "id": "landuse-civic", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["hospital", "school", "college", "university"]]],
          "paint": { "fill-color": "${tone("#f7e7e5", "#3b3037")}", "fill-opacity": 0.9 } },
        { "id": "landuse-cemetery", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["==", ["get", "class"], "cemetery"],
          "paint": { "fill-color": "${tone("#d7e8de", "#263e37")}" } },

        { "id": "landcover-grass", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["in", ["get", "class"], ["literal", ["grass", "scrub", "crop", "farmland", "grassland"]]],
          "paint": { "fill-color": "${tone("#d6f0df", "#223d36")}", "fill-opacity": 0.7 } },
        { "id": "landcover-wood", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["==", ["get", "class"], "wood"],
          "paint": { "fill-color": "${tone("#b2e1ca", "#1b4339")}", "fill-opacity": 0.8 } },
        { "id": "landcover-wetland", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["==", ["get", "class"], "wetland"],
          "paint": { "fill-color": "${tone("#c2e4db", "#204241")}" } },
        { "id": "landcover-sand", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["in", ["get", "class"], ["literal", ["sand", "beach"]]],
          "paint": { "fill-color": "${tone("#f7eccf", "#423b31")}" } },

        { "id": "park", "type": "fill", "source": "israel", "source-layer": "park",
          "paint": { "fill-color": "${tone("#bdebd2", "#1f493d")}" } },

        { "id": "waterway", "type": "line", "source": "israel", "source-layer": "waterway",
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "${tone("#99d5f0", "#103955")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.5, 15, 3.5] } },
        { "id": "water", "type": "fill", "source": "israel", "source-layer": "water",
          "paint": { "fill-color": "${tone("#99d5f0", "#103955")}" } },

        { "id": "building", "type": "fill", "source": "israel", "source-layer": "building",
          "minzoom": 13,
          "paint": { "fill-color": "${tone("#e0e6ea", "#2e3944")}", "fill-outline-color": "${tone("#d2dbe0", "#374654")}" } },

        { "id": "boundary-district", "type": "line", "source": "israel", "source-layer": "boundary",
          "minzoom": 4,
          "filter": ["all", ["!=", ["get", "maritime"], 1], ["==", ["get", "admin_level"], 4]],
          "paint": { "line-color": "${tone("#c8c4c9", "#576370")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 4, 0.4, 10, 1.2],
            "line-dasharray": [3, 2] } },
        { "id": "boundary-country", "type": "line", "source": "israel", "source-layer": "boundary",
          "filter": ["all", ["!=", ["get", "maritime"], 1], ["==", ["get", "admin_level"], 2]],
          "paint": { "line-color": "${tone("#ad98a5", "#837487")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 2, 0.8, 10, 2.5],
            "line-dasharray": [4, 2] } },

        { "id": "road-casing-minor", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 13,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "${tone("#d8dfe4", "#283440")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 13, 1.6, 16, 7, 20, 14] } },
        { "id": "road-casing-major", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 5,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"],
              ["motorway", "trunk"], "${tone("#e89234", "#975326")}",
              "primary", "${tone("#d9b95c", "#71602d")}",
              "${tone("#c9d2d9", "#435362")}"],
            "line-width": ["interpolate", ["linear"], ["zoom"],
              5, ${roadWidth(1.8, 1.5, 1.2)}, 10, ${roadWidth(3.8, 3.1, 2.5)},
              14, ${roadWidth(11, 10, 9)}, 20, ${roadWidth(30, 28, 26)}] } },
        { "id": "road-fill-minor", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 13,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "${tone("#ffffff", "#425361")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 13, 0.9, 16, 5, 20, 10] } },
        { "id": "road-fill-major", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 5,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"],
              ["motorway", "trunk"], "${tone("#fca94c", "#d5844b")}",
              "primary", "${tone("#fdd663", "#968748")}",
              "${tone("#ffffff", "#425361")}"],
            "line-width": ["interpolate", ["linear"], ["zoom"],
              5, ${roadWidth(1, 0.8, 0.6)}, 8, ${roadWidth(1.8, 1.4, 1.1)},
              12, ${roadWidth(3.9, 3.4, 3)}, 16, ${roadWidth(13, 12, 11)},
              20, ${roadWidth(23, 21.5, 20)}] } },
        { "id": "road-rail", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 10,
          "filter": ["==", ["get", "class"], "rail"],
          "paint": { "line-color": "${tone("#9aa8b2", "#6a7c8a")}",
            "line-width": ["interpolate", ["linear"], ["zoom"], 10, 0.6, 15, 1.6],
            "line-dasharray": [4, 3] } },

        { "id": "road-label-major", "type": "symbol", "source": "israel", "source-layer": "transportation_name",
          "minzoom": 12,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 12, 11, 16, 13.5],
            "text-max-angle": 30 },
          "paint": { "text-color": "${tone("#415661", "#dbe7ec")}",
            "text-halo-color": "$halo", "text-halo-width": 1.2 } },
        { "id": "road-label-minor", "type": "symbol", "source": "israel", "source-layer": "transportation_name",
          "minzoom": 15,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11.5,
            "text-max-angle": 30 },
          "paint": { "text-color": "${tone("#526570", "#c5d6df")}",
            "text-halo-color": "$halo", "text-halo-width": 1.1 } },

        { "id": "housenumber", "type": "symbol", "source": "israel", "source-layer": "housenumber",
          "minzoom": 16,
          "layout": {
            "text-field": ["get", "housenumber"],
            "text-font": ["NotoSans-Regular"],
            "text-size": 9 },
          "paint": { "text-color": "${tone("#697783", "#a6bbc6")}",
            "text-halo-color": "$halo", "text-halo-width": 0.8 } },

        { "id": "poi-label-major", "type": "symbol", "source": "israel", "source-layer": "poi",
          "minzoom": 13, "maxzoom": 15,
          "filter": ["<=", ["get", "rank"], 5],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11,
            "text-anchor": "top",
            "text-offset": [0, 0.3],
            "text-optional": true },
          "paint": { "text-color": $poiColors,
            "text-halo-color": "$halo", "text-halo-width": 1 } },
        { "id": "poi-label", "type": "symbol", "source": "israel", "source-layer": "poi",
          "minzoom": 15,
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11,
            "text-anchor": "top",
            "text-offset": [0, 0.3],
            "text-optional": true },
          "paint": { "text-color": $poiColors,
            "text-halo-color": "$halo", "text-halo-width": 1 } },

        { "id": "place-neighbourhood", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 12,
          "filter": ["in", ["get", "class"], ["literal", ["suburb", "neighbourhood", "quarter"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11,
            "text-letter-spacing": 0.06,
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#55666e", "#b7c9d3")}",
            "text-halo-color": "$halo", "text-halo-width": 1.2 } },
        { "id": "place-village", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 10,
          "filter": ["in", ["get", "class"], ["literal", ["village", "hamlet", "isolated_dwelling"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11.5,
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#4b5d68", "#cadbe4")}",
            "text-halo-color": "$halo", "text-halo-width": 1.2 } },
        { "id": "place-town", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 8,
          "filter": ["==", ["get", "class"], "town"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 8, 12, 12, 15],
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#3b4b54", "#d6e6ed")}",
            "text-halo-color": "$halo", "text-halo-width": 1.4 } },
        { "id": "place-city", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 4,
          "filter": ["==", ["get", "class"], "city"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Bold"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 4, 13, 10, 19],
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#23343e", "#ecf4fc")}",
            "text-halo-color": "$halo", "text-halo-width": 1.6 } },
        { "id": "place-state", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 4,
          "filter": ["in", ["get", "class"], ["literal", ["state", "province"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 12,
            "text-letter-spacing": 0.15,
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#61727e", "#bccbd8")}",
            "text-halo-color": "$halo", "text-halo-width": 1.2 } },
        { "id": "place-country", "type": "symbol", "source": "israel", "source-layer": "place",
          "filter": ["==", ["get", "class"], "country"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Bold"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 1, 12, 8, 18],
            "text-letter-spacing": 0.15,
            "text-anchor": "center" },
          "paint": { "text-color": "${tone("#495d68", "#e1eaf1")}",
            "text-halo-color": "$halo", "text-halo-width": 1.4 } },

        { "id": "water-name", "type": "symbol", "source": "israel", "source-layer": "water_name",
          "minzoom": 9,
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11 },
          "paint": { "text-color": "${tone("#29617d", "#93d0ed")}",
            "text-halo-color": "${tone("#e4f6ff", "#103955")}", "text-halo-width": 1 } }
      ]
    }
    """.trimIndent()
    }

    companion object {
        /** POI label color by map-tile class, following the existing
         * category families (food, shopping, health, money, lodging, leisure,
         * education, civic/worship, transport, default gray). */
        private fun poiColors(night: Boolean): String {
            fun tone(light: String, dark: String) = if (night) dark else light
            return """["match", ["get", "class"],
            ["restaurant", "cafe", "fast_food", "bar", "pub", "biergarten", "bakery", "ice_cream", "food_court", "nightclub"], "${tone("#994d0f", "#ffbc7d")}",
            ["hospital", "clinic", "pharmacy", "dentist", "doctors", "veterinary"], "${tone("#ad3029", "#ffa69f")}",
            ["bank", "atm", "bureau_de_change"], "${tone("#00695c", "#80dfcd")}",
            ["hotel", "hostel", "guest_house", "motel", "alpine_hut", "camp_site", "chalet", "caravan_site", "lodging"], "${tone("#7c4590", "#e4aff8")}",
            ["school", "college", "university", "kindergarten", "library", "driving_school", "language_school", "music_school"], "${tone("#455a64", "#b0c7d5")}",
            ["park", "playground", "beach", "attraction", "museum", "zoo", "theme_park", "viewpoint", "stadium", "swimming_pool", "golf", "garden", "nature_reserve", "marina", "aquarium", "water_park", "cinema", "theatre", "arts_centre", "art_gallery", "bowling_alley", "amusement_arcade"], "${tone("#236a35", "#9ce1ad")}",
            ["townhall", "town_hall", "courthouse", "police", "fire_station", "embassy", "prison", "community_centre", "place_of_worship", "monastery", "post_office", "public_building"], "${tone("#795548", "#ebc9b9")}",
            ["parking", "fuel", "charging_station", "bus_station", "bus_stop", "railway", "subway", "ferry_terminal", "airport", "harbor", "car_rental", "car_wash", "taxi"], "${tone("#44606f", "#b7cee1")}",
            ["mall", "supermarket", "department_store", "convenience", "clothes", "shoes", "bag", "jewelry", "florist", "gift", "books", "toys", "sports", "mobile_phone", "electronics", "furniture", "hardware", "optician", "stationery", "kiosk", "greengrocer", "chemist", "boutique", "doityourself", "garden_centre", "hairdresser", "beauty", "laundry", "car", "bicycle"], "${tone("#225faa", "#9dc8ff")}",
            "${tone("#52616a", "#bac8d2")}"]"""
        }
    }
}
