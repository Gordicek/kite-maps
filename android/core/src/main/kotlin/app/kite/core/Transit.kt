package app.kite.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

data class TransitCall(
    val stopId: String?, val name: String, val at: LatLng, val arrival: Long?, val departure: Long?,
    val platform: String? = null, val departureDelay: Int? = null, val arrivalDelay: Int? = null,
    val cancelled: Boolean = false,
    val scheduledArrival: Long? = null, val scheduledDeparture: Long? = null,
    val sequence: Int? = null, val requestStop: Boolean = false, val passed: Boolean = false,
)

data class TransitNotice(val title: String, val message: String, val url: String?)

data class TransitLive(
    val board: TransitCall?, val exit: TransitCall?, val cancelled: Boolean,
    val notices: List<TransitNotice>, val position: LatLng? = null, val gps: Boolean = false,
    val occupancy: String? = null,
    val calls: List<TransitCall> = emptyList(),
    val updatedAt: Long? = null,
    val stale: Boolean = false,
) {
    fun matchCall(call: TransitCall): TransitCall? =
        matchTransitCall(calls, call.stopId, call.departure ?: call.arrival) { it.departure ?: it.arrival }
}

private fun matchTransitCall(
    calls: List<TransitCall>, id: String?, time: Long?, event: (TransitCall) -> Long?,
): TransitCall? {
    if (id == null) return null
    // A circular line can visit the same stop twice.
    return calls.asSequence().filter { it.stopId == id }.minByOrNull {
        val expected = event(it)
        if (time == null || expected == null) Long.MAX_VALUE else abs(expected - time)
    }
}

data class TransitOperator(
    val name: String?,
    val ticketUrl: String?,
    val fareUrl: String?,
    val website: String?,
) {
    val salesUrl: String? get() = ticketUrl ?: when {
        name?.startsWith("České dráhy") == true -> "https://www.cd.cz/"
        name?.startsWith("Leo Express", ignoreCase = true) == true -> "https://www.leoexpress.com/cs/rezervace-jizdenky-online"
        name?.startsWith("RegioJet", ignoreCase = true) == true -> "https://regiojet.cz/"
        else -> null
    }
    val fareInfoUrl: String? get() = fareUrl ?: when {
        name?.startsWith("Dopravní podnik města Olomouce") == true ->
            "https://www.dpmo.cz/informace-pro-cestujici/jizdne/"
        else -> null
    }
}

data class TransitFare(val name: String, val amount: Double, val currency: String, val riderCategory: String? = null)
data class TransitFareGroup(val rideIndices: List<Int>, val ticketChoices: List<List<TransitFare>>)

data class TransitPage(
    val trips: List<TransitTrip>, val earlier: String? = null, val later: String? = null,
    val provider: TransitProviderId = TransitProviderId.TRANSITOUS,
    val status: TransitQueryStatus = if (trips.isEmpty()) TransitQueryStatus.NO_RESULTS else TransitQueryStatus.OK,
    val fallbackReason: String? = null,
)

/** Which Czech-capable transit source a query should prefer. */
enum class CzechTransitSource { BOTH, OBEHY, TRANSITOUS }

/** Every routing backend a transit result may have come from, with its stable wire name. */
enum class TransitProviderId(val wire: String) {
    OBEHY_MOTIS("obehy-motis"), OBEHY_API("obehy-api"), TRANSITOUS("transitous"), GOOGLE("google"), OFFLINE("offline")
}

/** How a transit query ended, independent of whether trips were found. */
enum class TransitQueryStatus { OK, NO_RESULTS, NO_DATA, UNAVAILABLE }

/** How trustworthy a vehicle's times are right now. */
enum class TransitRealtimeKind { SCHEDULED, ESTIMATED, LIVE_GPS, STALE }

/** Namespaces a raw provider paging cursor (`transitous:LATER|2`) so cursors never cross servers. */
fun encodeProviderCursor(provider: TransitProviderId, raw: String): String = "${provider.wire}:$raw"

/** Splits a namespaced cursor back into its provider and the provider's own raw cursor. */
fun decodeProviderCursor(cursor: String): Pair<TransitProviderId, String>? {
    val separator = cursor.indexOf(':')
    if (separator <= 0) return null
    val provider = TransitProviderId.entries.firstOrNull { it.wire == cursor.take(separator) } ?: return null
    val raw = cursor.substring(separator + 1)
    if (raw.isEmpty()) return null
    return provider to raw
}

enum class TransitModeFilter(val apiModes: String) {
    BUS("BUS,COACH,ODM,FLEX"),
    TRAIN("HIGHSPEED_RAIL,LONG_DISTANCE,NIGHT_RAIL,REGIONAL_RAIL,SUBURBAN"),
    TRAM("TRAM"), METRO("SUBWAY"), FERRY("FERRY"), CABLE("FUNICULAR,AERIAL_LIFT"),
    TROLLEYBUS("BUS"),
}

data class TransitOptions(
    val modes: Set<TransitModeFilter> = TransitModeFilter.entries.toSet(),
    val direct: Boolean = false,
    val bicycle: Boolean = false,
    val wheelchair: Boolean = false,
    val maxTransfers: Int? = null,
    val maxWalkMinutes: Int? = null,
    val minTransferMinutes: Int? = null,
) {
    internal fun query(): String = buildString {
        if (modes.size != TransitModeFilter.entries.size) append("&transitModes=" + modes.flatMap { it.apiModes.split(',') }.distinct().joinToString(","))
        if (direct) append("&maxTransfers=0")
        else if (maxTransfers != null && maxTransfers >= 0) append("&maxTransfers=$maxTransfers")
        if (bicycle) append("&requireBikeTransport=true")
        if (wheelchair) append("&pedestrianProfile=WHEELCHAIR&useRoutedTransfers=true")
        if (maxWalkMinutes != null && maxWalkMinutes > 0) append("&maxPreTransitTime=${maxWalkMinutes * 60}&maxPostTransitTime=${maxWalkMinutes * 60}")
        if (minTransferMinutes != null && minTransferMinutes > 0) append("&minTransferTime=$minTransferMinutes")
    }

    fun accepts(trip: TransitTrip): Boolean {
        val rides = trip.rides
        if (rides.isEmpty() || modes.isEmpty()) return false
        if (direct && trip.transfers > 0) return false
        if (maxTransfers != null && trip.transfers > maxTransfers) return false
        if (maxWalkMinutes != null && trip.walkSeconds > maxWalkMinutes * 60) return false
        if (wheelchair && rides.any { !it.wheelchairAccessible }) return false
        if (bicycle && rides.any { !it.bikesAllowed }) return false
        if (modes.size != TransitModeFilter.entries.size) {
            val accepted = modes.filter { it != TransitModeFilter.TROLLEYBUS }.flatMap { it.apiModes.split(',') }.toMutableSet()
            if (TransitModeFilter.TROLLEYBUS in modes) accepted += "TROLLEYBUS"
            if (TransitModeFilter.TRAIN in modes) accepted += listOf("RAIL", "TRAIN")
            if (TransitModeFilter.METRO in modes) accepted += "METRO"
            if (TransitModeFilter.TRAM in modes) accepted += listOf("LIGHT_RAIL", "STREETCAR")
            if (TransitModeFilter.CABLE in modes) accepted += "CABLE_CAR"
            if (rides.any { it.mode.uppercase() !in accepted }) return false
        }
        if (minTransferMinutes != null && rides.zipWithNext().any { (before, after) ->
                val arrival = before.arrive
                val departure = after.depart
                !after.continuesFromPrevious &&
                    (arrival == null || departure == null || departure - arrival < minTransferMinutes * 60_000L)
            }) return false
        return true
    }


}

/** One part of a transit trip: a walk, or a ride on one line between two stops. Times are epoch millis. */
data class TransitLeg(
    val isWalk: Boolean,
    val mode: String,
    var line: String = "",
    var color: Long? = null,
    var textColor: Long? = null,
    var headsign: String? = null,
    val fromName: String = "",
    val toName: String = "",
    val depart: Long? = null,
    val arrive: Long? = null,
    val durationSeconds: Double = 0.0,
    var distanceMeters: Double = 0.0,
    var stops: Int = 0,
    var delayMinutes: Int? = null,
    var path: List<LatLng> = emptyList(),
    var calls: List<TransitCall> = emptyList(),
    var tripId: String? = null,
    var walkSteps: List<Maneuver> = emptyList(),
    var notices: List<TransitNotice> = emptyList(),
    var cancelled: Boolean = false,
    var operator: TransitOperator? = null,
    var wheelchairAccessible: Boolean = false,
    var bikesAllowed: Boolean = false,
    var reservationRequired: Boolean = false,
    var trainName: String? = null,
    var scheduledDeparture: Long? = null,
    var scheduledArrival: Long? = null,
    var provider: TransitProviderId = TransitProviderId.TRANSITOUS,
    var obehyTripId: String? = null,
    var obehyServiceDate: String? = null,
    var obehyRouteId: String? = null,
    var continuesFromPrevious: Boolean = false,
    var realtimeKind: TransitRealtimeKind = TransitRealtimeKind.SCHEDULED,
    var stale: Boolean = false,
    var hasComposition: Boolean = false,
    var vehicleId: String? = null,
) {
    val vehicle: Vehicle get() = Vehicle.of(mode)
    val mapColor: Long get() = color ?: when (vehicle) {
        Vehicle.WALK -> 0x64748B
        Vehicle.BUS -> 0x1B58B8
        Vehicle.TROLLEYBUS -> 0x0E7490
        Vehicle.TRAM -> 0xB52B45
        Vehicle.METRO -> 0x107564
        Vehicle.TRAIN -> 0x6543A5
        Vehicle.FERRY -> 0x0B697F
        Vehicle.OTHER -> 0x576880
    }

    enum class Vehicle {
        WALK, BUS, METRO, TRAM, TRAIN, FERRY, TROLLEYBUS, OTHER;

        companion object {
            fun of(mode: String): Vehicle = when (mode.uppercase()) {
                "WALK", "BIKE", "CAR", "RENTAL" -> WALK
                "TROLLEYBUS" -> TROLLEYBUS
                "BUS", "COACH", "ODM", "FLEX" -> BUS
                "SUBWAY", "METRO" -> METRO
                "TRAM", "LIGHT_RAIL", "STREETCAR", "CABLE_CAR", "FUNICULAR", "AERIAL_LIFT" -> TRAM
                "FERRY" -> FERRY
                else -> if (mode.equals("TRAIN", ignoreCase = true) || mode.contains("RAIL", ignoreCase = true) || mode.equals("SUBURBAN", ignoreCase = true) || mode.equals("LONG_DISTANCE", ignoreCase = true)) TRAIN else OTHER
            }
        }
    }
}

