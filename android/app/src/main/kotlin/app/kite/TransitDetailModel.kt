package app.kite

import app.kite.core.asList
import app.kite.core.asMap
import app.kite.core.asMaps
import app.kite.core.LatLng
import app.kite.core.num
import app.kite.core.ObehyApi
import app.kite.core.ObehyRecord
import app.kite.core.ObehyVehicle
import app.kite.core.Place
import app.kite.core.TransitLeg
import app.kite.core.TransitLive
import app.kite.core.TransitProviderId
import app.kite.core.TransitMapStop
import app.kite.core.TransitRealtimeKind
import app.kite.core.Transitous

/** One direction of a line as Oběhy.cz describes it: where it goes, its stops and its track. */
internal data class TransitLinePattern(
    val headsign: String,
    val direction: Int?,
    val trips: Int,
    val firstDeparture: String?,
    val lastDeparture: String?,
    val stops: List<Place>,
    val paths: List<List<LatLng>>,
)

internal data class TransitLineInfo(
    val line: TransitLeg,
    val routeId: String,
    val agency: String?,
    val description: String?,
    val patterns: List<TransitLinePattern>,
    val features: List<String>,
    val notes: List<String>,
    val runsFrom: String?,
    val runsUntil: String?,
    val serviceDate: String?,
) {
    val label: String get() = line.line
}

/** One call of a service at a stop, with what actually happened and what was planned. */
internal data class TransitStopTime(
    val place: Place,
    val sequence: Int,
    val arrival: Long?,
    val departure: Long?,
    val scheduledArrival: Long?,
    val scheduledDeparture: Long?,
    val passed: Boolean,
    val cancelled: Boolean,
    val platform: String?,
    val requestStop: Boolean,
) {
    val moment: Long? get() = departure ?: arrival
    val scheduledMoment: Long? get() = scheduledDeparture ?: scheduledArrival
}

/** A service with its course: what the line page and the vehicle page both show. */
internal data class TransitTripRun(
    val line: TransitLeg,
    val headsign: String?,
    val agency: String?,
    val stops: List<TransitStopTime>,
    val paths: List<List<LatLng>>,
    val delayMinutes: Int?,
    val realtime: TransitRealtimeKind,
    val tripId: String?,
    val serviceDate: String?,
    val provider: TransitProviderId,
    /** Where the vehicle's position comes from, in words: GPS, an estimate, or nothing. */
    val positionSource: String?,
    val positionAt: Long?,
    val updatedAt: Long?,
    val offRoute: Boolean,
    val vehicleId: String?,
    val vehicleLabel: String?,
    /** Everything else the feed tells about the service, for the INFO page. */
    val extras: ObehyRecord,
) {
    /** Index of the stop the vehicle is at or heading for; past stops come before it. */
    val currentIndex: Int
        get() = currentIndex(System.currentTimeMillis())

    /** The same, read at a given moment. */
    fun currentIndex(now: Long): Int {
        val firstNotPassed = stops.indexOfFirst { !it.passed }
            if (firstNotPassed >= 0 && stops.any { it.passed }) return firstNotPassed
            return stops.indexOfFirst { stop -> stop.moment?.let { it > now } == true }.let { if (it < 0) stops.lastIndex else it }
        }

    fun isPassed(index: Int, now: Long): Boolean = stops.getOrNull(index)?.passed == true ||
        index < currentIndex || stops.getOrNull(index)?.moment?.let { it < now - 45_000L } == true
}

/** Reading Oběhy.cz records for the line and vehicle pages; pure, so it is unit-tested. */
internal object TransitDetailParser {
    private fun ObehyRecord.obj(key: String) = this[key].asMap().orEmpty()
    private fun ObehyRecord.rows(key: String) = this[key].asMaps().orEmpty()
    private fun ObehyRecord.str(key: String): String? = (this[key] as? String)?.takeIf(String::isNotBlank)
    private fun time(value: Any?): Long? = Transitous.date(value)
    private fun ObehyRecord.raw(key: String): Any? = this[key]

