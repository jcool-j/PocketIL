#!/usr/bin/env python3
"""Seal an already assembled local transit pack. This does not publish it."""
import argparse
from contextlib import closing
from datetime import date
from hashlib import sha256
from pathlib import Path
import os
import sqlite3
import tempfile

ROOT_FILES = {'timetable.sqlite', 'fares.pifr', 'geometry.bin'}
GRAPH_FILES = {'nodes', 'edges', 'properties', 'location_index', 'geometry',
               'edgekv_keys', 'edgekv_vals', 'nodes_ch_foot', 'shortcuts_foot'}
OPTIONAL_GRAPH_FILES = {'turn_costs'}
MANIFEST = 'generation.manifest'


def fingerprint(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError(f'not a regular pack file: {path.name}')
    size = path.stat().st_size
    if not 1 <= size <= 4 * 1024**3:
        raise ValueError('pack file outside size limit')
    md = sha256()
    total = 0
    with path.open('rb') as f:
        for block in iter(lambda: f.read(128 * 1024), b''):
            total += len(block)
            if total > size:
                raise ValueError('pack file changed during sealing')
            md.update(block)
    if total != size:
        raise ValueError('pack file changed during sealing')
    return size, md.hexdigest()


def seal(folder):
    folder = Path(folder)
    if folder.is_symlink() or {p.name for p in folder.iterdir()} != ROOT_FILES | {'foot'}:
        raise ValueError('missing or unexpected pack components')
    foot = folder / 'foot'
    if foot.is_symlink() or not foot.is_dir():
        raise ValueError('invalid pedestrian graph directory')
    graph = {p.name for p in foot.iterdir()}
    if not GRAPH_FILES <= graph <= GRAPH_FILES | OPTIONAL_GRAPH_FILES:
        raise ValueError('missing or unexpected pedestrian graph files')
    paths = ROOT_FILES | {f'foot/{name}' for name in graph}
    rows = {path: fingerprint(folder / path) for path in sorted(paths)}
    if sum(size for size, _ in rows.values()) > 8 * 1024**3:
        raise ValueError('pack is over size limit')
    uri = (folder / 'timetable.sqlite').resolve().as_uri() + '?mode=ro&immutable=1'
    with closing(sqlite3.connect(uri, uri=True)) as db:
        if db.execute('SELECT publication_eligible,version FROM status').fetchall() != [(0, 3)]:
            raise ValueError('only private v3 timetable inputs supported')
        [[first, last]] = db.execute('SELECT first,last FROM coverage').fetchall()
        if (date.fromisoformat(first).isoformat(), date.fromisoformat(last).isoformat()) != (first, last) or not 0 <= (date.fromisoformat(last)-date.fromisoformat(first)).days <= 99:
            raise ValueError('bad coverage')
        n, lo, hi = db.execute('SELECT count(*),min(id),max(id) FROM stops').fetchone()
        if not 2 <= n <= 1_000_000 or (lo, hi) != (0, n-1):
            raise ValueError('invalid stop IDs')
    lines = ['PocketIL-Transit-Pack 1', 'timetable-schema 3', f'coverage {first} {last}', f'stops {n}']
    lines += [f'file {path} {size} {digest}' for path, (size, digest) in rows.items()]
    data = ('\n'.join(lines) + '\n').encode('ascii')
    with tempfile.TemporaryDirectory(dir=folder.parent) as temp:
        path = Path(temp) / MANIFEST
        path.write_bytes(data)
        os.link(path, folder / MANIFEST)  # Never replace an existing manifest.
    return sha256(data).hexdigest()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--private-local-test', action='store_true', required=True)
    parser.add_argument('folder', type=Path)
    print(seal(parser.parse_args().folder))
