package app.kite.core

import kotlinx.coroutines.withTimeoutOrNull

/** A fuel POI marks the business. The waypoint must be on the road that serves its forecourt. */
object FuelStopAccess {
    data class Approach(
        val waypoint: LatLng,
        val witnesses: Pair<LatLng, LatLng>? = null,
    ) {
        fun isReachedBy(line: List<LatLng>, destination: Boolean = false): Boolean {
            if (line.size < 2) return false
            val hit = Geo.project(waypoint, line)
            val tolerance = if (witnesses == null) 30 else 9
            if (hit.offset > tolerance || destination && line.last().distanceTo(waypoint) > tolerance) return false
            val (before, after) = witnesses ?: return true
            val nearby = Geo.slice(line, (hit.along - 180).coerceAtLeast(0.0), hit.along + 180)
            val a = Geo.project(before, nearby)
            val b = Geo.project(after, nearby)
            // A forecourt may have one entrance, so a car can leave the same way it arrived.
            // In either case it has to follow a mapped stretch of the access road.
            val at = Geo.project(waypoint, nearby)
            return listOf(a, b).any { it.offset <= 5 && kotlin.math.abs(it.along - at.along) >= 8 }
        }
    }

    private val cache = object : LinkedHashMap<LatLng, Pair<Long, List<Approach>>>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LatLng, Pair<Long, List<Approach>>>?) = size > 24
    }

    private val request = Regex(
        """\b(?:benzink\w*|pump(?:a|y|u|ou|e|ach|am|ami)?|cerpac\w*\s+stanic\w*|fuel|petrol|gas\s+stations?|tankstell\w*)\b"""
    )

    fun isFuelRequest(query: String): Boolean = request.containsMatchIn(Place.fold(query))

    suspend fun find(place: Place): List<Approach> {
        val at = place.location
        synchronized(cache) {
            cache[at]?.takeIf { System.nanoTime() - it.first < 300_000_000_000L }?.let { return it.second }
        }
        val around = "${at.lat.plain()},${at.lng.plain()}"
        val query = """
            [out:json][timeout:5];
            (way[highway~"^(motorway|trunk)(_link)?$"](around:320,$around);
             nwr[highway~"^(services|rest_area)$"](around:150,$around);
             way[highway=service](around:145,$around););
            out geom;
            nwr[amenity=fuel](around:120,$around);
            out center;
        """.trimIndent()
        val raw = withTimeoutOrNull(6200) {
            Overpass.firstAnswer(query, stagger = 1.0, useLocalMirrors = true) {
                Json.obj(it)?.get("elements").asMaps() != null
            }
        } ?: return emptyList()
        val found = approaches(place, raw)
        synchronized(cache) { cache[at] = System.nanoTime() to found }
        return found
    }

    internal fun approaches(place: Place, data: ByteArray): List<Approach> {
        val elements = Json.obj(data)?.get("elements").asMaps() ?: return emptyList()
        val center = place.location
        var limitedAccess = false
        val forecourts = mutableListOf<LatLng>()
        val roads = mutableListOf<List<LatLng>>()
        for (element in elements) {
            val tags = element["tags"].asMap().orEmpty()
            val highway = tags["highway"] as? String
            if (highway?.startsWith("motorway") == true || highway?.startsWith("trunk") == true ||
                highway == "services" || highway == "rest_area") limitedAccess = true
            if (tags["amenity"] == "fuel") {
                val point = coordinate(element["center"].asMap() ?: element)
                if (point != null) forecourts += point
            }
            if (highway != "service" || !publicServiceRoad(tags)) continue
            val line = element["geometry"].asMaps().orEmpty().mapNotNull(::coordinate)
            if (line.size >= 2) roads += line
        }
        val mapped = forecourts.minByOrNull { it.distanceTo(center) }?.takeIf { it.distanceTo(center) <= 55 }
        val target = mapped ?: center
        val candidates = roads.mapNotNull { line ->
            val cumulative = Geo.cumulative(line)
            val length = cumulative.last()
            if (length < 20) return@mapNotNull null
            val approach = Geo.project(target, line, cumulative)
            val along = approach.along.coerceIn(10.0, length - 10.0)
            val waypoint = Geo.point(line, along, cumulative)
            val offset = target.distanceTo(waypoint)
            if (offset > 65 || forecourts.any { it != mapped && it.distanceTo(waypoint) + 10 < offset }) {
                return@mapNotNull null
            }
            offset to Approach(waypoint, Geo.point(line, along - 10, cumulative) to Geo.point(line, along + 10, cumulative))
        }.sortedBy { it.first }
        val distinct = mutableListOf<Approach>()
        for ((_, approach) in candidates) {
            if (distinct.none { it.waypoint.distanceTo(approach.waypoint) < 14 }) distinct.add(approach)
            if (distinct.size == 2) break
        }
        if (!limitedAccess) distinct += Approach(target)
        return distinct
    }

    private fun coordinate(point: Map<String, Any?>): LatLng? {
        return LatLng(point["lat"].num() ?: return null, point["lon"].num() ?: return null)
    }

    private fun publicServiceRoad(tags: Map<String, Any?>): Boolean {
        val access = tags["motorcar"] ?: tags["motor_vehicle"] ?: tags["vehicle"] ?: tags["access"]
        return access in listOf(null, "yes", "permissive", "customers", "destination") &&
            tags["service"] !in setOf("emergency_access", "drive-through") &&
            tags["barrier"] !in setOf("bollard", "block")
    }

    fun needsConfirmation(extraSeconds: Double, estimateSeconds: Double?): Boolean =
        extraSeconds > (estimateSeconds ?: 0.0) + maxOf(120.0, (estimateSeconds ?: 0.0) * 0.5)
}