    fun line(record: ObehyRecord, czech: Boolean = czechUi): TransitLineInfo? {
        val row = record.obj("line")
        val routeId = row.str("route_id") ?: return null
        val mode = row.str("mode") ?: ""
        val patterns = record.rows("patterns").mapNotNull { pattern ->
            val stops = pattern.rows("stops").mapNotNull { ObehyApi.stopPlace(it) }
            val paths = ObehyApi.shape(pattern.raw("shape"))
            if (stops.isEmpty()) return@mapNotNull null
            TransitLinePattern(
                headsign = pattern.str("headsign") ?: stops.last().name,
                direction = pattern["direction"].num()?.toInt(),
                trips = pattern["trips"].num()?.toInt() ?: 0,
                firstDeparture = pattern.str("first_departure"),
                lastDeparture = pattern.str("last_departure"),
                stops = stops,
                paths = paths,
            )
        }
        val features = record.rows("features").mapNotNull { feature ->
            val label = feature.obj("label")
            (label[if (czech) "cs" else "en"] as? String) ?: (label["en"] as? String)
        }
        val notes = record.rows("notes").mapNotNull { note -> note.str("text") ?: note.obj("label").let { (it["cs"] as? String) ?: (it["en"] as? String) } }
        return TransitLineInfo(
            line = TransitLeg(false, mode, row.str("short_name").orEmpty(), Transitous.hex(row.raw("color")), Transitous.hex(row.raw("text_color"))),
            routeId = routeId,
            agency = record.str("agency"),
            description = record.str("description"),
            // The feed sends its directions in any order; the page shows them by their direction number.
            patterns = patterns.sortedBy { it.direction ?: Int.MAX_VALUE },
            features = features.distinct(),
            notes = notes.distinct(),
            runsFrom = record.str("runs_from"),
            runsUntil = record.str("runs_until"),
            serviceDate = record.str("service_date"),
        )
    }

    /** The service of one Oběhy.cz vehicle: calls with planned and, where known, real times. */
    fun trip(record: ObehyRecord, vehicle: ObehyVehicle?, now: Long): TransitTripRun? {
        val row = record.obj("line")
        val stops = record.rows("calls").mapIndexedNotNull { index, call ->
            val place = ObehyApi.stopPlace(call) ?: return@mapIndexedNotNull null
            val scheduledArrival = time(call.raw("scheduled_arrival"))
            val scheduledDeparture = time(call.raw("scheduled_departure"))
            val arrival = time(call.raw("estimated_arrival"))
            val departure = time(call.raw("estimated_departure"))
            val flags = call["flags"].asList().orEmpty().filterIsInstance<String>()
            TransitStopTime(
                place = place, sequence = call["sequence"].num()?.toInt() ?: index,
                arrival = arrival, departure = departure,
                scheduledArrival = scheduledArrival, scheduledDeparture = scheduledDeparture,
                passed = call["passed"] == true || (call["passed"] != false && departure?.let { it < now - 60_000L } == true && index < record.rows("calls").lastIndex),
                cancelled = call["status"] == "cancelled",
                platform = call.str("platform"),
                requestStop = "request_stop" in flags,
            )
        }
        if (stops.isEmpty()) return null
        val realtime = record.obj("realtime")
        val stale = realtime["stale"] == true
        val kind = when {
            realtime.isEmpty() -> TransitRealtimeKind.SCHEDULED
            stale -> TransitRealtimeKind.STALE
            else -> TransitRealtimeKind.ESTIMATED
        }
        val gps = record.rows("vehicles").firstOrNull { it.str("vehicle_id") != null && it.raw("latitude") != null }
        val source = when {
            vehicle == null -> null
            vehicle.source?.startsWith("transitous-tt") == true -> "estimate-timetable"
            vehicle.source?.startsWith("transitous-") == true -> "estimate-delay"
            else -> "gps"
        }
        val own = record.rows("vehicles").firstOrNull { vehicle != null && it.str("vehicle_id") == vehicle.id } ?: gps
        return TransitTripRun(
            line = TransitLeg(false, row.str("mode").orEmpty(), row.str("short_name").orEmpty(), Transitous.hex(row.raw("color")), Transitous.hex(row.raw("text_color"))),
            headsign = record.str("headsign") ?: vehicle?.headsign ?: stops.last().place.name,
            agency = record.str("agency"),
            stops = stops,
            paths = ObehyApi.shape(record.raw("shape")),
            delayMinutes = realtime["delay_min"].num()?.toInt() ?: vehicle?.delay,
            realtime = kind,
            tripId = record.str("trip_id"),
            serviceDate = record.str("service_date"),
            provider = TransitProviderId.OBEHY_API,
            positionSource = source,
            positionAt = time(own?.raw("position_at")) ?: vehicle?.reportedAt,
            updatedAt = time(realtime.raw("updated_at")),
            offRoute = realtime["off_route"] == true,
            vehicleId = own?.str("vehicle_id") ?: vehicle?.id,
            vehicleLabel = own?.obj("traits")?.str("fleet_number") ?: own?.str("vehicle_id"),
            extras = record,
        )
    }

