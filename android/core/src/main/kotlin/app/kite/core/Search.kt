package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Locale

/** Photon, the OpenStreetMap geocoder: names, cities and addresses (not categories). Used when Google fails. */
object Photon {
    const val base = "https://photon.komoot.io/api/"
    private val langs = setOf("en", "de", "fr", "it")
    private val client = Http.client(10)
    private const val UA = "KiteMaps-Android/0.7 (+https://github.com/matteofx1/kite-maps)"

    suspend fun search(query: String, near: LatLng?, limit: Int = 20, bounds: Box? = null): List<Place> {
        var url = base + "?q=" + urlEnc(query) + "&limit=$limit"
        if (near != null) url += "&lat=${near.lat.plain()}&lon=${near.lng.plain()}"
        if (bounds != null) url += "&bbox=${bounds.w.plain()},${bounds.s.plain()},${bounds.e.plain()},${bounds.n.plain()}"
        val lang = Locale.getDefault().language
        if (!PlaceContentLanguage.czech) url += "&lang=" + if (lang in langs) lang else "en"
        val result = Http.get(url, mapOf("User-Agent" to UA), client)
        return if (result.ok) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { parse(result.body, near) } else emptyList()
    }

    /** The address at a point, for a dropped pin. */
    suspend fun reverse(p: LatLng): Place? {
        val r = Http.getOrNull("https://photon.komoot.io/reverse?lat=${p.lat.plain()}&lon=${p.lng.plain()}&limit=1", mapOf("User-Agent" to UA), client) ?: return null
        val place = parse(r.body, null).firstOrNull() ?: return null
        place.location = p
        place.id = "pin:${p.lat},${p.lng}"
        return place
    }

    fun parse(data: ByteArray, near: LatLng?): List<Place> {
        val features = Json.obj(data)?.get("features").asMaps() ?: return emptyList()
        return features.mapNotNull { f ->
            val coords = f["geometry"].asMap()?.get("coordinates").asList()?.mapNotNull { it.num() } ?: return@mapNotNull null
            if (coords.size < 2) return@mapNotNull null
            val p = f["properties"].asMap() ?: return@mapNotNull null
            val loc = LatLng(coords[1], coords[0])
            fun s(k: String) = p[k] as? String
            val street = listOfNotNull(s("housenumber"), s("street")).joinToString(" ").nilIfBlank()
            val locality = listOfNotNull(s("city") ?: s("district"), s("state"), s("postcode")).joinToString(", ").nilIfBlank()
            val named = s("name") != null && s("osm_key") != "highway" && !(s("osm_key") == "place" && s("osm_value") == "house")
            val title = (if (named) s("name") else (street ?: s("name"))) ?: return@mapNotNull null
            val osmId = p["osm_id"].long()?.toString() ?: "${loc.lat},${loc.lng}"
            val place = Place("osm:${s("osm_type") ?: ""}$osmId", title, loc, "osm")
            place.category = if (named) s("osm_value")?.replace("_", " ")?.capitalizedFirst() else "Address"
            place.address = listOfNotNull(if (named) street else null, locality, s("country")).joinToString(", ").nilIfBlank()
            place.distanceMeters = near?.distanceTo(loc)
            place
        }
    }
}

/** British postcodes ("SW1A 1AA") from postcodes.io: free, keyless, open data. */
object Postcodes {
    private val re = Regex("^[A-Z]{1,2}[0-9][A-Z0-9]?[0-9][A-Z]{2}$")

    /** The postcode in [query], normalized ("SW1A 1AA"), or null. */
    fun normalize(query: String): String? {
        val s = query.uppercase().filter { !it.isWhitespace() }
        if (!re.matches(s)) return null
        return s.dropLast(3) + " " + s.takeLast(3)
    }

    suspend fun lookup(query: String): Place? {
        val code = normalize(query) ?: return null
        val r = Http.getOrNull("https://api.postcodes.io/postcodes/" + code.replace(" ", "%20"), client = Http.client(10)) ?: return null
        return parse(r.body, code)
    }

    fun parse(data: ByteArray, code: String): Place? {
        val res = Json.obj(data)?.get("result").asMap() ?: return null
        val lat = res["latitude"].num() ?: return null
        val lng = res["longitude"].num() ?: return null
        val p = Place("postcode:$code", res["postcode"] as? String ?: code, LatLng(lat, lng), "postcodes.io")
        p.address = listOf(res["admin_ward"], res["admin_district"], res["country"]).mapNotNull { it as? String }.joinToString(", ")
        p.category = "Postcode"
        return p
    }
}

/** What the app calls: Google first (the full place cards), OpenStreetMap when Google fails. */
object PlaceSearch {
    /** Keep provider identities and ordering when a saved alias also matches the query. */
    fun suggestionsWithHistory(provider: List<Place>, history: List<Place>): List<Place> =
        (provider + history).distinctBy { p ->
            val name = Place.fold(p.name)
            if (name.isBlank()) p.id else "$name:${(p.location.lat * 20).toInt()}:${(p.location.lng * 20).toInt()}"
        }

