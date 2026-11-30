package app.kite.core

import kotlin.math.roundToInt

/**
 * Parses Google Maps public-transit (`!3e3`) directions payloads from `APP_INITIALIZATION_STATE`
 * into Kite's [TransitTrip] / [TransitLeg] model so transit works globally (Malta, Istanbul, etc.)
 * wherever Transitous does not have coverage.
 */
object GoogleTransitParser {

    private fun glong(v: Any?): Long? = (v as? Number)?.toLong()
    private fun gdouble(v: Any?): Double? = (v as? Number)?.toDouble()

    fun buildTransitUrl(
        origin: LatLng,
        destination: LatLng,
        timeMillis: Long? = null,
        arriveBy: Boolean = false,
        lang: String = "en",
    ): String {
        val data = if (timeMillis == null) {
            "!4m2!4m1!3e3"
        } else {
            val ref = if (arriveBy) 1 else 0
            val offsetSec = java.util.TimeZone.getDefault().getOffset(timeMillis) / 1000L
            val localSec = (timeMillis / 1000L) + offsetSec
            val entries = listOf("6e$ref", "7e2", "8j$localSec")
            "!4m${entries.size + 3}!4m${entries.size + 2}!2m${entries.size}!" + entries.joinToString("!") + "!3e3"
        }
        return "https://www.google.com/maps/dir/${origin.lat.plain()},${origin.lng.plain()}/" +
            "${destination.lat.plain()},${destination.lng.plain()}/data=$data?hl=$lang&gl=us"
    }

    fun parse(body: String, origin: LatLng, destination: LatLng): List<TransitTrip> {
        val root = GoogleJSON.parse(body) ?: return emptyList()
        val trips = arr(at(root, 0, 1)) ?: return emptyList()
        return trips.mapNotNull { runCatching { parseTrip(it, origin, destination) }.getOrNull() }
            .filter { it.legs.isNotEmpty() && it.rides.isNotEmpty() && it.durationSeconds > 0 }
    }

    private fun parseTrip(tripNode: Any?, origin: LatLng, destination: LatLng): TransitTrip? {
        val summary = at(tripNode, 0) ?: tripNode
        val departSec = glong(at(summary, 5, 0, 0))
        val arriveSec = glong(at(summary, 5, 1, 0))
        val durationSec = gdouble(at(summary, 3, 0))
            ?: if (departSec != null && arriveSec != null && arriveSec > departSec) (arriveSec - departSec).toDouble() else null
            ?: return null
        val agencyName = gstr(at(summary, 6, 4, 0, 0))
        val legNodes = arr(at(tripNode, 1, 0, 1)).orEmpty()
        val rawLegs = legNodes.mapNotNull { parseLeg(it, agencyName) }
        val legs = assignWalkGeometry(rawLegs, origin, destination)
        val rides = legs.count { !it.isWalk }
        if (legs.isEmpty()) return null
        return TransitTrip(
            depart = departSec?.times(1000L) ?: legs.firstNotNullOfOrNull { it.depart },
            arrive = arriveSec?.times(1000L) ?: legs.lastOrNull()?.arrive,
            durationSeconds = durationSec,
            transfers = (rides - 1).coerceAtLeast(0),
            legs = legs,
        )
    }

