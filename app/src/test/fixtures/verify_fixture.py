#!/usr/bin/env python3
"""CI check for app/src/test/resources/israel_directory_fixture.db.

The fixture backs DirectoryDbDeviceTest (Robolectric). On a clean CI runner
the Android device-fidelity assertions can self-skip when the bundled SQLite
native library cannot load on the host JVM, so this script independently
proves the fixture itself is well-formed and answers the three query shapes
DirectoryDb relies on (FTS5 search, R-Tree proximity, category filter),
using the same schema the pipeline produces (pipeline/build_db.py).

Exits non-zero on any failure so the workflow fails.

Usage: python3 verify_fixture.py [path/to/israel_directory_fixture.db]
"""
import os
import sqlite3
import sys

DEFAULT_PATH = os.path.join(os.path.dirname(__file__), "..", "resources",
                            "israel_directory_fixture.db")

REQUIRED_TABLES = ["places", "places_fts", "places_rtree"]
# Central Tel Aviv, the anchor point DirectoryDbDeviceTest queries around.
TLV_LAT, TLV_LON = 32.0809, 34.7806
BOX = 0.01  # ~1 km


def main() -> int:
    path = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_PATH
    if not os.path.exists(path):
        print(f"FAIL: fixture not found: {path}")
        return 1
    db = sqlite3.connect(f"file:{path}?mode=ro", uri=True)
    failures = []

    integrity = db.execute("PRAGMA integrity_check").fetchone()[0]
    if integrity != "ok":
        failures.append(f"integrity_check: {integrity}")

    tables = {r[0] for r in db.execute(
        "SELECT name FROM sqlite_master WHERE type IN ('table')")}
    for t in REQUIRED_TABLES:
        if t not in tables:
            failures.append(f"missing table: {t}")

    count = db.execute("SELECT count(*) FROM places").fetchone()[0]
    if count < 5:
        failures.append(f"too few fixture rows: {count}")

    fts_hits = db.execute(
        "SELECT count(*) FROM places_fts WHERE places_fts MATCH '\"סופר\"*'"
    ).fetchone()[0]
    if fts_hits < 1:
        failures.append("FTS5 prefix search for 'סופר' returned no rows")

    rtree_hits = db.execute(
        "SELECT count(*) FROM places_rtree "
        "WHERE max_lat >= ? AND min_lat <= ? AND max_lon >= ? AND min_lon <= ?",
        (TLV_LAT - BOX, TLV_LAT + BOX, TLV_LON - BOX, TLV_LON + BOX),
    ).fetchone()[0]
    if rtree_hits < 1:
        failures.append("R-Tree box query around Tel Aviv returned no rows")

    cat_hits = db.execute(
        "SELECT count(*) FROM places_rtree r JOIN places p ON p.id = r.id "
        "WHERE r.max_lat >= ? AND r.min_lat <= ? AND r.max_lon >= ? AND r.min_lon <= ? "
        "AND p.category IN ('restaurant')",
        (TLV_LAT - BOX, TLV_LAT + BOX, TLV_LON - BOX, TLV_LON + BOX),
    ).fetchone()[0]
    if cat_hits < 1:
        failures.append("restaurant category query returned no rows")

    db.close()
    if failures:
        for f in failures:
            print(f"FAIL: {f}")
        return 1
    print(f"OK: {path} integrity=ok places={count} fts={fts_hits} "
          f"rtree={rtree_hits} restaurant={cat_hits}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
