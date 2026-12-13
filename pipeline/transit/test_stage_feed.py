import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
import zipfile

from emit_private_day import emit
from stage_feed import stage


class StageFeedTest(unittest.TestCase):
    def make_feed(self, target, replacement):
        files = {
            'agency': 'agency_id,agency_name\na,Demo Agency\n',
            'routes': 'route_id,agency_id,route_type\n1,a,3\n',
            'trips': 'route_id,service_id,trip_id,shape_id,wheelchair_accessible\n1,week,a,sh,1\n1,week,b,sh,0\n',
            'stops': 'stop_id,stop_name,stop_lat,stop_lon,zone_id,platform_code\na,One,32,34,9950052,A\nb,Two,32.01,34.01,1489,B\n',
            'calendar': 'service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nweek,1,1,1,1,1,1,1,20261213,20261216\n',
            'calendar_dates': 'service_id,date,exception_type\nweek,20261214,2\nweek,20261217,1\n',
            'stop_times': ('trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n'
                'a,24:01:00,24:01:00,a,1,0,1\na,24:05:00,24:05:00,b,2,2,0\n'
                'b,12:00:00,12:00:00,a,2,0,0\nb,12:05:00,12:05:00,b,1,0,0\n'),
            'shapes': 'shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\nsh,32,34,0\nsh,32.01,34.01,1\n',
            'fare_rules': 'fare_id,route_id,origin_id,destination_id\nf,1,9950052,1489\nmissing,1,1489,9950052\n',
            'fare_attributes': ('fare_id,price,currency_type,agency_id\nf,8.50,ILS,a\n' if replacement else
                'fare_id,price,currency_type\nf,8.50,ILS\n'),
        }
        with zipfile.ZipFile(target,'w') as z:
            for key,value in files.items():
                z.writestr(key+'.txt',value)

    def test_two_synthetic_schemas_stage_and_emit_private_day(self):
        for schema in ('legacy','replacement'):
            with self.subTest(schema=schema), tempfile.TemporaryDirectory() as d:
                root=Path(d); zip_path=root/'arbitrary.zip'; db_path=root/'private.sqlite'
                self.make_feed(zip_path,schema=='replacement'); stage(zip_path,db_path,schema)
                with sqlite3.connect(db_path) as db:
                    self.assertEqual(db.execute('SELECT kind,publication_eligible FROM source').fetchone(),(schema,0))
                    self.assertEqual(db.execute('SELECT trip FROM quarantine').fetchall(), [('b',)])
                    self.assertEqual(db.execute("SELECT day FROM service_days WHERE day='2026-12-14'").fetchall(), [])
                    self.assertEqual(db.execute("SELECT day FROM service_days WHERE day='2026-12-17'").fetchall(), [('2026-12-17',)])
                    self.assertEqual(db.execute('SELECT agency,minor FROM fares').fetchall(), [('a' if schema=='replacement' else None,850)])
                    self.assertEqual(db.execute('SELECT fare FROM fare_rules ORDER BY fare').fetchall(), [('f',),('missing',)])
                    self.assertEqual(db.execute('SELECT shape,wheelchair FROM trips WHERE id=?',('a',)).fetchone(),('sh','1'))
                result=emit(db_path,'2026-12-13',root/'day-20800.bin')
                self.assertEqual((result['trips'],result['bytes'],result['publication_eligible']), (1,58,False))
                golden = Path(__file__).resolve().parents[2] / 'app/src/test/resources/staged-transit/day-20800.bin'
                self.assertEqual((root/'day-20800.bin').read_bytes(), golden.read_bytes())
                removed=emit(db_path,'2026-12-14',root/'day-20801.bin')
                self.assertEqual(removed['trips'],0)
                with self.assertRaises(ValueError): emit(db_path,'2026-12-18',root/'unused')
                with self.assertRaises(FileExistsError): stage(zip_path,db_path,schema)

    def test_replacement_rejects_missing_operator_before_publish(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d); source=root/'arbitrary.zip'; db=root/'no.sqlite'
            self.make_feed(source,False)
            with self.assertRaises(ValueError): stage(source,db,'replacement')
            self.assertFalse(db.exists())


if __name__ == '__main__':
    unittest.main()
