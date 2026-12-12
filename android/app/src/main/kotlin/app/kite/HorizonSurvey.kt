package app.kite

import android.util.AtomicFile
import app.kite.core.Geo
import app.kite.core.HorizonPeaks
import app.kite.core.Json
import app.kite.core.LatLng
import app.kite.core.asMaps
import app.kite.core.long
import app.kite.core.num
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Terrain and named summits load independently. A camera turn only reprojects them. */
internal class HorizonSurvey {
    data class Ridge(val bearing: Double, val angle: Double?)
    data class Terrain(val ground: Double, val ridge: List<Ridge>, val rays: List<List<Pair<Double, Double?>>>) {
        fun foreground(bearing: Double, distance: Double): List<Pair<Double, Double?>> =
            rays[(bearing / STEP).roundToInt().mod(rays.size)].takeWhile { it.first < distance * .84 }
    }

    private data class CachedTerrain(val at: LatLng, val terrain: Terrain)
    private var last: CachedTerrain? = null

    suspend fun terrain(at: LatLng): Terrain? {
        last?.takeIf { it.at.distanceTo(at) < 100 }?.let { return it.terrain }
        val terrain = withContext(Dispatchers.Default) {
            val distances = listOf(180.0, 360.0, 620.0, 950.0, 1450.0, 2150.0, 3200.0, 4800.0,
                6800.0, 9500.0, 13200.0, 18100.0, 24400.0, 31500.0, 38600.0, 45000.0)
            val directionCount = 360 / STEP
            val points = listOf(at) + (0 until directionCount).flatMap { direction ->
                distances.map { distance -> Geo.destination(at, (direction * STEP).toDouble(), distance) }
            }
            val heights = ElevationProfile.samplePoints(points, zoom = 9, tileTimeout = 3_200)
            val ground = heights.firstOrNull()?.plus(1.7) ?: return@withContext null
            val rays = (0 until directionCount).map { ray ->
                distances.zip(heights.subList(1 + ray * distances.size, 1 + (ray + 1) * distances.size))
            }
            val outline = rays.mapIndexed { i, samples ->
                Ridge((i * STEP).toDouble(), samples.mapNotNull { (distance, height) ->
                    height?.let { HorizonPeaks.angle(ground, it, distance) }
                }.maxOrNull())
            }
            Terrain(ground, outline, rays)
        }
        if (terrain != null) last = CachedTerrain(at, terrain)
        return terrain
    }

    suspend fun summits(
        at: LatLng, locale: String, onNearby: (List<HorizonPeaks.Summit>) -> Unit,
    ): List<HorizonPeaks.Summit>? = withContext(Dispatchers.IO) {
        val cached = readSummits(at, locale)
        if (cached?.fresh == true) return@withContext cached.summits
        if (cached != null) withContext(Dispatchers.Main) { onNearby(cached.summits) }
        val found = HorizonPeaks.find(at, locale) { close ->
            withContext(Dispatchers.Main) { onNearby(close) }
        }
        if (!found.isNullOrEmpty()) saveSummits(at, locale, found)
        found?.takeIf { it.isNotEmpty() } ?: cached?.summits ?: found
    }

    fun landmarks(at: LatLng, terrain: Terrain?, summits: List<HorizonPeaks.Summit>): List<HorizonPeaks.Landmark> =
        summits.mapNotNull { summit ->
            val distance = at.distanceTo(summit.at)
            if (distance < 120 || distance > HorizonPeaks.RANGE_METERS) return@mapNotNull null
            val bearing = Geo.bearing(at, summit.at)
            val foreground = terrain?.foreground(bearing, distance).orEmpty()
            if (foreground.isEmpty() || foreground.count { it.second != null } < foreground.size * .8) return@mapNotNull null
            HorizonPeaks.landmark(at, terrain?.ground, summit, foreground)
        }

    private data class CachedSummits(val fresh: Boolean, val summits: List<HorizonPeaks.Summit>)
    private val cacheFile get() = AtomicFile(File(KiteApp.app.cacheDir, "horizon-summits.json"))

    private fun readSummits(at: LatLng, locale: String): CachedSummits? = runCatching {
        val data = Json.obj(cacheFile.readFully()) ?: return null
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
            val file = cacheFile
            val stream = file.startWrite()
            try {
                stream.write(Json.write(payload).toByteArray())
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
        }
    }

    private companion object { const val STEP = 3 }
}
