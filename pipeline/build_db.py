#!/usr/bin/env python3
"""Build israel_directory.db from the Overture parquet and OSM CSV.

- Normalizes Israeli phone numbers (05X-XXXXXXX / 0X-XXXXXXX / 1-XXX-XXXXXX)
- Merges sources, dedups places closer than ~30 m with similar names
- Creates FTS5 (text search) and R-Tree (nearby search) indexes, then VACUUM

Usage: python3 build_db.py [--overture data/places_overture.parquet]
          [--osm data/places_osm.csv] [--out dist/israel_directory.db]
"""
import argparse
import csv
import ipaddress
import math
import os
from pathlib import Path
import tempfile
import re
import sqlite3
from difflib import SequenceMatcher
from urllib.parse import urlsplit, urlunsplit

import duckdb

from address_points import index_addresses
from opening_hours import hours_text

SCHEMA = """
CREATE TABLE places (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    category TEXT,
    city TEXT,
    street TEXT,
    house_number TEXT,
    phone TEXT,
    phone_secondary TEXT,
    opening_hours TEXT,
    source TEXT,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    website TEXT,
    opening_hours_source TEXT
);
CREATE VIRTUAL TABLE places_rtree USING rtree(id, min_lat, max_lat, min_lon, max_lon);
CREATE VIRTUAL TABLE places_fts USING fts5(
    name, category, city, street, phone,
    content='places', content_rowid='id',
    tokenize='unicode61 remove_diacritics 1'
);
"""

SPECIAL_RE = re.compile(r"^(1[ -]?(?:800|700|599|550|515|511)[ -]?\d{2,3}[ -]?\d{2,3})$")


def normalize_phone(raw: str | None) -> str | None:
    """Normalize an Israeli phone number; return None if not plausibly Israeli."""
    if not raw:
        return None
    s = raw.strip()
    digits = re.sub(r"[^\d+]", "", s)
    if digits.startswith("+972"):
        digits = "0" + digits[4:]
    elif digits.startswith("972"):
        digits = "0" + digits[3:]
    digits = re.sub(r"\D", "", digits)
    if SPECIAL_RE.match(re.sub(r"\D", "", s)) and digits.startswith("1"):
        if len(digits) == 10 and digits.startswith("18"):  # 1-800-XXX-XXX
            return f"{digits[0]}-{digits[1:4]}-{digits[4:7]}-{digits[7:]}"
        if len(digits) == 9:
            return f"{digits[0]}-{digits[1:4]}-{digits[4:]}"
        return digits
    if digits.startswith("05") and len(digits) == 10:      # mobile
        return f"{digits[:3]}-{digits[3:]}"
    if digits.startswith("0") and len(digits) == 9:        # landline
        return f"{digits[:2]}-{digits[2:]}"
    if digits.startswith("0") and len(digits) == 10:       # 03/04/08 + 7 digits already? no-op guard
        return f"{digits[:3]}-{digits[3:]}"
    # Foreign numbers (the bbox includes Aqaba/Jordan and PA areas): keep the
    # cleaned original rather than dropping the data.
    raw_digits = re.sub(r"\D", "", digits)
    if len(raw_digits) >= 8:
        return s if s.startswith("+") else ("+" + raw_digits if raw_digits.startswith(("96", "97")) else raw_digits)
    return None


_INVALID_WEBSITE = re.compile(r'[\s\x00-\x1f\x7f-\x9f\\<>"{}|^`]|%(?![0-9a-f]{2})|;https?://', re.I)
_DNS_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", re.I)


def normalize_website(raw: str | None) -> str | None:
    """Keep one explicit HTTP(S) URL. Discard invalid data before filling dedup gaps."""
    url = (raw or "").strip()
    if not url or _INVALID_WEBSITE.search(url):
        return None
    try:
        parsed = urlsplit(url)
        if (parsed.scheme not in ("http", "https") or not parsed.hostname
                or "@" in parsed.netloc or "%" in parsed.netloc or parsed.netloc.endswith(":")):
            return None
        if parsed.netloc.startswith("[") and not re.fullmatch(r"\[[0-9a-f:.]+\](?::[0-9]+)?", parsed.netloc, re.I):
            return None
        port = parsed.port  # Raises on a broken or out-of-range port.
        host = parsed.hostname.encode("idna").decode("ascii")
        try:
            if ipaddress.ip_address(host).version == 6:
                host = f"[{host}]"
        except ValueError:
            labels = host.removesuffix(".").split(".")
            if len(labels) < 2 or labels[-1].isdigit() or not all(_DNS_LABEL.fullmatch(part) for part in labels):
                return None
        authority = host if port is None else f"{host}:{port}"
        return urlunsplit((parsed.scheme, authority, parsed.path, parsed.query, parsed.fragment))
    except (ValueError, UnicodeError):
        return None


def hav_m(lat1, lon1, lat2, lon2) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def norm_name(n: str) -> str:
    return re.sub(r"\s+", " ", (n or "").strip().lower())


def similar(a: str, b: str) -> bool:
    if not a or not b:
        return False
    if a == b:
        return True
    return SequenceMatcher(None, a, b).ratio() >= 0.8


