package app.kite

import android.content.Context
import app.kite.core.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import kotlin.math.roundToInt

/**
 * Compact persistent disk + memory LRU cache for ambient Google Maps POIs.
 * Stores only lightweight pin attributes (no 24 photo URLs / hours / reviews) without double JSON
 * encoding, preventing OOM spikes and file-write races when panning through dense cities.
 */
internal object AmbientPlacesCache {
    private const val FILE_NAME = "ambient_google_places_v3.json"
    private const val MAX_CELLS = 24
    private const val MAX_PLACES_PER_CELL = 160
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
    private val fileLock = Any()
    private var loaded = false
    private val entries = object : LinkedHashMap<String, Entry>(MAX_CELLS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_CELLS
    }

    fun zoomBucket(zoom: Double): Int = (zoom / 1.8).roundToInt()

    private fun cellKey(center: LatLng, zoomBucket: Int): String {
        val rLat = (center.lat * 75.0).roundToInt()
        val rLng = (center.lng * 75.0).roundToInt()
        return "$rLat:$rLng:$zoomBucket"
    }

    private fun toSlimMap(p: Place): Map<String, Any> = buildMap {
        put("id", p.id)
        put("n", p.name)
        put("la", p.location.lat)
        put("ln", p.location.lng)
        p.category?.let { put("c", it) }
        p.rating?.takeIf { it.isFinite() }?.let { put("r", it) }
        p.reviewCount?.let { put("rc", it) }
        p.featureId?.let { put("fid", it) }
        p.placeId?.let { put("pid", it) }
        if (p.fuelStation) put("fs", true)
        p.fuelPrice?.let { put("fp", it) }
    }

    private fun fromSlimMap(m: Map<String, Any?>): Place? {
        val id = m["id"] as? String ?: return null
        val name = m["n"] as? String ?: return null
        val lat = (m["la"] as? Number)?.toDouble() ?: return null
        val lng = (m["ln"] as? Number)?.toDouble() ?: return null
        val loc = LatLng(lat, lng)
        if (!loc.isWebMercatorCoordinate()) return null
        return Place(
            id = id,
            name = name,
            location = loc,
            source = "google",
            category = m["c"] as? String,
            rating = (m["r"] as? Number)?.toDouble()?.takeIf { it.isFinite() },
            reviewCount = (m["rc"] as? Number)?.toInt(),
            featureId = m["fid"] as? String,
            placeId = m["pid"] as? String,
            fuelStation = m["fs"] == true,
            fuelPrice = m["fp"] as? String,
        )
    }

    fun preload(context: Context) {
        synchronized(lock) { ensureLoaded(context) }
    }

    fun allPlaces(context: Context): List<Place> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            ensureLoaded(context)
            return entries.values
                .filter { now - it.savedAt <= MAX_AGE_MS }
                .flatMap { it.places }
        }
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
                val lat = (m["lat"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: continue
                val lng = (m["lng"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: continue
                val zb = (m["zb"] as? Number)?.toInt() ?: 12
                val sp = (m["sp"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: 3_800.0
                val savedAt = (m["at"] as? Number)?.toLong() ?: continue
                if (now - savedAt > MAX_AGE_MS) continue
                val freshFuel = now - savedAt <= FRESH_MS
                val places = (m["p"] as? List<*>)?.mapNotNull {
                    it.asMap()?.let(::fromSlimMap)?.let { p -> if (freshFuel) p else p.copy(fuelPrice = null) }
                }.orEmpty()
                if (places.isNotEmpty()) entries[key] = Entry(lat, lng, zb, sp, savedAt, places)
            }
        }
    }

    fun lookup(context: Context, center: LatLng, zoomBucket: Int, maxDistanceMeters: Double): Hit? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            ensureLoaded(context)
            val nearby = entries.values.mapNotNull { entry ->
                if (now - entry.savedAt > MAX_AGE_MS) return@mapNotNull null
                val distance = LatLng(entry.lat, entry.lng).distanceTo(center)
                val cellRadius = entry.spanM * 0.45
                val compatible = kotlin.math.abs(entry.zoomBucket - zoomBucket) <= 1
                entry.takeIf { compatible && distance <= maxOf(maxDistanceMeters, cellRadius) }?.let { it to distance }
            }.sortedBy { it.second }.take(4)
            val (closest, distance) = nearby.firstOrNull() ?: return null
            val covered = now - closest.savedAt <= FRESH_MS && distance <= closest.spanM * 0.18
            return Hit(nearby.flatMap { it.first.places }.distinctBy(Place::id), fresh = covered)
        }
    }

    fun put(context: Context, center: LatLng, zoomBucket: Int, places: List<Place>, spanM: Double = 3_800.0) {
        if (places.isEmpty()) return
        val key = cellKey(center, zoomBucket)
        val now = System.currentTimeMillis()
        val trimmed = places.asSequence().filter { it.location.isWebMercatorCoordinate() }.take(MAX_PLACES_PER_CELL).toList()
        if (trimmed.isEmpty()) return
        val snapshot: List<Map<String, Any>> = runCatching {
            synchronized(lock) {
                ensureLoaded(context)
                entries[key] = Entry(center.lat, center.lng, zoomBucket, spanM, now, trimmed)
                entries.entries.map { (k, v) ->
                    mapOf(
                        "k" to k,
                        "lat" to v.lat,
                        "lng" to v.lng,
                        "zb" to v.zoomBucket,
                        "sp" to v.spanM,
                        "at" to v.savedAt,
                        "p" to v.places.map(::toSlimMap),
                    )
                }
            }
        }.getOrNull() ?: return
        synchronized(fileLock) {
            runCatching {
                val file = File(context.cacheDir, FILE_NAME)
                val tmp = File(context.cacheDir, "$FILE_NAME.tmp")
                tmp.writeText(Json.write(snapshot))
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    /** Silently prefetches Google POIs around a target location (e.g., chosen destination or search target). */
    suspend fun prefetch(context: Context, target: LatLng, spanM: Double = 3_600.0) {
        val zoomBucket = zoomBucket(14.5)
        if (lookup(context, target, zoomBucket, 600.0)?.fresh == true) return
        val terms = listOf("places", "restaurants", "coffee", "shops")
        val found = coroutineScope {
            terms.map { term ->
                async {
                    runCatching { GoogleClient.shared.searchAmbient(term, target, spanM, pageSize = 50) }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        if (found.isNotEmpty()) {
            val merged = AmbientPlaces.merge(emptyList(), found, target, spanM * 0.9, MAX_PLACES_PER_CELL)
            put(context, target, zoomBucket, merged, spanM)
        }
    }
}