    /** The same course from a MOTIS itinerary leg (Transitous vehicles and feeds without a line catalogue). */
    fun trip(leg: TransitLeg, live: TransitLive?, vehicleId: String?, positionSource: String?): TransitTripRun {
        val provider = leg.provider
        val stops = leg.calls.mapIndexed { index, call ->
            val updated = live?.calls?.firstOrNull { it.stopId == call.stopId && (it.sequence ?: index) == index }
                ?: live?.calls?.firstOrNull { it.stopId == call.stopId }
            TransitStopTime(
                place = TransitMapStop.forCall(call.stopId, call.name, call.at, leg.mode, provider) ?: Place("transit:${call.stopId}", call.name, call.at, provider.wire),
                sequence = index,
                arrival = updated?.arrival ?: call.arrival, departure = updated?.departure ?: call.departure,
                scheduledArrival = updated?.scheduledArrival ?: call.scheduledArrival,
                scheduledDeparture = updated?.scheduledDeparture ?: call.scheduledDeparture,
                passed = updated?.passed ?: false, cancelled = (updated ?: call).cancelled,
                platform = updated?.platform ?: call.platform, requestStop = (updated ?: call).requestStop,
            )
        }
        val kind = when {
            live == null || live.updatedAt == null && live.calls.isEmpty() -> TransitRealtimeKind.SCHEDULED
            live.stale -> TransitRealtimeKind.STALE
            live.gps -> TransitRealtimeKind.LIVE_GPS
            else -> TransitRealtimeKind.ESTIMATED
        }
        return TransitTripRun(
            line = leg, headsign = leg.headsign?.takeIf(String::isNotBlank) ?: leg.toName, agency = leg.operator?.name,
            stops = stops, paths = listOf(leg.path).filter { it.size >= 2 },
            delayMinutes = leg.delayMinutes ?: live?.board?.departureDelay, realtime = kind,
            tripId = leg.tripId, serviceDate = leg.obehyServiceDate, provider = provider,
            positionSource = positionSource ?: if (live?.gps == true) "gps" else if (live == null) "estimate-timetable" else "estimate-delay",
            positionAt = live?.updatedAt, updatedAt = live?.updatedAt, offRoute = false,
            vehicleId = vehicleId ?: leg.vehicleId, vehicleLabel = null,
            extras = emptyMap(),
        )
    }

