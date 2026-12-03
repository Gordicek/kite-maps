package app.kite

import app.kite.core.Geo
import app.kite.core.HorizonPeaks
import app.kite.core.LatLng
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps terrain work off the UI thread and independent of the compass sample rate. */
internal class HorizonSurvey {
    private data class Cache(val at: LatLng, val locale: String, val values: List<HorizonPeaks.Landmark>)
    private var last: Cache? = null

    suspend fun load(at: LatLng, locale: String): List<HorizonPeaks.Landmark>? {
        last?.takeIf { it.locale == locale && it.at.distanceTo(at) < 400 }?.let { return it.values }
        val values = withContext(Dispatchers.Default) {
            val summits = HorizonPeaks.find(at, locale) ?: return@withContext null
            val bySector = summits.filter { it.at.distanceTo(at) in 120.0..HorizonPeaks.RANGE_METERS.toDouble() }
                .groupBy { (Geo.bearing(at, it.at) / 15).toInt() }
                .values.flatMap { sector ->
                    sector.map { it to at.distanceTo(it.at) }.sortedBy { it.second }.take(3).map { it.first } +
                        sector.sortedByDescending {
                            val height = it.elevation ?: 0.0
                            height / at.distanceTo(it.at).coerceAtLeast(120.0)
                        }.take(3)
                }.distinctBy { it.id }
            if (bySector.isEmpty()) return@withContext emptyList()
            val stations = listOf(0.10, 0.20, 0.30, 0.42, 0.54, 0.66, 0.78, 0.90)
            val samples = listOf(at) + bySector.flatMap { summit ->
                val distance = at.distanceTo(summit.at)
                val ray = listOf(at, summit.at)
                stations.map { fraction -> Geo.point(ray, distance * fraction) } + summit.at
            }
            val heights = ElevationProfile.samplePoints(samples, zoom = 10)
            val ground = heights.firstOrNull()?.plus(1.7)
            bySector.mapIndexed { index, summit ->
                val offset = 1 + index * (stations.size + 1)
                val height = summit.elevation ?: heights[offset + stations.size]
                val distance = at.distanceTo(summit.at)
                val terrain = stations.mapIndexed { i, fraction -> distance * fraction to heights[offset + i] }
                HorizonPeaks.landmark(at, ground, summit.copy(elevation = height), terrain)
            }
        }
        if (values != null) last = Cache(at, locale, values)
        return values
    }
}
