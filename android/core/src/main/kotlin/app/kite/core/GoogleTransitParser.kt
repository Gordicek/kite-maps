package app.kite.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Parses Google Maps public-transit (`!3e3`) directions payloads from `APP_INITIALIZATION_STATE`
 * into Kite's [TransitTrip] / [TransitLeg] model so transit works globally (Malta, Istanbul, etc.)
 * wherever Transitous does not have coverage — including synthetic Earlier/Later paging, origin
 * timezone offsets, platform numbers, walk sub-steps, and start/end walk connectors.
 */
object GoogleTransitParser {

    data class GoogleTransitResult(
        val trips: List<TransitTrip>,
        val tzOffsetSeconds: Long? = null,
    )

    data class GoogleCursor(
        val earlier: Boolean,
        val timeMillis: Long,
        val arriveBy: Boolean,
        val tzOffsetSeconds: Long?,
    )

    private fun glong(v: Any?): Long? = (v as? Number)?.toLong()
    private fun gdouble(v: Any?): Double? = (v as? Number)?.toDouble()
    private fun validCoord(c: LatLng?): LatLng? = c?.takeIf { it.isWebMercatorCoordinate() && (it.lat != 0.0 || it.lng != 0.0) }

    fun encodeCursor(earlier: Boolean, timeMillis: Long, arriveBy: Boolean, tzOffsetSeconds: Long?): String =
        "GOOGLE|${if (earlier) "E" else "L"}|$timeMillis|${if (arriveBy) 1 else 0}|${tzOffsetSeconds?.toString().orEmpty()}"

    fun parseCursor(cursor: String?): GoogleCursor? {
        if (cursor == null || !cursor.startsWith("GOOGLE|")) return null
        val parts = cursor.split('|')
        if (parts.size < 4) return null
        val earlier = parts[1] == "E"
        val timeMs = parts[2].toLongOrNull() ?: return null
        val arriveBy = parts[3] == "1"
        val tz = parts.getOrNull(4)?.takeIf { it.isNotBlank() }?.toLongOrNull()
        return GoogleCursor(earlier, timeMs, arriveBy, tz)
    }

    fun buildEarlierCursor(trips: List<TransitTrip>, fallbackAnchorMs: Long, tzOffsetSeconds: Long?): String {
        val minArrive = trips.mapNotNull { it.arrive }.minOrNull()
        if (minArrive != null) {
            return encodeCursor(earlier = true, timeMillis = minArrive - 60_000L, arriveBy = true, tzOffsetSeconds = tzOffsetSeconds)
        }
        val minDepart = trips.mapNotNull { it.depart }.minOrNull() ?: fallbackAnchorMs
        return encodeCursor(earlier = true, timeMillis = minDepart - 30 * 60_000L, arriveBy = false, tzOffsetSeconds = tzOffsetSeconds)
    }

    fun buildLaterCursor(trips: List<TransitTrip>, fallbackAnchorMs: Long, tzOffsetSeconds: Long?): String {
        val maxDepart = trips.mapNotNull { it.depart }.maxOrNull()
        val target = if (maxDepart != null) maxDepart + 60_000L else fallbackAnchorMs + 30 * 60_000L
        return encodeCursor(earlier = false, timeMillis = target, arriveBy = false, tzOffsetSeconds = tzOffsetSeconds)
    }

    fun dedupKey(trip: TransitTrip): String =
        trip.rides.joinToString(",") { "${it.mode}:${it.line}:${it.fromName}->${it.toName}" } +
            "|${(trip.depart ?: 0L) / 60_000L}|${(trip.arrive ?: 0L) / 60_000L}"

