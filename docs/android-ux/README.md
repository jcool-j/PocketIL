# PocketIL Android design review

Audited 27 December 2026 from [main at 44f5511](https://github.com/jcool-j/PocketIL/tree/44f55112447b4817818f117e1d9e61024c292003). The app at this point is 0.7.4 (18), Kotlin Android Views, min SDK 26, target 35. The app uses MapLibre Native 11.13.5 with local PMTiles and glyphs, bundled SQLite with FTS5 and R-Tree, and a GraphHopper 9.1 driving graph. Keep Heebo, Hebrew RTL, PocketIL branding, the existing data credits and licenses. All reference links below are for comparison only.

### How the drafts fit together

Review `ux/integration-review` directly against `main`. It includes the following changes and their tests. The focused drafts can stay open for separate review. They do not need to land individually.

| Order | Draft and branch | Main review point |
| --- | --- | --- |
| 1 | [#13](https://github.com/jcool-j/PocketIL/pull/13) · `ux/map-shell` | Map, safe areas, controls, themes and credits |
| 2 | [#15](https://github.com/jcool-j/PocketIL/pull/15) · `ux/search-discovery` | Search, filters, sheet gestures and map state |
| 3 | [#18](https://github.com/jcool-j/PocketIL/pull/18) · `ux/place-details` | Selection, place details and unavailable fields |
| 4 | [#19](https://github.com/jcool-j/PocketIL/pull/19) · `ux/offline-directions` | Routing, steps and guidance |
| 5 | [#20](https://github.com/jcool-j/PocketIL/pull/20) · `ux/saved-places` | Saved pins, order, resizing and Back |
| 6 | [#21](https://github.com/jcool-j/PocketIL/pull/21) · `ux/offline-settings` | Local status, explicit download choices and installer feedback |
| 7 | [#22](https://github.com/jcool-j/PocketIL/pull/22) · `ux/camera-insets` | Keep both route ends in the exposed region after rotation |
| 8 | [#23](https://github.com/jcool-j/PocketIL/pull/23) · `ux/compact-actions` | Compact contact rows and the landscape saved-list controls |
| 9 | [#25](https://github.com/jcool-j/PocketIL/pull/25) · `ux/nearby-points` | Ordinary businesses before selection, layer visibility and the first map tap |
| From #13 | [#16](https://github.com/jcool-j/PocketIL/pull/16) · `ux/about-support` | Optional link in About |
| From #13 | [#17](https://github.com/jcool-j/PocketIL/pull/17) · `ux/road-hierarchy` | Road widths and colors in light and dark mode |

The cumulative branch keeps the emulator captures from all three lines of work and adapts the About test to the typed file snapshot. Destination names are isolated inside Hebrew string resources, even for mixed-script places. The independent F-Droid proposal and release automation remain outside this review.

## What was observed

- [Google Maps on Play](https://play.google.com/store/apps/details?id=com.google.android.apps.maps&hl=en) showed a phone with a turn banner above a map and a time strip below it (screens 1, 3), a place sheet with name, actions and photos (4), a saved list over a map (5), the layers sheet over search and chips (6), and expanded results (7). Screens 9–16 showed wider tablet layouts, including a narrow details pane beside the map and driving controls near the edges. The listing can vary by region and date.
- [Nearby search on Android](https://support.google.com/maps/answer/4610185?co=GENIE.Platform%3DAndroid&hl=en) shows a rounded floating search field, a horizontal strip with icon and label chips, a layers button below them, and a distinct location target near the bottom. In the 474 × 1000 help image the visible field spans about 446 × 56 px and chips are about 42 px tall. The image includes instructional highlights and an older five-tab bar. [Current Android home documentation](https://support.google.com/maps/answer/144349?co=GENIE.Platform%3DAndroid&hl=en) instead describes three tabs. Use PocketIL's three working destinations.
- [Search](https://support.google.com/maps/answer/3092445?co=GENIE.Platform%3DAndroid&hl=en), [saved places](https://support.google.com/maps/answer/3184808?co=GENIE.Platform%3DAndroid&hl=en), [directions](https://support.google.com/maps/answer/144339?co=GENIE.Platform%3DAndroid&hl=en), [navigation](https://support.google.com/maps/answer/3273406?co=GENIE.Platform%3DAndroid&hl=en), [offline maps](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid&hl=en) and [dark theme](https://support.google.com/maps/answer/10189433?co=GENIE.Platform%3DAndroid&hl=en) document interactions. Screenshots cannot establish gesture thresholds, transition curves, timing or dimensions in dp. No interactive Google Maps Android session was available. Landscape phone choices below are adaptations of the wider tablet evidence. No Google images, tiles, logos, fonts or snippets were extracted for use in the app.

### Proportions in the Play examples

The Play listings are marketing images with phone frames. For the 708 × 1258 px versions of screens 6 and 7 the screen inside the frame is approximately 448 px wide (x = 130–578). Screen 6 shows a search field about 420 × 58 px, or 94% of the screen width, a 38 px chip and a 48 px layers button below it. The sheet runs to both edges, has a 50 × 5 px grip, and a circular close affordance. Screen 7 shows the title and close above a row of filters that continues off screen, with directions, call and share below individual matches. Only the visible geometry is observed. The visual bounds do not establish the touch targets. PocketIL uses logical RTL placement, its own imagery and at least 48 dp interactive controls. A single available business layer does not need a grid of unsupported map types.

## Decision matrix

| State and reference | Starting point in PocketIL | Implementation and checks | Evidence and remaining limits |
| --- | --- | --- | --- |
| Explore · Nearby and Play 6 | Full-bleed map, 52dp floating input, tall outlined chips, stacked controls at bottom, full-width search in landscape | Retain the working tabs. Separate layers and recenter in normal space. Use compact visuals with 48dp or larger targets, narrower wide layouts and readable map credits. | The [#13 captures](images/map-home.png) use populated fictional tiles. Recenter and attribution passed. The [#25 comparison](images/nearby-points.png) checks ordinary business points. Counted symbols alone cannot verify readable text. The [road study](road-hierarchy.md) checks six cameras. |
| Search · Search Help and Play 7 | History, offline suggestions and area search exist. Only the heading drags the panel. The panel snaps instantly and spans wide viewports. | Preserve the three stages, link map selections and list state, test keyboard, scrolling, Back and repeat search after a pan. | The [#15 return trip](images/search-return.png) retained all eight IDs, height and scroll. A full city of results still needs profiling. |
| Place · Play 4 and wider details pane | A 48dp handle precedes a title and up to three rows of actions. Missing fields get placeholder rows. On a short side card actions can need vertical scrolling. | Give priority to routing and known details. Reuse the map instead of a photo. Keep phone, validated website, save, share and external directions accessible. | The [#18 wide card](images/place-wide.png) exposed all 48 dp of the external directions target. Calls and third-party navigation were not dispatched. |
| Route · Play 1 and 3, Directions and Navigation Help | Modal scrim darkens the route. Steps and actions share a scroll container. Live guidance uses a blue banner. | Leave the route legible, surface the destination, time, distance and Start action, and separate maneuver guidance from the exit control. | The [#19 trip](images/driving.png) reached simulated arrival. #22 adds checks for both ends through rotation. There is no traffic, transit, speech or alternate car route. |
| Saved and offline · Play 5, Saved and Offline Help | Local saved list, settings and first-run prompt already work. The inset host and panel header both apply status insets. | Make statuses and next actions legible, preserve explicit download approval and saved-place restoration. | See #20 and #21 below for the two-place sample, changed order, file states, download cancellation, update choices and actual Android installer. The full national package was not fetched. |
| System surfaces · Dark theme Help | Fixed light theme, map style and bars. | Respect system appearance, text scaling, directional placement, safe areas and reduced motion. | The [#13 narrow night sample](images/map-wide.png) uses 320 dp and 1.4× text. Host layouts include API 26 and 33 and up to 2× type. TalkBack and physical screens still need human review. |

## Evidence protocol

The PR-only emulator launches MainActivity on API 35 at 720 × 1280 px, 320 dpi (360 × 640 dp), then rotates it to 640 × 360 dp. The debug installer temporarily increments the version under test. Its recovery exercise uses a locally staged update. The map flow uses the existing eight-place SQLite fixture and a synthetic GPS location inside the tiny routing grid. The small [district fixture](../../app/src/test/resources/district.pmtiles) can be rebuilt with [this script](../../app/src/test/fixtures/build_map_sample.py). Its roads, blocks and parks are fictional. It is only used by tests. Such captures verify the real renderer and input paths but cannot establish performance or coverage on the full national pack.

The Actions artifact `updater-installer-evidence` contains PNGs and `layout.tsv` with measured and clipped bounds in px. Divide by its density column for dp. Check screenshots as well as rectangles, since clipping alone cannot detect another view covering a target. The additional phone run uses 360 dpi (320 × 569 dp) at 1.4× font scaling with the system in dark mode. The camera targets the same block for both runs. This is a stress test of a narrower layout, not a pixel match. The main test takes screenshots with Wi-Fi and mobile data disabled. A separate initial installer sequence tests a local debug update, including denial, cancellation, and retry. In the app, opening a data page does not request a transfer.

The host-side Robolectric suite separately renders real Views without MapLibre. Treat those component captures as distinct from emulator evidence.

The [OpenMapTiles credit guide](https://openmaptiles.org/docs/terminology/attribution/) and [OpenStreetMap copyright page](https://www.openstreetmap.org/copyright) inform the credit controls. They are independent of the Google Maps references. The rendered counts in `renderer.tsv` are snapshots of specified style layers within the viewport. They count rendered features, not distinct businesses or verified address coverage.

### Baseline

The [extended before run](https://github.com/jcool-j/PocketIL/actions/runs/52079688248) used the app code at 44f5511 with test-only changes through 9f28d73. Its [original evidence](https://github.com/jcool-j/PocketIL/actions/runs/52079688248/artifacts/17964585692) includes the offline route from a saved business and two phone sizes. At 360 × 640 dp the layers and location targets started at y = 408.5 and 472.5 dp. At 640 × 360 dp the side card obscured the native information button. Only 10 of 48 dp of the external directions action fit before scrolling. Even with system night enabled the narrower phone remained light. Changes and measurements below use that extended run as the initial baseline.

## Integration boundaries

- Build and test on feature branches and draft PRs only. The Android workflow runs a debug build on branch pushes and additionally the installer and map on PRs. Its release job requires a push to main. The data and private signing workflows are separate. No signing, version bump, tag or publication is part of this review.
- Retain the behavior verified in [#8](https://github.com/jcool-j/PocketIL/pull/8), [#9](https://github.com/jcool-j/PocketIL/pull/9), [#10](https://github.com/jcool-j/PocketIL/pull/10) and [#11](https://github.com/jcool-j/PocketIL/pull/11). [#12](https://github.com/jcool-j/PocketIL/pull/12) is a separate F-Droid draft with changes in MainActivity and SettingsPanel. Reconcile its flavor-specific updater boundaries before combining the work.
- Baseline Gradle 8.10.2, JDK 17, SDK 35 ran 123 JVM tests, 121 passed and two DirectoryDbDeviceTest variants skipped because the Android SQLite native library is unavailable on the host. The independent database integrity, FTS, R-Tree and category checks and two publication-transaction tests passed.

## Map home · draft [#13](https://github.com/jcool-j/PocketIL/pull/13)

The [API 35 run at 8817a91](https://github.com/jcool-j/PocketIL/actions/runs/52081102841) passed the debug build, cold installer recovery and both emulator samples. The release job was skipped. [Full captures and measured bounds](https://github.com/jcool-j/PocketIL/actions/runs/52081102841/artifacts/17964334624) include Wi-Fi and mobile data disabled during map use, a mock location, the offline shortcut, layer toggle, recenter, search, saving, selection, rotation, GraphHopper preview and entering/exiting guidance. The host suite reported 129 passes and the same two Android native skips.

![Left to right, original and revised home, then original and revised layer chooser](images/map-home.png)

| Measurement | Original | 8817a91 | Reference and decision |
| --- | --- | --- | --- |
| Search at 360 × 640 dp | 336 × 52 dp, editor could take focus at startup | 336 × 52 dp, map initially focused, 48 dp PocketIL offline shortcut | 93.3% of width against about 94% on Play 6. The logo opens existing data options. |
| Layers and recenter | Stacked at y = 408.5 and 472.5 dp | Separated at y = 144 and 480.5 dp. Both have 52 dp targets. | Layers below categories as on Nearby. A row is used when height runs short. |
| 640 × 360 dp | Search extended across the display | 294 dp RTL column | Wider Play examples reserve space for the map. The phone column is a local adaptation. |
| Native map information | 21 dp. The side card covered it at x = 611–632 dp. | 48 dp. Now at x = 316–364 dp. A real tap opened both source credits with the card still present. | URL-backed [MapLibre sources](https://github.com/maplibre/maplibre-native/blob/android-v11.13.5/src/mbgl/style/conversion/source.cpp) may lack embedded attribution. The dialog retains native entries and supplements missing ones. |

![Original and revised side card, then the native attribution check and 320 dp wide-axis night sample](images/map-wide.png)

The first row compares the side card on the same phone. The second row shows the attribution test and the narrow phone rotated to 569 × 320 dp with night mode and 1.4× text. At this stage the side card still clipped the external action before scrolling. #18 addresses that measurement. Some street labels were reported by the renderer but could not be read in the PNGs. This sample lacks a motorway. The separate controlled-road sample below compares the warm hierarchy from #17 for [issue #14](https://github.com/jcool-j/PocketIL/issues/14). The first search test selected a top result and did not establish behavior after a pan, pinch and long scroll.

## Search and returning from a result · draft [#15](https://github.com/jcool-j/PocketIL/pull/15)

The [API 35 run at 17ecb81](https://github.com/jcool-j/PocketIL/actions/runs/52114651554) passed the installer, both offline activities and the debug build. [Originals, layout.tsv and search-state.tsv](https://github.com/jcool-j/PocketIL/actions/runs/52114651554/artifacts/17978382372) accompany the contact sheets. The 54 focused host tests included API 26 and 33 gestures. The more extensive Back check below addresses an untested path on #13. It does not establish an earlier loss of state.

![Original and revised suggestions, then original and revised docked results, left to right](images/search-compare.png)

Like Play 7 the full view places filters below the title, with horizontal overflow and separate Close and Back actions. The shorter view leaves more map exposed and omits the extra filter row. PocketIL shows distance and local address data with a direct path to business actions. A recorded schedule is not a live availability check. Filters narrow the matches already returned by the directory. The distance origin switches to the visible area center on a local area search. Compare the two-result fit above. In a separate intermediate build a native bounds fit left 193 px of vertical camera offset after recentering. With a level map the fit now adjusts the projected center without persisting the padding. The test checks the actual GPS position in display pixels.

![Hebrew input, keyboard dismissed, map moved, area search, expanded, phone filter](images/search-flow.png)

| API 35 interaction at 360 × 640 dp | Measured result |
| --- | --- |
| Commit תל אביב through the focused Android input connection with the keyboard visible, then press Back | The keyboard closed. Eight matches and eight rendered result IDs, sheet height 236.5 dp. The test does not tap individual IME letters. |
| Two injected pointers, then a one-finger pan | Zoom 14.798 → 13.882, same dock and matches. A fresh area search became available. |
| Tap חפש באזור הזה and expand by dragging a row | Eight nearby matches at unchanged zoom. New height 280 dp, then 476 dp expanded. |
| Filter to businesses with a telephone number | Four rows matched rendered IDs 1, 3, 4, 6. Clearing the filter restored eight. |
| Fling, tap a later row, press system Back | Same text, eight IDs, expanded height 476 dp, scroll offset 166.5 dp before and after. The center returned within 2 m and zoom remained 13.882. |

![Before opening a later row, the selected business and the actual state after Back](images/search-return.png)

![640 × 360 dp results beside the map](images/search-wide.png)

The 294 dp right column is the phone's adaptation of the wider layouts. A separate place change addresses the space taken by the old action stack and the visibility of the selected marker. Long-list timing and city-scale pin density on a complete data pack still require device validation.

## Business and place selection · draft [#18](https://github.com/jcool-j/PocketIL/pull/18)

The [API 35 run at f68bf04](https://github.com/jcool-j/PocketIL/actions/runs/52149017557) passed the offline map interactions, staged installer and build. [Full-size evidence](https://github.com/jcool-j/PocketIL/actions/runs/52149017557/artifacts/17991309071) includes a real pin tap, saved place, later scrolled row and details. Robolectric covered API 26 and 33, including an unavailable saved list, a business without contact details, identical category and name, long bilingual text, expansion through the accessibility action, and a side card in a landscape activity.

![Left to right, opening a place before and after, expanded before and after](images/place-actions.png)

Play 4 puts save, share and close alongside the name, with directions prominent below. The portrait overlay now begins at y = 442.5 dp for the pictured two-line name. Its three 48 dp header targets move actions out of two long rows and make room for the local map. The area above the card shows a selected marker after choosing a result. Tapping the title exposes known data, including the address and listed hours pictured above. A phone row continues below the fold and is scrollable. Tapping Call opens a dialer. The sheet shows neither photos nor a live opening status. A narrow or enlarged-type layout keeps the labeled grid.

![An actual pin tap, a scrolled result and a saved selection](images/place-selection.png)

The rendered red marker has an inner dot and a white outline above the other search pins. Back after the direct pin restored the dock and zoom. The later result test returned to all eight IDs and the same 952 px height and 504 px scroll offset. Fling distance varies between runs. Each assertion compares the offsets within a single run.

![Original and revised landscape place card](images/place-wide.png)

The 640 × 360 dp RTL card occupies 256 dp on the right, inspired by the wider pane in Play 10. At this size, external directions went from 10 visible dp of a 48 dp target to the full 110 × 48 dp target. A fit check and a real tap on the map attribution control passed. Neither a third-party navigation activity nor an outbound call was launched.

## Route preview and driving · draft [#19](https://github.com/jcool-j/PocketIL/pull/19)

The [API 35 run at 302ae29](https://github.com/jcool-j/PocketIL/actions/runs/52149963802) passed the installer, debug build and synthetic trip. [Original route states](https://github.com/jcool-j/PocketIL/actions/runs/52149963802/artifacts/17992113136) include a 77.8 second offline flow from MainActivity. On the host 21 checks passed, including steps, clear versus dismiss, unavailable GPS or data, retry, long instructions and large fonts.

![Left to right, route before, revised summary and driving steps](images/route-preview.png)

The earlier summary darkened the entire route. The revised panel starts at y = 464.5 dp on a 360 × 640 dp phone. The close control begins at y = 480.5 dp, up from 321.5 dp on the previous layout. Dragging the map leaves the preview open. The overview control frames the route again. Opening steps creates the rows on demand. Back collapses the list. Dismissal keeps the line and the details button reopens the same trip. The chosen destination, route and time come from PocketIL's existing offline car graph. The endpoint marks the road where the router actually ends the trip.

Play 1 and 3 show a dark teal instruction banner, a physical turn direction, time and distance near the bottom and a way to return to the current location. [Android guidance help](https://support.google.com/maps/answer/3273406?co=GENIE.Platform%3DAndroid&hl=en) covers starting, GPS search and exit. [Google’s 2026 update](https://blog.google/products-and-platforms/products/maps/ask-maps-immersive-navigation/) discusses the wider route context. The uncluttered summary and right-side phone preview are local design choices. The offline graph provides no live traffic, 3D lane guidance or route alternatives.

![Earlier guidance, new guidance, manual pan with recenter and simulated arrival](images/driving.png)

On the emulator, guidance survived a real pan and the 48 dp recenter action restored camera follow. The emulator advanced via three synthetic GPS coordinates on the test grid. The arrival message replaced the old estimates and tapping the 76.5 × 48 dp exit button cleared the line and endpoint. This does not verify driving on a real road, phone sensors, a full national graph or distracting environments.

A manual review of the initial landscape capture found a problem missed by the original assertion. The destination was visible, but the start of the line crossed behind the right-hand card after a rapid Back and rotation. The camera follow-up checks **both** ends, including after returning to portrait.

## Optional support · draft [#16](https://github.com/jcool-j/PocketIL/pull/16)

The owner chose the wording and placement. PocketIL keeps the invitation inside Settings → About, below the community links and above the existing credits. The coffee icon uses the app's own resource. There is no new map entry, pop-up or change to data access.

![About before, after and with enlarged dark text](images/about-support.png)

These are host renders of the real panel. Left and middle are 360 × 640 dp. Right is 320 × 568 dp with 1.6× type and night mode. Host checks cover the exact copy, a 48 dp or taller button, a missing browser and a refused launch.

![Settings and About on the API 35 emulator](images/about-native.png)

In the [emulator run](https://github.com/jcool-j/PocketIL/actions/runs/52115133883/artifacts/17978308072), the test opened Settings, scrolled to אודות PocketIL and tapped תמיכה בפרויקט. Android instrumentation intercepted the browsable VIEW intent for `https://buymeacoffee.com/pocketil` with a browser selector before dispatch. No website, payment screen or donation was initiated. The left Settings screenshot predates the file summary in #21.

## Reading major roads · draft [#17](https://github.com/jcool-j/PocketIL/pull/17)

[Issue #14](https://github.com/jcool-j/PocketIL/issues/14) remains open for visual review. See the [road samples and method](road-hierarchy.md). The Play driving examples show a strongly legible path over a quieter base. They do not specify a road classification palette. PocketIL restores its orange motorways and trunks and yellow primary roads, while retaining the new surroundings, route contrast and night mode. A separate width for primary roads adds a second cue.

| Day | Night |
| --- | --- |
| ![Pale and warm day road samples](images/roads-light.png) | ![Pale and warm night road samples](images/roads-dark.png) |

In each pair the left side is the [earlier #13 style](https://github.com/jcool-j/PocketIL/actions/runs/52113860980/artifacts/17978536465) and the right side is the [#17 revision](https://github.com/jcool-j/PocketIL/actions/runs/52114858676/artifacts/17978667509). Top to bottom, zoom 9.5, 12.5 and 15.5. Each camera saw all five major classes. The measured fill colors for motorway and primary produce ΔE76 of 8.3 → 24.4 by day and 10.4 → 30.6 by night. These are color differences on a fictional grid. Real interchanges, individual color vision and glare still need human assessment.

## Saved places · draft [#20](https://github.com/jcool-j/PocketIL/pull/20)

Play 5 shows a list over pinned locations with a sort control near the rows. In the 708 × 1258 px poster, the inner phone is about 448 px wide and the map occupies about 300 px above the list. PocketIL keeps one on-device list. On the 360 × 640 dp phone the panel starts 236.5 dp below the status inset. The user can switch between distance and newest-first, expand the list, tap a row or pin and return to the same order. The sort button is 86 × 48 dp in distance mode. The map credit keeps its full 48 dp target. Local removal still asks for confirmation.

![Earlier Saved page, split by distance, expanded by save order, then return from landscape](images/saved-places.png)

The earlier #19 sample contains one saved record. The revised sample uses two to make the change in order visible. The [API 35 test](https://github.com/jcool-j/PocketIL/actions/runs/52184787897/artifacts/18007160140) matched two rendered teal pins to the saved IDs and selected the correct business with a map tap after rotating back to portrait. Back returned to the saved list with newest-first order intact. Host tests separately exercise a longer list, scroll offset, errors and canceling removal. Reordering never rewrites the local file.

![Same 640 × 360 dp phone after Back and rotation, clipped header above, corrected right pane below](images/saved-wide.png)

The [earlier frame](https://github.com/jcool-j/PocketIL/actions/runs/52151978492/artifacts/17993616106) exposed only 12.5 dp of the header target after expanding, pressing Back and rotating. The overlay now measures the saved pane against the new window before laying out its children. The right pane occupies 320 dp, both pins are visible on the left and the Back target is 48 × 48 dp. The list scrolls when more rows extend below it. The test harness also targets the visible center of rotated controls, so the expansion tap cannot inadvertently hit Sort a second time.

## Offline status and installation · draft [#21](https://github.com/jcool-j/PocketIL/pull/21)

[Android Offline Maps help](https://support.google.com/maps/answer/6291838?co=GENIE.Platform%3DAndroid&hl=en) documents downloads, updates and managing stored data. PocketIL uses one local package. It has no region selection or cloud account. The welcome panel can scroll in a short window. The two choices lead to an explicit download confirmation or local file management. The settings row reports local files and keeps the Android app update separate.

![Welcome, Settings, installed files, earlier view left and revised view right](images/offline-settings.png)

The left column comes from [#20](https://github.com/jcool-j/PocketIL/actions/runs/52184787897/artifacts/18007160140). The right column and next three states use the [#21 UI as tested in #22](https://github.com/jcool-j/PocketIL/actions/runs/52185577483/artifacts/18005289492). The 360 × 640 dp emulator first has no files. With fixtures installed, a 7,613 byte map and 81,920 byte directory now read 7.4 and 80 KB. Previously each rounded to zero MB. The routing indicator checks the existing properties marker. File presence neither guarantees integrity nor establishes that the package is current. The settings snapshot does not alter the storage, update or recovery path.

![First-run confirmation, missing files and the staged APK waiting for installation](images/offline-choices.png)

The script cancels the data download. A staged, local debug APK then tests permission denial, cancellation and retry through the system installer. The version increase from 18 to 19 in test captures is specific to this disposable emulator. A race in an [earlier run](https://github.com/jcool-j/PocketIL/actions/runs/52185570555/artifacts/18006472528) showed the installer still closing when the test attempted another cold start. The script now waits for the Settings retry row after Cancel before stopping the app.

[UpdateConsentTest](../../app/src/test/java/io/github/jcool_j/pocketil/ui/UpdateConsentTest.kt) taps the Settings row on the host with release lookup and file operations isolated. A silent check offers no dialog. Cancel makes zero transfer attempts. A changed universal APK requires new consent. An exact device asset is selected directly. The fake transfer fails before any network or installer action, exercising retry feedback. The existing parser tests separately verify supported ABI order and validated metadata. The production updater, file selection and atomic pack swap sources are unchanged. Physical ARM devices and a production download were not exercised.

## Route bounds after rotation · draft [#22](https://github.com/jcool-j/PocketIL/pull/22)

![Above, first route preview after rotation with the start clipped. Below, revised view including both ends](images/route-rotation.png)

The earlier [#19 capture](https://github.com/jcool-j/PocketIL/actions/runs/52149963802/artifacts/17992113136) and [#22 camera check](https://github.com/jcool-j/PocketIL/actions/runs/52185577483/artifacts/18005289492) use the same 640 × 360 dp phone. A small change in synthetic GPS origin between runs changes trip distance. In the revised preview, the start of the blue route and the red destination both fit left of the card. At zero tilt the camera now applies the insets at the requested zoom, pixel ratio and bearing, avoiding a stale projection mid-transition. Tilted fits continue to use MapLibre. The app coalesces duplicate fit requests in the same frame.

| State | GPS origin in dp | Route endpoint in dp | Zoom |
| --- | --- | --- | --- |
| Portrait | 327.9, 110.7 | 32.0, 363.0 | 15.180 |
| Landscape | 287.9, 62.9 | 32.0, 281.1 | 14.970 |
| Return to portrait | 327.9, 110.7 | 32.0, 363.0 | 15.180 |

The measured positions in `route-bounds.tsv` are relative to the full MapView. The check repeats after each screenshot. In landscape the 320 dp right pane leaves about 32 dp between the GPS fix and its edge. A separate movement test verifies following the mock GPS fix again after a pan during navigation.

## Compact actions · draft [#23](https://github.com/jcool-j/PocketIL/pull/23)

The place example on Play 4 puts the primary actions together under the name. PocketIL keeps this grouping. A review of the [#22 measurements](https://github.com/jcool-j/PocketIL/actions/runs/52185577483/artifacts/18005289492) showed a different concern below the actions. Opening the title exposed only 38.5 dp of a 57.5 dp phone row. The call button was already reachable, but reading the number required a scroll.

![Same card on the 360 × 640 dp phone, earlier view left and revised phone row on the right](images/contact-fit.png)

The [#23 check](https://github.com/jcool-j/PocketIL/actions/runs/52186174149/artifacts/18006533741) records the entire 328 × 52 dp phone row at y = 559.5–611.5 dp. The route action stays at y = 398–446 dp. The map, title, font sizes and available sheet height do not change. Longer content can still grow and scroll.

![Landscape saved list scrolled to the second row and the confirmation before cancellation](images/saved-cancel.png)

In the short RTL pane the second remove control initially exposes 21 dp. A one-finger scroll now has an explicit test. It uncovers the entire 48 × 48 dp target at y = 202–250 dp. Tapping it opens the confirmation. Back cancels it and the test verifies both saved IDs, their order and both pins. No call or removal was made.

## Ordinary business markers · draft [#25](https://github.com/jcool-j/PocketIL/pull/25)

The [Nearby reference](https://support.google.com/maps/answer/4610185?co=GENIE.Platform%3DAndroid&hl=en) and Play 5 show recognizable points in the exposed map region. In PocketIL's [first integrated run](https://github.com/jcool-j/PocketIL/actions/runs/52187079489/artifacts/18006354337), toggling the layer changed the data source, but the native map frames at zoom 15.8 showed the same background colors at the eight fixture coordinates. The renderer reported one major and six minor street labels, eight business labels and zero individual marker icons. The first point-selection test used to permit an initial coordinate tap to create a highlight before testing a second tap. That did not establish that a new user could see a business.

The revised layer draws small, category-colored points underneath the existing Maki artwork. Point radii interpolate from 3 dp at zoom 12 to 7 dp at zoom 18. The layer uses the same clustered source and excludes cluster features. Search, saved and selected marks keep their own sizes, colors and placement. This does not require another data query or a separate Android view per point. Individual dots cannot convey a category by themselves. The place card continues to give the category when recorded.

![Normal width by day, then the 320 dp wide night phone, each before and after](images/nearby-points.png)

![Before and after at 17.5, then the first selection in daylight and on the narrow phone at night](images/first-marker.png)

The comparison pairs [#23](https://github.com/jcool-j/PocketIL/actions/runs/52186174149/artifacts/18006533741) with [#25](https://github.com/jcool-j/PocketIL/actions/runs/52196791986/artifacts/18010956839) at the same positions. Both use the earlier cool road style. The cumulative app includes #17’s warm roads. On both phone layouts, the first five unobscured fixture centers changed from background pixels to their category colors at zoom 15.8. The test checks the actual IDs before any tap and again after switching the layer off and on. At zoom 17.5 the first direct tap opened סופר דוד (ID 2) with less than a meter of camera movement and the same zoom. At night, tapping the center at zoom 15.8 opened סופר פארם תל אביב (ID 1) and Back cleared the selection.

The [first attempt](https://github.com/jcool-j/PocketIL/actions/runs/52188298608/artifacts/18007805934) stopped during installer cancellation before the map opened. The scoped branch now uses #21’s check for the retry control in Settings, already present in the cumulative build.

The [next run](https://github.com/jcool-j/PocketIL/actions/runs/52195558469/artifacts/18011300137) passed installation and the first tap in both themes. Its new Back check caught a stale red highlight after dismissing the card. The [original integration](https://github.com/jcool-j/PocketIL/actions/runs/52187079489/artifacts/18006354337) already had one selection in `home_wide` after Close. Only a return to a list cleared the selection. The card now clears its own highlight on dismissal without emptying the business source. Both the landscape Close target and the compact night Back action must leave the original business visible and no selection.

![First tap on the night map, the stale selection after Back, then the same Back action with the fix](images/marker-back.png)

The renderer still needs a check of street labels and category artwork on real devices. Counts alone do not establish readable text or the effect of adding circles in dense areas.

## Integrated review checks

![Robolectric screens at 1× and 2× type for Settings, route summary and waiting for GPS](images/text-scale.png)

These are host-side renders of the actual Android Views in a 360 × 640 dp test window. Settings, route summary and waiting for GPS appear from left to right. The bottom row uses 2× type. The white background replaces the map in these component tests. At 2× the route actions stack, and some settings and secondary actions need scrolling. The [accessibility test](../../app/src/test/java/io/github/jcool_j/pocketil/ui/AccessibilityAuditTest.kt) found no missing labels or undersized measured clickable views on those components, the empty saved state or the bottom bar. Measured bounds alone do not check overlap, reachability, focus order or TalkBack announcements.

### Reproduction and limits

From the repository root with JDK 17, Gradle 8.10.2 and Android SDK 35, the local debug checks used these commands.

```sh
python3 app/src/test/fixtures/verify_fixture.py
python3 -m unittest discover -s ci/android -p 'test_publish_app_latest.py'
gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
```

The cumulative host run had 175 passes across 44 suites, zero failures and two skipped Android-native SQLite variants. The independent SQLite fixture, both simulated publication tests, debug APKs for arm64-v8a, armeabi-v7a and universal, and the instrumentation APK passed. The debug manifests report PocketIL 0.7.4 (18), min SDK 26, target 35 and MainActivity. Each ARM variant contains MapLibre and bundled SQLite for its own ABI. The universal debug APK contains those libraries for arm64-v8a, armeabi-v7a, x86 and x86_64. Android Lint reported 0 errors and 34 warnings. The warning set includes gesture accessibility checks and pre-existing resource and dependency notices. No release task was run.

For the entire Android sequence, inspect the cumulative PR's `updater-smoke` job and download `updater-installer-evidence` from that run. The test driver is [updater-installer-smoke.sh](../../ci/android/updater-installer-smoke.sh). It requires an isolated, disposable emulator because it stages fixture files, sets mock GPS coordinates, changes display and network settings and installs two local debug APKs. The Android app is entered through MainActivity. The evidence files cover four areas.

- `installer.txt` and first-run, confirmation and cancellation screenshots.
- `map-flow.txt`, `compact-flow.txt`, composed UI screenshots and the measured rectangles in `layout.tsv`.
- `search-state.tsv` before and after a scrolled selection, plus map feature counts in `renderer.tsv`. Source feature counts can contain tile duplicates. Compare `initial.png` with `map.png`, and `compact_marker.png` with `compact_return.png`. Compare the `native_*.png` map frames to the Android screenshots before making a claim about visible labels.
- `route-bounds.tsv`, route, steps, guidance, recenter and arrival states, plus the six controlled road screenshots and two appearance-specific measurement tables.

The build configuration, updater and pack swap logic match the main revision used here. No live donation, production update download, physical trip, full Israel package, interactive Google Maps session or hardware performance benchmark was used. Before a public rollout, inspect real map labels and dense junctions with the national package, check TalkBack and large text on a small phone and confirm a real ARM device's installation flow. The current release workflow runs on a qualifying push to main. Its signing and publication steps are outside this review.
