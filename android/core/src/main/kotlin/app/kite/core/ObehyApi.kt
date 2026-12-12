package app.kite.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Headers
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * The Oběhy native API's public read side (`/api/v1`, frozen in `.obehy-specs/schema-summary.txt`):
 * one adapter per public endpoint, no debug endpoints, and no debug access.
 *
 * Two layers share one bounded, cancellable transport:
 * - a lossless raw layer — [ObehyApi.get] answers the server's JSON object as it came — and the
 *   app-facing projections the map already renders ([ObehyApi.liveVehicles], [ObehyApi.enrich],
 *   [ObehyApi.applyEnrichment]);
 * - a typed layer, one suspend adapter per endpoint, whose data classes keep the server's own
 *   field names ([ObehyVehicleData], [ObehyTrip], …).
 *
 * HTTP 429 establishes a shared Retry-After cooldown. Malformed rows are ignored.
 * CZPTT keys may contain literal percent sequences, which are encoded as part of the path segment.
 */

/** The server's JSON object, as it came. */
typealias ObehyRecord = Map<String, Any?>

/** The vehicle row the live map renders, projected from the API's [ObehyVehicleData] row. */
data class ObehyVehicle(
    val id: String,
    val position: LatLng?,
    val bearing: Double?,
    val reportedAt: Long,
    val line: String?,
    val mode: String,
    val tripId: String?,
    val serviceDate: String?,
    val headsign: String?,
    val delay: Int?,
    val source: String?,
)

// Reading values the way peers read MOTIS answers: an absent or mistyped field reads as null, an
// array with junk rows keeps only its well-formed rows.

private fun Map<String, Any?>.str(k: String): String? = this[k] as? String
private fun Map<String, Any?>.int(k: String): Int? = this[k].int()
private fun Map<String, Any?>.dbl(k: String): Double? = this[k].num()?.takeIf(Double::isFinite)
private fun Map<String, Any?>.bool(k: String): Boolean? = this[k] as? Boolean
private fun Map<String, Any?>.obj(k: String): Map<String, Any?>? = this[k] as? Map<String, Any?>
private fun Map<String, Any?>.list(k: String): List<Any?>? = this[k] as? List<Any?>
private fun Map<String, Any?>.texts(k: String): List<String> = list(k).orEmpty().filterIsInstance<String>()
private fun Map<String, Any?>.ints(k: String): List<Int> = list(k).orEmpty().mapNotNull { it.int() }

private inline fun <T> Map<String, Any?>.rows(k: String, read: (Map<String, Any?>) -> T?): List<T> =
    list(k).orEmpty().mapNotNull { row -> (row as? Map<String, Any?>)?.let(read) }

private inline fun <T> Map<String, Any?>.one(k: String, read: (Map<String, Any?>) -> T?): T? =
    obj(k)?.let(read)

/** An ISO-8601 stamp as epoch millis; null for a missing or malformed one. */
internal fun obehyMoment(v: Any?): Long? {
    val s = v as? String ?: return null
    if (s.isEmpty()) return null
    return try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) {
        try { Instant.parse(s).toEpochMilli() } catch (e2: Exception) { null }
    }
}

object ObehyApi {
    const val base = "https://obehy.cz/api/v1"
    private val client = Http.client(6)
    private val headers = mapOf("User-Agent" to "Kite-Maps-Android (https://github.com/Gordicek/kite-maps)")

    private const val RETRY_CAP_SECONDS = 21_600L

    @Volatile private var blockedUntil = 0L

    /** Milliseconds remaining in an active HTTP 429 Retry-After cooldown, or 0 if clear. */
    fun rateLimitRemainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        (blockedUntil - nowMs).coerceAtLeast(0L)

    /** True while an active HTTP 429 cooldown is preventing calls to Oběhy.cz. */
    fun isRateLimited(nowMs: Long = System.currentTimeMillis()): Boolean =
        rateLimitRemainingMs(nowMs) > 0L

    /** One answer: the HTTP code, the parsed JSON object, the 429 retry hint, and the raw body. */
    data class Response(val status: Int, val json: ObehyRecord, val retrySeconds: Long? = null,
                        val raw: ByteArray = ByteArray(0))

    /** The API refused or failed: the HTTP code and the server's capped 429 retry hint. */
    class HttpError(val code: Int, val retrySeconds: Long? = null) :
        IOException("The Obehy API answered with HTTP $code.")

    data class EnrichLeg(val tripId: String, val from: String?, val to: String?, val stops: List<String>)

    // Existing escapes are literal data in a provider key. Encode the entire path segment.
    internal fun segment(value: String): String = when (value) {
        ".", ".." -> throw IllegalArgumentException("Invalid path segment")
        else -> urlEnc(value)
    }

    /** The 429 hint: plain seconds, or an HTTP-date read against the wall clock. */
    internal fun retryAfterSeconds(headers: Headers, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = headers["Retry-After"]?.trim().orEmpty()
        if (raw.isEmpty()) return null
        raw.toLongOrNull()?.let { return it.coerceAtLeast(0) }
        val at = runCatching {
            OffsetDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return ((at - nowMs) / 1000).coerceAtLeast(0)
    }

    /** The 429 hint from an answer: the header, or the body's own `retry_after_s`. */
    private fun replyHint(reply: HttpResp, json: ObehyRecord): Long? =
        retryAfterSeconds(reply.headers, System.currentTimeMillis())
            ?: (json["retry_after_s"] as? Number)?.toLong()?.coerceAtLeast(0)

    private suspend fun parseJson(reply: HttpResp): ObehyRecord = withContext(Dispatchers.Default) {
        if (reply.body.size <= 5_000_000) runCatching { Json.obj(reply.body) }.getOrNull().orEmpty() else emptyMap()
    }

    private suspend fun request(path: String, params: Map<String, Any?> = emptyMap(), body: ObehyRecord? = null): Response {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) return Response(429, emptyMap(), (blockedUntil - now + 999) / 1000)
        val query = params.entries.filter { it.value != null }.joinToString("&") { (key, value) ->
            "${urlEnc(key)}=${urlEnc(value.toString())}"
        }
        val url = "$base/$path" + if (query.isBlank()) "" else "?$query"
        val reply = if (body == null) Http.get(url, headers, client)
        else Http.post(url, Json.write(body).encodeToByteArray(), "application/json", headers, client)
        val json = parseJson(reply)
        val seconds = replyHint(reply, json)?.coerceIn(1, RETRY_CAP_SECONDS) ?: if (reply.code == 429) 30 else null
        if (reply.code == 429) synchronized(this@ObehyApi) {
            blockedUntil = maxOf(blockedUntil, System.currentTimeMillis() + (seconds ?: 30) * 1000)
        }
        return Response(reply.code, json, seconds, reply.body)
    }

    private suspend fun <T> read(path: String, params: List<Pair<String, Any?>> = emptyList(),
                                 parse: (ByteArray) -> T?, post: ObehyRecord? = null): T {
        val response = request(path, params.toMap(), post)
        if (response.status !in 200..299) throw HttpError(response.status, response.retrySeconds)
        return parse(response.raw) ?: throw KiteError.unexpected()
    }

    private suspend fun get(path: String, vararg params: Pair<String, Any?>): ObehyRecord =
        request(path, mapOf(*params)).let { response ->
            if (response.status !in 200..299) throw KiteError.http(response.status)
            response.json
        }

    /** Screen-level reads retain optional metadata whose schema varies between Czech feeds. */
    object Passenger {
        suspend fun status() = get("status")
        suspend fun stops(q: String, limit: Int) = get("stops", "q" to q, "limit" to limit)
        suspend fun stop(id: String) = get("stop-places/${segment(id)}", "include" to "lines")
        suspend fun lines(q: String) = get("lines", "q" to q, "limit" to 30)
        suspend fun line(id: String, date: String, include: String) =
            get("lines/${segment(id)}", "date" to date, "include" to include)
        suspend fun lineTimetable(id: String, date: String) = get("lines/${segment(id)}/timetable", "date" to date)
        suspend fun lineTrips(id: String, date: String) = get("lines/${segment(id)}/trips", "date" to date)
        suspend fun trip(id: String, date: String, include: String) = get(tripPath(id, date), "include" to include)
        suspend fun tripByKey(namespace: String, key: String, date: String) =
            get("trips/by-key/${segment(namespace)}/${segment(key)}/${dateSegment(date)}")
        suspend fun history(id: String, from: String?, to: String?) =
            get("trips/${segment(id)}/history", "from" to from, "to" to to)
        suspend fun circulation(id: String, date: String) = get("${tripPath(id, date)}/circulation")
        suspend fun composition(id: String, date: String, from: String?): Response =
            request("${tripPath(id, date)}/composition", mapOf("from" to from)).also {
                if (it.status !in 200..299 && it.status != 429) throw HttpError(it.status, it.retrySeconds)
            }
        suspend fun alerts(trip: String? = null) = get("alerts", "trip" to trip)
        suspend fun alert(id: String) = get("alerts/${segment(id)}")
        suspend fun vehicles(q: String, limit: Int) = get("vehicles", "q" to q, "limit" to limit)
        suspend fun vehicle(id: String) = get("vehicles/${segment(id)}")
        suspend fun vehicleDays(id: String) = get("vehicles/${segment(id)}/days")
        suspend fun circulationScopes(source: String?, date: String) =
            get("circulations/scopes", "source" to source, "date" to date)
        suspend fun circulations(source: String, date: String, agencyId: String?, routeId: String?) =
            get("circulations", "source" to source, "date" to date, "agency_id" to agencyId, "route_id" to routeId)
    }

    // --- Typed adapters, one per public endpoint (.obehy-specs/schema-summary.txt). ---

    suspend fun alerts(line: String? = null, stop: String? = null, trip: String? = null, at: String? = null): ObehyAlerts =
        read("alerts", listOf("line" to line, "stop" to stop, "trip" to trip, "at" to at), ::readAlerts)

    suspend fun alert(alertId: String): ObehyAlert =
        read("alerts/${segment(alertId)}", parse = ::readAlertBytes)

    suspend fun arrivals(stops: List<String>? = null, from: String? = null, minutes: Int? = null,
                         limit: Int? = null, cursor: String? = null): ObehyArrivals =
        read("arrivals", listOf(
            "stops" to stops?.joinToString(","), "from" to from, "minutes" to minutes,
            "limit" to limit, "cursor" to cursor), ::readArrivals)

    suspend fun departures(stops: List<String>? = null, from: String? = null, minutes: Int? = null,
                           limit: Int? = null, cursor: String? = null): ObehyDepartures =
        read("departures", listOf(
            "stops" to stops?.joinToString(","), "from" to from, "minutes" to minutes,
            "limit" to limit, "cursor" to cursor), ::readDepartures)

    suspend fun stopArrivals(locationId: String, from: String? = null, minutes: Int? = null,
                             limit: Int? = null, cursor: String? = null, group: String? = null): ObehyArrivals =
        read("stop-places/${segment(locationId)}/arrivals", listOf(
            "from" to from, "minutes" to minutes, "limit" to limit, "cursor" to cursor, "group" to group),
            ::readArrivals)

    suspend fun stopDepartures(locationId: String, from: String? = null, minutes: Int? = null,
                               limit: Int? = null, cursor: String? = null, group: String? = null): ObehyDepartures =
        read("stop-places/${segment(locationId)}/departures", listOf(
            "from" to from, "minutes" to minutes, "limit" to limit, "cursor" to cursor, "group" to group),
            ::readDepartures)

    suspend fun lines(q: String? = null, limit: Int? = null): ObehyLines =
        read("lines", listOf("q" to q, "limit" to limit), ::readLines)

