package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max

/** OSM search uses named features from Photon and tagged facilities from Overpass. */
object OpenPlaceSearch {
    private data class AreaQuery(val query: String, val center: LatLng, val span: Double?, val czech: Boolean)
    private data class CachedSearch(val places: List<Place>, val savedAt: Long)
    private val cache = object : LinkedHashMap<AreaQuery, CachedSearch>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<AreaQuery, CachedSearch>?) = size > 32
    }

    suspend fun search(query: String, center: LatLng, span: Double?): List<Place> {
        val key = AreaQuery(query.trim(), center, span, PlaceContentLanguage.czech)
        val now = System.nanoTime()
        synchronized(cache) {
            cache[key]?.takeIf { now - it.savedAt < 120_000_000_000L }
                ?.let { return it.places.map { it.copy() } }
        }
        val category = OutdoorData.kind(query)
        val found = if (category != null) {
            val radius = ((span ?: 4_000.0) / 2).coerceIn(1_200.0, 6_000.0)
            suspend fun nearby(range: Double) = withTimeoutOrNull(6_500) { OutdoorData.find(category, center, range) }.orEmpty()
            if (radius == 6_000.0) nearby(radius)
            else firstOpenSearchResults(450, { nearby(radius) }, { nearby(max(4_000.0, radius * 2).coerceAtMost(6_000.0)) })
        } else {
            val radius = ((span ?: 10_000.0) * 0.6).coerceIn(4_000.0, 25_000.0)
            firstOpenSearchResults(
                320,
                { PlaceSearch.forMap(query, center, span, names(query, center, 30, timeoutMillis = 4_500)) },
                { PlaceSearch.forMap(query, center, span, names(query, center, 30, OutdoorData.bounds(center, radius), 4_500)) },
            )
        }
        if (found.isNotEmpty()) synchronized(cache) {
            cache[key] = CachedSearch(found.map { it.copy() }, System.nanoTime())
        }
        return found
    }

    suspend fun suggestions(query: String, center: LatLng): SuggestParser.Result {
        val shortcuts = OutdoorData.categorySuggestions(query)
        if (shortcuts.isNotEmpty()) return SuggestParser.Result(queries = shortcuts)
        val raw = names(query, center, 10, timeoutMillis = 2_500)
        return SuggestParser.Result(places = PlaceSearch.rank(query, center, raw).take(8))
    }

    private suspend fun names(query: String, center: LatLng, limit: Int, bounds: Box? = null, timeoutMillis: Long): List<Place> =
        try {
            withTimeoutOrNull(timeoutMillis) { Photon.search(query, center, limit, bounds) }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
}

/** Start the fallback shortly after the first request and cancel whichever response is no longer needed. */
internal suspend fun <T> firstOpenSearchResults(
    fallbackDelay: Long, fetch: suspend () -> List<T>, fallback: suspend () -> List<T>,
): List<T> = coroutineScope {
    val primary = async { fetch() }
    val secondary = async {
        delay(fallbackDelay)
        fallback()
    }
    select<List<T>> {
        primary.onAwait { if (it.isNotEmpty()) it else secondary.await() }
        secondary.onAwait { if (it.isNotEmpty()) it else primary.await() }
    }.also {
        primary.cancel()
        secondary.cancel()
    }
}
