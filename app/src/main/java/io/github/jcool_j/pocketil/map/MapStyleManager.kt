package io.github.jcool_j.pocketil.map

import android.content.Context
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.io.File

/** Owns the map style: sources, layers, colors, label fonts.
 * Applied on map ready and again after the PMTiles data file is installed. */
class MapStyleManager(private val context: Context) {

    fun apply(m: MapLibreMap) {
        // Noto Sans glyph ranges (incl. Hebrew) ship in app assets for offline labels.
        val pmtiles = File(context.filesDir, "israel_map.pmtiles")
        val sourceUrl = if (pmtiles.exists())
            "pmtiles://file://${pmtiles.absolutePath}" else "pmtiles://file:///nonexistent"
        val styleJson = """
        {
          "version": 8,
          "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
          "sources": {
            "israel": {
              "type": "vector",
              "url": "$sourceUrl",
              "attribution": "© OpenMapTiles © OpenStreetMap contributors"
            }
          },
          "layers": [
            { "id": "bg", "type": "background",
              "paint": { "background-color": "#f2efe9" } },
            { "id": "landcover", "type": "fill", "source": "israel", "source-layer": "landcover",
              "filter": ["in", ["get", "class"], ["literal", ["grass", "wood", "scrub", "wetland"]]],
              "paint": { "fill-color": "#cdebb0", "fill-opacity": 0.6 } },
            { "id": "park", "type": "fill", "source": "israel", "source-layer": "park",
              "paint": { "fill-color": "#c8facc", "fill-opacity": 0.6 } },
            { "id": "water", "type": "fill", "source": "israel", "source-layer": "water",
              "paint": { "fill-color": "#aad3df" } },
            { "id": "waterway", "type": "line", "source": "israel", "source-layer": "waterway",
              "paint": { "line-color": "#aad3df",
                "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.5, 15, 3] } },
            { "id": "roads-minor", "type": "line", "source": "israel", "source-layer": "transportation",
              "minzoom": 13,
              "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": { "line-color": "#ffffff",
                "line-width": ["interpolate", ["linear"], ["zoom"], 13, 1, 17, 5] } },
            { "id": "roads-major", "type": "line", "source": "israel", "source-layer": "transportation",
              "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": {
                "line-color": ["match", ["get", "class"],
                  ["motorway", "trunk"], "#fc8", "#fdd8a8"],
                "line-width": ["interpolate", ["linear"], ["zoom"], 6, 0.7, 17, 9] } },
            { "id": "building", "type": "fill", "source": "israel", "source-layer": "building",
              "minzoom": 14,
              "paint": { "fill-color": "#d9d0c9", "fill-outline-color": "#c4bcb4" } },
            { "id": "place-label", "type": "symbol", "source": "israel", "source-layer": "place",
              "layout": {
                "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
                "text-font": ["NotoSans-Bold"],
                "text-size": ["match", ["get", "class"],
                  ["city"], 16, ["town"], 14, 11],
                "text-anchor": "center" },
              "paint": { "text-color": "#333333",
                "text-halo-color": "#ffffff", "text-halo-width": 1.2 } },
            { "id": "poi-label", "type": "symbol", "source": "israel", "source-layer": "poi",
              "minzoom": 15,
              "layout": {
                "text-field": ["coalesce", ["get", "name:he"], ["get", "name"]],
                "text-font": ["NotoSans-Regular"],
                "text-size": 11,
                "text-anchor": "top",
                "text-offset": [0, 0.4] },
              "paint": { "text-color": "#555555",
                "text-halo-color": "#ffffff", "text-halo-width": 1 } }
          ]
        }
        """.trimIndent()
        m.setStyle(Style.Builder().fromJson(styleJson))
    }
}
