package app.kite

import app.kite.core.Geo
import app.kite.core.HorizonPeaks
import app.kite.core.LatLng
import app.kite.core.Json
import app.kite.core.asMaps
import app.kite.core.long
import app.kite.core.num
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps terrain work off the UI thread and independent of the compass sample rate. */
internal class HorizonSurvey {
    private data class Cache(val at: LatLng, val locale: String, val values: List<HorizonPeaks.Landmark>)
    private var last: Cache? = null

    suspend fun load(at: LatLng, locale: String): List<HorizonPeaks.Landmark>? {
        last?.takeIf { it.locale == locale && it.at.distanceTo(at) < 400 }?.let { return it.values }
        val values = withContext(Dispatchers.Default) {
            val nearby = readSummits(at, locale)
            val fresh = if (nearby?.fresh == true) null else HorizonPeaks.find(at, locale)
            val summits = fresh?.takeIf { it.isNotEmpty() } ?: nearby?.summits ?: fresh ?: return@withContext null
            if (!fresh.isNullOrEmpty()) saveSummits(at, locale, fresh)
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
    private data class CachedSummits(val fresh: Boolean, val summits: List<HorizonPeaks.Summit>)
    private val cacheFile get() = File(KiteApp.app.cacheDir, "horizon-summits.json")

    private fun readSummits(at: LatLng, locale: String): CachedSummits? = runCatching {
        if (!cacheFile.exists()) return null
        val data = Json.obj(cacheFile.readBytes()) ?: return null
        if (data["locale"] != locale) return null
        val source = LatLng(data["lat"].num() ?: return null, data["lng"].num() ?: return null)
        if (source.distanceTo(at) > 2500) return null
        val age = System.currentTimeMillis() - (data["time"].long() ?: return null)
        if (age !in 0..30L * 24 * 60 * 60 * 1000) return null
        val summits = data["summits"].asMaps().orEmpty().mapNotNull { item ->
            val id = item["id"].long() ?: return@mapNotNull null
            val name = item["name"] as? String ?: return@mapNotNull null
            val position = LatLng(item["lat"].num() ?: return@mapNotNull null, item["lng"].num() ?: return@mapNotNull null)
            HorizonPeaks.Summit(id, name, position, item["ele"].num())
        }
        CachedSummits(age < 24L * 60 * 60 * 1000, summits)
    }.getOrNull()

    private fun saveSummits(at: LatLng, locale: String, summits: List<HorizonPeaks.Summit>) {
        runCatching {
            val payload = mapOf("locale" to locale, "lat" to at.lat, "lng" to at.lng, "time" to System.currentTimeMillis(),
                "summits" to summits.map { mapOf("id" to it.id, "name" to it.name, "lat" to it.at.lat,
                    "lng" to it.at.lng, "ele" to it.elevation) })
            cacheFile.writeText(Json.write(payload))
        }
    }

}
