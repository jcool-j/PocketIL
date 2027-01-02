package io.github.jcool_j.pocketil.transit

import io.github.jcool_j.pocketil.ui.route.TransitRoutePresentation
import java.io.File
import java.time.Instant
import java.io.IOException

/** Only called when the host has a trusted pin. This does not download, accept
 * a pack-supplied pin, or automatically switch away from car routing. */
internal class OfflineTransitRoute(private val store: TransitGenerationStore, private val pin: String) {
    data class Result(val panel: TransitRoutePresentation, val map: TransitMapGeometry,
                      /** The same trip as data, for following it once the panel is drawn. */
                      val trip: TransitTripPlan?)

    fun plan(origin: TransitCoordinate, destination: TransitCoordinate, departure: Instant,
             checkActive: () -> Unit, destinationName: String = ""): Result? {
        return TransitFiles.reading {
            planWhileOpen(origin, destination, departure, checkActive, destinationName)
        }
    }

    /** Walk-only trip on the same pedestrian graph the transit legs use. */
    fun walk(origin: TransitCoordinate, destination: TransitCoordinate,
             checkActive: () -> Unit): TransitFootAccess.WalkRoute? = TransitFiles.reading {
        val pack = store.verifiedActivePack(pin, checkActive) ?: return@reading null
        checkActive()
        val foot = TransitFootAccess.open(pack.foot) ?: return@reading null
        foot.use { checkActive(); it.walkRoute(origin, destination) }
    }

    private fun planWhileOpen(origin: TransitCoordinate, destination: TransitCoordinate, departure: Instant,
                              checkActive: () -> Unit, destinationName: String): Result? {
        val pack = store.verifiedActivePack(pin,checkActive) ?: return null
        checkActive()
        val source = CompactTransitDaySource.fromPack(pack)
        val foot = TransitFootAccess.open(pack.foot) ?: return null
        foot.use {
            val planner = CoordinateTransitPlanner(source,foot)
            val found = planner.plan(departure,7200,origin,destination,checkActive)
            checkActive()
            val map = TransitGeometryIndex.open(pack.geometry).use { geometry ->
                planner.mapGeometry(found,origin,destination,geometry)
            }
            checkActive()
            val panel = TransitRoutePresentation.from(found,
                { source.stopLabel(it) ?: "תחנה לא מזוהה" },
                { source.routeLabel(it) }) {
                source.pricesFor(it,pack.fares)
            }
            val journey = when (found) {
                is TransitPlanResult.Found -> found.epoch to found.itinerary
                is TransitPlanResult.Estimated -> found.epoch to found.itinerary
                else -> null
            }
            val trip = journey?.let { (epoch, itinerary) ->
                TransitTripPlan.from(
                    itinerary = itinerary,
                    origin = TransitTripPoint(origin.lat, origin.lon),
                    destination = TransitTripPoint(destination.lat, destination.lon),
                    destinationName = destinationName,
                    clock = epoch.epochSecond.toInt(),
                    stop = { id ->
                        val label = source.stopLabel(id)
                        val coordinate = source.stopCoordinate(id)
                        if (label == null || coordinate == null) null
                        else TransitTripStop(id, label, TransitTripPoint(coordinate.lat, coordinate.lon))
                    },
                    line = { ride -> source.routeLabel(ride.trip) ?: "לא ידוע" },
                    ridePath = { ride -> map.ridePaths[ride].orEmpty().map { TransitTripPoint(it.lat, it.lon) } },
                )?.copy(warning = panel.warning)
            }
            return Result(panel,map,trip)
        }
    }

    companion object {
        /** The pack this device built or imported itself; its digest is the pin. */
        fun forInstalled(files: File): OfflineTransitRoute? {
            val pin = TransitPackInstaller(files).pin() ?: return null
            return OfflineTransitRoute(TransitGenerationStore(File(files, "transit-store")), pin)
        }

        /** Local developer-only bridge. The separately provisioned pin file is
         * not read from the downloaded archive or its generation directory. */
        fun forLocalDebug(files: File, debuggable: Boolean): OfflineTransitRoute? {
            if (!debuggable) return null
            val pinFile = File(files,"transit-local-test-pin")
            if (!pinFile.isFile || pinFile.length() !in 64L..65L) return null
            val pin = try { pinFile.readText(Charsets.US_ASCII).trim() } catch (_: IOException) { return null }
            if (!pin.matches(Regex("[0-9a-f]{64}"))) return null
            return OfflineTransitRoute(TransitGenerationStore(File(files,"transit-local-store")),pin)
        }
    }
}