    suspend fun line(routeId: String, date: String? = null, include: List<String>? = null): ObehyLineDetail =
        read("lines/${segment(routeId)}", listOf("date" to date, "include" to include?.joinToString(",")),
            ::readLineDetail)

    suspend fun lineTimetable(routeId: String, date: String? = null): ObehyLineTimetable =
        read("lines/${segment(routeId)}/timetable", listOf("date" to date), ::readLineTimetable)

    suspend fun lineTrips(routeId: String, date: String? = null): ObehyLineTrips =
        read("lines/${segment(routeId)}/trips", listOf("date" to date), ::readLineTrips)

    suspend fun status(): ObehyStatus = read("status", parse = ::readStatus)

    suspend fun stopPlace(locationId: String, include: List<String>? = null): ObehyStopPlace =
        read("stop-places/${segment(locationId)}", listOf("include" to include?.joinToString(",")),
            ::readStopPlace)

    suspend fun stops(q: String? = null, bbox: String? = null, near: String? = null,
                      radius: Double? = null, limit: Int? = null): ObehyStops =
        read("stops", listOf(
            "q" to q, "bbox" to bbox, "near" to near, "radius" to radius, "limit" to limit), ::readStops)

    suspend fun trip(tripId: String, serviceDate: String, include: List<String>? = null): ObehyTrip =
        read(tripPath(tripId, serviceDate), listOf("include" to include?.joinToString(",")), ::readTrip)

    /** A trip found by its feed namespace and key; a gone trip answers typed, not as an error. */
    suspend fun tripByKey(namespace: String, key: String, serviceDate: String): ObehyTripAnswer {
        val response = request("trips/by-key/${segment(namespace)}/${segment(key)}/${dateSegment(serviceDate)}")
        if (response.status in 200..299) {
            val trip = readTrip(response.raw) ?: throw KiteError.unexpected()
            return ObehyTripAnswer(trip, null)
        }
        val gone = readGoneTrip(response.raw) ?: throw HttpError(response.status, response.retrySeconds)
        return ObehyTripAnswer(null, gone)
    }

    suspend fun tripHistory(tripId: String, since: String? = null, until: String? = null,
                            from: String? = null, to: String? = null): ObehyTripHistory =
        read("trips/${segment(tripId)}/history", listOf(
            "since" to since, "until" to until, "from" to from, "to" to to), ::readTripHistory)

    suspend fun circulation(tripId: String, serviceDate: String): ObehyCirculation =
        read("${tripPath(tripId, serviceDate)}/circulation", parse = ::readCirculation)

    /** A train's set composition: a 202 answers pending, carrying the server's retry hint. */
    suspend fun composition(tripId: String, serviceDate: String, from: String? = null): ObehyCompositionAnswer {
        val response = request("${tripPath(tripId, serviceDate)}/composition",
            if (from == null) emptyMap() else mapOf("from" to from))
        val parsed = readComposition(response.raw)
        if (response.status == 202)
            return ObehyCompositionAnswer(parsed, pending = true,
                retryAfterS = response.retrySeconds ?: parsed?.retry_after_s?.toLong())
        if (response.status !in 200..299) throw HttpError(response.status, response.retrySeconds)
        parsed ?: throw KiteError.unexpected()
        return ObehyCompositionAnswer(parsed, pending = parsed.status?.equals("pending", true) == true, retryAfterS = null)
    }

    suspend fun circulations(source: String? = null, date: String? = null, agencyId: String? = null,
                             mode: String? = null, routeId: String? = null,
                             sourceVehicleId: String? = null): ObehyCirculations =
        read("circulations", listOf(
            "source" to source, "date" to date, "agency_id" to agencyId, "mode" to mode,
            "route_id" to routeId, "source_vehicle_id" to sourceVehicleId), ::readCirculations)

    suspend fun circulationScopes(source: String? = null, date: String? = null): ObehyCirculationScopes =
        read("circulations/scopes", listOf("source" to source, "date" to date), ::readCirculationScopes)

    suspend fun vehicles(bbox: String? = null, q: String? = null, near: String? = null,
                         limit: Int? = null, include: List<String>? = null): ObehyVehicles =
        read("vehicles", listOf(
            "bbox" to bbox, "q" to q, "near" to near, "limit" to limit,
            "include" to include?.joinToString(",")), ::readVehicles)

    suspend fun vehicle(vehicleId: String): ObehyVehicleDetail =
        read("vehicles/${segment(vehicleId)}", parse = ::readVehicleDetail)

    suspend fun vehicleDays(vehicleId: String, since: String? = null, until: String? = null): ObehyVehicleDays =
        read("vehicles/${segment(vehicleId)}/days", listOf("since" to since, "until" to until), ::readVehicleDays)

    // --- Raw boards and the live map's projections ---

    suspend fun board(ids: List<String>, arrivals: Boolean, from: Long?, minutes: Int? = null, limit: Int? = null, cursor: String? = null) =
        get(if (arrivals) "arrivals" else "departures", "stops" to ids.joinToString(","), "from" to from?.let(::iso),
            "minutes" to minutes, "limit" to limit, "cursor" to cursor)
    suspend fun stopBoard(id: String, arrivals: Boolean, from: Long?, minutes: Int? = null, limit: Int? = null,
                          cursor: String? = null, group: Boolean? = null) =
        get("stop-places/${segment(id)}/${if (arrivals) "arrivals" else "departures"}", "from" to from?.let(::iso),
            "minutes" to minutes, "limit" to limit, "cursor" to cursor, "group" to group)

    /** The live vehicles one grid cell answers, as the map renders them. */
    suspend fun liveVehicles(key: String) =
        get("vehicles", "bbox" to key)["vehicles"].asMaps().orEmpty().mapNotNull(::parseVehicle)

    internal fun parseVehicle(row: ObehyRecord): ObehyVehicle? {
        val id = (row["vehicle_id"] as? String)?.takeIf(String::isNotBlank) ?: return null
        val line = row["line"].asMap().orEmpty()
        return ObehyVehicle(id, coordinates(row), row["bearing"].num()?.takeIf { it.isFinite() && it in 0.0..360.0 },
            obehyMoment(row["position_at"]) ?: obehyMoment(row["last_seen"]) ?: 0L,
            line["short_name"] as? String, (line["mode"] as? String).orEmpty(), row["trip_id"] as? String,
            row["service_date"] as? String, row["headsign"] as? String, row["delay_min"].int(), row["source"] as? String)
    }

    fun coordinates(row: ObehyRecord): LatLng? {
        val lat = row["latitude"].num() ?: return null
        val lng = row["longitude"].num() ?: return null
        return LatLng(lat, lng).takeIf { it.isWebMercatorCoordinate() }
    }

    fun liveStatus(leg: TransitLeg, response: ObehyRecord, now: Long): TransitLive? {
        if (response["trip_id"] != leg.obehyTripId || response["service_date"] != leg.obehyServiceDate) return null
        val live = response["realtime"].asMap().orEmpty()
        if (live.isEmpty()) return null
        val stale = live["stale"] == true
        val updated = obehyMoment(live["updated_at"])
        val rows = response["calls"].asMaps().orEmpty()
        val calls = if (stale) emptyList() else leg.calls.mapNotNull { scheduled ->
            val sequence = scheduled.sequence ?: return@mapNotNull null
            val row = rows.singleOrNull { it["sequence"].int() == sequence } ?: return@mapNotNull null
            val native = row["location_id"] as? String ?: return@mapNotNull null
            val motis = scheduled.stopId?.removePrefix("jdf_")?.substringBefore(":est:") ?: return@mapNotNull null
            if (native.substringBefore(":est:") != motis) return@mapNotNull null
            val arrival = obehyMoment(row["estimated_arrival"])
            val departure = obehyMoment(row["estimated_departure"])
            val delay = row["delay_min"].int()
            scheduled.copy(arrival = arrival ?: scheduled.arrival, departure = departure ?: scheduled.departure,
                platform = row["platform"] as? String ?: scheduled.platform,
                arrivalDelay = delay.takeIf { arrival != null } ?: scheduled.arrivalDelay,
                departureDelay = delay.takeIf { departure != null } ?: scheduled.departureDelay,
                cancelled = row["status"] == "cancelled" || scheduled.cancelled)
        }
        val vehicle = response["vehicles"].asMaps().orEmpty().filter {
            val positionAt = obehyMoment(it["position_at"]) ?: return@filter false
            now - positionAt in 0..180_000 && coordinates(it) != null
        }.maxByOrNull { obehyMoment(it["position_at"]) ?: 0L }
        val position = if (stale) null else vehicle?.let(::coordinates)
        return TransitLive(calls.firstOrNull { it.sequence == leg.calls.firstOrNull()?.sequence },
            calls.lastOrNull { it.sequence == leg.calls.lastOrNull()?.sequence }, live["lifecycle"] == "cancelled",
            leg.notices, position = position, gps = position != null, calls = calls, updatedAt = updated, stale = stale)
    }

    fun shape(value: Any?): List<List<LatLng>> {
        val shape = value.asMap() ?: return emptyList()
        val coordinates = shape["coordinates"].asList() ?: return emptyList()
        val paths = when (shape["type"]) {
            "LineString" -> listOf(coordinates)
            "MultiLineString" -> coordinates.mapNotNull { it.asList() }
            else -> emptyList()
        }
        return paths.map { path ->
            path.mapNotNull point@{ point ->
                val item = point.asList() ?: return@point null
                val lng = item.getOrNull(0).num() ?: return@point null
                val lat = item.getOrNull(1).num() ?: return@point null
                LatLng(lat, lng).takeIf { it.isWebMercatorCoordinate() }
            }
        }.filter { it.size >= 2 }
    }

    fun stopPlace(row: ObehyRecord): Place? {
        val at = coordinates(row) ?: return null
        val id = row["location_id"] as? String ?: return null
        val name = row["name"] as? String ?: return null
        val mode = row["modes"].asList().orEmpty().filterIsInstance<String>().singleOrNull()
        val prefix = if (row["kind"] in setOf("stop_place", "station")) TransitMapStop.STATION_PREFIX else TransitMapStop.PLATFORM_PREFIX
        return Place(prefix + id, name, at, TransitProviderId.OBEHY_API.wire,
            category = mode?.let { TransitMapStop.category(TransitLeg.Vehicle.of(it)) } ?: "Transit stop")
    }

    suspend fun nearbyBoard(point: LatLng, radiusMeters: Int): List<Transitous.Departure> {
        val nearby = get("stops", "near" to "${point.lat.plain()},${point.lng.plain()}", "radius" to radiusMeters, "limit" to 12)
        val stops = nearby["stops"].asMaps().orEmpty().filter {
            coordinates(it)?.distanceTo(point)?.let { distance -> distance <= radiusMeters } == true
        }.mapNotNull { row ->
            (row["location_id"] as? String)?.let { id -> id to (row["name"] as? String) }
        }.toMap()
        if (stops.isEmpty()) return emptyList()
        val result = board(stops.keys.toList(), false, null, limit = 60)
        return result["departures"].asMaps().orEmpty().filter { it["location_id"] in stops.keys }.mapNotNull { row ->
            departure(row, stops[row["location_id"]])
        }.sortedBy { it.time }.take(40)
    }

    internal fun nativeBoard(response: ObehyRecord, id: String, arrivals: Boolean, grouped: Boolean): Transitous.Board {
        val name = response["stop"].asMap()?.get("name") as? String ?: ""
        val rows = response[if (arrivals) "arrivals" else "departures"].asMaps().orEmpty()
            .filter { grouped || it["location_id"] == id }.mapNotNull { departure(it, name) }
        return Transitous.Board(name, rows, id, provider = TransitProviderId.OBEHY_API,
            status = if (rows.isEmpty()) TransitQueryStatus.NO_RESULTS else TransitQueryStatus.OK,
            nextCursor = (response["next"] as? String)?.let { encodeProviderCursor(TransitProviderId.OBEHY_API, it) },
            generatedAt = Transitous.date(response["generated_at"]) ?: System.currentTimeMillis(), isSharedBoard = grouped)
    }