/** One way to get there by public transit. */
data class TransitTrip(
    val depart: Long?,
    val arrive: Long?,
    val durationSeconds: Double,
    val transfers: Int,
    val legs: List<TransitLeg>,
    val id: String = UUID.randomUUID().toString(),
    val itineraryId: String? = null,
    val fares: List<TransitFareGroup> = emptyList(),
    val provider: TransitProviderId = TransitProviderId.TRANSITOUS,
    val fallbackReason: String? = null,
) {
    val rides: List<TransitLeg> get() = legs.filter { !it.isWalk }
    val walkSeconds: Double get() = legs.filter { it.isWalk }.sumOf { it.durationSeconds }
    val path: List<LatLng> get() = legs.flatMap { it.path }.filter(LatLng::isWebMercatorCoordinate)
}

/** Keep provider indices intact for paging, live updates and tapping a sorted row. */
val fastestTransitOrder: Comparator<TransitTrip> = compareBy<TransitTrip> { it.durationSeconds }
    .thenBy { it.arrive ?: Long.MAX_VALUE }
    .thenBy { it.transfers }

fun List<TransitTrip>.fastestTripIndex(): Int =
    indices.minWithOrNull { a, b -> fastestTransitOrder.compare(this[a], this[b]) } ?: 0

/**
 * One MOTIS server (transitous.org, motis.obehy.cz) with its own endpoints, timeouts, caches and
 * failure cooldown. Every method mirrors the behavior callers know from `Transitous`, just bound
 * to this server; `object Transitous` delegates to [TransitousClient] for compatibility.
 */
class MotisClient(val base: String, val provider: TransitProviderId, val defaultTimeZone: String? = null) {
    private val planClient = Http.client(9)
    private val refreshClient = Http.client(6)
    private val headers = mapOf("User-Agent" to "Kite-Maps-Android (https://github.com/matteofx1/kite-maps)")

    /** After a network or 5xx failure the provider is skipped briefly so fallback starts fast. */
    @Volatile internal var blockedUntilMs = 0L

    internal fun coolingDown(): Boolean = System.currentTimeMillis() < blockedUntilMs

    internal fun noteFailure() { blockedUntilMs = System.currentTimeMillis() + FAILURE_COOLDOWN_MS }

    fun planURL(from: LatLng, to: LatLng, max: Int = 5, timeMillis: Long? = null, arriveBy: Boolean = false): String {
        var s = "$base/api/v1/plan?fromPlace=${from.lat.plain()},${from.lng.plain()}&toPlace=${to.lat.plain()},${to.lng.plain()}&numItineraries=$max"
        if (timeMillis != null) {
            s += "&time=" + Instant.ofEpochMilli(timeMillis).toString().replace(Regex("\\.\\d+Z$"), "Z")
            if (arriveBy) s += "&arriveBy=true"
        }
        return s
    }

    /** Trips leaving now, or around [timeMillis]. Throws on a network error. */
    suspend fun plan(
        from: LatLng, to: LatLng, timeMillis: Long? = null, arriveBy: Boolean = false,
        options: TransitOptions = TransitOptions(),
        cursor: String? = null,
    ): TransitPage {
        if (options.modes.isEmpty()) return TransitPage(emptyList(), provider = provider)
        if (coolingDown()) throw KiteError.http(503)
        val legacyUrl = planURL(from, to, timeMillis = timeMillis, arriveBy = arriveBy)
        val modernUrl = legacyUrl.replace("/api/v1/", "/api/v6/") + "&withFares=true" + options.query()
        val request = if (cursor != null) "$modernUrl&pageCursor=${urlEnc(cursor)}" else modernUrl
        val modern = Http.getOrNull(request, headers, planClient)
        if (modern == null || modern.code == 429 || modern.code >= 500) noteFailure()
        if (modern?.ok == true) return withContext(Dispatchers.Default) {
            val page = parsePage(modern.body)
            val trips = page.trips.filter(options::accepts)
            page.copy(trips = trips, status = if (trips.isEmpty()) TransitQueryStatus.NO_RESULTS else TransitQueryStatus.OK)
        }
        if (cursor != null || options != TransitOptions() || modern?.code !in setOf(404, 405, 410)) {
            throw KiteError.http(modern?.code ?: 503)
        }
        val legacy = Http.get(legacyUrl, headers, planClient)
        if (legacy.code >= 500) noteFailure()
        if (!legacy.ok) throw KiteError.http(legacy.code)
        return withContext(Dispatchers.Default) { TransitPage(parse(legacy.body), provider = provider) }
    }

    suspend fun fetchTripLeg(tripId: String): TransitLeg? {
        val response = Http.getOrNull("$base/api/v6/trip?tripId=${urlEnc(tripId)}&withScheduledSkippedStops=true",
            headers, refreshClient)?.takeIf { it.ok } ?: return null
        return withContext(Dispatchers.Default) {
            val row = Json.obj(response.body)?.get("legs").asMaps()?.firstOrNull { it["tripId"] == tripId }
                ?: Json.obj(response.body)?.get("legs").asMaps()?.firstOrNull()
                ?: return@withContext null
            leg(row).takeIf { !it.isWalk && it.calls.size >= 2 }
        }
    }

    suspend fun selectedDeparture(departure: Transitous.Departure): TransitTrip? {
        val id = departure.tripId ?: return null
        val response = Http.getOrNull("$base/api/v6/trip?tripId=${urlEnc(id)}&withScheduledSkippedStops=true",
            headers, refreshClient)?.takeIf { it.ok } ?: return null
        return withContext(Dispatchers.Default) {
            val row = Json.obj(response.body)?.get("legs").asMaps()?.firstOrNull { it["tripId"] == id }
                ?: return@withContext null
            val ride = leg(row).takeIf { !it.isWalk && it.path.size >= 2 } ?: return@withContext null
            TransitTrip(ride.depart, ride.arrive, ride.durationSeconds, 0, listOf(ride), id = "departure:$id", provider = provider)
        }
    }

    /** Refresh the itinerary in one request. Keep the chosen vehicle IDs and transfer order. */
    suspend fun refresh(trip: TransitTrip): TransitTrip? {
        val id = trip.itineraryId ?: return null
        val response = Http.getOrNull("$base/api/v6/refresh-itinerary?itineraryId=${urlEnc(id)}&withFares=false", headers, refreshClient)
            ?.takeIf { it.ok } ?: return null
        return withContext(Dispatchers.Default) {
            val current = Json.obj(response.body)?.let(::itinerary) ?: return@withContext null
            val was = trip.rides.map { it.tripId }
            val fresh = current.rides.map { it.tripId }
            if (was != fresh || was.any { it == null }) return@withContext null
            val fares = if (current.legs.size == trip.legs.size &&
                current.legs.zip(trip.legs).all { (freshLeg, oldLeg) -> freshLeg.tripId == oldLeg.tripId && freshLeg.mode == oldLeg.mode })
                trip.fares else emptyList()
            var rideIndex = 0
            val legs = current.legs.map { leg ->
                if (leg.isWalk) leg else {
                    val previous = trip.rides[rideIndex++]
                    leg.copy(operator = previous.operator ?: leg.operator, obehyTripId = previous.obehyTripId,
                        obehyServiceDate = previous.obehyServiceDate, obehyRouteId = previous.obehyRouteId,
                        hasComposition = previous.hasComposition, vehicleId = previous.vehicleId,
                        notices = (leg.notices + previous.notices).distinct())
                }
            }
            current.copy(id = trip.id, itineraryId = current.itineraryId ?: id, fares = fares, legs = legs, fallbackReason = trip.fallbackReason)
        }
    }

    /** When a regional feed has live times on its departures but not on the trip endpoint. */
    suspend fun localDeparture(leg: TransitLeg): TransitCall? {
        val call = leg.calls.firstOrNull() ?: return null
        val departure = leg.depart ?: return null
        if (leg.tripId == null || call.stopId == null || abs(System.currentTimeMillis() - departure) > 60 * 60_000) return null
        val update = departures(call.at, stopId = call.stopId, stopName = call.name)?.departures
            ?.firstOrNull { it.tripId == leg.tripId && it.delayMinutes != null } ?: return null
        return call.copy(departure = update.time, departureDelay = update.delayMinutes, platform = update.platform ?: call.platform)
    }

    /** Refreshes the same train/bus, identified by its service-day trip ID, not another departure on the line. */
    suspend fun live(leg: TransitLeg): TransitLive? = coroutineScope {
        val id = leg.tripId ?: return@coroutineScope null
        val gps = async {
            val trip = mbtaTripId(id) ?: return@async null
            val response = Http.getOrNull("https://api-v3.mbta.com/vehicles?filter%5Btrip%5D=${urlEnc(trip)}", headers, planClient)
            response?.takeIf { it.ok }?.let { parseMbtaVehicle(it.body, trip, System.currentTimeMillis()) }
        }
        val response = Http.getOrNull("$base/api/v6/trip?tripId=${urlEnc(id)}&withScheduledSkippedStops=true", headers, planClient)
        val data = response?.takeIf { it.ok }?.body
        val status = data?.let { withContext(Dispatchers.Default) { parseLive(it, leg, System.currentTimeMillis()) } }
        val vehicle = gps.await()
        if (status?.cancelled == true) return@coroutineScope status
        if (vehicle != null) return@coroutineScope (status ?: TransitLive(null, null, false, leg.notices)).copy(
            position = vehicle.at, gps = true, occupancy = vehicle.occupancy
        )
        if (status?.position != null) return@coroutineScope status

        // The map endpoint returns timed segments; the dot is interpolated, not reported by the vehicle.
        val now = System.currentTimeMillis()
        val progress = estimateMapSegment(leg, now) ?: return@coroutineScope status
        (status ?: TransitLive(null, null, false, leg.notices)).copy(position = progress)
    }