    /** The timetable's direction that belongs to a pattern: by its number, else by its place in the list. */
    private fun directionOf(timetable: ObehyRecord, directionNumber: Int?, directionIndex: Int): ObehyRecord? {
        val all = timetable.rows("directions")
        return all.firstOrNull { it["direction"].num()?.toInt() == directionNumber } ?: all.getOrNull(directionIndex)
    }

    /**
     * Minutes after the first stop for every stop of a direction, from the trip that leaves the
     * first stop soonest after [nowMs]: the "+2 min" column of the line page.
     */
    fun offsets(timetable: ObehyRecord, directionNumber: Int?, directionIndex: Int, nowMs: Long): List<Int> {
        val direction = directionOf(timetable, directionNumber, directionIndex) ?: return emptyList()
        val trips = direction.rows("trips")
        val chosen = trips.minByOrNull { trip ->
            val first = trip.rows("cells").firstOrNull { it["passes"] != true }?.let { time(it.raw("departure")) ?: time(it.raw("arrival")) }
            if (first == null) Long.MAX_VALUE else if (first >= nowMs) first - nowMs else Long.MAX_VALUE - (nowMs - first) / 1_000
        } ?: direction.rows("trips").firstOrNull() ?: return emptyList()
        val cells = chosen.rows("cells")
        val base = cells.firstOrNull { it["passes"] != true }?.let { time(it.raw("departure")) ?: time(it.raw("arrival")) } ?: return emptyList()
        return direction.rows("stops").mapIndexed { index, _ ->
            val cell = cells.getOrNull(index) ?: return@mapIndexed 0
            val at = cell.let { time(it.raw("arrival")) ?: time(it.raw("departure")) } ?: base
            ((at - base) / 60_000L).toInt()
        }
    }

