package app.kite

import android.content.Context
import app.kite.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * High-speed spatial tile cache (RAM + debounced persistent disk) for ambient Google Maps POIs.
 * Uses deterministic Slippy-style spatial tiles (z13 / z14) so panning never cancels or invalidates
 * neighboring areas, supports 0 ms synchronous RAM lookups during drag/fling, and writes disk
 * snapshots asynchronously without stalling the UI or network pipeline.
 */
internal object AmbientPlacesCache {
    private const val FILE_NAME = "ambient_google_places_v4.json"
    private const val MAX_CELLS = 360
    private const val MAX_PLACES_PER_CELL = 220
    private const val FRESH_MS = 60 * 60_000L
    private const val FUEL_FRESH_MS = 12 * 60_000L
    private const val MAX_AGE_MS = 36 * 60 * 60_000L

    data class Hit(
        val places: List<Place>,
        val fresh: Boolean,
        val hasSecondary: Boolean = false,
        val localPrimary: Boolean = false,
    )

    private data class Entry(
        val lat: Double,
        val lng: Double,
        val zoomBucket: Int,
        val spanM: Double,
        val savedAt: Long,
        val places: List<Place>,
        val hasSecondary: Boolean = false,
    )

    private val lock = Any()
    private val fileLock = Any()
    private val diskScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var flushJob: Job? = null
    private var loaded = false
    private val entries = object : LinkedHashMap<String, Entry>(MAX_CELLS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_CELLS
    }

    fun zoomBucket(zoom: Double): Int = if (zoom >= 13.8) 14 else 13