    fun buildTransitUrl(
        origin: LatLng,
        destination: LatLng,
        timeMillis: Long? = null,
        arriveBy: Boolean = false,
        lang: String = "en",
        options: TransitOptions = TransitOptions(),
        tzOffsetSeconds: Long? = null,
    ): String {
        val entries = mutableListOf<String>()
        // Field order in Google pb block matters: 4e (routePref) before 5e (vehicle modes) before 6e/7e/8j (time).
        if (options.direct) entries += "4e2"
        if (options.modes.size in 1 until TransitModeFilter.entries.size) {
            val googleModes = linkedSetOf<Int>()
            if (TransitModeFilter.BUS in options.modes) googleModes += 0
            if (TransitModeFilter.METRO in options.modes) googleModes += 1
            if (TransitModeFilter.TRAIN in options.modes) googleModes += 2
            if (TransitModeFilter.TRAM in options.modes) googleModes += 3
            googleModes.sorted().forEach { entries += "5e$it" }
        }
        if (timeMillis != null) {
            val ref = if (arriveBy) 1 else 0
            val offsetSec = tzOffsetSeconds ?: (java.util.TimeZone.getDefault().getOffset(timeMillis) / 1000L)
            val localSec = (timeMillis / 1000L) + offsetSec
            entries += listOf("6e$ref", "7e2", "8j$localSec")
        }
        val data = if (entries.isEmpty()) {
            "!4m2!4m1!3e3"
        } else {
            "!4m${entries.size + 3}!4m${entries.size + 2}!2m${entries.size}!" + entries.joinToString("!") + "!3e3"
        }
        return "https://www.google.com/maps/dir/${origin.lat.plain()},${origin.lng.plain()}/" +
            "${destination.lat.plain()},${destination.lng.plain()}/data=$data?hl=$lang&gl=us"
    }

    fun parse(body: String, origin: LatLng, destination: LatLng): List<TransitTrip> =
        parseWithMeta(body, origin, destination).trips

    fun parseWithMeta(body: String, origin: LatLng, destination: LatLng): GoogleTransitResult {
        val root = GoogleJSON.parse(body) ?: return GoogleTransitResult(emptyList(), null)
        val tripNodes = arr(at(root, 0, 1)) ?: return GoogleTransitResult(emptyList(), null)
        var tzOffset: Long? = null
        val trips = tripNodes.mapNotNull { node ->
            runCatching {
                val summary = at(node, 0) ?: node
                if (tzOffset == null) tzOffset = extractTzOffset(summary)
                parseTrip(node, origin, destination)
            }.getOrNull()
        }.filter { it.legs.isNotEmpty() && it.rides.isNotEmpty() && it.durationSeconds > 0 }
        return GoogleTransitResult(trips, tzOffset)
    }

    private fun extractTzOffset(summary: Any?): Long? {
        val depTuple = at(summary, 5, 0)
        glong(at(depTuple, 3))?.takeIf { it in -50_400L..50_400L }?.let { return it }
        val zoneId = gstr(at(depTuple, 1))?.takeIf { '/' in it } ?: return null
        val epoch = glong(at(depTuple, 0)) ?: (System.currentTimeMillis() / 1000L)
        return runCatching { ZoneId.of(zoneId).rules.getOffset(Instant.ofEpochSecond(epoch)).totalSeconds.toLong() }.getOrNull()
    }

    private fun parseTrip(tripNode: Any?, origin: LatLng, destination: LatLng): TransitTrip? {
        val summary = at(tripNode, 0) ?: tripNode
        val departSec = glong(at(summary, 5, 0, 0))
        val arriveSec = glong(at(summary, 5, 1, 0))
        val durationSec = gdouble(at(summary, 3, 0))
            ?: if (departSec != null && arriveSec != null && arriveSec > departSec) (arriveSec - departSec).toDouble() else return null
        val agencyName = gstr(at(summary, 6, 4, 0, 0))
        val legNodes = arr(at(tripNode, 1)).orEmpty().flatMap { arr(at(it, 1)).orEmpty() }
            .ifEmpty { arr(at(tripNode, 1, 0, 1)).orEmpty() }
        val rawLegs = legNodes.mapNotNull { parseLeg(it, agencyName) }
        val legs = normalizeAndConnectLegs(rawLegs, origin, destination)
        val rides = legs.count { !it.isWalk }
        if (legs.isEmpty() || rides == 0) return null
        return TransitTrip(
            depart = departSec?.times(1000L) ?: legs.firstNotNullOfOrNull { it.depart },
            arrive = arriveSec?.times(1000L) ?: legs.lastOrNull()?.arrive,
            durationSeconds = durationSec,
            transfers = (rides - 1).coerceAtLeast(0),
            legs = legs.map { it.copy(provider = TransitProviderId.GOOGLE) },
            provider = TransitProviderId.GOOGLE,
        )
    }

