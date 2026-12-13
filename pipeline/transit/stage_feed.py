#!/usr/bin/env python3
"""Private staging of local, explicitly classified GTFS input. Never downloads or publishes."""
import argparse
from contextlib import closing
import csv
from datetime import datetime, timedelta
import hashlib
import io
from pathlib import Path
import re
import sqlite3
import tempfile
import zipfile


FILES = {'agency', 'calendar', 'calendar_dates', 'stops', 'routes', 'trips', 'stop_times',
         'shapes', 'fare_rules', 'fare_attributes'}
SCHEMA = '''
CREATE TABLE source(kind TEXT NOT NULL, sha256 TEXT NOT NULL, publication_eligible INTEGER CHECK(publication_eligible=0));
CREATE TABLE stops(id TEXT PRIMARY KEY, name TEXT, lat REAL, lon REAL, zone TEXT, parent TEXT, platform TEXT);
CREATE TABLE routes(id TEXT PRIMARY KEY, agency TEXT, label TEXT, name TEXT, vehicle TEXT);
CREATE TABLE trips(id TEXT PRIMARY KEY, route TEXT REFERENCES routes(id), service TEXT, shape TEXT, wheelchair TEXT, direction TEXT);
CREATE TABLE regular_dates(day TEXT PRIMARY KEY);
CREATE TABLE service_days(service TEXT, day TEXT, PRIMARY KEY(service,day));
CREATE TABLE stop_times(trip TEXT REFERENCES trips(id), seq INTEGER, stop TEXT REFERENCES stops(id), arrival INTEGER,
    departure INTEGER, pickup INTEGER, dropoff INTEGER, PRIMARY KEY(trip,seq));
CREATE TABLE quarantine(trip TEXT PRIMARY KEY, reason TEXT);
CREATE TABLE shapes(id TEXT, seq INTEGER, lat REAL, lon REAL, PRIMARY KEY(id,seq));
CREATE TABLE fares(id TEXT PRIMARY KEY, agency TEXT, minor INTEGER, currency TEXT, raw_fields TEXT);
CREATE TABLE fare_rules(fare TEXT, route TEXT, origin TEXT, destination TEXT, contains_zone TEXT);
CREATE INDEX service_day ON service_days(day,service);
CREATE INDEX trips_service ON trips(service);
CREATE INDEX fare_direction ON fare_rules(route, origin, destination);
'''


def rows(archive, idx, name, required=()):
    if name not in idx:
        if required:
            raise ValueError(f'missing {name}.txt')
        return
    with archive.open(idx[name]) as data, io.TextIOWrapper(data, encoding='utf-8-sig', newline='') as text:
        reader = csv.DictReader(text, strict=True)
        fields = reader.fieldnames
        if not fields or len(set(fields)) != len(fields) or not set(required) <= set(fields):
            raise ValueError(f'invalid header {name}')
        for row in reader:
            if None in row or None in row.values():
                raise ValueError(f'bad column count {name}:{reader.line_num}')
            yield row


def date(text):
    if not re.fullmatch(r'[0-9]{8}', text):
        raise ValueError('invalid service date')
    return datetime.strptime(text, '%Y%m%d').date()


def timestamp(s):
    if not re.fullmatch(r'[0-9]{1,2}:[0-5][0-9]:[0-5][0-9]', s):
        raise ValueError('invalid or non-exact trip time')
    h, m, sec = map(int, s.split(':'))
    n = h * 3600 + m * 60 + sec
    if n >= 259_200:
        raise ValueError('time exceeds three-day compiler bound')
    return n


def station(r):
    a, o = float(r['stop_lat']), float(r['stop_lon'])
    if not (-90 <= a <= 90 and -180 <= o <= 180):
        raise ValueError('invalid stop coordinate')
    return r['stop_id'], r['stop_name'], a, o, r.get('zone_id'), r.get('parent_station'), r.get('platform_code')