    /**
     * The course the page of a line shows for one of its directions: the service a vehicle is
     * running this way right now, else the next one of the day's timetable (or the last one,
     * once the day is over). Every stop of the pattern gets its time, the stops already behind
     * the vehicle are passed, and the vehicle's delay moves the times still ahead of it.
     */
    fun run(
        timetable: ObehyRecord,
        pattern: TransitLinePattern,
        directionIndex: Int,
        vehicles: List<ObehyVehicle>,
        nowMs: Long,
        agency: String? = null,
    ): TransitTripRun? {
        val direction = directionOf(timetable, pattern.direction, directionIndex) ?: return null
        val rowStops = direction.rows("stops")
        // Where the pattern's stops stand in the timetable's row. A short turn is a part of the
        // full row, so they are looked for in order from the one before.
        val indices = ArrayList<Int>(pattern.stops.size)
        var from = 0
        for (place in pattern.stops) {
            val id = place.id.substringAfter(':')
            val at = (from until rowStops.size).firstOrNull { rowStops[it]["location_id"] == id } ?: return null
            indices += at
            from = at + 1
        }
        val trips = direction.rows("trips")
        fun cellsOf(trip: ObehyRecord) = trip["cells"].asList().orEmpty()
        fun cellAt(cells: List<Any?>, index: Int) = cells.getOrNull(index) as? Map<*, *>
        fun firstTime(cells: List<Any?>): Long? = cellAt(cells, indices.first())?.let { time(it["departure"]) ?: time(it["arrival"]) }
        fun lastTime(cells: List<Any?>): Long? = cellAt(cells, indices.last())?.let { time(it["arrival"]) ?: time(it["departure"]) }
        // A service counts when it really calls at the pattern's first stop: some start or end
        // part of the way, and the stops they skip have no cell at all.
        fun serves(trip: ObehyRecord): Boolean = cellAt(cellsOf(trip), indices.first())?.let { it["passes"] != true } == true
        val running = vehicles.filter { vehicle ->
            vehicle.tripId != null && vehicle.position != null && trips.any { it.str("trip_id") == vehicle.tripId }
        }
        val vehicle = running.firstOrNull()
        val chosen = vehicle?.let { v -> trips.firstOrNull { it.str("trip_id") == v.tripId } }
            ?: trips.filter(::serves).minByOrNull { trip ->
                val start = firstTime(cellsOf(trip)) ?: return@minByOrNull Long.MAX_VALUE
                val end = lastTime(cellsOf(trip)) ?: return@minByOrNull Long.MAX_VALUE
                val rank = 1_000_000_000_000_000L
                when {
                    // On its way now: the one that left most recently is the farthest along.
                    start <= nowMs && end > nowMs -> -start
                    // Still to come: the one that leaves first.
                    start > nowMs -> rank + (start - nowMs)
                    // The day is over: the last one to have left.
                    else -> 2 * rank + (nowMs - start)
                }
            } ?: return null
        val cells = cellsOf(chosen)
        val delay = vehicle?.delay?.takeIf { it != 0 }
        val stops = pattern.stops.mapIndexed { index, place ->
            val cell = cellAt(cells, indices[index])
            val scheduledArrival = cell?.let { time(it["arrival"]) }
            val scheduledDeparture = cell?.let { time(it["departure"]) }
            val scheduled = scheduledDeparture ?: scheduledArrival
            // No cell at all: the service does not call here. It counts as behind the vehicle,
            // so the course runs on from the first stop it does call at.
            val gone = cell == null || cell["passes"] == true || scheduled?.let { it < nowMs - 45_000L } == true
            // The vehicle's delay is what it is: the stops ahead shift by it, the ones behind have happened.
            val shift = if (delay != null && !gone) delay * 60_000L else 0L
            TransitStopTime(
                place = place, sequence = index,
                arrival = scheduledArrival?.plus(shift), departure = scheduledDeparture?.plus(shift),
                scheduledArrival = scheduledArrival, scheduledDeparture = scheduledDeparture,
                passed = gone, cancelled = cell?.get("canceled") == true,
                platform = cell?.get("platform") as? String, requestStop = false,
            )
        }
        val line = timetable.obj("line")
        val estimated = vehicle == null || vehicle.source?.startsWith("transitous-") == true
        return TransitTripRun(
            line = TransitLeg(false, line.str("mode").orEmpty(), line.str("short_name").orEmpty(),
                Transitous.hex(line.raw("color")), Transitous.hex(line.raw("text_color"))),
            headsign = direction.str("headsign") ?: pattern.headsign,
            agency = agency,
            stops = stops, paths = pattern.paths,
            delayMinutes = delay, realtime = when {
                vehicle == null -> TransitRealtimeKind.SCHEDULED
                estimated -> TransitRealtimeKind.ESTIMATED
                else -> TransitRealtimeKind.LIVE_GPS
            },
            tripId = chosen.str("trip_id"), serviceDate = timetable.str("service_date") ?: vehicle?.serviceDate,
            provider = TransitProviderId.OBEHY_API,
            positionSource = when {
                vehicle == null -> null
                estimated -> "estimate-delay"
                else -> "gps"
            },
            positionAt = vehicle?.reportedAt, updatedAt = null, offRoute = false,
            vehicleId = vehicle?.id, vehicleLabel = null,
            extras = chosen,
        )
    }

    /** The next departures of a line's direction at one of its stops, from the timetable of the day. */
    fun nextAtStop(timetable: ObehyRecord, directionNumber: Int?, directionIndex: Int, stopIndex: Int, nowMs: Long, count: Int = 4): List<Long> {
        val direction = directionOf(timetable, directionNumber, directionIndex) ?: return emptyList()
        return direction.rows("trips").mapNotNull { trip ->
            val cell = trip.rows("cells").getOrNull(stopIndex) ?: return@mapNotNull null
            if (cell["passes"] == true || cell["canceled"] == true) return@mapNotNull null
            time(cell.raw("departure")) ?: time(cell.raw("arrival"))
        }.filter { it >= nowMs - 60_000L }.sorted().take(count)
    }
}
