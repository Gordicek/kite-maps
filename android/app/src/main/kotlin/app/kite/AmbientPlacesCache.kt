package app.kite

import android.content.Context
import app.kite.core.Json
import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.core.asMap
import app.kite.core.asMaps
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import kotlin.math.roundToInt

/**
 * Persistent disk + memory LRU cache for ambient Google Maps POIs so revisiting areas or
 * arriving at a prefetched destination paints place icons in ~0 ms.
 */
internal object AmbientPlacesCache {
    private const val FILE_NAME = "ambient_google_places_v2.json"
    private const val MAX_CELLS = 64
    private const val FRESH_MS = 12 * 60_000L
    private const val MAX_AGE_MS = 24 * 60 * 60_000L

    data class Hit(val places: List<Place>, val fresh: Boolean)

    private data class Entry(
        val lat: Double,
        val lng: Double,
        val zoomBucket: Int,
        val spanM: Double,
        val savedAt: Long,
        val places: List<Place>,
    )

    private val lock = Any()
    private var loaded = false
    private val entries = object : LinkedHashMap<String, Entry>(MAX_CELLS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_CELLS
    }

    private fun cellKey(center: LatLng, zoomBucket: Int): String {
        val rLat = (center.lat * 75.0).roundToInt()
        val rLng = (center.lng * 75.0).roundToInt()
        return "$rLat:$rLng:$zoomBucket"
    }

    fun preload(context: Context) {
        synchronized(lock) { ensureLoaded(context) }
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val file = File(context.cacheDir, FILE_NAME)
        if (!file.exists()) return
        runCatching {
            val now = System.currentTimeMillis()
            val list = Json.parse(file.readText()).asMaps().orEmpty()
            for (raw in list) {
                val m = raw.asMap() ?: continue
                val key = m["k"] as? String ?: continue
                val lat = (m["lat"] as? Number)?.toDouble() ?: continue
                val lng = (m["lng"] as? Number)?.toDouble() ?: continue
                val zb = (m["zb"] as? Number)?.toInt() ?: 12
                val sp = (m["sp"] as? Number)?.toDouble() ?: 3_800.0
                val savedAt = (m["at"] as? Number)?.toLong() ?: continue
                if (now - savedAt > MAX_AGE_MS) continue
                val encoded = m["p"] as? String ?: continue
                val places = PlaceCodec.decodeList(encoded)
                if (places.isNotEmpty()) entries[key] = Entry(lat, lng, zb, sp, savedAt, places)
            }
        }
    }

    fun lookup(context: Context, center: LatLng, zoomBucket: Int, maxDistanceMeters: Double): Hit? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            ensureLoaded(context)
            // Span-aware matching: any cached cell whose fetched span comfortably covers [center]
            // hits immediately even if the user arrived at a closer street zoom.
            val best = entries.values
                .filter { entry ->
                    if (now - entry.savedAt > MAX_AGE_MS) return@filter false
                    val dist = LatLng(entry.lat, entry.lng).distanceTo(center)
                    val spanRadius = entry.spanM * 0.45
                    val covers = dist <= maxOf(maxDistanceMeters, spanRadius)
                    val zoomOk = kotlin.math.abs(entry.zoomBucket - zoomBucket) <= 2 || dist <= spanRadius * 0.75
                    covers && zoomOk
                }
                .minByOrNull { LatLng(it.lat, it.lng).distanceTo(center) }
                ?: return null
            return Hit(best.places, fresh = (now - best.savedAt) <= FRESH_MS)
        }
    }

    fun put(context: Context, center: LatLng, zoomBucket: Int, places: List<Place>, spanM: Double = 3_800.0) {
        if (places.isEmpty()) return
        val key = cellKey(center, zoomBucket)
        val now = System.currentTimeMillis()
        val snapshot: List<Map<String, Any>>
        synchronized(lock) {
            ensureLoaded(context)
            entries[key] = Entry(center.lat, center.lng, zoomBucket, spanM, now, places.take(200))
            snapshot = entries.entries.map { (k, v) ->
                mapOf(
                    "k" to k,
                    "lat" to v.lat,
                    "lng" to v.lng,
                    "zb" to v.zoomBucket,
                    "sp" to v.spanM,
                    "at" to v.savedAt,
                    "p" to PlaceCodec.encodeList(v.places),
                )
            }
        }
        runCatching {
            val file = File(context.cacheDir, FILE_NAME)
            val tmp = File(context.cacheDir, "$FILE_NAME.tmp")
            tmp.writeText(Json.write(snapshot))
            tmp.renameTo(file)
        }
    }

    /** Quietly warms the main Google POI icons around [center] in parallel into the disk cache. */
    suspend fun prefetch(context: Context, center: LatLng) {
        if (AppSettings.noGoogle || !AppSettings.googleMapPlaces) return
        val zoomBucket = 13
        val span = 3_800.0
        if (lookup(context, center, zoomBucket, maxDistanceMeters = 1_100.0)?.fresh == true) return
        val terms = listOf("places", "restaurants", "coffee", "shops")
        val collected = coroutineScope {
            terms.map { term ->
                async {
                    runCatching {
                        app.kite.core.GoogleClient.shared.searchAmbient(term, center, span, pageSize = 60)
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        if (collected.isNotEmpty()) {
            val merged = AmbientPlaces.merge(emptyList(), collected, center, 3_600.0, 200)
            put(context, center, zoomBucket, merged, span)
        }
    }
}
