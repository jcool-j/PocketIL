#!/usr/bin/env python3
"""Private compact fare index. Keep unresolved rules distinct from no rule."""
import argparse
from array import array
from contextlib import closing
from itertools import groupby
from pathlib import Path
import sqlite3
import struct
import sys


def key(raw, *, wildcard=False):
    if raw in ('',None):
        if wildcard:return 0
        raise ValueError('fare key is missing')
    n=int(raw)
    if not 1 <= n <= 0x7fffffff or str(n)!=raw:
        raise ValueError('fare key is not canonical positive Int32')
    return n


def table(db):
    kind, eligible=db.execute('SELECT kind,publication_eligible FROM source').fetchone()
    if eligible!=0:raise ValueError('private only')
    attrs={raw:(i, operator, minor) for i,(raw,operator,minor) in enumerate(
        db.execute('SELECT id,agency,minor FROM fares ORDER BY id'),1)}
    # Narrow verified module: contain-zone rules and unknown-operator replacement
    # entries prevent compilation, rather than silently inheriting lower priority.
    exact={};seen=0
    for raw,route,origin,dest,contains in db.execute('SELECT fare,route,origin,destination,contains_zone FROM fare_rules'):
        if contains or bool(origin)!=bool(dest) or not (route or origin):
            raise ValueError('unsupported zone, wildcard or route rule')
        data=attrs.get(raw)
        if kind=='replacement' and not data:
            # Cannot identify the applicable operator for an unresolved price.
            raise ValueError('replacement missing price requires source-safe operator handling')
        agency=key(data[1],wildcard=True) if data else 0
        k=agency,key(route,wildcard=True),key(origin,wildcard=True),key(dest,wildcard=True)
        price_id=data[0] if data else 0
        if k in exact and exact[k]!=price_id:
            prior=exact[k]
            by_id={fid:amount for fid,_,amount in attrs.values()}
            if prior==0 or price_id==0 or by_id[prior]!=by_id[price_id]:
                raise ValueError('conflicting price rules for same exact key')
            # Real legacy keys are unique. Fail closed on alias IDs rather than
            # overstating semantic round-trips for feeds with multiple IDs.
            raise ValueError('duplicate exact key with different fare IDs')
        exact[k]=price_id
        seen+=1
    return attrs,exact,seen


def compile_index(source,output):
    with closing(sqlite3.connect(Path(source).resolve().as_uri()+'?mode=ro',uri=True)) as db:
        attrs,exact,seen=table(db)
    use16=max((k[-1] for k in exact),default=0)<=65535
    dests=array('H' if use16 else 'I'); fare_ids=array('H'); groups=[]
    if len(attrs)>=65536:raise ValueError('too many fare attribute IDs')
    for prefix, group in groupby(sorted(exact.items()),key=lambda pair:pair[0][:3]):
        offset=len(dests)
        for k,i in group:
            dests.append(k[-1]);fare_ids.append(i)
        groups.append((*prefix,offset,len(dests)-offset))
    if sys.byteorder!='little':dests.byteswap();fare_ids.byteswap()
    with Path(output).open('xb') as w:
        w.write(struct.pack('<4sIIIII',b'PIFR',1,2 if use16 else 4,len(attrs),len(groups),len(exact)))
        for _, (_, _, p) in sorted(attrs.items(),key=lambda pair:pair[1][0]):w.write(struct.pack('<I',p))
        for g in groups:w.write(struct.pack('<5I',*g))
        w.write(dests.tobytes());w.write(fare_ids.tobytes())
    # Full independently decoded semantic round-trip from written byte layout.
    data=Path(output).read_bytes(); magic,rev,width,prices,ns,ne=struct.unpack_from('<4sIIIII',data)
    assert (magic,rev,ns,ne)==(b'PIFR',1,len(groups),len(exact))
    for raw, (i,_,minor) in attrs.items():assert struct.unpack_from('<I',data,24+(i-1)*4)[0]==minor
    group_block=24+prices*4;dest_block=group_block+ns*20;id_block=dest_block+ne*width
    checked=0
    for g in range(ns):
        ag,r,o,a,n=struct.unpack_from('<5I',data,group_block+g*20)
        for j in range(a,a+n):
            d,=struct.unpack_from('<H' if width==2 else '<I',data,dest_block+j*width)
            f,=struct.unpack_from('<H',data,id_block+j*2)
            assert exact[ag,r,o,d]==f
            checked+=1
    assert checked==ne and id_block+ne*2==len(data)
    return {'rules':seen,'round_tripped_keys':checked,'attributes':prices,'groups':ns,'bytes':len(data),'publication_eligible':False}


if __name__=='__main__':
    import json,resource,time
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--private-local-test',action='store_true',required=True);p.add_argument('source');p.add_argument('out')
    a=p.parse_args();t=time.monotonic(); result=compile_index(a.source,a.out)
    print(json.dumps({**result,'seconds':round(time.monotonic()-t,3),'peak_kib':resource.getrusage(resource.RUSAGE_SELF).ru_maxrss},sort_keys=True))