    data class Result(val places: List<Place>, val googleError: String? = null)

    const val nearMeters = 100_000.0
    const val farMeters = 300_000.0

    suspend fun search(query: String, center: LatLng, spanMeters: Double?, useGoogle: Boolean = true, pages: Int = 3): Result {
        val q = query.trim()
        if (q.isEmpty()) return Result(emptyList())
        val kind = OutdoorData.classicKind(q)
        if (kind != null) {
            val open = OutdoorData.find(kind, center, ((spanMeters ?: 4500.0) / 2).coerceIn(1000.0, 6000.0)).orEmpty()
            if (open.isNotEmpty() && (kind != OutdoorData.PARKING || !useGoogle)) return Result(open)
            if (open.isNotEmpty()) return Result(OutdoorData.combine(namedNearby(q, center, spanMeters ?: 4500.0, true), open))
        }
        var googleError: String? = null
        if (useGoogle) {
            try {
                var places = GoogleClient.shared.search(q, center, spanMeters, pages = pages)
                if (places.isNotEmpty()) {
                    val top = places.first()
                    if (places.size == 1 && CityBoundaryLookup.isGeographicCandidate(top)) return Result(places)
                    places = nearFirst(places, center)
                    if (!needsNearbyFallback(places, center)) return Result(places)
                    return Result(withNearbyFallback(places, photonOrNothing(q, center), center))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                googleError = e.message
            }
        }
        Postcodes.lookup(q)?.let { return Result(listOf(it), googleError) }
        val osm = photonOrNothing(q, center)
        return Result(osm, googleError)
    }

    suspend fun namedNearby(query: String, center: LatLng, span: Double, useGoogle: Boolean): List<Place> = coroutineScope {
        val radius = (span * 0.8).coerceIn(4000.0, 19_000.0)
        val open = async {
            try { Photon.search(query, center, limit = 35, bounds = OutdoorData.bounds(center, radius)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        }
        val google = if (useGoogle) {
            try { GoogleClient.shared.search(query, center, span, pages = 1).filter { it.location.distanceTo(center) <= radius } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        } else emptyList()
        OutdoorData.combine(google, open.await())
    }

    /** Ranked pins for a submitted map search, blending relevance, prominence/reviews, exactness, and distance. */
    fun forMap(
        query: String, center: LatLng, spanMeters: Double?, results: List<Place>, suggestions: List<Place> = emptyList(),
    ): List<Place> {
        val foldedQuery = Place.fold(query.trim())
        if (results.size == 1 && CityBoundaryLookup.isGeographicCandidate(results[0]) &&
            Place.fold(results[0].name.substringBefore(",")) == foldedQuery) {
            return results
        }
        val terms = SuggestParser.words(query)
        val matching = suggestions.filter { place ->
            val name = SuggestParser.words(place.name)
            val label = name + SuggestParser.words(place.address.orEmpty())
            terms.isNotEmpty() && terms.all { term -> label.any { it == term || term.length >= 3 && it.startsWith(term) } }
        }
        val merged = (results + matching.filter { suggestion -> results.none(suggestion::matchesNearby) }).distinctBy { it.id }
        val ranked = buildList<Place> {
            for (place in rank(query, center, merged)) {
                if (none(place::sameResult)) add(place)
            }
        }

        val exactGeo = ranked.firstOrNull {
            CityBoundaryLookup.isGeographicCandidate(it) && Place.fold(it.name.substringBefore(",")) == foldedQuery
        }
        // A city or country must stay selectable even when local venues use its name.
        // Keep ambiguous village names subject to local relevance (e.g. Galerie Šantovka).
        if (exactGeo != null && Place.fold(exactGeo.category.orEmpty()) in
            setOf("city", "town", "country", "mesto", "stat", "zeme", "hlavni mesto")) return listOf(exactGeo)
        val nearbyRadius = ((spanMeters ?: 20_000.0) * 0.6).coerceIn(12_000.0, 40_000.0)
        val nearby = ranked.filter { it.location.distanceTo(center) <= nearbyRadius }
        if (exactGeo != null && exactGeo.location.distanceTo(center) > nearbyRadius) {
            // Only prefer a distant city/village if there is no strong local venue matching the query terms.
            val localStrong = nearby.any { p ->
                val nw = SuggestParser.words(p.name)
                terms.isNotEmpty() && terms.all { t -> nw.any { it == t || (t.length >= 3 && it.startsWith(t)) } }
            }
            if (!localStrong) return listOf(exactGeo)
        }
        if (nearby.isNotEmpty()) return nearby

        val regional = ranked.filter { it.location.distanceTo(center) <= 90_000.0 }
        if (regional.isNotEmpty()) return regional.take(8)

        val destination = ranked.firstOrNull {
            val category = Place.fold(it.category.orEmpty())
            it.source == "postcodes.io" ||
                Place.fold(it.name.substringBefore(",")) == foldedQuery &&
                (CityBoundaryLookup.isGeographicCandidate(it) || query.any(Char::isDigit) && category == "address")
        }
        return listOfNotNull(destination)
    }

    fun rank(query: String, center: LatLng, places: List<Place>): List<Place> {
        if (places.size <= 1) return places
        val categoryQuery = OutdoorData.kind(query) != null || OutdoorData.classicKind(query) != null
        return places.withIndex()
            .sortedByDescending { (index, place) -> scorePlace(query, center, place, index, categoryQuery) }
            .map { it.value }
    }

    private val accessoryCategories = setOf(
        "atm", "bankomat", "parking", "car park", "parking lot", "parking garage", "parkoviste",
        "parcel locker", "locker", "pickup point", "bus stop", "tram stop", "transit station",
        "zastavka", "electric vehicle charging station", "ev charging", "charging station", "nabijeci stanice",
    )

    internal fun scorePlace(
        query: String,
        center: LatLng,
        place: Place,
        providerIndex: Int,
        categoryQuery: Boolean,
    ): Double {
        val distMeters = place.location.distanceTo(center)
        val reviews = (place.reviewCount ?: 0).coerceAtLeast(0)
        val rating = (place.rating ?: 0.0).coerceIn(0.0, 5.0)
        val popularity = kotlin.math.ln(1.0 + reviews) * 18.0 + rating * 4.0

        if (categoryQuery) {
            return -(distMeters / 1000.0) * 18.0 + popularity * 0.45
        }

        val foldedQuery = Place.fold(query.trim())
        val foldedName = Place.fold(place.name)
        val queryWords = SuggestParser.words(query)
        val nameWords = SuggestParser.words(place.name)
        val catFolded = Place.fold(place.category.orEmpty())
        val isGeo = CityBoundaryLookup.isGeographicCandidate(place)

        var score = 0.0
        when {
            foldedName == foldedQuery -> score += if (isGeo) 200.0 else 160.0
            foldedName.startsWith(foldedQuery) -> score += 100.0
            queryWords.isNotEmpty() && queryWords.all { q -> nameWords.any { it == q } } -> {
                score += 90.0
                // Prefer concise primary venues ("Galerie Šantovka", "FN Ostrava", "IKEA") over sub-venues.
                val extraWords = (nameWords.size - queryWords.size).coerceAtLeast(0)
                score -= extraWords * 9.0
                if (extraWords <= 1 && nameWords.lastOrNull() in queryWords) score += 24.0
            }
            queryWords.isNotEmpty() && queryWords.all { q -> nameWords.any { it.contains(q) } } -> {
                score += 50.0 - (nameWords.size - queryWords.size).coerceAtLeast(0) * 6.0
            }
            foldedName.contains(foldedQuery) -> score += 36.0
        }

        // Universal penalty for accessory infrastructure (ATMs, Z-BOX lockers, parking, stops) unless searched directly.
        if (catFolded.isNotEmpty() && accessoryCategories.any { catFolded.contains(it) } &&
            queryWords.none { w -> accessoryCategories.any { it.contains(w) } }) {
            score -= 65.0
        }

        score += popularity
        if (isGeo && Place.fold(place.name.substringBefore(",")) == foldedQuery) score += 60.0
        score += (20 - providerIndex).coerceAtLeast(0) * 3.5
        score -= kotlin.math.ln(1.0 + distMeters / 1000.0) * 14.0
        return score
    }

    internal val geographicCategories = setOf(
        "city", "town", "village", "municipality", "hamlet", "suburb",
        "borough", "district", "county", "country", "state", "region",
        "administrative", "locality", "postcode",
    )

    /** OpenStreetMap's answer, or nothing if it fails; being cancelled still cancels. */
    private suspend fun photonOrNothing(q: String, center: LatLng): List<Place> = try {
        Photon.search(q, center)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    fun needsNearbyFallback(places: List<Place>, center: LatLng): Boolean =
        places.firstOrNull()?.location?.distanceTo(center)?.let { it > farMeters } ?: true

    fun withNearbyFallback(primary: List<Place>, open: List<Place>, center: LatLng): List<Place> {
        if (primary.isEmpty()) return open
        val nearby = open.filter { p -> p.location.distanceTo(center) < nearMeters && primary.none(p::matchesNearby) }
        return nearby + primary
    }

    /** Results within 100 km keep Google's order but go ahead of any more than 300 km away. */
    fun nearFirst(places: List<Place>, center: LatLng): List<Place> {
        val top = places.firstOrNull() ?: return places
        if (top.location.distanceTo(center) <= farMeters || places.none { it.location.distanceTo(center) < nearMeters }) return places
        val near = places.filter { it.location.distanceTo(center) <= farMeters }
        return near + places.filter { it.location.distanceTo(center) > farMeters }
    }
}
