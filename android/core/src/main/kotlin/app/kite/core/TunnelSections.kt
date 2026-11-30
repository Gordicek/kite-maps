package app.kite.core

import kotlin.math.abs
import kotlin.math.ceil

/** Maps OSM highway tunnels to distance along the route, regardless of the routing engine. */
object TunnelSections {
    suspend fun along(line: List<LatLng>): List<ClosedFloatingPointRange<Double>>? {
        val length = Geo.length(line)
        if (length < 20.0) return emptyList()
        val cumulative = Geo.cumulative(line)
        val count = ceil(length / 65.0).toInt().coerceIn(1, 150)
        val trace = (0..count).joinToString(",") { i ->
            val at = Geo.point(line, length * i / count, cumulative)
            "${at.lat.plain()},${at.lng.plain()}"
        }
        val query = """[out:json][timeout:8];way["highway"]["tunnel"~"^(yes|building_passage)$"](around:55,$trace);out geom 100;"""
        val response = Overpass.queryLocal(query) ?: return null
        if (Overpass.timedOut(response)) return null
        val elements = Json.obj(response)?.get("elements").asMaps() ?: return null
        val tunnels = elements.map { way ->
            way["geometry"].asMaps().orEmpty().mapNotNull { node ->
                val lat = node["lat"].num() ?: return@mapNotNull null
                val lon = node["lon"].num() ?: return@mapNotNull null
                LatLng(lat, lon)
            }
        }
        return match(line, tunnels)
    }

    fun match(route: List<LatLng>, tunnels: List<List<LatLng>>): List<ClosedFloatingPointRange<Double>> {
        if (route.size < 2) return emptyList()
        val cumulative = Geo.cumulative(route)
        val spans = tunnels.asSequence().filter { it.size >= 2 }.flatMap { tunnel ->
            val distances = Geo.cumulative(tunnel)
            val length = distances.last()
            val steps = ceil(length / 16).toInt().coerceIn(1, 500)
            (0..steps).map { i ->
                Geo.project(Geo.point(tunnel, length * i / steps, distances), route, cumulative)
            }.zipWithNext().mapNotNull { (a, b) ->
                val distance = abs(b.along - a.along)
                if (a.offset <= 12 && b.offset <= 12 && distance in (length / steps * 0.65)..(length / steps * 1.4))
                    minOf(a.along, b.along)..maxOf(a.along, b.along)
                else null
            }
        }.sortedBy { it.start }
        return buildList<ClosedFloatingPointRange<Double>> {
            for (span in spans) {
                val previous = lastOrNull()
                if (previous != null && span.start <= previous.endInclusive + 12)
                    set(lastIndex, previous.start..maxOf(previous.endInclusive, span.endInclusive))
                else add(span)
            }
        }.filter { it.endInclusive - it.start >= 24 }
    }
}