    fun departure(row: ObehyRecord, stopName: String?): Transitous.Departure? {
        val line = row["line"].asMap() ?: return null
        val scheduled = Transitous.date(row["scheduled"]) ?: return null
        val estimated = Transitous.date(row["estimated"])
        val stale = row["stale"] == true
        val vehicle = row["vehicle"].asMap()
        return Transitous.Departure(
            (line["short_name"] as? String).orEmpty(), (line["mode"] as? String).orEmpty(),
            Transitous.hex(line["color"]), Transitous.hex(line["text_color"]), (row["headsign"] as? String).orEmpty(),
            if (stale) scheduled else estimated ?: scheduled, row["delay_min"].int(),
            platform = row["platform"] as? String, stopName = stopName,
            provider = TransitProviderId.OBEHY_API, obehyTripId = row["trip_id"] as? String,
            serviceDate = row["service_date"] as? String, routeId = line["route_id"] as? String,
            stopId = row["location_id"] as? String, sequence = row["sequence"].int(), stale = stale,
            realtimeKind = when {
                stale -> TransitRealtimeKind.STALE
                vehicle?.get("position_at") != null && coordinates(vehicle) != null -> TransitRealtimeKind.LIVE_GPS
                estimated != null -> TransitRealtimeKind.ESTIMATED
                else -> TransitRealtimeKind.SCHEDULED
            }, cancelled = row["status"] == "cancelled", stepFree = row["step_free"] as? String,
            alertIds = row["alert_ids"].asList().orEmpty().filterIsInstance<String>(), vehicleId = vehicle?.get("vehicle_id") as? String,
        )
    }

    // --- Journey enrichment ---

    fun enrichRequests(trips: List<TransitTrip>): List<EnrichLeg> = trips.flatMap { trip ->
        trip.rides.mapNotNull { leg ->
            val tripId = leg.tripId ?: return@mapNotNull null
            EnrichLeg(tripId, leg.calls.firstOrNull()?.stopId, leg.calls.lastOrNull()?.stopId, leg.calls.mapNotNull { it.stopId })
        }
    }.distinct()

    suspend fun enrich(legs: List<EnrichLeg>): List<ObehyRecord> {
        if (legs.isEmpty()) return emptyList()
        val body = mapOf("legs" to legs.map {
            mapOf("trip_id" to it.tripId, "from_stop_id" to it.from, "to_stop_id" to it.to, "stop_ids" to it.stops)
        })
        return request("journeys/enrich", body = body).let {
            if (it.status !in 200..299) throw KiteError.http(it.status)
            it.json["legs"].asMaps().orEmpty()
        }
    }

    /** Ask the server to resolve journey legs; the answer's legs keep the request's order. */
    suspend fun enrichJourneys(legs: List<ObehyEnrichLegRequest>): ObehyEnrichment {
        val body = mapOf("legs" to legs.map {
            mapOf<String, Any?>("trip_id" to it.trip_id, "from_stop_id" to it.from_stop_id,
                "to_stop_id" to it.to_stop_id, "stop_ids" to it.stop_ids)
        })
        return read("journeys/enrich", parse = ::readEnrichment, post = body)
    }

    /** Enrich and keep only legs that truly resolved: [obehyResolvedLeg] checks the rest out. */
    suspend fun enrichResolved(legs: List<ObehyEnrichLegRequest>): List<ObehyResolvedLeg> {
        val answer = enrichJourneys(legs)
        return legs.zip(answer.legs) { request, leg ->
            if (obehyResolvedLeg(request, leg)) ObehyResolvedLeg(request, leg) else null
        }.filterNotNull()
    }

    /** Resolved-only stop validation for the raw pipeline: every stop the leg named shows up among
     * the enrichment's calls, from the leg's first to its last. Anything else stays unenriched. */
    internal fun legStopsResolved(leg: EnrichLeg, row: ObehyRecord): Boolean {
        val ids = row["calls"].asMaps().orEmpty().mapNotNull { it["location_id"] as? String }
        val wanted = leg.stops.ifEmpty { listOfNotNull(leg.from, leg.to) }
        if (wanted.isEmpty()) return false
        fun canonical(id: String) = id.removePrefix("jdf_").substringBefore(":est:")
        var position = 0
        for (id in wanted) {
            while (position < ids.size && canonical(ids[position]) != canonical(id)) position++
            if (position == ids.size) return false
            position++
        }
        return true
    }

    fun applyEnrichment(trip: TransitTrip, requests: List<EnrichLeg>, rows: List<ObehyRecord>): TransitTrip {
        if (requests.size != rows.size) return trip
        return trip.copy(legs = trip.legs.map { leg ->
            if (leg.isWalk) return@map leg
            val wanted = EnrichLeg(leg.tripId.orEmpty(), leg.calls.firstOrNull()?.stopId, leg.calls.lastOrNull()?.stopId,
                leg.calls.mapNotNull { it.stopId })
            val row = rows.getOrNull(requests.indexOf(wanted)) ?: return@map leg
            if (row["outcome"] != "resolved" || row["motis_trip_id"] != leg.tripId) return@map leg
            val callsMatch = legStopsResolved(wanted, row)
            val match = row["trip"].asMap().orEmpty()
            val line = row["line"].asMap().orEmpty()
            val realtime = row["realtime"].asMap().orEmpty()
            val stale = realtime["stale"] == true
            val vehicle = row["vehicles"].asMaps().orEmpty().firstOrNull()
            val kind = when {
                stale -> TransitRealtimeKind.STALE
                vehicle?.get("position_at") != null && coordinates(vehicle) != null -> TransitRealtimeKind.LIVE_GPS
                realtime["updated_at"] != null -> TransitRealtimeKind.ESTIMATED
                else -> leg.realtimeKind
            }
            val calls = row["calls"].asMaps().orEmpty()
            val sequences = row["stop_sequences"].asList().orEmpty().mapNotNull { it.int() }
            val resolvedCalls = when {
                !callsMatch -> emptyList()
                row["leg_calls"] == true && calls.size == leg.calls.size &&
                    calls.mapNotNull { it["sequence"].int() }.zipWithNext().all { (a,b) -> a < b } -> calls
                sequences.size == leg.calls.size && sequences.distinct().size == sequences.size ->
                    sequences.mapNotNull { sequence -> calls.singleOrNull { it["sequence"].int() == sequence } }
                else -> emptyList()
            }
            val notices = row["alerts"].asMaps().orEmpty().mapNotNull { alert ->
                val title = alert["header"].asMap()?.get("cs") as? String ?: return@mapNotNull null
                TransitNotice(title, (alert["description"].asMap()?.get("cs") as? String).orEmpty(), null)
            }
            leg.copy(
                obehyTripId = match["trip_id"] as? String, obehyServiceDate = match["service_date"] as? String,
                obehyRouteId = line["route_id"] as? String, realtimeKind = kind, stale = stale,
                delayMinutes = if (stale) leg.delayMinutes else realtime["delay_min"].int() ?: leg.delayMinutes,
                hasComposition = row["composition"] == true, vehicleId = vehicle?.get("vehicle_id") as? String,
                notices = (leg.notices + notices).distinct(),
                calls = if (resolvedCalls.size == leg.calls.size) leg.calls.zip(resolvedCalls).map { (old, value) ->
                    old.copy(sequence = value["sequence"].int() ?: old.sequence,
                        requestStop = old.requestStop || value["flags"].asList().orEmpty().contains("request_stop"),
                        platform = value["platform"] as? String ?: old.platform)
                } else leg.calls,
            )
        })
    }

    private fun iso(epoch: Long) = Instant.ofEpochMilli(epoch).toString()
    private fun dateSegment(date: String) = LocalDate.parse(date).toString()
    private fun tripPath(id: String, date: String) = "trips/${segment(id)}/${dateSegment(date)}"
}

// --- Labels, lines, journeys ---

data class ObehyLabel(val cs: String? = null, val en: String? = null)

internal fun readLabel(m: Map<String, Any?>): ObehyLabel? {
    val cs = m.str("cs") ?: return null
    val en = m.str("en") ?: return null
    return ObehyLabel(cs, en)
}

data class ObehyLine(
    val route_id: String? = null, val short_name: String? = null, val long_name: String? = null,
    val mode: String? = null, val color: String? = null, val text_color: String? = null,
)

internal fun readLine(m: Map<String, Any?>) = ObehyLine(
    route_id = m.str("route_id"), short_name = m.str("short_name"), long_name = m.str("long_name"),
    mode = m.str("mode"), color = m.str("color"), text_color = m.str("text_color"),
)

data class ObehyJourneyKey(val namespace: String? = null, val key: String? = null)

internal fun readJourneyKey(m: Map<String, Any?>) =
    ObehyJourneyKey(namespace = m.str("namespace"), key = m.str("key"))

data class ObehyTripRef(val trip_id: String? = null, val service_date: String? = null)

internal fun readTripRef(m: Map<String, Any?>) =
    ObehyTripRef(trip_id = m.str("trip_id"), service_date = m.str("service_date"))

data class ObehyIntegratedSystem(
    val code: String? = null, val name: String? = null, val abbreviation: String? = null,
)

internal fun readIntegratedSystem(m: Map<String, Any?>) = ObehyIntegratedSystem(
    code = m.str("code"), name = m.str("name"), abbreviation = m.str("abbreviation"),
)

// --- Alerts ---

data class ObehyAlertPeriod(val start: String? = null, val end: String? = null)

internal fun readAlertPeriod(m: Map<String, Any?>) =
    ObehyAlertPeriod(start = m.str("start"), end = m.str("end"))

data class ObehyAlertTarget(
    val kind: String? = null, val id: String? = null, val feed: String? = null,
    val service_date: String? = null, val stop_place: String? = null,
)

internal fun readAlertTarget(m: Map<String, Any?>) = ObehyAlertTarget(
    kind = m.str("kind"), id = m.str("id"), feed = m.str("feed"),
    service_date = m.str("service_date"), stop_place = m.str("stop_place"),
)

/** A service alert; the spec freezes the label-ish fields as objects, so they stay as they came. */
data class ObehyAlert(
    val alert_id: String? = null, val source: String? = null, val source_label: ObehyLabel? = null,
    val cause: String? = null, val effect: String? = null, val severity: String? = null,
    val periods: List<ObehyAlertPeriod> = emptyList(),
    val header: Map<String, Any?>? = null, val description: Map<String, Any?>? = null,
    val url: Map<String, Any?>? = null, val cause_detail: Map<String, Any?>? = null,
    val effect_detail: Map<String, Any?>? = null, val details: Map<String, Any?>? = null,
    val informs: List<ObehyAlertTarget> = emptyList(),
    val first_seen: String? = null, val changed_at: String? = null, val withdrawn_at: String? = null,
)

internal fun readAlert(m: Map<String, Any?>) = ObehyAlert(
    alert_id = m.str("alert_id"), source = m.str("source"), source_label = m.one("source_label", ::readLabel),
    cause = m.str("cause"), effect = m.str("effect"), severity = m.str("severity"),
    periods = m.rows("periods", ::readAlertPeriod),
    header = m.obj("header"), description = m.obj("description"), url = m.obj("url"),
    cause_detail = m.obj("cause_detail"), effect_detail = m.obj("effect_detail"), details = m.obj("details"),
    informs = m.rows("informs", ::readAlertTarget),
    first_seen = m.str("first_seen"), changed_at = m.str("changed_at"), withdrawn_at = m.str("withdrawn_at"),
)

internal fun readAlertBytes(data: ByteArray): ObehyAlert? {
    val m = Json.obj(data) ?: return null
    return readAlert(m)
}

