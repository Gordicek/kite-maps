package app.kite.core

import kotlin.math.abs

/** Produce display steps without changing the route used by live navigation. */
fun Route.walkingSteps(from: Int = 0): List<Maneuver> {
    val result = mutableListOf<Maneuver>()
    val cum = Geo.cumulative(polyline)
    for (m in maneuvers.drop(from.coerceIn(0, maneuvers.size))) {
        val prior = result.lastOrNull()
        if (m.silent) {
            if (prior != null) prior.distanceMeters += m.distanceMeters
            continue
        }
        val generic = m.instruction.trim().trimEnd('.').lowercase() in
            setOf("", "continue", "continue straight", "go straight", "pokračujte", "pokračujte rovně")
        if (!generic || m.type !in setOf(ManeuverType.UNKNOWN, ManeuverType.STRAIGHT, ManeuverType.DEPART)) {
            result += m.copy()
            continue
        }
        val at = m.alongMeters
        val turn = if (at >= 6 && at + 6 <= (cum.lastOrNull() ?: 0.0)) {
            val center = Geo.point(polyline, at, cum)
            val incoming = Geo.bearing(Geo.point(polyline, at - 6, cum), center)
            val outgoing = Geo.bearing(center, Geo.point(polyline, at + 6, cum))
            (outgoing - incoming + 540) % 360 - 180
        } else 0.0
        val (kind, action) = when {
            m.type == ManeuverType.DEPART || at < 1 -> ManeuverType.DEPART to "Head out"
            abs(turn) >= 155 -> ManeuverType.UTURN to "Turn around"
            turn >= 38 -> ManeuverType.TURN_RIGHT to "Turn right"
            turn <= -38 -> ManeuverType.TURN_LEFT to "Turn left"
            prior != null && (m.road.isNullOrBlank() || m.road == prior.road) -> {
                prior.distanceMeters += m.distanceMeters
                continue
            }
            else -> ManeuverType.STRAIGHT to "Walk straight"
        }
        val suffix = m.road?.takeIf { it.isNotBlank() }?.let { " on $it" }.orEmpty()
        result += m.copy(type = kind, instruction = action + suffix)
    }
    return result
}
