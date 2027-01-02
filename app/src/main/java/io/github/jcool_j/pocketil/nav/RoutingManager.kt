package io.github.jcool_j.pocketil.nav

import com.graphhopper.GHRequest
import com.graphhopper.GraphHopper
import com.graphhopper.config.Profile
import com.graphhopper.config.TurnCostsConfig
import com.graphhopper.jackson.Jackson
import com.graphhopper.routing.WeightingFactory
import com.graphhopper.routing.ev.BooleanEncodedValue
import com.graphhopper.routing.ev.DecimalEncodedValue
import com.graphhopper.routing.weighting.AbstractWeighting
import com.graphhopper.routing.weighting.DefaultTurnCostProvider
import com.graphhopper.routing.weighting.TurnCostProvider
import com.graphhopper.util.CustomModel
import com.graphhopper.util.EdgeIteratorState
import com.graphhopper.util.Instruction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Offline in-app routing: loads the GraphHopper graph shipped inside the main
 * data download (israel_routing.zip, unpacked to filesDir/israel_routing) and
 * answers car routes fully on-device. No network, no external navigation app.
 *
 * Two Android-specific pieces make the stock graphhopper-core jar work on ART
 * (validated on the JVM against the real pipeline graph, janino removed):
 *  - javax.lang.model.SourceVersion stub (app/src/main/java/javax/...): ART
 *    lacks the JDK compiler API GH touches at class-load time.
 *  - [DeviceCarWeighting]: the stock CustomWeighting compiles the model with
 *    janino, which cannot run on Android. All routing uses the CH graph
 *    prepared at import (weights precomputed), so the weighting only feeds
 *    the load-time consistency check and ETA math on unpacked edges. This
 *    stand-in reproduces the custom model's travel times exactly
 *    (km/h -> m/s done by hand) and reports getName()="custom" to match.
 *
 * The graph format is version-locked: graphhopper-core here MUST match the
 * pipeline (pipeline/routing/pom.xml), and CAR_MODEL_JSON must match
 * BuildGraph.java.
 */
