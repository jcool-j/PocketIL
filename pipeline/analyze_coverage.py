#!/usr/bin/env python3
"""Feasibility report: phone/website coverage of Overture places in Israel,
overall and per category. Streams from the public Azure mirror (no download).

Usage: python3 analyze_coverage.py [--release 2026-11-18.0]
"""
import argparse

import duckdb
from extract_overture import BBOX, AZURE_BASE, list_place_files


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--release", default="2026-11-18.0")
    args = ap.parse_args()
    xmin, ymin, xmax, ymax = BBOX
    urls = [f"{AZURE_BASE}/{f}" for f in list_place_files(args.release)]
    src = "read_parquet([" + ",".join(f"'{u}'" for u in urls) + "], union_by_name=true)"
    bbox = (f"bbox.xmin <= {xmax} AND bbox.xmax >= {xmin} "
            f"AND bbox.ymin <= {ymax} AND bbox.ymax >= {ymin}")
    con = duckdb.connect()
    con.execute("INSTALL httpfs; LOAD httpfs;")

    total, with_phone, with_web = con.execute(f"""
        SELECT count(*),
               count(*) FILTER (phones IS NOT NULL AND len(phones) > 0),
               count(*) FILTER (websites IS NOT NULL AND len(websites) > 0)
        FROM {src} WHERE {bbox}""").fetchone()
    print(f"release {args.release}")
    print(f"places in Israel bbox: {total}")
    print(f"with phone:   {with_phone} ({100.0*with_phone/total:.1f}%)")
    print(f"with website: {with_web} ({100.0*with_web/total:.1f}%)")
    print("\ntop categories by count (name, total, with_phone, pct):")
    for cat, n, wp, pct in con.execute(f"""
        SELECT basic_category, count(*),
               count(*) FILTER (phones IS NOT NULL AND len(phones) > 0),
               round(100.0*count(*) FILTER (phones IS NOT NULL AND len(phones) > 0)
                     / count(*), 1)
        FROM {src} WHERE {bbox}
        GROUP BY 1 ORDER BY 2 DESC LIMIT 30""").fetchall():
        print(f"  {cat}: {n} total, {wp} with phone ({pct}%)")


if __name__ == "__main__":
    main()
