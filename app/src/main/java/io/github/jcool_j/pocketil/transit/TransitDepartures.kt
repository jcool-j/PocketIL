package io.github.jcool_j.pocketil.transit

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Scheduled boarding times only. An alight-only or terminal call cannot
 * appear as a departure, even when the vehicle has a time there. */
internal object TransitDepartures {
    data class Call(val stop: Int, val trip: Int, val direction: Int, val at: Instant)
    data class Station(val label: String, val details: String)
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(zone)

    fun calls(source: TransitDaySource, window: TransitPlanner.Window, stops: Set<Int>,
              checkActive: () -> Unit = {}): Map<Int, List<Call>> {
        val results = mutableMapOf<Int, MutableList<Call>>()
        for ((day, offset) in window.days) {
            checkActive()
            for (pattern in source.patternsInWindow(day, window.start - offset, window.end - offset, checkActive)) {
                checkActive()
                for (index in 0 until pattern.stops.lastIndex) {
                    val stop = pattern.stops[index]
                    if (stop !in stops) continue
                    for (trip in pattern.trips) {
                        if (!trip.canBoard[index]) continue
                        val departure = trip.departures[index] + offset
                        if (departure !in window.start until window.end) continue
                        val at = window.epoch.plusSeconds(departure.toLong())
                        val list = results.getOrPut(stop) { mutableListOf() }
                        val call = Call(stop, trip.id, pattern.stops.last(), at)
                        val insert = list.indexOfFirst { it.at > at }
                        if (insert < 0 && list.size == 10) continue
                        if (insert < 0) list.add(call) else list.add(insert, call)
                        if (list.size > 10) list.removeAt(10)
                    }
                }
            }
        }
        return results
    }

    fun nearby(files: File, point: TransitCoordinate, now: Instant, checkActive: () -> Unit): List<Station> =
        TransitFiles.reading {
            val store = TransitGenerationStore(File(files, "transit-store"))
            val pack = store.activeDigest()?.let { store.verifiedActivePack(it, checkActive) }
                ?: throw java.io.IOException("יש לייבא חבילת תחבורה")
            val source = CompactTransitDaySource.fromPack(pack)
            val window = TransitPlanner(source).window(now, 5400)
                ?: throw java.io.IOException("לוח הזמנים טרם נכנס לתוקף")
            val here = TransitTripPoint(point.lat, point.lon)
            val nearby = source.nearbyStops(point).map {
                it.stop to here.metresTo(TransitTripPoint(it.coordinate.lat, it.coordinate.lon))
            }.filter { it.second <= 1000 }.sortedBy { it.second }.take(12)
            if (nearby.isEmpty()) return@reading emptyList()
            val calls = calls(source, window, nearby.mapTo(hashSetOf()) { it.first }, checkActive)
            val labels = hashMapOf<Int, String>()
            fun name(id: Int) = labels.getOrPut(id) { source.stopLabel(id) ?: "תחנה ללא שם" }
            val lines = hashMapOf<Int, String>()
            val today = now.atZone(zone).toLocalDate()
            nearby.map { (id, distance) ->
                checkActive()
                val heading = if (window.estimated)
                    "התוקף פג ב־${source.last}. השעות משוערות והמידע עשוי להיות שגוי."
                else "לפי לוח הזמנים השמור · ללא מידע בזמן אמת"
                val rows = calls[id].orEmpty().map { call ->
                    val line = lines.getOrPut(call.trip) { source.routeLabel(call.trip) ?: "לא ידוע" }
                    val nextDay = if (call.at.atZone(zone).toLocalDate() > today) "מחר " else ""
                    "$nextDay${time.format(call.at)} · קו $line · לכיוון ${name(call.direction)}"
                }
                Station("${name(id)} · ${Math.round(distance)} מ׳ בקו אווירי",
                    heading + "\n\n" + rows.joinToString("\n\n").ifEmpty { "לא נמצאו יציאות ב־90 הדקות הקרובות" })
            }
        }
}
