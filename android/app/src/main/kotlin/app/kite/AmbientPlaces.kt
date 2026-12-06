package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.core.isWebMercatorCoordinate
import kotlin.math.ln
import kotlin.math.roundToInt

internal object AmbientPlaces {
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
        // Use 1.25x hysteresis radius for already-visible places so pins near screen edges never abruptly vanish on small pans/zooms.
        val retainRadius = radius * 1.25
        val freshNearby = byId.values.map { it to it.location.distanceTo(center) }
            .filter { it.second <= radius }
            .sortedWith(compareBy<Pair<Place, Double>> { rank(it.first) }.thenBy { it.second }.thenBy { it.first.id })
        val retainedNearby = retained.mapNotNull { old ->
            val distance = old.location.distanceTo(center)
            if (distance > retainRadius) return@mapNotNull null
            val update = byId[old.id]?.takeIf { rank(it) <= rank(old) && it.location.distanceTo(old.location) < 70 }
            (update?.copy(location = old.location) ?: old) to distance
        }.sortedWith(compareBy<Pair<Place, Double>> { rank(it.first) }.thenBy { it.second }.thenBy { it.first.id })

        // Hold already-visible pins rock-steady (up to 78% of capacity) so new batches enrich the map instead of evicting visible pins.
        val keepLimit = (capacity * 0.78).toInt().coerceAtLeast(1)
        for ((place, _) in retainedNearby.take(keepLimit)) add(place, near = true)
        for ((place, _) in freshNearby) add(place, near = true)
        for ((place, _) in retainedNearby) add(place, near = true)
        return visible.sortedWith(compareBy(::rank).thenBy { it.id })
    }
}
