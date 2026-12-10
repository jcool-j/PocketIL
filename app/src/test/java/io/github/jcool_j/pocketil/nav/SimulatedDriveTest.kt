package io.github.jcool_j.pocketil.nav

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** End-to-end simulated drive: real GraphHopper graph (synthetic street grid built by the
 *  pipeline's BuildGraph), real RoutingManager, real NavigationSession fed with injected fixes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SimulatedDriveTest {
    private lateinit var files: File
    private lateinit var routing: RoutingManager

    @Before fun setup() {
        files = File.createTempFile("navsim", "").apply { delete(); mkdirs(); deleteOnExit() }
        val dir = File(files, "israel_routing").apply { mkdirs() }
        ZipInputStream(javaClass.getResourceAsStream("/tiny_routing_graph.zip")!!).use { zin ->
            generateSequence { zin.nextEntry }.forEach { e ->
                if (!e.isDirectory) File(dir, e.name).outputStream().use { zin.copyTo(it) }
            }
        }
        routing = RoutingManager(files, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    private fun route(from: LatLng, to: LatLng): RoutingManager.Route? {
        var result: RoutingManager.Route? = null
        val latch = CountDownLatch(1)
        routing.route(from, to) { r, _ -> result = r; latch.countDown() }
        // The callback posts to the main looper under Robolectric.
        val deadline = System.currentTimeMillis() + 60_000
        while (!latch.await(50, TimeUnit.MILLISECONDS) && System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        return result
    }

    private fun m(a: DoubleArray, b: DoubleArray): Double {
        val k = cos(Math.toRadians(a[0]))
        return hypot((b[0] - a[0]) * 111_320.0, (b[1] - a[1]) * k * 111_320.0)
    }

    /** Fixes every ~[stepM] meters along the polyline, with deterministic +/-jitter meters. */
    private fun fixes(points: List<LatLng>, stepM: Double, jitterM: Double): List<DoubleArray> {
        val out = mutableListOf<DoubleArray>()
        var carry = 0.0
        var n = 0
        for (i in 0 until points.size - 1) {
            val a = doubleArrayOf(points[i].latitude, points[i].longitude)
            val b = doubleArrayOf(points[i + 1].latitude, points[i + 1].longitude)
            val len = m(a, b)
            var d = carry
            while (d < len) {
                val t = d / len
                val sign = if (n++ % 2 == 0) 1 else -1
                out += doubleArrayOf(a[0] + (b[0] - a[0]) * t + sign * jitterM / 111_320.0,
                    a[1] + (b[1] - a[1]) * t)
                d += stepM
            }
            carry = d - len
        }
        val last = points.last()
        out += doubleArrayOf(last.latitude, last.longitude)
        return out
    }

    private fun session(r: RoutingManager.Route) = NavigationSession(
        r.points.map { doubleArrayOf(it.latitude, it.longitude) },
        r.steps.map { NavigationSession.Step(it.text, it.startIndex, it.distanceMeters, it.maneuver) }, r.timeMillis)

    private val a = LatLng(32.0800, 34.7800)
    private val b = LatLng(32.0870, 34.78826)

    @Test fun routeHasStepGeometry() {
        val r = route(a, b)
        assertNotNull("route over the synthetic grid", r)
        r!!
        assertTrue(r.distanceMeters in 1000.0..2500.0)
        assertTrue(r.steps.size >= 2)
        assertEquals(0, r.steps.first().startIndex)
        assertTrue(r.steps.zipWithNext().all { (x, y) -> x.startIndex <= y.startIndex })
        assertTrue(r.steps.last().startIndex < r.points.size)
        assertTrue(r.steps.all { it.text.isNotBlank() })
    }

    private fun node(i: Int, j: Int) = LatLng(32.0800 + i * 0.0014, 34.7800 + j * 0.0014 * 1.18)

    @Test fun drivesSeveralRoutesWithJitterAndArrives() {
        val pairs = listOf(node(0, 0) to node(5, 5), node(5, 0) to node(0, 5), node(1, 4) to node(4, 1),
            node(2, 0) to node(3, 5), node(5, 5) to node(0, 0))
        for ((from, to) in pairs) {
            val r = route(from, to)
            assertNotNull("route $from -> $to", r); r!!
            val s = session(r)
            var lastStep = 0
            var lastRemaining = Double.MAX_VALUE
            var sawArrived = false
            for (f in fixes(r.points, 8.0, 6.0)) {
                val st = s.update(f[0], f[1])
                assertFalse("false off-route $from -> $to", st.offRoute)
                assertTrue("step went backwards", st.stepIndex >= lastStep)
                assertTrue("remaining grew by >25 m", st.remainingMeters <= lastRemaining + 25.0)
                lastStep = st.stepIndex
                lastRemaining = st.remainingMeters
                if (st.arrived) sawArrived = true
            }
            assertTrue("never arrived $from -> $to", sawArrived)
            // The final "arrive" step is reported through `arrived`, not as the current step.
            assertTrue(lastStep >= r.steps.size - 2)
            assertTrue(lastRemaining < NavigationSession.ARRIVE_METERS)
        }
    }

    @Test fun leavingRouteTriggersOffRouteAndRerouteRecovers() {
        val r = route(a, b)!!
        val s = session(r)
        val fs = fixes(r.points, 8.0, 0.0)
        val mid = fs[fs.size / 3]
        s.update(mid[0], mid[1])
        // 90 m sideways onto no road of this route, three fixes in a row.
        var off = false
        repeat(3) { off = s.update(mid[0] + 0.0009, mid[1] + 0.0004).offRoute }
        assertTrue("off-route not detected", off)
        // Reroute from the off-route position with the real engine, then drive the new route.
        val newRoute = route(LatLng(mid[0] + 0.0009, mid[1] + 0.0004), b)
        assertNotNull(newRoute); newRoute!!
        val s2 = session(newRoute)
        var arrived = false
        for (f in fixes(newRoute.points, 8.0, 4.0)) {
            val st = s2.update(f[0], f[1])
            assertFalse(st.offRoute)
            if (st.arrived) arrived = true
        }
        assertTrue(arrived)
    }
}
