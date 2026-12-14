package app.kite.core

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.*

/** A mapped camera from OpenStreetMap: a fixed speed camera, or a license plate reader (DeFlock). */
data class RoadCamera(
    val id: Long,
    val kind: Kind,
    val location: LatLng,
    /** Who runs a plate reader ("Flock Safety"), when mapped. */
    val operatorName: String? = null,
    /** The limit a speed camera checks, when mapped on it. */
    val maxspeedKmh: Double? = null,
    /** One of a pair or chain timing average speed (how Britain usually maps them). */
    val average: Boolean = false,
    /** The way traffic is going when this camera checks it, as compass bearings; null = both ways. */
    val directions: List<Double>? = null,
    /** Along a route: likely the other side's camera, shown without a chime or voice. */
    val quiet: Boolean = false,
) {
    enum class Kind { SPEED, PLATE }

    /** Whether the map says this camera checks traffic going [heading]: false only for one mapped clearly the other way. */
    fun checks(heading: Double): Boolean {
        val d = directions
        if (d.isNullOrEmpty()) return true
        return d.any { Geo.diff(it, heading) <= 100 }
    }

    companion object {
        /** OSM `direction` as compass bearings: "90", "NE", "45;225", "0-90" (its middle). Null for "both", "forward" and the like. */
        fun bearings(raw: String?): List<Double>? {
            raw ?: return null
            val points = listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
            val out = mutableListOf<Double>()
            for (part in raw.split(';', ',')) {
                val p = part.trim().uppercase()
                if (p.isEmpty()) continue
                val i = points.indexOf(p)
                if (i >= 0) { out.add(i * 22.5); continue }
                val n = p.toDoubleOrNull()
                if (n != null) { out.add(n % 360); continue }
                // A range, "315-45": its middle.
                val ends = p.split("-").mapNotNull { it.trim().toDoubleOrNull() }
                if (ends.size != 2) return null
                val span = (ends[1] - ends[0] + 360) % 360
                out.add((ends[0] + span / 2) % 360)
            }
            return if (out.isEmpty()) null else out.map { if (it < 0) it + 360 else it }
        }
    }
}

/** A stretch of road where average speed is checked between cameras (common in Britain). */
data class AverageSpeedZone(val startMeters: Double, val endMeters: Double, val kmh: Double?)

/**
 * Speed and plate cameras from Overpass, the way Vela gets them: keyless, failing over across the
 * public mirrors. Fixed installations only; coverage is OSM's.
 */
object Overpass {
    val endpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    private val client = Http.client(45)
    private val localClient = Http.client(8)
    private val localEndpoints = listOf("https://overpass.openstreetmap.fr/api/interpreter") + endpoints
    private const val UA = "Kite-Maps-Android (https://github.com/matteofx1/kite-maps)"

    /** A mapped road with a posted limit (OSM `maxspeed`), in km/h, and its shape. */
    data class LimitWay(val id: Long = 0, val kmh: Double?, val line: List<LatLng>,
                        val oneWay: Int = 0, val unrestricted: Boolean = false)

    data class SignalNode(val id: Long, val at: LatLng)

    enum class ControlKind(val warning: Boolean = false) {
        SIGNAL, STOP, GIVE_WAY, RAIL, CROSSING,
        WILDLIFE(true), ANIMALS(true), ROADWORKS(true), SLIPPERY(true), BUMP(true), CHILDREN(true), NARROW(true),
    }
    data class RoadControl(val kind: ControlKind, val along: Double, val at: LatLng? = null,
                           val sectionMeters: Double? = null)
    data class ControlWay(
        val line: List<LatLng>,
        val oneWay: Int,
        val turnLanes: String? = null,
        val turnLanesForward: String? = null,
        val turnLanesBackward: String? = null,
        val lanesCount: Int? = null,
        val lanesForward: Int? = null,
        val lanesBackward: Int? = null,
    )
    data class RoadsideNode(val kind: ControlKind, val at: LatLng, val direction: String? = null,
                            val roads: List<ControlWay> = emptyList(), val signOnly: Boolean = false,
                            val sectionMeters: Double? = null)

    private const val STOP_SIGN_TAG = "(^|[;,]) *(CZ:P0?6|SK:P0?6|DE:206|stop) *(\$|[;,])"
    private val stopSignTag = Regex(STOP_SIGN_TAG, RegexOption.IGNORE_CASE)
    private fun stopNodes(filter: String) =
        """node["highway"="stop"]$filter;node["traffic_sign"~"$STOP_SIGN_TAG",i]$filter;"""

    private const val GIVE_WAY_SIGN_TAG = "(^|[;,]) *(CZ:P0?4|SK:P0?4|DE:205|give_way) *(\$|[;,])"
    private val giveWaySignTag = Regex(GIVE_WAY_SIGN_TAG, RegexOption.IGNORE_CASE)
    private fun giveWayNodes(filter: String) =
        """node["highway"="give_way"]$filter;node["traffic_sign"~"$GIVE_WAY_SIGN_TAG",i]$filter;"""

    private const val WARNING_TAG = """(^|[;,]) *(CZ:A(6[abc]|7b|8|12b|13|14|15)|SK:A(6[abc]|7b|8|12b|13|14|15)|DE:(112|114|120|121|123|136|142(-10|-20)?))($|[;,]|\[)"""
    private val warningTag = Regex(WARNING_TAG, RegexOption.IGNORE_CASE)
    private const val HAZARD_TAG = """^(animal_crossing|wildlife|deer|livestock|animals|roadworks|construction|slippery_road|slippery|children|school_zone|narrow|road_narrows|bump|hump)$"""

    private val sectionPanel = Regex("""(?:^|[;,])\s*(?:CZ|SK):E4\[\s*(\d+(?:[.,]\d+)?)\s*(km|m)\s*\]""", RegexOption.IGNORE_CASE)

    private fun warningLength(signs: String): Double? {
        val panel = sectionPanel.find(signs) ?: return null
        val length = panel.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        return (length * if (panel.groupValues[2].equals("km", true)) 1000 else 1).takeIf { it > 0 }
    }