    fun tileCoords(center: LatLng, zoomTile: Int): Pair<Int, Int> {
        val n = 1 shl zoomTile
        val latRad = Math.toRadians(center.lat.coerceIn(-85.0, 85.0))
        val x = floor((center.lng + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
        val y = floor((1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
        return x to y
    }

    fun tileKey(center: LatLng, zoomTile: Int): String {
        val (x, y) = tileCoords(center, zoomTile)
        return "$zoomTile:$x:$y"
    }

    fun tileCenter(zoomTile: Int, x: Int, y: Int): LatLng {
        val n = (1 shl zoomTile).toDouble()
        val lng = (x + 0.5) / n * 360.0 - 180.0
        val latRad = kotlin.math.atan(kotlin.math.sinh(PI * (1.0 - 2.0 * (y + 0.5) / n)))
        return LatLng(Math.toDegrees(latRad), lng)
    }

    private fun cellKey(center: LatLng, zoomBucket: Int): String {
        val zt = if (zoomBucket >= 14) 14 else 13
        return tileKey(center, zt)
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
                val zb = (m["zb"] as? Number)?.toInt() ?: 13
                val sp = (m["sp"] as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: 3_800.0
                val savedAt = (m["at"] as? Number)?.toLong() ?: continue
                val hasSec = m["sec"] == true
                if (now - savedAt > MAX_AGE_MS) continue
                val freshFuel = now - savedAt <= FUEL_FRESH_MS
                val places = (m["p"] as? List<*>)?.mapNotNull {
                    it.asMap()?.let(::fromSlimMap)?.let { p -> if (freshFuel) p else p.copy(fuelPrice = null) }
                }.orEmpty()
                entries[key] = Entry(lat, lng, zb, sp, savedAt, places, hasSec)
            }
        }
    }

    /**
     * Zero-latency synchronous RAM lookup (safe on Main thread once [preload] has run in KiteApp).
     * Aggregates all cached places from nearby tiles regardless of zoom bucket so zooming across
     * z14.5 never blanks the map.
     */
    fun lookupSync(
        context: Context,
        center: LatLng,
        zoomBucket: Int,
        maxDistanceMeters: Double,
        needSecondary: Boolean = false,
    ): Hit? {
        val now = System.currentTimeMillis()
        val exactKey = cellKey(center, zoomBucket)
        synchronized(lock) {
            if (!loaded) ensureLoaded(context)
            val exact = entries[exactKey]?.takeIf { now - it.savedAt <= MAX_AGE_MS && it.places.isNotEmpty() }
            val nearby = entries.values.mapNotNull { entry ->
                if (now - entry.savedAt > MAX_AGE_MS || entry.places.isEmpty()) return@mapNotNull null
                val distance = LatLng(entry.lat, entry.lng).distanceTo(center)
                val cellRadius = maxOf(entry.spanM * 0.72, maxDistanceMeters)
                entry.takeIf { distance <= cellRadius }?.let { it to distance }
            }.sortedBy { it.second }.take(12)
            if (nearby.isEmpty() && exact == null) return null
            // Freshness requires a SAME-zoomBucket entry genuinely close to the current center
            // (never a 4km-away neighboring town's z13 entry or opposite tile corner!).
            val sameBucketClosest = nearby.firstOrNull { it.first.zoomBucket == zoomBucket }
            val exactClose = exact?.takeIf { LatLng(it.lat, it.lng).distanceTo(center) <= minOf(it.spanM * 0.34, 1_250.0) }
            val freshAnchor = exactClose ?: sameBucketClosest?.takeIf { (e, d) ->
                d <= minOf(e.spanM * 0.32, 1_250.0)
            }?.first
            val isFreshTime = freshAnchor != null && (now - freshAnchor.savedAt <= FRESH_MS)
            val hasSec = freshAnchor?.hasSecondary == true
            val localPrimary = isFreshTime && freshAnchor.places.isNotEmpty()
            val covered = isFreshTime && (!needSecondary || hasSec)
            val merged = buildList {
                if (exact != null) addAll(exact.places)
                for ((e, _) in nearby) {
                    if (e !== exact) addAll(e.places)
                }
            }.distinctBy(Place::id)
            return Hit(merged, fresh = covered, hasSecondary = hasSec, localPrimary = localPrimary)
        }
    }

    fun lookup(context: Context, center: LatLng, zoomBucket: Int, maxDistanceMeters: Double): Hit? =
        lookupSync(context, center, zoomBucket, maxDistanceMeters, needSecondary = false)

    fun put(
        context: Context,
        center: LatLng,
        zoomBucket: Int,
        places: List<Place>,
        spanM: Double = 3_800.0,
        hasSecondary: Boolean = false,
    ) {
        // NEVER cache empty results — transient network/429 failures must be retried on next pan!
        val trimmed = places.asSequence().filter { it.location.isWebMercatorCoordinate() }.take(MAX_PLACES_PER_CELL).toList()
        if (trimmed.isEmpty()) return
        val key = cellKey(center, zoomBucket)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (!loaded) ensureLoaded(context)
            val existing = entries[key]
            val mergedPlaces = if (existing != null && now - existing.savedAt <= MAX_AGE_MS) {
                (trimmed + existing.places).distinctBy(Place::id).take(MAX_PLACES_PER_CELL)
            } else trimmed
            val mergedSec = hasSecondary || (existing?.hasSecondary == true && now - existing.savedAt <= FRESH_MS)
            entries[key] = Entry(center.lat, center.lng, zoomBucket, spanM, now, mergedPlaces, mergedSec)
        }
        scheduleDiskFlush(context.applicationContext)
    }

    private fun scheduleDiskFlush(appCtx: Context) {
        flushJob?.cancel()
        flushJob = diskScope.launch {
            delay(2_500L)
            flushToDiskNow(appCtx)
        }
    }

    private fun flushToDiskNow(appCtx: Context) {
        val snapshot: List<Map<String, Any>> = runCatching {
            synchronized(lock) {
                entries.entries.map { (k, v) ->
                    mapOf(
                        "k" to k,
                        "lat" to v.lat,
                        "lng" to v.lng,
                        "zb" to v.zoomBucket,
                        "sp" to v.spanM,
                        "at" to v.savedAt,
                        "sec" to v.hasSecondary,
                        "p" to v.places.map(::toSlimMap),
                    )
                }
            }
        }.getOrNull() ?: return
        synchronized(fileLock) {
            runCatching {
                val file = File(appCtx.cacheDir, FILE_NAME)
                val tmp = File(appCtx.cacheDir, "$FILE_NAME.tmp")
                tmp.writeText(Json.write(snapshot))
                if (!tmp.renameTo(file)) {
                    file.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    /** Silently prefetches Google POIs around a target location (e.g., chosen destination or search target). */
    suspend fun prefetch(
        context: Context,
        target: LatLng,
        spanM: Double = 3_600.0,
        zoomBucket: Int = 14,
        gate: Semaphore? = null,
    ) {
        if (lookupSync(context, target, zoomBucket, 600.0)?.fresh == true) return
        val terms = listOf("places", "restaurants", "coffee", "shops")
        val found = coroutineScope {
            terms.map { term ->
                async {
                    runCatching {
                        if (gate != null) gate.withPermit { GoogleClient.shared.searchAmbient(term, target, spanM, pageSize = 45) }
                        else GoogleClient.shared.searchAmbient(term, target, spanM, pageSize = 45)
                    }.getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
        }
        if (found.isNotEmpty()) {
            val merged = AmbientPlaces.merge(emptyList(), found, target, spanM * 0.9, MAX_PLACES_PER_CELL)
            put(context, target, zoomBucket, merged, spanM, hasSecondary = false)
        }
    }
}
