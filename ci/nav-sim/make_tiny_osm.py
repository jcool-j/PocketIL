#!/usr/bin/env python3
"""Writes a synthetic 6x6 street grid (OSM XML, ~700 m square near Tel Aviv).

GraphHopper reads .osm XML directly, so `BuildGraph tiny.osm out_dir` builds a
real routing graph in about 3 s (8 MB, CH prepared) with no download.
Usage: make_tiny_osm.py OUT.osm [LAT0 LON0]
"""
import sys

out = sys.argv[1]
lat0 = float(sys.argv[2]) if len(sys.argv) > 2 else 32.0800
lon0 = float(sys.argv[3]) if len(sys.argv) > 3 else 34.7800
n, d = 6, 0.0014
nid = lambda i, j: 1 + i * n + j
rows = ['<?xml version="1.0" encoding="UTF-8"?>', '<osm version="0.6" generator="synthetic">']
for i in range(n):
    for j in range(n):
        rows.append(f'<node id="{nid(i, j)}" lat="{lat0 + i * d:.6f}" lon="{lon0 + j * d * 1.18:.6f}" '
                    'version="1" timestamp="2026-01-01T00:00:00Z"/>')
way = 1000
for i in range(n):
    refs = ''.join(f'<nd ref="{nid(i, j)}"/>' for j in range(n))
    kind = 'primary' if i == 0 else 'residential'
    rows.append(f'<way id="{way}" version="1" timestamp="2026-01-01T00:00:00Z">{refs}'
                f'<tag k="highway" v="{kind}"/><tag k="name" v="Street {i + 1}"/></way>')
    way += 1
for j in range(n):
    refs = ''.join(f'<nd ref="{nid(i, j)}"/>' for i in range(n))
    rows.append(f'<way id="{way}" version="1" timestamp="2026-01-01T00:00:00Z">{refs}'
                f'<tag k="highway" v="residential"/><tag k="name" v="Avenue {j + 1}"/></way>')
    way += 1
rows.append('</osm>')
open(out, 'w').write('\n'.join(rows) + '\n')
