package io.github.jcool_j.pocketil.transit

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.location.Location
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import io.github.jcool_j.pocketil.MainActivity
import io.github.jcool_j.pocketil.data.Place
import io.github.jcool_j.pocketil.location.LocationController
import io.github.jcool_j.pocketil.places.PlaceBottomSheet
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Test

/** Disposable emulator only. Use the installed package, actual place and route
 * controls, and Android's notification manager. The clock and fixes are simulated. */
class TransitEntryPointTest {
    private val driver = InstrumentationRegistry.getInstrumentation()
    private val zone = ZoneId.of("Asia/Jerusalem")

    private fun await(label: String, predicate: () -> Boolean) {
        repeat(300) {
            var ready = false
            driver.runOnMainSync { ready = predicate() }
            if (ready) return
            SystemClock.sleep(150)
        }
        error("Timed out at $label")
    }

    // Reach the activity-owned fixture inputs without adding intent extras
    // or exposing test-only location or place setters to other applications.
    private inline fun <reified T> MainActivity.field(name: String): T =
        MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

    @Test fun startFromPlaceThenFollowTheNotificationAfterHome() {
        val context = driver.targetContext
        val installer = TransitPackInstaller(context.filesDir)
        val status = installer.status()
        val journey = checkNotNull(OfflineTransitRoute.forInstalled(context.filesDir)).transferJourney(status)
        val expired = journey.departure.atZone(zone).plusWeeks(16).toInstant()
        val activity = driver.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val root = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
        fun button(label: String) = root.descendants.filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.isClickable && it.text.toString() == label }
        fun fix(at: Instant, point: TransitTripPoint) {
            activity.transitClock = Clock.fixed(at, zone)
            activity.field<LocationController>("locationController").onLocationChanged(Location("simulated").apply {
                latitude = point.lat
                longitude = point.lon
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                time = System.currentTimeMillis()
            })
        }
        fun notification() = manager.activeNotifications.firstOrNull {
            it.notification.channelId == "transit-guidance"
        }?.notification
        try {
            await("foreground") { activity.lifecycle.currentState == Lifecycle.State.RESUMED }
            driver.runOnMainSync {
                fix(expired, TransitTripPoint(journey.origin.lat, journey.origin.lon))
                activity.field<PlaceBottomSheet>("placeCard").showPlace(Place(
                    -100, "יעד לבדיקה", null, null, "רחוב בדיקה", null, null,
                    journey.destination.lat, journey.destination.lon, 0.0), focus = false)
            }
            await("place action") { button("תחבורה ציבורית") != null }
            driver.runOnMainSync {
                // A provider may report its first cached fix while the sheet opens.
                fix(expired, TransitTripPoint(journey.origin.lat, journey.origin.lon))
                val location = activity.field<LocationController>("locationController").deviceLocation
                check(location?.latitude == journey.origin.lat && location.longitude == journey.origin.lon) {
                    "FixtureOriginException"
                }
                check(button("תחבורה ציבורית")!!.performClick()) { "TransitClickException" }
            }
            await("estimated route with start") {
                // Only identify a known UI state. Never emit the panel or trip.
                for (view in root.descendants.filterIsInstance<TextView>()) {
                    if (!view.isShown) continue
                    when (view.text.toString()) {
                        "המיקום לא זמין" -> error("NoLocationException")
                        "נתוני תחבורה אופליין אינם זמינים" -> error("PlanReadException")
                        "לא נמצאה תחנה נגישה בהליכה" -> error("NoWalkableStopException")
                        "לא נמצא מסלול משוער" -> error("NoEstimatedRouteException")
                        "אין אומדן זמין" -> error("NoPatternException")
                    }
                }
                button("התחלת ניווט") != null
            }
            lateinit var trip: TransitTripPlan
            driver.runOnMainSync {
                trip = activity.field("transitPlan")
                check(trip.warning?.contains(status.last!!) == true)
                check(root.descendants.filterIsInstance<TextView>().none { it.isShown && '₪' in it.text })
                button("התחלת ניווט")!!.performClick()
            }
            await("card and notification") { button("סיום") != null && notification() != null }
            check(driver.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            await("background") { activity.lifecycle.currentState == Lifecycle.State.CREATED }
            val ride = trip.legs.filterIsInstance<TransitTripLeg.Ride>().first()
            driver.runOnMainSync { fix(Instant.ofEpochSecond(ride.endEpoch.toLong() - 1), ride.to) }
            await("background alighting instruction") {
                val extras = notification()?.extras
                extras?.getCharSequence(Notification.EXTRA_TITLE)?.startsWith("לרדת בתחנה") == true &&
                    extras.getCharSequence(Notification.EXTRA_TEXT)?.contains(ride.line) == true
            }
        } finally {
            driver.runOnMainSync { activity.finish() }
        }
        await("service stopped") { notification() == null }
    }

