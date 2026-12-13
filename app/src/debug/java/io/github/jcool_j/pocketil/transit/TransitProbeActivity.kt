package io.github.jcool_j.pocketil.transit

import android.app.Activity
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.widget.TextView
import java.io.File
import io.github.jcool_j.pocketil.ui.route.RoutePanel
import io.github.jcool_j.pocketil.ui.route.TransitRoutePresentation
import io.github.jcool_j.pocketil.ui.Fonts
import java.time.LocalDate

/** Local-only synthetic fixture screen. Release variants do not contain it. */
class TransitProbeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val text = TextView(this).apply { textSize = 22f; setPadding(32, 32, 32, 32); gravity = Gravity.START }
        text.text = "Private PocketIL transit probe\nRunning synthetic fixture…"
        setContentView(text)
        Thread {
            try {
                val files = File(cacheDir, "synthetic-transit").apply { mkdirs() }
                for (name in listOf("coordinate.synthetic.sqlite", "fares.synthetic.pifr")) {
                    assets.open("pocketil-transit-probe/$name").use { input ->
                        File(files, name).outputStream().use { input.copyTo(it) }
                    }
                }
                val first = LocalDate.of(2026, 12, 13)
                val last = first.plusDays(4)
                val clock = TransitQueryClock(first, last)
                val source = CompactTransitDaySource(File(files,"coordinate.synthetic.sqlite"), first, last, 2,
                    Array<List<TransitWalkEdge>>(2) { emptyList() })
                val footDirectory = File(files, "foot").apply { mkdirs() }
                java.util.zip.ZipInputStream(assets.open("pocketil-transit-probe/foot-barrier.synthetic.zip")).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.name == "properties.txt") continue
                        require(entry.name.matches(Regex("[a-zA-Z0-9_]+")))
                        File(footDirectory, entry.name).outputStream().use { zip.copyTo(it) }
                    }
                }
                val from = TransitCoordinate(32.08, 34.782)
                val to = TransitCoordinate(32.08, 34.784)
                val base = Debug.getPss()
                val ms = SystemClock.elapsedRealtime()
                val estimated = requireNotNull(TransitFootAccess.open(footDirectory)).use { foot ->
                    val planner = CoordinateTransitPlanner(source, foot)
                    val departure = clock.origin(first.plusDays(1)).minusMinutes(10).toInstant()
                    val found = planner.plan(departure, 3600, from, to) as TransitPlanResult.Found
                    val price = source.pricesFor(found, File(files,"fares.synthetic.pifr")).single().publishedStandardFare
                    check(price == TransitStandardFare(850, "ILS"))
                    check(found.itinerary.legs.filterIsInstance<TransitLeg.Access>().single().seconds > 0)
                    check(found.itinerary.legs.filterIsInstance<TransitLeg.Egress>().single().seconds > 0)
                    check(planner.plan(departure, 3600, from, TransitCoordinate(33.0, 35.0)) == TransitPlanResult.NoWalkableStops)
                    val estimate = planner.plan(first.plusWeeks(1).atStartOfDay(clock.zone).plusHours(23).plusMinutes(55).toInstant(),
                        3600, from, to) as TransitPlanResult.Estimated
                    check(first in estimate.sourceDates && estimate.itinerary.arrival > 600)
                    check(planner.plan(first.plusWeeks(1).plusDays(1).atStartOfDay(clock.zone).toInstant(),
                        3600, from, to) == TransitPlanResult.NoHistoricalPattern(last))
                    estimate
                }
                val observed = SystemClock.elapsedRealtime() - ms
                val end = Debug.getPss()
                Log.i("PocketILTransitProbe", "SYNTHETIC_OK coordinate_route=true access_walk=true egress_walk=true no_walkable_destination=true fare_minor_ils=850 stale_estimate=true no_historical_pattern=true elapsed_ms=$observed pss_before_kib=$base pss_after_kib=$end")
                val presentation = TransitRoutePresentation.from(estimated, { if (it == 0) "תחנת בדיקה א" else "תחנת בדיקה ב" }) {
                    error("Estimated presentation must not request fares")
                }
                runOnUiThread {
                    val panel = RoutePanel(this, Fonts(assets))
                    setContentView(panel.buildView())
                    panel.showTransit("יעד סינתטי לבדיקה", presentation)
                }

            } catch (t: Throwable) {
                Log.e("PocketILTransitProbe", "SYNTHETIC_FAILED", t)
                runOnUiThread { text.text = "Synthetic transit probe failed" }
            }
        }.start()
    }
}