    private fun warningNodes(filter: String): String {
        val pattern = WARNING_TAG.replace("\\", "\\\\")
        val signs = listOf("traffic_sign", "traffic_sign:forward", "traffic_sign:backward").joinToString("") { key ->
            """node["$key"~"$pattern",i]$filter;"""
        }
        return signs +
            """node["hazard"~"$HAZARD_TAG",i]$filter;""" +
            """node["traffic_calming"~"^(bump|hump|table)$"]$filter;"""
    }

    private fun hazardKind(hazard: String?): ControlKind? = when (hazard?.lowercase(java.util.Locale.ROOT)?.trim()) {
        "animal_crossing", "wildlife", "deer" -> ControlKind.WILDLIFE
        "livestock", "animals" -> ControlKind.ANIMALS
        "roadworks", "construction" -> ControlKind.ROADWORKS
        "slippery_road", "slippery" -> ControlKind.SLIPPERY
        "children", "school_zone" -> ControlKind.CHILDREN
        "narrow", "road_narrows" -> ControlKind.NARROW
        "bump", "hump" -> ControlKind.BUMP
        else -> null
    }

    private fun warningKind(signs: String): ControlKind? {
        val code = warningTag.find(signs)?.groups?.get(2)?.value?.uppercase(java.util.Locale.ROOT) ?: return null
        return when {
            code.endsWith(":A14") || code.startsWith("DE:142") -> ControlKind.WILDLIFE
            code.endsWith(":A13") -> ControlKind.ANIMALS
            code.endsWith(":A15") || code == "DE:123" -> ControlKind.ROADWORKS
            code.endsWith(":A8") || code == "DE:114" -> ControlKind.SLIPPERY
            code.endsWith(":A7B") || code == "DE:112" -> ControlKind.BUMP
            code.endsWith(":A12B") || code == "DE:136" -> ControlKind.CHILDREN
            code.endsWith(":A6A") || code.endsWith(":A6B") || code.endsWith(":A6C") || code == "DE:120" || code == "DE:121" -> ControlKind.NARROW
            else -> null
        }
    }

    suspend fun controlsInBox(box: Box): List<RoadsideNode>? {
        val filter = "(${box.s.plain()},${box.w.plain()},${box.n.plain()},${box.e.plain()})"
        return controlsQuery(filter, filter)?.let(::parseRoadControls)
    }

    data class RouteControlsAndLanes(val controls: List<RoadControl>, val laneApproaches: List<LaneApproach>)

    suspend fun controlsOnRoute(line: List<LatLng>, walking: Boolean = false): List<RoadControl>? =
        controlsAndLanesOnRoute(line, walking)?.controls

    suspend fun controlsAndLanesOnRoute(line: List<LatLng>, walking: Boolean = false): RouteControlsAndLanes? {
        if (line.size < 2) return RouteControlsAndLanes(emptyList(), emptyList())
        val path = coords(thinTo(line, 150))
        val signals = "(around:42,$path)"
        val others = "(around:28,$path)"
        val raw = controlsQuery(signals, others, walking, withWays = true)
            ?: controlsQuery(signals, others, walking) ?: return null
        return withContext(Dispatchers.Default) {
            val parsed = parseRoadControls(raw)
            RouteControlsAndLanes(
                projectControls(parsed, line),
                if (walking) emptyList() else projectSignalLanes(parsed, line),
            )
        }
    }

    private suspend fun controlsQuery(signals: String, others: String, walking: Boolean = false, withWays: Boolean = false): ByteArray? {
        val tags = if (walking) """node["highway"="crossing"]$others;node["railway"="crossing"]$others;"""
        else """node["highway"="traffic_signals"]$signals;${stopNodes(others)}${giveWayNodes(others)}${warningNodes(others)}node["railway"="level_crossing"]$others;"""
        val roads = if (withWays) """way(bn.controls)["highway"];out body geom 180;""" else ""
        return withTimeoutOrNull(if (withWays) 7_000 else 5_000) {
            firstAnswer("""[out:json][timeout:8];($tags)->.controls;.controls out body 900;$roads""",
                stagger = 1.5, useLocalMirrors = !signals.startsWith("(around:")) { Json.obj(it)?.get("elements").asList() != null }
        }
    }

