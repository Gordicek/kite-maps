package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * Full Valhalla turn-by-turn routing client (modeled on Vela Maps ValhallaRouter).
 * Supports car (`auto`), bike (`bicycle`), walk (`pedestrian`), toll/highway/ferry avoidance,
 * heading hint, alternates, polyline6 decoding, signpost/exit parsing, and Czech/English instructions.
 */
object ValhallaRouter {
    private val client = Http.client(18)

    suspend fun route(
        a: LatLng,
        b: LatLng,
        mode: TravelMode,
        via: List<LatLng> = emptyList(),
        heading: Double? = null,
        avoidHighways: Boolean = false,
        avoidTolls: Boolean = false,
        avoidFerries: Boolean = false,
        alternatives: Boolean = true,
        czech: Boolean = Locale.getDefault().language.equals("cs", ignoreCase = true),
    ): List<Route> = withContext(Dispatchers.IO) {
        val costing = when (mode) {
            TravelMode.DRIVE -> "auto"
            TravelMode.BIKE -> "bicycle"
            TravelMode.WALK -> "pedestrian"
        }
        val locations = mutableListOf<Map<String, Any>>()
        val startLoc = linkedMapOf<String, Any>("lat" to a.lat, "lon" to a.lng, "type" to "break")
        if (heading != null && heading.isFinite()) {
            startLoc["heading"] = ((heading % 360.0) + 360.0) % 360.0
            startLoc["heading_tolerance"] = 60
        }
        locations += startLoc
        for (stop in via) {
            locations += mapOf("lat" to stop.lat, "lon" to stop.lng, "type" to "break")
        }
        locations += mapOf("lat" to b.lat, "lon" to b.lng, "type" to "break")

        val costingOpts = linkedMapOf<String, Any>()
        when (mode) {
            TravelMode.DRIVE -> {
                if (avoidTolls) costingOpts["use_tolls"] = 0.0
                if (avoidHighways) costingOpts["use_highways"] = 0.0
                if (avoidFerries) costingOpts["use_ferry"] = 0.0
                costingOpts["use_tracks"] = 0.0
            }
            TravelMode.BIKE -> {
                costingOpts["bicycle_type"] = "Hybrid"
                costingOpts["use_roads"] = 0.1
                costingOpts["use_hills"] = 0.5
                if (avoidFerries) costingOpts["use_ferry"] = 0.0
            }
            TravelMode.WALK -> {
                if (avoidFerries) costingOpts["use_ferry"] = 0.0
            }
        }

        val body = linkedMapOf<String, Any>(
            "locations" to locations,
            "costing" to costing,
            "units" to "kilometers",
            "directions_options" to mapOf(
                "units" to "kilometers",
                "language" to if (czech) "cs-CZ" else "en-US",
            ),
        )
        if (costingOpts.isNotEmpty()) {
            body["costing_options"] = mapOf(costing to costingOpts)
        }
        if (alternatives && via.isEmpty()) {
            body["alternates"] = 3
        }

        val endpoint = Valhalla.routeEndpoint
        val response = try {
            Http.post(
                endpoint,
                Json.write(body).toByteArray(),
                "application/json",
                mapOf("User-Agent" to OSRM.userAgent),
                client,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@withContext emptyList()
        }
        if (response.code != 200) return@withContext emptyList()
        parseResponse(response.body, mode)
    }

    internal fun parseResponse(data: ByteArray, mode: TravelMode): List<Route> {
        val root = Json.obj(data) ?: return emptyList()
        val routes = mutableListOf<Route>()
        root["trip"].asMap()?.let { trip ->
            parseTrip(trip, mode)?.let { routes += it }
        }
        root["alternates"].asMaps()?.forEach { alt ->
            (alt["trip"].asMap() ?: alt).let { trip ->
                parseTrip(trip, mode)?.let { routes += it }
            }
        }
        return routes
    }

    private fun parseTrip(trip: Map<String, Any?>, mode: TravelMode): Route? {
        val legs = trip["legs"].asMaps() ?: return null
        if (legs.isEmpty()) return null

        val allPoints = mutableListOf<LatLng>()
        val allManeuvers = mutableListOf<Maneuver>()
        val majorRoads = LinkedHashMap<String, Double>()
        var totalMeters = 0.0
        var totalSeconds = 0.0

        for ((legIndex, leg) in legs.withIndex()) {
            val shape = leg["shape"] as? String ?: continue
            val pts = Geo.decodePolyline(shape, 1e6)
            if (pts.size < 2) continue
            val legCum = Geo.cumulative(pts)
            val legStartOffset = if (allPoints.isEmpty()) 0.0 else totalMeters
            allPoints += if (allPoints.isEmpty()) pts else pts.drop(1)

            val legSummary = leg["summary"].asMap()
            val legLengthMeters = (legSummary?.get("length").num()?.times(1000.0)) ?: legCum.last()
            val legTimeSec = legSummary?.get("time").num() ?: 0.0

            val rawManeuvers = leg["maneuvers"].asMaps().orEmpty()
            var previousRoad: String? = null
            for ((mIdx, m) in rawManeuvers.withIndex()) {
                val typeCode = m["type"].int() ?: 0
                val beginIdx = (m["begin_shape_index"].int() ?: 0).coerceIn(0, pts.lastIndex)
                val stepMeters = (m["length"].num() ?: 0.0) * 1000.0
                val along = legStartOffset + legCum[beginIdx]
                val location = pts[beginIdx]

                val streetNames = m["street_names"].asList()?.mapNotNull { it as? String }?.filter { it.isNotBlank() }.orEmpty()
                val beginNames = m["begin_street_names"].asList()?.mapNotNull { it as? String }?.filter { it.isNotBlank() }.orEmpty()
                val road = streetNames.firstOrNull() ?: beginNames.firstOrNull()
                if (road != null && stepMeters > 0) {
                    majorRoads[road] = (majorRoads[road] ?: 0.0) + stepMeters
                }

                // Parse Valhalla sign object (exits, highway refs, toward destinations)
                val sign = m["sign"].asMap()
                val exitNumbers = sign?.get("exit_number_elements").asMaps().orEmpty()
                    .mapNotNull { (it["text"] as? String)?.trim()?.takeIf(String::isNotBlank) }
                val exitBranches = sign?.get("exit_branch_elements").asMaps().orEmpty()
                    .mapNotNull { (it["text"] as? String)?.trim()?.takeIf(String::isNotBlank) }
                val exitToward = sign?.get("exit_toward_elements").asMaps().orEmpty()
                    .mapNotNull { (it["text"] as? String)?.trim()?.takeIf(String::isNotBlank) }
                val exitNames = sign?.get("exit_name_elements").asMaps().orEmpty()
                    .mapNotNull { (it["text"] as? String)?.trim()?.takeIf(String::isNotBlank) }

                val signRefs = (exitBranches + streetNames.filter { isRoadRef(it) }).distinct().take(3)
                val signDest = (exitToward + exitNames).distinct().take(3).joinToString(", ").ifEmpty { null }
                val exitCode = exitNumbers.firstOrNull()
                val signs = OSRM.Signs(
                    destinations = when {
                        signRefs.isNotEmpty() && signDest != null -> "${signRefs.joinToString(", ")}: $signDest"
                        signDest != null -> signDest
                        signRefs.isNotEmpty() -> signRefs.joinToString(", ")
                        else -> null
                    },
                    exits = exitCode,
                    from = previousRoad,
                )

                val mapped = mapManeuverType(typeCode)
                // Avoid duplicate depart/arrive between intermediate legs
                if (legIndex > 0 && mapped.type == ManeuverType.DEPART) {
                    previousRoad = road ?: previousRoad
                    continue
                }
                if (legIndex < legs.lastIndex && mapped.type == ManeuverType.ARRIVE) {
                    previousRoad = road ?: previousRoad
                    continue
                }
                // Roundabout exit step is marked as leavesRoundabout so Kite handles roundabout exit geometry properly
                val isRoundaboutExit = typeCode == 27
                val roundaboutExitCount = m["roundabout_exit_count"].int()?.takeIf { it in 1..24 && typeCode == 26 }

                // Prefer normalized OSRM.instruction so English & Czech UI/TTS stay uniform, falling back to Valhalla narrative if needed.
                val instruction = OSRM.instruction(
                    type = mapped.osrmType,
                    modifier = mapped.osrmModifier,
                    road = road,
                    exit = roundaboutExitCount,
                    mode = mode,
                    signs = signs,
                ).ifBlank { (m["instruction"] as? String)?.trim().orEmpty().ifBlank { "Continue" } }

                val silent = (mapped.type == ManeuverType.STRAIGHT && mIdx > 0 && mIdx < rawManeuvers.lastIndex && signDest == null)

                allManeuvers += Maneuver(
                    type = mapped.type,
                    instruction = instruction,
                    location = location,
                    alongMeters = along,
                    distanceMeters = stepMeters,
                    road = road,
                    exit = roundaboutExitCount,
                    silent = silent,
                    leavesRoundabout = isRoundaboutExit,
                    signDestination = signDest,
                    signRefs = signRefs,
                    exitCode = exitCode,
                )
                if (road != null) previousRoad = road
            }

            totalMeters += legLengthMeters
            totalSeconds += legTimeSec
        }

        if (allPoints.size < 2) return null
        val fullCum = Geo.cumulative(allPoints)
        val exactTotal = fullCum.last()
        if (allManeuvers.isEmpty()) {
            allManeuvers += Maneuver(ManeuverType.DEPART, "Head out", allPoints.first(), 0.0, exactTotal)
            allManeuvers += Maneuver(ManeuverType.ARRIVE, "You have arrived", allPoints.last(), exactTotal, 0.0)
        } else {
            // Recompute step distances consistently from alongMeters
            for (i in 0 until allManeuvers.lastIndex) {
                allManeuvers[i].distanceMeters = (allManeuvers[i + 1].alongMeters - allManeuvers[i].alongMeters).coerceAtLeast(0.0)
            }
            allManeuvers.last().distanceMeters = 0.0
        }

        val summary = majorRoads.entries
            .sortedByDescending { it.value }
            .take(2)
            .joinToString(", ") { it.key }
            .ifBlank { null }

        return Route(
            mode = mode,
            polyline = allPoints,
            distanceMeters = if (totalMeters > 0 && abs(totalMeters - exactTotal) < exactTotal * 0.15) totalMeters else exactTotal,
            typicalSeconds = totalSeconds.coerceAtLeast(1.0),
            trafficSeconds = null,
            summary = summary,
            maneuvers = allManeuvers,
            source = "valhalla",
        )
    }

    private fun isRoadRef(s: String): Boolean {
        val t = s.trim()
        return t.length in 2..8 && t.any { it.isDigit() } && t.first().isLetter() && !t.contains(' ')
    }

    private data class MappedManeuver(
        val type: ManeuverType,
        val osrmType: String,
        val osrmModifier: String?,
    )

    /** Maps Valhalla maneuver type codes (0..38) to Kite ManeuverType + OSRM phrasing tokens. */
    private fun mapManeuverType(code: Int): MappedManeuver = when (code) {
        1, 2, 3 -> MappedManeuver(ManeuverType.DEPART, "depart", null)
        4, 5, 6 -> MappedManeuver(ManeuverType.ARRIVE, "arrive", null)
        7, 8 -> MappedManeuver(ManeuverType.STRAIGHT, "continue", "straight")
        9 -> MappedManeuver(ManeuverType.SLIGHT_RIGHT, "turn", "slight right")
        10 -> MappedManeuver(ManeuverType.TURN_RIGHT, "turn", "right")
        11 -> MappedManeuver(ManeuverType.SHARP_RIGHT, "turn", "sharp right")
        12, 13 -> MappedManeuver(ManeuverType.UTURN, "turn", "uturn")
        14 -> MappedManeuver(ManeuverType.SHARP_LEFT, "turn", "sharp left")
        15 -> MappedManeuver(ManeuverType.TURN_LEFT, "turn", "left")
        16 -> MappedManeuver(ManeuverType.SLIGHT_LEFT, "turn", "slight left")
        17 -> MappedManeuver(ManeuverType.STRAIGHT, "continue", "straight")
        18 -> MappedManeuver(ManeuverType.RAMP_RIGHT, "on ramp", "right")
        19 -> MappedManeuver(ManeuverType.RAMP_LEFT, "on ramp", "left")
        20 -> MappedManeuver(ManeuverType.RAMP_RIGHT, "off ramp", "right")
        21 -> MappedManeuver(ManeuverType.RAMP_LEFT, "off ramp", "left")
        22 -> MappedManeuver(ManeuverType.STRAIGHT, "continue", "straight")
        23 -> MappedManeuver(ManeuverType.KEEP_RIGHT, "fork", "right")
        24 -> MappedManeuver(ManeuverType.KEEP_LEFT, "fork", "left")
        25 -> MappedManeuver(ManeuverType.MERGE, "merge", null)
        26 -> MappedManeuver(ManeuverType.ROUNDABOUT, "roundabout", null)
        27 -> MappedManeuver(ManeuverType.ROUNDABOUT, "exit roundabout", null)
        28, 29 -> MappedManeuver(ManeuverType.STRAIGHT, "continue", "straight") // ferry
        37 -> MappedManeuver(ManeuverType.MERGE, "merge", "right")
        38 -> MappedManeuver(ManeuverType.MERGE, "merge", "left")
        else -> MappedManeuver(ManeuverType.STRAIGHT, "continue", "straight")
    }
}