    private fun parseLeg(legNode: Any?, fallbackAgency: String?): TransitLeg? {
        val sum = at(legNode, 0) ?: legNode
        val durationSec = gdouble(at(sum, 3, 0)) ?: 0.0
        val distanceMeters = gdouble(at(sum, 2, 0)) ?: 0.0
        val badges = at(sum, 14)
        val stopsBlock = at(legNode, 5)
        val stopsList = arr(stopsBlock)?.takeIf { it.isNotEmpty() }
        val lineInfo = extractLine(badges, stopsBlock, legNode)

        if (stopsList == null) {
            if (lineInfo != null && durationSec <= 0.0 && distanceMeters <= 0.0) return null
            val (walkSteps, stepCoords) = parseWalkSteps(at(legNode, 1))
            val estDist = if (distanceMeters > 0.0) distanceMeters
            else if (stepCoords.size >= 2) Geo.length(stepCoords)
            else (durationSec * 1.3).coerceAtLeast(10.0)
            val estDur = if (durationSec > 0.0) durationSec else (estDist / 1.3).coerceAtLeast(30.0)
            return TransitLeg(
                isWalk = true,
                mode = "WALK",
                durationSeconds = estDur,
                distanceMeters = estDist,
                path = stepCoords,
                walkSteps = walkSteps,
            )
        }

        val fallbackBoardCoord = extractCoord(at(sum, 7, 2))
        val board = parseCall(at(stopsBlock, 0), fallbackBoardCoord)
        val alight = parseCall(at(stopsBlock, 1), null)
        val intermediates = arr(at(stopsBlock, 7)).orEmpty().mapNotNull { parseCall(it, null) }
        val allCalls = buildList {
            board?.let(::add)
            addAll(intermediates)
            alight?.let(::add)
        }
        val path = allCalls.mapNotNull { validCoord(it.at) }
        val headsign = tagged(badges, 7)
            ?: gstr(at(badges, 2, 1, 0)).takeIf { glong(at(badges, 2, 0)) != 15L }
            ?: gstr(at(stopsBlock, 12, 0, 0, 3))
        val stopCount = gint(at(stopsBlock, 2)) ?: (allCalls.size - 1).coerceAtLeast(1)
        val agency = gstr(at(sum, 6, 4, 0, 0)) ?: fallbackAgency
        val agencyUrl = gstr(at(sum, 6, 4, 0, 7, 0))
        val notices = arr(at(sum, 9)).orEmpty().mapNotNull { alert ->
            val title = gstr(at(alert, 2))?.takeIf { it.length in 3..160 } ?: return@mapNotNull null
            TransitNotice(title, "", null)
        }

        val departMs = board?.departure ?: board?.arrival ?: glong(at(sum, 5, 0, 0))?.times(1000L)
        val arriveMs = alight?.arrival ?: alight?.departure ?: glong(at(sum, 5, 1, 0))?.times(1000L)
        val legDuration = when {
            durationSec > 0 -> durationSec
            departMs != null && arriveMs != null && arriveMs > departMs -> (arriveMs - departMs) / 1000.0
            else -> 600.0
        }
        val legDistance = when {
            distanceMeters > 0 -> distanceMeters
            path.size >= 2 -> Geo.length(path)
            else -> 0.0
        }
        val resolvedColor = lineInfo?.fill
            ?: parseHex(gstr(at(stopsBlock, 3)))
            ?: parseHex(gstr(at(stopsBlock, 12, 0, 0, 2)))

        return TransitLeg(
            isWalk = false,
            mode = lineInfo?.mode ?: "BUS",
            line = lineInfo?.name ?: gstr(at(stopsBlock, 12, 0, 0, 0)).orEmpty(),
            color = resolvedColor,
            textColor = lineInfo?.ink,
            headsign = headsign,
            fromName = board?.name.orEmpty(),
            toName = alight?.name.orEmpty(),
            depart = departMs,
            arrive = arriveMs,
            durationSeconds = legDuration,
            distanceMeters = legDistance,
            stops = stopCount,
            delayMinutes = board?.departureDelay,
            path = path,
            calls = allCalls,
            notices = notices,
            operator = agency?.let { TransitOperator(it, null, null, agencyUrl) },
            scheduledDeparture = board?.scheduledDeparture,
            scheduledArrival = alight?.scheduledArrival,
        )
    }

