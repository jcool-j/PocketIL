#!/usr/bin/env python3
"""Preserve every shape point at GTFS microdegree precision, indexed by v3 shape ID."""
import argparse
from contextlib import closing
from itertools import groupby
from pathlib import Path
import sqlite3
import struct
import tempfile
import os

from compact_private import write_varint


def quantize(value):
    return round(value * 1_000_000)


def encode(source, output):
    output = Path(output)
    uri = Path(source).resolve().as_uri() + '?mode=ro&immutable=1'
    with closing(sqlite3.connect(uri, uri=True)) as db:
        if db.execute('SELECT kind,publication_eligible FROM source').fetchall() != [('legacy', 0)]:
            raise ValueError('only private legacy staging is allowed')
        expected, = db.execute('SELECT count(DISTINCT id) FROM shapes').fetchone()
        if not 1 <= expected <= 1_000_000:
            raise ValueError('unsupported shape count')
        points = count = 0
        with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
            part = Path(tmp) / 'geometry.bin'
            with part.open('x+b') as f:
                f.write(struct.pack('<4sII', b'PIGM', 1, expected))
                base = 12 + 8 * (expected + 1)
                f.seek(base)
                offsets = []
                query = db.execute('SELECT id,seq,lat,lon FROM shapes ORDER BY id,seq')
                for _, rows in groupby(query, key=lambda r: r[0]):
                    offsets.append(f.tell()-base)
                    shape = [(quantize(y),quantize(x)) for _,_,y,x in rows]
                    if not 1 <= len(shape) <= 100_000:
                        raise ValueError('unsupported shape length')
                    data = bytearray()
                    write_varint(data, len(shape))
                    last_y = last_x = 0
                    for y, x in shape:
                        for delta in (y-last_y, x-last_x):
                            write_varint(data, (delta << 1) ^ (delta >> 31))
                        last_y, last_x = y, x
                    f.write(data)
                    points += len(shape)
                    count += 1
                offsets.append(f.tell()-base)
                assert count == expected
                f.seek(12)
                for offset in offsets:
                    f.write(struct.pack('<Q', offset))
            os.link(part, output)
    return count, points


def verify(source, payload, timetable):
    """Compare every decoded point to staging, and confirm the exact ID join."""
    with closing(sqlite3.connect(Path(source).resolve().as_uri()+'?mode=ro&immutable=1',uri=True)) as src, \
         closing(sqlite3.connect(Path(timetable).resolve().as_uri()+'?mode=ro&immutable=1',uri=True)) as table, \
         Path(payload).open('rb') as data:
        magic, version, count = struct.unpack('<4sII', data.read(12))
        assert magic == b'PIGM' and version == 1 and 1 <= count <= 1_000_000
        offsets = [struct.unpack('<Q', data.read(8))[0] for _ in range(count+1)]
        assert offsets[0] == 0 and data.tell()+offsets[-1] == Path(payload).stat().st_size
        ids = {}
        total = 0
        for i, (shape_id, points) in enumerate(groupby(src.execute('SELECT id,seq,lat,lon FROM shapes ORDER BY id,seq'),key=lambda r:r[0])):
            ids[shape_id] = i
            block = data.read(offsets[i+1]-offsets[i]); cursor = 0
            def varint():
                nonlocal cursor
                value = 0
                for shift in range(0,35,7):
                    byte = block[cursor]; cursor += 1
                    value |= (byte&127)<<shift
                    if byte < 128: return value
                raise ValueError('invalid geometry delta')
            n = varint(); seen = 0; y = x = 0
            for _,_,lat,lon in points:
                v=varint(); y += (v>>1)^-(v&1)
                v=varint(); x += (v>>1)^-(v&1)
                assert (y,x)==(quantize(lat),quantize(lon))
                seen += 1
            assert seen == n and cursor == len(block)
            total += n
        assert len(ids) == count
        missing = checked = 0
        groups = src.execute('SELECT t.id,t.shape FROM trips t JOIN stop_times s ON s.trip=t.id LEFT JOIN quarantine q ON q.trip=t.id WHERE q.trip IS NULL GROUP BY t.id HAVING count(*)>=2 ORDER BY t.id')
        for (source_id, shape_id), (actual_id, actual_index) in zip(groups,table.execute('SELECT source_id,shape FROM trips ORDER BY source_id'),strict=True):
            assert source_id == actual_id and ids.get(shape_id) == actual_index
            checked += 1
            missing += actual_index is None
        return dict(shapes=count, points=total, checked_trip_shape_links=checked, trips_without_shape=missing)


if __name__ == '__main__':
    import json,time
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--private-local-test',required=True,action='store_true')
    p.add_argument('staging'); p.add_argument('geometry'); p.add_argument('--verify-against')
    a=p.parse_args(); t=time.monotonic()
    if a.verify_against: result=verify(a.staging,a.geometry,a.verify_against)
    else:
        count,points=encode(a.staging,a.geometry)
        result=dict(shapes=count,points=points)
    print(json.dumps({**result,'bytes':Path(a.geometry).stat().st_size,'seconds':round(time.monotonic()-t,3),'publication_eligible':False}))
