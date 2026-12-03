package app.kite

import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.Valhalla
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.kite.core.Geo
import app.kite.core.Http
import app.kite.core.LatLng
import app.kite.core.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import kotlin.math.*

/** Samples the same open elevation tiles as the 3D terrain. */
object ElevationProfile {
    private data class Tile(val x: Int, val y: Int)
    private data class Pixel(val tile: Tile, val x: Int, val y: Int)
    private val client = Http.client(8)

    data class Result(val heights: List<Double>) {
        private val slopes = heights.zipWithNext { a, b -> b - a }
        val ascent: Double = slopes.filter { it > 0 }.sum()
        val descent: Double = -slopes.filter { it < 0 }.sum()
        val min: Double = heights.min()
        val max: Double = heights.max()

        fun height(fraction: Float): Double {
            val position = fraction.coerceIn(0f, 1f) * heights.lastIndex
            val index = position.toInt()
            val next = (index + 1).coerceAtMost(heights.lastIndex)
            return heights[index] + (heights[next] - heights[index]) * (position - index)
        }

        fun grade(fraction: Float, distance: Double): Int {
            if (distance <= 0.0 || heights.size < 2) return 0
            val radius = max(1.0 / heights.lastIndex, 12.0 / distance).toFloat()
            val start = (fraction - radius).coerceAtLeast(0f)
            val end = (fraction + radius).coerceAtMost(1f)
            return (100.0 * (height(end) - height(start)) / ((end - start) * distance)).roundToInt()
        }
    }

    suspend fun sample(route: Route): Result? = withContext(Dispatchers.Default) {
        if (route.polyline.size < 2) return@withContext null
        val cum = Geo.cumulative(route.polyline)
        val length = cum.last()
        if (length <= 0) return@withContext null
        val zoom = if (length > 35_000) 10 else 12
        val count = (length / 35).roundToInt().coerceIn(48, 180)
        val values = samplePoints((0..count).map { Geo.point(route.polyline, length * it / count, cum) }, zoom)
        if (values.any { it == null }) return@withContext null
        val heights = values.filterNotNull()
        Result(heights.indices.map { i ->
            if (i == 0 || i == heights.lastIndex) heights[i] else (heights[i - 1] + 2 * heights[i] + heights[i + 1]) / 4
        })
    }

    private val terrainTiles by lazy {
        object : android.util.LruCache<String, ByteArray>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: ByteArray) = value.size
        }
    }

    internal suspend fun samplePoints(points: List<LatLng>, zoom: Int, tileTimeout: Long? = null): List<Double?> =
        withContext(Dispatchers.Default) {
            val pixels = points.map { pixel(it, zoom) }
            val groups = pixels.indices.groupBy { pixels[it].tile }
            val heights = arrayOfNulls<Double>(pixels.size)
            val gate = kotlinx.coroutines.sync.Semaphore(6)
            coroutineScope {
                groups.entries.map { (tile, indices) ->
                    async {
                        gate.withPermit {
                            val key = "$zoom/${tile.x}/${tile.y}"
                            suspend fun fetch() = Http.getOrNull(
                                "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$key.png", client = client,
                            )?.takeIf { it.ok }?.body
                            val content = terrainTiles.get(key) ?: (
                                if (tileTimeout == null) fetch() else kotlinx.coroutines.withTimeoutOrNull(tileTimeout) { fetch() }
                            )?.also { terrainTiles.put(key, it) } ?: return@withPermit
                            val bitmap = BitmapFactory.decodeByteArray(content, 0, content.size) ?: return@withPermit
                            try {
                                for (i in indices) {
                                    val p = pixels[i]
                                    val rgb = bitmap.getPixel(p.x.coerceAtMost(bitmap.width - 1), p.y.coerceAtMost(bitmap.height - 1))
                                    heights[i] = (rgb shr 16 and 255) * 256.0 + (rgb shr 8 and 255) +
                                        (rgb and 255) / 256.0 - 32768.0
                                }
                            } finally { bitmap.recycle() }
                        }
                    }
                }.awaitAll()
            }
            heights.toList()
        }

    private fun pixel(at: LatLng, zoom: Int): Pixel {
        val world = 256 shl zoom
        val lat = at.lat.coerceIn(-85.05112878, 85.05112878) * PI / 180
        val x = floor((at.lng + 180.0) / 360.0 * world).toInt().mod(world)
        val y = floor((1.0 - asinh(tan(lat)) / PI) * world / 2).toInt().coerceIn(0, world - 1)
        return Pixel(Tile(x / 256, y / 256), x % 256, y % 256)
    }
}

internal const val PREFETCH_SURFACE_METERS = 32_000.0

class RouteProfiles(private val scope: CoroutineScope) {
    class Entry {
        var elevation by mutableStateOf<ElevationProfile.Result?>(null)
        var elevationDone by mutableStateOf(false)
        var surfaces by mutableStateOf<List<Valhalla.PathSection>?>(null)
        var pathTypes by mutableStateOf(emptyList<Valhalla.PathSection>())
        var fullSurface by mutableStateOf(false)
        var loadingSurface by mutableStateOf(false)
    }

    private val entries = mutableStateMapOf<String, Entry>()
    operator fun get(route: Route): Entry? = entries[route.id]

    fun load(route: Route, entireSurface: Boolean = false) {
        val existing = entries[route.id]
        val entry = existing ?: Entry().also {
            if (entries.size >= 5) entries.remove(entries.keys.first())
            entries[route.id] = it
        }
        if (existing == null) scope.launch {
            entry.elevation = try {
                ElevationProfile.sample(route)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            entry.elevationDone = true
        }
        if (entry.loadingSurface || entry.fullSurface || !entireSurface && entry.surfaces != null) return
        entry.loadingSurface = true
        scope.launch {
            val max = if (entireSurface) Double.POSITIVE_INFINITY else PREFETCH_SURFACE_METERS
            try {
                val sections = Valhalla.pathSections(route, max)
                entry.pathTypes = sections.filter { it.type != null || it.roadClass != null }
                entry.surfaces = sections.fold(mutableListOf<Valhalla.PathSection>()) { merged, raw ->
                    val category = when (raw.surface) {
                        "paved_smooth" -> "Smooth pavement"
                        "paved" -> "Pavement"
                        "paved_rough" -> "Rough pavement"
                        "compacted", "gravel" -> "Gravel and compacted"
                        "dirt", "path", "grass" -> "Natural surface"
                        else -> null
                    }
                    val previous = merged.lastOrNull()
                    if (category != null && previous?.surface == category && raw.from - previous.to < 2.0) {
                        merged[merged.lastIndex] = previous.copy(to = raw.to)
                    } else if (category != null) {
                        merged += raw.copy(surface = category, type = null, roadClass = null)
                    }
                    merged
                }
                entry.fullSurface = entireSurface || route.distanceMeters <= PREFETCH_SURFACE_METERS
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (entry.surfaces == null) entry.surfaces = emptyList()
            } finally {
                entry.loadingSurface = false
            }
        }
    }
}
