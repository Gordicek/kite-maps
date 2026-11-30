package app.kite

import app.kite.core.RouteTrafficPaint
import app.kite.core.TrafficSpan
import kotlin.math.roundToInt

internal data class LiveTripProgress(
    val destination: String,
    val position: Int,
    val segments: List<Segment>,
    val stopsAhead: List<Int>,
) {
    data class Segment(val length: Int, val trafficLevel: Int)

    companion object {
        fun build(destination: String, along: Double, remaining: Double, traffic: List<TrafficSpan>,
                  stops: List<Double>): LiveTripProgress? {
            val total = along + remaining
            if (!total.isFinite() || total < 1.0) return null
            val position = along.coerceIn(0.0, total).roundToInt()
            val segments = RouteTrafficPaint.ranges(0.0, total, traffic).mapNotNull { range ->
                val length = range.to.roundToInt() - range.from.roundToInt()
                if (length > 0) Segment(length, range.level) else null
            }
            val stopsAhead = stops.filter { it.isFinite() && it in 0.0..total }.map { it.roundToInt() }
                .filter { it > position && it < total.roundToInt() }.distinct().sorted()
            return LiveTripProgress(destination, position, segments, stopsAhead)
        }
    }
}
