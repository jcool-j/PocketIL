#!/usr/bin/env python3
"""Private shared-layout scale experiment. Keeps trips once, with date membership separately."""
import argparse
from contextlib import closing
from datetime import date
from itertools import groupby
from pathlib import Path
import sqlite3
import struct
import tempfile


def write_varint(out, n):
    if n < 0:
        raise ValueError('negative timeline delta')
    while n >= 128:
        out.append((n & 127) | 128)
        n >>= 7
    out.append(n)


def build(src, target):
    target=Path(target)
    if target.exists():
        raise FileExistsError(target)
    with closing(sqlite3.connect(Path(src).resolve().as_uri()+'?mode=ro',uri=True)) as inp:
        if inp.execute('SELECT publication_eligible FROM source').fetchall() != [(0,)]:
            raise ValueError('only private staging input supported')
        shapes={v:i for i,(v,) in enumerate(inp.execute('SELECT DISTINCT id FROM shapes ORDER BY id'))}
        stops={v:i for i,(v,) in enumerate(inp.execute('SELECT id FROM stops ORDER BY id'))}
        with tempfile.TemporaryDirectory(dir=target.parent,prefix='.compact-transit-') as tmp:
            part=Path(tmp)/'private.sqlite'
            with closing(sqlite3.connect(part)) as db:
                db.executescript('''CREATE TABLE status(publication_eligible INTEGER CHECK(publication_eligible=0), version INTEGER);
                    INSERT INTO status VALUES(0,3);
                    CREATE TABLE coverage(first TEXT,last TEXT);
                    CREATE TABLE regular_dates(day TEXT PRIMARY KEY, weekday INTEGER);
                    CREATE TABLE date_service(day TEXT,service TEXT,PRIMARY KEY(day,service)) WITHOUT ROWID;
                    CREATE TABLE patterns(id INTEGER PRIMARY KEY, count INTEGER, stops BLOB, flags BLOB);
                    CREATE TABLE trips(id INTEGER PRIMARY KEY, source_id TEXT, service TEXT, route TEXT, shape INTEGER, pattern INTEGER, first_departure INTEGER, last_arrival INTEGER, times BLOB);
                    CREATE TABLE stops(id INTEGER PRIMARY KEY, global_id TEXT, lat REAL, lon REAL, label TEXT, zone TEXT);
                    CREATE TABLE routes(id TEXT PRIMARY KEY, agency TEXT, label TEXT);
                    CREATE TABLE fares(id TEXT PRIMARY KEY, agency TEXT, minor INTEGER, currency TEXT);

                ''')
                summary=inp.execute('SELECT min(day),max(day) FROM service_days').fetchone()
                if None in summary or (date.fromisoformat(summary[1])-date.fromisoformat(summary[0])).days >= 100:
                    raise ValueError('unsupported coverage')
                db.execute('INSERT INTO coverage VALUES(?,?)',summary)
                db.executemany('INSERT INTO regular_dates VALUES(?,?)', ((d,date.fromisoformat(d).isoweekday()) for (d,) in inp.execute('SELECT day FROM regular_dates ORDER BY day')))
                db.executemany('INSERT INTO date_service VALUES(?,?)',inp.execute('SELECT day,service FROM service_days ORDER BY day,service'))
                db.executemany('INSERT INTO stops VALUES(?,?,?,?,?,?)',((stops[i],i,a,o,n,z) for i,a,o,n,z in inp.execute('SELECT id,lat,lon,name,zone FROM stops ORDER BY id')))
                db.executemany('INSERT INTO routes VALUES(?,?,?)',inp.execute('SELECT id,agency,label FROM routes'))
                db.executemany('INSERT INTO fares VALUES(?,?,?,?)',inp.execute('SELECT id,agency,minor,currency FROM fares'))
                patterns={}
                query='''SELECT t.id,t.service,t.route,t.direction,t.shape,s.stop,s.arrival,s.departure,s.pickup,s.dropoff
                    FROM stop_times s JOIN trips t on t.id=s.trip LEFT JOIN quarantine q on q.trip=t.id
                    WHERE q.trip IS NULL ORDER BY s.trip,s.seq'''
                total=trip_count=0
                for (tid,svc,route,direction,shape), group in groupby(inp.execute(query),lambda r:r[:5]):
                    ids=[]; flags=bytearray(); times=bytearray(); prior=0; first=last=None
                    for row in group:
                        if first is None: first=row[7]
                        last=row[6]
                        ids.append(stops[row[5]])
                        flags.append((1 if row[8]==0 else 0)|(2 if row[9]==0 else 0))
                        write_varint(times,row[6]-prior);write_varint(times,row[7]-row[6]);prior=row[7]
                    if len(ids)<2: continue
                    total+=len(ids)
                    if len(ids)>1024:raise ValueError('trip too long')
                    key=(route,direction,tuple(ids),bytes(flags))
                    pid=patterns.get(key)
                    if pid is None:
                        pid=len(patterns);patterns[key]=pid
                        db.execute('INSERT INTO patterns VALUES(?,?,?,?)',(pid,len(ids),struct.pack(f'>{len(ids)}I',*ids),flags))
                    db.execute('INSERT INTO trips VALUES(?,?,?,?,?,?,?,?,?)',(trip_count,tid,svc,route,shapes[shape] if shape else None,pid,first,last,times));trip_count+=1
                db.executescript('CREATE INDEX trip_by_service ON trips(service);')
                db.commit()
                if db.execute('PRAGMA integrity_check').fetchone()!=('ok',):raise ValueError('bad compact DB')
            import os
            os.link(part,target)
    return {'first':summary[0],'last':summary[1],'trips':trip_count,'stop_times':total,'patterns':len(patterns),'bytes':target.stat().st_size,'publication_eligible':False}


if __name__=='__main__':
    import json,resource,time
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--private-local-test',action='store_true',required=True);p.add_argument('source');p.add_argument('output')
    a=p.parse_args();t=time.monotonic();s=build(a.source,a.output)
    print(json.dumps({**s,'seconds':round(time.monotonic()-t,3),'peak_kib':resource.getrusage(resource.RUSAGE_SELF).ru_maxrss},sort_keys=True))