def stage(archive_path, target, kind):
    if kind not in {'legacy', 'replacement'}:
        raise ValueError('explicit schema classification required')
    archive_path, target = Path(archive_path), Path(target)
    if target.exists():
        raise FileExistsError(target)
    source_digest = hashlib.sha256()
    with archive_path.open('rb') as reader:
        for block in iter(lambda: reader.read(1024 * 1024), b''):
            source_digest.update(block)
    with tempfile.TemporaryDirectory(dir=target.parent, prefix='.transit-stage-') as d:
        temp = Path(d) / 'stage.sqlite'
        with zipfile.ZipFile(archive_path) as z, closing(sqlite3.connect(temp)) as db:
            idx = {}
            for entry in z.infolist():
                stem = entry.filename.removesuffix('.txt')
                if stem not in FILES or not entry.filename.endswith('.txt'):
                    continue  # Never extract paths; read exact allowlisted names.
                if stem in idx or entry.file_size > 3_000_000_000:
                    raise ValueError('duplicate or oversized source entry')
                idx[stem] = entry
            if sum(i.file_size for i in idx.values()) > 4_000_000_000:
                raise ValueError('source exceeds uncompressed import bound')
            fetch = lambda name, *required: rows(z, idx, name, required)
            db.execute('PRAGMA foreign_keys=ON')
            db.executescript(SCHEMA)
            db.execute('INSERT INTO source VALUES(?,?,0)', (kind, source_digest.hexdigest()))
            db.executemany('INSERT INTO stops VALUES(?,?,?,?,?,?,?)', map(station,
                fetch('stops','stop_id','stop_name','stop_lat','stop_lon')))
            agencies = {r['agency_id'] for r in fetch('agency','agency_id','agency_name')}
            for r in fetch('routes','route_id','agency_id','route_type'):
                if r['agency_id'] not in agencies:
                    raise ValueError('unknown route agency')
                db.execute('INSERT INTO routes VALUES(?,?,?,?,?)',(r['route_id'],r['agency_id'],r.get('route_short_name'),r.get('route_long_name'),r['route_type']))
            db.executemany('INSERT INTO trips VALUES(?,?,?,?,?,?)',
                ((r['trip_id'],r['route_id'],r['service_id'],r.get('shape_id'),r.get('wheelchair_accessible'),r.get('direction_id'))
                 for r in fetch('trips','trip_id','route_id','service_id')))
            if 'calendar' not in idx and 'calendar_dates' not in idx:
                raise ValueError('missing service calendar')
            db.execute('CREATE TEMP TABLE known_services(service TEXT PRIMARY KEY)')
            names = ('monday','tuesday','wednesday','thursday','friday','saturday','sunday')
            if 'calendar' in idx:
                for r in fetch('calendar','service_id','start_date','end_date',*names):
                    db.execute('INSERT INTO known_services VALUES(?)',(r['service_id'],))
                    start,end = date(r['start_date']),date(r['end_date'])
                    if not 0 <= (end-start).days < 100 or any(r[k] not in {'0','1'} for k in names):
                        raise ValueError('invalid or over-limit calendar')
                    for n in range((end-start).days + 1):
                        value = start + timedelta(days=n)
                        if r[names[value.weekday()]] == '1':
                            db.execute('INSERT INTO service_days VALUES(?,?)',(r['service_id'],value.isoformat()))
            db.execute('INSERT INTO regular_dates SELECT DISTINCT day FROM service_days')
            if 'calendar_dates' in idx:
                db.execute('CREATE TEMP TABLE exceptions(service TEXT, day TEXT, PRIMARY KEY(service,day))')
                for r in fetch('calendar_dates','service_id','date','exception_type'):
                    key = r['service_id'],date(r['date']).isoformat()
                    db.execute('INSERT OR IGNORE INTO known_services VALUES(?)',(key[0],))
                    db.execute('INSERT INTO exceptions VALUES(?,?)',key)
                    db.execute('DELETE FROM regular_dates WHERE day=?',(key[1],))
                    if r['exception_type'] == '1':
                        db.execute('INSERT OR IGNORE INTO service_days VALUES(?,?)', key)
                    elif r['exception_type'] == '2':
                        db.execute('DELETE FROM service_days WHERE service=? AND day=?', key)
                    else:
                        raise ValueError('unknown calendar exception')
            if db.execute('SELECT 1 FROM trips t LEFT JOIN known_services k ON t.service=k.service WHERE k.service IS NULL LIMIT 1').fetchone():
                raise ValueError('trip references unknown service')
            read_stop_times(fetch('stop_times','trip_id','stop_sequence','stop_id','arrival_time','departure_time'),db)
            read_shapes(z, idx, db)
            read_fares(z, idx, db, kind)
            db.commit()
            if db.execute('PRAGMA integrity_check').fetchone() != ('ok',):
                raise ValueError('failed staging database integrity check')
        # Atomic no-overwrite publication to local staging filename.
        import os
        os.link(temp, target)


