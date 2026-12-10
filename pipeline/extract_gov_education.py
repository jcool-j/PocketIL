#!/usr/bin/env python3
"""Fetch the Ministry of Education institutions layer (kindergartens, schools,
yeshivot, colleges) from data.gov.il and write a CSV in the extract_osm_pois
shape, so build_db.py can merge it with the other sources.

Source: data.gov.il dataset "kindergarten" (שכבת גני ילדים), resource
75d2d6a7-edc9-4615-8e06-fc0940e384ce. ~11k education institutions nationwide,
names in Hebrew, no phones/websites. Coordinates arrive in ITM (EPSG:2039)
and are converted to WGS84 here. License: Israeli Government Open Data
License (same as the other data.gov.il sources).

Usage: python3 extract_gov_education.py [--out data/places_gov_education.csv]
"""
import argparse
import csv
import json
import os
import urllib.request

from pyproj import Transformer

RESOURCE_ID = "75d2d6a7-edc9-4615-8e06-fc0940e384ce"
API = ("https://data.gov.il/api/3/action/datastore_search"
       f"?resource_id={RESOURCE_ID}&limit={{limit}}&offset={{offset}}")
UA = {"User-Agent": "PocketIL-data-pipeline/1.0 (github.com/jcool-j/PocketIL)"}
PAGE = 5000

# USG_CODE -> PocketIL category. Values confirmed against the layer's own
# LATIN_NAME annotations (Kindergarten/School/Yeshiva/College/...).
CATEGORIES = {
    "5305": "kindergarten",
    "5310": "school", "5312": "school", "5320": "school", "5321": "school",
    "5330": "school", "5332": "school", "5337": "school",
    "5338": "boarding_school",
    "5340": "yeshiva",
    "5370": "college",
    "5380": "university",
}

# Israel + surrounding bbox (same spirit as the Overture extract).
LAT_MIN, LAT_MAX = 29.0, 34.0
LON_MIN, LON_MAX = 34.0, 36.2


def fetch_all() -> list[dict]:
    rows: list[dict] = []
    offset = 0
    while True:
        req = urllib.request.Request(
            API.format(limit=PAGE, offset=offset), headers=UA)
        with urllib.request.urlopen(req, timeout=60) as r:
            data = json.load(r)
        if not data.get("success"):
            raise RuntimeError(f"datastore_search failed: {str(data)[:200]}")
        recs = data["result"]["records"]
        rows.extend(recs)
        if not recs or offset + len(recs) >= data["result"]["total"]:
            return rows
        offset += len(recs)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="data/places_gov_education.csv")
    args = ap.parse_args()

    to_wgs = Transformer.from_crs("EPSG:2039", "EPSG:4326", always_xy=True)
    recs = fetch_all()
    kept = skipped = 0
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["name", "category", "phone", "website", "city", "street",
                    "housenumber", "opening_hours", "lat", "lon"])
        for r in recs:
            name = (r.get("NAME") or "").strip()
            try:
                e, n = float(r.get("E_ORD") or 0), float(r.get("N_ORD") or 0)
            except (TypeError, ValueError):
                e, n = 0.0, 0.0
            if not name or not e or not n:
                skipped += 1
                continue
            lon, lat = to_wgs.transform(e, n)
            if not (LAT_MIN < lat < LAT_MAX and LON_MIN < lon < LON_MAX):
                skipped += 1
                continue
            cat = CATEGORIES.get(str(r.get("USG_CODE") or ""), "education")
            w.writerow([name, cat, "", "",
                        (r.get("SETL_NAME") or "").strip(), "", "", "",
                        f"{lat:.7f}", f"{lon:.7f}"])
            kept += 1
    print(f"wrote {args.out}: {kept} institutions "
          f"({skipped} skipped out of {len(recs)})")


if __name__ == "__main__":
    main()
