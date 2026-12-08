#!/usr/bin/env python3
"""Enrich israel_directory.db with opening hours from external open datasets.

Sources (all openly licensed):
  - AllThePlaces (CC0): brand chains in Israel with OSM-syntax opening_hours.
    Israel-covering spiders are discovered per run via the run's _insights.json,
    so new spiders are picked up automatically.
  - data.gov.il (Israeli Government Open Data License):
      * Employment Service offices        (hours + Waze-link coordinates)
      * Tourist information offices       (hours + WGS84 coordinates)
      * HIV testing clinics               (hours, name/city match)
      * Holocaust Survivors Authority info centers (hours, name/city match)
      * Community defibrillator map "איפה דפי" (hours + coordinates)

Only places whose opening_hours is empty are filled, matched by name and
location. Nothing is overwritten and no places are added or removed, so the
database size is unchanged except for the added hours text.

Usage: python3 enrich_hours.py [--db dist/israel_directory.db] [--dry-run]
"""
import argparse
import json
import math
import re
import sqlite3
import unicodedata
import urllib.request
from difflib import SequenceMatcher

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
    "defib": ["דפיברילטור", "מדא", "מד א"],
}

GENERIC_TOKENS = {
    "בית", "החולים", "מרכז", "מרפאה", "מרפאות", "של", "הרשות", "לזכויות",
    "סניף", "משרד", "לשכת", "מידע", "the", "and", "מרכזי",
}

NIQQUD_RE = re.compile(r"[֑-ׇ]")
PUNCT_RE = re.compile(r"[\"'״׳`.,\-–—()&|/\\:;!?\[\]{}*+]")
ZERO_WIDTH_RE = re.compile(r"[​‎‏﻿]")


def norm(s: str) -> str:
    s = unicodedata.normalize("NFKD", s or "")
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
    if len(shorter) >= 3 and shorter in longer:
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
        d = radius_m / 111320.0
        rows = self.db.execute(
            "SELECT p.id, p.name, p.category, p.city, p.lat, p.lon "
            "FROM places p JOIN places_rtree r ON p.id = r.id "
            "WHERE r.max_lat >= ? AND r.min_lat <= ? AND r.max_lon >= ? AND r.min_lon <= ?",
            (lat - d, lat + d, lon - d, lon + d)).fetchall()
        for pid, name, cat, city, plat, plon in rows:
            dist = hav_m(lat, lon, plat, plon)
            if dist <= radius_m:
                yield pid, name, cat or "", city or "", dist

    def by_city(self, city_norm: str):
        return self.db.execute(
            "SELECT id, name, category, city FROM places WHERE "
            "REPLACE(REPLACE(city,'-',' '),'״','') LIKE ? "
            "AND (opening_hours IS NULL OR opening_hours = '')",
            (f"%{city_norm}%",)).fetchall()


def fill(db: sqlite3.Connection, pid: int, hours: str, dry: bool) -> bool:
    if not dry:
        db.execute(
            "UPDATE places SET opening_hours = ? WHERE id = ? "
            "AND (opening_hours IS NULL OR opening_hours = '')", (hours, pid))
    return True


def best_geo_match(matcher: Matcher, lat, lon, names: list[str], radius: float,
                   extra_tokens: list[str]):
    """Best place within radius matching any name variant or dataset token."""
    best = None
    norms = [norm(n) for n in names if n]
    for pid, name, cat, city, dist in matcher.nearby(lat, lon, radius):
        pn = norm(name)
        sim = max((name_sim(pn, vn) for vn in norms), default=0.0)
        if sim < 0.75:
            # Dataset-token matches carry no name evidence: keep them close.
            if dist > 40.0 or not token_hit(pn, extra_tokens):
                continue
        score = (sim, -dist)
        if best is None or score > best[0]:
            best = (score, pid, name)
    return (best[1], best[2]) if best else (None, None)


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
                    spiders.update(sp)
        print(f"  ATP run {run_id}: {len(spiders)} spiders covering Israel")
    except Exception as e:
        print(f"  ATP: cannot read insights ({e}); skipping source")
        return stats
    for spider in sorted(spiders):
        try:
            feats = fetch_json(ATP_SPIDER_URL.format(spider=spider))["features"]
        except Exception:
            continue  # spider failed in the latest run; not fatal
        for f in feats:
            p = f.get("properties") or {}
            if (p.get("addr:country") or "").upper() != "IL":
                continue
            stats["records"] += 1
            hours = (p.get("opening_hours") or "").strip()
            if not hours:
                continue
            geom = f.get("geometry") or {}
            coords = geom.get("coordinates") or []
            if len(coords) < 2:
                continue
            stats["with_hours"] += 1
            lon, lat = coords[0], coords[1]
            names = [p.get(k) for k in
                     ("name", "name:he", "name:en", "brand", "brand:he", "brand:en", "branch")]
            pid, _ = best_geo_match(matcher, lat, lon, names, 100.0, [])
            if pid is not None:
                if fill(db, pid, hours, dry):
                    stats["filled"] += 1
    return stats


def gov_records(rid: str):
    return fetch_json(GOV_API.format(rid=rid)).get("result", {}).get("records", [])


def clean_text(s: str) -> str:
    return re.sub(r"\s+", " ", ZERO_WIDTH_RE.sub("", s or "")).strip()