def read_stop_times(rows, db):
    # Streaming in trip groups avoids random SQLite reads for every stop.
    # Interleaved groups fail closed: the private importer has not validated
    # arbitrary source order and never silently sorts an anomalous trip.
    from itertools import groupby
    known = {x for (x,) in db.execute('SELECT id FROM trips')}
    stops = {x for (x,) in db.execute('SELECT id FROM stops')}
    seen, batch = set(), []
    for trip, group in groupby(rows, lambda r:r['trip_id']):
        if trip in seen or trip not in known:
            raise ValueError('interleaved or unknown stop-time trip')
        seen.add(trip)
        prior_seq, prior_dep, reason = -1, -1, None
        for r in group:
            seq = int(r['stop_sequence'])
            stop = r['stop_id']
            pickup, dropoff = int(r.get('pickup_type') or 0), int(r.get('drop_off_type') or 0)
            if stop not in stops or seq < 0 or pickup not in range(4) or dropoff not in range(4):
                raise ValueError('invalid stop, sequence or boarding/alighting flag')
            a, dep = timestamp(r['arrival_time']),timestamp(r['departure_time'])
            if seq <= prior_seq:
                reason = 'source order contradicts stop_sequence'
            if not reason and (a > dep or a < prior_dep):
                reason = 'nonmonotonic times'
            prior_seq, prior_dep = seq, dep
            batch.append((trip,seq,stop,a,dep,pickup,dropoff))
            if len(batch) >= 8192:
                db.executemany('INSERT OR IGNORE INTO stop_times VALUES(?,?,?,?,?,?,?)',batch)
                batch.clear()
        if reason:
            db.execute('INSERT INTO quarantine VALUES(?,?)',(trip,reason))
    db.executemany('INSERT OR IGNORE INTO stop_times VALUES(?,?,?,?,?,?,?)',batch)


def read_shapes(z, idx, db):
    if 'shapes' not in idx:
        return
    for r in rows(z,idx,'shapes',('shape_id','shape_pt_sequence','shape_pt_lat','shape_pt_lon')):
        lat,lon,seq = float(r['shape_pt_lat']),float(r['shape_pt_lon']),int(r['shape_pt_sequence'])
        if not (-90 <= lat <= 90 and -180 <= lon <= 180 and seq >= 0):
            raise ValueError('invalid shape point')
        db.execute('INSERT INTO shapes VALUES(?,?,?,?)',(r['shape_id'],seq,lat,lon))


def read_fares(z, idx, db, kind):
    from decimal import Decimal
    import json
    # Replacement uses operator-specific fares. Do not infer its format from a filename.
    if 'fare_attributes' not in idx or 'fare_rules' not in idx:
        raise ValueError('both fare tables required for this compiler')
    required = ('fare_id','price','currency_type') + (('agency_id',) if kind == 'replacement' else ())
    for r in rows(z,idx,'fare_attributes',required):
        operator = r.get('agency_id') or None
        if kind == 'replacement' and not operator:
            raise ValueError('operator-aware format requires an operator on every price')
        price = r['price']
        if not re.fullmatch(r'[0-9]{1,8}(\.[0-9]{1,2}0*)?',price) or r['currency_type'] != 'ILS':
            raise ValueError('invalid or unsupported fare amount/currency')
        db.execute('INSERT INTO fares VALUES(?,?,?,?,?)',(r['fare_id'],operator,int(Decimal(price)*100),r['currency_type'],json.dumps(r,sort_keys=True,ensure_ascii=False)))
    # Missing price references are preserved as unresolved, never dropped here.
    db.executemany('INSERT INTO fare_rules VALUES(?,?,?,?,?)',
        ((r['fare_id'],r.get('route_id'),r.get('origin_id'),r.get('destination_id'),r.get('contains_id'))
         for r in rows(z,idx,'fare_rules',('fare_id',))))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--private-local-test', action='store_true', required=True)
    parser.add_argument('--schema', required=True, choices=('legacy','replacement'))
    parser.add_argument('input_zip',type=Path)
    parser.add_argument('output_db',type=Path)
    args = parser.parse_args()
    stage(args.input_zip,args.output_db,args.schema)
