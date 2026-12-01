package app.kite.core

import kotlin.math.abs

/**
 * Parses standard GPX 1.0/1.1 files (<trkpt> tracks or <rtept> routes) into a turn-by-turn
 * Kite [Route] so users can import hikes, bike rides, or scenic drives from Mapy.cz, Strava, or Komoot.
 */
object GpxParser {
    data class ParsedTrack(
        val name: String,
        val points: List<LatLng>,
    )

    private val nameRe = Regex("""<(?:trk|rte)>\s*<name>(?:<!\[CDATA\[(.*?)]]>|([^<]+))</name>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val metaNameRe = Regex("""<name>(?:<!\[CDATA\[(.*?)]]>|([^<]+))</name>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ptTagRe = Regex("""<(?:trkpt|rtept)\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val latAttrRe = Regex("""\blat\s*=\s*["'](-?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)
    private val lonAttrRe = Regex("""\blon\s*=\s*["'](-?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)

    fun parse(xml: String): ParsedTrack? {
        if (xml.isBlank()) return null
        val points = mutableListOf<LatLng>()
        for (m in ptTagRe.findAll(xml)) {
            val attrs = m.groupValues[1]
            val lat = latAttrRe.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val lng = lonAttrRe.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            val pt = LatLng(lat, lng)
            if (points.isEmpty() || points.last().distanceTo(pt) >= 4.0) {
                points += pt
            }
        }
        if (points.size < 2) return null
        val rawName = nameRe.find(xml)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            ?: metaNameRe.find(xml)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        val name = rawName?.trim()?.takeIf(String::isNotBlank) ?: "GPX track"
        return ParsedTrack(name, simplify(points, minStepMeters = 10.0))
    }

    private fun simplify(raw: List<LatLng>, minStepMeters: Double): List<LatLng> {
        if (raw.size <= 300) return raw
        val out = mutableListOf(raw.first())
        for (i in 1 until raw.lastIndex) {
            val prev = out.last()
            val cur = raw[i]
            val next = raw[i + 1]
            val d = prev.distanceTo(cur)
            val turn = abs(angleDiff(Geo.bearing(prev, cur), Geo.bearing(cur, next)))
            if (d >= minStepMeters || turn >= 22.0) out += cur
        }
        out += raw.last()
        return out
    }

    private fun angleDiff(a: Double, b: Double): Double {
        var d = ((b - a) + 540.0) % 360.0 - 180.0
        if (d < -180.0) d += 360.0
        return d
    }

    fun toRoute(track: ParsedTrack, mode: TravelMode = TravelMode.BIKE): Route {
        val pts = track.points
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + pts[i - 1].distanceTo(pts[i])
        val total = cum.last()
        val speedMps = when (mode) {
            TravelMode.WALK -> 1.35
            TravelMode.BIKE -> 5.0
            TravelMode.DRIVE -> 16.5
        }
        val duration = (total / speedMps).coerceAtLeast(30.0)
        val maneuvers = mutableListOf<Maneuver>()
        maneuvers += Maneuver(ManeuverType.DEPART, "Start ${track.name}", pts.first(), 0.0, 0.0, track.name)

        var lastBearing = Geo.bearing(pts[0], pts[1])
        var lastTurnAlong = 0.0
        for (i in 1 until pts.lastIndex) {
            val aheadIdx = (i + 1 until pts.size).firstOrNull { pts[i].distanceTo(pts[it]) >= 18.0 } ?: (i + 1)
            val nextBearing = Geo.bearing(pts[i], pts[aheadIdx])
            val delta = angleDiff(lastBearing, nextBearing)
            if (cum[i] - lastTurnAlong >= 45.0 && abs(delta) >= 38.0) {
                val (mt, inst) = when {
                    delta <= -120.0 -> ManeuverType.SHARP_LEFT to "Turn sharp left"
                    delta <= -60.0 -> ManeuverType.TURN_LEFT to "Turn left"
                    delta <= -38.0 -> ManeuverType.SLIGHT_LEFT to "Bear left"
                    delta >= 120.0 -> ManeuverType.SHARP_RIGHT to "Turn sharp right"
                    delta >= 60.0 -> ManeuverType.TURN_RIGHT to "Turn right"
                    else -> ManeuverType.SLIGHT_RIGHT to "Bear right"
                }
                maneuvers.lastOrNull()?.let { it.distanceMeters = cum[i] - it.alongMeters }
                maneuvers += Maneuver(mt, inst, pts[i], cum[i], 0.0)
                lastTurnAlong = cum[i]
                lastBearing = nextBearing
            } else if (pts[i - 1].distanceTo(pts[i]) >= 20.0) {
                lastBearing = Geo.bearing(pts[i - 1], pts[i])
            }
        }
        maneuvers.lastOrNull()?.let { it.distanceMeters = total - it.alongMeters }
        maneuvers += Maneuver(ManeuverType.ARRIVE, "You have arrived", pts.last(), total, 0.0)
        return Route(
            mode = mode,
            polyline = pts,
            distanceMeters = total,
            typicalSeconds = duration,
            trafficSeconds = null,
            summary = track.name,
            maneuvers = maneuvers,
            source = "gpx",
        )
    }
}
