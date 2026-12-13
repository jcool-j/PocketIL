import copy
from pathlib import Path
import json
import tempfile
import unittest

from compile_day import compile_day


class CompileDayTest(unittest.TestCase):
    def test_matches_android_fixture_and_keeps_old_day_on_reject(self):
        root = Path(__file__).resolve().parent
        doc = json.loads((root / 'synthetic_day.json').read_text())
        with tempfile.TemporaryDirectory() as tmp:
            target = Path(tmp) / 'day-20800.bin'
            result = compile_day(doc, target)
            golden = (root.parents[1] / 'app/src/test/resources/day-20800.bin').read_bytes()
            self.assertEqual(target.read_bytes(), golden)
            self.assertEqual(result['bytes'], len(golden))
            for malformed in ('flag', 'chronology', 'duplicate'):
                broken = copy.deepcopy(doc)
                trip = broken['patterns'][0]['trips'][0]
                if malformed == 'flag':
                    trip['times'][0][2] = 4
                elif malformed == 'chronology':
                    trip['times'][0][1] = 999
                    trip['times'][1][0] = 850
                else:
                    broken['patterns'][0]['trips'].append(trip)
                with self.assertRaises(ValueError):
                    compile_day(broken, target)
                self.assertEqual(target.read_bytes(), golden)
            self.assertEqual(list(Path(tmp).iterdir()), [target])
