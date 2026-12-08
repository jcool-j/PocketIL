#!/usr/bin/env python3
"""Stream the Geofabrik Israel PBF and extract POIs into CSV.

Usage: python3 extract_osm_pois.py [--pbf data/israel-and-palestine-latest.osm.pbf] [--out data/places_osm.csv]
"""
import argparse
import csv

import osmium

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

    def _emit(self, tags, osm_type, osm_id, lat, lon):
        name = tags.get("name") or tags.get("name:he")
        cat = next((tags.get(k) for k in POI_TAGS if tags.get(k)), None)
        phone = tags.get("phone") or tags.get("contact:phone")
        if not name and not phone:
            return
        if not (cat or tags.get("addr:street")):
            return
        self.w.writerow([osm_type, osm_id, name or "", cat or "",
                         phone or "", tags.get("website") or tags.get("contact:website") or "",
                         tags.get("opening_hours", ""), tags.get("addr:city", ""),
                         tags.get("addr:street", ""), tags.get("addr:housenumber", ""),
                         f"{lat:.7f}", f"{lon:.7f}"])
        self.count += 1

    def node(self, n):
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
    a = cx = cy = 0.0
    for i in range(n):
        x0, y0 = pts[i][1], pts[i][0]          # x=lon, y=lat
        x1, y1 = pts[(i + 1) % n][1], pts[(i + 1) % n][0]
        cross = x0 * y1 - x1 * y0
        a += cross
        cx += (x0 + x1) * cross
        cy += (y0 + y1) * cross
    if abs(a) < 1e-18:
        return avg
    a *= 0.5
    return cy / (6 * a), cx / (6 * a)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--pbf", default="data/israel-and-palestine-latest.osm.pbf")
    ap.add_argument("--out", default="data/places_osm.csv")
    args = ap.parse_args()
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        h = POIHandler(f)
        h.apply_file(args.pbf, locations=True)
    print(f"wrote {args.out}: {h.count} POIs")


if __name__ == "__main__":
    main()
