# PocketIL 0.9.0 review candidate (code 21)

This source branch adds optional offline transit to a business or address card. It retains the existing app ID, car routing, map and directory formats, and update channel. Public 0.8.0 remains code 20. No release approval is implied.

## טיוטה למשתמשים

- אפשר להוסיף ניווט בתחבורה ציבורית בלי לשנות את המפה או את נתוני הנהיגה. מכינים קובץ ZIP בכלי לאנדרואיד או למחשב ומייבאים אותו בהגדרות.
- בכרטיס המקום בוחרים תחבורה ציבורית. קטעי ההליכה מסומנים בירוק מקווקו והנסיעות בסגול. בכל נסיעה מופיעים הקו והכיוון.
- במהלך הניווט מוצגות הוראות הליכה, המתנה, נסיעה וירידה. כדי לראות את ההוראות ברקע יש לאפשר התראות.
- אם פג תוקף החבילה מופיעים התאריך ואזהרה. הזמנים מבוססים על יום דומה בלוח הישן והתעריפים אינם מאומתים.
- לאחר החלפת חבילה אפשר לבדוק ולהפעיל מחדש את הקודמת.

## Before any publication

Keep this branch separate until the owner approves release. The existing app workflow only signs and publishes on a push to main. It verifies the signing certificate and runs an upgrade smoke test. **Merging is a publication action.** Do not use it to test a build. No key should be extracted for testing. An authorized private, release-signed upgrade test using the existing signer is still required. Review helper signing separately. Existing tool downloads predate this work. Replace the preview notice only when both approved downloads have been checked against their actual source commits.

## Reproducible checks

- Run `gradle :app:testDebugUnitTest` using Java 17, SDK 35 and Gradle 8.10.2. For local real-package checks set `REAL_PACK` to a private extracted folder, `REAL_PACK_ZIP` to its original ZIP and `REAL_SCHEDULE_ZIP` to a compatible schedule update. `POCKETIL_PRIVATE_TEST_PACK` and `POCKETIL_PRIVATE_TEST_PIN` enable the extra host reader test using that folder and a file holding its locally trusted manifest digest. Never commit those inputs or retain them in artifacts.
- Run the manual transit device workflow on this branch with a reviewed helper commit. Check the feed label. A synthetic fallback validates the software only. No device files, raw logs, packages or APKs should be uploaded. The emulator receives the inputs privately and both exporters must pass the same importer. The interaction test supplies a test clock, place and simulated fixes. Home and a notification change do not prove hardware GPS or vibration.
- The current pack format accepts at most 99 days between coverage endpoints. The official daily file typically covers about one month. An estimate uses saved regular weekdays, without extending the published dates or verifying a fare.

### Map and transit storage checks

The existing map ZIP and the three individual assets remain supported. SHA-256 digests from a single published data release identify its compatible components. The app verifies the local map and directory before reuse. A legacy installation or a combined ZIP lacks a trusted routing ZIP digest, so the first component update fetches the car graph once. Later updates compare the ZIP digest and a fingerprint of the installed graph. Releases without component digests require a complete set. The transaction includes the component record and release version. A failed operation restores the originals. A damaged recovery record stops the operation for inspection. After a successful commit there is no user-selectable older map.

To exercise the real map migration locally, set `POCKETIL_MAP_FIXTURE` to a private directory holding the published `israel_data_pack.zip`, `israel_routing.zip` and a `hashes` file in sha256sum format with all four asset digests from that release. The host test stages the existing ZIP, expects one graph fetch via the local fixture and checks that a second update requests nothing. Synthetic tests cover replacement of a single changed component, corrupt archives, failed swaps and interrupted recovery.

Keep a full transit ZIP for first install and recovery. For a schedule refresh use **עדכון לוחות זמנים בלבד** on Android or the desktop CLI with `--base` pointing to the full ZIP. A compact update requires the active graph to match the manifest. A mismatch leaves the installed package in place. The installer shares unchanged graph files using hard links where available and copies them otherwise. A PocketIL export always includes the graph. The manifest protects integrity. Check the source independently before importing.

The storage panel shows map, directory, car routing, active transit, rollback, older generations and free space. Shared bytes are counted once when the filesystem exposes file identities. Cleanup is explicit, checks both retained versions and refuses a conflicting operation. Reimporting a valid full ZIP can repair a corrupt copy of the same generation. Its damaged files and abandoned import directories remain until explicit cleanup. A first interrupted import permits cleanup of its temporary directory even before a package is installed. Removing all transit data is a separate action. Neither operation changes saved places.

