package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlin.math.max
import kotlin.math.min

data class CityBoundary(
    val placeId: String,
    val name: String,
    val rings: List<List<LatLng>>,
    val bounds: Box,
)

/**
 * Fetches administrative city/town boundary polygons from OpenStreetMap Nominatim when the user
 * searches for or opens a city/municipality (e.g. "Opava", "Olomouc") so Kite highlights it on the map.
 */
object CityBoundaryLookup {
    private val client = Http.client(10)
    private const val UA = "KiteMaps-Android/0.9 (+https://github.com/matteofx1/kite-maps)"

    fun isGeographicPlace(place: Place): Boolean {
        val cat = Place.fold(place.category.orEmpty())
        if (cat.isEmpty()) return false
        if (cat in PlaceSearch.geographicCategories) return true
        return cat in setOf("mesto", "obec", "mestys", "statutarni mesto", "okres", "kraj", "city or town") ||
            cat.contains("city") || cat.contains("town") || cat.contains("municipality") || cat.contains("village")
    }

    suspend fun fetch(name: String, near: LatLng, placeId: String): CityBoundary? {
        val clean = name.substringBefore(",").trim()
        if (clean.length < 2) return null
        val url = "https://nominatim.openstreetmap.org/search?q=${urlEnc(clean)}&format=jsonv2" +
            "&polygon_geojson=1&polygon_threshold=0.0007&addressdetails=0&limit=5"
        val res = try {
            Http.getOrNull(url, mapOf("User-Agent" to UA), client) ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return parse(res.body, clean, near, placeId)
    }

    internal fun parse(body: ByteArray, queryName: String, near: LatLng, placeId: String): CityBoundary? {
        val list = runCatching { Json.parse(body).asMaps() }.getOrNull() ?: return null
        val candidates = list.mapNotNull { row ->
            val lat = (row["lat"] as? String)?.toDoubleOrNull() ?: row["lat"].num() ?: return@mapNotNull null
            val lon = (row["lon"] as? String)?.toDoubleOrNull() ?: row["lon"].num() ?: return@mapNotNull null
            val geojson = row["geojson"].asMap() ?: return@mapNotNull null
            val type = geojson["type"] as? String ?: return@mapNotNull null
            val rings = extractOuterRings(type, geojson["coordinates"])
            if (rings.isEmpty()) return@mapNotNull null
            val cls = Place.fold((row["class"] as? String).orEmpty())
            val kind = Place.fold((row["type"] as? String).orEmpty())
            val isBoundary = cls == "boundary" || cls == "place" || kind in PlaceSearch.geographicCategories
            if (!isBoundary) return@mapNotNull null
            val dist = LatLng(lat, lon).distanceTo(near)
            if (dist > 45_000.0) return@mapNotNull null
            Triple(dist, kind == "administrative" || kind == "city" || kind == "town", rings)
        }
        val best = candidates
            .sortedWith(compareByDescending<Triple<Double, Boolean, List<List<LatLng>>>> { it.second }.thenBy { it.first })
            .firstOrNull() ?: return null

        val rings = best.third.map { downsampleRing(it, maxPoints = 320) }
        var south = 90.0; var north = -90.0; var west = 180.0; var east = -180.0
        for (ring in rings) {
            for (pt in ring) {
                south = min(south, pt.lat)
                north = max(north, pt.lat)
                west = min(west, pt.lng)
                east = max(east, pt.lng)
            }
        }
        if (south > north || west > east) return null
        return CityBoundary(placeId, queryName, rings, Box(south, west, north, east))
    }

    private fun extractOuterRings(type: String, coords: Any?): List<List<LatLng>> {
        val raw = coords as? List<*> ?: return emptyList()
        return when (type) {
            "Polygon" -> {
                val outer = toRing(raw.firstOrNull())
                if (outer.size >= 4) listOf(outer) else emptyList()
            }
            "MultiPolygon" -> raw.mapNotNull { poly ->
                val outer = toRing((poly as? List<*>)?.firstOrNull())
                outer.takeIf { it.size >= 4 }
            }
            else -> emptyList()
        }
    }

    private fun toRing(node: Any?): List<LatLng> {
        val pts = node as? List<*> ?: return emptyList()
        return pts.mapNotNull { p ->
            val pair = p as? List<*> ?: return@mapNotNull null
            val lng = pair.getOrNull(0).num() ?: return@mapNotNull null
            val lat = pair.getOrNull(1).num() ?: return@mapNotNull null
            LatLng(lat, lng)
        }
    }

    private fun downsampleRing(ring: List<LatLng>, maxPoints: Int): List<LatLng> {
        if (ring.size <= maxPoints) return ring
        val step = (ring.size / maxPoints).coerceAtLeast(2)
        val out = ArrayList<LatLng>(maxPoints + 2)
        for (i in ring.indices step step) out += ring[i]
        if (out.lastOrNull() != ring.lastOrNull()) ring.lastOrNull()?.let { out += it }
        return out
    }
}