    fun projectControls(nodes: List<RoadsideNode>, line: List<LatLng>, fromRouter: Boolean = false): List<RoadControl> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val exact = if (line.size > 32 && nodes.size > 3) buildMap {
            line.forEachIndexed { index, at -> if (at !in this) put(at, cum[index]) }
        } else emptyMap()
        val projected = nodes.mapNotNull { node ->
            val hit = exact[node.at]?.let { Projection(it, 0.0) } ?: Geo.project(node.at, line, cum)
            val radius = when (node.kind) {
                ControlKind.SIGNAL, ControlKind.STOP, ControlKind.GIVE_WAY -> 4.0
                ControlKind.RAIL, ControlKind.CROSSING -> 5.0
                else -> 4.0
            }
            if (hit.offset > 15) return@mapNotNull null
            val relative = when (node.direction?.lowercase()?.trim()) {
                "forward" -> 1
                "backward" -> -1
                else -> 0
            }
            val directional = node.kind == ControlKind.SIGNAL || node.kind == ControlKind.STOP || node.kind == ControlKind.GIVE_WAY || node.kind.warning
            val approach = Geo.point(line, hit.along - 12, cum)
            val signal = Geo.point(line, hit.along, cum)
            val heading = if (approach.distanceTo(signal) >= 3) Geo.bearing(approach, signal)
                else Geo.bearing(signal, Geo.point(line, hit.along + 12, cum))
            val bearings = RoadCamera.bearings(node.direction)
            // A standalone sign is tagged by the direction its face points, toward approaching drivers.
            val signApproach = if (node.signOnly && node.roads.isEmpty()) (heading + 180) % 360 else heading
            if (bearings?.none { Geo.diff(it, signApproach) <= 65 } == true) return@mapNotNull null
            val verifiedWay = if (directional) node.roads.any {
                controlApproachMatches(it, node.at, relative, line, cum, hit)
            } else false
            val hasRoadContext = verifiedWay || (node.signOnly && node.kind.warning && node.roads.isEmpty() && hit.offset <= 12)
            if (directional && !fromRouter &&
                ((node.roads.isNotEmpty() || relative != 0) && !hasRoadContext || hit.offset > radius && !hasRoadContext))
                return@mapNotNull null
            if (node.signOnly && !hasRoadContext && hit.offset > 12) return@mapNotNull null
            if (!directional && hit.offset > radius && !fromRouter) return@mapNotNull null
            RoadControl(node.kind, hit.along, Geo.point(line, hit.along, cum), node.sectionMeters)
        }
        return projected.groupBy { it.kind }.values.flatMap { group ->
            buildList<RoadControl> {
                for (control in group.sortedBy { it.along }) {
                    if (lastOrNull()?.let { control.along - it.along < 35 } != true) add(control)
                }
            }
        }.sortedBy { it.along }
    }

    private fun controlApproachOrder(
        way: ControlWay, node: LatLng, relative: Int, line: List<LatLng>, routeDistances: DoubleArray, hit: Projection,
    ): Int? {
        val roadDistances = Geo.cumulative(way.line)
        val at = Geo.project(node, way.line, roadDistances).along
        return listOf(1, -1).firstOrNull { order ->
            if ((relative != 0 && relative != order) || (way.oneWay != 0 && way.oneWay != order)) return@firstOrNull false
            // Check the approach before the signal. Geometry after a turn belongs to a different road.
            val available = if (order > 0) at else roadDistances.last() - at
            val approach = minOf(18.0, available, hit.along)
            if (approach < 5) return@firstOrNull false
            val mid = approach * 0.45
            val roadStart = Geo.point(way.line, at - approach * order, roadDistances)
            val roadMiddle = Geo.point(way.line, at - mid * order, roadDistances)
            val routeStart = Geo.point(line, hit.along - approach, routeDistances)
            val routeMiddle = Geo.point(line, hit.along - mid, routeDistances)
            Geo.diff(Geo.bearing(roadStart, roadMiddle), Geo.bearing(routeStart, routeMiddle)) <= 55 &&
                roadStart.distanceTo(routeStart) <= 8 && roadMiddle.distanceTo(routeMiddle) <= 8
        }
    }

    private fun controlApproachMatches(
        way: ControlWay, node: LatLng, relative: Int, line: List<LatLng>, routeDistances: DoubleArray, hit: Projection,
    ): Boolean = controlApproachOrder(way, node, relative, line, routeDistances, hit) != null

    /** Extract fallback LaneApproach entries at traffic signals from OSM way turn:lanes / lanes tags. */
    fun projectSignalLanes(nodes: List<RoadsideNode>, line: List<LatLng>): List<LaneApproach> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val total = cum.last()
        val raw = mutableListOf<LaneApproach>()
        for (node in nodes) {
            if (node.kind != ControlKind.SIGNAL || node.roads.isEmpty()) continue
            val hit = Geo.project(node.at, line, cum)
            if (hit.offset > 15 || hit.along < 15 || hit.along > total - 10) continue
            val relative = when (node.direction?.lowercase()?.trim()) {
                "forward" -> 1
                "backward" -> -1
                else -> 0
            }
            var bestLanes: List<Lane>? = null
            for (way in node.roads) {
                val order = controlApproachOrder(way, node.at, relative, line, cum, hit) ?: continue
                val turnTag = when {
                    order > 0 -> way.turnLanesForward ?: way.turnLanes
                    way.oneWay == -1 -> way.turnLanesBackward ?: way.turnLanes
                    else -> way.turnLanesBackward
                }
                val inPt = Geo.point(line, (hit.along - 22).coerceAtLeast(0.0), cum)
                val sigPt = Geo.point(line, hit.along, cum)
                val outPt = Geo.point(line, (hit.along + 28).coerceAtMost(total), cum)
                val inBearing = Geo.bearing(inPt, sigPt)
                val outBearing = Geo.bearing(sigPt, outPt)
                val delta = ((outBearing - inBearing + 540.0) % 360.0) - 180.0
                val parsed = if (!turnTag.isNullOrBlank()) {
                    parseTurnLanes(turnTag, delta)
                } else {
                    val count = when {
                        order > 0 -> way.lanesForward ?: if (way.oneWay != 0) way.lanesCount else way.lanesCount?.let { if (it >= 4) it / 2 else null }
                        way.oneWay == -1 -> way.lanesBackward ?: way.lanesCount
                        else -> way.lanesBackward ?: way.lanesCount?.let { if (it >= 4) it / 2 else null }
                    }
                    if (count != null && count in 2..6 && abs(delta) <= 32) {
                        List(count) { Lane(listOf("straight"), valid = true) }
                    } else null
                }
                if (parsed != null && parsed.size >= 2) {
                    if (bestLanes == null || parsed.any { !it.valid }) bestLanes = parsed
                }
            }
            if (bestLanes != null) {
                raw += LaneApproach(hit.along, bestLanes)
            }
        }
        val out = mutableListOf<LaneApproach>()
        for (a in raw.sortedBy { it.alongMeters }) {
            if (out.lastOrNull()?.let { a.alongMeters - it.alongMeters < 35 } != true) out += a
        }
        return out
    }

    private fun parseTurnLanes(raw: String, turnDeltaDeg: Double): List<Lane>? {
        val parts = raw.split('|')
        if (parts.size < 2 || parts.size > 8) return null
        val indicationsPerLane = parts.map { slot ->
            val tokens = slot.split(';').map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.isNotEmpty() }
            val mapped = tokens.mapNotNull { t ->
                when (t) {
                    "through" -> "straight"
                    "left" -> "left"
                    "slight_left", "slight left" -> "slight left"
                    "sharp_left", "sharp left" -> "sharp left"
                    "right" -> "right"
                    "slight_right", "slight right" -> "slight right"
                    "sharp_right", "sharp right" -> "sharp right"
                    "reverse" -> "uturn"
                    "merge_to_left" -> "slight left"
                    "merge_to_right" -> "slight right"
                    else -> null
                }
            }.distinct()
            // An unmarked lane is not evidence that travelling straight is permitted.
            if (mapped.isEmpty()) return null
            mapped
        }
        val wanted: Set<String> = when {
            abs(turnDeltaDeg) <= 28.0 -> setOf("straight")
            turnDeltaDeg < -28.0 && turnDeltaDeg > -145.0 -> setOf("left", "slight left", "sharp left")
            turnDeltaDeg > 28.0 && turnDeltaDeg < 145.0 -> setOf("right", "slight right", "sharp right")
            else -> setOf("uturn")
        }
        var lanes = indicationsPerLane.map { inds -> Lane(inds, inds.any { it in wanted }) }
        if (lanes.none { it.valid } && abs(turnDeltaDeg) <= 28.0) {
            lanes = indicationsPerLane.map { inds ->
                Lane(inds, inds.any { it == "straight" || it == "slight left" || it == "slight right" })
            }
        }
        if (lanes.none { it.valid }) return null
        return lanes
    }

    /** Merge independent observations of the same approach, preserving the provider's anchor. */
    fun mergeRoadControls(vararg sources: List<RoadControl>): List<RoadControl> {
        val merged = mutableListOf<RoadControl>()
        val distances = ControlKind.entries.associateWith { java.util.TreeSet<Double>() }
        for (source in sources) {
            for (control in source) {
                val separation = if (control.kind == ControlKind.SIGNAL) 40 else 30
                val kind = distances.getValue(control.kind)
                if (kind.floor(control.along)?.let { control.along - it < separation } == true ||
                    kind.ceiling(control.along)?.let { it - control.along < separation } == true) continue
                kind.add(control.along)
                merged += control
            }
        }
        return merged.sortedBy { it.along }
    }

    data class AlongRoute(val cameras: List<RoadCamera>, val ways: List<LimitWay>, val zones: List<AverageSpeedZone>,
                          val signals: List<LatLng>, val controls: List<RoadControl>,
                          val laneApproaches: List<LaneApproach> = emptyList())

    /** Cameras in a box. Null when every mirror failed, so the caller can retry later. */
    suspend fun cameras(south: Double, west: Double, north: Double, east: Double, speed: Boolean, plate: Boolean): List<RoadCamera>? {
        val box = String.format(java.util.Locale.US, "(%.5f,%.5f,%.5f,%.5f)", south, west, north, east)
        return camerasFilter(box, speed, plate)
    }

    /**
     * Cameras, posted speed limits and traffic lights along a route in one query. [limits] false leaves
     * the roads' limits out: the question is then far lighter. Null when every mirror failed.
     */
    suspend fun alongRoute(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean = true): AlongRoute? =
        withContext(Dispatchers.Default) {
            val waze = async { if (speed) WazeCameras.along(line) else null }
            val mapped = alongRouteMapped(line, speed, plate, limits)
            val extra = waze.await() ?: emptyList()
            when {
                mapped != null -> mapped.copy(cameras = WazeCameras.merge(mapped.cameras, extra))
                extra.isNotEmpty() -> AlongRoute(extra, emptyList(), emptyList(), emptyList(), emptyList())
                else -> null
            }
        }

    private suspend fun alongRouteMapped(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean): AlongRoute? {
        if (line.size < 2) return AlongRoute(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val cams = LinkedHashMap<Long, RoadCamera>()
        val ways = mutableListOf<LimitWay>()
        val zones = mutableListOf<AverageSpeedZone>()
        val signals = mutableListOf<LatLng>()
        val roadside = mutableSetOf<RoadsideNode>()
        var answered = false
        val failedPieces = mutableListOf<List<LatLng>>()
        suspend fun processPiece(piece: List<LatLng>, retryFailed: Boolean) {
            val data = alongQuery(piece, speed, plate, limits)
            if (data == null) {
                if (retryFailed) failedPieces += piece
                return
            }
            answered = true
            val found = parse(data) ?: emptyList()
            val w = parseWays(data)
            val lights = parseSignalNodes(data)
            for (c in found) cams[c.id] = c
            ways += w
            zones += averageZones(data, line)
            signals += lights.map { it.at }
            roadside += parseRoadControls(data)
            RoadCache.shared.add(w, found, lights)
            // This stretch's answer is the whole truth about its cameras: one the map has dropped goes.
            RoadCache.shared.forgetCameras(piece, found.map { it.id }.toSet(), speed, plate)
        }
        for (piece in pieces(line, 40_000.0)) processPiece(piece, retryFailed = true)
        // Retry any highway chunk that timed out once before giving up on that stretch.
        for (piece in failedPieces) processPiece(piece, retryFailed = false)
        if (!answered) return null
        return withContext(Dispatchers.Default) {
            val onRoute = signalsOnRoute(signals, line)
            val nodesList = roadside.toList()
            val controls = projectControls(nodesList, line)
            val signalLanes = projectSignalLanes(nodesList, line)
            AlongRoute(cams.values.toList(), ways, CameraAlerts.merge(zones, emptyList()), onRoute, controls, signalLanes)
        }
    }

    /** [line] cut into runs of about [meters], each sharing its first point with the last run's end. */
    fun pieces(line: List<LatLng>, meters: Double): List<List<LatLng>> {
        val out = mutableListOf<List<LatLng>>()
        var cur = mutableListOf(line[0])
        var len = 0.0
        for (p in line.drop(1)) {
            len += cur.last().distanceTo(p)
            cur.add(p)
            if (len >= meters) {
                out.add(cur)
                cur = mutableListOf(p)
                len = 0.0
            }
        }
        if (cur.size >= 2) out.add(cur)
        return out
    }

    /** At most [maxPts] points spread evenly along [line], first and last kept. */
    fun thinTo(line: List<LatLng>, maxPts: Int): List<LatLng> =
        if (line.size <= maxPts) line
        else (0 until maxPts).map { line[min(line.size - 1, ((it.toDouble() * (line.size - 1) / (maxPts - 1))).roundToInt())] }

    private fun coords(pts: List<LatLng>) = pts.joinToString(",") { String.format(java.util.Locale.US, "%.5f,%.5f", it.lat, it.lng) }

    private suspend fun alongQuery(line: List<LatLng>, speed: Boolean, plate: Boolean, limits: Boolean): ByteArray? {
        val c = coords(thinTo(line, 400))
        val parts = mutableListOf<String>()
        if (speed) parts.add("node[\"highway\"=\"speed_camera\"](around:150,$c);")
        if (plate) parts.add("node[\"surveillance:type\"=\"ALPR\"](around:150,$c);")
        if (limits) parts.add("way[\"highway\"][\"maxspeed\"](around:28,$c);")
        if (speed) parts.add("relation[\"enforcement\"=\"average_speed\"](around:200,$c);")
        val controls = """(node["highway"="traffic_signals"](around:30,$c);${stopNodes("(around:22,$c)")}${giveWayNodes("(around:22,$c)")}${warningNodes("(around:22,$c)")}node["railway"="level_crossing"](around:22,$c);)->.controls;"""
        val q = "[out:json][timeout:40];$controls(" + parts.joinToString("") +
            ".controls;way(bn.controls)[highway];);out body geom 8000;"
        return firstAnswer(q) { parse(it) != null }
    }

    /**
     * Asks the mirrors one after another, but without waiting out a slow one: each next mirror is
     * asked [stagger] seconds after the last, and the first good answer wins.
     */
    suspend fun firstAnswer(
        q: String, stagger: Double = 8.0, useLocalMirrors: Boolean = false, get: Boolean = useLocalMirrors,
        valid: (ByteArray) -> Boolean,
    ): ByteArray? = coroutineScope {
        val mirrors = if (useLocalMirrors) localEndpoints else endpoints
        val results = Channel<ByteArray?>(mirrors.size)
        val jobs = mirrors.mapIndexed { i, ep ->
            launch {
                if (i > 0) delay((i * stagger * 1000).toLong())
                val r = fetch(ep, q, get = get)
                results.send(if (r != null && r.second == 200 && !timedOut(r.first) && valid(r.first)) r.first else null)
            }
        }
        var answer: ByteArray? = null
        repeat(mirrors.size) {
            val r = results.receive()
            if (r != null && answer == null) {
                answer = r
                jobs.forEach { it.cancel() }
                return@coroutineScope r
            }
        }
        answer
    }

    /** Average speed check zones along [line] from enforcement relations whose points lie on the route. */
    fun averageZones(data: ByteArray, line: List<LatLng>): List<AverageSpeedZone> {
        if (line.size < 2) return emptyList()
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        val cum = Geo.cumulative(line)
        val out = mutableListOf<AverageSpeedZone>()
        for (e in elements) {
            if (e["type"] != "relation") continue
            val tags = e.tags()
            if (tags["enforcement"] != "average_speed") continue
            val pts = mutableListOf<LatLng>()
            for (m in e["members"].asMaps() ?: emptyList()) {
                val lat = m["lat"].num()
                val lon = m["lon"].num()
                if (lat != null && lon != null) pts.add(LatLng(lat, lon))
                for (g in m["geometry"].asMaps() ?: emptyList()) {
                    val a = g["lat"].num()
                    val b = g["lon"].num()
                    if (a != null && b != null) pts.add(LatLng(a, b))
                }
            }
            val along = pts.map { Geo.project(it, line, cum) }.filter { it.offset < 60 }.map { it.along }
            val a = along.minOrNull() ?: continue
            val b = along.maxOrNull() ?: continue
            if (b - a <= 300) continue
            out.add(AverageSpeedZone(a, b, maxspeedKmh(tags["maxspeed"])))
        }
        return out.sortedBy { it.startMeters }
    }

    fun parseRoadControls(data: ByteArray): List<RoadsideNode> {
        val elements = Json.obj(data)?.get("elements").asMaps().orEmpty()
        val roads = mutableMapOf<Long, MutableList<ControlWay>>()
        for (element in elements) {
            if (element["type"] != "way" || element.tags()["highway"] == null) continue
            val geometry = element["geometry"].asMaps().orEmpty().mapNotNull { node ->
                val lat = node["lat"].num() ?: return@mapNotNull null
                val lon = node["lon"].num() ?: return@mapNotNull null
                LatLng(lat, lon)
            }
            if (geometry.size < 2) continue
            val tags = element.tags()
            val oneWay = when (tags["oneway"]) {
                "-1", "reverse" -> -1
                "yes", "1", "true" -> 1
                "no", "0", "false" -> 0
                else -> if (tags["junction"] == "roundabout" || tags["highway"] == "motorway") 1 else 0
            }
            val way = ControlWay(
                line = geometry,
                oneWay = oneWay,
                turnLanes = tags["turn:lanes"]?.takeIf { it.isNotBlank() },
                turnLanesForward = tags["turn:lanes:forward"]?.takeIf { it.isNotBlank() },
                turnLanesBackward = tags["turn:lanes:backward"]?.takeIf { it.isNotBlank() },
                lanesCount = tags["lanes"]?.trim()?.toIntOrNull(),
                lanesForward = tags["lanes:forward"]?.trim()?.toIntOrNull(),
                lanesBackward = tags["lanes:backward"]?.trim()?.toIntOrNull(),
            )
            for (id in element["nodes"].asList().orEmpty().mapNotNull { it.long() }) {
                roads.getOrPut(id) { mutableListOf() }.add(way)
            }
        }
        return buildList {
            for (element in elements) {
                val lat = element["lat"].num() ?: continue
                val lng = element["lon"].num() ?: continue
                val at = LatLng(lat, lng)
                val tags = element.tags()
                val ways = roads[element["id"].long()].orEmpty()
                val direction = tags["traffic_sign:direction"] ?: tags["direction"]
                val sign = tags["traffic_sign"].orEmpty()
                val isStop = tags["highway"] == "stop"
                val isGiveWay = tags["highway"] == "give_way"
                val hump = tags["traffic_calming"] in setOf("bump", "hump", "table")
                val kind = when {
                    tags["highway"] == "traffic_signals" -> ControlKind.SIGNAL
                    isStop || stopSignTag.containsMatchIn(sign) -> ControlKind.STOP
                    isGiveWay || giveWaySignTag.containsMatchIn(sign) -> ControlKind.GIVE_WAY
                    tags["railway"] == "level_crossing" -> ControlKind.RAIL
                    tags["highway"] == "crossing" || tags["railway"] == "crossing" -> ControlKind.CROSSING
                    hump -> ControlKind.BUMP
                    else -> warningKind(sign) ?: hazardKind(tags["hazard"])
                }
                if (kind != null) {
                    val controlDirection = when (kind) {
                        ControlKind.SIGNAL -> tags["traffic_signals:direction"]
                        ControlKind.STOP -> tags["stop:direction"]
                        ControlKind.GIVE_WAY -> tags["give_way:direction"]
                        else -> null
                    } ?: direction
                    add(RoadsideNode(kind, at, controlDirection, ways,
                        signOnly = kind.warning && !hump || (kind == ControlKind.STOP && !isStop) || (kind == ControlKind.GIVE_WAY && !isGiveWay),
                        sectionMeters = if (kind.warning) warningLength(sign) else null))
                }
                for (relative in listOf("forward", "backward")) {
                    val directionalSign = tags["traffic_sign:$relative"] ?: continue
                    val warning = warningKind(directionalSign) ?: continue
                    add(RoadsideNode(warning, at, relative, ways, signOnly = true, sectionMeters = warningLength(directionalSign)))
                }
            }
        }
    }

    fun parseSignalNodes(data: ByteArray): List<SignalNode> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e.tags()["highway"] != "traffic_signals") return@mapNotNull null
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            SignalNode(e["id"].long() ?: 0, LatLng(lat, lon))
        }
    }

    /**
     * The traffic lights for your own way through each junction, one per junction. A junction's
     * lights are mapped once per road into it (yours, the side roads', the oncoming side's), and all
     * of them lie near the route. Within 60 m along the route they're one junction, and the first one
     * you reach is the one at your stop line. It's drawn on the route itself, on your road, rather
     * than where it was mapped, which could be across the junction or up a side road.
     */
    fun signalsOnRoute(signals: List<LatLng>, line: List<LatLng>): List<LatLng> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val on = signals.map { Geo.project(it, line, cum) }.filter { it.offset < 20 }.map { it.along }.sorted()
        val out = mutableListOf<Double>()
        for (at in on) if (out.lastOrNull()?.let { at - it >= 60 } != false) out.add(at)
        return out.map { Geo.point(line, it, cum) }
    }

    fun parseWays(data: ByteArray): List<LimitWay> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        return elements.mapNotNull { e ->
            if (e["type"] != "way") return@mapNotNull null
            val geom = e["geometry"].asMaps() ?: return@mapNotNull null
            val tags = e.tags()
            val line = geom.mapNotNull { g ->
                val lat = g["lat"].num()
                val lon = g["lon"].num()
                if (lat != null && lon != null) LatLng(lat, lon) else null
            }
            if (line.size < 2) return@mapNotNull null
            val oneWay = when (tags["oneway"]) {
                "-1" -> -1
                "yes", "1", "true" -> 1
                null -> if (tags["highway"] == "motorway") 1 else 0
                else -> 0
            }
            LimitWay(e["id"].long() ?: 0, britishLimit(maxspeedKmh(tags["maxspeed"]), line[0]),
                line, oneWay, tags["maxspeed"] == "none")
        }
    }

    /**
     * In Great Britain limits are signed in mph, but some roads are mapped "maxspeed=30" with no unit
     * (which by the map's rules is km/h). No British limit is a round 10 to 70 km/h, so there those
     * are read as the mph the sign says.
     */
    fun britishLimit(kmh: Double?, p: LatLng): Double? {
        if (kmh == null || !inGreatBritain(p)) return kmh
        val n = Math.rint(kmh)
        return if (abs(kmh - n) < 0.01 && n.toInt() % 10 == 0 && n in 10.0..70.0) n * 1.609344 else kmh
    }

    /** England, Wales and Scotland, roughly (Ireland, north and south, left out). */
    fun inGreatBritain(p: LatLng): Boolean =
        p.lat in 49.8..61.0 && p.lng in -8.0..2.0 && !(p.lat < 55.4 && p.lng < -5.4)

    /** OSM `maxspeed` to km/h: "50", "30 mph", "50 km/h", Britain's "national"; null for "none", "DE:urban" and the like. */
    fun maxspeedKmh(raw: String?): Double? {
        val s = raw?.trim()?.lowercase() ?: return null
        if (s.isEmpty()) return null
        if (s == "walk") return 7.0
        when (s) {
            "national", "gb:nsl_single", "uk:nsl_single" -> return 60 * 1.609344
            "gb:nsl_dual", "uk:nsl_dual", "gb:motorway", "uk:motorway" -> return 70 * 1.609344
            "gb:nsl_restricted", "uk:nsl_restricted", "gb:urban" -> return 30 * 1.609344
            "cz:motorway", "sk:motorway", "at:motorway" -> return 130.0
            "pl:motorway" -> return 140.0
            "cz:trunk", "pl:trunk" -> return 110.0
            "cz:urban_motorway", "cz:urban_trunk" -> return 80.0
            "cz:rural", "sk:rural", "pl:rural" -> return 90.0
            "at:rural", "de:rural" -> return 100.0
            "cz:urban", "sk:urban", "at:urban", "de:urban", "pl:urban" -> return 50.0
            "cz:living_street", "sk:living_street", "at:living_street", "pl:living_street" -> return 20.0
        }
        val m = Regex("^\\d+(\\.\\d+)?").find(s) ?: return null
        val n = m.value.toDoubleOrNull() ?: return null
        val kmh = if (s.contains("mph")) n * 1.609344 else n
        return if (kmh in 1.0..200.0) kmh else null
    }

    /** Turn the roads into limit changes along [line]; a crossing street touching at one point is skipped. */
    fun speedLimits(ways: List<LimitWay>, line: List<LatLng>): List<SpeedLimit> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        data class Span(val from: Double, val to: Double, val kmh: Double?, val unrestricted: Boolean, val offset: Double)
        val spans = mutableListOf<Span>()
        for (w in ways) {
            val kmh = w.kmh
            if (kmh == null && !w.unrestricted) continue
            if (w.line.size < 2) continue
            var first = w.line.first()
            var a = Geo.project(first, line, cum)
            for (point in w.line.drop(1)) {
                val b = Geo.project(point, line, cum)
                val length = first.distanceTo(point)
                val matched = abs(b.along - a.along)
                val offset = maxOf(a.offset, b.offset)
                val rightDirection = w.oneWay == 0 || (b.along - a.along) * w.oneWay > 0
                if (rightDirection && offset <= 16 && matched >= 1.0 && matched in (length * 0.62)..(length * 1.4)) {
                    spans.add(Span(minOf(a.along, b.along), maxOf(a.along, b.along), kmh, w.unrestricted, offset))
                }
                first = point
                a = b
            }
        }
        if (spans.isEmpty()) return emptyList()
        val starts = spans.sortedBy { it.from }
        val active = java.util.PriorityQueue(compareBy<Span> { it.offset }.thenBy { it.to - it.from })
        var index = 0
        return buildList {
            for (at in (listOf(0.0) + spans.flatMap { listOf(it.from, it.to) }).distinct().sorted()) {
                while (index < starts.size && starts[index].from <= at) active.add(starts[index++])
                while (active.peek()?.let { it.to <= at } == true) active.remove()
                val span = active.peek()
                val limit = SpeedLimit(at, span?.kmh, span?.unrestricted == true)
                if (isEmpty() || last().kmh != limit.kmh || last().unrestricted != limit.unrestricted) add(limit)
            }
        }
    }

    fun query(filter: String, speed: Boolean, plate: Boolean): String {
        val parts = mutableListOf<String>()
        if (speed) parts.add("node[\"highway\"=\"speed_camera\"]$filter;")
        if (plate) parts.add("node[\"surveillance:type\"=\"ALPR\"]$filter;")
        return "[out:json][timeout:25];(" + parts.joinToString("") + ");out body 4000;"
    }

    private suspend fun camerasFilter(filter: String, speed: Boolean, plate: Boolean): List<RoadCamera>? {
        if (!speed && !plate) return emptyList()
        return firstAnswer(query(filter, speed, plate)) { parse(it) != null }?.let { parse(it) }
    }

    /** One request to one mirror. A POST, since a route's query is too long for a URL. Null on a network error. */
    suspend fun fetch(endpoint: String, query: String, get: Boolean = false): Pair<ByteArray, Int>? = try {
        val form = "data=" + urlEnc(query)
        val headers = mapOf("User-Agent" to UA)
        val r = if (get) Http.get("$endpoint?$form", headers, localClient)
            else Http.post(endpoint, form.toByteArray(), "application/x-www-form-urlencoded", headers, client)
        r.body to r.code
    } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /** Any query, failing over across the mirrors; null when none answered with data. */
    suspend fun query(q: String): ByteArray? = firstAnswer(q) { Json.parse(it) != null }

    /** Small viewport queries use a short GET, so nearby facilities needn't wait on slow POST mirrors. */
    suspend fun queryLocal(q: String): ByteArray? = withTimeoutOrNull(14_000) {
        firstAnswer(q, stagger = 2.0, useLocalMirrors = true) { Json.obj(it)?.get("elements").asList() != null }
    }

    /** A busy server can answer 200 with a "remark" that the query ran out of time, and no data. */
    fun timedOut(data: ByteArray): Boolean {
        val remark = Json.obj(data)?.get("remark") as? String ?: return false
        return remark.contains("runtime error") || remark.contains("timed out") || remark.contains("out of memory")
    }

    /**
     * A speed camera the map itself says isn't working: `active=no`, `disused=yes` and the like
     * (five on the M27 around Southampton were still warned about).
     */
    fun notWorking(tags: Map<String, String>): Boolean {
        fun no(k: String) = tags[k]?.lowercase() in setOf("no", "false")
        fun yes(k: String) = tags[k]?.lowercase() in setOf("yes", "true")
        if (no("active") || no("operational") || no("working") || no("enforcement")) return true
        if (yes("inactive") || yes("decommissioned") || yes("destroyed") || yes("razed")) return true
        if (tags["status"]?.trim()?.lowercase() in setOf("removed", "inactive", "disused", "decommissioned", "dummy")) return true
        if (yes("disused") || yes("abandoned") || yes("removed") || yes("demolished") || yes("dummy")) return true
        return tags["operational_status"]?.lowercase() in
            setOf("closed", "disused", "abandoned", "decommissioned", "removed", "inactive", "non-operational")
    }

    fun parse(data: ByteArray): List<RoadCamera>? {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return null
        return elements.mapNotNull { e ->
            val lat = e["lat"].num() ?: return@mapNotNull null
            val lon = e["lon"].num() ?: return@mapNotNull null
            val tags = e.tags()
            if (tags["highway"] != "speed_camera" && tags["surveillance:type"] != "ALPR") return@mapNotNull null
            val id = e["id"].long() ?: 0
            val plate = tags["surveillance:type"] == "ALPR"
            // The map marks a camera that's switched off or taken away without deleting it.
            if (!plate && notWorking(tags)) return@mapNotNull null
            val at = LatLng(lat, lon)
            RoadCamera(
                id = id, kind = if (plate) RoadCamera.Kind.PLATE else RoadCamera.Kind.SPEED, location = at,
                operatorName = if (plate) (tags["operator"] ?: tags["manufacturer"]) else null,
                maxspeedKmh = if (plate) null else britishLimit(maxspeedKmh(tags["maxspeed"]), at),
                average = !plate && tags["enforcement"] == "average_speed",
                directions = if (plate) null else RoadCamera.bearings(tags["direction"]),
            )
        }
    }
}

