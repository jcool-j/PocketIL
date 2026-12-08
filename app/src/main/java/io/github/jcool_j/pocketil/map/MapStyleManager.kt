package io.github.jcool_j.pocketil.map

import android.content.Context
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.io.File

/** Owns the map style: sources, layers, colors, label fonts.
 * Applied on map ready and again after the PMTiles data file is installed.
 *
 * The style targets a calm, Google-Maps-like light palette and a clear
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

    private fun buildStyleJson(sourceUrl: String): String = """
    {
      "version": 8,
      "name": "PocketIL Light",
      "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
      "sources": {
        "israel": {
          "type": "vector",
          "url": "$sourceUrl",
          "attribution": "© OpenMapTiles © OpenStreetMap contributors"
        }
      },
      "layers": [
        { "id": "background", "type": "background",
          "paint": { "background-color": "#f6f5f1" } },

        { "id": "landuse-residential", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["==", ["get", "class"], "residential"],
          "paint": { "fill-color": "#efede7" } },
        { "id": "landuse-commercial", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["commercial", "retail"]]],
          "paint": { "fill-color": "#f3ecd9", "fill-opacity": 0.7 } },
        { "id": "landuse-industrial", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["industrial", "railway", "garages"]]],
          "paint": { "fill-color": "#eae5dc", "fill-opacity": 0.8 } },
        { "id": "landuse-civic", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["in", ["get", "class"], ["literal", ["hospital", "school", "college", "university"]]],
          "paint": { "fill-color": "#f5ece2", "fill-opacity": 0.9 } },
        { "id": "landuse-cemetery", "type": "fill", "source": "israel", "source-layer": "landuse",
          "filter": ["==", ["get", "class"], "cemetery"],
          "paint": { "fill-color": "#dde5d4" } },

        { "id": "landcover-grass", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["in", ["get", "class"], ["literal", ["grass", "scrub", "crop", "farmland", "grassland"]]],
          "paint": { "fill-color": "#daecc7", "fill-opacity": 0.7 } },
        { "id": "landcover-wood", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["==", ["get", "class"], "wood"],
          "paint": { "fill-color": "#c3e0b3", "fill-opacity": 0.8 } },
        { "id": "landcover-wetland", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["==", ["get", "class"], "wetland"],
          "paint": { "fill-color": "#d2e4da" } },
        { "id": "landcover-sand", "type": "fill", "source": "israel", "source-layer": "landcover",
          "filter": ["in", ["get", "class"], ["literal", ["sand", "beach"]]],
          "paint": { "fill-color": "#f2ead0" } },

        { "id": "park", "type": "fill", "source": "israel", "source-layer": "park",
          "paint": { "fill-color": "#c8e7b9" } },

        { "id": "waterway", "type": "line", "source": "israel", "source-layer": "waterway",
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "#aad3f0",
            "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.5, 15, 3.5] } },
        { "id": "water", "type": "fill", "source": "israel", "source-layer": "water",
          "paint": { "fill-color": "#aad3f0" } },

        { "id": "building", "type": "fill", "source": "israel", "source-layer": "building",
          "minzoom": 13,
          "paint": { "fill-color": "#ddd6ce", "fill-outline-color": "#cfc7bd" } },

        { "id": "boundary-district", "type": "line", "source": "israel", "source-layer": "boundary",
          "minzoom": 4,
          "filter": ["all", ["!=", ["get", "maritime"], 1], ["==", ["get", "admin_level"], 4]],
          "paint": { "line-color": "#cfc5bf",
            "line-width": ["interpolate", ["linear"], ["zoom"], 4, 0.4, 10, 1.2],
            "line-dasharray": [3, 2] } },
        { "id": "boundary-country", "type": "line", "source": "israel", "source-layer": "boundary",
          "filter": ["all", ["!=", ["get", "maritime"], 1], ["==", ["get", "admin_level"], 2]],
          "paint": { "line-color": "#b39aa6",
            "line-width": ["interpolate", ["linear"], ["zoom"], 2, 0.8, 10, 2.5],
            "line-dasharray": [4, 2] } },

        { "id": "road-casing-minor", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 13,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "#d8d4cd",
            "line-width": ["interpolate", ["linear"], ["zoom"], 13, 1.6, 16, 7, 20, 14] } },
        { "id": "road-casing-major", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 5,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"],
              ["motorway", "trunk"], "#e89234",
              "primary", "#d9b95c",
              "#c9c6c0"],
            "line-width": ["interpolate", ["linear"], ["zoom"], 5, 1.2, 10, 2.5, 14, 9, 20, 26] } },
        { "id": "road-fill-minor", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 13,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": { "line-color": "#ffffff",
            "line-width": ["interpolate", ["linear"], ["zoom"], 13, 0.9, 16, 5, 20, 10] } },
        { "id": "road-fill-major", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 5,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": ["match", ["get", "class"],
              ["motorway", "trunk"], "#fca94c",
              "primary", "#fdd663",
              "#ffffff"],
            "line-width": ["interpolate", ["linear"], ["zoom"], 5, 0.6, 8, 1.1, 12, 3, 16, 11, 20, 20] } },
        { "id": "road-rail", "type": "line", "source": "israel", "source-layer": "transportation",
          "minzoom": 10,
          "filter": ["==", ["get", "class"], "rail"],
          "paint": { "line-color": "#b3b3b3",
            "line-width": ["interpolate", ["linear"], ["zoom"], 10, 0.6, 15, 1.6],
            "line-dasharray": [4, 3] } },

        { "id": "road-label-major", "type": "symbol", "source": "israel", "source-layer": "transportation_name",
          "minzoom": 12,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 12, 10, 16, 13],
            "text-max-angle": 30 },
          "paint": { "text-color": "#6f6f6f",
            "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
        { "id": "road-label-minor", "type": "symbol", "source": "israel", "source-layer": "transportation_name",
          "minzoom": 15,
          "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track", "pedestrian", "path", "living_street"]]],
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 10.5,
            "text-max-angle": 30 },
          "paint": { "text-color": "#8a8a8a",
            "text-halo-color": "#ffffff", "text-halo-width": 1.1 } },

        { "id": "housenumber", "type": "symbol", "source": "israel", "source-layer": "housenumber",
          "minzoom": 16,
          "layout": {
            "text-field": ["get", "housenumber"],
            "text-font": ["NotoSans-Regular"],
            "text-size": 9 },
          "paint": { "text-color": "#a39a8e",
            "text-halo-color": "#ffffff", "text-halo-width": 0.8 } },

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
          "paint": { "text-color": $POI_COLOR_MATCH,
            "text-halo-color": "#ffffff", "text-halo-width": 1 } },
        { "id": "poi-label", "type": "symbol", "source": "israel", "source-layer": "poi",
          "minzoom": 15,
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11,
            "text-anchor": "top",
            "text-offset": [0, 0.3],
            "text-optional": true },
          "paint": { "text-color": $POI_COLOR_MATCH,
            "text-halo-color": "#ffffff", "text-halo-width": 1 } },

        { "id": "place-neighbourhood", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 12,
          "filter": ["in", ["get", "class"], ["literal", ["suburb", "neighbourhood", "quarter"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11,
            "text-letter-spacing": 0.06,
            "text-anchor": "center" },
          "paint": { "text-color": "#70757a",
            "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
        { "id": "place-village", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 10,
          "filter": ["in", ["get", "class"], ["literal", ["village", "hamlet", "isolated_dwelling"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11.5,
            "text-anchor": "center" },
          "paint": { "text-color": "#5f6368",
            "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
        { "id": "place-town", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 8,
          "filter": ["==", ["get", "class"], "town"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 8, 12, 12, 15],
            "text-anchor": "center" },
          "paint": { "text-color": "#4b4f54",
            "text-halo-color": "#ffffff", "text-halo-width": 1.4 } },
        { "id": "place-city", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 4,
          "filter": ["==", ["get", "class"], "city"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Bold"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 4, 13, 10, 19],
            "text-anchor": "center" },
          "paint": { "text-color": "#3c4043",
            "text-halo-color": "#ffffff", "text-halo-width": 1.6 } },
        { "id": "place-state", "type": "symbol", "source": "israel", "source-layer": "place",
          "minzoom": 4,
          "filter": ["in", ["get", "class"], ["literal", ["state", "province"]]],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 12,
            "text-letter-spacing": 0.15,
            "text-anchor": "center" },
          "paint": { "text-color": "#9aa0a6",
            "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
        { "id": "place-country", "type": "symbol", "source": "israel", "source-layer": "place",
          "filter": ["==", ["get", "class"], "country"],
          "layout": {
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Bold"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 1, 12, 8, 18],
            "text-letter-spacing": 0.15,
            "text-anchor": "center" },
          "paint": { "text-color": "#80868b",
            "text-halo-color": "#ffffff", "text-halo-width": 1.4 } },

        { "id": "water-name", "type": "symbol", "source": "israel", "source-layer": "water_name",
          "minzoom": 9,
          "layout": {
            "symbol-placement": "line",
            "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
            "text-font": ["NotoSans-Regular"],
            "text-size": 11 },
          "paint": { "text-color": "#5f95b5",
            "text-halo-color": "#f0f7fb", "text-halo-width": 1 } }
      ]
    }
    """.trimIndent()

    companion object {
        /** POI label color by map-tile class, following the common Google Maps
         * category families (food, shopping, health, money, lodging, leisure,
         * education, civic/worship, transport, default gray). */
        private const val POI_COLOR_MATCH = """["match", ["get", "class"],
            ["restaurant", "cafe", "fast_food", "bar", "pub", "biergarten", "bakery", "ice_cream", "food_court", "nightclub"], "#b35c14",
            ["hospital", "clinic", "pharmacy", "dentist", "doctors", "veterinary"], "#c0392b",
            ["bank", "atm", "bureau_de_change"], "#00695c",
            ["hotel", "hostel", "guest_house", "motel", "alpine_hut", "camp_site", "chalet", "caravan_site", "lodging"], "#8e5ea2",
            ["school", "college", "university", "kindergarten", "library", "driving_school", "language_school", "music_school"], "#455a64",
            ["park", "playground", "beach", "attraction", "museum", "zoo", "theme_park", "viewpoint", "stadium", "swimming_pool", "golf", "garden", "nature_reserve", "marina", "aquarium", "water_park", "cinema", "theatre", "arts_centre", "art_gallery", "bowling_alley", "amusement_arcade"], "#2e7d32",
            ["townhall", "town_hall", "courthouse", "police", "fire_station", "embassy", "prison", "community_centre", "place_of_worship", "monastery", "post_office", "public_building"], "#795548",
            ["parking", "fuel", "charging_station", "bus_station", "bus_stop", "railway", "subway", "ferry_terminal", "airport", "harbor", "car_rental", "car_wash", "taxi"], "#546e7a",
            ["mall", "supermarket", "department_store", "convenience", "clothes", "shoes", "bag", "jewelry", "florist", "gift", "books", "toys", "sports", "mobile_phone", "electronics", "furniture", "hardware", "optician", "stationery", "kiosk", "greengrocer", "chemist", "boutique", "doityourself", "garden_centre", "hairdresser", "beauty", "laundry", "car", "bicycle"], "#3b7bd4",
            "#70757a"]"""
    }
}
