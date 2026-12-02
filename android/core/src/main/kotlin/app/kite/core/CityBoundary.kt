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
 * Fetches administrative city/town/region/country boundary polygons from OpenStreetMap Nominatim
 * whenever the user searches for or opens any geographic place anywhere in the world.
 */
object CityBoundaryLookup {
    private val client = Http.client(12)
    private const val UA = "KiteMaps-Android/0.9 (+https://github.com/matteofx1/kite-maps)"

    private val geoKeywords = setOf(
        "city", "town", "village", "municipality", "hamlet", "suburb", "borough", "district",
        "county", "state", "region", "province", "country", "nation", "continent", "island",
        "administrative", "locality", "political", "archipelago",
        // Czech & Central European administrative labels
        "mesto", "obec", "mestys", "statutarni mesto", "okres", "kraj", "zeme", "stat",
        "oblast", "ctvrt", "mestska cast", "ostrov", "statni utvar",
        // DE / FR / IT / ES common Nominatim/Google labels
        "stadt", "gemeinde", "bundesland", "land", "ville", "commune", "pays", "citta", "comune", "ciudad", "municipio", "pais",
    )

    private val commercialNameHints = setOf(
        "galerie", "gallery", "mall", "shopping", "centrum", "center", "centre", "hotel", "penzion",
        "restaurace", "restaurant", "bistro", "cafe", "kavar", "bar", "pub", "parkov", "parking",
        "arena", "stadion", "stadium", "nemocnice", "hospital", "nadrazi", "station", "letiste", "airport",
        "skola", "school", "univerzit", "university", "muzeum", "museum", "divadlo", "kino", "cinema",
        "banka", "bank", "obchod", "market", "supermarket", "hypermarket", "lidl", "albert", "kaufland", "tesco", "ikea",
        "benzina", "orlen", "shell", "omv", "mol", "eurooil", "tank ono", "cerpaci", "benzin", "fuel", "petrol", "gas", "lpg", "cng", "pumpa",
    )

    private val nonGeographicCategoryHints = setOf(
        "station", "stanice", "store", "shop", "obchod", "restaurant", "restaurace", "hotel",
        "agency", "office", "service", "servis", "center", "centrum", "parking", "parkoviste",
        "cafe", "kavarna", "bank", "school", "skola", "hospital", "nemocnice", "dealer", "repair",
        "estate", "landmark", "attraction", "park", "museum", "muzeum", "church", "kostel",
        "gas", "fuel", "petrol", "charging", "cerpaci", "benzin", "supermarket", "pharmacy", "lekarna",
        "playground",
    )

