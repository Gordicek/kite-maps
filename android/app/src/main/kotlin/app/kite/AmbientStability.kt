package app.kite

import app.kite.core.FuelPrices
import app.kite.core.Place
import kotlin.math.ln
import kotlin.math.min

/**
 * Vela-grade continuous prominence scoring (0.0..8.0) and sticky prominence freeze.
 *
 * Once a place has been painted with real prominence data (> 0), its prominence is frozen for the
 * current browsing session so refetches and secondary search waves never reshuffle symbol sort
 * keys or cause icons to pop/flicker on screen.
 */
internal object AmbientProminence {
    private val majorCategories = setOf(
        "cat-castle", "cat-culture", "cat-hospital", "cat-airport", "cat-train",
        "cat-mall", "cat-park", "cat-theater", "cat-cinema", "cat-hotel",
        "cat-supermarket", "cat-lookout", "cat-worship",
    )

    private val mediumCategories = setOf(
        "cat-food", "cat-coffee", "cat-bar", "cat-pizza", "cat-fastfood",
        "cat-gas", "cat-charging", "cat-pharmacy", "cat-bakery", "cat-dessert",
        "cat-pool", "cat-sport", "cat-library", "cat-edu", "cat-post", "cat-bank",
    )

    /** Continuous prominence on a 0.0..8.0 scale, matching Vela's dot/pin/label curves. */
    fun score(place: Place): Double {
        val reviews = (place.reviewCount ?: 0).coerceAtLeast(0)
        val rating = (place.rating ?: 0.0).coerceIn(0.0, 5.0)
        val icon = MapIcons.iconName(place)

        // Logarithmic review curve: 0 -> 0.0, 10 -> ~1.73, 100 -> ~3.32, 1000 -> ~4.97, 5000 -> 5.6
        val reviewSignal = if (reviews > 0) min(5.6, ln(1.0 + reviews.toDouble()) * 0.72) else 0.0

        // Quality lift for well-reviewed places.
        val ratingBonus = if (reviews >= 10 && rating >= 4.0) ((rating - 3.8) * 0.65).coerceIn(0.0, 0.8) else 0.0

        // Category importance baseline so landmarks and key services stand out even with sparse review data.
        val categoryBonus = when {
            icon in majorCategories -> if (reviews >= 50) 1.6 else 1.25
            icon in mediumCategories -> if (reviews >= 15) 0.75 else 0.45
            place.fuelStation || place.fuelPrice != null || FuelPrices.isStation(place) -> 1.15
            else -> 0.0
        }

        val fuelPriceLift = if (place.fuelPrice != null) 0.6 else 0.0

        // Unreviewed OSM/Google entries without a meaningful category stay at 0.0 so they remain quiet dots until zoomed in.
        val raw = if (reviews == 0 && categoryBonus == 0.0 && fuelPriceLift == 0.0) {
            0.0
        } else {
            reviewSignal + ratingBonus + categoryBonus + fuelPriceLift
        }
        return raw.coerceIn(0.0, 8.0)
    }
}

/**
 * Remembers each place's prominence from its first rich paint (any pool containing a non-zero
 * prominence) so subsequent refetches or partial batches never reshuffle icon priorities.
 */
internal class AmbientStability {
    private val sticky = java.util.concurrent.ConcurrentHashMap<String, Double>()

    fun keyOf(place: Place): String {
        val id = place.id
        if (id.isNotBlank() && !id.startsWith("osm:")) return id
        return "${place.name}@${(place.location.lat * 1e4).toInt()},${(place.location.lng * 1e4).toInt()}"
    }

    fun prominenceOf(place: Place): Double = sticky[keyOf(place)] ?: AmbientProminence.score(place)

    /** Freeze prominences once a pool with real signal arrives; ignore empty or all-zero pools. */
    fun remember(places: List<Place>) {
        if (places.isEmpty()) return
        for (place in places) {
            val key = keyOf(place)
            if (sticky.containsKey(key)) continue
            val score = AmbientProminence.score(place)
            // Do not freeze a sparse stub just because another place already has reviews.
            if (score > 0.0 && AmbientPlaces.reviewed(place)) sticky.putIfAbsent(key, score)
        }
        // Keep memory bounded across very long browsing sessions while retaining the latest viewport.
        if (sticky.size > 4_000) {
            val activeKeys = places.mapTo(HashSet(places.size * 2)) { keyOf(it) }
            sticky.keys.retainAll(activeKeys)
        }
    }

    fun reset() {
        sticky.clear()
    }
}