data class ObehyAlerts(
    val release_id: String? = null, val generated_at: String? = null, val at: String? = null,
    val alerts: List<ObehyAlert> = emptyList(),
)

internal fun readAlerts(data: ByteArray): ObehyAlerts? {
    val m = Json.obj(data) ?: return null
    return ObehyAlerts(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        at = m.str("at"), alerts = m.rows("alerts", ::readAlert))
}

// --- Amenities, notes, features ---

data class ObehyAmenities(
    val wheelchair: String? = null, val bicycles: String? = null, val reservation: String? = null,
    val refreshments: Boolean? = null, val luggage: Boolean? = null,
    val self_service_ticketing: Boolean? = null, val on_request: Boolean? = null, val conditional: Boolean? = null,
    val integrated_transport: List<ObehyIntegratedSystem> = emptyList(),
    val operates: List<ObehyLabel> = emptyList(),
)

internal fun readAmenities(m: Map<String, Any?>) = ObehyAmenities(
    wheelchair = m.str("wheelchair"), bicycles = m.str("bicycles"), reservation = m.str("reservation"),
    refreshments = m.bool("refreshments"), luggage = m.bool("luggage"),
    self_service_ticketing = m.bool("self_service_ticketing"), on_request = m.bool("on_request"),
    conditional = m.bool("conditional"),
    integrated_transport = m.rows("integrated_transport", ::readIntegratedSystem),
    operates = m.rows("operates", ::readLabel).filterNotNull(),
)

data class ObehyNote(
    val kind: String? = null, val code: String? = null, val label: String? = null, val text: String? = null,
)

internal fun readNote(m: Map<String, Any?>) = ObehyNote(
    kind = m.str("kind"), code = m.str("code"), label = m.str("label"), text = m.str("text"),
)

data class ObehySourceCode(
    val system: String? = null, val code: String? = null, val name: String? = null, val text: String? = null,
)

internal fun readSourceCode(m: Map<String, Any?>) = ObehySourceCode(
    system = m.str("system"), code = m.str("code"), name = m.str("name"), text = m.str("text"),
)

data class ObehyFeature(
    val kinds: List<String> = emptyList(), val group: String? = null, val icon: String? = null,
    val label: ObehyLabel? = null, val official: Boolean? = null, val scope: String? = null,
    val from_sequence: Int? = null, val to_sequence: Int? = null,
    val system: ObehyIntegratedSystem? = null, val note: ObehyNote? = null, val source_code: ObehySourceCode? = null,
)

internal fun readFeature(m: Map<String, Any?>) = ObehyFeature(
    kinds = m.texts("kinds"), group = m.str("group"), icon = m.str("icon"),
    label = m.one("label", ::readLabel), official = m.bool("official"), scope = m.str("scope"),
    from_sequence = m.int("from_sequence"), to_sequence = m.int("to_sequence"),
    system = m.one("system", ::readIntegratedSystem), note = m.one("note", ::readNote),
    source_code = m.one("source_code", ::readSourceCode),
)

data class ObehyMarkedNote(
    val key: String? = null, val text: String? = null, val icon: String? = null, val tier: String? = null,
)

internal fun readMarkedNote(m: Map<String, Any?>) = ObehyMarkedNote(
    key = m.str("key"), text = m.str("text"), icon = m.str("icon"), tier = m.str("tier"),
)

data class ObehyNoteGroups(
    val operates: List<ObehyMarkedNote> = emptyList(), val marked: List<ObehyMarkedNote> = emptyList(),
    val long: List<String> = emptyList(),
)

internal fun readNoteGroups(m: Map<String, Any?>) = ObehyNoteGroups(
    operates = m.rows("operates", ::readMarkedNote), marked = m.rows("marked", ::readMarkedNote),
    long = m.texts("long"),
)

// --- Stops ---

data class ObehyGroupMember(
    val location_id: String? = null, val name: String? = null, val domain: String? = null,
    val modes: List<String> = emptyList(),
)

internal fun readGroupMember(m: Map<String, Any?>) = ObehyGroupMember(
    location_id = m.str("location_id"), name = m.str("name"), domain = m.str("domain"), modes = m.texts("modes"),
)

data class ObehyStop(
    val location_id: String? = null, val name: String? = null, val kind: String? = null,
    val domain: String? = null, val municipality: String? = null, val district: String? = null,
    val latitude: Double? = null, val longitude: Double? = null, val coordinate_precision: String? = null,
    val distance_m: Double? = null, val modes: List<String> = emptyList(),
    val group: List<ObehyGroupMember>? = null,
)

internal fun readStop(m: Map<String, Any?>) = ObehyStop(
    location_id = m.str("location_id"), name = m.str("name"), kind = m.str("kind"),
    domain = m.str("domain"), municipality = m.str("municipality"), district = m.str("district"),
    latitude = m.dbl("latitude"), longitude = m.dbl("longitude"),
    coordinate_precision = m.str("coordinate_precision"), distance_m = m.dbl("distance_m"),
    modes = m.texts("modes"),
    group = m.list("group")?.mapNotNull { row -> (row as? Map<String, Any?>)?.let(::readGroupMember) },
)

data class ObehyStops(
    val release_id: String? = null, val generated_at: String? = null,
    val stops: List<ObehyStop> = emptyList(),
)

internal fun readStops(data: ByteArray): ObehyStops? {
    val m = Json.obj(data) ?: return null
    return ObehyStops(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        stops = m.rows("stops", ::readStop))
}

data class ObehyBoardingPoint(
    val location_id: String? = null, val name: String? = null, val public_code: String? = null,
    val latitude: Double? = null, val longitude: Double? = null,
)

internal fun readBoardingPoint(m: Map<String, Any?>) = ObehyBoardingPoint(
    location_id = m.str("location_id"), name = m.str("name"), public_code = m.str("public_code"),
    latitude = m.dbl("latitude"), longitude = m.dbl("longitude"),
)

data class ObehyStopPlace(
    val release_id: String? = null, val generated_at: String? = null, val stop: ObehyStop? = null,
    val wheelchair_boarding: Boolean? = null, val facilities: List<ObehyFeature> = emptyList(),
    val boarding_points: List<ObehyBoardingPoint> = emptyList(), val lines: List<Any?>? = null,
)

internal fun readStopPlace(data: ByteArray): ObehyStopPlace? {
    val m = Json.obj(data) ?: return null
    return ObehyStopPlace(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        stop = m.one("stop", ::readStop), wheelchair_boarding = m.bool("wheelchair_boarding"),
        facilities = m.rows("facilities", ::readFeature),
        boarding_points = m.rows("boarding_points", ::readBoardingPoint), lines = m.list("lines"))
}

// --- Boards (arrivals and departures) ---

data class ObehyDeparture(
    val trip_id: String? = null, val service_date: String? = null, val location_id: String? = null,
    val sequence: Int? = null, val line: ObehyLine? = null, val trip_short_name: String? = null,
    val headsign: String? = null, val scheduled: String? = null, val estimated: String? = null,
    val delay_min: Int? = null, val punctuality: String? = null, val status: String? = null,
    val source_class: String? = null, val stale: Boolean? = null, val platform: String? = null,
    val vehicle: ObehyTripVehicle? = null, val step_free: String? = null,
    val sources: List<String> = emptyList(), val alert_ids: List<String> = emptyList(),
)

internal fun readDeparture(m: Map<String, Any?>) = ObehyDeparture(
    trip_id = m.str("trip_id"), service_date = m.str("service_date"), location_id = m.str("location_id"),
    sequence = m.int("sequence"), line = m.one("line", ::readLine),
    trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"),
    scheduled = m.str("scheduled"), estimated = m.str("estimated"), delay_min = m.int("delay_min"),
    punctuality = m.str("punctuality"), status = m.str("status"), source_class = m.str("source_class"),
    stale = m.bool("stale"), platform = m.str("platform"), vehicle = m.one("vehicle", ::readTripVehicle),
    step_free = m.str("step_free"), sources = m.texts("sources"), alert_ids = m.texts("alert_ids"),
)

data class ObehyArrivals(
    val release_id: String? = null, val generated_at: String? = null, val stop: ObehyStop? = null,
    val stops: List<ObehyStop> = emptyList(), val since: String? = null, val until: String? = null,
    val arrivals: List<ObehyDeparture> = emptyList(), val next: String? = null,
    val alerts: List<ObehyAlert> = emptyList(), val stop_alerts: List<String> = emptyList(),
)

internal fun readArrivals(data: ByteArray): ObehyArrivals? {
    val m = Json.obj(data) ?: return null
    return ObehyArrivals(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        stop = m.one("stop", ::readStop), stops = m.rows("stops", ::readStop),
        since = m.str("since"), until = m.str("until"), arrivals = m.rows("arrivals", ::readDeparture),
        next = m.str("next"), alerts = m.rows("alerts", ::readAlert), stop_alerts = m.texts("stop_alerts"))
}

data class ObehyDepartures(
    val release_id: String? = null, val generated_at: String? = null, val stop: ObehyStop? = null,
    val stops: List<ObehyStop> = emptyList(), val since: String? = null, val until: String? = null,
    val departures: List<ObehyDeparture> = emptyList(), val next: String? = null,
    val alerts: List<ObehyAlert> = emptyList(), val stop_alerts: List<String> = emptyList(),
)

internal fun readDepartures(data: ByteArray): ObehyDepartures? {
    val m = Json.obj(data) ?: return null
    return ObehyDepartures(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        stop = m.one("stop", ::readStop), stops = m.rows("stops", ::readStop),
        since = m.str("since"), until = m.str("until"), departures = m.rows("departures", ::readDeparture),
        next = m.str("next"), alerts = m.rows("alerts", ::readAlert), stop_alerts = m.texts("stop_alerts"))
}

// --- Lines ---

data class ObehyLineSummary(val line: ObehyLine? = null, val agency: String? = null)

internal fun readLineSummary(m: Map<String, Any?>) =
    ObehyLineSummary(line = m.one("line", ::readLine), agency = m.str("agency"))

data class ObehyLines(
    val release_id: String? = null, val generated_at: String? = null,
    val lines: List<ObehyLineSummary> = emptyList(),
)

internal fun readLines(data: ByteArray): ObehyLines? {
    val m = Json.obj(data) ?: return null
    return ObehyLines(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        lines = m.rows("lines", ::readLineSummary))
}

data class ObehyLineDay(
    val trips: Int? = null, val first_departure: String? = null, val last_departure: String? = null,
)

internal fun readLineDay(m: Map<String, Any?>) = ObehyLineDay(
    trips = m.int("trips"), first_departure = m.str("first_departure"), last_departure = m.str("last_departure"),
)

data class ObehyPatternStop(
    val location_id: String? = null, val name: String? = null,
    val latitude: Double? = null, val longitude: Double? = null,
)

internal fun readPatternStop(m: Map<String, Any?>) = ObehyPatternStop(
    location_id = m.str("location_id"), name = m.str("name"),
    latitude = m.dbl("latitude"), longitude = m.dbl("longitude"),
)

data class ObehyPattern(
    val headsign: String? = null, val direction: Int? = null, val trips: Int? = null,
    val first_departure: String? = null, val last_departure: String? = null,
    val stops: List<ObehyPatternStop> = emptyList(), val shape: Map<String, Any?>? = null,
)

internal fun readPattern(m: Map<String, Any?>) = ObehyPattern(
    headsign = m.str("headsign"), direction = m.int("direction"), trips = m.int("trips"),
    first_departure = m.str("first_departure"), last_departure = m.str("last_departure"),
    stops = m.rows("stops", ::readPatternStop), shape = m.obj("shape"),
)

