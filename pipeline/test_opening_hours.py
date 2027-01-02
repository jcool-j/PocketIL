"""Exercise the real enrichment entry point with entirely synthetic responses."""
import sqlite3
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from build_db import SCHEMA, dedup
from enrich_hours import GOV_DATASETS, Matcher, enrich_atp, main
from opening_hours import hours_text


def feature(name="Cafe", hours="Mo 09:00-12:00", lon=34.78, **properties):
    return {"geometry": {"type": "Point", "coordinates": [lon, 32.08]},
            "properties": {"name": name, "addr:country": "IL", "opening_hours": hours, **properties}}


def response(records):
    return [{"run_id": "fixture"}, {"data": [{"atp_splits": {"IL": ["test"]}}]}, {"features": records}]


class OpeningHoursTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "test.db"
        self.db = sqlite3.connect(self.path)
        self.addCleanup(self.db.close)
        self.db.executescript(SCHEMA)

    def add(self, name="Cafe", lon=34.78, hours=None, phone=None):
        with self.db:
            pid = self.db.execute("""INSERT INTO places(name,phone,opening_hours,lat,lon)
                VALUES(?,?,?,32.08,?)""", (name, phone, hours, lon)).lastrowid
            self.db.execute("INSERT INTO places_rtree VALUES (?,32.08,32.08,?,?)", (pid, lon, lon))

    def values(self):
        return self.db.execute("SELECT opening_hours,opening_hours_source FROM places ORDER BY id").fetchall()

    def cli(self, records, *args):
        with patch("enrich_hours.fetch_json", side_effect=response(records)), \
             patch("sys.argv", ["enrich_hours", "--db", str(self.path), *args]):
            main()

    def test_conservative_match_and_east_west_radius(self):
        self.add(lon=34.781, hours="unknown")  # ~94 m east
        self.add(name="Other", hours="24/7")
        self.add(name="Shop")
        with patch("enrich_hours.gov_records") as gov:
            self.cli([feature(), feature("Other"), feature("Shop", **{"addr:country": "US"})], "--dry-run")
            self.assertEqual(self.values(), [("unknown", None), ("24/7", None), (None, None)])
            self.cli([None, feature(hours=12), feature(lon="NaN"), feature(), feature("Other"), feature("Shop", hours="?")])
            gov.assert_not_called()
        self.assertEqual(self.values(), [("Mo 09:00-12:00", "alltheplaces"), ("24/7", None), (None, None)])
        with patch("enrich_hours.fetch_json", side_effect=response([feature(), feature("Other")])):
            stats = enrich_atp(self.db, Matcher(self.db), False)
        self.assertEqual(stats["filled"], 0)

    def test_ambiguous_branches_or_conflicting_schedules_are_ignored(self):
        self.add(phone="03-5550000")
        self.add(lon=34.7801, phone="03-5550001")
        self.add(name="Kiosk")
        self.cli([feature(), feature("Kiosk"), feature("Kiosk", hours="24/7")])
        self.assertEqual(self.values(), [(None, None)] * 3)
        self.cli([feature(phone="+972 3-5550001")])
        self.assertEqual(self.values(), [(None, None), ("Mo 09:00-12:00", "alltheplaces"), (None, None)])

    def test_only_reviewed_resource_and_only_public_service_itself(self):
        self.add(name="Library")
        self.add(name="Tourist desk")
        ids = {v: k for k, v in GOV_DATASETS.items()}
        with patch("enrich_hours.gov_records", side_effect=[
                [{"locationName": "Library", "locationOpenAllDay": True, "lat": 32.08, "lon": 34.78}],
                [{"Y": "bad", "X": "bad"}, {"Y": 32.08, "X": 34.78,
                  "Name": "Tourist desk", "Opening_Hours": "Su 10:00-14:00"}]]) as gov:
            self.cli([], "--reviewed-gov-resource", ids["defib"], "--reviewed-gov-resource", ids["tourism"])
        self.assertEqual([c.args[0] for c in gov.call_args_list], [ids["defib"], ids["tourism"]])
        self.assertEqual(self.values(), [(None, None), ("Su 10:00-14:00", "data.gov.il/" + ids["tourism"])])

    def test_old_directory_migration_rolls_back_on_failure(self):
        self.add()
        self.db.execute("ALTER TABLE places DROP COLUMN opening_hours_source")
        with patch("enrich_hours.enrich", side_effect=OSError("disk full")):
            with self.assertRaises(OSError):
                self.cli([])
        self.assertNotIn("opening_hours_source", [r[1] for r in self.db.execute("PRAGMA table_info(places)")])
        self.cli([feature()])
        self.assertEqual(self.values(), [("Mo 09:00-12:00", "alltheplaces")])

    def test_normalization_and_poi_dedup_do_not_move_hours_between_branches(self):
        self.assertEqual(hours_text("  Mo-Fr 08:00-18:00;  PH off  "), "Mo-Fr 08:00-18:00; PH off")
        for bad in [True, "אין מידע", "N/A", "לא ידועות", "<b>open</b>", "x" * 1025, "foo\x00bar"]:
            self.assertFalse(hours_text(bad))
        shop = dict(lat=32.08, lon=34.78, source="osm", name="Same brand", house_number="4", opening_hours="24/7")
        nearby = shop | {"opening_hours": "", "house_number": "6"}
        self.assertEqual(len(dedup([shop, nearby])), 2)
        self.assertEqual(nearby["opening_hours"], "")
