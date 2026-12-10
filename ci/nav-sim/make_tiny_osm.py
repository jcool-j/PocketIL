#!/usr/bin/env python3
"""Write a synthetic 6x6 street grid for GraphHopper QA.

Usage: make_tiny_osm.py OUT.osm [LAT0 LON0]
"""
import sys
from pathlib import Path

N, DELTA = 6, 0.0014
NAV_ORIGIN = (31.4814, 34.9105)


def nodes(lat0, lon0):
    return [(round(lat0 + i * DELTA, 6), round(lon0 + j * DELTA * 1.18, 6))
            for i in range(N) for j in range(N)]


def ways():
    for i in range(N):
        yield f'Street {i + 1}', 'primary' if i == 0 else 'residential', [i * N + j for j in range(N)]
    for j in range(N):
        yield f'Avenue {j + 1}', 'residential', [i * N + j for i in range(N)]


def osm(lat0, lon0):
    rows = ['<?xml version="1.0" encoding="UTF-8"?>', '<osm version="0.6" generator="synthetic">']
    for node, (lat, lon) in enumerate(nodes(lat0, lon0), 1):
        rows.append(f'<node id="{node}" lat="{lat:.6f}" lon="{lon:.6f}" '
                    'version="1" timestamp="2026-01-01T00:00:00Z"/>')
    for way, (name, kind, points) in enumerate(ways(), 1000):
        refs = ''.join(f'<nd ref="{node + 1}"/>' for node in points)
        rows.append(f'<way id="{way}" version="1" timestamp="2026-01-01T00:00:00Z">{refs}'
                    f'<tag k="highway" v="{kind}"/><tag k="name" v="{name}"/></way>')
    return '\n'.join(rows + ['</osm>']) + '\n'


if __name__ == '__main__':
    lat = float(sys.argv[2]) if len(sys.argv) > 2 else 32.0800
    lon = float(sys.argv[3]) if len(sys.argv) > 3 else 34.7800
    Path(sys.argv[1]).write_text(osm(lat, lon))