    private fun containsWholeWord(text: String, word: String): Boolean {
        if (text.isEmpty() || word.isEmpty()) return false
        var from = 0
        while (true) {
            val idx = text.indexOf(word, from)
            if (idx < 0) return false
            val beforeOk = idx == 0 || !text[idx - 1].isLetterOrDigit()
            val after = idx + word.length
            val afterOk = after == text.length || !text[after].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    fun isGeographicCandidate(place: Place): Boolean {
        if (place.fuelStation || place.fuelPrice != null || FuelPrices.isStation(place) || FuelPrices.isEvCharger(place)) {
            return false
        }
        val cat = Place.fold(place.category.orEmpty()).replace('_', ' ').trim()
        if (cat.isNotEmpty()) {
            if (nonGeographicCategoryHints.any { containsWholeWord(cat, it) }) return false
            if (cat in PlaceSearch.geographicCategories || cat in geoKeywords) return true
            return geoKeywords.any { kw -> containsWholeWord(cat, kw) }
        }
        // Never treat autocomplete suggestion stubs as full city/country candidates before full resolution.
        if (place.id.startsWith("suggest:")) return false
        val foldedName = Place.fold(place.name)
        if (place.name.isBlank() || place.name.any(Char::isDigit)) return false
        if (commercialNameHints.any { hint -> foldedName.contains(hint) }) return false
        // A street address with house/street digits (e.g. "Polská 1201/1, Olomouc") is not a city/country.
        if (place.address?.any(Char::isDigit) == true) return false
        // Google Maps often returns city/state/country cards with category == null and no commercial metadata.
        val noBusinessMeta = place.rating == null &&
            (place.reviewCount == null || place.reviewCount == 0) &&
            place.phone.isNullOrBlank() &&
            place.website.isNullOrBlank() &&
            place.hours.isEmpty() &&
            !place.fuelStation
        val hasGeoOrigin = place.source == "google" && (!place.featureId.isNullOrBlank() || !place.address.isNullOrBlank())
        return noBusinessMeta && hasGeoOrigin
    }

    fun isGeographicPlace(place: Place): Boolean = isGeographicCandidate(place)

    suspend fun fetch(
        name: String,
        near: LatLng,
        placeId: String,
        addressHint: String? = null,
    ): CityBoundary? {
        val clean = name.substringBefore(",").trim()
        if (clean.length < 2) return null
        val hintTail = addressHint
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() && !it.equals(clean, ignoreCase = true) && it.none(Char::isDigit) }
            ?.takeLast(2)
            ?.joinToString(", ")
            ?.takeIf { it.isNotEmpty() }

        val queries = buildList {
            if (hintTail != null) add("$clean, $hintTail")
            add(clean)
        }.distinct()

        for (q in queries) {
            val url = "https://nominatim.openstreetmap.org/search?q=${urlEnc(q)}&format=jsonv2" +
                "&polygon_geojson=1&polygon_threshold=0.0012&addressdetails=0&limit=6"
            val res = try {
                Http.getOrNull(url, mapOf("User-Agent" to UA), client)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            parse(res.body, clean, near, placeId)?.let { return it }
        }
        return null
    }

    private data class ScoredPolygon(
        val nearInsideBox: Boolean,
        val exactName: Boolean,
        val administrative: Boolean,
        val importance: Double,
        val dist: Double,
        val rings: List<List<LatLng>>,
    )

    internal fun parse(body: ByteArray, queryName: String, near: LatLng, placeId: String): CityBoundary? {
        val list = runCatching { Json.parse(body).asMaps() }.getOrNull() ?: return null
        val foldedQuery = Place.fold(queryName.substringBefore(",").trim())
        val candidates = list.mapNotNull { row ->
            val lat = (row["lat"] as? String)?.toDoubleOrNull() ?: row["lat"].num() ?: return@mapNotNull null
            val lon = (row["lon"] as? String)?.toDoubleOrNull() ?: row["lon"].num() ?: return@mapNotNull null
            val geojson = row["geojson"].asMap() ?: return@mapNotNull null
            val type = geojson["type"] as? String ?: return@mapNotNull null
            val rings = extractOuterRings(type, geojson["coordinates"])
            if (rings.isEmpty()) return@mapNotNull null

            val cls = Place.fold((row["class"] as? String).orEmpty())
            val kind = Place.fold((row["type"] as? String).orEmpty())
            val isBoundary = cls == "boundary" || cls == "place" || kind in PlaceSearch.geographicCategories || kind in geoKeywords
            if (!isBoundary) return@mapNotNull null

            val bboxRaw = row["boundingbox"].asList()?.mapNotNull { (it as? String)?.toDoubleOrNull() ?: it.num() }
            val bbox = if (bboxRaw != null && bboxRaw.size >= 4) {
                Box(bboxRaw[0], bboxRaw[2], bboxRaw[1], bboxRaw[3])
            } else null

            val nearInside = bbox != null &&
                near.lat in (bbox.s - 0.15)..(bbox.n + 0.15) &&
                near.lng in (bbox.w - 0.25)..(bbox.e + 0.25)

            val bboxDiag = if (bbox != null) {
                LatLng(bbox.s, bbox.w).distanceTo(LatLng(bbox.n, bbox.e))
            } else 0.0

            val dist = LatLng(lat, lon).distanceTo(near)
            val rowName = Place.fold((row["name"] as? String).orEmpty())
            val displayHead = Place.fold((row["display_name"] as? String).orEmpty().substringBefore(",").trim())
            val exactName = rowName == foldedQuery || displayHead == foldedQuery

            val acceptableDistance = when {
                bboxDiag >= 100_000.0 -> nearInside || (bbox == null && dist <= 45_000.0)
                else -> nearInside || dist <= max(15_000.0, bboxDiag * 0.65)
            }
            if (!acceptableDistance) return@mapNotNull null

            val importance = (row["importance"] as? String)?.toDoubleOrNull() ?: row["importance"].num() ?: 0.0
            val administrative = cls == "boundary" || kind in setOf("administrative", "country", "state", "region", "city", "town", "village")
            ScoredPolygon(nearInside, exactName, administrative, importance, dist, rings)
        }

        val best = candidates.sortedWith(
            compareByDescending<ScoredPolygon> { it.nearInsideBox }
                .thenByDescending { it.exactName }
                .thenByDescending { it.administrative }
                .thenByDescending { it.importance }
                .thenBy { it.dist },
        ).firstOrNull() ?: return null

        val rings = best.rings
            .sortedByDescending { it.size }
            .take(16)
            .map { downsampleRing(it, maxPoints = 320) }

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