data class ObehyLineDetail(
    val release_id: String? = null, val generated_at: String? = null, val line: ObehyLine? = null,
    val agency: String? = null, val description: String? = null, val runs_from: String? = null,
    val runs_until: String? = null, val integrated_transport: List<ObehyIntegratedSystem> = emptyList(),
    val features: List<ObehyFeature> = emptyList(), val notes: List<ObehyNote> = emptyList(),
    val service_date: String? = null, val day: ObehyLineDay? = null,
    val patterns: List<ObehyPattern> = emptyList(),
)

internal fun readLineDetail(data: ByteArray): ObehyLineDetail? {
    val m = Json.obj(data) ?: return null
    return ObehyLineDetail(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        line = m.one("line", ::readLine), agency = m.str("agency"), description = m.str("description"),
        runs_from = m.str("runs_from"), runs_until = m.str("runs_until"),
        integrated_transport = m.rows("integrated_transport", ::readIntegratedSystem),
        features = m.rows("features", ::readFeature), notes = m.rows("notes", ::readNote),
        service_date = m.str("service_date"), day = m.one("day", ::readLineDay),
        patterns = m.rows("patterns", ::readPattern))
}

data class ObehyTimetableStop(
    val location_id: String? = null, val name: String? = null, val occurrence: Int? = null,
    val features: List<ObehyFeature> = emptyList(),
)

internal fun readTimetableStop(m: Map<String, Any?>) = ObehyTimetableStop(
    location_id = m.str("location_id"), name = m.str("name"), occurrence = m.int("occurrence"),
    features = m.rows("features", ::readFeature),
)

data class ObehyTimetableCell(
    val passes: Boolean? = null, val arrival_s: Int? = null, val departure_s: Int? = null,
    val arrival: String? = null, val departure: String? = null, val boarding: String? = null,
    val alighting: String? = null, val flags: List<String> = emptyList(), val platform: String? = null,
)

internal fun readTimetableCell(m: Map<String, Any?>) = ObehyTimetableCell(
    passes = m.bool("passes"), arrival_s = m.int("arrival_s"), departure_s = m.int("departure_s"),
    arrival = m.str("arrival"), departure = m.str("departure"), boarding = m.str("boarding"),
    alighting = m.str("alighting"), flags = m.texts("flags"), platform = m.str("platform"),
)

data class ObehyTimetableTrip(
    val trip_id: String? = null, val trip_short_name: String? = null, val headsign: String? = null,
    val service_id: String? = null, val operates: List<ObehyLabel> = emptyList(),
    val wheelchair: String? = null, val bicycles: String? = null,
    val features: List<ObehyFeature> = emptyList(), val notes: List<ObehyNote> = emptyList(),
    val cells: List<ObehyTimetableCell> = emptyList(),
)

internal fun readTimetableTrip(m: Map<String, Any?>) = ObehyTimetableTrip(
    trip_id = m.str("trip_id"), trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"),
    service_id = m.str("service_id"), operates = m.rows("operates", ::readLabel).filterNotNull(),
    wheelchair = m.str("wheelchair"), bicycles = m.str("bicycles"),
    features = m.rows("features", ::readFeature), notes = m.rows("notes", ::readNote),
    cells = m.rows("cells", ::readTimetableCell),
)

data class ObehyTimetableDirection(
    val direction: Int? = null, val headsign: String? = null,
    val stops: List<ObehyTimetableStop> = emptyList(), val trips: List<ObehyTimetableTrip> = emptyList(),
)

internal fun readTimetableDirection(m: Map<String, Any?>) = ObehyTimetableDirection(
    direction = m.int("direction"), headsign = m.str("headsign"),
    stops = m.rows("stops", ::readTimetableStop), trips = m.rows("trips", ::readTimetableTrip),
)

data class ObehyLineTimetable(
    val release_id: String? = null, val generated_at: String? = null, val line: ObehyLine? = null,
    val runs_from: String? = null, val runs_until: String? = null, val service_date: String? = null,
    val features: List<ObehyFeature> = emptyList(), val notes: List<ObehyNote> = emptyList(),
    val calendars: Map<String, Any?>? = null, val directions: List<ObehyTimetableDirection> = emptyList(),
)

internal fun readLineTimetable(data: ByteArray): ObehyLineTimetable? {
    val m = Json.obj(data) ?: return null
    return ObehyLineTimetable(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        line = m.one("line", ::readLine), runs_from = m.str("runs_from"), runs_until = m.str("runs_until"),
        service_date = m.str("service_date"), features = m.rows("features", ::readFeature),
        notes = m.rows("notes", ::readNote), calendars = m.obj("calendars"),
        directions = m.rows("directions", ::readTimetableDirection))
}

data class ObehyLineTrip(
    val trip_id: String? = null, val service_date: String? = null, val trip_short_name: String? = null,
    val headsign: String? = null, val first_departure: String? = null, val last_arrival: String? = null,
    val lifecycle: String? = null, val delay_min: Int? = null, val punctuality: String? = null,
    val vehicles: List<ObehyTripVehicle> = emptyList(),
)

internal fun readLineTrip(m: Map<String, Any?>) = ObehyLineTrip(
    trip_id = m.str("trip_id"), service_date = m.str("service_date"),
    trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"),
    first_departure = m.str("first_departure"), last_arrival = m.str("last_arrival"),
    lifecycle = m.str("lifecycle"), delay_min = m.int("delay_min"), punctuality = m.str("punctuality"),
    vehicles = m.rows("vehicles", ::readTripVehicle),
)

data class ObehyLineTrips(
    val release_id: String? = null, val generated_at: String? = null, val line: ObehyLine? = null,
    val service_date: String? = null, val trips: List<ObehyLineTrip> = emptyList(),
)

internal fun readLineTrips(data: ByteArray): ObehyLineTrips? {
    val m = Json.obj(data) ?: return null
    return ObehyLineTrips(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        line = m.one("line", ::readLine), service_date = m.str("service_date"),
        trips = m.rows("trips", ::readLineTrip))
}

// --- Status ---

data class ObehySourceHealth(
    val source: String? = null, val channel: String? = null, val last_minute: String? = null,
    val polls: Int? = null, val errors: Int? = null, val lag_ms: Int? = null,
)

internal fun readSourceHealth(m: Map<String, Any?>) = ObehySourceHealth(
    source = m.str("source"), channel = m.str("channel"), last_minute = m.str("last_minute"),
    polls = m.int("polls"), errors = m.int("errors"), lag_ms = m.int("lag_ms"),
)

data class ObehyRealtimeFreshness(
    val source: String? = null, val label: ObehyLabel? = null, val last_seen: String? = null,
)

internal fun readRealtimeFreshness(m: Map<String, Any?>) = ObehyRealtimeFreshness(
    source = m.str("source"), label = m.one("label", ::readLabel), last_seen = m.str("last_seen"),
)

data class ObehyStatus(
    val release_id: String? = null, val generated_at: String? = null, val api_version: String? = null,
    val activated_at: String? = null, val sources: List<ObehySourceHealth> = emptyList(),
    val realtime: List<ObehyRealtimeFreshness> = emptyList(), val realtime_at: String? = null,
)

internal fun readStatus(data: ByteArray): ObehyStatus? {
    val m = Json.obj(data) ?: return null
    return ObehyStatus(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        api_version = m.str("api_version"), activated_at = m.str("activated_at"),
        sources = m.rows("sources", ::readSourceHealth), realtime = m.rows("realtime", ::readRealtimeFreshness),
        realtime_at = m.str("realtime_at"))
}

// --- Vehicles ---

data class ObehyVehicleTraits(
    val low_floor: Boolean? = null, val air_conditioning: Boolean? = null,
    val wheelchair_accessible: Boolean? = null, val manufacturer: String? = null, val model: String? = null,
    val operator: String? = null, val licence_plate: String? = null, val fleet_number: String? = null,
)

internal fun readVehicleTraits(m: Map<String, Any?>) = ObehyVehicleTraits(
    low_floor = m.bool("low_floor"), air_conditioning = m.bool("air_conditioning"),
    wheelchair_accessible = m.bool("wheelchair_accessible"), manufacturer = m.str("manufacturer"),
    model = m.str("model"), operator = m.str("operator"), licence_plate = m.str("licence_plate"),
    fleet_number = m.str("fleet_number"),
)

data class ObehySourceVehicleRef(val source: String? = null, val source_vehicle_id: String? = null)

internal fun readSourceVehicleRef(m: Map<String, Any?>) = ObehySourceVehicleRef(
    source = m.str("source"), source_vehicle_id = m.str("source_vehicle_id"),
)

data class ObehyRealtimeSource(
    val source: String? = null, val label: ObehyLabel? = null, val heard_at: String? = null,
    val position_at: String? = null, val reported_delay_s: Int? = null, val leads_position: Boolean? = null,
)

internal fun readRealtimeSource(m: Map<String, Any?>) = ObehyRealtimeSource(
    source = m.str("source"), label = m.one("label", ::readLabel), heard_at = m.str("heard_at"),
    position_at = m.str("position_at"), reported_delay_s = m.int("reported_delay_s"),
    leads_position = m.bool("leads_position"),
)

data class ObehyTripRealtime(
    val lifecycle: String? = null, val delay_min: Int? = null, val punctuality: String? = null,
    val off_route: Boolean? = null, val stale: Boolean? = null, val updated_at: String? = null,
    val sources: List<ObehyRealtimeSource> = emptyList(),
)

internal fun readTripRealtime(m: Map<String, Any?>) = ObehyTripRealtime(
    lifecycle = m.str("lifecycle"), delay_min = m.int("delay_min"), punctuality = m.str("punctuality"),
    off_route = m.bool("off_route"), stale = m.bool("stale"), updated_at = m.str("updated_at"),
    sources = m.rows("sources", ::readRealtimeSource),
)

data class ObehyTripVehicle(
    val vehicle_id: String? = null, val state: String? = null, val last_seen: String? = null,
    val position_at: String? = null, val latitude: Double? = null, val longitude: Double? = null,
    val bearing: Double? = null, val traits: ObehyVehicleTraits? = null,
    val sources: List<String> = emptyList(), val physical: Boolean? = null,
    val followed_as: ObehySourceVehicleRef? = null,
)

internal fun readTripVehicle(m: Map<String, Any?>) = ObehyTripVehicle(
    vehicle_id = m.str("vehicle_id"), state = m.str("state"), last_seen = m.str("last_seen"),
    position_at = m.str("position_at"), latitude = m.dbl("latitude"), longitude = m.dbl("longitude"),
    bearing = m.dbl("bearing"), traits = m.one("traits", ::readVehicleTraits),
    sources = m.texts("sources"), physical = m.bool("physical"),
    followed_as = m.one("followed_as", ::readSourceVehicleRef),
)

/** One vehicle row exactly as a cell or bbox answer carries it; the grid merge keys on `vehicle_id`. */
data class ObehyVehicleData(
    val vehicle_id: String? = null, val feed: String? = null, val source: String? = null,
    val state: String? = null, val last_seen: String? = null, val position_at: String? = null,
    val latitude: Double? = null, val longitude: Double? = null, val bearing: Double? = null,
    val trip_id: String? = null, val service_date: String? = null, val line: ObehyLine? = null,
    val trip_short_name: String? = null, val headsign: String? = null, val delay_min: Int? = null,
    val punctuality: String? = null, val traits: ObehyVehicleTraits? = null,
    val sources: List<String> = emptyList(), val distance_m: Int? = null,
)

