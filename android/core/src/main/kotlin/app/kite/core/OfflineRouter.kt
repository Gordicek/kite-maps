package app.kite.core

import java.util.PriorityQueue
import kotlin.math.*

/**
 * Pure-Kotlin offline search over locally saved/cached places and basic offline routing &
 * off-route rejoin when cellular signal drops abroad.
 */
object OfflineSearch {
    fun search(
        query: String,
        center: LatLng?,
        candidates: List<Place>,
        limit: Int = 24,
    ): List<Place> {
        val raw = Place.fold(query).trim()
        if (raw.isEmpty() || candidates.isEmpty()) return emptyList()
        val tokens = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val kindHint = OutdoorData.kind(query)

        data class Scored(val place: Place, val score: Double, val dist: Double)

        val matched = candidates.mapNotNull { place ->
            val name = Place.fold(place.name)
            val addr = Place.fold(place.address.orEmpty())
            val cat = Place.fold(place.category.orEmpty())
            val haystack = "$name $addr $cat"

            var score = 0.0
            when {
                name == raw -> score += 120.0
                name.startsWith(raw) -> score += 90.0
                raw in name -> score += 65.0
                raw in addr -> score += 45.0
                kindHint != null && (OutdoorData.kind(cat) == kindHint || (kindHint == "fuel" && FuelPrices.isStation(place))) -> score += 55.0
                else -> {
                    val allHit = tokens.all { t ->
                        t in haystack ||
                            (t == "domu" && ("home" in haystack || "domov" in haystack)) ||
                            (t == "prace" && ("work" in haystack || "prace" in haystack)) ||
                            (t == "auto" && ("parking" in haystack || "parkov" in haystack))
                    }
                    if (!allHit) return@mapNotNull null
                    score += tokens.sumOf { t ->
                        when {
                            name.startsWith(t) -> 28.0
                            t in name -> 20.0
                            t in addr -> 12.0
                            else -> 8.0
                        }
                    }
                }
            }
            val dist = center?.distanceTo(place.location) ?: 0.0
            // Closer places get a gentle proximity boost without overriding exact name matches.
            val distBonus = if (center != null) 25.0 / (1.0 + dist / 4_000.0) else 0.0
            Scored(place.copy(distanceMeters = center?.let { dist }), score + distBonus, dist)
        }.sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.dist })

        val deduped = mutableListOf<Place>()
        for (item in matched) {
            val dup = deduped.any { existing ->
                existing.id == item.place.id ||
                    (Place.fold(existing.name) == Place.fold(item.place.name) &&
                        existing.location.distanceTo(item.place.location) < 40.0)
            }
            if (!dup) {
                deduped += item.place
                if (deduped.size >= limit) break
            }
        }
        return deduped
    }
}

object OfflineRouter {
    data class CachedRoute(
        val mode: TravelMode,
        val summary: String,
        val distanceMeters: Double,
        val typicalSeconds: Double,
        val polyline: List<LatLng>,
        val savedAt: Long,
    )

    private fun speedMps(mode: TravelMode): Double = when (mode) {
        TravelMode.DRIVE -> 13.5 // ~48.6 km/h conservative mixed-road offline estimate
        TravelMode.BIKE -> 4.5   // ~16.2 km/h
        TravelMode.WALK -> 1.35  // ~4.85 km/h
    }

    private fun compassDirection(bearing: Double): String {
        val b = ((bearing % 360.0) + 360.0) % 360.0
        return when {
            b < 22.5 || b >= 337.5 -> "north"
            b < 67.5 -> "northeast"
            b < 112.5 -> "east"
            b < 157.5 -> "southeast"
            b < 202.5 -> "south"
            b < 247.5 -> "southwest"
            b < 292.5 -> "west"
            else -> "northwest"
        }
    }

