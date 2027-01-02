#!/usr/bin/env python3
"""Enrich israel_directory.db with opening hours from external open datasets.

Sources:
  - AllThePlaces (CC0): brand chains in Israel with OSM-syntax opening_hours.
    Israel-covering spiders are discovered per run via the run's _insights.json,
    so new spiders are picked up automatically.
  - data.gov.il (per-resource terms must be reviewed before explicit opt-in):
      * Employment Service offices        (hours + Waze-link coordinates)
      * Tourist information offices       (hours + WGS84 coordinates)
      * HIV testing clinics               (hours, name/city match)
      * Holocaust Survivors Authority info centers (hours, name/city match)
      * Community defibrillator map "איפה דפי" (hours + coordinates)

Fill only missing hours and explicit unknown placeholders. Keep existing
schedules and record the origin of new schedules separately from the POI.
No government dataset is requested unless its resource ID is passed.

Usage: python3 enrich_hours.py [--db dist/israel_directory.db] [--dry-run]
                              [--reviewed-gov-resource UUID]
"""
import argparse
import json
import math
import re
import sqlite3
import unicodedata
import urllib.request
from difflib import SequenceMatcher

from opening_hours import hours_text

UA = {"User-Agent": "PocketIL-data-pipeline/1.0 (github.com/jcool-j/PocketIL)"}

ATP_RUNS = "https://data.alltheplaces.xyz/runs"
ATP_DATA = "https://alltheplaces-data.openaddresses.io/runs"
ATP_SPIDER_URL = ATP_RUNS + "/latest/output/{spider}.geojson"

GOV_DATASETS = {
    # resource_id -> kind
    "2c499e31-cc80-4415-a6d0-71003305c5bb": "employment",
    "967a8a23-c08c-4c47-b39d-ce350537821b": "tourism",
    "7364cf75-5eb4-4f55-8e8b-c30508e5ce0d": "hiv",
    "1c7024a4-f24f-4ab0-a012-0477aac27925": "holocaust",
    "3f60d2fa-ca4c-49b7-84b2-34ddf1cf9206": "defib",
}
GOV_API = "https://data.gov.il/api/3/action/datastore_search?resource_id={rid}&limit=10000"

# Extra Hebrew tokens that count as a name match for a dataset whose records
# carry a fixed institutional name the DB may phrase differently.
DATASET_TOKENS = {
    "employment": ["תעסוקה", "לשכת התעסוקה"],
    "tourism": ["תיירות", "מידע", "information"],
    "hiv": [],
    "holocaust": ["ניצולי השואה"],
    "defib": ["דפיברילטור"],
}

GENERIC_TOKENS = {
    "בית", "החולים", "מרכז", "מרפאה", "מרפאות", "של", "הרשות", "לזכויות",
    "סניף", "משרד", "לשכת", "מידע", "the", "and", "מרכזי",
}

NIQQUD_RE = re.compile(r"[֑-ׇ]")
PUNCT_RE = re.compile(r"[\"'״׳`.,\-–—()&|/\\:;!?\[\]{}*+]")
ZERO_WIDTH_RE = re.compile(r"[​‎‏﻿]")


def norm(s: str) -> str:
    s = unicodedata.normalize("NFKD", s if isinstance(s, str) else "")
    s = ZERO_WIDTH_RE.sub("", s)
    s = NIQQUD_RE.sub("", s)
    s = PUNCT_RE.sub(" ", s)
    return re.sub(r"\s+", " ", s).strip().lower()


def hav_m(lat1, lon1, lat2, lon2) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp, dl = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))


def fetch_json(url: str, timeout: int = 120):
    req = urllib.request.Request(url, headers=UA)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.load(r)


def name_sim(a: str, b: str) -> float:
    """Similarity of two normalized names: exact/containment/SequenceMatcher."""
    if not a or not b:
        return 0.0
    if a == b:
        return 1.0
    shorter, longer = (a, b) if len(a) <= len(b) else (b, a)
    if len(shorter) >= 3 and f" {shorter} " in f" {longer} ":
        return 0.9
    return SequenceMatcher(None, a, b).ratio()


