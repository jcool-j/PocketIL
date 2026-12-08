# PocketIL

מפות אופליין ואינדקס עסקים של ישראל — 100% ללא חיבור לרשת.
Fully offline maps and business directory of Israel (Android).

PocketIL bundles all of Israel into 2-3 downloadable files:

| File | Format | Purpose |
| --- | --- | --- |
| `israel_map.pmtiles` | PMTiles (vector tiles) | Map rendering: roads, buildings, street names, parks |
| `israel_directory.db` | SQLite (FTS5 + R-Tree) | Businesses, addresses, phones. Instant text search + nearby search |
| `israel_routing.ghz` | GraphHopper/Valhalla (optional, later phase) | Offline turn-by-turn routing |

## Data sources & licenses

| Source | Use | License |
| --- | --- | --- |
| [OpenStreetMap](https://www.openstreetmap.org) (Geofabrik `israel-and-palestine`) | Map, roads, POIs | ODbL — `© OpenStreetMap contributors` |
| [Overture Maps Foundation](https://overturemaps.org) (places theme) | Businesses, phones, websites | CDLA-Permissive 2.0 |
| [data.gov.il](https://data.gov.il) | Official registries, city/street tables, opening hours of public services | Israeli open government license |
| [AllThePlaces](https://alltheplaces.xyz) | Opening hours of chain locations (Israel only) | CC0 |

The app must show an "About & licenses" screen crediting all of these.

## Repository layout

```
pipeline/                 Data pipeline (ETL) - runs monthly in GitHub Actions
  download_sources.sh     Downloads the Israel OSM extract from Geofabrik
  extract_overture.py     Pulls Israel places (name/category/phone/site/address) from Overture via DuckDB
  extract_osm_pois.py     Streams the OSM PBF and extracts POIs (pyosmium)
  build_db.py             Normalizes Israeli phone numbers, merges + dedups sources, builds israel_directory.db
  enrich_hours.py         Fills missing opening hours from AllThePlaces (CC0) and data.gov.il datasets
  analyze_coverage.py     Feasibility report: how many places have phones/websites, per category
  requirements.txt
app/                      Android app (Kotlin, MapLibre GL Native) - package io.github.jcool_j.pocketil
.github/workflows/
  update-data.yml         Monthly data refresh: runs the pipeline + Planetiler, publishes a GitHub Release
```

## Current data check (Overture release 2026-11-18.0, bbox 34.2-35.95 / 29.4-33.4)

- 269,052 places in Israel
- **229,178 with a phone number (85.2%)** — phone coverage is high across all major categories (restaurants 89%, pharmacies 95%, lawyers 98%, dentists 96%)
- 122,643 with a website

## Roadmap

1. **Data pipeline (ETL)** — extract, clean, dedup, build `israel_directory.db` + `israel_map.pmtiles` (this repo, `pipeline/`)
2. **Monthly automation** — GitHub Actions workflow publishes updated data files to Releases (`update-data.yml`)
3. **Android app (MVP)** — MapLibre map from local PMTiles, FTS5 search, direct dial, open in external navigation. No voice search for now.
4. **Later** — offline routing, community corrections ("suggest a fix")

## License

The app's source code is GPL-3.0 (see `LICENSE`): commercial use allowed, attribution required, and derivatives must share their source under the same license. The data files stay under their original sources' licenses (table above).
