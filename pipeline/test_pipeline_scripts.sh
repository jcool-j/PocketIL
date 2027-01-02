#!/usr/bin/env bash
# Local regression tests for download_sources.sh and verify_outputs.sh.
# Uses a throwaway local HTTP server; never touches the network or real sources.
# Run: bash pipeline/test_pipeline_scripts.sh
set -uo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
trap 'kill $SERVER_PID 2>/dev/null; rm -rf "$TMP"' EXIT
PASS=0; FAIL=0

ok()   { PASS=$((PASS+1)); echo "PASS: $1"; }
bad()  { FAIL=$((FAIL+1)); echo "FAIL: $1"; }

# --- flaky test server: 500 on the first N requests for /file, then 200 ---
cat > "$TMP/server.py" <<'PY'
import http.server, sys
port = int(sys.argv[1]); fail_times = int(sys.argv[2]); body_bytes = int(sys.argv[3])
hits = {"n": 0}
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        hits["n"] += 1
        if hits["n"] <= fail_times:
            self.send_response(500); self.end_headers(); return
        self.send_response(200)
        self.send_header("Content-Length", str(body_bytes))
        self.end_headers()
        self.wfile.write(b"x" * body_bytes)
    def log_message(self, *a): pass
http.server.HTTPServer(("127.0.0.1", port), H).serve_forever()
PY

PORT=18097
python3 "$TMP/server.py" $PORT 0 5000 &  # always-OK server, 5000-byte body
SERVER_PID=$!
sleep 1

# T1: happy path against a working source
if GEOFABRIK_URL="http://127.0.0.1:$PORT/file" OUT="$TMP/t1.pbf" MIN_PBF_BYTES=1000 \
   MAX_ATTEMPTS=2 BACKOFF_BASE_SECONDS=0 bash "$HERE/download_sources.sh" >"$TMP/t1.log" 2>&1 \
   && [ "$(stat -c%s "$TMP/t1.pbf")" = "5000" ]; then
  ok "download succeeds against a healthy source"
else bad "download succeeds against a healthy source"; cat "$TMP/t1.log"; fi
kill $SERVER_PID 2>/dev/null

# T2: flaky source (2x HTTP 500, then OK) succeeds via retries
python3 "$TMP/server.py" $PORT 2 5000 &
SERVER_PID=$!
sleep 1
if GEOFABRIK_URL="http://127.0.0.1:$PORT/file" OUT="$TMP/t2.pbf" MIN_PBF_BYTES=1000 \
   MAX_ATTEMPTS=3 BACKOFF_BASE_SECONDS=0 bash "$HERE/download_sources.sh" >"$TMP/t2.log" 2>&1 \
   && [ "$(stat -c%s "$TMP/t2.pbf")" = "5000" ]; then
  ok "retries recover from transient source failures (500,500 -> 200)"
else bad "retries recover from transient source failures"; cat "$TMP/t2.log"; fi
kill $SERVER_PID 2>/dev/null

# T3: dead source (connection refused) fails after MAX_ATTEMPTS with a SOURCE error
if GEOFABRIK_URL="http://127.0.0.1:1/file" OUT="$TMP/t3.pbf" MIN_PBF_BYTES=1000 \
   MAX_ATTEMPTS=3 BACKOFF_BASE_SECONDS=0 bash "$HERE/download_sources.sh" >"$TMP/t3.log" 2>&1; then
  bad "dead source must fail"
else
  attempts=$(grep -c "^Geofabrik download attempt" "$TMP/t3.log" || true)
  if [ "$attempts" = "3" ] && grep -q "SOURCE DOWNLOAD FAILED" "$TMP/t3.log"; then
    ok "dead source fails after exactly MAX_ATTEMPTS with a clear SOURCE error"
  else bad "dead source attempt count/message (attempts=$attempts)"; cat "$TMP/t3.log"; fi
fi

# T4: truncated/invalid source body is rejected
python3 "$TMP/server.py" $PORT 0 50 &  # body smaller than MIN_PBF_BYTES
SERVER_PID=$!
sleep 1
if GEOFABRIK_URL="http://127.0.0.1:$PORT/file" OUT="$TMP/t4.pbf" MIN_PBF_BYTES=1000 \
   MAX_ATTEMPTS=1 BACKOFF_BASE_SECONDS=0 bash "$HERE/download_sources.sh" >"$TMP/t4.log" 2>&1; then
  bad "undersized source file must be rejected"
