#!/usr/bin/env python3
"""Stream the Geofabrik Israel PBF and extract POIs and addresses into CSV.

Usage: python3 extract_osm_pois.py [--pbf data/israel-and-palestine-latest.osm.pbf] [--out data/places_osm.csv]
"""
import argparse
import csv

import osmium

from address_points import Address, interpolate

POI_TAGS = ("amenity", "shop", "tourism", "leisure", "office", "craft",
            "healthcare", "emergency", "public_transport")


class POIHandler(osmium.SimpleHandler):
    def __init__(self, out):
        super().__init__()
        self.w = csv.writer(out)
        self.w.writerow(["osm_type", "osm_id", "name", "category", "phone",
                         "website", "opening_hours", "city", "street",
                         "housenumber", "lat", "lon"])
        self.count = 0
        self.addresses = 0
        self.estimates = 0
        self.anchors = {}

    def _address(self, way_id, addr, lat, lon):
        self.w.writerow(["interpolation", way_id, "", "", "", "", "",
                         addr.city, addr.street, addr.number, f"{lat:.7f}", f"{lon:.7f}"])
        self.estimates += 1

    def way(self, w):
        if "addr:interpolation" not in w.tags or len(w.nodes) > 256:
            return
        try:
            points = [(n.lat, n.lon) for n in w.nodes]
        except osmium.InvalidLocationError:
            return
        anchors = {i: self.anchors[n.ref] for i, n in enumerate(w.nodes) if n.ref in self.anchors}
        for addr, (lat, lon) in interpolate(w.tags, points, anchors):
            self._address(w.id, addr, lat, lon)

    def _emit(self, tags, osm_type, osm_id, lat, lon):
        name = tags.get("name") or tags.get("name:he")
        cat = next((tags.get(k) for k in POI_TAGS if tags.get(k)), None)
        phone = tags.get("phone") or tags.get("contact:phone")
        if not (name or phone or "addr:housenumber" in tags):
            return
        addr = Address.from_tags(tags)
        poi = (name or phone) and (cat or addr.street)
        if not poi and not addr.valid():
            return
        if not poi:
            name = ""
        if addr.valid():
            self.addresses += 1
        self.w.writerow([osm_type, osm_id, name or "", cat or "",
                         phone or "", tags.get("website") or tags.get("contact:website") or "",
                         tags.get("opening_hours", ""), addr.city,
                         addr.street, addr.number,
                         f"{lat:.7f}", f"{lon:.7f}"])
        if name:
            self.count += 1

    def node(self, n):
        if "addr:housenumber" in n.tags:
            self.anchors[n.id] = Address.from_tags(n.tags)
        self._emit(n.tags, "node", n.id, n.location.lat, n.location.lon)

    def area(self, a):
        try:
            ring = next(iter(a.outer_rings()), None)
            if ring is None:
                return
            pts = [(n.lat, n.lon) for n in ring]
        except osmium.InvalidLocationError:
            return
        if not pts:
            return
        lat, lon = ring_centroid(pts)
        self._emit(a.tags, "area", a.id, lat, lon)


def ring_centroid(pts: list[tuple[float, float]]) -> tuple[float, float]:
    """Area-weighted centroid (shoelace formula) of an outer ring given as
    (lat, lon) points. A plain vertex average over-weights dense vertices and
    can land far from a large building; the shoelace centroid weighs by area.
    Falls back to the vertex average for degenerate rings."""
    n = len(pts)
    avg = (sum(p[0] for p in pts) / n, sum(p[1] for p in pts) / n)
    if n < 3:
        return avg
    # Translate before summing small products for a distant, tiny building.
    lat, lon = pts[0]
    a = cx = cy = 0.0
    for i in range(n):
        x0, y0 = pts[i][1] - lon, pts[i][0] - lat          # x=lon, y=lat
        x1, y1 = pts[(i + 1) % n][1] - lon, pts[(i + 1) % n][0] - lat
        cross = x0 * y1 - x1 * y0
        a += cross
        cx += (x0 + x1) * cross
        cy += (y0 + y1) * cross
    if abs(a) < 1e-18:
        return avg
    a *= 0.5
    return lat + cy / (6 * a), lon + cx / (6 * a)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--pbf", default="data/israel-and-palestine-latest.osm.pbf")
    ap.add_argument("--out", default="data/places_osm.csv")
    args = ap.parse_args()
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        h = POIHandler(f)
        h.apply_file(args.pbf, locations=True)
    print(f"wrote {args.out}: {h.count} named POIs, {h.addresses} mapped addresses, "
          f"{h.estimates} interpolation candidates")


if __name__ == "__main__":
    main()
