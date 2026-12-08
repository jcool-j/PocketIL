#!/usr/bin/env python3
"""Extract Israel places from Overture Maps (places theme) into a local parquet.

Streams GeoParquet over HTTPS from the public Azure mirror with DuckDB.
Row-group pruning on the bbox column means only Israel-relevant data is read.

Usage: python3 extract_overture.py [--release 2026-11-18.0] [--out data/places_overture.parquet]
"""
import argparse
import urllib.request
import xml.etree.ElementTree as ET

import duckdb

# Israel bounding box (lon/lat), slightly padded vs. spec [34.2, 29.4, 35.9, 33.4]
BBOX = (34.2, 29.4, 35.95, 33.4)  # xmin, ymin, xmax, ymax
AZURE_BASE = "https://overturemapswestus2.blob.core.windows.net/release"


def list_place_files(release: str) -> list[str]:
    prefix = f"{release}/theme=places/type=place/"
    names, marker = [], ""
    while True:
        url = (f"{AZURE_BASE}?restype=container&comp=list&prefix={prefix}&maxresults=5000"
               + (f"&marker={marker}" if marker else ""))
        root = ET.fromstring(urllib.request.urlopen(url, timeout=120).read())
        names.extend(b.find("Name").text for b in root.iter("Blob"))
        nm = root.find("NextMarker")
        if nm is None or not nm.text:
            return names
        marker = nm.text


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release", default="2026-11-18.0")
    ap.add_argument("--out", default="data/places_overture.parquet")
    args = ap.parse_args()

    xmin, ymin, xmax, ymax = BBOX
    files = list_place_files(args.release)
    print(f"release {args.release}: {len(files)} place files")
    urls = [f"{AZURE_BASE}/{f}" for f in files]
    src = "read_parquet([" + ",".join(f"'{u}'" for u in urls) + "], union_by_name=true)"

    con = duckdb.connect()
    con.execute("INSTALL httpfs; LOAD httpfs;")
    con.execute("SET memory_limit='4GB'; SET preserve_insertion_order=false;")
    con.execute(f"""
    COPY (
      SELECT id,
             names['primary']            AS name,
             basic_category              AS category,
             phones[1]                   AS phone,
             websites[1]                 AS website,
             emails[1]                   AS email,
             addresses[1]['freeform']    AS addr_freeform,
             addresses[1]['locality']    AS city,
             operating_status,
             confidence,
             (bbox.ymin + bbox.ymax) / 2 AS lat,
             (bbox.xmin + bbox.xmax) / 2 AS lon,
             'overture'                  AS source
      FROM {src}
      WHERE bbox.xmin <= {xmax} AND bbox.xmax >= {xmin}
        AND bbox.ymin <= {ymax} AND bbox.ymax >= {ymin}
    ) TO '{args.out}' (FORMAT PARQUET, COMPRESSION ZSTD)
    """)
    n = con.execute(f"SELECT count(*) FROM '{args.out}'").fetchone()[0]
    with_phone = con.execute(
        f"SELECT count(*) FROM '{args.out}' WHERE phone IS NOT NULL AND phone <> ''").fetchone()[0]
    print(f"wrote {args.out}: {n} places, {with_phone} with phone ({100.0*with_phone/max(n,1):.1f}%)")


if __name__ == "__main__":
    main()