def token_hit(place_norm: str, tokens: list[str]) -> bool:
    """Whole-word token match (substring hits like 'מדא' in 'אמדאו' don't count)."""
    padded = f" {place_norm} "
    return any(f" {norm(t)} " in padded for t in tokens)


class Matcher:
    def __init__(self, db: sqlite3.Connection):
        self.db = db

    def nearby(self, lat: float, lon: float, radius_m: float):
        if not (-90 <= lat <= 90 and -180 <= lon <= 180):
            return
        # Longitude degrees are shorter here. A square in degrees drops
        # legitimate east-west matches before the distance check.
        d = radius_m / 111000.0
        dx = d / max(math.cos(math.radians(lat)), 0.01)
        rows = self.db.execute(
            "SELECT p.id, p.name, p.category, p.city, p.lat, p.lon, p.phone "
            "FROM places p JOIN places_rtree r ON p.id = r.id "
            "WHERE r.max_lat >= ? AND r.min_lat <= ? AND r.max_lon >= ? AND r.min_lon <= ?",
            (lat - d, lat + d, lon - dx, lon + dx)).fetchall()
        for pid, name, cat, city, plat, plon, phone in rows:
            dist = hav_m(lat, lon, plat, plon)
            if dist <= radius_m:
                yield pid, name, cat or "", city or "", dist, phone

    def by_city(self, city_norm: str):
        return self.db.execute(
            "SELECT id, name, category, city FROM places WHERE "
            "REPLACE(REPLACE(city,'-',' '),'״','') LIKE ?",
            (f"%{city_norm}%",)).fetchall()


def fill(db: sqlite3.Connection, pid: int, hours: str, dry: bool, source: str) -> bool:
    hours = hours_text(hours)
    if not hours:
        return False
    row = db.execute("SELECT opening_hours FROM places WHERE id=?", (pid,)).fetchone()
    if not row or hours_text(row[0]):
        return False
    if dry:
        return True
    return db.execute("UPDATE places SET opening_hours=?, opening_hours_source=? "
                      "WHERE id=? AND opening_hours IS ?", (hours, source, pid, row[0])).rowcount == 1


def phone_key(raw):
    """A single, comparable Israeli phone, ignoring punctuation and +972."""
    if not isinstance(raw, str) or not re.fullmatch(r"[+()0-9 .-]+", raw):
        return None
    digits = re.sub(r"[^0-9]", "", raw)
    if digits.startswith("972"):
        digits = "0" + digits[3:]
    return digits if re.fullmatch(r"0[2-9][0-9]{7,8}", digits) else None


def best_geo_match(matcher: Matcher, lat, lon, names: list[str], radius: float,
                   extra_tokens: list[str], *, phone=None):
    """Require a unique, plausible branch. Two adjacent branches can have
    different opening hours even when they share a brand or a phone."""
    try:
        lat, lon = float(lat), float(lon)
    except (ValueError, TypeError, OverflowError):
        return None, None
    named, by_phone = [], []
    norms = [norm(n) for n in names if n]
    contact = phone_key(phone)
    for pid, name, cat, city, dist, local_phone in matcher.nearby(lat, lon, radius):
        pn = norm(name)
        sim = max((name_sim(pn, vn) for vn in norms), default=0.0)
        here = phone_key(local_phone)
        if contact and here and contact != here:
            continue
        if contact and contact == here and sim >= 0.75:
            by_phone.append((pid, name))
        if sim >= 0.9 or (dist <= 40 and token_hit(pn, extra_tokens)):
            named.append((pid, name))
    candidates = by_phone or named
    return candidates[0] if len(candidates) == 1 else (None, None)


