from pathlib import Path
from tempfile import TemporaryDirectory
import hashlib
import unittest

from private_transit_device import assert_offline, check_png, verify_pack


class PrivateHarnessTest(unittest.TestCase):
    def test_requires_offline_and_airplane(self):
        def check(network, airplane):
            def adb(*args):
                return network if args[1] == 'dumpsys' else airplane
            return adb
        assert_offline(check(b'Active default network: none\n', b'1\n'))
        for args in ((b'Active default network: none\n', b'0\n'),
                     (b'Active default network: 42\n', b'1\n'), (b'', b'1\n')):
            with self.assertRaises(RuntimeError):
                assert_offline(check(*args))

    def test_pack_requires_separate_pin_and_every_component(self):
        with TemporaryDirectory() as d:
            root = Path(d)
            pack = root / 'assembled'
            (pack / 'foot').mkdir(parents=True)
            names = ('timetable.sqlite', 'fares.pifr', 'geometry.bin', 'foot/nodes', 'foot/edges',
                     'foot/properties', 'foot/location_index', 'foot/geometry', 'foot/edgekv_keys',
                     'foot/edgekv_vals', 'foot/nodes_ch_foot', 'foot/shortcuts_foot')
            rows = ['PocketIL-Transit-Pack 1','timetable-schema 3','coverage 2026-12-13 2026-12-14','stops 2']
            for name in sorted(names):
                data = name.encode()
                (pack / name).write_bytes(data)
                rows.append(f'file {name} {len(data)} {hashlib.sha256(data).hexdigest()}')
            raw = ('\n'.join(rows)+'\n').encode()
            (pack / 'generation.manifest').write_bytes(raw)
            pin = root / 'manifest-pin'
            pin.write_text(hashlib.sha256(raw).hexdigest()+'\n')
            self.assertEqual(set(verify_pack(pack,pin)[1]), set(names) | {'generation.manifest'})
            (pack / 'fares.pifr').write_bytes(b'x'*len('fares.pifr'))
            with self.assertRaisesRegex(RuntimeError,'digest mismatch'):
                verify_pack(pack,pin)
            pin.write_text('a'*64)
            with self.assertRaisesRegex(RuntimeError,'trusted digest'):
                verify_pack(pack,pin)

    def test_rejects_missing_png(self):
        with self.assertRaises(RuntimeError):
            check_png(b'not an Android screenshot')
