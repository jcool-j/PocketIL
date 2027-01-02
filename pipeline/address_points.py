"""OSM address points and conservative, annotated estimates.

Only interpolate on explicitly tagged ways. Even when a way is marked
addr:inclusion=actual, a computed position is always an estimate.
https://wiki.openstreetmap.org/wiki/Key:addr:interpolation
"""
import math
import re
from dataclasses import dataclass
from pathlib import Path

# Accepted by the app's structured house-number parser.
NUMBER = re.compile(r"[0-9]{1,4}[א-תa-zA-Z]?(?:[/-][0-9]{1,4}[א-תa-zA-Z]?)?")
INTEGER = re.compile(r"[1-9][0-9]{0,3}")


def clean(s):
    return " ".join((s or "").split())


@dataclass(frozen=True, slots=True)
class Address:
    street: str
    number: str
    city: str

    @classmethod
    def from_tags(cls, tags):
        return cls(clean(tags.get("addr:street:he") or tags.get("addr:street") or
                         tags.get("addr:place:he") or tags.get("addr:place")),
                   clean(tags.get("addr:housenumber")),
                   clean(tags.get("addr:city:he") or tags.get("addr:city")))

    def valid(self):
        return (0 < len(self.street) <= 160 and len(self.city) <= 160
                and ";" not in self.street and NUMBER.fullmatch(self.number) is not None)


def distance(a, b):
    north = b[0] - a[0]
    east = (b[1] - a[1]) * math.cos(math.radians((a[0] + b[0]) / 2))
    return math.hypot(north, east) * 111_320


def interpolate(tags, points, anchors):
    """Return only interior addresses on a short, consistent sequence.

    points follow the way geometry. anchors maps point indices to Address
    objects for *all* numbered nodes, including unsupported numbers which
    must stop interpolation across an ambiguous sequence.
    """
    mode = tags.get("addr:interpolation")
    if (mode not in ("even", "odd", "all")
            or tags.get("addr:inclusion", "actual") != "actual"
            or not 2 <= len(points) <= 256
            or 0 not in anchors or len(points) - 1 not in anchors
            or len(set(points)) != len(points)):
        return []
    indices = sorted(anchors)
    first = anchors[0]
    if not first.valid():
        return []
    way = Address.from_tags(tags)
    if ((way.street and way.street != first.street) or (way.city and way.city != first.city)):
        return []
    numbers = []
    for index in indices:
        anchor = anchors[index]
        if (anchor.street != first.street or anchor.city != first.city
                or not INTEGER.fullmatch(anchor.number)):
            return []
        n = int(anchor.number)
        if mode != "all" and n % 2 != int(mode == "odd"):
            return []
        numbers.append(n)
    step = 1 if mode == "all" else 2
    if numbers[0] > numbers[-1]:
        step = -step
    if abs(numbers[0] - numbers[-1]) > 40 * abs(step):
        return []
    result = []
    for a, b, start, end in zip(indices, indices[1:], numbers, numbers[1:]):
        count = (end - start) // step
        lengths = [distance(points[i], points[i+1]) for i in range(a, b)]
        length = sum(lengths)
        if count < 1 or not 3 * count <= length <= min(300, 80 * count) or min(lengths) <= 0:
            return []
        # Follow bends instead of cutting across the block.
        edge = 0
        covered = 0
        for k in range(1, count):
            at = length * k / count
            while covered + lengths[edge] < at:
                covered += lengths[edge]
                edge += 1
            ratio = (at - covered) / lengths[edge]
            p, q = points[a+edge], points[a+edge+1]
            coord = tuple(x + (y-x) * ratio for x, y in zip(p, q))
            result.append((Address(first.street, str(start + k * step), first.city), coord))
    return result


def index_addresses(db, rows):
    """Stream CSV into a temporary index, keeping addresses outside POI search.

    In overlapping data, prefer a nearby mapped node over a building centroid,
    and either over an estimate. Avoid collapsing streets in different towns.
    """
    db.executescript(Path(__file__).with_name("address_schema.sql").read_text(encoding="utf8"))
    db.execute("""CREATE TEMP TABLE candidates (
        street TEXT, house TEXT, city TEXT, lat REAL, lon REAL, priority INTEGER
    )""")

    def candidates():
        for row in rows:
            address = Address(clean(row["street"]), clean(row["housenumber"]), clean(row["city"]))
            if not address.valid():
                continue
            priority = {"node": 0, "area": 1, "interpolation": 2}.get(row.get("osm_type"))
            if priority is not None:
                yield (address.street, address.number, address.city,
                       float(row["lat"]), float(row["lon"]), priority)

    db.executemany("INSERT INTO candidates VALUES (?,?,?,?,?,?)", candidates())
    db.execute("CREATE INDEX temp.by_address ON candidates(street, house COLLATE NOCASE, lat)")
    db.execute("""
        INSERT INTO addresses (street,house_number,city,lat,lon,estimated)
        SELECT a.street,a.house,NULLIF(a.city,''),a.lat,a.lon,a.priority=2
        FROM candidates a WHERE NOT EXISTS (
            SELECT 1 FROM candidates b
            WHERE b.street=a.street AND b.house=a.house COLLATE NOCASE
              AND b.lat BETWEEN a.lat-0.003 AND a.lat+0.003
              AND (b.city=a.city OR b.city='' OR a.city='')
              AND (b.priority<a.priority OR (b.priority=a.priority AND b.rowid<a.rowid))
              AND ((abs(b.lat-a.lat)<0.00025 AND abs(b.lon-a.lon)<0.0003)
                   OR (a.priority=2 AND abs(b.lon-a.lon)<0.0035))
        ) ORDER BY a.rowid""")
    db.execute("DROP TABLE candidates")
    db.execute("INSERT INTO addresses_fts(addresses_fts) VALUES('rebuild')")
    db.execute("INSERT INTO addresses_fts(addresses_fts,rank) VALUES('integrity-check',1)")
    return db.execute("SELECT count(*),coalesce(sum(estimated),0) FROM addresses").fetchone()