def enrich_atp(db, matcher, dry) -> dict:
    stats = {"records": 0, "with_hours": 0, "filled": 0}
    try:
        latest = fetch_json(ATP_RUNS + "/latest.json", timeout=30)
        run_id = latest["run_id"]
    except Exception as e:
        print(f"  ATP: cannot read latest.json ({e}); skipping source")
        return stats
    try:
        insights = fetch_json(f"{ATP_DATA}/{run_id}/stats/_insights.json")
        spiders = set()
        for row in insights.get("data", []):
            for cc, sp in (row.get("atp_splits") or {}).items():
                if cc == "IL":
                    spiders.update(s for s in sp if isinstance(s, str) and re.fullmatch(r"[a-zA-Z0-9_-]+", s))
        print(f"  ATP run {run_id}: {len(spiders)} spiders covering Israel")
    except Exception as e:
        print(f"  ATP: cannot read insights ({e}); skipping source")
        return stats
    proposals = {}
    for spider in sorted(spiders):
        try:
            feats = fetch_json(ATP_SPIDER_URL.format(spider=spider))["features"]
            if not isinstance(feats, list):
                continue
        except Exception:
            continue  # spider failed in the latest run; not fatal
        for f in feats:
            if not isinstance(f, dict):
                continue
            p = f.get("properties")
            if not isinstance(p, dict) or str(p.get("addr:country")).strip().upper() != "IL":
                continue
            stats["records"] += 1
            hours = hours_text(p.get("opening_hours"))
            if not hours:
                continue
            geom = f.get("geometry")
            if not isinstance(geom, dict) or geom.get("type") != "Point":
                continue
            coords = geom.get("coordinates")
            if not isinstance(coords, list) or len(coords) < 2:
                continue
            stats["with_hours"] += 1
            lon, lat = coords[0], coords[1]
            names = [p.get(k) for k in
                     ("name", "name:he", "name:en", "brand", "brand:he", "brand:en", "branch")]
            pid, _ = best_geo_match(matcher, lat, lon, names, 100.0, [],
                                    phone=p.get("phone") or p.get("contact:phone"))
            if pid is not None:
                proposals.setdefault(pid, set()).add(hours)
    stats["filled"] = fill_agreed(db, proposals, dry, "alltheplaces")
    return stats


def fill_agreed(db, proposals, dry, source):
    return sum(fill(db, pid, next(iter(choices)), dry, source)
               for pid, choices in proposals.items() if len(choices) == 1)


def gov_source(kind):
    return "data.gov.il/" + next(k for k, v in GOV_DATASETS.items() if v == kind)


def gov_records(rid: str):
    return fetch_json(GOV_API.format(rid=rid)).get("result", {}).get("records", [])


def clean_text(s: str) -> str:
    return re.sub(r"\s+", " ", ZERO_WIDTH_RE.sub("", s if isinstance(s, str) else "")).strip()


def enrich_gov_geo(db, matcher, dry, kind: str, recs: list[dict],
                   get_fields, radius: float = 150.0) -> dict:
    """Matcher for gov datasets whose records carry coordinates."""
    stats = {"records": len(recs), "with_hours": 0, "filled": 0}
    tokens = DATASET_TOKENS[kind]
    proposals = {}
    for r in recs:
        try:
            got = get_fields(r)
        except (ValueError, KeyError, TypeError, AttributeError):
            continue
        if not got:
            continue
        lat, lon, names, hours = got
        if not hours_text(hours) or lat is None or lon is None:
            continue
        stats["with_hours"] += 1
        pid, _ = best_geo_match(matcher, lat, lon, names, radius, tokens)
        if pid is not None:
            proposals.setdefault(pid, set()).add(hours_text(hours))
    stats["filled"] = fill_agreed(db, proposals, dry, gov_source(kind))
    return stats


def enrich_gov_names(db, matcher, dry, kind: str, recs: list[dict],
                     get_fields) -> dict:
    """Matcher for gov datasets with no coordinates: strong token + city."""
    stats = {"records": len(recs), "with_hours": 0, "filled": 0}
    tokens = DATASET_TOKENS[kind]
    proposals = {}
    for r in recs:
        try:
            got = get_fields(r)
        except (ValueError, KeyError, TypeError, AttributeError):
            continue
        if not got:
            continue
        city, key_tokens, hours = got
        if not hours_text(hours) or not norm(city) or not key_tokens:
            continue
        stats["with_hours"] += 1
        candidates = []
        for pid, name, cat, pcity in matcher.by_city(norm(city)):
            if norm(pcity) != norm(city):
                continue
            pn = norm(name)
            if token_hit(pn, tokens) or set(key_tokens).issubset(pn.split()):
                candidates.append(pid)
        if len(candidates) == 1:
            proposals.setdefault(candidates[0], set()).add(hours_text(hours))
    stats["filled"] = fill_agreed(db, proposals, dry, gov_source(kind))
    return stats


