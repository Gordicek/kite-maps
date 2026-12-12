package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.core.isWebMercatorCoordinate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.math.ln
import kotlin.math.roundToInt

internal object AmbientPlaces {
    /** Stable Web Mercator cells, independent of the camera centre or the order of network batches.
     * Each zoom tier halves the cell width. Adjacent pins stay dots until their cells separate. */
    fun revealTiers(places: List<Place>, scores: DoubleArray): IntArray {
        require(places.size == scores.size)
        val tiers = IntArray(places.size) { 3 }
        val occupied = List(3) { HashSet<Long>() }
        val order = places.indices.sortedWith(compareByDescending<Int> { scores[it] }.thenBy { places[it].id })
        for (index in order) {
            val location = places[index].location
            if (!location.isWebMercatorCoordinate()) continue
            val x = (location.lng + 180.0) / 360.0
            val y = (1 - kotlin.math.asinh(kotlin.math.tan(Math.toRadians(location.lat))) / Math.PI) / 2
            for (tier in 0..2) {
                val count = 131072 shl tier
                val key = ((x * count).toLong() shl 32) or (y * count).toLong()
                if (occupied[tier].add(key)) tiers[index] = minOf(tiers[index], tier)
            }
        }
        return tiers
    }

    fun reviewed(place: Place): Boolean = place.rating != null || (place.reviewCount ?: 0) > 0

    private fun categoryPrior(place: Place): Double {
        val cat = Place.fold(place.category.orEmpty())
        return when {
            listOf("hospital", "nemocnice", "airport", "letiste", "train", "nadrazi", "university", "univerzita",
                "museum", "muzeum", "stadium", "park", "mall", "nakupni", "castle", "hrad", "zamek", "attraction").any(cat::contains) -> 4.4
            listOf("hotel", "bank", "banka", "pharmacy", "lekarna", "supermarket", "grocery", "potraviny",
                "gas", "fuel", "cerpaci", "school", "skola", "post", "posta", "library", "knihovna", "gym", "fitness").any(cat::contains) -> 3.2
            listOf("restaurant", "restaurace", "cafe", "coffee", "kavarna", "bar", "pub", "bakery", "pekarna",
                "fast food", "bistro", "shop", "store", "obchod").any(cat::contains) -> 2.3
            else -> 1.3
        }
    }

    /** Continuous Vela-style prominence score: higher means more important on the map. */
    fun prominence(place: Place): Double {
        val reviews = (place.reviewCount ?: 0).coerceAtLeast(0)
        val rating = (place.rating?.takeIf { it.isFinite() } ?: 3.8).coerceIn(1.0, 5.0)
        val score = ln(reviews + 1.0) * (0.6 + rating / 10.0) + (categoryPrior(place) - 2.2) * 0.9
        return if (score.isFinite()) score else 0.0
    }

    /** Coarse stable rank (0..3) independent of camera position. */
    fun rank(place: Place): Int = when {
        (place.reviewCount ?: 0) >= 150 -> 0
        (place.reviewCount ?: 0) >= 15 -> 1
        reviewed(place) -> 2
        else -> 3
    }

    /** Prominence tier (0 = landmark/major, 1 = popular, 2 = regular, 3 = low) driving POI reveal zoom & icon size. */
    fun prominenceTier(place: Place): Int {
        val score = prominence(place)
        val reviews = place.reviewCount ?: 0
        return when {
            score >= 6.0 || reviews >= 250 -> 0
            score >= 3.6 || reviews >= 40 -> 1
            score >= 1.1 || reviewed(place) -> 2
            else -> 3
        }
    }

    /** Fine sort priority for Mapbox/MapLibre `symbolSortKey` (lower number = higher priority on screen). */
    fun sortKey(place: Place): Int = (1000 - (prominence(place) * 80.0).roundToInt()).coerceIn(0, 1000)

    /** Names (lowercase & folded) of active Google places used to suppress duplicate OSM pins in "Both" mode. */
    fun osmSuppressionNames(places: List<Place>): Set<String> {
        if (places.isEmpty()) return emptySet()
        val names = LinkedHashSet<String>(places.size * 2)
        for (place in places) {
            val raw = place.name.trim().lowercase(java.util.Locale.ROOT)
            if (raw.length >= 2) names += raw
            val folded = Place.fold(place.name)
            if (folded.length >= 2) names += folded
            val short = raw.substringBefore(" - ").substringBefore(" – ").substringBefore(" | ").trim()
            if (short.length >= 3) names += short
        }
        return names
    }

