#!/usr/bin/env python3
"""Build a new v3 timetable with directed, foot-routed transfer links."""
import argparse
from contextlib import closing
from pathlib import Path
import os
import shutil
import sqlite3
import tempfile


def bind(timetable, links, output):
    output = Path(output)
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        path = Path(tmp) / 'timetable.sqlite'
        shutil.copyfile(timetable, path)
        with closing(sqlite3.connect(path)) as db, Path(links).open() as source:
            if db.execute('SELECT publication_eligible,version FROM status').fetchall() != [(0, 3)]:
                raise ValueError('unexpected timetable format')
            n, lo, hi = db.execute('SELECT count(*),min(id),max(id) FROM stops').fetchone()
            if (lo, hi) != (0, n-1):
                raise ValueError('non-dense stop keys')
            db.execute('CREATE TABLE transfers(src INTEGER,dst INTEGER,seconds INTEGER,PRIMARY KEY(src,dst)) WITHOUT ROWID')
            last = (-1, -1)
            count = 0
            def parse():
                nonlocal last, count
                for line in source:
                    src, dst, seconds = map(int, line.rstrip('\n').split('\t'))
                    if not (0 <= src < n and 0 <= dst < n and src != dst and 0 <= seconds <= 7200 and (src,dst) > last):
                        raise ValueError('invalid directed transfer link')
                    last = (src,dst)
                    count += 1
                    yield src,dst,seconds
            db.executemany('INSERT INTO transfers VALUES (?,?,?)', parse())
            db.commit()
            if db.execute('PRAGMA integrity_check').fetchone() != ('ok',):
                raise ValueError('invalid transfer timetable')
        os.link(path, output)
    return count


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--private-local-test',action='store_true',required=True)
    p.add_argument('timetable'); p.add_argument('links'); p.add_argument('output')
    a=p.parse_args()
    print(f'directed_links={bind(a.timetable,a.links,a.output)} publication_eligible=false')
