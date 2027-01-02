# PocketIL

מפות אופליין ואינדקס עסקים של ישראל — 100% ללא חיבור לרשת.
Fully offline maps and business directory of Israel (Android).

PocketIL uses three data files for offline maps, business search, and driving directions. Download them over an internet connection, or import an existing data pack in the app.

## הורדה | Download

[האתר הרשמי: הורדת PocketIL, חבילת הנתונים ומדריך התקנה לאנדרואיד](https://pocketil.pages.dev/).  
[Official website: download PocketIL, get the offline data pack, and see Android installation instructions](https://pocketil.pages.dev/).

הקישורים תמיד מובילים לגרסה העדכנית ביותר (מהדורת `app-latest`).
The links below always point to the latest release (`app-latest`).

| גרסה | למי זה מתאים |
| --- | --- |
| [הורדה — arm64 (64-bit)](https://github.com/jcool-j/PocketIL/releases/download/app-latest/app-arm64-v8a-release.apk) | רוב הטלפונים מ-2016 ואילך — מומלץ |
| [הורדה — universal](https://github.com/jcool-j/PocketIL/releases/download/app-latest/app-universal-release.apk) | עובד על כל מכשיר, קובץ גדול יותר — אם לא בטוחים, קחו את זה |
| [הורדה — 32-bit (armeabi-v7a)](https://github.com/jcool-j/PocketIL/releases/download/app-latest/app-armeabi-v7a-release.apk) | מכשירים ישנים מאוד בלבד |

## תחבורה ציבורית (אופציונלי) | Public transit (optional)

ניווט בתחבורה ציבורית בתוך האפליקציה דורש חבילת נתונים נפרדת שנבנית מקובץ הפתוח של משרד התחבורה. התכונה בתוך האפליקציה עוד לא שוחררה בגרסה ציבורית. את החבילה בונים פעם אחת, בכל אחד משני הכלים שב-[pocketil-transit](https://github.com/jcool-j/pocketil-transit). הקבצים בקישורים למטה נבנים מהמקור הזה, חתומים במפתח היעודי של כלי העזר (SHA-256: `42f26bf6d4567ecb9b264ce34e1017d9a06cb7701775ef27190e82b312a7f883`), וגרסתם 1.2.0:

- **תוכנה למחשב** (Windows, macOS, לינוקס; דורשת Java 17): [הורדה ישירה של pocketil-transit-tool.jar](https://github.com/jcool-j/pocketil-transit/releases/download/tool-latest/pocketil-transit-tool.jar) · [עמוד ההורדות](https://github.com/jcool-j/pocketil-transit/releases/tag/tool-latest). מורידה את הנתונים, בונה את החבילה ופותחת תיקייה לייבוא.
- **אפליקציית אנדרואיד נפרדת**: בונה את החבילה על הטלפון ושומרת קובץ ZIP. [הורדה ישירה של pocketil-transit-tool.apk](https://github.com/jcool-j/pocketil-transit/releases/download/tool-latest/pocketil-transit-tool.apk).

אחרי שיש קובץ: שומרים אותו בטלפון. ייבוא החבילה בתוך PocketIL (הגדרות ← ניווט ותחבורה ציבורית ← ייבוא חבילת תחבורה מקובץ) עוד לא יצא בגרסה ציבורית.

Public transit routing needs one extra pack, built locally from the Ministry of Transport's open feed. Build it with either tool in [pocketil-transit](https://github.com/jcool-j/pocketil-transit): the desktop tool ([jar](https://github.com/jcool-j/pocketil-transit/releases/download/tool-latest/pocketil-transit-tool.jar), Java 17) or the standalone Android app. Importing the pack inside PocketIL is not part of a public release yet.

| File | Format | Purpose |
| --- | --- | --- |
| `israel_map.pmtiles` | PMTiles (vector tiles) | Map rendering: roads, buildings, street names, parks |
| `israel_directory.db` | SQLite (FTS5 + R-Tree) | Businesses, addresses, phones. Instant text search + nearby search |
| `israel_routing.zip` | GraphHopper 9.1 graph (car, CH + turn costs) | Offline in-app turn-by-turn routing with Hebrew instructions |

## ממשק וניווט | Interface and navigation

שיפורי הממשק והניווט בגרסה 0.6.0:

- חיפוש לפי שם עסק, כתובת או טלפון. כשיש מיקום זמין, תוצאות קרובות מקבלות עדיפות. הקטגוריות מוצגות בעברית.
- ניווט נהיגה בתוך האפליקציה באמצעות נתוני האופליין: הוראות בעברית, מרחק וזמן משוער, וחישוב מסלול מחדש אם סוטים ממנו. נדרשים נתוני ניווט מותקנים והרשאת מיקום.
- מסך כניסה ראשון להורדה או לייבוא קבצים. ההורדה לא מתחילה בלי אישור.
- תצוגת RTL, לשונית מקומות שמורים, והגדרות שמותאמות גם למסכים רחבים.

Version 0.6.0 adds Hebrew category labels, nearby search, in-app offline driving guidance, an opt-in first-run download or import, and a layout for wider screens.

## Data sources & licenses

| Source | Use | License |
| --- | --- | --- |
| [OpenStreetMap](https://www.openstreetmap.org) (Geofabrik `israel-and-palestine`) | Map, roads, POIs | ODbL — `© OpenStreetMap contributors` |
| [Overture Maps Foundation](https://overturemaps.org) (places theme) | Businesses, phones, websites | CDLA-Permissive 2.0 |
| [data.gov.il](https://data.gov.il) | Official registries, city/street tables, opening hours of public services | Israeli open government license |
| [AllThePlaces](https://alltheplaces.xyz) | Opening hours of chain locations (Israel only) | CC0 |

See Settings → About for data-source credits and licenses.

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
  routing/                Maven project (temurin 17, graphhopper-core 9.1) - builds israel_routing.zip from the Geofabrik PBF
app/                      Android app (Kotlin, MapLibre GL Native) - package io.github.jcool_j.pocketil
.github/workflows/
  update-data.yml         Monthly data refresh: runs the pipeline + Planetiler, publishes a GitHub Release
```

## Current data check (Overture release 2026-11-18.0, bbox 34.2-35.95 / 29.4-33.4)

- 269,052 places in Israel
- **229,178 with a phone number (85.2%)** — phone coverage is high across all major categories (restaurants 89%, pharmacies 95%, lawyers 98%, dentists 96%)
- 122,643 with a website

## Roadmap

1. **Data pipeline (ETL)** — extract, clean, dedup, build `israel_directory.db` + `israel_map.pmtiles` + `israel_routing.zip` (this repo, `pipeline/`)
2. **Monthly automation** — GitHub Actions workflow publishes updated data files to Releases (`update-data.yml`)
3. **Android app** — MapLibre map from local PMTiles, FTS5 search, GPS-ordered nearby results, place sheet with dial/website, in-app offline turn-by-turn routing (GraphHopper, Hebrew instructions). No voice search for now.
4. **Later** — community corrections ("suggest a fix"), dark mode

## License

The app's source code is GPL-3.0 (see `LICENSE`): commercial use allowed, attribution required, and derivatives must share their source under the same license. The data files stay under their original sources' licenses (table above).
