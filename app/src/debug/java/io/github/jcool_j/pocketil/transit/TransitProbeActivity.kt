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
import android.widget.FrameLayout
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import io.github.jcool_j.pocketil.map.RouteRenderer

/** Local-only synthetic fixture screen. Release variants do not contain it. */
class TransitProbeActivity : Activity() {
    private var probeMap: MapView? = null
    internal var transitLayersReady = false
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val text = TextView(this).apply { textSize = 22f; setPadding(32, 32, 32, 32); gravity = Gravity.START }
        text.text = "Private PocketIL transit probe\nRunning synthetic fixture…"
        setContentView(text)
        Thread {
            try {
                val files = File(cacheDir, "synthetic-transit").apply { mkdirs() }
                for (name in listOf("coordinate.synthetic.sqlite", "fares.synthetic.pifr", "geometry.synthetic.pigm")) {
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
                val (estimated, mapGeometry) = requireNotNull(TransitFootAccess.open(footDirectory)).use { foot ->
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
                    val lines = TransitGeometryIndex.open(File(files,"geometry.synthetic.pigm")).use {
                        planner.mapGeometry(estimate,from,to,it)
                    }
                    check(lines.rides.size == 1 && lines.walks.size == 2)
                    estimate to lines
                }
                val observed = SystemClock.elapsedRealtime() - ms
                val end = Debug.getPss()
                Log.i("PocketILTransitProbe", "SYNTHETIC_OK coordinate_route=true access_walk=true egress_walk=true no_walkable_destination=true fare_minor_ils=850 stale_estimate=true no_historical_pattern=true elapsed_ms=$observed pss_before_kib=$base pss_after_kib=$end")
                val presentation = TransitRoutePresentation.from(estimated, { if (it == 0) "תחנת בדיקה א" else "תחנת בדיקה ב" }) {
                    error("Estimated presentation must not request fares")
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    MapLibre.getInstance(this)
                    val root = FrameLayout(this)
                    val mapView = MapView(this).also { it.onCreate(null); it.onStart(); it.onResume(); probeMap = it }
                    root.addView(mapView,FrameLayout.LayoutParams(-1,-1))
                    val panel = RoutePanel(this, Fonts(assets))
                    root.addView(panel.buildView(),FrameLayout.LayoutParams(-1,-1))
                    setContentView(root)
                    val renderer = RouteRenderer()
                    mapView.getMapAsync { map ->
                        map.setStyle(Style.Builder().fromJson("""{"version":8,"sources":{},"layers":[{"id":"base","type":"background","paint":{"background-color":"#e6eceb"}}]}""")) {
                            renderer.showTransit(map,mapGeometry)
                            val bounds = LatLngBounds.Builder()
                            (mapGeometry.rides + mapGeometry.walks).flatten().forEach { bounds.include(LatLng(it.lat,it.lon)) }
                            panel.showTransit("יעד סינתטי לבדיקה", presentation,mapGeometry.legend())
                            mapView.postOnAnimation {
                                if (isDestroyed) return@postOnAnimation
                                map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(),32,64,32,panel.visibleSheetHeight+28))
                                val style = map.style
                                transitLayersReady = style?.getLayer("transit-ride-line") != null && style.getLayer("transit-walk-line") != null
                            }
                        }
                    }
                    panel.onDismiss = { finish() }
                }

            } catch (t: Throwable) {
                Log.e("PocketILTransitProbe", "SYNTHETIC_FAILED", t)
                runOnUiThread { text.text = "Synthetic transit probe failed" }
            }
        }.start()
    }
    override fun onStart() { super.onStart(); probeMap?.onStart() }
    override fun onResume() { super.onResume(); probeMap?.onResume() }
    override fun onPause() { probeMap?.onPause(); super.onPause() }
    override fun onStop() { probeMap?.onStop(); super.onStop() }
    override fun onDestroy() { probeMap?.onDestroy(); probeMap = null; super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); probeMap?.onLowMemory() }

}