    /**
     * Rejoins an active route offline when signal is lost and the driver goes off-route.
     * Connects [from] to the nearest forward point of [currentRoute] and preserves all remaining
     * turns and polyline geometry so turn-by-turn guidance continues smoothly without internet.
     */
    fun rejoinRoute(from: LatLng, currentRoute: Route): Route? {
        val line = currentRoute.polyline
        if (line.size < 2) return null
        var bestIdx = 0
        var bestDist = Double.MAX_VALUE
        for (i in line.indices) {
            val d = from.distanceTo(line[i])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        // Step slightly forward along the route so we don't steer backward behind the user.
        val joinIdx = (bestIdx + 1).coerceAtMost(line.lastIndex)
        val joinPoint = line[joinIdx]
        val rejoinDist = from.distanceTo(joinPoint)

        // Compute original distance along currentRoute to joinIdx.
        var originalPrefix = 0.0
        for (i in 0 until joinIdx) originalPrefix += line[i].distanceTo(line[i + 1])

        val newPoly = buildList {
            add(from)
            for (i in joinIdx..line.lastIndex) add(line[i])
        }
        val totalDist = polylineLength(newPoly).coerceAtLeast(1.0)
        val remainingOrig = (currentRoute.distanceMeters - originalPrefix).coerceAtLeast(0.0)
        val origRatio = if (currentRoute.distanceMeters > 1.0) (remainingOrig / currentRoute.distanceMeters).coerceIn(0.0, 1.0) else 0.0
        val rejoinSec = rejoinDist / speedMps(currentRoute.mode)
        val totalSec = rejoinSec + currentRoute.typicalSeconds * origRatio

        val bearing = Geo.bearing(from, joinPoint)
        val firstManeuver = Maneuver(
            type = ManeuverType.DEPART,
            instruction = "Head ${compassDirection(bearing)} to rejoin route (offline)",
            location = from,
            alongMeters = 0.0,
            distanceMeters = rejoinDist,
        )
        val keptManeuvers = mutableListOf(firstManeuver)
        for (m in currentRoute.maneuvers) {
            if (m.alongMeters > originalPrefix + 12.0 || m.type == ManeuverType.ARRIVE) {
                keptManeuvers += m.copy(alongMeters = (m.alongMeters - originalPrefix + rejoinDist).coerceAtLeast(rejoinDist))
            }
        }
        if (keptManeuvers.lastOrNull()?.type != ManeuverType.ARRIVE) {
            keptManeuvers += Maneuver(
                type = ManeuverType.ARRIVE,
                instruction = "Arrive at destination",
                location = line.last(),
                alongMeters = totalDist,
                distanceMeters = 0.0,
            )
        }
        return Route(
            mode = currentRoute.mode,
            polyline = newPoly,
            distanceMeters = totalDist,
            typicalSeconds = totalSec.coerceAtLeast(10.0),
            trafficSeconds = null,
            summary = "Offline · ${currentRoute.summary.orEmpty().ifBlank { "Saved route" }}",
            maneuvers = keptManeuvers,
            source = "offline",
            stepsComplete = true,
        )
    }

    /**
     * Finds a matching saved offline route (forward OR reversed return trip!) within [maxEndpointMeters].
     */
    fun findCachedRoute(
        from: LatLng,
        to: LatLng,
        mode: TravelMode,
        cached: List<CachedRoute>,
        maxEndpointMeters: Double = 1_800.0,
    ): Route? {
        for (c in cached) {
            if (c.mode != mode || c.polyline.size < 2) continue
            val start = c.polyline.first()
            val end = c.polyline.last()
            val forwardOk = from.distanceTo(start) <= maxEndpointMeters && to.distanceTo(end) <= maxEndpointMeters
            val reverseOk = from.distanceTo(end) <= maxEndpointMeters && to.distanceTo(start) <= maxEndpointMeters
            if (!forwardOk && !reverseOk) continue
            val baseLine = if (forwardOk) c.polyline else c.polyline.asReversed()
            val fullLine = buildList {
                if (from.distanceTo(baseLine.first()) > 25.0) add(from)
                addAll(baseLine)
                if (to.distanceTo(baseLine.last()) > 25.0) add(to)
            }
            val dist = polylineLength(fullLine).coerceAtLeast(1.0)
            val secs = (dist / c.distanceMeters.coerceAtLeast(1.0)) * c.typicalSeconds
            return Route(
                mode = mode,
                polyline = fullLine,
                distanceMeters = dist,
                typicalSeconds = secs.coerceAtLeast(15.0),
                trafficSeconds = null,
                summary = "Offline · ${c.summary.ifBlank { "Cached route" }}",
                maneuvers = buildManeuversFromPolyline(fullLine),
                source = "offline",
                stepsComplete = true,
            )
        }
        return null
    }

    /**
     * Builds a basic offline route using locally cached OSM road segments via A* when connected,
     * falling back cleanly to a realistic offline corridor route so navigation never fails abroad.
     */
    fun buildFallbackRoute(
        from: LatLng,
        to: LatLng,
        mode: TravelMode,
        via: List<LatLng> = emptyList(),
        cachedWays: List<List<LatLng>> = emptyList(),
    ): Route {
        val graphLine = if (via.isEmpty() && cachedWays.isNotEmpty() && from.distanceTo(to) <= 35_000.0) {
            routeOnCachedGraph(from, to, cachedWays)
        } else null

        val poly = graphLine ?: buildList {
            add(from)
            addAll(via)
            add(to)
        }
        val rawDist = polylineLength(poly).coerceAtLeast(1.0)
        // If we fell back to direct corridor, apply a realistic road-detour factor for ETA/distance.
        val factor = if (graphLine != null) 1.0 else if (mode == TravelMode.DRIVE) 1.24 else 1.15
        val estDist = rawDist * factor
        val estSec = (estDist / speedMps(mode)).coerceAtLeast(20.0)
        return Route(
            mode = mode,
            polyline = poly,
            distanceMeters = estDist,
            typicalSeconds = estSec,
            trafficSeconds = null,
            summary = if (graphLine != null) "Offline · Cached roads" else "Offline · Direct guidance",
            maneuvers = buildManeuversFromPolyline(poly),
            source = "offline",
            stepsComplete = true,
        )
    }

    /** Lightweight A* over locally cached OSM road segments (snapping intersections within ~22m). */
    internal fun routeOnCachedGraph(
        from: LatLng,
        to: LatLng,
        ways: List<List<LatLng>>,
    ): List<LatLng>? {
        if (ways.isEmpty()) return null
        fun key(p: LatLng): Long {
            val la = (p.lat * 5_000.0).roundToLong()
            val ln = (p.lng * 5_000.0).roundToLong()
            return (la shl 32) xor (ln and 0xFFFFFFFFL)
        }

        val coords = HashMap<Long, LatLng>(ways.size * 4)
        val adj = HashMap<Long, MutableList<Pair<Long, Double>>>(ways.size * 4)
        for (way in ways) {
            if (way.size < 2) continue
            for (i in 0 until way.size - 1) {
                val a = way[i]
                val b = way[i + 1]
                val ka = key(a)
                val kb = key(b)
                if (ka == kb) continue
                coords.putIfAbsent(ka, a)
                coords.putIfAbsent(kb, b)
                val d = a.distanceTo(b)
                if (d <= 0.0 || d > 5_000.0) continue
                adj.getOrPut(ka) { mutableListOf() }.add(kb to d)
                adj.getOrPut(kb) { mutableListOf() }.add(ka to d)
            }
        }
        if (coords.size < 2) return null

        val maxSnap = minOf(900.0, maxOf(250.0, from.distanceTo(to) * 0.25))
        var startKey: Long? = null
        var startDist = maxSnap
        var endKey: Long? = null
        var endDist = maxSnap
        for ((k, p) in coords) {
            val ds = from.distanceTo(p)
            if (ds < startDist) { startDist = ds; startKey = k }
            val de = to.distanceTo(p)
            if (de < endDist) { endDist = de; endKey = k }
        }
        val sk = startKey ?: return null
        val ek = endKey ?: return null
        if (sk == ek) return null

        val gScore = HashMap<Long, Double>()
        val parent = HashMap<Long, Long>()
        val pq = PriorityQueue<Pair<Long, Double>>(compareBy { it.second })
        gScore[sk] = 0.0
        pq.add(sk to coords.getValue(sk).distanceTo(to))

        var visited = 0
        var reached = false
        while (pq.isNotEmpty() && visited < 12_000) {
            val (cur, _) = pq.poll()!!
            visited++
            if (cur == ek) {
                reached = true
                break
            }
            val curG = gScore[cur] ?: continue
            for ((next, w) in adj[cur].orEmpty()) {
                val cand = curG + w
                if (cand < (gScore[next] ?: Double.MAX_VALUE)) {
                    gScore[next] = cand
                    parent[next] = cur
                    pq.add(next to (cand + coords.getValue(next).distanceTo(to)))
                }
            }
        }
        if (!reached) return null

        val path = ArrayList<LatLng>()
        var c: Long? = ek
        while (c != null) {
            path += coords.getValue(c)
            c = parent[c]
        }
        path.reverse()
        val out = ArrayList<LatLng>(path.size + 2)
        if (from.distanceTo(path.first()) > 15.0) out += from
        out.addAll(path)
        if (to.distanceTo(path.last()) > 15.0) out += to
        return out
    }

    internal fun buildManeuversFromPolyline(line: List<LatLng>): MutableList<Maneuver> {
        if (line.size < 2) return mutableListOf()
        val out = mutableListOf<Maneuver>()
        val startBearing = Geo.bearing(line[0], line[1])
        var along = 0.0
        var lastTurnAlong = 0.0
        out += Maneuver(
            type = ManeuverType.DEPART,
            instruction = "Head ${compassDirection(startBearing)}",
            location = line[0],
            alongMeters = 0.0,
            distanceMeters = 0.0,
        )
        for (i in 1 until line.size - 1) {
            along += line[i - 1].distanceTo(line[i])
            val prevB = Geo.bearing(line[i - 1], line[i])
            val nextB = Geo.bearing(line[i], line[i + 1])
            val turn = ((nextB - prevB) + 540.0) % 360.0 - 180.0
            if (abs(turn) >= 38.0 && along - lastTurnAlong >= 45.0) {
                val type = when {
                    turn >= 120.0 -> ManeuverType.SHARP_RIGHT
                    turn >= 45.0 -> ManeuverType.TURN_RIGHT
                    turn >= 38.0 -> ManeuverType.SLIGHT_RIGHT
                    turn <= -120.0 -> ManeuverType.SHARP_LEFT
                    turn <= -45.0 -> ManeuverType.TURN_LEFT
                    else -> ManeuverType.SLIGHT_LEFT
                }
                val text = when (type) {
                    ManeuverType.SHARP_RIGHT -> "Sharp right"
                    ManeuverType.TURN_RIGHT -> "Turn right"
                    ManeuverType.SLIGHT_RIGHT -> "Keep right"
                    ManeuverType.SHARP_LEFT -> "Sharp left"
                    ManeuverType.TURN_LEFT -> "Turn left"
                    else -> "Keep left"
                }
                out.last().distanceMeters = along - lastTurnAlong
                out += Maneuver(type, text, line[i], along, 0.0)
                lastTurnAlong = along
            }
        }
        along += line[line.size - 2].distanceTo(line.last())
        out.last().distanceMeters = (along - lastTurnAlong).coerceAtLeast(0.0)
        out += Maneuver(
            type = ManeuverType.ARRIVE,
            instruction = "Arrive at destination",
            location = line.last(),
            alongMeters = along,
            distanceMeters = 0.0,
        )
        return out
    }

    internal fun polylineLength(line: List<LatLng>): Double {
        var total = 0.0
        for (i in 0 until line.size - 1) total += line[i].distanceTo(line[i + 1])
        return total
    }
}
