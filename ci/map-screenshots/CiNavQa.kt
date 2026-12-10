package io.github.jcool_j.pocketil.map

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.jcool_j.pocketil.nav.NavigationSession
import io.github.jcool_j.pocketil.nav.RoutingManager
import io.github.jcool_j.pocketil.ui.route.GuidanceView
import kotlin.math.cos
import kotlin.math.hypot
import org.maplibre.android.geometry.LatLng

/** QA-only simulated drive: real RoutingManager on the device graph, real NavigationSession
 *  and GuidanceView, injected fixes. Copied only into the disposable QA build. */
internal object CiNavQa {
    private const val TAG = "PocketILNavQA"
    private val main = Handler(Looper.getMainLooper())
    private const val TICK_MS = 150L
    private const val SHOT_HOLD_MS = 6500L

    // Synthetic 6x6 grid centered on the street fixture tile (ci/nav-sim/make_tiny_osm.py 31.4814 34.9105).
    private val from = LatLng(31.4814, 34.9105)
    private val to = LatLng(31.4884, 34.9105 + 5 * 0.0014 * 1.18)

    private fun meters(a: DoubleArray, b: DoubleArray): Double {
        val k = cos(Math.toRadians(a[0]))
        return hypot((b[0] - a[0]) * 111_320.0, (b[1] - a[1]) * k * 111_320.0)
    }

    private fun fixesAlong(points: List<LatLng>, stepM: Double): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var carry = 0.0
        var n = 0
        for (i in 0 until points.size - 1) {
            val a = doubleArrayOf(points[i].latitude, points[i].longitude)
            val b = doubleArrayOf(points[i + 1].latitude, points[i + 1].longitude)
            val len = meters(a, b)
            var d = carry
            while (d < len) {
                val t = d / len
                val jitter = (if (n++ % 2 == 0) 4.0 else -4.0) / 111_320.0
                out += doubleArrayOf(a[0] + (b[0] - a[0]) * t + jitter, a[1] + (b[1] - a[1]) * t)
                d += stepM
            }
            carry = d - len
        }
        points.last().let { out += doubleArrayOf(it.latitude, it.longitude) }
        return out
    }

    private fun session(r: RoutingManager.Route) = NavigationSession(
        r.points.map { doubleArrayOf(it.latitude, it.longitude) },
        r.steps.map { NavigationSession.Step(it.text, it.startIndex, it.distanceMeters, it.maneuver) }, r.timeMillis)

    private fun fail(msg: String): Nothing {
        throw IllegalStateException(msg)
    }

    fun start(activity: ComponentActivity, map: MapController, guidance: GuidanceView) {
        try {
            val routing = RoutingManager(activity.filesDir, activity.lifecycleScope)
            if (!routing.isAvailable) fail("graph missing")
            routing.route(from, to) { r, err ->
                try {
                    if (r == null) fail("no route: $err")
                    Log.i(TAG, "NAV_SIM_ROUTE points=${r.points.size} steps=${r.steps.size} meters=${r.distanceMeters.toInt()}")
                    map.showRoute(r.points)
                    drive(activity, routing, map, guidance, r)
                } catch (e: Exception) { Log.e(TAG, "NAV_SIM_FAILED ${e}") }
            }
        } catch (e: Exception) { Log.e(TAG, "NAV_SIM_FAILED $e") }
    }

    private fun drive(activity: ComponentActivity, routing: RoutingManager, map: MapController,
                      guidance: GuidanceView, first: RoutingManager.Route) {
        var session = session(first)
        var fixes = fixesAlong(first.points, 14.0)
        var i = 0
        var offLeft = 0
        var offDone = false
        val shots = mutableSetOf<String>()

        fun shotAndPause(name: String, next: () -> Unit) {
            if (!shots.add(name)) { next(); return }
            check(ViewCompat.getRootWindowInsets(activity.window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == false) { "IME visible or insets missing at $name" }
            Log.i(TAG, "NAV_SIM_SHOT $name")
            main.postDelayed(next, SHOT_HOLD_MS)
        }

        lateinit var tick: () -> Unit
        tick = tick@{
            try {
                val total = fixes.size
                if (i >= total) fail("fixes exhausted without arrival")
                var f = fixes[i]
                if (offLeft > 0) { f = doubleArrayOf(f[0] + 0.0009, f[1] - 0.0009); offLeft-- }
                val st = session.update(f[0], f[1])
                if (st.arrived) {
                    guidance.showArrived()
                    Log.i(TAG, "NAV_SIM_ARRIVED remaining=${st.remainingMeters.toInt()} step=${st.stepIndex}")
                    shotAndPause("arrived") { Log.i(TAG, "NAV_SIM_DONE") }
                    return@tick
                }
                if (st.offRoute) {
                    Log.i(TAG, "NAV_SIM_OFFROUTE_DETECTED")
                    guidance.showRerouting()
                    shotAndPause("rerouting") {
                        routing.route(LatLng(f[0], f[1]), to) { nr, err ->
                            try {
                                if (nr == null) fail("reroute failed: $err")
                                session = session(nr)
                                fixes = fixesAlong(nr.points, 14.0); i = 0; offLeft = 0
                                map.showRoute(nr.points)
                                Log.i(TAG, "NAV_SIM_REROUTED points=${nr.points.size} meters=${nr.distanceMeters.toInt()}")
                                main.postDelayed(tick, TICK_MS)
                            } catch (e: Exception) { Log.e(TAG, "NAV_SIM_FAILED $e") }
                        }
                    }
                    return@tick
                }
                val eta = RoutingManager.Route(st.remainingMeters, st.remainingMillis, emptyList(), emptyList())
                guidance.bind(st, "${eta.durationText} · ${eta.distanceText}")
                map.centerOn(LatLng(st.snappedLat, st.snappedLon), 16.5, false)
                Log.i(TAG, "NAV_SIM_STATE i=$i step=${st.stepIndex} toTurn=${st.metersToManeuver.toInt()} remaining=${st.remainingMeters.toInt()}")
                if (offDone && "rerouting" in shots && i == 3 && "recovered" !in shots) {
                    shotAndPause("recovered") { i++; main.postDelayed(tick, TICK_MS) }; return@tick
                }
                val frac = i.toDouble() / total
                if (frac >= 0.12 && "start" !in shots) { shotAndPause("start") { i++; main.postDelayed(tick, TICK_MS) }; return@tick }
                if (frac >= 0.55 && !offDone) { offDone = true; offLeft = 4 }
                if (frac >= 0.40 && "mid" !in shots && !offDone) { shotAndPause("mid") { i++; main.postDelayed(tick, TICK_MS) }; return@tick }
                i++
                main.postDelayed(tick, TICK_MS)
            } catch (e: Exception) { Log.e(TAG, "NAV_SIM_FAILED $e") }
        }
        main.postDelayed(tick, 500)
    }
}