internal fun readVehicleData(m: Map<String, Any?>) = ObehyVehicleData(
    vehicle_id = m.str("vehicle_id"), feed = m.str("feed"), source = m.str("source"),
    state = m.str("state"), last_seen = m.str("last_seen"), position_at = m.str("position_at"),
    latitude = m.dbl("latitude"), longitude = m.dbl("longitude"), bearing = m.dbl("bearing"),
    trip_id = m.str("trip_id"), service_date = m.str("service_date"), line = m.one("line", ::readLine),
    trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"), delay_min = m.int("delay_min"),
    punctuality = m.str("punctuality"), traits = m.one("traits", ::readVehicleTraits),
    sources = m.texts("sources"), distance_m = m.int("distance_m"),
)

data class ObehyVehicles(
    val release_id: String? = null, val generated_at: String? = null,
    val vehicles: List<ObehyVehicleData> = emptyList(),
)

internal fun readVehicles(data: ByteArray): ObehyVehicles? {
    val m = Json.obj(data) ?: return null
    return ObehyVehicles(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        vehicles = m.rows("vehicles", ::readVehicleData).filter { !it.vehicle_id.isNullOrBlank() })
}

data class ObehyRegistryEntry(
    val vehicle_id: String? = null, val public_label: String? = null, val model: String? = null,
    val manufacturer: String? = null, val datasets: List<String> = emptyList(),
)

internal fun readRegistryEntry(m: Map<String, Any?>) = ObehyRegistryEntry(
    vehicle_id = m.str("vehicle_id"), public_label = m.str("public_label"), model = m.str("model"),
    manufacturer = m.str("manufacturer"), datasets = m.texts("datasets"),
)

data class ObehyVehicleSource(
    val source: String? = null, val label: ObehyLabel? = null, val source_vehicle_id: String? = null,
    val state: String? = null, val last_seen: String? = null, val bound_by: String? = null,
    val physical: Boolean? = null,
)

internal fun readVehicleSource(m: Map<String, Any?>) = ObehyVehicleSource(
    source = m.str("source"), label = m.one("label", ::readLabel),
    source_vehicle_id = m.str("source_vehicle_id"), state = m.str("state"), last_seen = m.str("last_seen"),
    bound_by = m.str("bound_by"), physical = m.bool("physical"),
)

data class ObehyVehicleStatement(
    val value: String? = null, val origin: String? = null, val source: String? = null,
    val observed_at: String? = null,
)

internal fun readVehicleStatement(m: Map<String, Any?>) = ObehyVehicleStatement(
    value = m.str("value"), origin = m.str("origin"), source = m.str("source"),
    observed_at = m.str("observed_at"),
)

data class ObehyVehicleAttributeValue(
    val attribute: String? = null, val label: ObehyLabel? = null, val icon: String? = null,
    val value: String? = null, val origin: String? = null, val source: String? = null,
    val observed_at: String? = null, val conflict: Boolean? = null,
    val statements: List<ObehyVehicleStatement> = emptyList(),
)

internal fun readVehicleAttributeValue(m: Map<String, Any?>) = ObehyVehicleAttributeValue(
    attribute = m.str("attribute"), label = m.one("label", ::readLabel), icon = m.str("icon"),
    value = m.str("value"), origin = m.str("origin"), source = m.str("source"),
    observed_at = m.str("observed_at"), conflict = m.bool("conflict"),
    statements = m.rows("statements", ::readVehicleStatement),
)

data class ObehyVehicleDetail(
    val release_id: String? = null, val generated_at: String? = null, val vehicle_id: String? = null,
    val vehicle: ObehyVehicleData? = null, val registry: ObehyRegistryEntry? = null,
    val reports: List<ObehyVehicleSource> = emptyList(), val sources: List<String> = emptyList(),
    val attributes: List<ObehyVehicleAttributeValue> = emptyList(),
)

internal fun readVehicleDetail(data: ByteArray): ObehyVehicleDetail? {
    val m = Json.obj(data) ?: return null
    return ObehyVehicleDetail(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        vehicle_id = m.str("vehicle_id"), vehicle = m.one("vehicle", ::readVehicleData),
        registry = m.one("registry", ::readRegistryEntry), reports = m.rows("reports", ::readVehicleSource),
        sources = m.texts("sources"), attributes = m.rows("attributes", ::readVehicleAttributeValue))
}

// --- Vehicle days (chains) ---

data class ObehyChainJourney(
    val journey: ObehyJourneyKey? = null, val service_date: String? = null, val trip_id: String? = null,
    val line: ObehyLine? = null, val route_name: String? = null, val headsign: String? = null,
    val origin: String? = null, val departure: String? = null, val destination: String? = null,
    val arrival: String? = null, val first_seen: String? = null, val last_seen: String? = null,
    val layover_s: Int? = null,
)

internal fun readChainJourney(m: Map<String, Any?>) = ObehyChainJourney(
    journey = m.one("journey", ::readJourneyKey), service_date = m.str("service_date"),
    trip_id = m.str("trip_id"), line = m.one("line", ::readLine), route_name = m.str("route_name"),
    headsign = m.str("headsign"), origin = m.str("origin"), departure = m.str("departure"),
    destination = m.str("destination"), arrival = m.str("arrival"), first_seen = m.str("first_seen"),
    last_seen = m.str("last_seen"), layover_s = m.int("layover_s"),
)

data class ObehyVehicleChain(
    val vehicle_id: String? = null, val source: String? = null, val source_vehicle_id: String? = null,
    val fleet_number: String? = null, val public_label: String? = null, val manufacturer: String? = null,
    val model: String? = null, val first_seen: String? = null, val last_seen: String? = null,
    val journeys: List<ObehyChainJourney> = emptyList(), val display_name: String? = null,
)

internal fun readVehicleChain(m: Map<String, Any?>) = ObehyVehicleChain(
    vehicle_id = m.str("vehicle_id"), source = m.str("source"), source_vehicle_id = m.str("source_vehicle_id"),
    fleet_number = m.str("fleet_number"), public_label = m.str("public_label"),
    manufacturer = m.str("manufacturer"), model = m.str("model"), first_seen = m.str("first_seen"),
    last_seen = m.str("last_seen"), journeys = m.rows("journeys", ::readChainJourney),
    display_name = m.str("display_name"),
)

data class ObehyVehicleDay(
    val service_date: String? = null, val chains: List<ObehyVehicleChain> = emptyList(),
)

internal fun readVehicleDay(m: Map<String, Any?>) = ObehyVehicleDay(
    service_date = m.str("service_date"), chains = m.rows("chains", ::readVehicleChain),
)

data class ObehyVehicleDays(
    val release_id: String? = null, val generated_at: String? = null, val vehicle_id: String? = null,
    val since: String? = null, val until: String? = null, val days: List<ObehyVehicleDay> = emptyList(),
)

internal fun readVehicleDays(data: ByteArray): ObehyVehicleDays? {
    val m = Json.obj(data) ?: return null
    return ObehyVehicleDays(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        vehicle_id = m.str("vehicle_id"), since = m.str("since"), until = m.str("until"),
        days = m.rows("days", ::readVehicleDay))
}

// --- Trips ---

data class ObehyTripCall(
    val sequence: Int? = null, val location_id: String? = null, val name: String? = null,
    val latitude: Double? = null, val longitude: Double? = null,
    val boarding: String? = null, val alighting: String? = null, val flags: List<String> = emptyList(),
    val platform: String? = null, val scheduled_arrival: String? = null, val scheduled_departure: String? = null,
    val estimated_arrival: String? = null, val estimated_departure: String? = null,
    val status: String? = null, val source_class: String? = null, val delay_min: Int? = null,
    val punctuality: String? = null, val passed: Boolean? = null,
)

internal fun readTripCall(m: Map<String, Any?>) = ObehyTripCall(
    sequence = m.int("sequence"), location_id = m.str("location_id"), name = m.str("name"),
    latitude = m.dbl("latitude"), longitude = m.dbl("longitude"),
    boarding = m.str("boarding"), alighting = m.str("alighting"), flags = m.texts("flags"),
    platform = m.str("platform"), scheduled_arrival = m.str("scheduled_arrival"),
    scheduled_departure = m.str("scheduled_departure"), estimated_arrival = m.str("estimated_arrival"),
    estimated_departure = m.str("estimated_departure"), status = m.str("status"),
    source_class = m.str("source_class"), delay_min = m.int("delay_min"),
    punctuality = m.str("punctuality"), passed = m.bool("passed"),
)

data class ObehyTripPart(val trip_id: String? = null, val run_part: Int? = null)

internal fun readTripPart(m: Map<String, Any?>) =
    ObehyTripPart(trip_id = m.str("trip_id"), run_part = m.int("run_part"))

data class ObehyRunCall(
    val trip_id: String? = null, val continues_as: ObehyLine? = null, val call: ObehyTripCall? = null,
)

internal fun readRunCall(m: Map<String, Any?>) = ObehyRunCall(
    trip_id = m.str("trip_id"), continues_as = m.one("continues_as", ::readLine),
    call = m.one("call", ::readTripCall),
)

data class ObehyRunAlert(
    val alert: ObehyAlert? = null, val call: Int? = null, val line: ObehyLine? = null,
    val trip_short_name: String? = null,
)

internal fun readRunAlert(m: Map<String, Any?>) = ObehyRunAlert(
    alert = m.one("alert", ::readAlert), call = m.int("call"), line = m.one("line", ::readLine),
    trip_short_name = m.str("trip_short_name"),
)

data class ObehyTripRun(
    val calls: List<ObehyRunCall> = emptyList(), val next: Int? = null,
    val alerts: List<ObehyRunAlert> = emptyList(),
)

internal fun readTripRun(m: Map<String, Any?>) = ObehyTripRun(
    calls = m.rows("calls", ::readRunCall), next = m.int("next"), alerts = m.rows("alerts", ::readRunAlert),
)

data class ObehyConnection(
    val direction: String? = null, val at_sequence: Int? = null, val wait_minutes: Int? = null,
    val line: String? = null, val destination: String? = null, val note: String? = null,
    val trip: ObehyTripRef? = null,
)

internal fun readConnection(m: Map<String, Any?>) = ObehyConnection(
    direction = m.str("direction"), at_sequence = m.int("at_sequence"), wait_minutes = m.int("wait_minutes"),
    line = m.str("line"), destination = m.str("destination"), note = m.str("note"),
    trip = m.one("trip", ::readTripRef),
)

data class ObehyJourneyLink(
    val kind: String? = null, val journey: ObehyJourneyKey? = null, val trip: ObehyTripRef? = null,
)

internal fun readJourneyLink(m: Map<String, Any?>) = ObehyJourneyLink(
    kind = m.str("kind"), journey = m.one("journey", ::readJourneyKey), trip = m.one("trip", ::readTripRef),
)

data class ObehyTrip(
    val release_id: String? = null, val generated_at: String? = null, val trip_id: String? = null,
    val service_date: String? = null, val journey: ObehyJourneyKey? = null, val line: ObehyLine? = null,
    val agency: String? = null, val trip_short_name: String? = null, val headsign: String? = null,
    val wheelchair_accessible: Boolean? = null, val bikes_allowed: Boolean? = null,
    val amenities: ObehyAmenities? = null, val realtime: ObehyTripRealtime? = null,
    val vehicles: List<ObehyTripVehicle> = emptyList(), val run_parts: List<ObehyTripPart> = emptyList(),
    val composition: Boolean? = null, val calls: List<ObehyTripCall> = emptyList(),
    val next_call: Int? = null, val run: ObehyTripRun? = null, val features: List<ObehyFeature> = emptyList(),
    val notes: ObehyNoteGroups? = null, val connections: List<ObehyConnection> = emptyList(),
    val links: List<ObehyJourneyLink> = emptyList(), val alerts: List<ObehyAlert> = emptyList(),
    val shape: Map<String, Any?>? = null,
)

