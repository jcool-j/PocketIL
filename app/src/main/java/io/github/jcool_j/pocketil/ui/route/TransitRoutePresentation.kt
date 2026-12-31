package io.github.jcool_j.pocketil.ui.route

import io.github.jcool_j.pocketil.transit.TransitLeg
import io.github.jcool_j.pocketil.transit.TransitPlanResult
import io.github.jcool_j.pocketil.transit.TransitFareLookup
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class TransitRoutePresentation(val header: String, val warning: String?, val lines: List<String>) {
    companion object {
        private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.of("Asia/Jerusalem"))
        private fun minute(seconds: Int): String = ((seconds + 59) / 60).toString()

        fun from(result: TransitPlanResult, stopLabel: (Int) -> String,
                 routeLabel: (Int) -> String? = { null },
                 fare: (TransitPlanResult.Found) -> List<TransitFareLookup.PricedRide>): TransitRoutePresentation {
            val (epoch, path, stale) = when (result) {
                is TransitPlanResult.Found -> Triple(result.epoch, result.itinerary, false)
                is TransitPlanResult.Estimated -> Triple(result.epoch, result.itinerary, true)
                is TransitPlanResult.NoHistoricalPattern -> return TransitRoutePresentation("אין אומדן זמין",
                    "תוקף הנתונים הסתיים ב־${result.coverageEnd}. לא נמצא יום דומה בלוחות הזמנים השמורים.", emptyList())
                is TransitPlanResult.NoEstimatedRoute -> return TransitRoutePresentation("לא נמצא מסלול משוער",
                    "תוקף הנתונים הסתיים ב־${result.coverageEnd}. המידע עשוי להיות שגוי או לא מעודכן.", emptyList())
                TransitPlanResult.NoRouteInWindow -> return TransitRoutePresentation("לא נמצא מסלול בחלון החיפוש", null, emptyList())
                TransitPlanResult.ScheduleUnavailable -> return TransitRoutePresentation("נתוני תחבורה אינם זמינים לתאריך הזה", null, emptyList())
                TransitPlanResult.NoWalkableStops -> return TransitRoutePresentation("לא נמצאה תחנה נגישה בהליכה", null, emptyList())
            }
            val published = if (result is TransitPlanResult.Found) fare(result).map { it.publishedStandardFare }.iterator() else null
            val warning = if (result is TransitPlanResult.Estimated)
                "תוקף הנתונים הסתיים ב־${result.coverageEnd}. השעות משוערות ועשויות להיות שגויות או לא מעודכנות." else null
            val rows = path.legs.mapNotNull { leg ->
                when (leg) {
                    is TransitLeg.Ride -> {
                        val d = clock.format(epoch.plusSeconds(leg.departure.toLong()))
                        val a = clock.format(epoch.plusSeconds(leg.arrival.toLong()))
                        val price = if (published?.hasNext() == true) published.next() else null
                        val times = if (stale) "בערך $d עד $a" else "$d עד $a"
                        val cost = if (stale) "התעריף לא מאומת" else when (price?.currency) {
                            "ILS" -> "תעריף רגיל שפורסם: ₪${price.minorUnits / 100}.${(price.minorUnits % 100).toString().padStart(2, '0')}"
                            else -> "אין תעריף מאומת"
                        }
                        // Which line to take belongs on the ride itself: without it the
                        // row says where to get on and off but not what to board.
                        val line = routeLabel(leg.trip)?.trim().orEmpty()
                        val towards = if (leg.towards >= 0) stopLabel(leg.towards) else null
                        val direction = if (towards.isNullOrBlank()) "" else " · לכיוון $towards"
                        val route = if (line.isEmpty()) "" else "קו $line$direction · "
                        "$route${stopLabel(leg.from)} ← ${stopLabel(leg.to)}\n$times\n$cost"
                    }
                    is TransitLeg.Access -> if (leg.seconds == 0) null else "הליכה לתחנת ${stopLabel(leg.stop)}, ${minute(leg.seconds)} דקות"
                    is TransitLeg.Egress -> if (leg.seconds == 0) null else "הליכה מהתחנה ליעד, ${minute(leg.seconds)} דקות"
                    is TransitLeg.Transfer -> if (leg.from == leg.to) null else "הליכה בין תחנות, ${minute(leg.seconds)} דקות"
                }
            }
            return TransitRoutePresentation(if (stale) "מסלול תחבורה ציבורית משוער" else "מסלול תחבורה ציבורית", warning, rows)
        }
    }
}
