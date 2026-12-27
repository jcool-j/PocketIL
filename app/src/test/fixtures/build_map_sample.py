"""Regenerate the synthetic MapLibre fixture for emulator screenshots.

Optional developer dependencies: pmtiles==3.4.1 and mapbox-vector-tile==2.2.0.
The APK and CI do not need Python packages or access to a tile server.
"""
import gzip
import math
from pathlib import Path
from unittest.mock import patch

import mapbox_vector_tile
from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import write
from shapely.geometry import LineString, box

# The same origin and street spacing as tiny_grid.osm, extended beyond the
# routing graph to cover the map viewport. All geometry is fictional.
Z, X, Y = 12, 2443, 1662
EXTENT = 4096
layers = {}


def point(i, j):
    lon, lat = 34.78 + i * 0.001652, 32.08 + j * 0.0014
    x = (lon + 180) / 360 * 2**Z - X
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * 2**Z - Y
    assert 0 <= x <= 1 and 0 <= y <= 1
    return round(x * EXTENT), round((1 - y) * EXTENT)


def feature(layer, shape, **tags):
    layers.setdefault(layer, []).append({"geometry": shape, "properties": tags})


def road(start, end, kind, label):
    line = LineString([point(*start), point(*end)])
    feature("transportation", line, **{"class": kind})
    feature("transportation_name", line, **{"class": kind, "name:he": label})


def build():
    for n in range(-8, 13):
        road((-8, n), (12, n), "primary" if n == 0 else "minor", f"רחוב {n + 1}" if n >= 0 else f"דרך {abs(n)}")
        road((n, -8), (n, 12), "secondary" if n == 3 else "minor", f"שדרה {n + 1}" if n >= 0 else f"סמטה {abs(n)}")
        if n == 12:
            continue
        for j in range(-8, 12):
            block = box(*point(n + .03, j + .03), *point(n + .97, j + .97))
            if (n + 3 * j) % 11 == 6:
                feature("park", block)
            elif n == -3:
                feature("water", block)
            else:
                usage = "commercial" if j in (-1, 0) else "residential"
                feature("landuse", block, **{"class": usage})
                for dx, dy in ((.10, .10), (.49, .12), (.12, .56), (.55, .53)):
                    feature("building", box(*point(n + dx, j + dy), *point(n + dx + .31, j + dy + .30)))

    tile = mapbox_vector_tile.encode([{"name": name, "features": items} for name, items in layers.items()])
    assert len(mapbox_vector_tile.decode(tile)["transportation"]["features"]) == 42
    output = Path(__file__).parent.parent / "resources" / "district.pmtiles"
    # Pin gzip timestamps in the PMTiles directory, metadata and tile.
    with patch("time.time", return_value=0), write(output) as writer:
        writer.write_tile(zxy_to_tileid(Z, X, Y), gzip.compress(tile, mtime=0))
        writer.finalize({"tile_type": TileType.MVT, "tile_compression": Compression.GZIP},
                        {"vector_layers": [{"id": name, "fields": {}} for name in layers]})


if __name__ == "__main__":
    build()
