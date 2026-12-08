#!/usr/bin/env bash
# Downloads the Israel OSM extract. Overture Maps is streamed over HTTPS by
# extract_overture.py (no download needed). data.gov.il sources are pulled
# directly by their CKAN APIs when integrated.
set -euo pipefail
mkdir -p data
curl -L -C - -o data/israel-and-palestine-latest.osm.pbf \
  https://download.geofabrik.de/asia/israel-and-palestine-latest.osm.pbf
ls -la data/
