#!/usr/bin/env python3
"""Validate compact timetable rows without printing timetable data."""
import argparse
from contextlib import closing
from datetime import date
from pathlib import Path
import sqlite3


def count_day(db_path, requested):
    day=date.fromisoformat(requested).isoformat()
    with closing(sqlite3.connect(Path(db_path).resolve().as_uri()+'?mode=ro',uri=True)) as db:
        if db.execute('SELECT publication_eligible,version FROM status').fetchall()!=[(0,2)]:
            raise ValueError('unexpected private schema')
        first,last=db.execute('SELECT first,last FROM coverage').fetchone()
        if not first <= day <= last:
            return {'status':'outside_coverage','decoded_trips':0,'decoded_stops':0}
        count=stops=0
        for width, payload in db.execute('''SELECT p.count,t.times FROM date_service d JOIN trips t ON t.service=d.service
                                          JOIN patterns p ON p.id=t.pattern WHERE d.day=?''',(day,)):
            total=values=acc=shift=0
            for byte in payload:
                acc|=(byte&127)<<shift
                if byte&128:
                    shift+=7
                    if shift>14: raise ValueError('oversized timetable delta')
                else:
                    total+=acc;values+=1;acc=shift=0
            if shift or values!=2*width or total>=259200:
                raise ValueError('invalid trip payload')
            stops+=width;count+=1
        return {'status':'covered','decoded_trips':count,'decoded_stops':stops}


if __name__=='__main__':
    import json,resource,time
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('db');p.add_argument('date');a=p.parse_args()
    t=time.monotonic();s=count_day(a.db,a.date)
    print(json.dumps({**s,'seconds':round(time.monotonic()-t,3),'peak_kib':resource.getrusage(resource.RUSAGE_SELF).ru_maxrss},sort_keys=True))
