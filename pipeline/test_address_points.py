"""End-to-end check with a tiny generated PBF and Parquet. No network access."""
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import duckdb
import osmium

from address_points import Address, interpolate
from build_db import main, index_addresses

HERE = Path(__file__).resolve().parent


class AddressPointsTest(unittest.TestCase):
    def test_bent_way_with_multiple_anchors_and_descending_numbers(self):
        tags = {"addr:interpolation": "odd"}
        points = [(32.0, 34.0), (32.0001, 34.0), (32.0001, 34.0001), (32.0003, 34.0001)]
        anchors = {i: Address("הדס", number, "עיר") for i, number in [(0, "9"), (2, "5"), (3, "1")]}
        estimates = interpolate(tags, points, anchors)
        self.assertEqual([a.number for a, point in estimates], ["7", "3"])
        self.assertEqual(estimates[0][1][1], 34.0)
        self.assertAlmostEqual(estimates[1][1][0], 32.0002)
        self.assertEqual(estimates[1][1][1], 34.0001)

    def test_ambiguous_or_unsupported_ranges_produce_no_interpolation(self):
        pts = [(32.0, 34.0), (32.0002, 34.0), (32.0004, 34.0)]
        a = Address("הדס", "10", "עיר")
        b = Address("הדס", "14", "עיר")
        anchors = {0: a, 2: b}
        even = {"addr:interpolation": "even"}
        for endpoints, path, tags in [
            (anchors, pts, {}),
            (anchors, pts, {"addr:interpolation": "odd"}),
            (anchors, pts, even | {"addr:inclusion": "estimate"}),
            (anchors, pts, even | {"addr:inclusion": "potential"}),
            (anchors, pts, even | {"addr:street": "אחר"}),
            (anchors, pts[:2] + pts[:1], even),
            (anchors, pts[:2] + [(32.01, 34.0)], even),
            ({0: a}, pts, even),
            (anchors | {2: Address("רחוב", "14", "עיר")}, pts, even),
            (anchors | {2: Address("הדס", "14", "אחר")}, pts, even),
            (anchors | {2: Address("הדס", "200", "עיר")}, pts, even),
            (anchors | {1: Address("הדס", "12א", "עיר")}, pts, even),
            (anchors | {1: Address("הדס", "16", "עיר")}, pts, even),
        ]:
            with self.subTest(endpoints=endpoints, tags=tags, points=path):
                self.assertEqual(interpolate(tags, path, endpoints), [])
        all_numbers = interpolate({"addr:interpolation": "all"}, pts, anchors)
        self.assertEqual([a.number for a, _ in all_numbers], ["11", "12", "13"])

    def test_explicit_addresses_win_even_when_mapped_after_the_estimate(self):
        def point(kind, city, lat):
            return dict(osm_type=kind, street="שקד", city=city, housenumber="4", lat=lat, lon=34.78)
        db = sqlite3.connect(":memory:")
        index_addresses(db, [
            point("interpolation", "עיר", 32.0802), point("area", "עיר", 32.0801),
            point("node", "עיר", 32.0800), point("node", "אחר", 32.0800),
        ])
        self.assertEqual(db.execute("SELECT city,lat,estimated FROM addresses ORDER BY id").fetchall(),
                         [("עיר", 32.08, 0), ("אחר", 32.08, 0)])
        db.close()

    def test_failed_indexing_does_not_replace_existing_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "existing.db"
            out.write_bytes(b"unchanged")
            csv = Path(tmp) / "empty.csv"
            csv.touch()
            with patch("sys.argv", ["build_db", "--out", str(out), "--osm", str(csv)]), \
                 patch("build_db.load_rows", return_value=[]), \
                 patch("build_db.index_addresses", side_effect=OSError("full disk")):
                with self.assertRaises(OSError):
                    main()
            self.assertEqual(out.read_bytes(), b"unchanged")

    def test_cli_indexes_address_only_objects_without_adding_businesses(self):
        with tempfile.TemporaryDirectory() as work:
            directory = Path(work)
            pbf = directory / "input.osm.pbf"
            addr = {"addr:street": "רחוב המבחן", "addr:city": "עיר דוגמה"}
            with osmium.SimpleWriter(str(pbf)) as writer:
                def node(i, lat, lon, tags):
                    writer.add_node(osmium.osm.mutable.Node(id=i, location=(lon, lat), tags=tags))
                node(1, 32.08, 34.78, addr | {"addr:housenumber": "10"})
                node(2, 32.0804, 34.78, addr | {"addr:housenumber": "14", "name": "קפה לדוגמה",
                                               "amenity": "cafe", "opening_hours": "Mo-Fr 08:00-12:00"})
                node(3, 32.081, 34.78, {})
                node(4, 32.081, 34.7802, {})
                node(5, 32.0812, 34.7802, {})
                node(6, 32.0812, 34.78, {})
                writer.add_way(osmium.osm.mutable.Way(id=1, nodes=[1, 2], tags={"addr:interpolation": "even"}))
                writer.add_way(osmium.osm.mutable.Way(id=2, nodes=[3, 4, 5, 6, 3], tags=addr | {
                    "building": "yes", "addr:housenumber": "16א"}))
            with duckdb.connect() as db:
                db.execute("""COPY (SELECT 'Sample' AS name, 'shop' AS category, NULL AS phone,
                    NULL AS website, 'City' AS city, 'Street' AS addr_freeform, 'overture' AS source,
                    32.0 AS lat, 34.06 AS lon) TO ? (FORMAT PARQUET)""", [str(directory / "sample.parquet")])
            subprocess.run([sys.executable, HERE / "extract_osm_pois.py", "--pbf", pbf, "--out", "sample.csv"],
                           cwd=work, check=True)
            subprocess.run([sys.executable, HERE / "build_db.py", "--overture", "sample.parquet", "--osm",
                            "sample.csv", "--out", "directory.db"], cwd=work, check=True)
            db = sqlite3.connect(directory / "directory.db")
            self.assertEqual(db.execute("SELECT count(*) FROM places").fetchone(), (2,))
            self.assertEqual(db.execute("SELECT opening_hours,opening_hours_source FROM places WHERE source='osm'").fetchone(),
                             ("Mo-Fr 08:00-12:00", "osm"))
            rows = db.execute("""SELECT house_number,estimated,lat,lon FROM addresses_fts
                JOIN addresses a ON a.id=addresses_fts.rowid WHERE addresses_fts MATCH ?
                ORDER BY house_number""", ('"המבחן"* "דוגמה"*',)).fetchall()
            self.assertEqual(rows, [("10", 0, 32.08, 34.78), ("12", 1, 32.0802, 34.78),
                                    ("14", 0, 32.0804, 34.78), ("16א", 0, 32.0811, 34.7801)])
            self.assertEqual(db.execute("PRAGMA quick_check").fetchone(), ("ok",))
            db.close()