    private suspend fun estimateMapSegment(leg: TransitLeg, now: Long): LatLng? = withContext(Dispatchers.Default) {
        val start = leg.depart ?: return@withContext null
        val end = leg.arrive ?: return@withContext null
        if (leg.path.size < 2 || now !in (start - 30_000)..(end + 8 * 60_000)) return@withContext null
        val fraction = ((now - start).toDouble() / (end - start).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val center = Geo.point(leg.path, Geo.length(leg.path) * fraction)
        val b = OutdoorData.bounds(center, 2500.0)
        if (b.w >= b.e) return@withContext null
        val earlier = java.time.Instant.ofEpochMilli(now - 45_000).toString()
        val later = java.time.Instant.ofEpochMilli(now + 45_000).toString()
        val response = Http.getOrNull("$base/api/v6/map/trips?min=${b.s.plain()},${b.w.plain()}&max=${b.n.plain()},${b.e.plain()}" +
            "&zoom=14&precision=5&startTime=${urlEnc(earlier)}&endTime=${urlEnc(later)}", headers, planClient)
        response?.takeIf { it.ok }?.let { parseMapSegment(it.body, leg.tripId, now) }
    }

    internal fun parseMapSegment(data: ByteArray, tripId: String?, now: Long): LatLng? {
        if (tripId == null) return null
        return Json.parse(data).asMaps().orEmpty().firstNotNullOfOrNull { segment ->
            if (segment["realTime"] != true ||
                segment["trips"].asMaps()?.none { it["tripId"] == tripId } != false) return@firstNotNullOfOrNull null
            val start = date(segment["departure"]) ?: return@firstNotNullOfOrNull null
            val end = date(segment["arrival"]) ?: return@firstNotNullOfOrNull null
            if (end <= start || now !in start..end) return@firstNotNullOfOrNull null
            val line = (segment["polyline"] as? String)?.let { Geo.decodePolyline(it, 1e5) }.orEmpty()
            if (line.size < 2) return@firstNotNullOfOrNull null
            Geo.point(line, Geo.length(line) * (now - start).toDouble() / (end - start))
        }
    }

    internal fun parseLive(data: ByteArray, selected: TransitLeg, now: Long): TransitLive? {
        val raw = Json.obj(data)?.get("legs").asMaps()?.firstOrNull { it["tripId"] == selected.tripId } ?: return null
        val current = leg(raw)
        val board = matchTransitCall(current.calls, selected.calls.firstOrNull()?.stopId, selected.depart, TransitCall::departure)
        val exit = matchTransitCall(current.calls, selected.calls.lastOrNull()?.stopId, selected.arrive, TransitCall::arrival)
        val cancelled = current.cancelled || board?.cancelled == true || exit?.cancelled == true
        val position = if (raw["realTime"] == true && !cancelled) estimateVehicle(current, now) else null
        return TransitLive(board, exit, cancelled, (selected.notices + current.notices).distinct(), position, calls = current.calls)
    }

    fun timetablePosition(leg: TransitLeg, now: Long): LatLng? =
        if (leg.cancelled) null else estimateVehicle(leg, now, requireUpdates = false)

    private fun estimateVehicle(leg: TransitLeg, now: Long, requireUpdates: Boolean = true): LatLng? {
        if (leg.path.size < 2) return null
        val stop = leg.calls.firstOrNull { call ->
            !call.cancelled && call.arrival != null && call.departure != null && now in call.arrival..call.departure &&
                (!requireUpdates || call.arrivalDelay != null || call.departureDelay != null)
        }
        if (stop != null) return stop.at
        val (a, b) = leg.calls.filterNot { it.cancelled }.zipWithNext().firstOrNull { (a, b) ->
            a.departure != null && b.arrival != null && b.arrival > a.departure && now in a.departure..b.arrival &&
                (!requireUpdates || a.departureDelay != null || b.arrivalDelay != null)
        } ?: return null
        val fromTime = a.departure ?: return null
        val toTime = b.arrival ?: return null
        val distances = Geo.cumulative(leg.path)
        val from = Geo.project(a.at, leg.path, distances)
        val to = Geo.project(b.at, leg.path, distances)
        if (from.offset > 150 || to.offset > 150 || to.along < from.along) return null
        val fraction = (now - fromTime).toDouble() / (toTime - fromTime)
        return Geo.point(leg.path, from.along + fraction * (to.along - from.along), distances)
    }

    // Transitous prefixes GTFS trip IDs with the service date, time and feed ID.
    private fun mbtaTripId(id: String): String? =
        Regex("""^\d{8}_\d{2,3}:\d{2}_us-ma-MBTA_(.+)$""").matchEntire(id)?.groupValues?.get(1)

    internal fun parseMbtaVehicle(data: ByteArray, tripId: String, now: Long): Transitous.VehicleReport? =
        Json.obj(data)?.get("data").asMaps().orEmpty().firstNotNullOfOrNull { vehicle ->
            val trip = vehicle["relationships"].asMap()?.get("trip").asMap()?.get("data").asMap()
            if (trip?.get("id") != tripId) return@firstNotNullOfOrNull null
            val report = vehicle["attributes"].asMap() ?: return@firstNotNullOfOrNull null
            val updated = date(report["updated_at"]) ?: return@firstNotNullOfOrNull null
            if (now - updated !in -30_000L..90_000L) return@firstNotNullOfOrNull null
            val lat = report["latitude"].num()?.takeIf { it in -90.0..90.0 } ?: return@firstNotNullOfOrNull null
            val lng = report["longitude"].num()?.takeIf { it in -180.0..180.0 } ?: return@firstNotNullOfOrNull null
            val occupancy = when (report["occupancy_status"]) {
                "EMPTY" -> "Empty"
                "MANY_SEATS_AVAILABLE" -> "Many seats available"
                "FEW_SEATS_AVAILABLE" -> "Few seats available"
                "STANDING_ROOM_ONLY" -> "Standing room only"
                "CRUSHED_STANDING_ROOM_ONLY" -> "Very crowded"
                "FULL" -> "Full"
                "NOT_ACCEPTING_PASSENGERS" -> "Not accepting passengers"
                else -> null
            }
            Transitous.VehicleReport(LatLng(lat, lng), occupancy)
        }

    private data class CachedStops(val atMs: Long, val list: List<Transitous.Stop>)
    private val stopCache = object : LinkedHashMap<String, CachedStops>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedStops>?) = size > 16
    }

    private data class CachedNetworkLines(val atMs: Long, val list: List<Transitous.MapLine>)
    private val mapLinesCache = object : LinkedHashMap<String, CachedNetworkLines>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedNetworkLines>?) = size > 12
    }

    private data class CachedLiveVehicles(val atMs: Long, val list: List<ObehyVehicle>)
    private val mapVehiclesCache = object : LinkedHashMap<String, CachedLiveVehicles>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLiveVehicles>?) = size > 8
    }

    /**
     * Publiť-style colored network lines in [box] from MOTIS `/api/v6/map/trips` (deduplicated by hop & color,
     * with mode-colored fallback matching Publiť: red trams, blue buses, green trolleybuses, orange rail, teal metro).
     */
    // A dense city may exceed MOTIS's trip limit (422). Reduce the time span, keeping
    // the same area and modes. A rate limit is not a reason to try another API version.
    private suspend fun mapTrips(args: String, start: Long, end: Long): HttpResp? = withContext(Dispatchers.IO) {
        val pivot = System.currentTimeMillis().coerceIn(start, end)
        repeat(5) { attempt ->
            val from = pivot - (pivot - start) / (1 shl attempt)
            val until = pivot + (end - pivot) / (1 shl attempt)
            val query = "$args&startTime=${urlEnc(java.time.Instant.ofEpochMilli(from).toString())}" +
                "&endTime=${urlEnc(java.time.Instant.ofEpochMilli(until).toString())}"
            val response = Http.getOrNull("$base/api/v6/map/trips?$query", headers, planClient) ?: return@withContext null
            when (response.code) {
                404, 405 -> return@withContext Http.getOrNull("$base/api/v1/map/trips?$query", headers, planClient)?.takeIf { it.ok }
                422 -> Unit
                else -> return@withContext response.takeIf { it.ok }
            }
        }
        null
    }

    suspend fun mapNetworkLines(box: Box, zoom: Int): List<Transitous.MapLine>? {
        val z = zoom.coerceIn(4, 16)
        val step = if (z >= 13) 0.01 else 0.04
        val q = { v: Double -> (kotlin.math.round(v / step) * step).plain() }
        val key = "${q(box.s)},${q(box.w)},${q(box.n)},${q(box.e)}:$z"
        val now = System.currentTimeMillis()
        synchronized(mapLinesCache) {
            mapLinesCache[key]?.takeIf { now - it.atMs <= 180_000L }?.let { return it.list }
        }
        val windowMinutes = when {
            z >= 14 -> 25L
            z >= 12 -> 24L
            else -> 28L
        }
        val precision = if (z >= 14) 5 else 4
        val scale = if (precision == 5) 1e5 else 1e4
        val args = "min=${box.s.plain()},${box.w.plain()}&max=${box.n.plain()},${box.e.plain()}" +
            "&zoom=$z&precision=$precision"
        val r = mapTrips(args, now - 5 * 60_000L, now + windowMinutes * 60_000L) ?: return null
        return withContext(Dispatchers.Default) {
            val segments = Json.parse(r.body).asMaps().orEmpty()
            val out = LinkedHashMap<String, Transitous.MapLine>(minOf(segments.size, 1200))
            for (seg in segments) {
                val mode = (seg["mode"] as? String)?.trim()?.uppercase().orEmpty()
                if (mode.isEmpty() || mode == "AIRPLANE" || mode == "WALK") continue
                if (z < 10 && TransitLeg.Vehicle.of(mode) != TransitLeg.Vehicle.TRAIN) continue
                val rawPoly = seg["polyline"] as? String ?: continue
                val pts = Geo.decodePolyline(rawPoly, scale).filter { it.isWebMercatorCoordinate() }
                if (pts.size < 2) continue
                val vehicle = TransitLeg.Vehicle.of(mode)
                // Drop straight-line hops across a city without real track geometry (Publiť's isStrayStraight).
                if (pts.size <= 2 && (vehicle == TransitLeg.Vehicle.BUS || vehicle == TransitLeg.Vehicle.TRAM || vehicle == TransitLeg.Vehicle.TROLLEYBUS)) {
                    if (pts.first().distanceTo(pts.last()) > 2_500.0) continue
                }
                if (pts.size <= 2 && pts.first().distanceTo(pts.last()) > 120_000.0) continue
                val feedColor = Transitous.hex(seg["routeColor"])?.let { String.format("#%06X", it and 0xFFFFFF) }
                val colorHex = feedColor ?: TransitColors.baseModeHex(mode, vehicle)
                val trips = seg["trips"].asMaps().orEmpty()
                val lineName = trips.firstNotNullOfOrNull { t ->
                    (t["routeShortName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: (t["displayName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                }
                val fromId = seg["from"].asMap()?.get("stopId") as? String ?: "${pts.first().lat.plain()},${pts.first().lng.plain()}"
                val toId = seg["to"].asMap()?.get("stopId") as? String ?: "${pts.last().lat.plain()},${pts.last().lng.plain()}"
                val hopKey = if (pts.size <= 2) {
                    if (fromId <= toId) "$fromId-$toId|$colorHex|$mode" else "$toId-$fromId|$colorHex|$mode"
                } else {
                    "$fromId>$toId|$colorHex|$mode"
                }
                val existing = out[hopKey]
                if (existing == null) {
                    out[hopKey] = Transitous.MapLine(hopKey, mode, colorHex, pts, lineName)
                } else if (existing.line.isNullOrBlank() && !lineName.isNullOrBlank()) {
                    out[hopKey] = existing.copy(line = lineName)
                }
            }
            // Sort drawing order: buses at bottom, trams, metro, trains on top.
            // The server can group its response by operator. A prefix cap loses entire
            // modes. Keep the nearest segments per mode first, then fill available space.
            val selected = if (out.size <= 1600) out.values else {
                val center = LatLng((box.n + box.s) / 2, (box.e + box.w) / 2)
                val ordered = out.values.map { it to it.points[it.points.size / 2].distanceTo(center) }
                    .sortedBy { it.second }.map { it.first }
                val reserved = ordered.groupBy { TransitLeg.Vehicle.of(it.mode) }.values.flatMap { it.take(160) }
                (reserved + ordered).distinctBy { it.id }.take(1600)
            }
            selected.sortedBy {
                when (TransitLeg.Vehicle.of(it.mode)) {
                    TransitLeg.Vehicle.BUS -> 0
                    TransitLeg.Vehicle.TROLLEYBUS -> 1
                    TransitLeg.Vehicle.FERRY, TransitLeg.Vehicle.OTHER -> 2
                    TransitLeg.Vehicle.TRAM -> 3
                    TransitLeg.Vehicle.METRO -> 4
                    TransitLeg.Vehicle.TRAIN -> 5
                    TransitLeg.Vehicle.WALK -> 0
                }
            }
        }.also { parsed ->
            if (parsed.isNotEmpty()) synchronized(mapLinesCache) { mapLinesCache[key] = CachedNetworkLines(System.currentTimeMillis(), parsed) }
        }
    }

    /**
     * Publiť-style live & timetable-interpolated vehicles from MOTIS `/api/v6/map/trips`
     * for global coverage (Transitous) and automatic fallback in `BOTH` mode outside Czechia
     * or when Oběhy.cz returns empty / is rate-limited.
     */
    suspend fun mapLiveVehicles(box: Box, zoom: Int): List<ObehyVehicle>? {
        val z = zoom.coerceIn(10, 17)
        val step = if (z >= 14) 0.008 else 0.025
        val q = { v: Double -> (kotlin.math.round(v / step) * step).plain() }
        val key = "${q(box.s)},${q(box.w)},${q(box.n)},${q(box.e)}:$z"
        val now = System.currentTimeMillis()
        synchronized(mapVehiclesCache) {
            mapVehiclesCache[key]?.takeIf { now - it.atMs <= 4_000L }?.let { return it.list }
        }
        val precision = if (z >= 14) 5 else 4
        val scale = if (precision == 5) 1e5 else 1e4
        val args = "min=${box.s.plain()},${box.w.plain()}&max=${box.n.plain()},${box.e.plain()}" +
            "&zoom=$z&precision=$precision"
        val r = mapTrips(args, now - 90_000L, now + 90_000L) ?: return null
        return withContext(Dispatchers.Default) {
            val segments = Json.parse(r.body).asMaps().orEmpty()
            val out = LinkedHashMap<String, ObehyVehicle>(minOf(segments.size, 320))
            for (seg in segments) {
                val mode = (seg["mode"] as? String)?.trim()?.uppercase().orEmpty()
                if (mode.isEmpty() || mode == "AIRPLANE" || mode == "WALK") continue
                val dep = date(seg["departure"]) ?: continue
                val arr = date(seg["arrival"]) ?: continue
                if (arr <= dep || now < dep - 15_000L || now > arr + 15_000L) continue
                val rawPoly = seg["polyline"] as? String ?: continue
                val pts = Geo.decodePolyline(rawPoly, scale).filter { it.isWebMercatorCoordinate() }
                if (pts.size < 2) continue
                val fraction = ((now - dep).toDouble() / (arr - dep).toDouble()).coerceIn(0.0, 1.0)
                val (pos, bearing) = interpolateAlong(pts, fraction) ?: continue
                if (pos.lat !in box.s..box.n || pos.lng !in box.w..box.e) continue
                val realTime = seg["realTime"] as? Boolean ?: false
                val schedDep = date(seg["scheduledDeparture"])
                val delaySec = if (schedDep != null) ((dep - schedDep) / 1000L).toInt() else null
                val trips = seg["trips"].asMaps().orEmpty()
                val firstTrip = trips.firstOrNull()
                val tripId = (firstTrip?.get("tripId") as? String)?.takeIf { it.isNotBlank() }
                val line = (firstTrip?.get("routeShortName") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (firstTrip?.get("displayName") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val headsign = (firstTrip?.get("headsign") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (seg["to"].asMap()?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                val id = tripId ?: "motis:${provider.wire}:$mode:${line.orEmpty()}:${seg["from"].asMap()?.get("stopId")}:${dep}"
                if (id !in out) {
                    out[id] = ObehyVehicle(
                        id = id,
                        position = pos,
                        bearing = bearing,
                        reportedAt = now,
                        line = line,
                        mode = mode,
                        tripId = tripId,
                        serviceDate = null,
                        headsign = headsign,
                        delay = delaySec?.let { it / 60 },
                        source = if (realTime) "${provider.wire}-rt" else "${provider.wire}-tt",
                    )
                    if (out.size >= 360) break
                }
            }
            out.values.toList()
        }.also { parsed ->
            synchronized(mapVehiclesCache) { mapVehiclesCache[key] = CachedLiveVehicles(System.currentTimeMillis(), parsed) }
        }
    }

    private fun interpolateAlong(pts: List<LatLng>, fraction: Double): Pair<LatLng, Double?>? {
        if (pts.size < 2) return null
        val cum = DoubleArray(pts.size)
        var total = 0.0
        for (i in 1 until pts.size) {
            total += pts[i - 1].distanceTo(pts[i])
            cum[i] = total
        }
        if (total < 1.0) return pts.first() to null
        val target = total * fraction.coerceIn(0.0, 1.0)
        var segIdx = 0
        for (i in 1 until pts.size) {
            if (cum[i] >= target) { segIdx = i - 1; break }
            segIdx = i - 1
        }
        val a = pts[segIdx]
        val b = pts[(segIdx + 1).coerceAtMost(pts.lastIndex)]
        val segLen = (cum[segIdx + 1] - cum[segIdx]).coerceAtLeast(1e-6)
        val local = ((target - cum[segIdx]) / segLen).coerceIn(0.0, 1.0)
        val pos = LatLng(a.lat + (b.lat - a.lat) * local, a.lng + (b.lng - a.lng) * local)
        val bearing = Geo.bearing(a, b).takeIf { it.isFinite() }
        return pos to bearing
    }

    suspend fun stops(box: Box, grouped: Boolean = false): List<Transitous.Stop>? {
        val q = { v: Double -> (kotlin.math.round(v / 0.005) * 0.005).plain() }
        val key = "${q(box.s)},${q(box.w)},${q(box.n)},${q(box.e)}:$grouped"
        val now = System.currentTimeMillis()
        synchronized(stopCache) {
            stopCache[key]?.takeIf { now - it.atMs <= 5 * 60_000L }?.let { return it.list }
        }
        val args = "min=${box.s.plain()},${box.w.plain()}&max=${box.n.plain()},${box.e.plain()}&grouped=$grouped"
        val r = withContext(Dispatchers.IO) {
            Http.getOrNull("$base/api/v6/map/stops?$args", headers, planClient)?.takeIf { it.ok }
                ?: Http.getOrNull("$base/api/v1/map/stops?$args", headers, planClient)?.takeIf { it.ok }
        } ?: return null
        return withContext(Dispatchers.Default) {
            Json.parse(r.body).asMaps()?.mapNotNull { s ->
                val id = s["stopId"] as? String ?: return@mapNotNull null
                val at = point(s) ?: return@mapNotNull null
                val modes = s["modes"].asList().orEmpty().mapNotNull { (it as? String)?.let(TransitLeg.Vehicle::of) }.toSet()
                Transitous.Stop(id, (s["parentId"] as? String)?.takeIf(String::isNotBlank), (s["name"] as? String).orEmpty(), at,
                    modes, s["importance"].num() ?: 0.0, provider = provider)
            }
        }?.also { parsed ->
            synchronized(stopCache) { stopCache[key] = CachedStops(System.currentTimeMillis(), parsed) }
        }
    }

    suspend fun nearbyDepartures(point: LatLng, radiusMeters: Int): List<Transitous.Departure>? {
        val coords = "${point.lat.plain()},${point.lng.plain()}"
        val response = Http.getOrNull("$base/api/v6/stoptimes?center=$coords&radius=$radiusMeters&exactRadius=true&n=40",
            headers, planClient)?.takeIf { it.ok } ?: return null
        return withContext(Dispatchers.Default) {
            parseStopTimes(response.body)
                .distinctBy { listOf(it.tripId ?: it.line, it.headsign, it.stopName, it.time) }
                .sortedBy { it.time }
        }
    }

    /** A map icon identifies one platform or a station and its own platforms. */
    suspend fun departuresAtStop(
        place: Place, resolvedId: String? = null,
        timeMillis: Long? = null, arriveBy: Boolean = false, cursor: String? = null,
    ): Transitous.Board? {
        val explicitPlatform = place.id.startsWith(TransitMapStop.PLATFORM_PREFIX)
        val station = TransitMapStop.isStation(place) || !explicitPlatform
        val directId = when {
            explicitPlatform -> place.id.removePrefix(TransitMapStop.PLATFORM_PREFIX)
            place.id.startsWith(TransitMapStop.STATION_PREFIX) -> place.id.removePrefix(TransitMapStop.STATION_PREFIX)
            else -> resolvedId
        }
        val stopIds = mutableListOf<String>()
        if (directId != null) {
            stopIds += directId
        } else {
            val nearby = stops(OutdoorData.bounds(place.location, 180.0)).orEmpty()
            val primary = matchMapStop(place, nearby) ?: return null
            val primaryId = if (station) primary.parentId ?: primary.id else primary.id
            stopIds += primaryId
            // Also include any other nearby platforms/stops sharing the same name within 85 m
            // (e.g. a tram stop and adjacent bus stop that share one square name like "Tržnice").
            val wantedKey = TransitMapStop.nameKey(primary.name)
            for (alt in nearby) {
                if (alt.at.distanceTo(place.location) <= 85.0 && TransitMapStop.nameKey(alt.name) == wantedKey) {
                    val altId = alt.parentId ?: alt.id
                    if (altId !in stopIds) stopIds += altId
                    if (stopIds.size >= 3) break
                }
            }
        }
        val pages = coroutineScope {
            stopIds.map { id ->
                async { stopTimesPage(id, n = 60, mode = null, stopName = place.name, exactStopId = id,
                    vehicle = null, includeChildStops = station, timeMillis = timeMillis, arriveBy = arriveBy, cursor = cursor) }
            }.mapNotNull { it.await() }
        }
        if (pages.isEmpty()) return null
        val rows = pages.flatMap { it.departures }
        return Transitous.Board(place.name, rows.distinctBy { listOf(it.tripId ?: it.line, it.stopId, it.time) }.sortedBy { it.time },
            stopIds.first(), provider = provider,
            status = if (rows.isEmpty()) TransitQueryStatus.NO_RESULTS else TransitQueryStatus.OK,
            nextCursor = pages.singleOrNull()?.next?.takeIf { stopIds.size == 1 }?.let { encodeProviderCursor(provider, it) },
            isSharedBoard = station)
    }

    private data class StopPage(val departures: List<Transitous.Departure>, val next: String?)

    suspend fun stopTimes(
        stopId: String, n: Int = 60, mode: String? = null, stopName: String = "",
        exactStopId: String? = null, vehicle: TransitLeg.Vehicle? = null, includeChildStops: Boolean = true,
        timeMillis: Long? = null, arriveBy: Boolean = false, cursor: String? = null,
    ): List<Transitous.Departure> = stopTimesPage(stopId, n, mode, stopName, exactStopId, vehicle, includeChildStops,
        timeMillis, arriveBy, cursor)?.departures.orEmpty()

    private suspend fun stopTimesPage(
        stopId: String, n: Int, mode: String?, stopName: String, exactStopId: String?, vehicle: TransitLeg.Vehicle?,
        includeChildStops: Boolean, timeMillis: Long?, arriveBy: Boolean, cursor: String?,
    ): StopPage? {
        val scope = if (!includeChildStops) "&radius=1&exactRadius=true" else ""
        val args = "stopId=${urlEnc(stopId)}&n=$n$scope${mode?.let { "&mode=$it" }.orEmpty()}${timeSuffix(timeMillis, arriveBy, cursor)}"
        val modern = Http.getOrNull("$base/api/v6/stoptimes?$args", headers, planClient)
        val payload = modern?.takeIf { it.ok } ?: if (cursor == null && !arriveBy && modern?.code in setOf(404, 405, 410)) {
            Http.getOrNull("$base/api/v1/stoptimes?$args", headers, planClient)?.takeIf { it.ok }
        } else null
        if (payload == null) {
            if (modern == null || modern.code == 429 || modern.code >= 500) noteFailure()
            return null
        }
        return withContext(Dispatchers.Default) {
            val rows = parseStopTimes(payload.body, stopName, exactStopId, vehicle, includeChildStops, arrivals = arriveBy)
            val next = (Json.obj(payload.body)?.get("nextPageCursor") as? String)?.takeIf(String::isNotBlank)
            StopPage(rows, next)
        }
    }

    private fun timeSuffix(timeMillis: Long?, arriveBy: Boolean, cursor: String?): String = buildString {
        if (timeMillis != null) append("&time=" + Instant.ofEpochMilli(timeMillis).toString())
        if (arriveBy) append("&arriveBy=true&direction=LATER")
        if (cursor != null) append("&pageCursor=${urlEnc(cursor)}")
    }

    internal fun matchMapStop(place: Place, candidates: List<Transitous.Stop>): Transitous.Stop? {
        val vehicle = TransitMapStop.vehicle(place)
        val station = TransitMapStop.isStation(place)
        val name = TransitMapStop.nameKey(place.name)
        val generic = name in setOf("", "transit stop", "zastavka", "bus stop", "tram stop", "railway station")
        val platformCounts = if (station) candidates.groupingBy { it.parentId ?: it.id }.eachCount() else emptyMap()
        return candidates.asSequence()
            .filter { vehicle == null || it.vehicles.isEmpty() || vehicle in it.vehicles }
            .map { stop ->
                val candidateName = TransitMapStop.nameKey(stop.name)
                val difference = when {
                    !generic && name == candidateName -> 0
                    !generic && minOf(name.length, candidateName.length) >= 6 &&
                        (name.endsWith(" $candidateName") || candidateName.endsWith(" $name")) -> 1
                    generic && stop.at.distanceTo(place.location) <= 32.0 -> 2
                    else -> 3
                }
                (stop to difference)
            }.filter { (stop, difference) -> difference < 3 && stop.at.distanceTo(place.location) <= 160.0 }
            .minWithOrNull(compareBy<Pair<Transitous.Stop, Int>> { it.second }
                .thenBy { if (station) 0.0 else it.first.at.distanceTo(place.location) }
                .thenBy { if (vehicle != null && vehicle in it.first.vehicles) 0 else 1 }
                .thenBy { if (station) -it.first.importance else 0.0 }
                .thenBy { -(platformCounts[it.first.parentId ?: it.first.id] ?: 0) }
                .thenBy { it.first.at.distanceTo(place.location) })?.first
    }

    /** Query the selected station directly, or find the nearest one for a place from another map. */
    suspend fun departures(point: LatLng, radius: Double = 150.0, stopId: String? = null, stopName: String = ""): Transitous.Board? {
        val nearest = if (stopId != null) emptyList() else stops(OutdoorData.bounds(point, radius)).orEmpty()
            .sortedBy { it.at.distanceTo(point) }
        val wanted = Place.fold(stopName.trim())
        val first = nearest.firstOrNull { wanted.isNotEmpty() && Place.fold(it.name.trim()) == wanted }
            ?: nearest.firstOrNull()
        val name = first?.name ?: stopName
        val ids = if (stopId != null) listOf(stopId) else {
            first ?: return null
            val distance = first.at.distanceTo(point)
            (listOf(first) + nearest.filter {
                it.name == name || wanted.isBlank() && it.at.distanceTo(point) - distance < 25
            }).map { it.parentId ?: it.id }.distinct().take(4)
        }
        val all = mutableListOf<Transitous.Departure>()
        for (id in ids) {
            val args = "stopId=${urlEnc(id)}&n=30"
            val d = Http.getOrNull("$base/api/v6/stoptimes?$args", headers, planClient)?.takeIf { it.ok }
                ?: Http.getOrNull("$base/api/v5/stoptimes?$args", headers, planClient)?.takeIf { it.ok }
                ?: Http.getOrNull("$base/api/v1/stoptimes?$args", headers, planClient)?.takeIf { it.ok } ?: continue
            all += parseStopTimes(d.body, name)
        }
        if (all.isEmpty()) return null
        val seen = HashSet<String>()
        return Transitous.Board(name, all.sortedBy { it.time }.filter { seen.add("${it.line}|${it.headsign}|${it.time}") }, provider = provider)
    }

    fun parseStopTimes(data: ByteArray, stopName: String = "", exactStopId: String? = null,
                       vehicle: TransitLeg.Vehicle? = null, includeChildStops: Boolean = true,
                       arrivals: Boolean = false): List<Transitous.Departure> {
        val list = Json.obj(data)?.get("stopTimes").asMaps() ?: return emptyList()
        return list.mapNotNull { st ->
            val place = st["place"].asMap() ?: emptyMap()
            // Strict exact-stop filter: a platform board must never leak sibling platforms
            // (such as U Bystřičky's :1 and :2 poles) before any deduplication or merging.
            if (exactStopId != null && !includeChildStops && place["stopId"] != exactStopId)
                return@mapNotNull null
            if (exactStopId != null && includeChildStops && place["stopId"] != exactStopId && place["parentId"] != exactStopId)
                return@mapNotNull null
            val mode = passengerMode(st)
            if (vehicle != null && TransitLeg.Vehicle.of(mode) != vehicle) return@mapNotNull null
            if (st["tripCancelled"] == true || place["cancelled"] == true) return@mapNotNull null
            val time = date(place[if (arrivals) "arrival" else "departure"]) ?: return@mapNotNull null
            var delay: Int? = null
            if (st["realTime"] == true) date(place[if (arrivals) "scheduledArrival" else "scheduledDeparture"])?.let { delay = ((time - it) / 60_000.0).roundToInt() }
            val line = listOf(st["routeShortName"], st["displayName"], st["routeLongName"]).mapNotNull { (it as? String)?.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
            val name = (place["name"] as? String)?.takeIf(String::isNotBlank) ?: stopName
            val end = st[if (arrivals) "tripFrom" else "tripTo"].asMap()?.get("name") as? String
            if (!arrivals && end != null && (end == stopName || end == name)) return@mapNotNull null
            var headsign = if (arrivals) end.orEmpty() else st["headsign"] as? String ?: ""
            if (!end.isNullOrEmpty() && (headsign.isEmpty() || headsign == stopName)) headsign = end
            Transitous.Departure(line, mode, hex(st["routeColor"]), hex(st["routeTextColor"]), headsign, time, delay,
                st["tripId"] as? String, (place["track"] ?: place["scheduledTrack"]) as? String, name.takeIf(String::isNotBlank),
                provider = provider, stopId = place["stopId"] as? String, sequence = st["sequence"].int(),
                realtimeKind = if (st["realTime"] == true) TransitRealtimeKind.ESTIMATED else TransitRealtimeKind.SCHEDULED)
        }
    }

    /** Keep consecutive in-view track segments, including a point across each edge so pans don't expose a cut. */
    fun trackPieces(points: List<LatLng>, south: Double, west: Double, north: Double, east: Double): List<List<LatLng>> = buildList {
        var start = -1
        for (index in 1 until points.size) {
            val a = points[index - 1]
            val b = points[index]
            val nearView = maxOf(a.lat, b.lat) >= south && minOf(a.lat, b.lat) <= north &&
                maxOf(a.lng, b.lng) >= west && minOf(a.lng, b.lng) <= east
            if (nearView) {
                if (start < 0) start = index - 1
            } else if (start >= 0) {
                add(points.subList(start, index))
                start = -1
            }
        }
        if (start >= 0) add(points.subList(start, points.size))
    }

    fun parseLines(data: ByteArray): List<Transitous.Line> {
        val root = Json.obj(data) ?: return emptyList()
        val routes = root["routes"].asMaps() ?: return emptyList()
        val polys = root["polylines"].asMaps() ?: return emptyList()
        val out = mutableListOf<Transitous.Line>()
        for (p in polys) {
            val rs = (p["routeIndexes"].asList() ?: emptyList()).mapNotNull { it.int()?.let { i -> routes.getOrNull(i) } }
            val enc = p["polyline"].asMap() ?: continue
            val pts = enc["points"] as? String ?: continue
            val precision = (enc["precision"].int() ?: 6).coerceIn(5, 7)
            val line = Geo.decodePolyline(pts, 10.0.pow(precision))
            if (line.size < 2) continue
            if (line.any { !it.isWebMercatorCoordinate() }) continue
            // A road segment can carry both tram and bus routes. Keep each mode independently.
            val groups = rs.groupBy { TransitLeg.Vehicle.of(it["mode"] as? String ?: "") }
            for ((vehicle, routesHere) in groups) {
                if (vehicle == TransitLeg.Vehicle.WALK || vehicle == TransitLeg.Vehicle.OTHER) continue
                val mode = routesHere.first()["mode"] as? String ?: continue
                val urban = vehicle != TransitLeg.Vehicle.TRAIN
                if (vehicle != TransitLeg.Vehicle.METRO && Geo.length(line) / (line.size - 1) > (if (urban) 2500 else 12000)) continue
                val feeds = routesHere.flatMap { it["transitRoutes"].asMaps().orEmpty() }
                val color = feeds.firstNotNullOfOrNull { hex(it["color"]) }
                    ?: TransitColors.baseModeHex(mode, vehicle).removePrefix("#").toLong(16)
                val names = feeds.mapNotNull { it["shortName"] as? String }.distinct().sorted()
                out.add(Transitous.Line(line, color, vehicle == TransitLeg.Vehicle.METRO || vehicle == TransitLeg.Vehicle.TRAM, names, mode))
            }
        }
        return out
    }

    /** How the last [lines] request went, for the build's log. */
    @Volatile var linesNote = ""

    private data class CachedLines(val atMs: Long, val list: List<Transitous.Line>)
    private val lineCache = object : LinkedHashMap<String, CachedLines>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLines>?) = size > 12
    }

    suspend fun lines(south: Double, west: Double, north: Double, east: Double, zoom: Int): List<Transitous.Line>? {
        val q = { v: Double -> (kotlin.math.round(v / 0.02) * 0.02).plain() }
        val key = "${q(south)},${q(west)},${q(north)},${q(east)}:$zoom"
        val now = System.currentTimeMillis()
        synchronized(lineCache) {
            lineCache[key]?.takeIf { now - it.atMs <= 10 * 60_000L }?.let { return it.list }
        }
        val started = System.currentTimeMillis()
        val r = withContext(Dispatchers.IO) {
            try { Http.get("$base/api/experimental/map/routes?min=${south.plain()},${west.plain()}&max=${north.plain()},${east.plain()}&zoom=$zoom", headers, planClient) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { linesNote = "${e.javaClass.simpleName}: ${e.message} after ${System.currentTimeMillis() - started} ms"; null }
        } ?: return null
        linesNote = "HTTP ${r.code}, ${r.body.size} bytes in ${System.currentTimeMillis() - started} ms" +
            if (r.code != 200) ": " + r.text.take(120) else ""
        if (r.code != 200) return null
        return withContext(Dispatchers.Default) { parseLines(r.body) }.also { parsed ->
            if (parsed.isNotEmpty()) synchronized(lineCache) { lineCache[key] = CachedLines(System.currentTimeMillis(), parsed) }
        }
    }

    fun parse(data: ByteArray): List<TransitTrip> = parsePage(data).trips

    internal fun parsePage(data: ByteArray): TransitPage {
        val root = Json.obj(data) ?: return TransitPage(emptyList(), provider = provider)
        val seen = HashSet<String>()
        val trips = root["itineraries"].asMaps().orEmpty().mapNotNull(::itinerary)
            .filter { seen.add(it.rides.joinToString(",") { r -> r.line } + "|${(it.depart ?: 0) / 1000}") }
        fun cursor(key: String) = (root[key] as? String)?.takeIf(String::isNotBlank)
        return TransitPage(trips, cursor("previousPageCursor"), cursor("nextPageCursor"), provider = provider)
    }

    private fun itinerary(it: Map<String, Any?>): TransitTrip? {
        val rawLegs = it["legs"].asMaps() ?: return null
        val legs = rawLegs.map { leg(it) }
        if (legs.none { !it.isWalk }) return null
        val start = date(it["startTime"])
        val end = date(it["endTime"])
        val dur = it["duration"].num() ?: if (start != null && end != null) (end - start) / 1000.0 else 0.0
        val transfers = it["transfers"].int() ?: maxOf(0, legs.count { !it.isWalk } - 1)
        val fares = it["fareTransfers"].asList().orEmpty().mapIndexedNotNull { index, value ->
            val group = value.asMap() ?: return@mapIndexedNotNull null
            val rides = rawLegs.indices.filter { !legs[it].isWalk && rawLegs[it]["fareTransferIndex"].int() == index }
            val byEffectiveLeg = group["effectiveFareLegProducts"].asList().orEmpty()
            val choices = when (group["rule"]) {
                "AB" -> emptyList()
                "A_AB" -> byEffectiveLeg.take(1)
                else -> byEffectiveLeg
            }.map { fareChoices(it) } + listOf(fareChoices(group["transferProducts"]))
            val available = choices.filter { it.isNotEmpty() }
            if (rides.isEmpty() || available.isEmpty()) null else TransitFareGroup(rides, available)
        }
        return TransitTrip(start, end, dur, transfers, legs,
            itineraryId = ((it["id"] ?: it["itineraryId"]) as? String)?.takeIf(String::isNotBlank), fares = fares, provider = provider)
    }

    private fun fareChoices(raw: Any?): List<TransitFare> = raw.asMaps().orEmpty().mapNotNull { product ->
        val name = (product["name"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val amount = product["amount"].num()?.takeIf(Double::isFinite) ?: return@mapNotNull null
        val currency = (product["currency"] as? String)?.takeIf {
            runCatching { java.util.Currency.getInstance(it) }.isSuccess
        } ?: return@mapNotNull null
        val category = (product["riderCategory"].asMap()?.get("riderCategoryName") as? String)?.takeIf(String::isNotBlank)
        TransitFare(name, amount, currency, category)
    }.distinct()

    private fun website(raw: Any?): String? {
        val value = (raw as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return null
        return value.takeIf { uri.scheme?.lowercase() in setOf("https", "http") && uri.host != null && uri.userInfo == null }
    }

    // Current MOTIS accepts trolleybuses under BUS. Extended GTFS type 800 identifies a trolleybus.
    private fun passengerMode(row: Map<String, Any?>): String {
        val mode = row["mode"] as? String ?: return ""
        val routeType = row["routeType"].int()
        return if (mode == "BUS" && routeType != null && routeType in 800..899) "TROLLEYBUS" else mode
    }

    private fun leg(l: Map<String, Any?>): TransitLeg {
        val mode = passengerMode(l)
        val from = l["from"].asMap() ?: emptyMap()
        val to = l["to"].asMap() ?: emptyMap()
        val start = date(l["startTime"])
        val end = date(l["endTime"])
        val dur = l["duration"].num() ?: if (start != null && end != null) (end - start) / 1000.0 else 0.0
        val out = TransitLeg(TransitLeg.Vehicle.of(mode) == TransitLeg.Vehicle.WALK, mode, fromName = from["name"] as? String ?: "",
            toName = to["name"] as? String ?: "", depart = start, arrive = end, durationSeconds = dur,
            distanceMeters = l["distance"].num() ?: 0.0, path = path(l).filter(LatLng::isWebMercatorCoordinate))
        if (out.path.size < 2) {
            val a = point(from)
            val b = point(to)
            if (a != null && b != null) out.path = listOf(a, b)
        }
        out.provider = provider
        if (out.isWalk) {
            if (out.distanceMeters == 0.0) out.distanceMeters = Geo.length(out.path)
            out.walkSteps = walkSteps(l["steps"].asMaps().orEmpty(), out.path)
            return out
        }
        out.line = listOf(l["routeShortName"], l["displayName"], l["routeLongName"]).mapNotNull { (it as? String)?.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        out.color = hex(l["routeColor"])
        out.textColor = hex(l["routeTextColor"])
        out.headsign = (l["headsign"] as? String)?.ifEmpty { null }
        val intermediate = l["intermediateStops"].asMaps().orEmpty()
        out.stops = intermediate.size + 1
        out.tripId = l["tripId"] as? String
        val operator = TransitOperator((l["agencyName"] as? String)?.takeIf(String::isNotBlank),
            website(l["ticketUrls"].asMap()?.get("web")), website(l["agencyFareUrl"]), website(l["agencyUrl"]))
        out.operator = operator.takeIf { it.name != null || it.ticketUrl != null || it.fareUrl != null || it.website != null }
        out.wheelchairAccessible = l["wheelchairAccessible"] == "ACCESSIBLE"
        out.bikesAllowed = l["bikesAllowed"] == true
        out.reservationRequired = l["reservation"] == "COMPULSORY"
        out.trainName = (l["tripShortName"] as? String)?.takeIf(String::isNotBlank)
        out.scheduledDeparture = date(l["scheduledStartTime"])
        out.scheduledArrival = date(l["scheduledEndTime"])
        out.cancelled = l["cancelled"] == true
        out.continuesFromPrevious = l["interlineWithPreviousLeg"] == true
        out.realtimeKind = if (l["realTime"] == true) TransitRealtimeKind.ESTIMATED else TransitRealtimeKind.SCHEDULED
        val stops = listOf(from) + intermediate + listOf(to)
        val realTime = l["realTime"] == true
        out.calls = stops.mapNotNull { stop ->
            val at = point(stop) ?: return@mapNotNull null
            val arrival = date(stop["arrival"])
            val departure = date(stop["departure"])
            TransitCall(stop["stopId"] as? String, (stop["name"] as? String).orEmpty(), at, arrival, departure,
                (stop["track"] ?: stop["scheduledTrack"]) as? String,
                delayMinutes(departure, stop["scheduledDeparture"], realTime, stop["departureTimestampReason"]),
                delayMinutes(arrival, stop["scheduledArrival"], realTime, stop["arrivalTimestampReason"]),
                stop["cancelled"] == true, scheduledArrival = date(stop["scheduledArrival"]),
                scheduledDeparture = date(stop["scheduledDeparture"]))
        }
        if (out.vehicle in setOf(TransitLeg.Vehicle.TRAM, TransitLeg.Vehicle.METRO, TransitLeg.Vehicle.TRAIN)) {
            out.path = withoutRailSpikes(out.path, out.calls)
        }
        if (out.distanceMeters == 0.0) out.distanceMeters = Geo.length(out.path)
        out.delayMinutes = out.calls.firstOrNull()?.departureDelay
            ?: delayMinutes(start, l["scheduledStartTime"], realTime, from["departureTimestampReason"])
        out.notices = notices(l) + stops.flatMap(::notices)
        out.notices = out.notices.distinct()
        return out
    }

    internal fun withoutRailSpikes(path: List<LatLng>, calls: List<TransitCall>): List<LatLng> {
        if (path.size < 3 || calls.size < 2) return path
        fun served(point: LatLng) = calls.any { it.at.distanceTo(point) <= 45 }
        val singleSpikes = path.filterIndexed { i, point ->
            if (i == 0 || i == path.lastIndex) return@filterIndexed true
            val before = path[i - 1]
            val after = path[i + 1]
            val shorterSide = minOf(before.distanceTo(point), point.distanceTo(after))
            shorterSide < 120 || before.distanceTo(after) >= 0.5 * shorterSide || served(point)
        }
        // Some bad shapes jump away and back through several adjacent points. Keep mapped stops
        // and regular turns. Replace only short vertex runs bounded by two long jumps.
        if (singleSpikes.size < 4) return singleSpikes
        val distances = Geo.cumulative(singleSpikes)
        return buildList {
            var start = 0
            while (start < singleSpikes.size) {
                val point = singleSpikes[start]
                add(point)
                var end = start + 1
                val last = minOf(start + 6, singleSpikes.lastIndex)
                if (last >= start + 2 && distances[start + 1] - distances[start] >= 100) {
                    for (candidate in last downTo start + 2) {
                        if (distances[candidate] - distances[candidate - 1] < 100) continue
                        val target = singleSpikes[candidate]
                        val chord = point.distanceTo(target)
                        val total = distances[candidate] - distances[start]
                        if (total - chord < 210 || total < chord * 1.95 || chord > 680) continue
                        val skipped = singleSpikes.subList(start + 1, candidate)
                        if (skipped.any(::served)) continue
                        val direct = listOf(point, target)
                        if (skipped.none { Geo.project(it, direct).offset >= 105 }) continue
                        end = candidate
                        break
                    }
                }
                start = end
            }
        }
    }

    /** Compare a direct walk with an itinerary, including the wait before a leave-now trip. */
    fun walkIsFaster(walkSeconds: Double, trips: List<TransitTrip>, at: Long, arriveBy: Boolean): Boolean {
        if (!walkSeconds.isFinite() || walkSeconds <= 0) return false
        val transitSeconds = trips.filter { trip -> trip.rides.none { it.cancelled } }.minOfOrNull { trip ->
            val total = if (arriveBy) trip.depart?.let { (at - it) / 1000.0 }
                else trip.arrive?.let { (it - at) / 1000.0 }
            maxOf(trip.durationSeconds, total ?: trip.durationSeconds)
        } ?: return true
        return walkSeconds + 30 < transitSeconds
    }

    private fun delayMinutes(actual: Long?, planned: Any?, live: Boolean, reason: Any?): Int? {
        if (!live || actual == null || reason == "NO_RT_DATA" || reason == "INCONSISTENT_RT") return null
        val scheduled = date(planned) ?: return null
        return ((actual - scheduled) / 60_000.0).roundToInt()
    }

    private fun notices(row: Map<String, Any?>): List<TransitNotice> = row["alerts"].asMaps().orEmpty().mapNotNull { item ->
        val title = (item["headerText"] as? String).orEmpty().trim()
        val message = (item["descriptionText"] as? String).orEmpty().trim()
        if (title.isBlank() && message.isBlank()) return@mapNotNull null
        val url = (item["url"] as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        TransitNotice(title, message, url)
    }

    private fun walkSteps(rows: List<Map<String, Any?>>, line: List<LatLng>): List<Maneuver> {
        if (rows.isEmpty() || line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val end = cum.last()
        val distance = rows.sumOf { it["distance"].num()?.coerceAtLeast(0.0) ?: 0.0 }
        if (end <= 0 || distance <= 0) return emptyList()
        var along = 0.0
        val steps = rows.mapIndexed { i, row ->
            val step = ((row["distance"].num() ?: 0.0) * end / distance).coerceAtLeast(0.0)
            val dir = (row["relativeDirection"] as? String).orEmpty().uppercase().replace('-', '_')
            val road = (row["streetName"] as? String)?.takeUnless { it.isBlank() || it == "unnamed" }
            val type = when (dir) {
                "LEFT", "TURN_LEFT" -> ManeuverType.TURN_LEFT
                "RIGHT", "TURN_RIGHT" -> ManeuverType.TURN_RIGHT
                "SLIGHTLY_LEFT", "SLIGHT_LEFT" -> ManeuverType.SLIGHT_LEFT
                "SLIGHTLY_RIGHT", "SLIGHT_RIGHT" -> ManeuverType.SLIGHT_RIGHT
                "HARD_LEFT", "SHARP_LEFT" -> ManeuverType.SHARP_LEFT
                "HARD_RIGHT", "SHARP_RIGHT" -> ManeuverType.SHARP_RIGHT
                else -> if (i == 0) ManeuverType.DEPART else ManeuverType.STRAIGHT
            }
            val instruction = when {
                dir.contains("ELEVATOR") -> "Take the elevator"
                dir.contains("STAIR") -> "Take the stairs"
                dir.contains("ESCALATOR") -> "Take the escalator"
                type in setOf(ManeuverType.TURN_LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT) -> "Turn left"
                type in setOf(ManeuverType.TURN_RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT) -> "Turn right"
                else -> "Continue"
            } + (road?.let { " on $it" } ?: "")
            Maneuver(type, instruction, Geo.point(line, along, cum), along, step, road,
                silent = i > 0 && type == ManeuverType.STRAIGHT && !dir.contains("STAIR") &&
                    !dir.contains("ELEVATOR") && !dir.contains("ESCALATOR")).also { along += step }
        }
        return steps + Maneuver(ManeuverType.ARRIVE, "You have arrived", line.last(), end, 0.0)
    }

    private fun path(l: Map<String, Any?>): List<LatLng> {
        val g = l["legGeometry"].asMap() ?: return emptyList()
        val pts = g["points"] as? String ?: return emptyList()
        if (pts.isEmpty()) return emptyList()
        val p = (g["precision"].int() ?: 6).coerceIn(5, 7)
        return Geo.decodePolyline(pts, 10.0.pow(p)).filter { it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
    }

    private fun point(o: Map<String, Any?>): LatLng? {
        val lat = o["lat"].num() ?: return null
        val lon = o["lon"].num() ?: return null
        return LatLng(lat, lon).takeIf(LatLng::isWebMercatorCoordinate)
    }

    fun hex(v: Any?): Long? {
        var s = (v as? String)?.trim() ?: return null
        if (s.isEmpty()) return null
        if (s.startsWith("#")) s = s.drop(1)
        return if (s.length == 6) s.toLongOrNull(16) else null
    }

    fun date(v: Any?): Long? {
        val s = v as? String ?: return null
        if (s.isEmpty()) return null
        return try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) {
            try { Instant.parse(s).toEpochMilli() } catch (e2: Exception) { null }
        }
    }

    companion object {
        /** How long a provider stays skipped after a network or 5xx failure. */
        internal const val FAILURE_COOLDOWN_MS = 15_000L
    }
}

val TransitousClient = MotisClient("https://api.transitous.org", TransitProviderId.TRANSITOUS, null)
val ObehyMotisClient = MotisClient("https://motis.obehy.cz", TransitProviderId.OBEHY_MOTIS, "Europe/Prague")

/**
 * Public transit directions from Transitous (transitous.org), keyless, with live delays where
 * agencies send them. A thin compatibility facade over [TransitousClient]: every method keeps its
 * old signature so all callers and tests keep compiling while other servers route through
 * [MotisClient] directly.
 */
object Transitous {
    const val base = "https://api.transitous.org"

    internal data class VehicleReport(val at: LatLng, val occupancy: String?)

    data class Departure(
        val line: String, val mode: String, val color: Long?, val textColor: Long?, val headsign: String,
        val time: Long, val delayMinutes: Int?, val tripId: String? = null, val platform: String? = null,
        val stopName: String? = null,
        val provider: TransitProviderId = TransitProviderId.TRANSITOUS,
        val obehyTripId: String? = null, val serviceDate: String? = null, val routeId: String? = null,
        val stopId: String? = null, val sequence: Int? = null,
        val realtimeKind: TransitRealtimeKind = TransitRealtimeKind.SCHEDULED,
        val stale: Boolean = false, val cancelled: Boolean = false, val stepFree: String? = null,
        val alertIds: List<String> = emptyList(), val vehicleId: String? = null,
    ) {
        val vehicle get() = TransitLeg.Vehicle.of(mode)
    }

    data class Board(
        val stop: String, val departures: List<Departure>, val stopId: String? = null,
        val provider: TransitProviderId = TransitProviderId.TRANSITOUS,
        val fallbackReason: String? = null,
        val status: TransitQueryStatus = TransitQueryStatus.OK,
        val nextCursor: String? = null,
        val generatedAt: Long = System.currentTimeMillis(),
        val isSharedBoard: Boolean = false,
    )

    data class Stop(
        val id: String, val parentId: String?, val name: String, val at: LatLng,
        val vehicles: Set<TransitLeg.Vehicle> = emptySet(), val importance: Double = 0.0,
        val provider: TransitProviderId = TransitProviderId.TRANSITOUS,
    ) {
        val vehicle: TransitLeg.Vehicle? get() = vehicles.singleOrNull()
        fun asPlace(grouped: Boolean = false) = Place(
            if (grouped) TransitMapStop.STATION_PREFIX + (parentId ?: id) else TransitMapStop.PLATFORM_PREFIX + id,
            name, at, provider.wire,
            category = vehicle?.let(TransitMapStop::category) ?: "Transit stop")
    }

    /** A stretch of metro or rail track with its lines' color, for the transit map layer. */
    data class Line(val points: List<LatLng>, val color: Long, val metro: Boolean, val names: List<String>, val mode: String = "RAIL")

    /** A colored transit network line segment from MOTIS `/map/trips` (Publiť-style). */
    data class MapLine(val id: String, val mode: String, val colorHex: String, val points: List<LatLng>, val line: String? = null)

    fun planURL(from: LatLng, to: LatLng, max: Int = 5, timeMillis: Long? = null, arriveBy: Boolean = false): String =
        TransitousClient.planURL(from, to, max, timeMillis, arriveBy)

    suspend fun plan(
        from: LatLng, to: LatLng, timeMillis: Long? = null, arriveBy: Boolean = false,
        options: TransitOptions = TransitOptions(),
        cursor: String? = null,
    ): TransitPage = TransitousClient.plan(from, to, timeMillis, arriveBy, options, cursor)

    suspend fun selectedDeparture(departure: Departure): TransitTrip? = TransitousClient.selectedDeparture(departure)

    suspend fun refresh(trip: TransitTrip): TransitTrip? = TransitousClient.refresh(trip)

    suspend fun localDeparture(leg: TransitLeg): TransitCall? = TransitousClient.localDeparture(leg)

    suspend fun live(leg: TransitLeg): TransitLive? = TransitousClient.live(leg)

    fun timetablePosition(leg: TransitLeg, now: Long): LatLng? = TransitousClient.timetablePosition(leg, now)

    internal fun parseMbtaVehicle(data: ByteArray, tripId: String, now: Long): VehicleReport? =
        TransitousClient.parseMbtaVehicle(data, tripId, now)

    internal fun parseMapSegment(data: ByteArray, tripId: String?, now: Long): LatLng? =
        TransitousClient.parseMapSegment(data, tripId, now)

    internal fun parseLive(data: ByteArray, selected: TransitLeg, now: Long): TransitLive? =
        TransitousClient.parseLive(data, selected, now)

    suspend fun stops(box: Box, grouped: Boolean = false): List<Stop>? = TransitousClient.stops(box, grouped)

    suspend fun nearbyDepartures(point: LatLng, radiusMeters: Int): List<Departure>? =
        TransitousClient.nearbyDepartures(point, radiusMeters)

    suspend fun departuresAtStop(
        place: Place, resolvedId: String? = null,
        timeMillis: Long? = null, arriveBy: Boolean = false, cursor: String? = null,
    ): Board? = TransitousClient.departuresAtStop(place, resolvedId, timeMillis, arriveBy, cursor)

    suspend fun stopTimes(
        stopId: String, n: Int = 60, mode: String? = null, stopName: String = "",
        exactStopId: String? = null, vehicle: TransitLeg.Vehicle? = null, includeChildStops: Boolean = true,
        timeMillis: Long? = null, arriveBy: Boolean = false, cursor: String? = null,
    ): List<Departure> = TransitousClient.stopTimes(stopId, n, mode, stopName, exactStopId, vehicle, includeChildStops, timeMillis, arriveBy, cursor)

    internal fun matchMapStop(place: Place, candidates: List<Stop>): Stop? =
        TransitousClient.matchMapStop(place, candidates)

    suspend fun departures(point: LatLng, radius: Double = 150.0, stopId: String? = null, stopName: String = ""): Board? =
        TransitousClient.departures(point, radius, stopId, stopName)

    fun parseStopTimes(data: ByteArray, stopName: String = "", exactStopId: String? = null,
                       vehicle: TransitLeg.Vehicle? = null, includeChildStops: Boolean = true): List<Departure> =
        TransitousClient.parseStopTimes(data, stopName, exactStopId, vehicle, includeChildStops)

    fun mapStopPlaces(stops: List<Stop>): List<Place> {
        // Some rail feeds publish every track at the station's center. A single marker
        // there represents the station. Stops with separate coordinates stay tappable.
        return stops.groupBy { it.at }.values.flatMap { at ->
            val sharedTracks = at.filter { it.vehicle == TransitLeg.Vehicle.TRAIN && it.parentId != null }
                .groupBy { it.parentId }
                .values.filter { it.size > 1 }
            val sharedIds = sharedTracks.flatten().mapTo(HashSet()) { it.id }
            at.filterNot { it.id in sharedIds }.map { it.asPlace() } +
                sharedTracks.map { it.first().asPlace(grouped = true) }
        }.distinctBy { it.id }
    }

    var linesNote: String
        get() = TransitousClient.linesNote
        set(value) { TransitousClient.linesNote = value }

    suspend fun lines(south: Double, west: Double, north: Double, east: Double, zoom: Int): List<Line>? =
        TransitousClient.lines(south, west, north, east, zoom)

    fun trackPieces(points: List<LatLng>, south: Double, west: Double, north: Double, east: Double): List<List<LatLng>> =
        TransitousClient.trackPieces(points, south, west, north, east)

    fun parseLines(data: ByteArray): List<Line> = TransitousClient.parseLines(data)

    fun parse(data: ByteArray): List<TransitTrip> = TransitousClient.parse(data)

    internal fun parsePage(data: ByteArray): TransitPage = TransitousClient.parsePage(data)

    internal fun withoutRailSpikes(path: List<LatLng>, calls: List<TransitCall>): List<LatLng> =
        TransitousClient.withoutRailSpikes(path, calls)

    fun walkIsFaster(walkSeconds: Double, trips: List<TransitTrip>, at: Long, arriveBy: Boolean): Boolean =
        TransitousClient.walkIsFaster(walkSeconds, trips, at, arriveBy)

    fun hex(v: Any?): Long? = TransitousClient.hex(v)

    fun date(v: Any?): Long? = TransitousClient.date(v)
}
