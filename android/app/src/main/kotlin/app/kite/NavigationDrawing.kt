package app.kite

import app.kite.core.Geo
import app.kite.core.LatLng
import app.kite.core.LaneApproach
import app.kite.core.Maneuver
import app.kite.core.ManeuverType
import kotlin.math.pow

internal object NavigationDrawing {
    const val TURN_HEAD_SCALE = 0.62
    const val DRIVER_NEXT_ROAD_SCALE = 0.90
    const val STEP_PREVIEW_NEXT_ROAD_SCALE = 1.06

    fun nextRoadScale(stepPreview: Boolean): Double =
        if (stepPreview) STEP_PREVIEW_NEXT_ROAD_SCALE else DRIVER_NEXT_ROAD_SCALE

    fun isExitApproach(turn: Maneuver): Boolean =
        turn.type == ManeuverType.RAMP_LEFT || turn.type == ManeuverType.RAMP_RIGHT ||
            turn.exitCode != null ||
            turn.type in setOf(ManeuverType.FORK_LEFT, ManeuverType.FORK_RIGHT) ||
            (turn.type in setOf(ManeuverType.KEEP_LEFT, ManeuverType.KEEP_RIGHT) &&
                (turn.instruction.contains("exit", ignoreCase = true) ||
                    turn.instruction.contains("slip road", ignoreCase = true) ||
                    turn.instruction.contains("výjezd", ignoreCase = true) ||
                    turn.instruction.contains("nájezd", ignoreCase = true) ||
                    !turn.signDestination.isNullOrBlank()))

    fun junctionFocus(distance: Double?, speed: Double): Double {
        val lead = (speed * 18.0).coerceIn(180.0, 650.0)
        return if (distance == null || distance < 0.0) 0.0
        else ((lead - distance) / (lead * 0.72)).coerceIn(0.0, 1.0)
    }

    /** Use the lane approach when available, otherwise give a speed-appropriate lead on ramps. */
    fun arrowStart(turn: Maneuver, lanes: List<LaneApproach>, speed: Double): Double {
        val at = turn.alongMeters
        if (!isExitApproach(turn)) return (at - 65).coerceAtLeast(0.0)
        val lead = (speed * 18.0).coerceIn(180.0, 650.0)
        return minOf(at - lead, exitLanes(turn, lanes)?.alongMeters ?: at).coerceAtLeast(0.0)
    }

    fun exitLanes(turn: Maneuver, lanes: List<LaneApproach>): LaneApproach? =
        if (isExitApproach(turn)) lanes.lastOrNull { candidate ->
            turn.alongMeters - candidate.alongMeters in 35.0..380.0 &&
                candidate.lanes.any { it.valid } && candidate.lanes.any { !it.valid }
        } else null

    data class RouteShape(val points: List<LatLng>, val distances: DoubleArray)

    /** Round only sharp vertices close to a routed exit. Distance indices remain those of the routing engine. */
    fun exitShape(line: List<LatLng>, distances: DoubleArray, maneuvers: List<Maneuver>): RouteShape {
        val exits = maneuvers.filter(::isExitApproach).map { it.alongMeters }.sorted()
        if (line.size < 3 || exits.isEmpty()) return RouteShape(line, distances)
        val points = ArrayList<LatLng>(line.size)
        val positions = ArrayList<Double>(line.size)
        fun add(point: LatLng, at: Double) {
            points.add(point)
            positions.add(at)
        }
        add(line.first(), distances.first())
        var exit = 0
        for (i in 1 until line.lastIndex) {
            val at = distances[i]
            while (exit < exits.lastIndex && at > exits[exit] + 100) exit++
            val center = line[i]
            val previous = line[i - 1]
            val next = line[i + 1]
            val trim = minOf(3.6, (at - distances[i - 1]) * 0.35, (distances[i + 1] - at) * 0.35)
            val turn = if (at in (exits[exit] - 85)..(exits[exit] + 100) && trim >= 1.0 &&
                kotlin.math.abs(next.lng - previous.lng) < 1.0) Geo.diff(Geo.bearing(previous, center), Geo.bearing(center, next)) else 0.0
            if (turn !in 13.0..74.0) {
                add(center, at)
                continue
            }
            val from = Geo.point(line, at - trim, distances)
            val to = Geo.point(line, at + trim, distances)
            for (sample in 0..4) {
                val t = sample / 4.0
                val u = 1.0 - t
                add(LatLng(u * u * from.lat + 2 * u * t * center.lat + t * t * to.lat,
                    u * u * from.lng + 2 * u * t * center.lng + t * t * to.lng), at - trim + 2 * trim * t)
            }
        }
        add(line.last(), distances.last())
        return RouteShape(points, positions.toDoubleArray())
    }

    private fun channels(color: Long) = listOf(16, 8, 0).map { ((color shr it) and 255).toInt() }

    internal fun luminance(color: Long): Double {
        fun linear(value: Int): Double {
            val channel = value / 255.0
            return if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
        }
        val (r, g, b) = channels(color).map(::linear)
        return .2126 * r + .7152 * g + .0722 * b
    }

    private val nightTransitCache = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** Lift the same operator color only as much as needed to read against dark map surfaces. */
    fun nightTransit(color: Long): Long {
        val source = color and 0xFFFFFF
        return nightTransitCache.computeIfAbsent(source) { key ->
            val minimum = (luminance(0x1B2635L) + 0.05) * 4.5 - 0.05
            if (luminance(key) >= minimum) return@computeIfAbsent key
            val rgb = channels(key)
            (1..20).asSequence().map { step ->
                rgb.fold(0L) { acc, value -> (acc shl 8) or (value + (255 - value) * step / 20).toLong() }
            }.first { luminance(it) >= minimum }
        }
    }
}
