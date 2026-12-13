#!/usr/bin/env python3
"""Convert one verified local staging date to the normalized PITD contract."""
import argparse
from contextlib import closing
from datetime import date
import json
from pathlib import Path
import sqlite3

from compile_day import compile_day


def emit(db_path, iso_day, output):
    day = date.fromisoformat(iso_day).isoformat()
    with closing(sqlite3.connect(Path(db_path).resolve().as_uri() + '?mode=ro', uri=True)) as db:
        if db.execute('SELECT publication_eligible FROM source').fetchall() != [(0,)]:
            raise ValueError('expected a private-only staging DB')
        span = db.execute('SELECT min(day),max(day) FROM service_days').fetchone()
        if None in span or not span[0] <= day <= span[1]:
            raise ValueError('service day outside observed coverage')
        dense = lambda table: {value: idx for idx, (value,) in enumerate(db.execute(f'SELECT id FROM {table} ORDER BY id'))}
        stops = dense('stops')
        trips = dense('trips')
        shapes = {value: idx for idx, (value,) in enumerate(db.execute('SELECT DISTINCT id FROM shapes ORDER BY id'))}
        patterns = {}
        query = '''SELECT t.id,t.route,t.direction,t.shape,s.stop,s.arrival,s.departure,s.pickup,s.dropoff
          FROM service_days d JOIN trips t ON t.service=d.service JOIN stop_times s ON s.trip=t.id
          LEFT JOIN quarantine q ON t.id=q.trip WHERE d.day=? AND q.trip IS NULL ORDER BY t.id,s.seq'''
        import itertools
        total = 0
        for (tid, route, direction, shape), group in itertools.groupby(db.execute(query,(day,)), lambda r:r[:4]):
            stop_pattern, times = [], []
            for row in group:
                stop_pattern.append(stops[row[4]])
                times.append((row[5],row[6],(1 if row[7] == 0 else 0) | (2 if row[8] == 0 else 0)))
                if len(times)>1024:
                    raise ValueError('trip exceeds stop budget')
            if len(times)<2:
                continue
            if shape and shape not in shapes:
                raise ValueError('trip references missing shape')
            total += len(times)
            if total > 2_000_000:
                raise ValueError('date exceeds raw timetable budget; compact runtime format required')
            key = (route,direction,tuple(stop_pattern),tuple(row[2] for row in times))
            patterns.setdefault(key,{'stops':stop_pattern,'trips':[]})['trips'].append(
              {'id':trips[tid],'shape':shapes.get(shape,-1),'times':times})
        result = compile_day({'date':day,'stop_count':len(stops),'max_service_seconds':259_199,
                              'patterns':list(patterns.values())},output)
        return {**result,'publication_eligible':False,'trips':sum(len(p['trips']) for p in patterns.values()),
                'stop_count':len(stops),'max_service_seconds':259_199}


if __name__ == '__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('db',type=Path);p.add_argument('date');p.add_argument('output',type=Path)
    a=p.parse_args()
    print(json.dumps(emit(a.db,a.date,a.output),sort_keys=True))