def waze_coords(url: str):
    m = re.search(r"ll=(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)", url or "")
    return (float(m.group(1)), float(m.group(2))) if m else (None, None)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default="dist/israel_directory.db")
    ap.add_argument("--dry-run", action="store_true")
    ap.add_argument("--reviewed-gov-resource", action="append", default=[], choices=sorted(GOV_DATASETS),
                    help="Only after reviewing current resource terms. Repeat once per approved UUID.")
    args = ap.parse_args()
    db = sqlite3.connect(args.db)
    try:
        db.execute("BEGIN")
        if not args.dry_run and "opening_hours_source" not in {
                col[1] for col in db.execute("PRAGMA table_info(places)")}:
            db.execute("ALTER TABLE places ADD COLUMN opening_hours_source TEXT")
        enrich(db, args)
        if args.dry_run:
            db.rollback()
        else:
            db.commit()
    finally:
        db.close()


def enrich(db, args):
    matcher = Matcher(db)
    total = 0

    print("AllThePlaces (CC0):")
    s = enrich_atp(db, matcher, args.dry_run)
    print(f"  records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
    total += s["filled"]

    for rid in dict.fromkeys(args.reviewed_gov_resource):
        kind = GOV_DATASETS[rid]
        try:
            recs = gov_records(rid)
        except Exception as e:
            print(f"  {kind}: skipped ({type(e).__name__})")
            continue
        s = enrich_resource(db, matcher, args.dry_run, kind, recs)
        print(f"  {kind}: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    with_hours = db.execute(
        "SELECT COUNT(*) FROM places WHERE opening_hours IS NOT NULL AND opening_hours <> ''"
    ).fetchone()[0]
    print(f"Total filled this run: {total}; places with hours now: {with_hours}")


def enrich_resource(db, matcher, dry, kind, recs):
    if kind == "employment":
        return enrich_gov_geo(db, matcher, dry, "employment", recs, lambda r: (
            *waze_coords(r.get("Waze", "")),
            ["שירות התעסוקה", "לשכת התעסוקה " + clean_text(r.get("ישוב", ""))],
            clean_text(r.get("שעות פתיחה", ""))))
    if kind == "tourism":
        return enrich_gov_geo(db, matcher, dry, "tourism", recs, lambda r: (
            float(r["Y"]) if r.get("Y") else None,
            float(r["X"]) if r.get("X") else None,
            [clean_text(r.get("Name", ""))],
            clean_text(r.get("Opening_Hours", ""))))
    if kind == "defib":
        def defib_fields(r):
            try:
                lat, lon = float(r["lat"]), float(r["lon"])
            except (TypeError, ValueError):
                return None
            hours = clean_text(r.get("locationOpenHours", ""))
            if not hours and str(r.get("locationOpenAllDay", "")).lower() == "true":
                hours = "24/7"
            # Accessibility hours of a device are not a shop schedule.
            return lat, lon, ["דפיברילטור"], hours
        return enrich_gov_geo(db, matcher, dry, "defib", recs, defib_fields, radius=80.0)
    if kind == "hiv":
        def hiv_fields(r):
            raw = clean_text(r.get("​מרכז / מרפאה לבדיקות איידס - HIV", ""))
            parts = [p.strip() for p in raw.split(",") if p.strip()]
            city = parts[-1] if parts else ""
            toks = [t for t in norm(" ".join(parts[:-1])).split() if len(t) >= 3 and t not in GENERIC_TOKENS]
            return city, toks, clean_text(r.get("ימים ושעות קבלה​", ""))
        return enrich_gov_names(db, matcher, dry, "hiv", recs, hiv_fields)
    if kind == "holocaust":
        def hol_fields(r):
            name = clean_text(r.get("Branch name", ""))
            m = re.search(r"סניף\s+(.+)$", name)
            city = m.group(1).strip() if m else ""
            hours = " ".join(x for x in (clean_text(r.get("Activity days", "")),
                                         clean_text(r.get("Activity time", ""))) if x)
            return city, ["ניצולי", "שואה"], hours
        return enrich_gov_names(db, matcher, dry, "holocaust", recs, hol_fields)
    raise ValueError("Unknown government resource")


if __name__ == "__main__":
    main()
