#!/usr/bin/env python3
"""Build the second throwaway, synthetic input for the local switch test.

No external data is read. Pass an empty existing output directory. Output is
not a production pack and is only used by the JVM test, never as an app asset.
"""
import argparse
from pathlib import Path
import tempfile
from zipfile import ZipFile

from compact_fares import compile_index
from compact_private import build
from stage_feed import stage


def generate(output):
    entries = {
        'agency': 'agency_id,agency_name\n22,Synthetic switch operator\n',
        'routes': 'route_id,agency_id,route_type,route_short_name\n7,22,3,Test B\n',
        'trips': 'route_id,service_id,trip_id,shape_id\n7,night,switch-b,switch-shape\n',
        'stops': ('stop_id,stop_name,stop_lat,stop_lon,zone_id\n'
                  'origin,Synthetic B origin,32.08,34.78,112\n'
                  'terminal,Synthetic B terminal,32.08,34.786,145\n'),
        'calendar': ('service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n'
                     'night,1,1,1,1,1,1,1,20261213,20261217\n'),
        'stop_times': ('trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n'
                       'switch-b,24:07:00,24:07:00,origin,1,0,1\n'
                       'switch-b,24:12:00,24:12:00,terminal,2,1,0\n'),
        'shapes': ('shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\n'
                   'switch-shape,32.08,34.78,0\nswitch-shape,32.08,34.786,1\n'),
        'fare_rules': 'fare_id,route_id,origin_id,destination_id\nswitch-fare,7,112,145\n',
        'fare_attributes': 'fare_id,price,currency_type\nswitch-fare,11.30,ILS\n',
    }
    with tempfile.TemporaryDirectory() as d:
        root = Path(d)
        with ZipFile(root / 'synthetic-b.zip', 'x') as z:
            for table, data in entries.items():
                z.writestr(table + '.txt', data)
        db = root / 'private-stage.sqlite'
        stage(root / 'synthetic-b.zip', db, 'legacy')
        build(db, output / 'switch-b.synthetic.sqlite')
        compile_index(db, output / 'switch-b.synthetic.pifr')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    generate(parser.parse_args().output)
