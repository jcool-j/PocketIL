from pathlib import Path
from tempfile import TemporaryDirectory
import sqlite3
import unittest

from bind_transfers_private import bind
from compact_private import build
from geometry_private import encode, verify
from stage_feed import stage
from test_stage_feed import StageFeedTest


class GeometryPrivateTest(unittest.TestCase):
    def test_geometry_agrees_with_source_and_trip_ids(self):
        with TemporaryDirectory() as d:
            p = Path(d)
            StageFeedTest().make_feed(p/'synthetic.zip', False)
            stage(p/'synthetic.zip', p/'stage.sqlite', 'legacy')
            build(p/'stage.sqlite', p/'timetable.sqlite')
            self.assertEqual(encode(p/'stage.sqlite', p/'geometry.bin'), (1, 2))
            self.assertEqual(verify(p/'stage.sqlite', p/'geometry.bin', p/'timetable.sqlite'), {
                'shapes':1,'points':2,'checked_trip_shape_links':1,'trips_without_shape':0})
            with (p/'geometry.bin').open('r+b') as f:
                f.seek(-1,2)
                old = f.read(1)[0]
                f.seek(-1,2)
                f.write(bytes([old ^ 1]))
            with self.assertRaises(AssertionError):
                verify(p/'stage.sqlite',p/'geometry.bin',p/'timetable.sqlite')

    def test_directed_transfer_table_rejects_duplicates_and_out_of_range_ids(self):
        with TemporaryDirectory() as d:
            p = Path(d)
            StageFeedTest().make_feed(p/'synthetic.zip', False)
            stage(p/'synthetic.zip', p/'stage.sqlite', 'legacy')
            build(p/'stage.sqlite', p/'old.sqlite')
            inputs = p/'links.tsv'
            for bad in ('0\t2\t60\n','0\t1\t-1\n','0\t1\t60\n0\t1\t61\n'):
                inputs.write_text(bad)
                with self.assertRaises(ValueError):
                    bind(p/'old.sqlite', inputs, p/'new.sqlite')
                self.assertFalse((p/'new.sqlite').exists())
            inputs.write_text('0\t1\t60\n1\t0\t90\n')
            self.assertEqual(bind(p/'old.sqlite',inputs,p/'new.sqlite'),2)
            with sqlite3.connect(p/'new.sqlite') as db:
                self.assertEqual(db.execute('select * from transfers order by src').fetchall(),[(0,1,60),(1,0,90)])
