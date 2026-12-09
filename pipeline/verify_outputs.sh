#!/usr/bin/env bash
# Verifies the built offline-data package before it may be published.
# Runs on every workflow execution (any branch); publishing stays gated to main.
#
# Checks:
#   dist/israel_directory.db  - opens in SQLite, quick_check passes, required
#                               tables/indexes exist (places, places_fts, places_rtree)
#   dist/israel_map.pmtiles   - non-trivial size, PMTiles v3 magic header
#   dist/israel_routing.zip   - non-trivial size, zip archive integrity (unzip -t)
#
# Env overrides: DIST_DIR (default: dist), MIN_PMTILES_BYTES / MIN_ROUTING_BYTES
# (default: 1000000; lowered by pipeline/test_pipeline_scripts.sh for fixtures)
set -euo pipefail

DIST_DIR="${DIST_DIR:-dist}"
MIN_PMTILES_BYTES="${MIN_PMTILES_BYTES:-1000000}"
MIN_ROUTING_BYTES="${MIN_ROUTING_BYTES:-1000000}"
DB="$DIST_DIR/israel_directory.db"
PMTILES="$DIST_DIR/israel_map.pmtiles"
ROUTING="$DIST_DIR/israel_routing.zip"

fail() { echo "::error::PACKAGE INTEGRITY FAILED: $1"; exit 1; }

for f in "$DB" "$PMTILES" "$ROUTING"; do
  [ -f "$f" ] || fail "$f is missing"
  [ -s "$f" ] || fail "$f is empty"
done

# --- directory db ---
qc=$(sqlite3 "$DB" "PRAGMA quick_check;")
[ "$qc" = "ok" ] || fail "sqlite quick_check on $DB returned: $qc"
for tbl in places places_fts places_rtree; do
  n=$(sqlite3 "$DB" "SELECT count(*) FROM sqlite_master WHERE name='$tbl';")
  [ "$n" = "1" ] || fail "$DB is missing required table/index '$tbl'"
done
rows=$(sqlite3 "$DB" "SELECT count(*) FROM places;")
[ "$rows" -gt 0 ] || fail "$DB places table is empty"
echo "db OK: quick_check=ok, places rows=$rows, FTS5/R-Tree present"

# --- pmtiles (v3 spec: first 7 bytes are the ASCII magic 'PMTiles') ---
magic=$(head -c 7 "$PMTILES")
[ "$magic" = "PMTiles" ] || fail "$PMTILES does not start with the PMTiles magic header"
size=$(stat -c%s "$PMTILES")
[ "$size" -gt "$MIN_PMTILES_BYTES" ] || fail "$PMTILES is only $size bytes"
echo "pmtiles OK: $size bytes, magic header present"

# --- routing zip ---
unzip -t -qq "$ROUTING" >/dev/null || fail "$ROUTING fails zip integrity (unzip -t)"
size=$(stat -c%s "$ROUTING")
[ "$size" -gt "$MIN_ROUTING_BYTES" ] || fail "$ROUTING is only $size bytes"
echo "routing zip OK: $size bytes, archive integrity verified"

echo "Package integrity: all checks passed"
