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

- Run `gradle :app:testDebugUnitTest` using Java 17, SDK 35 and Gradle 8.10.2. For local real-package checks set `REAL_PACK` to a private extracted folder and `REAL_PACK_ZIP` to its original ZIP. `POCKETIL_PRIVATE_TEST_PACK` and `POCKETIL_PRIVATE_TEST_PIN` enable the extra host reader test using that folder and a file holding its locally trusted manifest digest. Never commit those inputs or retain them in artifacts.
- Run the manual transit device workflow on this branch with a reviewed helper commit. Check the feed label. A synthetic fallback validates the software only. No device files, raw logs, packages or APKs should be uploaded. The emulator receives the inputs privately and both exporters must pass the same importer. The interaction test supplies a test clock, place and simulated fixes. Home and a notification change do not prove hardware GPS or vibration.
- The current pack format accepts at most 99 days between coverage endpoints. The official daily file typically covers about one month. An estimate uses saved regular weekdays, without extending the published dates or verifying a fare.

## Physical Android acceptance record

Use a phone with the release app, a normal saved place and existing map data. Only proceed with a separately approved, privately delivered build whose signing certificate matches the release. Do not uninstall or clear storage. Record the phone model, Android version, battery restrictions, elapsed times and outcomes. Keep the record free of raw timetables, route screenshots and personal locations.

1. Record the installed version, saved item and map availability. Upgrade in place. Check that the saved place, map, search and driving directions still work. Before importing, check that the transit action is absent.
2. On the phone, run the helper. Interrupt it during timetable creation, reopen and retry. Repeat during ZIP creation. Confirm progress resumes or rebuilds and that the prior completed export remains intact. Record time, free space and final file size. Save to Downloads. Separately build a package with the desktop JAR.
3. Import the phone ZIP via Settings. Reimport it. Try a deliberately truncated **copy**. The last working package must still route. Install a different dated package and use **חזרה לחבילה הקודמת**. Verify the coverage dates switch back. A retained package that fails verification must never replace a good one.
4. Allow precise location and notifications, enable vibration and disable Do Not Disturb for the baseline. Keep GPS enabled and turn off mobile data and Wi-Fi. From an address and from a business check the optional transit button. Pick a journey with two different lines. Verify route colors, direction and number, walking, waiting and boarding. Tap **התחלת ניווט**. The summary must give way to the live card without clearing the map.
5. As a passenger, press Home, lock the phone for at least ten minutes and travel through a boarding or transfer. Confirm live step changes with the screen off, one vibration pattern for each alighting instruction and no repeats from nearby fixes. Unlock and tap the notification. Check that the card matches it and that the next ride has its own alert. Repeat under normal battery settings. Note missing or delayed steps separately.
6. Safely test a deviation exceeding 2.5 km and a second deviation at least 90 seconds later. Check for a new route each time and no repeated recalculation within 90 seconds. End the trip during a recalculation. Verify the notification disappears and no delayed result reopens the trip.
7. With a legitimately expired local package, verify the expiration date and stale warning, no verified price, and a working Start button. Restore the current package. Repeat a short run with notifications denied to check the explanation and foreground card.

## Known limitations

Old generations remain on disk and may each occupy roughly 200 MB. Walking transfers between stops are estimated from straight-line distances. Barriers, unsafe crossings and accessibility constraints may make a connection impractical. Both improvements are deferred. Guidance uses the timetable and location fixes, without live vehicle delays. Process death or force-stop ends guidance. No Ministry feed or derived package may be redistributed while permission is unresolved.