    private fun parseLeg(legNode: Any?, fallbackAgency: String?): TransitLeg? {
        val sum = at(legNode, 0) ?: legNode
        val durationSec = gdouble(at(sum, 3, 0)) ?: 0.0
        val distanceMeters = gdouble(at(sum, 2, 0)) ?: 0.0
        val badges = at(sum, 14)
        val stopsBlock = at(legNode, 5)
        val lineInfo = extractLine(badges, legNode)
        val isRide = stopsBlock != null || (lineInfo != null && lineInfo.mode != "WALK")

        if (!isRide) {
            if (durationSec <= 0.0 && distanceMeters <= 0.0) return null
            return TransitLeg(
                isWalk = true,
                mode = "WALK",
                fromName = "",
                toName = "",
                durationSeconds = if (durationSec > 0) durationSec else (distanceMeters / 1.3),
                distanceMeters = distanceMeters,
            )
        }

        val board = parseCall(at(stopsBlock, 0))
        val alight = parseCall(at(stopsBlock, 1))
        val intermediates = arr(at(stopsBlock, 7)).orEmpty().mapNotNull(::parseCall)
        val allCalls = buildList {
            board?.let(::add)
            addAll(intermediates)
            alight?.let(::add)
        }
        val path = allCalls.map { it.at }.filter { it.isWebMercatorCoordinate() && (it.lat != 0.0 || it.lng != 0.0) }
        val headsign = tagged(badges, 7)
            ?: gstr(at(badges, 2, 1, 0)).takeIf { glong(at(badges, 2, 0)) != 15L }
        val stopCount = gint(at(stopsBlock, 2)) ?: (allCalls.size - 1).coerceAtLeast(1)
        val agency = gstr(at(sum, 6, 4, 0, 0)) ?: fallbackAgency
        val notices = arr(at(sum, 9)).orEmpty().mapNotNull { alert ->
            val title = gstr(at(alert, 2))?.takeIf { it.length in 3..160 } ?: return@mapNotNull null
            TransitNotice(title, "", null)
        }

        val departMs = board?.departure ?: board?.arrival
        val arriveMs = alight?.arrival ?: alight?.departure
        val legDuration = when {
            durationSec > 0 -> durationSec
            departMs != null && arriveMs != null && arriveMs > departMs -> (arriveMs - departMs) / 1000.0
            else -> 600.0
        }

        return TransitLeg(
            isWalk = false,
            mode = lineInfo?.mode ?: "BUS",
            line = lineInfo?.name ?: "",
            color = lineInfo?.fill,
            textColor = lineInfo?.ink,
            headsign = headsign,
            fromName = board?.name.orEmpty(),
            toName = alight?.name.orEmpty(),
            depart = departMs,
            arrive = arriveMs,
            durationSeconds = legDuration,
            distanceMeters = distanceMeters,
            stops = stopCount,
            delayMinutes = board?.departureDelay,
            path = path,
            calls = allCalls,
            notices = notices,
            operator = agency?.let { TransitOperator(it, null, null, null) },
            scheduledDeparture = board?.scheduledDeparture,
            scheduledArrival = alight?.scheduledArrival,
        )
    }

    private fun assignWalkGeometry(legs: List<TransitLeg>, origin: LatLng, destination: LatLng): List<TransitLeg> {
        fun validCoord(c: LatLng?) = c?.takeIf { it.isWebMercatorCoordinate() && (it.lat != 0.0 || it.lng != 0.0) }
        return legs.mapIndexed { i, leg ->
            if (!leg.isWalk) leg else {
                val from = (i - 1 downTo 0).firstNotNullOfOrNull { validCoord(legs[it].calls.lastOrNull()?.at) } ?: origin
                val to = (i + 1..legs.lastIndex).firstNotNullOfOrNull { validCoord(legs[it].calls.firstOrNull()?.at) } ?: destination
                val fromName = (i - 1 downTo 0).firstNotNullOfOrNull { legs[it].toName.takeIf(String::isNotBlank) }.orEmpty()
                val toName = (i + 1..legs.lastIndex).firstNotNullOfOrNull { legs[it].fromName.takeIf(String::isNotBlank) }.orEmpty()
                val prevArrive = (i - 1 downTo 0).firstNotNullOfOrNull { legs[it].arrive }
                val nextDepart = (i + 1..legs.lastIndex).firstNotNullOfOrNull { legs[it].depart }
                val depart = prevArrive ?: nextDepart?.minus((leg.durationSeconds * 1000).toLong())
                val arrive = nextDepart ?: depart?.plus((leg.durationSeconds * 1000).toLong())
                leg.copy(
                    fromName = fromName,
                    toName = toName,
                    depart = depart,
                    arrive = arrive,
                    distanceMeters = if (leg.distanceMeters > 0) leg.distanceMeters else from.distanceTo(to),
                    path = listOf(from, to),
                )
            }
        }
    }