    private fun parseWalkSteps(stepsNode: Any?): Pair<List<Maneuver>, List<LatLng>> {
        val list = arr(stepsNode) ?: return emptyList<Maneuver>() to emptyList()
        val maneuvers = ArrayList<Maneuver>()
        val coords = ArrayList<LatLng>()
        var along = 0.0
        for (step in list) {
            val s0 = at(step, 0) ?: continue
            val dist = gdouble(at(s0, 2, 0)) ?: 0.0
            val loc = extractCoord(at(s0, 7, 2))
            if (loc != null) coords += loc
            val textParts = arr(at(s0, 14)).orEmpty().mapNotNull { seg ->
                arr(at(seg, 1)).orEmpty().mapNotNull(::gstr).joinToString(" ").trim().takeIf { it.isNotEmpty() }
            }
            val instruction = textParts.joinToString(" · ").trim()
            if (instruction.isNotEmpty() && loc != null) {
                val css = gstr(at(step, 2, 1)).orEmpty().lowercase()
                val mType = when {
                    "slight-left" in css -> ManeuverType.SLIGHT_LEFT
                    "slight-right" in css -> ManeuverType.SLIGHT_RIGHT
                    "sharp-left" in css -> ManeuverType.SHARP_LEFT
                    "sharp-right" in css -> ManeuverType.SHARP_RIGHT
                    "left" in css -> ManeuverType.TURN_LEFT
                    "right" in css -> ManeuverType.TURN_RIGHT
                    "uturn" in css -> ManeuverType.UTURN
                    "roundabout" in css -> ManeuverType.ROUNDABOUT
                    else -> ManeuverType.STRAIGHT
                }
                maneuvers += Maneuver(type = mType, instruction = instruction, location = loc, alongMeters = along, distanceMeters = dist)
            }
            along += dist
        }
        return maneuvers to coords
    }

    private fun extractCoord(node: Any?): LatLng? {
        val lat = gdouble(at(node, 2)) ?: return null
        val lng = gdouble(at(node, 3)) ?: return null
        return validCoord(LatLng(lat, lng))
    }

