"""Rebuild roads.pmtiles with pmtiles 3.4.1, mapbox-vector-tile 2.2.0.

One fictional test tile at each scale. Repeat the same road layout in screen
space so zoom-dependent line widths can be compared without changing context.
RoadHierarchyTest uses the centers of these tiles as its camera targets.
"""
import gzip
from pathlib import Path
from unittest.mock import patch

import mapbox_vector_tile
from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import write
from shapely.geometry import LineString, box

TEST_TILES = [(9, 304, 208, 9.5), (12, 2437, 1665, 12.5), (14, 9760, 6671, 15.5)]
CLASSES = ["motorway", "trunk", "primary", "secondary", "tertiary"]


def sample(z, camera_zoom):
    features = {"landuse": [], "park": [], "water": [], "building": [], "transportation": []}
    unit = 4096 / (512 * 2 ** (camera_zoom - z))

    def point(x, y):
        return round(2048 + x * unit), round(2048 - y * unit)

    def add(layer, shape, kind=None):
        features[layer].append({"geometry": shape, "properties": {"class": kind} if kind else {}})

    def strip(layer, left, right, kind=None):
        add(layer, box(*point(left, 340), *point(right, -340)), kind)

    strip("landuse", -300, 300, "residential")
    strip("water", -139, -106)
    strip("landuse", -89, -35, "commercial")
    strip("park", 100, 186)
    for x in [-158, -93, -33, 11, 72, 97, 159]:
        add("transportation", LineString([point(x, -320), point(x, 320)]), "minor")
    for i, kind in enumerate(CLASSES):
        y = -104 + 56 * i
        path = [(-245, y - 20), (-82, y - 20), (-38, y), (86, y), (124, y - 14), (245, y - 14)]
        add("transportation", LineString([point(*p) for p in path]), kind)
        for x in [-78, -57, -24, -4, 22, 48]:
            top = y + (1 if x < -35 else 14)
            add("building", box(*point(x, top + 18), *point(x + 11, top)))
    tile = mapbox_vector_tile.encode([{"name": name, "features": items} for name, items in features.items()])
    decoded = mapbox_vector_tile.decode(tile)["transportation"]["features"]
    assert {row["properties"]["class"] for row in decoded} == {*CLASSES, "minor"}
    return gzip.compress(tile, mtime=0), list(features)


def build():
    output = Path(__file__).parent.parent / "resources" / "roads.pmtiles"
    with patch("time.time", return_value=0), write(output) as writer:
        for z, x, y, camera_zoom in TEST_TILES:
            tile, layers = sample(z, camera_zoom)
            writer.write_tile(zxy_to_tileid(z, x, y), tile)
        writer.finalize({"tile_type": TileType.MVT, "tile_compression": Compression.GZIP},
                        {"vector_layers": [{"id": name, "fields": {}} for name in layers]})


if __name__ == "__main__":
    build()
