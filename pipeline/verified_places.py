"""Small reviewed CC0 supplement, kept separate from the baseline matcher.

Coordinates and names come from the listed Wikidata entities. Candidate sites
are compared to the directory and their identity checked against the operator
or a relevant institution before entry. Additions run only if not already
represented in the current build; never modify a baseline record.
"""
import math
import unicodedata

# Q63247953: confirmed by the Council for Conservation of Heritage Sites.
# https://www.wikidata.org/wiki/Q63247953
# https://makom.hamoreshet.org.il/landmark/water-and-security-museum-nir-am/
VERIFIED = (
    ('Q63247953', 'מוזיאון המים והביטחון בנגב', 'ניר עם', 31.518539, 34.572365,
     ('מוזיאון המים והבטחון', 'מוזיאון המים והביטחון', 'negev water and defence museum',
      'negev water and defense museum', 'water and security museum')),
)


def _key(s: str) -> str:
    text = unicodedata.normalize('NFKD', s.casefold())
    return ''.join(c for c in text if c.isalnum())


def add_verified_places(rows: list[dict]) -> int:
    """Append known absences conservatively. A questionable match means skip."""
    added = 0
    for qid, name, city, lat, lon, aliases in VERIFIED:
        keys = tuple(_key(n) for n in (name, *aliases))
        source = f'wikidata:{qid}'
        for row in rows:
            dist = math.hypot((row['lat'] - lat) * 111_320,
                              (row['lon'] - lon) * 111_320 * math.cos(math.radians(lat)))
            if source in row['source'].split('+'):
                break
            # A different map pin or transliterated name can still refer to the
            # same place. Check known aliases throughout the region, not only
            # the small distance used to merge baseline OSM/Overture rows.
            if dist <= 3000:
                key = _key(row['name'])
                if any(alias in key for alias in keys):
                    break
                if dist <= 100 and 'museum' in (row.get('category') or '').casefold():
                    break
        else:
            rows.append(dict(name=name, city=city, lat=lat, lon=lon,
                             category='museum', source=source))
            added += 1
    return added
