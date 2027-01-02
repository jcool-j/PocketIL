from pathlib import Path
import sqlite3
import tempfile
import unittest
from compact_private import build
from stage_feed import stage
from test_stage_feed import StageFeedTest
from verify_compact_private import count_day


class CompactContractTest(unittest.TestCase):
    def test_shared_timetable_and_expiry(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)
            StageFeedTest().make_feed(p/'source.zip',True)
            stage(p/'source.zip',p/'stage.sqlite','replacement')
            result=build(p/'stage.sqlite',p/'compact.sqlite')
            self.assertEqual((result['trips'],result['patterns'],result['publication_eligible']),(1,1,False))
            self.assertEqual(count_day(p/'compact.sqlite','2026-12-13'),{'status':'covered','decoded_trips':1,'decoded_stops':2})
            self.assertEqual(count_day(p/'compact.sqlite','2026-12-14'),{'status':'covered','decoded_trips':0,'decoded_stops':0})
            self.assertEqual(count_day(p/'compact.sqlite','2026-12-18'),{'status':'outside_coverage','decoded_trips':0,'decoded_stops':0})
            with sqlite3.connect(p/'compact.sqlite') as db:
                db.execute("UPDATE trips SET times=x'FFFFFFFF' ")
            with self.assertRaises(ValueError):count_day(p/'compact.sqlite','2026-12-13')
