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
        lat = sum(p[0] for p in pts) / len(pts)
        lon = sum(p[1] for p in pts) / len(pts)
        self._emit(a.tags, "area", a.id, lat, lon)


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
