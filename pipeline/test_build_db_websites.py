import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from build_db import main, normalize_website


class PlaceWebsiteTest(unittest.TestCase):
    def test_only_valid_http_links(self):
        self.assertEqual(normalize_website(" HTTPS://Example.org/a?q=2#book "), "https://example.org/a?q=2#book")
        self.assertEqual(normalize_website("http://example.org:8080/"), "http://example.org:8080/")
        self.assertEqual(normalize_website("https://דוגמה.co.il/"), "https://xn--6dbbec0c.co.il/")
        for value in (
            None, "", "example.org", "javascript:alert(1)", "file:///tmp/a", "https:///example.org",
            "https://user@example.org", "https://example.org:99999", "https://example.org/bad%2Z",
            "https://example.org/one;https://other.example/two", "https://bad host.example/",
        ):
            with self.subTest(value=value):
                self.assertIsNone(normalize_website(value))

    def test_places_store_optional_urls_after_dedup_without_indexing_them(self):
        def place(name, lon, website, source):
            return dict(name=name, category="cafe", city="City", street="Street", house_number="",
                        phone=None, opening_hours="", website=website, source=source, lat=32.0, lon=lon)
        rows = [
            place("Cafe Link", 34.0, "javascript:alert(1)", "overture"),
            place("Cafe Link", 34.0, "https://elsewhere.example/booking", "osm"),
            place("Cafe Missing", 34.02, None, "osm"),
            place("Cafe Invalid", 34.03, "mailto:hi@example.org", "overture"),
        ]
        with tempfile.TemporaryDirectory() as temp:
            db_file = Path(temp) / "business.db"
            osm = Path(temp) / "empty.csv"
            osm.touch()
            with patch("sys.argv", [sys.argv[0], "--out", str(db_file), "--osm", str(osm)]), patch("build_db.load_rows", return_value=rows):
                main()
            with sqlite3.connect(db_file) as db:
                values = db.execute("SELECT name, website, source FROM places ORDER BY id").fetchall()
                self.assertEqual(values, [
                    ("Cafe Link", "https://elsewhere.example/booking", "osm+overture"),
                    ("Cafe Missing", None, "osm"),
                    ("Cafe Invalid", None, "overture"),
                ])
                self.assertEqual(db.execute("SELECT count(*) FROM places_fts WHERE places_fts MATCH 'cafe'").fetchone(), (3,))
                self.assertEqual(db.execute("SELECT count(*) FROM places_fts WHERE places_fts MATCH 'elsewhere'").fetchone(), (0,))
                self.assertEqual(db.execute("SELECT count(*) FROM places_rtree").fetchone(), (3,))