internal fun readTrip(data: ByteArray): ObehyTrip? {
    val m = Json.obj(data) ?: return null
    return ObehyTrip(
        release_id = m.str("release_id"), generated_at = m.str("generated_at"), trip_id = m.str("trip_id"),
        service_date = m.str("service_date"), journey = m.one("journey", ::readJourneyKey),
        line = m.one("line", ::readLine), agency = m.str("agency"),
        trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"),
        wheelchair_accessible = m.bool("wheelchair_accessible"), bikes_allowed = m.bool("bikes_allowed"),
        amenities = m.one("amenities", ::readAmenities), realtime = m.one("realtime", ::readTripRealtime),
        vehicles = m.rows("vehicles", ::readTripVehicle), run_parts = m.rows("run_parts", ::readTripPart),
        composition = m.bool("composition"), calls = m.rows("calls", ::readTripCall),
        next_call = m.int("next_call"), run = m.one("run", ::readTripRun),
        features = m.rows("features", ::readFeature), notes = m.one("notes", ::readNoteGroups),
        connections = m.rows("connections", ::readConnection), links = m.rows("links", ::readJourneyLink),
        alerts = m.rows("alerts", ::readAlert), shape = m.obj("shape"),
    )
}

data class ObehyGoneTrip(
    val type: String? = null, val title: String? = null, val status: Int? = null,
    val detail: String? = null, val service_date: String? = null, val journey: ObehyJourneyKey? = null,
    val by_key: String? = null,
)

internal fun readGoneTrip(data: ByteArray): ObehyGoneTrip? {
    val m = Json.obj(data) ?: return null
    return ObehyGoneTrip(type = m.str("type"), title = m.str("title"), status = m.int("status"),
        detail = m.str("detail"), service_date = m.str("service_date"),
        journey = m.one("journey", ::readJourneyKey), by_key = m.str("by_key"))
}

data class ObehyProblem(
    val type: String? = null, val title: String? = null, val status: Int? = null, val detail: String? = null,
)

internal fun readProblem(m: Map<String, Any?>) = ObehyProblem(
    type = m.str("type"), title = m.str("title"), status = m.int("status"), detail = m.str("detail"),
)

data class ObehyTripAnswer(val trip: ObehyTrip? = null, val gone: ObehyGoneTrip? = null)

// --- Trip history ---

data class ObehyHistoryVehicle(
    val vehicle_id: String? = null, val source: String? = null, val source_vehicle_id: String? = null,
    val fleet_number: String? = null, val public_label: String? = null, val physical: Boolean? = null,
    val display_name: String? = null,
)

internal fun readHistoryVehicle(m: Map<String, Any?>) = ObehyHistoryVehicle(
    vehicle_id = m.str("vehicle_id"), source = m.str("source"), source_vehicle_id = m.str("source_vehicle_id"),
    fleet_number = m.str("fleet_number"), public_label = m.str("public_label"),
    physical = m.bool("physical"), display_name = m.str("display_name"),
)

data class ObehyHistoryCall(
    val location_id: String? = null, val name: String? = null, val scheduled_arrival: String? = null,
    val scheduled_departure: String? = null, val actual_arrival: String? = null,
    val actual_departure: String? = null, val arrival_delay_s: Int? = null,
    val departure_delay_s: Int? = null, val arrival_estimated: Boolean? = null,
    val departure_estimated: Boolean? = null,
)

internal fun readHistoryCall(m: Map<String, Any?>) = ObehyHistoryCall(
    location_id = m.str("location_id"), name = m.str("name"), scheduled_arrival = m.str("scheduled_arrival"),
    scheduled_departure = m.str("scheduled_departure"), actual_arrival = m.str("actual_arrival"),
    actual_departure = m.str("actual_departure"), arrival_delay_s = m.int("arrival_delay_s"),
    departure_delay_s = m.int("departure_delay_s"), arrival_estimated = m.bool("arrival_estimated"),
    departure_estimated = m.bool("departure_estimated"),
)

data class ObehyHistoryDelay(
    val delay_s: Int? = null, val delay_min: Int? = null, val punctuality: String? = null,
    val estimated: Boolean? = null,
)

internal fun readHistoryDelay(m: Map<String, Any?>) = ObehyHistoryDelay(
    delay_s = m.int("delay_s"), delay_min = m.int("delay_min"), punctuality = m.str("punctuality"),
    estimated = m.bool("estimated"),
)

data class ObehyHistorySegmentRun(
    val first_call: Int? = null, val last_call: Int? = null, val start: ObehyHistoryDelay? = null,
    val end: ObehyHistoryDelay? = null, val worst: ObehyHistoryDelay? = null,
    val delays: List<ObehyHistoryDelay> = emptyList(),
)

internal fun readHistorySegmentRun(m: Map<String, Any?>) = ObehyHistorySegmentRun(
    first_call = m.int("first_call"), last_call = m.int("last_call"),
    start = m.one("start", ::readHistoryDelay), end = m.one("end", ::readHistoryDelay),
    worst = m.one("worst", ::readHistoryDelay), delays = m.rows("delays", ::readHistoryDelay),
)

data class ObehyHistoryDay(
    val service_date: String? = null, val trip_id: String? = null, val cancelled: Boolean? = null,
    val worked_by: List<ObehyHistoryVehicle> = emptyList(), val calls: List<ObehyHistoryCall> = emptyList(),
    val segment: ObehyHistorySegmentRun? = null,
)

internal fun readHistoryDay(m: Map<String, Any?>) = ObehyHistoryDay(
    service_date = m.str("service_date"), trip_id = m.str("trip_id"), cancelled = m.bool("cancelled"),
    worked_by = m.rows("worked_by", ::readHistoryVehicle), calls = m.rows("calls", ::readHistoryCall),
    segment = m.one("segment", ::readHistorySegmentRun),
)

data class ObehyHistoryStop(
    val location_id: String? = null, val name: String? = null, val runs: Int? = null,
    val on_time_share: Double? = null, val median_delay_s: Int? = null, val p90_delay_s: Int? = null,
    val max_delay_s: Int? = null,
)

internal fun readHistoryStop(m: Map<String, Any?>) = ObehyHistoryStop(
    location_id = m.str("location_id"), name = m.str("name"), runs = m.int("runs"),
    on_time_share = m.dbl("on_time_share"), median_delay_s = m.int("median_delay_s"),
    p90_delay_s = m.int("p90_delay_s"), max_delay_s = m.int("max_delay_s"),
)

data class ObehyHistorySegment(
    val start_location_id: String? = null, val end_location_id: String? = null, val runs: Int? = null,
    val on_time_share: Double? = null, val median_delay_s: Int? = null, val median_delay_min: Int? = null,
    val p90_delay_s: Int? = null,
)

internal fun readHistorySegment(m: Map<String, Any?>) = ObehyHistorySegment(
    start_location_id = m.str("start_location_id"), end_location_id = m.str("end_location_id"),
    runs = m.int("runs"), on_time_share = m.dbl("on_time_share"), median_delay_s = m.int("median_delay_s"),
    median_delay_min = m.int("median_delay_min"), p90_delay_s = m.int("p90_delay_s"),
)

data class ObehyTripHistory(
    val release_id: String? = null, val generated_at: String? = null, val trip_id: String? = null,
    val journey: ObehyJourneyKey? = null, val since: String? = null, val until: String? = null,
    val days: List<ObehyHistoryDay> = emptyList(), val cancelled: Int? = null,
    val stops: List<ObehyHistoryStop> = emptyList(), val segment: ObehyHistorySegment? = null,
)

internal fun readTripHistory(data: ByteArray): ObehyTripHistory? {
    val m = Json.obj(data) ?: return null
    return ObehyTripHistory(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        trip_id = m.str("trip_id"), journey = m.one("journey", ::readJourneyKey),
        since = m.str("since"), until = m.str("until"), days = m.rows("days", ::readHistoryDay),
        cancelled = m.int("cancelled"), stops = m.rows("stops", ::readHistoryStop),
        segment = m.one("segment", ::readHistorySegment))
}

// --- Circulations ---

data class ObehyObservedCirculation(
    val vehicle_id: String? = null, val source: String? = null, val source_vehicle_id: String? = null,
    val fleet_number: String? = null, val public_label: String? = null, val manufacturer: String? = null,
    val model: String? = null, val first_seen: String? = null, val last_seen: String? = null,
    val journeys: List<ObehyChainJourney> = emptyList(), val position: Int? = null,
    val display_name: String? = null,
)

internal fun readObservedCirculation(m: Map<String, Any?>) = ObehyObservedCirculation(
    vehicle_id = m.str("vehicle_id"), source = m.str("source"), source_vehicle_id = m.str("source_vehicle_id"),
    fleet_number = m.str("fleet_number"), public_label = m.str("public_label"),
    manufacturer = m.str("manufacturer"), model = m.str("model"), first_seen = m.str("first_seen"),
    last_seen = m.str("last_seen"), journeys = m.rows("journeys", ::readChainJourney),
    position = m.int("position"), display_name = m.str("display_name"),
)

data class ObehyBlockTrip(
    val trip_id: String? = null, val service_date: String? = null, val line: ObehyLine? = null,
    val trip_short_name: String? = null, val headsign: String? = null, val origin: String? = null,
    val departure: String? = null, val destination: String? = null, val arrival: String? = null,
)

internal fun readBlockTrip(m: Map<String, Any?>) = ObehyBlockTrip(
    trip_id = m.str("trip_id"), service_date = m.str("service_date"), line = m.one("line", ::readLine),
    trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"), origin = m.str("origin"),
    departure = m.str("departure"), destination = m.str("destination"), arrival = m.str("arrival"),
)

data class ObehyPlannedCirculation(
    val source: String? = null, val trips: List<ObehyBlockTrip> = emptyList(),
)

internal fun readPlannedCirculation(m: Map<String, Any?>) = ObehyPlannedCirculation(
    source = m.str("source"), trips = m.rows("trips", ::readBlockTrip),
)

data class ObehyScopedChain(
    val vehicle_id: String? = null, val source: String? = null, val source_vehicle_id: String? = null,
    val fleet_number: String? = null, val public_label: String? = null, val manufacturer: String? = null,
    val model: String? = null, val first_seen: String? = null, val last_seen: String? = null,
    val journeys: List<ObehyChainJourney> = emptyList(), val matched: List<Int> = emptyList(),
    val display_name: String? = null,
)

internal fun readScopedChain(m: Map<String, Any?>) = ObehyScopedChain(
    vehicle_id = m.str("vehicle_id"), source = m.str("source"), source_vehicle_id = m.str("source_vehicle_id"),
    fleet_number = m.str("fleet_number"), public_label = m.str("public_label"),
    manufacturer = m.str("manufacturer"), model = m.str("model"), first_seen = m.str("first_seen"),
    last_seen = m.str("last_seen"), journeys = m.rows("journeys", ::readChainJourney),
    matched = m.ints("matched"), display_name = m.str("display_name"),
)

data class ObehyCirculationRow(
    val vehicle_id: String? = null, val display_name: String? = null,
    val chains: List<ObehyScopedChain> = emptyList(),
)

internal fun readCirculationRow(m: Map<String, Any?>) = ObehyCirculationRow(
    vehicle_id = m.str("vehicle_id"), display_name = m.str("display_name"),
    chains = m.rows("chains", ::readScopedChain),
)

data class ObehyCirculations(
    val release_id: String? = null, val generated_at: String? = null, val source: String? = null,
    val service_date: String? = null, val agency_ids: List<String> = emptyList(),
    val modes: List<String> = emptyList(), val route_id: String? = null,
    val source_vehicle_id: String? = null, val rows: List<ObehyCirculationRow> = emptyList(),
)

internal fun readCirculations(data: ByteArray): ObehyCirculations? {
    val m = Json.obj(data) ?: return null
    return ObehyCirculations(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        source = m.str("source"), service_date = m.str("service_date"), agency_ids = m.texts("agency_ids"),
        modes = m.texts("modes"), route_id = m.str("route_id"), source_vehicle_id = m.str("source_vehicle_id"),
        rows = m.rows("rows", ::readCirculationRow))
}