    private fun normalizeAndConnectLegs(rawLegs: List<TransitLeg>, origin: LatLng, destination: LatLng): List<TransitLeg> {
        if (rawLegs.isEmpty()) return emptyList()
        // 1. Merge consecutive walk legs so we never draw duplicate straight segments.
        val merged = ArrayList<TransitLeg>(rawLegs.size)
        for (leg in rawLegs) {
            val prev = merged.lastOrNull()
            if (leg.isWalk && prev != null && prev.isWalk) {
                merged[merged.lastIndex] = prev.copy(
                    durationSeconds = prev.durationSeconds + leg.durationSeconds,
                    distanceMeters = prev.distanceMeters + leg.distanceMeters,
                    path = prev.path + leg.path,
                    walkSteps = prev.walkSteps + leg.walkSteps,
                )
            } else {
                merged += leg
            }
        }
        // 2. Synthesize missing leading, trailing, or transfer walk connectors when stops are >35m apart.
        val withConnectors = ArrayList<TransitLeg>(merged.size + 3)
        val firstRideCoord = merged.firstOrNull { !it.isWalk }?.let { validCoord(it.calls.firstOrNull()?.at) }
        if (merged.first().isWalk.not() && firstRideCoord != null && origin.distanceTo(firstRideCoord) > 35.0) {
            val dist = origin.distanceTo(firstRideCoord)
            withConnectors += TransitLeg(isWalk = true, mode = "WALK", durationSeconds = (dist / 1.3).coerceAtLeast(30.0), distanceMeters = dist)
        }
        for (i in merged.indices) {
            val leg = merged[i]
            val prev = withConnectors.lastOrNull()
            if (prev != null && !prev.isWalk && !leg.isWalk) {
                val pEnd = validCoord(prev.calls.lastOrNull()?.at)
                val nStart = validCoord(leg.calls.firstOrNull()?.at)
                if (pEnd != null && nStart != null && pEnd.distanceTo(nStart) > 35.0) {
                    val dist = pEnd.distanceTo(nStart)
                    withConnectors += TransitLeg(isWalk = true, mode = "WALK", durationSeconds = (dist / 1.3).coerceAtLeast(30.0), distanceMeters = dist)
                }
            }
            withConnectors += leg
        }
        val lastRideCoord = merged.lastOrNull { !it.isWalk }?.let { validCoord(it.calls.lastOrNull()?.at) }
        if (withConnectors.last().isWalk.not() && lastRideCoord != null && lastRideCoord.distanceTo(destination) > 35.0) {
            val dist = lastRideCoord.distanceTo(destination)
            withConnectors += TransitLeg(isWalk = true, mode = "WALK", durationSeconds = (dist / 1.3).coerceAtLeast(30.0), distanceMeters = dist)
        }

        // 3. Anchor every walk leg's start/end coordinates, names, and clamped non-inflated timestamps.
        return withConnectors.mapIndexed { i, leg ->
            if (!leg.isWalk) leg else {
                val from = (i - 1 downTo 0).firstNotNullOfOrNull { validCoord(withConnectors[it].calls.lastOrNull()?.at) } ?: origin
                val to = (i + 1..withConnectors.lastIndex).firstNotNullOfOrNull { validCoord(withConnectors[it].calls.firstOrNull()?.at) } ?: destination
                val fromName = (i - 1 downTo 0).firstNotNullOfOrNull { withConnectors[it].toName.takeIf(String::isNotBlank) }.orEmpty()
                val toName = (i + 1..withConnectors.lastIndex).firstNotNullOfOrNull { withConnectors[it].fromName.takeIf(String::isNotBlank) }
                    ?: "END"
                val prevArrive = (i - 1 downTo 0).firstNotNullOfOrNull { withConnectors[it].arrive }
                val nextDepart = (i + 1..withConnectors.lastIndex).firstNotNullOfOrNull { withConnectors[it].depart }
                val durMs = (leg.durationSeconds * 1000.0).toLong().coerceAtLeast(1_000L)
                val depart = prevArrive ?: nextDepart?.minus(durMs)
                val arrive = depart?.plus(durMs)?.let { if (nextDepart != null) minOf(it, nextDepart) else it } ?: nextDepart
                val fullPath = buildList {
                    add(from)
                    leg.path.forEach { pt -> if (validCoord(pt) != null && last().distanceTo(pt) > 5.0) add(pt) }
                    if (last().distanceTo(to) > 5.0) add(to)
                }.let { if (it.size >= 2) it else listOf(from, to) }
                leg.copy(
                    fromName = fromName,
                    toName = toName,
                    depart = depart,
                    arrive = arrive,
                    distanceMeters = if (leg.distanceMeters > 0) leg.distanceMeters else Geo.length(fullPath),
                    path = fullPath,
                )
            }
        }
    }

