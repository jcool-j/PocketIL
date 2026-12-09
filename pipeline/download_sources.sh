#!/usr/bin/env bash
# Downloads the Israel OSM extract. Overture Maps is streamed over HTTPS by
# extract_overture.py (no download needed). data.gov.il sources are pulled
# directly by their CKAN APIs when integrated.
#
# Geofabrik briefly refuses connections while it rotates the daily extract
# (observed 2026-12-09: curl exit 7 on two CI runs, seconds before the file's
# Last-Modified changed). A single curl turns that into a failed run, so this
# script retries with backoff and fails loudly as a SOURCE failure, which the
# workflow surfaces distinctly from a data-processing failure.
#
# Env overrides (used by pipeline/test_pipeline_scripts.sh):
#   GEOFABRIK_URL        source URL          (default: the real extract)
#   OUT                  output path         (default: data/israel-and-palestine-latest.osm.pbf)
#   MIN_PBF_BYTES        size sanity floor   (default: 100000000, real extract is ~122 MB)
#   MAX_ATTEMPTS         download attempts   (default: 5)
#   BACKOFF_BASE_SECONDS sleep multiplier    (default: 30 -> waits 30/60/90/120 s)
set -euo pipefail

GEOFABRIK_URL="${GEOFABRIK_URL:-https://download.geofabrik.de/asia/israel-and-palestine-latest.osm.pbf}"
OUT="${OUT:-data/israel-and-palestine-latest.osm.pbf}"
MIN_PBF_BYTES="${MIN_PBF_BYTES:-100000000}"
MAX_ATTEMPTS="${MAX_ATTEMPTS:-5}"
BACKOFF_BASE_SECONDS="${BACKOFF_BASE_SECONDS:-30}"

mkdir -p "$(dirname "$OUT")"

rc=0
for i in $(seq 1 "$MAX_ATTEMPTS"); do
  echo "Geofabrik download attempt $i/$MAX_ATTEMPTS from $GEOFABRIK_URL"
  # --retry covers HTTP 5xx/408/429 inside one attempt; -C - resumes a partial
  # file left by a previous attempt; the loop covers connection-level failures
  # (curl exit 6/7/28), which --retry alone does not always retry.
  rc=0
  curl -fL -C - --connect-timeout 30 \
      --retry 3 --retry-delay 5 --retry-all-errors \
      --speed-limit 10240 --speed-time 60 \
      -o "$OUT" "$GEOFABRIK_URL" || rc=$?
  if [ "$rc" -eq 0 ]; then
    break
  fi
  echo "::warning::Geofabrik download attempt $i/$MAX_ATTEMPTS failed (curl exit $rc)"
  if [ "$i" -lt "$MAX_ATTEMPTS" ]; then
    wait_s=$(( i * BACKOFF_BASE_SECONDS ))
    echo "Retrying in ${wait_s}s..."
    sleep "$wait_s"
  fi
done

if [ "$rc" -ne 0 ]; then
  echo "::error::SOURCE DOWNLOAD FAILED: could not download $GEOFABRIK_URL after $MAX_ATTEMPTS attempts (last curl exit $rc). This is a source/download failure, not a data-processing failure; the data release is left untouched."
  exit "$rc"
fi

# Guard against a truncated or error-page body being treated as the extract.
size=$(stat -c%s "$OUT")
if [ "$size" -lt "$MIN_PBF_BYTES" ]; then
  echo "::error::SOURCE DOWNLOAD FAILED: $OUT is only $size bytes (< $MIN_PBF_BYTES). The source file is partial or invalid; the data release is left untouched."
  exit 1
fi

ls -la "$(dirname "$OUT")"
echo "Source download OK: $OUT ($size bytes)"