    /** Keep published pins within the buffered area, adding new ones and deduplicating repeated searches in O(N). */
    fun merge(retained: List<Place>, fresh: List<Place>, center: LatLng, radius: Double, capacity: Int): List<Place> {
        val byId = fresh.filter { it.location.isWebMercatorCoordinate() }
            .groupBy { it.id }.mapValues { (_, places) -> places.minBy(::rank) }
        val visible = ArrayList<Place>(capacity)
        val seenIds = HashSet<String>(capacity * 2)
        val byFoldedName = HashMap<String, MutableList<Place>>(capacity * 2)
        fun hasNearbyDuplicate(place: Place, folded: String): Boolean {
            val bucket = byFoldedName[folded] ?: return false
            return bucket.any { it.location.distanceTo(place.location) < 90.0 }
        }
        fun add(place: Place, near: Boolean = place.location.distanceTo(center) <= radius) {
            if (!near || visible.size >= capacity || !place.location.isWebMercatorCoordinate()) return
            if (!seenIds.add(place.id)) return
            val folded = Place.fold(place.name)
            if (hasNearbyDuplicate(place, folded)) return
            visible += place
            byFoldedName.getOrPut(folded) { ArrayList(2) }.add(place)
        }
        // Use 1.55x hysteresis radius for already-visible places so pins near screen edges never abruptly vanish on small pans/zooms.
        val retainRadius = radius * 1.55
        val freshNearby = byId.values.map { it to it.location.distanceTo(center) }
            .filter { it.second <= radius }
            .sortedWith(compareBy<Pair<Place, Double>> { rank(it.first) }.thenBy { it.second }.thenBy { it.first.id })
        val retainedNearby = retained.mapNotNull { old ->
            val distance = old.location.distanceTo(center)
            if (distance > retainRadius) return@mapNotNull null
            val update = byId[old.id]?.takeIf { rank(it) <= rank(old) && it.location.distanceTo(old.location) < 70 }
            (update?.copy(location = old.location) ?: old) to distance
        }.sortedWith(compareBy<Pair<Place, Double>> { rank(it.first) }.thenBy { it.second }.thenBy { it.first.id })

        // Hold already-visible pins rock-steady so new batches enrich the map instead of evicting visible pins,
        // while always reserving room for fresh viewport pins when capacity is tight.
        val retainFraction = if (capacity >= 40) 0.84 else 0.78
        val keepLimit = (capacity * retainFraction).toInt().coerceAtLeast(1)
        for ((place, _) in retainedNearby.take(keepLimit)) add(place, near = true)
        for ((place, _) in freshNearby) add(place, near = true)
        for ((place, _) in retainedNearby) add(place, near = true)
        return visible.sortedWith(compareBy(::rank).thenBy { it.id })
    }

    /** True when two ambient place lists render identically on the map (prevents redundant GPU GeoJSON re-tiles/flicker). */
    fun sameVisualSet(a: List<Place>, b: List<Place>): Boolean {
        if (a === b) return true
        if (a.size != b.size) return false
        for (i in a.indices) {
            val pa = a[i]
            val pb = b[i]
            if (pa.id != pb.id || pa.name != pb.name || pa.category != pb.category ||
                pa.fuelPrice != pb.fuelPrice || reviewed(pa) != reviewed(pb) ||
                pa.location.lat != pb.location.lat || pa.location.lng != pb.location.lng
            ) return false
        }
        return true
    }

    /** Vela symbolSortKey ordering: higher prominence sorts first (lower key), index breaks ties stably. */
    fun velaSortKey(prominence: Double, index: Int): Double =
        (10.0 - prominence.coerceIn(0.0, 8.0)) * 1000.0 + index

    /**
     * Runs [tasks] concurrently and coalesces fast arrivals within [coalesceWindowMs] after the first
     * non-empty batch. If a slow straggler is still pending after the window expires, [onEarlyBatch]
     * fires once with everything received so far so the user never stares at an empty map; remaining
     * stragglers still finish and are returned in the complete list for a single quiet settled merge.
     */
    suspend fun <T> collectStreamingWave(
        tasks: List<suspend () -> List<T>>,
        coalesceWindowMs: Long = 220L,
        onEarlyBatch: suspend (List<T>) -> Unit = {},
    ): List<T> {
        if (tasks.isEmpty()) return emptyList()
        return coroutineScope {
            val channel = Channel<List<T>>(Channel.UNLIMITED)
            for (task in tasks) {
                launch {
                    val result = try {
                        task()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    channel.trySend(result)
                }
            }
            val accumulated = ArrayList<T>()
            var received = 0
            var earlyPublished = false
            var deadlineNs = 0L
            val windowNs = coalesceWindowMs.coerceAtLeast(1L) * 1_000_000L

            while (received < tasks.size) {
                if (!earlyPublished && accumulated.isNotEmpty() && tasks.size > 1) {
                    val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
                    if (remainingMs <= 0L) {
                        earlyPublished = true
                        onEarlyBatch(accumulated.toList())
                        continue
                    }
                    val timer = launch { delay(remainingMs) }
                    val arrived = select<List<T>?> {
                        channel.onReceive { it }
                        timer.onJoin { null }
                    }
                    timer.cancel()
                    if (arrived != null) {
                        received++
                        accumulated += arrived
                    } else {
                        earlyPublished = true
                        onEarlyBatch(accumulated.toList())
                    }
                } else {
                    val batch = channel.receive()
                    received++
                    if (batch.isNotEmpty()) {
                        val wasEmpty = accumulated.isEmpty()
                        accumulated += batch
                        if (wasEmpty) deadlineNs = System.nanoTime() + windowNs
                    }
                }
            }
            channel.close()
            accumulated
        }
    }
}
