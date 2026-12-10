import unittest

from verified_places import VERIFIED, add_verified_places


class VerifiedPlacesTest(unittest.TestCase):
    def test_adds_once_without_touching_existing_rows(self):
        base = {'name': 'Local café', 'lat': 31.51854, 'lon': 34.57236,
                'source': 'osm', 'category': 'cafe', 'phone': '08-1234567'}
        rows = [base.copy()]
        self.assertEqual(1, add_verified_places(rows))
        self.assertEqual(0, add_verified_places(rows))
        self.assertEqual(base, rows[0])
        self.assertEqual('wikidata:Q63247953', rows[1]['source'])

    def test_alias_at_different_coordinates_blocks_duplicate(self):
        _, _, _, lat, lon, _ = VERIFIED[0]
        rows = [{'name': 'The Negev Water & Security Museum / מוזיאון המים והבטחון',
                 'lat': lat + 0.002, 'lon': lon, 'source': 'overture'}]
        self.assertEqual(0, add_verified_places(rows))
        self.assertEqual(1, len(rows))

    def test_nearby_unnamed_museum_blocks_ambiguous_addition(self):
        _, _, _, lat, lon, _ = VERIFIED[0]
        rows = [{'name': 'Museum', 'lat': lat + 0.0001, 'lon': lon,
                 'source': 'overture', 'category': 'museum'}]
        self.assertEqual(0, add_verified_places(rows))
