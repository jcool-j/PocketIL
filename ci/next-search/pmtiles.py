#!/usr/bin/env python3
"""Generate two synthetic, deterministic MVT scenes in one PMTiles v3 file."""
import gzip
import json
import math
import struct
import sys
from pathlib import Path

EXTENT = 4096
SCENES = (("overview", 7, 76, 52), ("street", 13, 4890, 3340))


def varint(value):
    out = bytearray()
    while value >= 128:
        out.append((value & 127) | 128)
        value >>= 7
    out.append(value)
    return bytes(out)


def packed(values):
    return b"".join(map(varint, values))


def integer(field, value):
    return packed((field << 3, value))


def blob(field, value):
    if isinstance(value, str):
        value = value.encode("utf-8")
    return packed((field << 3 | 2, len(value))) + value


def hilbert_id(z, x, y):
    """PMTiles TileID is the tile index along the cumulative Hilbert curve."""
    base = ((1 << (2 * z)) - 1) // 3
    n = 1 << z
    distance = 0
    bit = n // 2
    while bit:
        rx, ry = int(bool(x & bit)), int(bool(y & bit))
        distance += bit * bit * ((3 * rx) ^ ry)
        if not ry:
            if rx:
                x, y = n - 1 - x, n - 1 - y
            x, y = y, x
        bit //= 2
    return base + distance


def rect(left, top, right, bottom):
    # Exterior rings in MVT's y-down coordinates are clockwise.
    return [(left, top), (right, top), (right, bottom), (left, bottom)]


def geometry(kind, points):
    x = y = 0
    commands = []
    for i, (nx, ny) in enumerate(points):
        if i == 0:
            commands.append(9)  # MoveTo, 1 pair
        elif i == 1:
            commands.append(2 | ((len(points) - 1) << 3))  # LineTo
        for delta in (nx - x, ny - y):
            commands.append((delta << 1) ^ (delta >> 31))
        x, y = nx, ny
    if kind == 3:
        commands.append(15)  # ClosePath
    return packed(commands)


def layer(name, features):
    keys, values, records = [], [], []
    for kind, points, props in features:
        tags = []
        for key, value in props.items():
            if key not in keys:
                keys.append(key)
            if value not in values:
                values.append(value)
            tags += [keys.index(key), values.index(value)]
        records.append(integer(3, kind) + blob(2, packed(tags)) + blob(4, geometry(kind, points)))
    entries = blob(1, name) + integer(15, 2) + integer(5, EXTENT)
    entries += b"".join(blob(2, record) for record in records)
    entries += b"".join(blob(3, key) for key in keys)
    entries += b"".join(blob(4, blob(1, value)) for value in values)
    return blob(3, entries)


def tile(scene, dx, dy):
    layers = {
        "landuse": [(3, rect(64, 64, 4032, 4032), {"class": "residential"})],
        "transportation": [(2, [(0, 2950), (2048, 2950), (4096, 2950)], {"class": "primary"})],
    }
    if (dx, dy) == (0, 0):
        shore = [(820, 1450), (1700, 1420), (1930, 1990), (1750, 2430), (960, 2320)]
        if scene == "street":
            shore = [(EXTENT - x, y) for x, y in reversed(shore)]
        layers["water"] = [(3, shore, {"pocketil_ci_scene": scene})]
        layers["park"] = [(3, rect(2650, 1220, 3860, 2540), {})]
        layers["place"] = [(1, [(2050, 2620)], {"class": "city", "name": "PocketIL QA",
                            "name:he": "מפת בדיקה"})]
    if scene == "street":
        for x in (650, 2100, 3600):
            layers["transportation"].append((2, [(x, 0), (x, 4096)], {"class": "minor"}))
        layers["building"] = [(3, rect(x, y, x + 105, y + 155), {})
                              for x in (730, 1200, 1700, 2200, 2900, 3700)
                              for y in (450, 750, 1050, 3230, 3530)]
    return b"".join(layer(name, features) for name, features in layers.items())


def nav_tile(dx, dy):
    # Keep the original QA archive and its fixed map screenshots unchanged.
    if (dx, dy) != (0, 0):
        return tile("street", dx, dy)
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "nav-sim"))
    from make_tiny_osm import NAV_ORIGIN, N, nodes, ways

    _, z, x, y = SCENES[1]
    n = 1 << z

    def project(lat, lon):
        px = (lon + 180) / 360 * n
        py = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
        return round((px - x) * EXTENT), round((py - y) * EXTENT)

    grid = [project(*point) for point in nodes(*NAV_ORIGIN)]
    west, south = grid[0]
    east, north = grid[-1]
    assert all(0 < a < EXTENT and 0 < b < EXTENT for a, b in grid)
    roads = [(2, [grid[i] for i in indices], {"class": "primary" if osm == "primary" else "minor", "name": name})
             for name, osm, indices in ways()]
    buildings = []
    parks = []
    for row in range(N - 1):
        for col in range(N - 1):
            left, bottom = grid[row * N + col]
            right, top = grid[(row + 1) * N + col + 1]
            box = (left + 26, top + 26, right - 26, bottom - 26)
            (parks if (row, col) in {(1, 2), (3, 3)} else buildings).append((3, rect(*box), {}))
    layers = {
        "landuse": [(3, rect(64, 64, 4032, 4032), {"class": "residential"})],
        "transportation": roads,
        "transportation_name": roads,
        "building": buildings,
        "park": parks,
        # Sentinel must remain on screen at the initial z13 camera, but off the grid.
        "water": [(3, rect(east + 100, north, east + 320, south), {"pocketil_ci_scene": "street"})],
    }
    assert east + 320 < EXTENT and west < east and north < south
    return b"".join(layer(name, features) for name, features in layers.items())


def archive(nav=False):
    def scene_tile(scene, dx, dy):
        return nav_tile(dx, dy) if nav and scene == "street" else tile(scene, dx, dy)

    tiles = sorted((hilbert_id(z, x + dx, y + dy), gzip.compress(scene_tile(scene, dx, dy), mtime=0))
                   for scene, z, x, y in SCENES for dx in (-1, 0, 1) for dy in (-1, 0, 1))
    deltas, lengths, previous = [], [], 0
    for tile_id, data in tiles:
        deltas.append(tile_id - previous)
        lengths.append(len(data))
        previous = tile_id
    # One root entry per tile; first offset is 0+1, subsequent 0 means contiguous.
    count = len(tiles)
    directory = packed([count, *deltas, *([1] * count), *lengths, 1, *([0] * (count - 1))])
    data = b"".join(content for _, content in tiles)
    metadata = json.dumps({"name": "PocketIL synthetic screenshot fixture", "format": "pbf",
                           "vector_layers": [{"id": name, "fields": {}} for name in (
                               "landuse", "transportation", "water", "park", "place", "building",
                               *( ["transportation_name"] if nav else [] ))]}).encode()
    directory = gzip.compress(directory, mtime=0)
    metadata = gzip.compress(metadata, mtime=0)
    root = 127
    meta = root + len(directory)
    payload = meta + len(metadata)
    header = b"PMTiles\x03" + struct.pack(
        "<11Q6B4iB2i",
        root, len(directory), meta, len(metadata), payload, 0, payload, len(data), count, count, count,
        1, 2, 2, 1, 7, 13, 31_0000000, 28_0000000, 41_0000000, 37_0000000,
        7, 35_0000000, 31_0000000,
    )
    assert len(header) == 127 and len(header + directory) < 16384
    return header + directory + metadata + data


if __name__ == "__main__":
    Path(sys.argv[1]).write_bytes(archive(nav="--nav" in sys.argv[2:]))