### Local information

Nearby departures cover up to 12 stops within 1 km, with up to ten scheduled boardings per stop in the next 90 minutes. Distances on this list are straight-line distances. Expired times are labelled as estimates. Recent trips are off by default. Opting in stores up to ten destinations and line summaries on Start, omitting GPS tracks and origins. Tapping an entry replans from the current location. Turning the option off clears the list.

The Android document picker requests local files. Favorites backups are unencrypted JSON, limited to 4 MiB and 10,000 places. The import checks the file before confirmation and preserves existing places on duplicate IDs. A failed write leaves the previous favorites file intact. Backups exclude trip history and Home or Work assignments. Removing a shortcut keeps the saved place. Exporting crash information writes only application stack frame names and line numbers to a user-selected file.

## Physical Android acceptance record

Use a phone with the release app, a normal saved place and existing map data. Only proceed with a separately approved, privately delivered build whose signing certificate matches the release. Do not uninstall or clear storage. Record the phone model, Android version, battery restrictions, elapsed times and outcomes. Keep the record free of raw timetables, route screenshots and personal locations.

1. Record the installed version, saved item and map availability. Upgrade in place. Check that the saved place, map, search and driving directions still work. Before importing, check that the transit action is absent.
2. On the phone, run the helper. Interrupt it during timetable creation, reopen and retry. Repeat during ZIP creation. Confirm progress resumes or rebuilds and that the prior completed export remains intact. Record time, free space and final file size. Save to Downloads. Separately build a package with the desktop JAR.
3. Import the phone ZIP via Settings. Reimport it. Try a deliberately truncated **copy**. The last working package must still route. Install a different dated package and use **חזרה לחבילה הקודמת**. Verify the coverage dates switch back. A retained package that fails verification must never replace a good one.
4. Allow precise location and notifications, enable vibration and disable Do Not Disturb for the baseline. Keep GPS enabled and turn off mobile data and Wi-Fi. From an address and from a business check the optional transit button. Pick a journey with two different lines. Verify route colors, direction and number, walking, waiting and boarding. Tap **התחלת ניווט**. The summary must give way to the live card without clearing the map.
5. As a passenger, press Home, lock the phone for at least ten minutes and travel through a boarding or transfer. Confirm live step changes with the screen off, one vibration pattern for each alighting instruction and no repeats from nearby fixes. Unlock and tap the notification. Check that the card matches it and that the next ride has its own alert. Repeat under normal battery settings. Note missing or delayed steps separately.
6. Safely test a deviation exceeding 2.5 km and a second deviation at least 90 seconds later. Check for a new route each time and no repeated recalculation within 90 seconds. End the trip during a recalculation. Verify the notification disappears and no delayed result reopens the trip.
7. With a legitimately expired local package, verify the expiration date and stale warning, no verified price, and a working Start button. Restore the current package. Repeat a short run with notifications denied to check the explanation and foreground card.
8. Import the compact schedule from both tools, then a mismatched update. Confirm refusal leaves routing intact. Import a third distinct full package. Check the storage breakdown, cancel cleanup, then confirm it. Verify that rollback works and both retained packages still plan. Try cleanup during route calculation and check that it cannot remove a package in use.
9. Check nearby departures at a known station. Start a trip before and after opting in to history. Reopen it, then turn history off and check it clears. Save a place, assign Home or Work and use the local file picker to back up favorites. Cancel a restore, then confirm a merge. Confirm that existing edits survive. Review a sanitized crash export locally.
10. With sufficient free space, check a map update from an existing install. Verify the component notice, cancel before starting, then install an approved data set. Confirm the map renders, search returns results and a driving route still works. On a disposable test installation only, interrupt an update and confirm recovery on relaunch.

## Known limitations

Helpers supply candidate pairs within 120 m. PocketIL checks the selected directions against the pedestrian graph. Paths with a snap over 35 m, a walk over 1 km or no connection are excluded. After 24 refinement rounds only verified interchanges are eligible. This can miss a feasible trip. Map omissions, stop placement and accessibility constraints may still affect the walk. Guidance uses published times and location fixes without live vehicle delays. Process death or force-stop ends guidance. Do not redistribute Ministry feeds or derived packages while permission is unresolved.
