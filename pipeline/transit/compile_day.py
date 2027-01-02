#!/usr/bin/env python3
"""Private interchange compiler for normalized, synthetic timetables only.

Does not fetch or parse GTFS or publish a package. Inputs already have exact
service-date membership, dense stops, chronological times and per-trip flags.
"""
import argparse
from datetime import date
import hashlib
import json
from pathlib import Path
import struct
import tempfile

MAGIC = 0x50495444
MAX_DAY_BYTES = 24 * 1024 * 1024


def integer(value, lo, hi):
    if type(value) is not int or not lo <= value <= hi:
        raise ValueError(f'invalid integer: {value!r}')
    return value


def compile_day(doc, target):
    day = date.fromisoformat(doc['date'])
    day_code = (day - date(1970, 1, 1)).days
    max_sec = integer(doc['max_service_seconds'], 0, 259_199)
    stop_count = integer(doc['stop_count'], 1, 100_000)
    patterns = doc['patterns']
    integer(len(patterns), 0, 35_000)
    payload_size = 16
    ids = set()
    target = Path(target)
    if target.name != f'day-{day_code}.bin':
        raise ValueError('wrong service-day filename')
    temp_path = None
    try:
        with tempfile.NamedTemporaryFile('wb', dir=target.parent, prefix='.pocketil-day-', delete=False) as sink:
            temp_path = Path(sink.name)
            sink.write(struct.pack('>4i', MAGIC, 1, day_code, len(patterns)))
            for pattern in patterns:
                stops, trips = pattern['stops'], pattern['trips']
                width, size = integer(len(stops), 2, 1024), integer(len(trips), 1, 50_000)
                payload_size += 8 + width * 4 + size * (8 + width * 9)
                if payload_size > MAX_DAY_BYTES:
                    raise ValueError('day payload exceeds size cap')
                sink.write(struct.pack('>2i', width, size))
                sink.write(struct.pack(f'>{width}i', *(integer(s, 0, stop_count - 1) for s in stops)))
                for trip in trips:
                    ident = integer(trip['id'], 0, 2**31 - 1)
                    shape = integer(trip['shape'], -1, 2**31 - 1)
                    if ident in ids:
                        raise ValueError('duplicate trip')
                    ids.add(ident)
                    times = trip['times']
                    if len(times) != width:
                        raise ValueError('mismatched trip width')
                    sink.write(struct.pack('>2i', ident, shape))
                    previous = 0
                    for a, d, f in times:
                        lower = integer(a, previous, max_sec)
                        previous = integer(d, lower, max_sec)
                        sink.write(struct.pack('>2iB', a, d, integer(f, 0, 3)))
        if temp_path.stat().st_size != payload_size:
            raise ValueError('counted payload and actual length do not match')
        digest = hashlib.sha256()
        with temp_path.open('rb') as contents:
            for block in iter(lambda: contents.read(65536), b''):
                digest.update(block)
        temp_path.replace(target)
        return {'date': day.isoformat(), 'bytes': payload_size, 'sha256': digest.hexdigest()}
    finally:
        if temp_path is not None:
            temp_path.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('synthetic_json', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    with args.synthetic_json.open(encoding='utf-8') as source:
        doc = json.load(source)
    if doc.get('fixture') != 'synthetic':
        parser.error('only synthetic fixtures are supported')
    print(json.dumps(compile_day(doc, args.output), sort_keys=True))


if __name__ == '__main__':
    main()