    private fun parseCall(node: Any?): TransitCall? {
        if (node == null) return null
        val name = gstr(at(node, 0))?.takeIf { it.isNotBlank() } ?: return null
        val lat = gdouble(at(node, 4, 2))
        val lng = gdouble(at(node, 4, 3))
        val coord = if (lat != null && lng != null) LatLng(lat, lng) else LatLng(0.0, 0.0)
        val rtArr = glong(at(node, 2, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val rtDep = glong(at(node, 3, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val schArr = glong(at(node, 7, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val schDep = glong(at(node, 8, 0))?.takeIf { it > 1_000_000_000L }?.times(1000L)
        val depDelay = if (rtDep != null && schDep != null) ((rtDep - schDep) / 60_000.0).roundToInt() else null
        val arrDelay = if (rtArr != null && schArr != null) ((rtArr - schArr) / 60_000.0).roundToInt() else null
        return TransitCall(
            stopId = gstr(at(node, 1))?.takeIf { it.isNotBlank() },
            name = name,
            at = coord,
            arrival = rtArr ?: schArr,
            departure = rtDep ?: schDep,
            departureDelay = depDelay,
            arrivalDelay = arrDelay,
            scheduledArrival = schArr,
            scheduledDeparture = schDep,
        )
    }

    private data class LineInfo(val name: String, val mode: String, val fill: Long?, val ink: Long?)

    private fun extractLine(badges: Any?, legNode: Any?): LineInfo? {
        val mode = guessMode(legNode ?: badges)
        var found: LineInfo? = null
        fun walk(n: Any?, inLineFacet: Boolean = false) {
            if (found != null || n !is List<*>) return
            val name = n.getOrNull(0) as? String
            val fill = n.getOrNull(2) as? String
            val bare = inLineFacet && fill == null && name != null && n.getOrNull(1) is Number
            if (name != null && name.length in 1..60 && (fill?.startsWith("#") == true || bare)) {
                found = LineInfo(
                    name = name.trim(),
                    mode = mode,
                    fill = parseHex(fill),
                    ink = parseHex(n.getOrNull(3) as? String),
                )
                return
            }
            val isFacet = (n.getOrNull(0) as? Number)?.toInt() == 5
            n.forEachIndexed { i, child -> walk(child, isFacet && i == 1) }
        }
        walk(badges)
        if (found == null) {
            // Fallback for agency bullet icons (e.g. "us-ny-mta/2.png")
            var bullet: String? = null
            fun walkIcon(n: Any?) {
                if (bullet != null) return
                when (n) {
                    is List<*> -> n.forEach(::walkIcon)
                    is String -> if (n.endsWith(".png") && !n.startsWith("//") && "/" in n) {
                        val code = n.substringAfterLast('/').removeSuffix(".png").trim()
                        if (code.length in 1..12) bullet = code
                    }
                }
            }
            walkIcon(badges)
            if (bullet != null) found = LineInfo(bullet!!, mode, null, null)
        }
        return found
    }

    private fun guessMode(node: Any?): String {
        val icons = StringBuilder()
        val agency = StringBuilder()
        fun walk(n: Any?) {
            when (n) {
                is List<*> -> n.forEach(::walk)
                is String -> if (n.endsWith(".png") || n.endsWith(".svg")) {
                    icons.append(n.substringAfterLast('/').lowercase()).append(' ')
                    if (n.endsWith(".png") && !n.startsWith("//") && "/" in n) agency.append(n.lowercase()).append(' ')
                }
            }
        }
        walk(node)
        val s = icons.toString()
        val a = agency.toString()
        return when {
            "bus" in s -> "BUS"
            "subway" in s || "metro" in s -> "SUBWAY"
            "tram" in s -> "TRAM"
            "rail" in s || "train" in s -> "RAIL"
            "ferry" in s -> "FERRY"
            a.contains("metro") || a.contains("subway") -> "SUBWAY"
            "walk" in s && a.isBlank() -> "WALK"
            else -> "BUS"
        }
    }

    private fun tagged(badges: Any?, tag: Int): String? =
        arr(badges)?.firstOrNull { gint(at(it, 0)) == tag }?.let { gstr(at(it, 1, 0)) }?.takeIf { it.length in 1..80 }

    private fun parseHex(value: String?): Long? {
        val clean = value?.trim()?.removePrefix("#") ?: return null
        return if (clean.length == 6) clean.toLongOrNull(16) else null
    }
}