/** A camera placed along a route. */
data class PlacedCamera(val camera: RoadCamera, val along: Double)

/**
 * When to warn about a camera ahead (ported from Vela's CameraAlerts): about twelve seconds out,
 * once per camera, never for one already passed and never while stopped.
 */
object CameraAlerts {
    const val leadSeconds = 12.0
    const val minLead = 150.0
    const val maxLead = 600.0
    const val movingFloor = 2.0

    fun leadDistance(speedMps: Double): Double = min(max(speedMps * leadSeconds, minLead), maxLead)

    /** The index of the camera to announce now, or null. [cameraMeters] are along the route. */
    fun due(cameraMeters: List<Double>, traveled: Double, speedMps: Double, spoken: Set<Int>): Int? {
        if (speedMps < movingFloor) return null
        val lead = leadDistance(speedMps)
        var best: Int? = null
        var bestAhead = Double.MAX_VALUE
        for ((i, m) in cameraMeters.withIndex()) {
            if (i in spoken) continue
            val ahead = m - traveled
            if (ahead <= 0 || ahead > lead) continue
            if (ahead < bestAhead) { bestAhead = ahead; best = i }
        }
        return best
    }

    /** Average speed checks from the cameras themselves: a run of average cameras within [maxGap] of each other. */
    fun averageZones(cams: List<PlacedCamera>, maxGap: Double = 15_000.0): List<AverageSpeedZone> {
        val out = mutableListOf<AverageSpeedZone>()
        var run = mutableListOf<PlacedCamera>()
        fun close() {
            val a = run.firstOrNull()
            val b = run.lastOrNull()
            if (a != null && b != null && b.along - a.along > 300) {
                out.add(AverageSpeedZone(a.along, b.along, run.mapNotNull { it.camera.maxspeedKmh }.firstOrNull()))
            }
            run = mutableListOf()
        }
        for (c in cams) {
            if (!c.camera.average || c.camera.quiet) continue
            val last = run.lastOrNull()
            if (last != null && c.along - last.along > maxGap) close()
            run.add(c)
        }
        close()
        return out
    }