class RoutingManager(
    private val filesDir: File,
    private val scope: CoroutineScope,
) {
    private val graphDir: File get() = File(filesDir, "israel_routing")

    /** True when unpacked routing data is present on the device. */
    val isAvailable: Boolean
        get() = File(graphDir, "properties").isFile

    @Volatile
    private var hopper: GraphHopper? = null

    /** A computed route: summary numbers, the line to draw, Hebrew steps. */
    data class Route(
        val distanceMeters: Double,
        val timeMillis: Long,
        val points: List<LatLng>,
        val instructions: List<String>,
        /** Per-step geometry for live guidance; empty when unknown. */
        val steps: List<Step> = emptyList(),
    ) {
        /** One turn instruction: text, index into [points] where it starts, length in meters. */
        data class Step(val text: String, val startIndex: Int, val distanceMeters: Double,
                        val maneuver: NavigationSession.Maneuver? = null)

        /** "12.4 ק״מ" / "850 מ׳" */
        val distanceText: String
            get() = if (distanceMeters >= 1000)
                String.format(Locale.US, "%.1f ק״מ", distanceMeters / 1000.0)
            else "${distanceMeters.roundToInt()} מ׳"

        /** "כ-25 דקות" / "כשעה ו-10 דקות" */
        val durationText: String
            get() {
                val minutes = (timeMillis / 60000).toInt().coerceAtLeast(1)
                return if (minutes == 1) "כדקה"
                else if (minutes < 60) "כ-$minutes דקות"
                else {
                    val h = minutes / 60
                    val m = minutes % 60
                    val hours = if (h == 1) "כשעה" else "כ-$h שעות"
                    when (m) {
                        0 -> hours
                        1 -> "$hours ודקה"
                        else -> "$hours ו-$m דקות"
                    }
                }
            }
    }

    /** Computes a car route on a background thread; result on the main thread.
     * null route + Hebrew error message on failure. */
    fun route(from: LatLng, to: LatLng, onResult: (Route?, String?) -> Unit) {
        if (!isAvailable) {
            onResult(null, "נתוני הניווט לא מותקנים. הורידו את הנתונים ממסך ההגדרות.")
            return
        }
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                synchronized(this@RoutingManager) {
                try {
                    val h = hopper ?: synchronized(this@RoutingManager) {
                        hopper ?: buildHopper().also { h2 ->
                            if (!h2.load()) throw IllegalStateException("graph load failed")
                            hopper = h2
                        }
                    }
                    val rsp = h.route(
                        GHRequest(from.latitude, from.longitude, to.latitude, to.longitude)
                            .setProfile("car"))
                    if (rsp.hasErrors()) {
                        null
                    } else {
                        val best = rsp.best
                        val tr = h.translationMap.getWithFallBack(Locale("he"))
                        val steps = best.instructions.map { it.getTurnDescription(tr) }
                        var offset = 0
                        val stepGeo = best.instructions.mapIndexed { i, ins ->
                            val st = Route.Step(steps[i], offset, ins.distance, maneuver(ins.sign))
                            offset += ins.points.size()
                            st
                        }
                        val pl = best.points
                        val pts = ArrayList<LatLng>(pl.size())
                        for (i in 0 until pl.size()) pts.add(LatLng(pl.getLat(i), pl.getLon(i)))
                        Route(best.distance, best.time, pts, steps, stepGeo)
                    }
                } catch (_: Exception) {
                    null
                }
                }
            }
            if (result == null) {
                onResult(null, "לא נמצא מסלול. בדקו שהיעד קרוב לכביש.")
            } else {
                onResult(result, null)
            }
        }
    }

    @Synchronized
    fun close() {
        hopper?.close()
        hopper = null
    }

    private fun buildHopper(): GraphHopper {
        val model = Jackson.newObjectMapper().readValue(CAR_MODEL_JSON, CustomModel::class.java)
        return DeviceGraphHopper().apply {
            setGraphHopperLocation(graphDir.absolutePath)
            setProfiles(Profile("car")
                .setCustomModel(model)
                .setTurnCostsConfig(TurnCostsConfig.car()))
            isAllowWrites = false
        }
    }

    /** GraphHopper subclass whose weighting factory never touches janino. */
    private class DeviceGraphHopper : GraphHopper() {
        override fun createWeightingFactory(): WeightingFactory =
            WeightingFactory { _, _, _ ->
                val em = encodingManager
                DeviceCarWeighting(
                    em.getBooleanEncodedValue("car_access"),
                    em.getDecimalEncodedValue("car_average_speed"),
                    DefaultTurnCostProvider(
                        em.getTurnBooleanEncodedValue("car_turn_restriction"),
                        baseGraph.turnCostStorage))
            }
    }

    /**
     * On-device stand-in for the custom car weighting (see class docs above).
     * CH shortcuts carry the import-time weights; this supplies travel times
     * for unpacked edges and the load-time consistency check.
     */
    private class DeviceCarWeighting(
        accessEnc: BooleanEncodedValue,
        private val speedEnc: DecimalEncodedValue,
        turnCostProvider: TurnCostProvider,
    ) : AbstractWeighting(accessEnc, speedEnc, turnCostProvider) {

        override fun calcMinWeightPerDistance(): Double = 3.6 / 140.0

        override fun calcEdgeWeight(edge: EdgeIteratorState, reverse: Boolean): Double {
            if (if (reverse) !edge.getReverse(accessEnc) else !edge.get(accessEnc))
                return Double.POSITIVE_INFINITY
            val speed = if (reverse) edge.getReverse(speedEnc) else edge.get(speedEnc)
            if (speed <= 0) return Double.POSITIVE_INFINITY
            return edge.distance / (speed / 3.6)
        }

        override fun calcEdgeMillis(edge: EdgeIteratorState, reverse: Boolean): Long {
            val speed = if (reverse) edge.getReverse(speedEnc) else edge.get(speedEnc)
            if (speed <= 0) return Long.MAX_VALUE / 4
            return Math.round(edge.distance / (speed / 3.6) * 1000.0)
        }

        override fun getName(): String = "custom"
    }

    companion object {
        /** The bundled car.json WITHOUT distance_influence (pure fastest-time;
         * matches BuildGraph.java in the pipeline - keep in sync). */
        private const val CAR_MODEL_JSON = "{" +
            " \"priority\": [ { \"if\": \"!car_access\", \"multiply_by\": \"0\" } ]," +
            " \"speed\": [ { \"if\": \"true\", \"limit_to\": \"car_average_speed\" } ]" +
            "}"
    }
}

// Only use an icon when it can faithfully represent the engine's instruction.
// Slight/sharp turns, forks, roundabouts and U-turns keep their full text.
internal fun maneuver(sign: Int): NavigationSession.Maneuver? = when (sign) {
    Instruction.TURN_LEFT -> NavigationSession.Maneuver.LEFT
    Instruction.TURN_RIGHT -> NavigationSession.Maneuver.RIGHT
    Instruction.CONTINUE_ON_STREET -> NavigationSession.Maneuver.STRAIGHT
    Instruction.FINISH -> NavigationSession.Maneuver.DESTINATION
    else -> null
}