else
  if grep -q "partial or invalid" "$TMP/t4.log"; then
    ok "undersized source file rejected as partial/invalid"
  else bad "undersized source rejection message"; cat "$TMP/t4.log"; fi
fi
kill $SERVER_PID 2>/dev/null

# --- verify_outputs.sh fixtures ---
FIX="$TMP/dist"; mkdir -p "$FIX"
sqlite3 "$FIX/israel_directory.db" <<'SQL'
CREATE TABLE places (id INTEGER PRIMARY KEY, name TEXT NOT NULL, category TEXT,
  city TEXT, street TEXT, house_number TEXT, phone TEXT, phone_secondary TEXT,
  opening_hours TEXT, source TEXT, lat REAL NOT NULL, lon REAL NOT NULL);
CREATE VIRTUAL TABLE places_rtree USING rtree(id, min_lat, max_lat, min_lon, max_lon);
CREATE VIRTUAL TABLE places_fts USING fts5(name, category, city, street, phone,
  content='places', content_rowid='id');
INSERT INTO places (name, lat, lon) VALUES ('test', 32.0, 34.8);
SQL
printf 'PMTiles\x03' > "$FIX/israel_map.pmtiles"; head -c 2000000 /dev/zero >> "$FIX/israel_map.pmtiles"
mkdir -p "$TMP/routing"; echo x > "$TMP/routing/f"; (cd "$TMP/routing" && zip -q "$FIX/israel_routing.zip" f)

VFY="DIST_DIR=$FIX MIN_PMTILES_BYTES=100 MIN_ROUTING_BYTES=100"

# T5: valid package passes
if env $VFY bash "$HERE/verify_outputs.sh" >"$TMP/t5.log" 2>&1; then
  ok "verify_outputs accepts a valid package"
else bad "verify_outputs accepts a valid package"; cat "$TMP/t5.log"; fi

# T6: db missing a required table is rejected
sqlite3 "$FIX/israel_directory.db" "DROP TABLE places_fts;"
if env $VFY bash "$HERE/verify_outputs.sh" >"$TMP/t6.log" 2>&1; then
  bad "db without places_fts must be rejected"
else
  if grep -q "places_fts" "$TMP/t6.log"; then ok "db without places_fts rejected"
  else bad "places_fts rejection message"; cat "$TMP/t6.log"; fi
fi

# T7: bad pmtiles magic is rejected
printf 'XXXXXXX' | dd of="$FIX/israel_map.pmtiles" bs=1 count=7 conv=notrunc 2>/dev/null
if env $VFY bash "$HERE/verify_outputs.sh" >"$TMP/t7.log" 2>&1; then
  bad "pmtiles with bad magic must be rejected"
else ok "pmtiles with bad magic rejected"; fi

# T8: corrupt routing zip is rejected
printf 'not a zip' > "$FIX/israel_routing.zip"
if env $VFY bash "$HERE/verify_outputs.sh" >"$TMP/t8.log" 2>&1; then
  bad "corrupt routing zip must be rejected"
else ok "corrupt routing zip rejected"; fi

# T9: empty db (quick_check ok but zero rows) is rejected
sqlite3 "$FIX/israel_directory.db" "CREATE VIRTUAL TABLE places_fts USING fts5(name, category, city, street, phone, content='places', content_rowid='id'); DELETE FROM places;"
printf 'PMTiles\x03' | dd of="$FIX/israel_map.pmtiles" bs=1 count=7 conv=notrunc 2>/dev/null
rm -f "$FIX/israel_routing.zip"; (cd "$TMP/routing" && zip -q "$FIX/israel_routing.zip" f)
if env $VFY bash "$HERE/verify_outputs.sh" >"$TMP/t9.log" 2>&1; then
  bad "empty places table must be rejected"
else ok "empty places table rejected"; fi

if python3 -m unittest discover -s "$HERE" -p 'test_build_db_websites.py'; then
  ok "directory website import, dedup and indexes"
else
  bad "directory website import, dedup and indexes"
fi

if python3 -m unittest discover -s "$HERE" -p 'test_address_points.py'; then
  ok "mapped addresses, bounded interpolation, FTS and interrupted builds"
else
  bad "mapped addresses, bounded interpolation, FTS and interrupted builds"
fi

if python3 -m unittest discover -s "$HERE" -p 'test_opening_hours.py'; then
  ok "opening hours source gates, branch matching and provenance"
else
  bad "opening hours source gates, branch matching and provenance"
fi

echo
echo "passed=$PASS failed=$FAIL"
[ "$FAIL" = "0" ]
