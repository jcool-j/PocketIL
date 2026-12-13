from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from make_switch_fixture import generate
from manifest_private import GRAPH_FILES, MANIFEST, seal


class ManifestPrivateTest(unittest.TestCase):
    def assemble(self, folder):
        generate(folder)
        (folder / 'switch-b.synthetic.sqlite').rename(folder / 'timetable.sqlite')
        (folder / 'switch-b.synthetic.pifr').rename(folder / 'fares.pifr')
        (folder / 'geometry.bin').write_bytes(b'fake shape payload, manifest test only\n')
        (folder / 'foot').mkdir()
        fixture = Path(__file__).resolve().parents[2] / 'app/src/test/resources/staged-transit/foot-barrier.synthetic.zip'
        with ZipFile(fixture) as bundle:
            for name in GRAPH_FILES:
                (folder / 'foot' / name).write_bytes(bundle.read(name))

    def test_writer_pins_file_list_and_every_byte(self):
        with TemporaryDirectory() as d:
            root = Path(d)
            self.assemble(root)
            tamper = root / 'timetable.sqlite-wal'
            tamper.touch()
            with self.assertRaises(ValueError):
                seal(root)
            self.assertFalse((root / MANIFEST).exists())
            tamper.unlink()
            generation = seal(root)
            data = (root / MANIFEST).read_bytes()
            self.assertEqual(sha256(data).hexdigest(), generation)
            header, schema, coverage, stops, *files = data.decode('ascii').splitlines()
            self.assertEqual((header,schema,coverage,stops), ('PocketIL-Transit-Pack 1','timetable-schema 3','coverage 2026-12-13 2026-12-17','stops 2'))
            paths = []
            for line in files:
                kind, path, n, digest = line.split(' ')
                paths.append(path)
                body = (root / path).read_bytes()
                self.assertEqual((kind,int(n),digest), ('file',len(body),sha256(body).hexdigest()))
            self.assertEqual(paths, sorted({'timetable.sqlite','fares.pifr','geometry.bin'} | {f'foot/{n}' for n in GRAPH_FILES}))
            with self.assertRaises(ValueError):
                seal(root)
            self.assertEqual((root / MANIFEST).read_bytes(), data)