    /** Zones from both sources, merging any that overlap. */
    fun merge(a: List<AverageSpeedZone>, b: List<AverageSpeedZone>): List<AverageSpeedZone> {
        val out = mutableListOf<AverageSpeedZone>()
        for (z in (a + b).sortedBy { it.startMeters }) {
            val last = out.lastOrNull()
            if (last != null && z.startMeters <= last.endMeters) {
                out[out.size - 1] = last.copy(endMeters = max(last.endMeters, z.endMeters), kmh = last.kmh ?: z.kmh)
            } else out.add(z)
        }
        return out
    }

    /** Where each camera sits along [line], dropping any farther than [maxOffset] from it. */
    fun project(cams: List<RoadCamera>, line: List<LatLng>, maxOffset: Double = 35.0): List<PlacedCamera> {
        if (line.size < 2) return emptyList()
        val cum = Geo.cumulative(line)
        val out = mutableListOf<PlacedCamera>()
        for (c in cams) {
            val p = Geo.project(c.location, line, cum)
            if (p.offset > maxOffset) continue
            out.add(PlacedCamera(c.copy(quiet = otherWay(c, p.along, p.offset, line, cum)), p.along))
        }
        return out.sortedBy { it.along }
    }

    /**
     * Likely a camera for the traffic coming the other way: the map says it checks the other way AND
     * it stands on the far side of the road. Such a camera is shown quietly rather than left out.
     */
    fun otherWay(c: RoadCamera, along: Double, offset: Double, line: List<LatLng>, cum: DoubleArray): Boolean {
        val h = heading(line, along, cum)
        if (c.checks(h) || offset < farSideMeters) return false
        val at = Geo.point(line, along, cum)
        val rel = ((Geo.bearing(at, c.location) - h + 540) % 360) - 180
        val onLeft = rel < 0
        return if (Geo.drivesOnLeft(at)) !onLeft else onLeft
    }

