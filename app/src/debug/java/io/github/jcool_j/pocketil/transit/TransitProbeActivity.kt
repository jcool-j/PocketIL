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
                for (name in listOf("compact.synthetic.sqlite", "fares.synthetic.pifr")) {
                    assets.open("pocketil-transit-probe/$name").use { input ->
                        File(files, name).outputStream().use { input.copyTo(it) }
                    }
                }
                val first = LocalDate.of(2026, 12, 13)
                val last = first.plusDays(4)
                val clock = TransitQueryClock(first, last)
                val source = CompactTransitDaySource(File(files,"compact.synthetic.sqlite"), first, last, 2,
                    Array<List<TransitWalkEdge>>(2) { emptyList() })
                val planner = TransitPlanner(source)
                val from = listOf(TransitAccess(0, 0)); val to = listOf(TransitAccess(1, 0))
                val base = Debug.getPss()
                val ms = SystemClock.elapsedRealtime()
                val found = planner.plan(clock.origin(first.plusDays(1)).toInstant(), 3600, from, to) as TransitPlanResult.Found
                val price = source.pricesFor(found, File(files,"fares.synthetic.pifr")).single().publishedStandardFare
                check(found.itinerary.arrival == 300 && price == TransitStandardFare(850,"ILS"))
                val estimated = planner.plan(first.plusWeeks(1).atStartOfDay(clock.zone).plusHours(23).plusMinutes(55).toInstant(),
                    3600, from, to) as TransitPlanResult.Estimated
                check(estimated.itinerary.arrival == 600 && first in estimated.sourceDates)
                check(planner.plan(first.plusWeeks(1).plusDays(1).atStartOfDay(clock.zone).toInstant(),
                    3600, from, to) == TransitPlanResult.NoHistoricalPattern(last))
                val observed = SystemClock.elapsedRealtime() - ms
                val end = Debug.getPss()
                Log.i("PocketILTransitProbe", "SYNTHETIC_OK covered_arrival_seconds=300 fare_minor_ils=850 stale_estimate=true no_historical_pattern=true elapsed_ms=$observed pss_before_kib=$base pss_after_kib=$end")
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