def load_rows(overture: str, osm_csv: str) -> list[dict]:
    rows: list[dict] = []
    con = duckdb.connect()
    for r in con.execute("""
        SELECT name, category, phone, website, city,
               addr_freeform AS street, '' AS house_number,
               '' AS opening_hours, source, CAST(lat AS DOUBLE), CAST(lon AS DOUBLE)
        FROM read_parquet(?) WHERE name IS NOT NULL AND name <> ''
    """, [overture]).fetchall():
        rows.append(dict(zip(["name", "category", "phone", "website", "city",
                              "street", "house_number", "opening_hours",
                              "source", "lat", "lon"], r)))
    con.close()
    with open(osm_csv, encoding="utf-8") as f:
        for r in csv.DictReader(f):
            if not r["name"]:
                continue
            rows.append({"name": r["name"], "category": r["category"],
                         "phone": r["phone"], "website": r["website"],
                         "city": r["city"], "street": r["street"],
                         "house_number": r["housenumber"],
                         "opening_hours": r["opening_hours"],
                         "source": "osm",
                         "lat": float(r["lat"]), "lon": float(r["lon"])})
    return rows


def dedup(rows: list[dict]) -> list[dict]:
    """Grid-block by ~30 m, merge near-identical names. OSM wins for name/address,
    Overture fills phone/website when missing."""
    rows.sort(key=lambda r: (round(r["lat"], 3), round(r["lon"], 3)))
    out: list[dict] = []
    for r in rows:
        r["name_key"] = norm_name(r["name"])
        merged = False
        # Wide lookback within the sorted lat/lon band: duplicates sort close
        # together, and a narrow window silently leaves dense-area duplicates
        # unmerged. The lat/lon break below keeps the real cost at ~30 m rows.
        for prev in reversed(out[-500:]):
            if abs(prev["lat"] - r["lat"]) > 0.0006 or abs(prev["lon"] - r["lon"]) > 0.0006:
                break
            # Different branches in one block may share a brand but disagree
            # about phones, house numbers and hours. Never move hours between them.
            if any(prev.get(k) and r.get(k) and prev[k] != r[k]
                   for k in ("house_number", "phone", "opening_hours")):
                continue
            if hav_m(prev["lat"], prev["lon"], r["lat"], r["lon"]) <= 30 and \
               similar(prev["name_key"], r["name_key"]):
                for k in ("phone", "website", "city", "street", "house_number",
                          "opening_hours", "opening_hours_source", "category"):
                    if not prev.get(k) and r.get(k):
                        prev[k] = r[k]
                prev["source"] = "+".join(sorted(set(prev["source"].split("+") +
                                                     [r["source"]])))
                merged = True
                break
        if not merged:
            out.append(r)
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--overture", default="data/places_overture.parquet")
    ap.add_argument("--osm", default="data/places_osm.csv")
    ap.add_argument("--out", default="dist/israel_directory.db")
    args = ap.parse_args()

    rows = load_rows(args.overture, args.osm)
    print(f"loaded {len(rows)} rows")
    for r in rows:
        p1 = normalize_phone(r.get("phone"))
        r["phone"], r["phone_secondary"] = p1, None
        r["website"] = normalize_website(r.get("website"))
        r["opening_hours"] = hours_text(r.get("opening_hours"))
        r["opening_hours_source"] = "osm" if r["opening_hours"] and r["source"] == "osm" else None
    rows = dedup(rows)
    print(f"after dedup: {len(rows)}")

    # A failed extraction or full disk must not discard a previous usable DB.
    output = Path(args.out)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as work:
        staged = Path(work) / "directory.db"
        db = sqlite3.connect(staged)
        try:
            total, estimated = build_directory(db, rows, args.osm)
        finally:
            db.close()
        os.replace(staged, output)
    print(f"addresses: {total - estimated} mapped, {estimated} estimated")
    with_phone = sum(1 for r in rows if r.get("phone"))
    with_website = sum(1 for r in rows if r.get("website"))
    print(f"wrote {args.out}: {len(rows)} places, {with_website} with website, {with_phone} with phone "
          f"({100.0*with_phone/max(len(rows),1):.1f}%)")


def build_directory(db, rows, osm_csv):
    # Speed & size: larger pages, no journal during the bulk load.
    db.execute("PRAGMA page_size = 8192")
    db.execute("PRAGMA journal_mode = OFF")
    db.execute("PRAGMA synchronous = OFF")
    db.executescript(SCHEMA)
    with db:
        for r in rows:
            cur = db.execute(
                "INSERT INTO places(name,category,city,street,house_number,phone,"
                "phone_secondary,opening_hours,source,lat,lon,website,opening_hours_source) "
                "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                (r["name"], r.get("category"), r.get("city"), r.get("street"),
                 r.get("house_number"), r.get("phone"), r.get("phone_secondary"),
                 r.get("opening_hours"), r["source"], r["lat"], r["lon"], r.get("website"),
                 r.get("opening_hours_source")))
            pid = cur.lastrowid
            db.execute("INSERT INTO places_rtree VALUES (?,?,?,?,?)",
                       (pid, r["lat"], r["lat"], r["lon"], r["lon"]))
            db.execute("INSERT INTO places_fts(rowid,name,category,city,street,phone)"
                       " VALUES (?,?,?,?,?,?)",
                       (pid, r["name"], r.get("category"), r.get("city"),
                        r.get("street"), r.get("phone")))
    with db, open(osm_csv, encoding="utf-8", newline="") as source:
        total, estimated = index_addresses(db, csv.DictReader(source))
    db.execute("ANALYZE")
    db.execute("VACUUM")
    return total, estimated


if __name__ == "__main__":
    main()