    private fun parseCall(node: Any?, fallbackCoord: LatLng?): TransitCall? {
        if (node == null) return null
        val name = gstr(at(node, 0))?.takeIf { it.isNotBlank() } ?: return null
        val lat = gdouble(at(node, 4, 2))
        val lng = gdouble(at(node, 4, 3))
        val coord = (if (lat != null && lng != null) validCoord(LatLng(lat, lng)) else null)
            ?: fallbackCoord
            ?: LatLng(0.0, 0.0)
        val rtArr = glong(at(node, 2, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val rtDep = glong(at(node, 3, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val schArr = glong(at(node, 7, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val schDep = glong(at(node, 8, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val depDelay = if (rtDep != null && schDep != null) ((rtDep - schDep) / 60_000.0).roundToInt() else null
        val arrDelay = if (rtArr != null && schArr != null) ((rtArr - schArr) / 60_000.0).roundToInt() else null
        val platform = gstr(at(node, 5))?.takeIf { it.isNotBlank() }
        return TransitCall(
            stopId = gstr(at(node, 1))?.takeIf { it.isNotBlank() },
            name = name,
            at = coord,
            arrival = rtArr ?: schArr,
            departure = rtDep ?: schDep,
            platform = platform,
            departureDelay = depDelay,
            arrivalDelay = arrDelay,
            scheduledArrival = schArr,
            scheduledDeparture = schDep,
        )
    }

    private fun tagged(badges: Any?, tag: Long): String? =
        arr(badges)?.firstOrNull { glong(at(it, 0)) == tag }?.let { gstr(at(it, 1, 0)) }

    private data class LineInfo(val name: String, val mode: String, val fill: Long?, val ink: Long?)

    private fun extractLine(badges: Any?, stopsBlock: Any?, legNode: Any?): LineInfo? {
        var found: LineInfo? = null
        val mode = guessMode(badges, stopsBlock, legNode)
        fun walk(n: Any?, depth: Int) {
            if (found != null || depth > 8 || n !is List<*>) return
            if (n.size >= 3) {
                val label = gstr(n.getOrNull(0))?.trim()
                val num = glong(n.getOrNull(1))
                val fill = parseHex(gstr(n.getOrNull(2)))
                val ink = parseHex(gstr(n.getOrNull(3)))
                if (!label.isNullOrEmpty() && label.length <= 40 && num != null && fill != null) {
                    found = LineInfo(label, mode, fill, ink)
                    return
                }
            }
            for (child in n) walk(child, depth + 1)
        }
        walk(badges, 0)
        if (found != null) return found

        val rawName = tagged(badges, 5)
            ?: gstr(at(stopsBlock, 12, 0, 0, 0))
            ?: extractBulletName(badges)
            ?: return null
        return LineInfo(rawName, mode, null, null)
    }

    private fun extractBulletName(badges: Any?): String? {
        var result: String? = null
        fun walk(n: Any?, depth: Int) {
            if (result != null || depth > 8) return
            when (n) {
                is List<*> -> for (c in n) walk(c, depth + 1)
                is String -> {
                    val m = Regex("""/(?:png|svg)/[^/]+/([A-Za-z0-9_-]{1,12})\.(?:png|svg)""").find(n)
                    if (m != null) result = m.groupValues[1]
                }
            }
        }
        walk(badges, 0)
        return result
    }

    private fun guessMode(badges: Any?, stopsBlock: Any?, legNode: Any?): String {
        val urls = ArrayList<String>()
        fun walk(n: Any?, depth: Int) {
            if (depth > 8) return
            when (n) {
                is List<*> -> for (c in n) walk(c, depth + 1)
                is String -> if (n.contains("gstatic.com") || n.contains(".png") || n.contains(".svg")) urls += n.lowercase()
            }
        }
        // Only inspect mode/badge slots, not intermediate stop icons.
        walk(badges, 0)
        walk(at(stopsBlock, 22), 0)
        walk(at(legNode, 6), 0)
        // Check specific modes (metro/subway, tram, ferry, funicular) BEFORE generic "rail".
        return when {
            urls.any { "funicular" in it } -> "FUNICULAR"
            urls.any { "cable" in it || "gondola" in it || "aerial" in it } -> "CABLE_CAR"
            urls.any { "ferry" in it || "boat" in it || "ship" in it } -> "FERRY"
            urls.any { "subway" in it || "metro" in it || "underground" in it || "u-bahn" in it } -> "SUBWAY"
            urls.any { "tram" in it || "light_rail" in it || "lightrail" in it || "streetcar" in it } -> "TRAM"
            urls.any { "trolley" in it } -> "TROLLEYBUS"
            urls.any { "shinkansen" in it || "jp2ltr" in it || "jp-jr" in it || "rail" in it || "train" in it || "s-bahn" in it } -> "RAIL"
            else -> "BUS"
        }
    }

    private fun parseHex(s: String?): Long? {
        if (s == null || !s.startsWith("#")) return null
        val hex = s.removePrefix("#")
        return if (hex.length == 6) hex.toLongOrNull(16) else null
    }
}