    const val farSideMeters = 5.0

    /** Which way the route is going [meters] along it, from the stretch 20 m either side. */
    fun heading(line: List<LatLng>, meters: Double, cum: DoubleArray): Double {
        val total = cum.last()
        val a = Geo.point(line, max(min(meters - 20, total - 40), 0.0), cum)
        val b = Geo.point(line, min(max(meters + 20, 40.0), total), cum)
        return Geo.bearing(a, b)
    }
}

/**
 * Speed cameras while driving with no route ("just driving"): with no line to follow, a camera is
 * "ahead" when it's roughly straight in front of you, close to the road you're on, and checks your
 * way of travel. Kept narrow, so a camera on a parallel road or round a corner stays quiet.
 */
object CruiseCameras {
    /** How far ahead to warn: about 15 seconds at your speed, between 250 and 700 m. */
    fun lead(speedMps: Double): Double = kotlin.math.min(700.0, kotlin.math.max(250.0, speedMps * 15))

    /** The nearest camera ahead within [lead], and how far it is; null when none. */
    fun ahead(cameras: List<RoadCamera>, at: LatLng, heading: Double, speedMps: Double): Pair<RoadCamera, Double>? {
        val reach = lead(speedMps)
        var best: Pair<RoadCamera, Double>? = null
        for (c in cameras) {
            if (c.kind != RoadCamera.Kind.SPEED || !c.checks(heading)) continue
            val d = distanceAhead(c.location, at, heading, reach) ?: continue
            if (best == null || d < best.second) best = c to d
        }
        return best
    }

    /**
     * How far [q] is in front of you, or null when it's behind, beside the road or beyond [reach].
     * Straight ahead, give or take the bend of the road: within 25°, and never more than about 40 m
     * to the side of your line.
     */
    fun distanceAhead(q: LatLng, at: LatLng, heading: Double, reach: Double): Double? {
        val d = at.distanceTo(q)
        if (d <= 15 || d > reach) return null
        val off = Geo.diff(Geo.bearing(at, q), heading)
        if (off > 25 || d * kotlin.math.sin(Math.toRadians(off)) > 40) return null
        return d
    }
}