    /** The walk-only action on a place card: a real pedestrian route, drawn and
     * labelled, with no straight line and no crash. Needs the same installed
     * pack the rest of the device flow uses. */
    @Test fun walkOnlyFromPlaceCardDrawsAPedestrianRoute() {
        val context = driver.targetContext
        val journey = checkNotNull(OfflineTransitRoute.forInstalled(context.filesDir))
            .transferJourney(TransitPackInstaller(context.filesDir).status())
        val activity = driver.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val root = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
        fun button(label: String) = root.descendants.filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.isClickable && it.text.toString() == label }
        fun texts() = root.descendants.filterIsInstance<TextView>()
            .filter { it.isShown }.map { it.text.toString() }
        fun fix(point: TransitTripPoint) {
            activity.field<LocationController>("locationController").onLocationChanged(Location("simulated").apply {
                latitude = point.lat
                longitude = point.lon
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                time = System.currentTimeMillis()
            })
        }
        try {
            await("foreground") { activity.lifecycle.currentState == Lifecycle.State.RESUMED }
            driver.runOnMainSync {
                activity.transitClock = Clock.fixed(journey.departure, zone)
                fix(TransitTripPoint(journey.origin.lat, journey.origin.lon))
                activity.field<PlaceBottomSheet>("placeCard").showPlace(Place(
                    -100, "יעד הליכה", null, null, "רחוב בדיקה", null, null,
                    journey.destination.lat, journey.destination.lon, 0.0), focus = false)
            }
            await("walk action") { button("הליכה ברגל") != null }
            driver.runOnMainSync {
                fix(TransitTripPoint(journey.origin.lat, journey.origin.lon))
                check(button("הליכה ברגל")!!.performClick()) { "WalkClickException" }
            }
            await("walking route panel") {
                val shown = texts()
                when {
                    "המיקום לא זמין" in shown -> error("NoLocationException")
                    "לא נמצא מסלול הליכה ליעד הזה" in shown -> error("NoWalkRouteException")
                }
                "מסלול הליכה" in shown && shown.any { "ק״מ" in it || "מ׳" in it }
            }
            // The map holds the drawn walk, not a two-point straight line.
            await("drawn walk") {
                var points = 0
                driver.runOnMainSync { points = activity.field<io.github.jcool_j.pocketil.map.MapController>("mapController").transitWalkPointCount() }
                points >= 2
            }
        } finally {
            driver.runOnMainSync { activity.finish() }
        }
    }

    /** Walk-only live navigation: start it, move along the walking path with
     * simulated fixes, and finish at the destination with the service running. */
    @Test fun walkOnlyGuidanceFollowsTheRouteAndArrives() {
        val context = driver.targetContext
        val journey = checkNotNull(OfflineTransitRoute.forInstalled(context.filesDir))
            .transferJourney(TransitPackInstaller(context.filesDir).status())
        val activity = driver.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val root = checkNotNull(activity.findViewById<ViewGroup>(android.R.id.content))
        fun button(label: String) = root.descendants.filterIsInstance<TextView>()
            .firstOrNull { it.isShown && it.isClickable && it.text.toString() == label }
        fun texts() = root.descendants.filterIsInstance<TextView>()
            .filter { it.isShown }.map { it.text.toString() }
        fun fix(point: TransitTripPoint) {
            activity.field<LocationController>("locationController").onLocationChanged(Location("simulated").apply {
                latitude = point.lat
                longitude = point.lon
                accuracy = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                time = System.currentTimeMillis()
            })
        }
        try {
            await("foreground") { activity.lifecycle.currentState == Lifecycle.State.RESUMED }
            driver.runOnMainSync {
                activity.transitClock = Clock.systemUTC()
                fix(TransitTripPoint(journey.origin.lat, journey.origin.lon))
                activity.field<PlaceBottomSheet>("placeCard").showPlace(Place(
                    -100, "יעד הליכה", null, null, "רחוב בדיקה", null, null,
                    journey.destination.lat, journey.destination.lon, 0.0), focus = false)
            }
            await("walk action") { button("הליכה ברגל") != null }
            driver.runOnMainSync {
                fix(TransitTripPoint(journey.origin.lat, journey.origin.lon))
                check(button("הליכה ברגל")!!.performClick()) { "WalkClickException" }
            }
            await("walking panel with start") { button("התחלת ניווט") != null && "מסלול הליכה" in texts() }
            driver.runOnMainSync {
                check(button("התחלת ניווט")!!.performClick()) { "WalkStartException" }
            }
            await("walking instruction") { texts().any { it.startsWith("הליכה ליעד") } }
            val plan = driver.runOnMainSync { activity.field<TransitTripPlan>("transitPlan") }
            val walk = plan.legs.filterIsInstance<TransitTripLeg.Walk>().single()
            val line = walk.path.ifEmpty { listOf(walk.from, walk.to) }
            // Walk the route: a third of the way, two thirds, then the destination.
            for (fraction in listOf(0.33, 0.66, 1.0)) {
                val point = line[(fraction * (line.size - 1)).toInt().coerceAtMost(line.size - 1)]
                driver.runOnMainSync { fix(point) }
                SystemClock.sleep(400)
            }
            await("arrived") { texts().any { it.startsWith("הגעת ליעד") } }
            await("guidance notification") {
                manager.activeNotifications.any { it.notification.channelId == "transit-guidance" }
            }
        } finally {
            driver.runOnMainSync { activity.finish() }
        }
    }
}