def enrich_gov_geo(db, matcher, dry, kind: str, recs: list[dict],
                   get_fields, radius: float = 150.0) -> dict:
    """Matcher for gov datasets whose records carry coordinates."""
    stats = {"records": len(recs), "with_hours": 0, "filled": 0}
    tokens = DATASET_TOKENS[kind]
    for r in recs:
        got = get_fields(r)
        if not got:
            continue
        lat, lon, names, hours = got
        if not hours or lat is None:
            continue
        stats["with_hours"] += 1
        pid, _ = best_geo_match(matcher, lat, lon, names, radius, tokens)
        if pid is not None:
            if fill(db, pid, hours, dry):
                stats["filled"] += 1
    return stats


def enrich_gov_names(db, matcher, dry, kind: str, recs: list[dict],
                     get_fields) -> dict:
    """Matcher for gov datasets with no coordinates: strong token + city."""
    stats = {"records": len(recs), "with_hours": 0, "filled": 0}
    tokens = DATASET_TOKENS[kind]
    for r in recs:
        got = get_fields(r)
        if not got:
            continue
        city, key_tokens, hours = got
        if not hours or not city or not key_tokens:
            continue
        stats["with_hours"] += 1
        best = None
        for pid, name, cat, pcity in matcher.by_city(norm(city)):
            pn = norm(name)
            if tokens and token_hit(pn, tokens):
                score = 1.0
            else:
                hits = sum(1 for t in key_tokens if t in pn)
                score = hits / len(key_tokens)
            if score >= 0.999 and (best is None or score > best[0]):
                best = (score, pid)
        if best is not None:
            if fill(db, best[1], hours, dry):
                stats["filled"] += 1
    return stats


def waze_coords(url: str):
    m = re.search(r"ll=(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)", url or "")
    return (float(m.group(1)), float(m.group(2))) if m else (None, None)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default="dist/israel_directory.db")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    db = sqlite3.connect(args.db)
    matcher = Matcher(db)
    total = 0

    print("AllThePlaces (CC0):")
    s = enrich_atp(db, matcher, args.dry_run)
    print(f"  records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
    total += s["filled"]

    print("data.gov.il:")
    try:
        recs = gov_records("2c499e31-cc80-4415-a6d0-71003305c5bb")
        s = enrich_gov_geo(db, matcher, args.dry_run, "employment", recs, lambda r: (
            *waze_coords(r.get("Waze", "")),
            ["שירות התעסוקה", "לשכת התעסוקה " + clean_text(r.get("ישוב", ""))],
            clean_text(r.get("שעות פתיחה", ""))))
        print(f"  employment: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    except Exception as e:
        print(f"  employment: skipped ({e})")

    try:
        recs = gov_records("967a8a23-c08c-4c47-b39d-ce350537821b")
        s = enrich_gov_geo(db, matcher, args.dry_run, "tourism", recs, lambda r: (
            float(r["Y"]) if r.get("Y") else None,
            float(r["X"]) if r.get("X") else None,
            [clean_text(r.get("Name", ""))],
            clean_text(r.get("Opening_Hours", ""))))
        print(f"  tourism: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    except Exception as e:
        print(f"  tourism: skipped ({e})")

    try:
        recs = gov_records("3f60d2fa-ca4c-49b7-84b2-34ddf1cf9206")
        def defib_fields(r):
            try:
                lat, lon = float(r["lat"]), float(r["lon"])
            except (TypeError, ValueError):
                return None
            hours = clean_text(r.get("locationOpenHours", ""))
            if not hours and str(r.get("locationOpenAllDay", "")).lower() == "true":
                hours = "24/7"
            return lat, lon, [clean_text(r.get("locationName", "")), "דפיברילטור"], hours
        s = enrich_gov_geo(db, matcher, args.dry_run, "defib", recs, defib_fields, radius=80.0)
        print(f"  defib: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    except Exception as e:
        print(f"  defib: skipped ({e})")

    try:
        recs = gov_records("7364cf75-5eb4-4f55-8e8b-c30508e5ce0d")
        def hiv_fields(r):
            raw = clean_text(r.get("​מרכז / מרפאה לבדיקות איידס - HIV", ""))
            parts = [p.strip() for p in raw.split(",") if p.strip()]
            city = parts[-1] if parts else ""
            toks = [t for t in norm(raw).split() if len(t) >= 3 and t not in GENERIC_TOKENS]
            return city, toks, clean_text(r.get("ימים ושעות קבלה​", ""))
        s = enrich_gov_names(db, matcher, args.dry_run, "hiv", recs, hiv_fields)
        print(f"  hiv: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    except Exception as e:
        print(f"  hiv: skipped ({e})")

    try:
        recs = gov_records("1c7024a4-f24f-4ab0-a012-0477aac27925")
        def hol_fields(r):
            name = clean_text(r.get("Branch name", ""))
            m = re.search(r"סניף\s+(.+)$", name)
            city = m.group(1).strip() if m else ""
            hours = " ".join(x for x in (clean_text(r.get("Activity days", "")),
                                         clean_text(r.get("Activity time", ""))) if x)
            return city, ["ניצולי", "שואה"], hours
        s = enrich_gov_names(db, matcher, args.dry_run, "holocaust", recs, hol_fields)
        print(f"  holocaust: records={s['records']} with_hours={s['with_hours']} filled={s['filled']}")
        total += s["filled"]
    except Exception as e:
        print(f"  holocaust: skipped ({e})")

    if not args.dry_run:
        db.commit()
    with_hours = db.execute(
        "SELECT COUNT(*) FROM places WHERE opening_hours IS NOT NULL AND opening_hours <> ''"
    ).fetchone()[0]
    print(f"Total filled this run: {total}; places with hours now: {with_hours}")


if __name__ == "__main__":
    main()