data class ObehyScopeMode(val mode: String? = null, val vehicles: Int? = null)

internal fun readScopeMode(m: Map<String, Any?>) =
    ObehyScopeMode(mode = m.str("mode"), vehicles = m.int("vehicles"))

data class ObehyScopeAgency(
    val agency_ids: List<String> = emptyList(), val name: String? = null, val vehicles: Int? = null,
    val modes: List<ObehyScopeMode> = emptyList(),
)

internal fun readScopeAgency(m: Map<String, Any?>) = ObehyScopeAgency(
    agency_ids = m.texts("agency_ids"), name = m.str("name"), vehicles = m.int("vehicles"),
    modes = m.rows("modes", ::readScopeMode),
)

data class ObehyScopeRoute(
    val line: ObehyLine? = null, val agency: String? = null, val vehicles: Int? = null,
)

internal fun readScopeRoute(m: Map<String, Any?>) = ObehyScopeRoute(
    line = m.one("line", ::readLine), agency = m.str("agency"), vehicles = m.int("vehicles"),
)

data class ObehyScopeSource(
    val source: String? = null, val label: ObehyLabel? = null, val vehicles: Int? = null,
)

internal fun readScopeSource(m: Map<String, Any?>) = ObehyScopeSource(
    source = m.str("source"), label = m.one("label", ::readLabel), vehicles = m.int("vehicles"),
)

data class ObehyCirculationScopes(
    val release_id: String? = null, val generated_at: String? = null, val source: String? = null,
    val service_date: String? = null, val sources: List<ObehyScopeSource> = emptyList(),
    val agencies: List<ObehyScopeAgency> = emptyList(), val routes: List<ObehyScopeRoute> = emptyList(),
)

internal fun readCirculationScopes(data: ByteArray): ObehyCirculationScopes? {
    val m = Json.obj(data) ?: return null
    return ObehyCirculationScopes(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        source = m.str("source"), service_date = m.str("service_date"),
        sources = m.rows("sources", ::readScopeSource), agencies = m.rows("agencies", ::readScopeAgency),
        routes = m.rows("routes", ::readScopeRoute))
}

data class ObehyCirculation(
    val release_id: String? = null, val generated_at: String? = null, val trip_id: String? = null,
    val service_date: String? = null, val observed: List<ObehyObservedCirculation> = emptyList(),
    val planned: ObehyPlannedCirculation? = null,
)

internal fun readCirculation(data: ByteArray): ObehyCirculation? {
    val m = Json.obj(data) ?: return null
    return ObehyCirculation(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        trip_id = m.str("trip_id"), service_date = m.str("service_date"),
        observed = m.rows("observed", ::readObservedCirculation),
        planned = m.one("planned", ::readPlannedCirculation))
}

// --- Composition ---

data class ObehyCompositionCall(
    val sequence: Int? = null, val location_id: String? = null, val name: String? = null,
)

internal fun readCompositionCall(m: Map<String, Any?>) = ObehyCompositionCall(
    sequence = m.int("sequence"), location_id = m.str("location_id"), name = m.str("name"),
)

data class ObehyCabEnds(val front: Boolean? = null, val rear: Boolean? = null)

internal fun readCabEnds(m: Map<String, Any?>) =
    ObehyCabEnds(front = m.bool("front"), rear = m.bool("rear"))

data class ObehySegmentVehicle(
    val unit: Int? = null, val cab: ObehyCabEnds? = null, val partial: Boolean? = null,
)

internal fun readSegmentVehicle(m: Map<String, Any?>) = ObehySegmentVehicle(
    unit = m.int("unit"), cab = m.one("cab", ::readCabEnds), partial = m.bool("partial"),
)

data class ObehyCompositionSegment(
    val from_call: ObehyCompositionCall? = null, val to_call: ObehyCompositionCall? = null,
    val vehicles: List<ObehySegmentVehicle> = emptyList(),
)

internal fun readCompositionSegment(m: Map<String, Any?>) = ObehyCompositionSegment(
    from_call = m.one("from_call", ::readCompositionCall), to_call = m.one("to_call", ::readCompositionCall),
    vehicles = m.rows("vehicles", ::readSegmentVehicle),
)

data class ObehyCompositionStretch(
    val from_call: ObehyCompositionCall? = null, val to_call: ObehyCompositionCall? = null,
    val segments: List<Int> = emptyList(),
)

internal fun readCompositionStretch(m: Map<String, Any?>) = ObehyCompositionStretch(
    from_call = m.one("from_call", ::readCompositionCall), to_call = m.one("to_call", ::readCompositionCall),
    segments = m.ints("segments"),
)

data class ObehyUnitFeature(
    val feature: String? = null, val label: ObehyLabel? = null, val icon: String? = null, val text: String? = null,
)

internal fun readUnitFeature(m: Map<String, Any?>) = ObehyUnitFeature(
    feature = m.str("feature"), label = m.one("label", ::readLabel), icon = m.str("icon"), text = m.str("text"),
)

data class ObehyCompositionUnit(
    val source: String? = null, val label: ObehyLabel? = null, val sequence: Int? = null,
    val kind: String? = null, val role: String? = null, val vehicle_id: String? = null,
    val vehicle_type: String? = null, val coach_number: String? = null, val classes: List<Int> = emptyList(),
    val features: List<ObehyUnitFeature> = emptyList(), val destination: String? = null,
    val details: Map<String, Any?>? = null, val from_call: ObehyCompositionCall? = null,
    val to_call: ObehyCompositionCall? = null, val open: Boolean? = null, val observed_at: String? = null,
)

internal fun readCompositionUnit(m: Map<String, Any?>) = ObehyCompositionUnit(
    source = m.str("source"), label = m.one("label", ::readLabel), sequence = m.int("sequence"),
    kind = m.str("kind"), role = m.str("role"), vehicle_id = m.str("vehicle_id"),
    vehicle_type = m.str("vehicle_type"), coach_number = m.str("coach_number"), classes = m.ints("classes"),
    features = m.rows("features", ::readUnitFeature), destination = m.str("destination"),
    details = m.obj("details"), from_call = m.one("from_call", ::readCompositionCall),
    to_call = m.one("to_call", ::readCompositionCall), open = m.bool("open"), observed_at = m.str("observed_at"),
)

data class ObehyCompositionSource(
    val lookup: String? = null, val source: String? = null, val label: ObehyLabel? = null,
    val outcome: String? = null, val reason: String? = null,
)

internal fun readCompositionSource(m: Map<String, Any?>) = ObehyCompositionSource(
    lookup = m.str("lookup"), source = m.str("source"), label = m.one("label", ::readLabel),
    outcome = m.str("outcome"), reason = m.str("reason"),
)

data class ObehyComposition(
    val release_id: String? = null, val generated_at: String? = null, val trip_id: String? = null,
    val service_date: String? = null, val from_location_id: String? = null, val status: String? = null,
    val retry_after_s: Int? = null, val requested_at: String? = null, val answered_at: String? = null,
    val sources: List<ObehyCompositionSource> = emptyList(), val units: List<ObehyCompositionUnit> = emptyList(),
    val segments: List<ObehyCompositionSegment> = emptyList(),
    val stretches: List<ObehyCompositionStretch> = emptyList(),
    val here_segment: Int? = null, val here_stretch: Int? = null,
)

internal fun readComposition(data: ByteArray): ObehyComposition? {
    val m = Json.obj(data) ?: return null
    return ObehyComposition(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        trip_id = m.str("trip_id"), service_date = m.str("service_date"),
        from_location_id = m.str("from_location_id"), status = m.str("status"),
        retry_after_s = m.int("retry_after_s"), requested_at = m.str("requested_at"),
        answered_at = m.str("answered_at"), sources = m.rows("sources", ::readCompositionSource),
        units = m.rows("units", ::readCompositionUnit), segments = m.rows("segments", ::readCompositionSegment),
        stretches = m.rows("stretches", ::readCompositionStretch), here_segment = m.int("here_segment"),
        here_stretch = m.int("here_stretch"))
}

/** A composition answer: [pending] when the server answered 202 (or said `status: pending`). */
data class ObehyCompositionAnswer(
    val composition: ObehyComposition? = null, val pending: Boolean = false, val retryAfterS: Long? = null,
) {
    val ready: Boolean get() = !pending && composition != null
}

// --- Journey enrichment ---

data class ObehyEnrichLegRequest(
    val trip_id: String,
    val from_stop_id: String? = null,
    val to_stop_id: String? = null,
    val stop_ids: List<String> = emptyList(),
)

data class ObehyEnrichedLeg(
    val motis_trip_id: String? = null, val outcome: String? = null, val detail: String? = null,
    val trip: ObehyTripRef? = null, val journey: ObehyJourneyKey? = null, val line: ObehyLine? = null,
    val agency: String? = null, val trip_short_name: String? = null, val headsign: String? = null,
    val realtime: ObehyTripRealtime? = null, val vehicles: List<ObehyTripVehicle> = emptyList(),
    val composition: Boolean? = null, val calls: List<ObehyTripCall> = emptyList(),
    val leg_calls: Boolean? = null, val stop_sequences: List<Any?> = emptyList(),
    val alerts: List<ObehyAlert> = emptyList(),
)

internal fun readEnrichedLeg(m: Map<String, Any?>) = ObehyEnrichedLeg(
    motis_trip_id = m.str("motis_trip_id"), outcome = m.str("outcome"), detail = m.str("detail"),
    trip = m.one("trip", ::readTripRef), journey = m.one("journey", ::readJourneyKey),
    line = m.one("line", ::readLine), agency = m.str("agency"),
    trip_short_name = m.str("trip_short_name"), headsign = m.str("headsign"),
    realtime = m.one("realtime", ::readTripRealtime), vehicles = m.rows("vehicles", ::readTripVehicle),
    composition = m.bool("composition"), calls = m.rows("calls", ::readTripCall),
    leg_calls = m.bool("leg_calls"), stop_sequences = m.list("stop_sequences").orEmpty(),
    alerts = m.rows("alerts", ::readAlert),
)

data class ObehyEnrichment(
    val release_id: String? = null, val generated_at: String? = null,
    val legs: List<ObehyEnrichedLeg> = emptyList(),
)

internal fun readEnrichment(data: ByteArray): ObehyEnrichment? {
    val m = Json.obj(data) ?: return null
    return ObehyEnrichment(release_id = m.str("release_id"), generated_at = m.str("generated_at"),
        legs = m.rows("legs", ::readEnrichedLeg))
}

/** A leg whose enrichment passed the resolved-only check, next to the request that asked for it. */
data class ObehyResolvedLeg(val request: ObehyEnrichLegRequest, val leg: ObehyEnrichedLeg)

/** Only a leg the server truly resolved serves an enrichment: the outcome says so, a trip or a
 * journey answered, and every stop the request named shows up among the leg's calls, from first
 * to last. Anything else stays unenriched rather than pointing a rider at the wrong train. */
internal fun obehyResolvedLeg(request: ObehyEnrichLegRequest, leg: ObehyEnrichedLeg): Boolean {
    if (leg.outcome?.equals("resolved", ignoreCase = true) != true) return false
    if (leg.trip == null && leg.journey == null) return false
    val ids = leg.calls.mapNotNull { it.location_id }
    if (request.stop_ids.any { it !in ids }) return false
    val from = request.from_stop_id
    if (from != null && ids.indexOf(from) < 0) return false
    val to = request.to_stop_id
    if (to != null) {
        val at = ids.indexOf(to)
        if (at < 0) return false
        if (from != null && at < ids.indexOf(from)) return false
    }
    return true
}
