# Offline data, attribution and distribution review

PocketIL and the [transit tools](https://github.com/jcool-j/pocketil-transit) use [GPL-3.0 for source code](../LICENSE). Imported data, fonts and other bundled resources retain their own terms. This review grants no new rights.

## What goes into each file

| Output | Inputs and credit | Limits to show users |
| --- | --- | --- |
| `israel_map.pmtiles` | Planetiler uses the [Geofabrik extract](https://download.geofabrik.de/asia/israel-and-palestine.html). Credit [© OpenStreetMap contributors](https://www.openstreetmap.org/copyright) under ODbL and [© OpenMapTiles](https://openmaptiles.org/docs/terminology/attribution/) for the CC BY 4.0 schema. | Keep the map information control accessible and preserve any additional tile credits. |
| Car graph and separate pedestrian graph | GraphHopper builds both from the Geofabrik OSM extract. Retain OpenStreetMap credit and ODbL terms with each graph. | A mapped path can omit local obstacles. Pedestrian routing depends on the graph supplied with the transit package. |
| `israel_directory.db` | OSM places and address tags, [Overture Maps Foundation Places](https://docs.overturemaps.org/attribution/#places), and the hours sources below. The pipeline normalizes and merges records. | Distinguish tagged addresses from interpolated estimates. Neither guarantees a precise entrance or nationwide coverage. |
| Opening hours | OSM `opening_hours`, [AllThePlaces](https://alltheplaces.xyz/) downloads under CC0, and optionally reviewed [data.gov.il datasets](https://data.gov.il/he/terms-of-use). [The enrichment script](../pipeline/enrich_hours.py) lists the resource IDs. | A missing match means unknown hours. Published hours can change, especially on holidays. Use the phone number when available to confirm. |
| Transit timetable, fares, geometry and derived ZIPs | Helpers fetch the Ministry of Transport's daily GTFS. PocketIL imports a locally prepared ZIP. | Redistribution permission remains unresolved. Keep real feeds and derived packages local, including schedule-only updates. Never put them in repositories, public downloads, CI artifacts, logs or reports. Use synthetic examples. |

The default enrichment command uses AllThePlaces for Israeli records. Government resources require a separate `--reviewed-gov-resource UUID` for each reviewed entry. No government resource has been approved by this change. The optional `opening_hours_source` column records the source of new values independently of the business listing. An empty source on a legacy row means provenance is unknown. Do not infer opening status from a missing or ambiguous match.

## Before distributing data

1. Record each build's source date, version, provider list, input digests, tool versions and applicable notices. [The data workflow](../.github/workflows/update-data.yml) selects changing inputs, including automatic Planetiler downloads. Inspect the actual auxiliary inputs for each build.
2. Preserve [map attribution](https://osmfoundation.org/wiki/Licence/Attribution_Guidelines) and check [ODbL sections 4.2–4.6](https://opendatacommons.org/licenses/odbl/1-0/) for database credits, share-alike, compatibility and access obligations on each derivative, including the merged directory. Review the distribution bundle separately from the app.
3. The [Overture extractor](../pipeline/extract_overture.py) drops individual provider details. Check the exact release before packaging. Providers include [CDLA-Permissive 2.0](https://cdla.dev/permissive-2-0/) contributors, Foursquare under Apache 2.0 and AllThePlaces under CC0. Make the CDLA agreement available with covered data. For applicable Foursquare records preserve the full [Foursquare notice](https://opensource.foursquare.com/places-notice-txt/), [Apache license](https://www.apache.org/licenses/LICENSE-2.0) and change notices. The links here do not replace those files.
4. Check the terms attached to each government dataset at retrieval. Specific terms override the [portal default](https://data.gov.il/he/terms-of-use). Credit the publishers, avoid implying endorsement and exclude records with unresolved rights. The portal terms do not establish permission for the separate Ministry feed.
5. Retain the [Heebo and Noto Sans font credits](../app/src/main/assets/fonts/FONTS-LICENSES.md), [Heebo OFL](../app/src/main/assets/fonts/OFL-Heebo.txt), [Maki marker notice](../app/src/main/res/raw/map_icons_license.txt) and [Material Icons license](https://github.com/google/material-design-icons/blob/master/LICENSE). Check the [bundled Noto license](../app/src/main/assets/fonts/OFL-Noto.txt) against the [upstream glyph project](https://github.com/openmaptiles/fonts/blob/master/noto-sans/LICENSE) when changing fonts. Review **הגדרות ← אודות PocketIL** and the map information control offline.
6. Check the APK and JAR for third-party notices, including [MapLibre Native](https://github.com/maplibre/maplibre-native/blob/main/LICENSE.md) under BSD 2-Clause, [GraphHopper](https://github.com/graphhopper/graphhopper) and [SQLite JDBC](https://github.com/xerial/sqlite-jdbc) under Apache 2.0.

## Dependency review

The desktop helper and the app’s JVM tests use [Xerial SQLite JDBC 3.54.1.0](https://github.com/xerial/sqlite-jdbc/releases/tag/3.54.1.0). The Android app uses AndroidX bundled SQLite 2.7.1. Test the driver through the packaged CLI on each OS and through directory searches with FTS5 and R-Tree. Retain the JDBC license texts in shaded JARs.

GraphHopper stays at 9.1 to keep reading existing graph files. A replacement needs both graph builders, car and pedestrian fixtures, and a migration check with the current installed format. Keep MapLibre 11.13.5 and the Android build stack unchanged for this comparison. Validate upgrades separately against style reload, offline tile loading, ABI size and the supported Android API range. This review covers compatibility and notices. It does not certify all transitive dependencies.

## Local corrections and diagnostics

Expand a business card and choose **תיקון פרטי המקום**. Review the place name, issue, optional note and optional directory address. The address defaults to off. Cancel at preview to discard the draft. Saving asks the Android document picker for local storage. The draft stays in memory until the picker returns and can be lost on activity recreation. Free text may contain sensitive information, so review before saving and before sharing manually.

Settings offers a separate **שמירת דוח אבחון מקומי** file with app and Android versions, low-RAM classification, installed components and search index flags. The separate crash export accepts only app frames and line numbers. Neither file contains raw exceptions, search terms, location history, contacts, credentials or transit data.

Future options include a private maintainer inbox, a public issue with redacted reproduction steps or the provider’s correction form. Each requires owner approval and a deliberate user action. Never forward automatically.

## Future arrival estimates

Design only. Keep schedules available offline. Require written access, display, attribution, caching and retention terms before adding a provider. Keep live requests disabled by default. Explain what leaves the phone and use the minimum requested stop or service identifiers. Keep location, saved places and trip history on device.

For a compatible feed, match the published trip ID, service date in Asia/Jerusalem, stop and sequence against the active timetable. Handle repeated stops, overnight runs, holiday exceptions, cancellations and skipped stops. Reject ambiguous matches and incompatible or expired schedules. Show the provider, observation time and a separate prediction label. For GTFS Realtime use [trip update semantics](https://gtfs.org/documentation/realtime/feed-entities/trip-updates/) and the [freshness guidance](https://gtfs.org/documentation/realtime/realtime-best-practices/). Fall back to labelled schedule times on stale or unavailable observations. On disable or timetable change, stop requests and discard predictions.

## IzzyOnDroid readiness

**Read-only review, January 2027. No submission.** The [inclusion policy](https://izzyondroid.org/docs/general/AppInclusionPolicy/) flags generated application code as a likely reason for rejection. These branches include AI-assisted code. Preserve that provenance and reassess eligibility before considering a request.

- [PocketIL](../app/src/main/AndroidManifest.xml) uses `io.github.jcool_j.pocketil`. Explain internet access, location foreground service, notifications, vibration and installer permission. Automatic update checks query metadata. Before distribution through IzzyOnDroid, review the [manual updater](../app/src/main/java/io/github/jcool_j/pocketil/data/AppUpdater.kt) for a separate, easy-to-decline opt-in explaining that direct APK downloads bypass repository checks.
- The Android helper uses `io.github.jcool_j.pocketil.transittool`. Its source manifest requests internet access. Review it separately with its own approved release signer. A differently signed debug installation needs a reinstall of the helper only. The desktop JAR is outside Android repository scope.
- Neither branch includes a complete Fastlane listing. Prepare original short and full descriptions, icon and synthetic screenshots. Verify merged manifests, third-party components and network behavior using the [on-device review checklist](https://izzyondroid.org/contributing/NewAppInclusions/).
- Check each final APK against the [30 MB inclusion limit](https://izzyondroid.org/contributing/NewAppInclusions/), release certificate, increasing version code and absence of debug or test-only flags. Plan versioned, source-matched tagged assets and a [reproducible build check](https://izzyondroid.org/about/security/ReproducibleBuilds/). Rolling download links alone cannot establish which source produced a particular binary. This review leaves signing and distribution unchanged.

Local debug APK measurements were 24.4 MB for arm64, 20.8 MB for armeabi-v7a and 64.3 MB for the universal build (decimal units). Debug builds cannot serve as release evidence. Check the final signed artifact independently if the owner later approves one.
