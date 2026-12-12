package app.kite.core

import kotlin.math.*

/** Visual groups only: the user's result list and individual result IDs stay intact. */
object ResultPinClusters {
    data class Cluster(val indices: List<Int>, val center: LatLng)

    const val DETAIL_ZOOM = 17

    /** First zoom at which the tapped group will show more than one map symbol (evaluated in 0.5-zoom steps). */
    fun expansionZoom(points: List<LatLng>, zoom: Double): Double {
        val firstHalf = (ceil(zoom * 2.0).toInt() + 1).coerceIn(2, DETAIL_ZOOM * 2)
        val splitHalf = (firstHalf..(DETAIL_ZOOM * 2)).firstOrNull { half ->
            group(points, half / 2.0).none { cluster -> cluster.indices.size == points.size }
        } ?: (DETAIL_ZOOM * 2)
        return max(zoom + 0.55, splitHalf / 2.0 + 0.12).coerceAtMost(19.0)
    }

    fun group(points: List<LatLng>, zoom: Int, keepVisible: Int = -1): List<Cluster> =
        group(points, zoom.toDouble(), keepVisible)

    fun group(points: List<LatLng>, zoom: Double, keepVisible: Int = -1): List<Cluster> {
        if (zoom >= DETAIL_ZOOM.toDouble() || points.size < 2) return emptyList()
        val pixels = 512.0 * 2.0.pow(zoom.coerceAtLeast(0.0))
        val radius = 42.0 / pixels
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
