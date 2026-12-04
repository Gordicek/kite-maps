package app.kite.core

import kotlin.math.*

/** Visual groups only: the user's result list and individual result IDs stay intact. */
object ResultPinClusters {
    data class Cluster(val indices: List<Int>, val center: LatLng)

    fun group(points: List<LatLng>, zoom: Int, keepVisible: Int = -1): List<Cluster> {
        if (zoom >= 15 || points.size < 2) return emptyList()
        val pixels = 512.0 * 2.0.pow(zoom.coerceAtLeast(0))
        val radius = 44.0 / pixels
        val mercator = points.map { point ->
            val sin = sin(Math.toRadians(point.lat.coerceIn(-85.0, 85.0)))
            -ln((1 + sin) / (1 - sin)) / (4 * PI)
        }
        fun lngOffset(i: Int, j: Int) = (points[i].lng - points[j].lng + 540) % 360 - 180
        val grouped = BooleanArray(points.size)
        return buildList {
            for (i in points.indices) {
                if (i == keepVisible || grouped[i]) continue
                val nearby = mutableListOf(i)
                for (j in i + 1 until points.size) {
                    if (j != keepVisible && !grouped[j] &&
                        hypot(lngOffset(j, i) / 360.0, mercator[j] - mercator[i]) <= radius) {
                        grouped[j] = true
                        nearby.add(j)
                    }
                }
                if (nearby.size < 2) continue
                val lat = nearby.map { points[it].lat }.average()
                val lng = points[i].lng + nearby.map { lngOffset(it, i) }.average()
                add(Cluster(nearby, LatLng(lat, (lng + 540) % 360 - 180)))
            }
        }
    }
}
