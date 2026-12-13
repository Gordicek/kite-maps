package app.kite.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.cos

/** A bounded OpenStreetMap view for outdoor facilities and signed route relations. */
object OutdoorData {
    const val WATER = "drinking_water"
    const val PARKING = "parking"
    private val amenities = listOf("recycling", WATER, PARKING, "bicycle_parking", "toilets", "shelter", "cafe", "restaurant",
        "fast_food", "pharmacy", "fuel", "bench", "bicycle_rental", "bicycle_repair_station", "charging_station")
    private val names = mapOf("recycling" to "Recycling", WATER to "Drinking water", PARKING to "Parking", "bicycle_parking" to "Bicycle parking",
        "toilets" to "Public toilets", "shelter" to "Shelter", "bench" to "Bench", "viewpoint" to "Viewpoint",
        "picnic_site" to "Picnic site", "bicycle_repair_station" to "Bicycle repair station",
        "charging_station" to "EV charging stations", "fuel" to "Fuel stations", "pharmacy" to "Pharmacies",
        "rest_area" to "Rest area")
    private val aliases = mapOf(
        "recycling" to listOf("recycling", "recyklace", "trideny odpad", "kontejnery", "recycling bins"),
        WATER to listOf("drinking water", "water fountain", "water fountains", "water refill", "pitko", "pitka", "pitnou vodu", "pitna voda", "fontanka na piti"),
        PARKING to listOf("parking", "car park", "parking lot", "parking lots", "parkoviste", "parkovani"),
        "bicycle_parking" to listOf("bicycle parking", "bike parking", "parkovani kol", "stojany na kola"),
        "toilets" to listOf("toilets", "public toilets", "restrooms", "public restroom", "wc", "verejne toalety", "zachody", "toalety"),
        "shelter" to listOf("shelter", "shelters", "pristresek", "pristresky"),
        "bench" to listOf("bench", "benches", "lavicka", "lavicky"),
        "viewpoint" to listOf("viewpoint", "viewpoints", "vyhlidka", "vyhlidky"),
        "picnic_site" to listOf("picnic site", "picnic sites", "piknik", "piknikova mista"),
        "bicycle_repair_station" to listOf("bicycle repair station", "bike repair", "servis kol"),
        "charging_station" to listOf("ev charging", "ev charging station", "ev charging stations", "dobijeci stanice"),
        "rest_area" to listOf("rest area", "rest areas", "rest stop", "rest stops", "highway rest area", "motorway services",
            "odpocivadlo", "odpocivadla", "odpocivka", "odpocivky", "odpocinkova zona"),
        "fuel" to listOf("fuel", "fuel station", "fuel stations", "petrol station", "petrol stations", "gas station", "gas stations",
            "cerpaci stanice", "cerpaci", "benzinka", "benzinky", "benzin", "nafta", "palivo", "tankovani", "tankstelle"),
        "pharmacy" to listOf("pharmacy", "pharmacies", "lekarna", "lekarny"),
    )
    private val categoryByName = aliases.flatMap { (category, names) -> names.map { it to category } }.toMap()

    fun kind(query: String): String? = categoryByName[normalize(query)]

    fun classicKind(query: String): String? =
        kind(query)?.takeIf { it == WATER || it == "recycling" || it == PARKING || it == "bicycle_parking" || it == "toilets" }

    fun categorySuggestions(query: String): List<String> {
        val term = normalize(query)
        if (term.length < 2) return emptyList()
        return aliases.filterValues { words -> words.any { it.startsWith(term) } }.keys.mapNotNull(names::get)
    }

    private fun normalize(text: String) = Place.fold(text).trim().replace(Regex("""\s+"""), " ")

    fun bounds(at: LatLng, radius: Double): Box {
        val y = radius / 111_320
        val x = y / cos(Math.toRadians(at.lat)).coerceAtLeast(0.1)
        return Box((at.lat - y).coerceAtLeast(-90.0), (at.lng - x).coerceAtLeast(-180.0),
            (at.lat + y).coerceAtMost(90.0), (at.lng + x).coerceAtMost(180.0))
    }

    private fun waterExtras(b: String) = """
        nwr["drinking_water"="yes"]["man_made"~"^(water_tap|water_well)$"]($b);
        nwr["drinking_water"="yes"]["amenity"="fountain"]($b);
        nwr["drinking_water"="yes"]["natural"="spring"]($b);
    """

    suspend fun facilities(at: LatLng, radius: Double): List<Place> = withContext(Dispatchers.IO) {
        val box = bounds(at, radius)
        val b = "${box.s},${box.w},${box.n},${box.e}"
        val query = """[out:json][timeout:6];(
            nwr["amenity"~"^(drinking_water|toilets|recycling|bicycle_repair_station|shelter)$"]($b);
            nwr["tourism"="viewpoint"]($b);
            ${waterExtras(b)}
        );out center 650;"""
        Overpass.queryLocal(query)?.let(::parsePlaces).orEmpty().distinctBy { it.id }
    }

    suspend fun find(kind: String?, at: LatLng, radius: Double): List<Place>? = withContext(Dispatchers.Default) {
        val box = bounds(at, radius)
        val b = String.format(java.util.Locale.US, "%.5f,%.5f,%.5f,%.5f", box.s, box.w, box.n, box.e)
        val selector = when (kind) {
            null -> """nwr["amenity"~"^(${amenities.joinToString("|")})$"]($b);
                nwr["shop"~"^(supermarket|convenience|bakery|bicycle)$"]($b);
                nwr["tourism"~"^(viewpoint|information|picnic_site)$"]($b);"""
            "viewpoint", "picnic_site" -> """nwr["tourism"="$kind"]($b);"""
            "rest_area" -> """nwr["highway"~"^(rest_area|services)$"]($b);"""
            in amenities -> """nwr["amenity"="$kind"]($b);"""
            else -> return@withContext emptyList()
        }
        val cap = if (kind == null) 1400 else 300
        val primary = if (kind == null) "($selector);" else selector
        val selected = if (kind == WATER) "($selector${waterExtras(b)});" else primary
        val found = Overpass.queryLocal("[out:json][timeout:8];$selected out center $cap;")?.let(::parsePlaces)
            ?: return@withContext null
        found.distinctBy { it.id }.filter { it.location.distanceTo(at) <= radius }
            .sortedBy { it.location.distanceTo(at) }.take(if (kind == null) 300 else 35)
    }

    suspend fun climbingGyms(at: LatLng, radius: Double): List<Place> = withContext(Dispatchers.Default) {
        val box = bounds(at, radius.coerceAtMost(25_000.0))
        val b = String.format(java.util.Locale.US, "%.5f,%.5f,%.5f,%.5f", box.s, box.w, box.n, box.e)
        val query = """[out:json][timeout:7];(
            nwr["sport"~"(^|;)climbing(;|$)"]["leisure"~"^(sports_centre|fitness_centre|pitch)$"]["name"]($b);
            nwr["sport"="climbing"]["indoor"="yes"]["name"]($b);
            nwr["climbing:boulder"="yes"]["leisure"]["name"]($b);
        );out center 80;"""
        val content = Overpass.queryLocal(query) ?: return@withContext emptyList()
        Json.obj(content)?.get("elements").asMaps().orEmpty().mapNotNull { row ->
            val tags = row["tags"].asMap().orEmpty()
            if (tags["access"] in setOf("private", "no")) return@mapNotNull null
            val coord = point(row["center"].asMap() ?: row) ?: return@mapNotNull null
            if (coord.distanceTo(at) > radius) return@mapNotNull null
            val id = row["id"].long() ?: return@mapNotNull null
            val name = tags["name"] as? String ?: return@mapNotNull null
            Place("osm:${(row["type"] as? String)?.firstOrNull()?.uppercaseChar() ?: 'N'}$id", name, coord, "osm",
                category = "Rock climbing gym", website = tags["website"] as? String)
        }
    }

    fun parsePlaces(data: ByteArray): List<Place> = Json.obj(data)?.get("elements").asMaps().orEmpty().mapNotNull { row ->
        val tags = row["tags"].asMap() ?: return@mapNotNull null
        if (tags["access"] in setOf("private", "no")) return@mapNotNull null
        val type = if (tags["drinking_water"] == "yes" &&
            (tags["amenity"] == "fountain" || tags["man_made"] in listOf("water_tap", "water_well") || tags["natural"] == "spring")) WATER
        else if (tags["highway"] in listOf("rest_area", "services")) "rest_area"
        else (tags["amenity"] ?: tags["shop"] ?: tags["tourism"]) as? String ?: return@mapNotNull null
        val location = point(row["center"].asMap() ?: row) ?: return@mapNotNull null
        val id = row["id"].long() ?: return@mapNotNull null
        val label = names[type] ?: type.replace('_', ' ').capitalizedFirst()
        val name = (tags["name:cs"] as? String)?.takeIf { PlaceContentLanguage.czech && it.isNotBlank() }
            ?: (tags["name"] as? String)?.takeIf(String::isNotBlank) ?: label
        val address = listOfNotNull(tags["addr:street"] as? String, tags["addr:housenumber"] as? String)
            .joinToString(" ").takeIf(String::isNotBlank)
        Place("osm:${(row["type"] as? String)?.firstOrNull()?.uppercaseChar() ?: 'N'}$id", name, location, "osm",
            category = label, address = address, website = tags["website"] as? String,
            wikidataId = tags["wikidata"] as? String, wikipediaTag = tags["wikipedia"] as? String)
    }

    fun combine(google: List<Place>, open: List<Place>): List<Place> {
        fun same(a: Place, b: Place): Boolean {
            if (a.matchesNearby(b)) return true
            val kind = a.category?.let(::kind)
            return kind != null && kind == b.category?.let(::kind) && a.location.distanceTo(b.location) < 32
        }
        val reviewed = google.filter { it.rating != null || (it.reviewCount ?: 0) > 0 }
        val rest = google.filterNot { it in reviewed }.filterNot { g -> open.any { same(it, g) } }
        return (reviewed + open.filterNot { p -> reviewed.any { same(it, p) } } + rest).distinctBy { it.id }
    }

    fun isOutdoorPlace(place: Place): Boolean {
        val hay = Place.fold("${place.category.orEmpty()} ${place.name}")
        return listOf(
            "peak", "vrchol", "hora", "kopec", "viewpoint", "vyhlid", "rozhledn", "tower",
            "shelter", "pristresek", "bench", "lavick", "spring", "pramen", "studank",
            "hut", "chata", "castle", "hrad", "zricenin", "ruin", "waterfall", "vodopad",
            "guidepost", "rozcestnik", "picnic", "drinking water", "pitko", "camp", "trail",
        ).any { hay.contains(it) }
    }

    /**
     * Fetches nearby outdoor highlights (peaks with elevation, viewpoints, observation towers,
     * shelters/huts, springs, guideposts) for the Mapy.cz-style Outdoor & Quick Trail Planner.
     */
    suspend fun outdoorLandmarks(at: LatLng, radiusMeters: Double = 7_500.0): List<Place> = withContext(Dispatchers.IO) {
        val box = bounds(at, radiusMeters.coerceIn(1_000.0, 22_000.0))
        val b = String.format(java.util.Locale.US, "%.5f,%.5f,%.5f,%.5f", box.s, box.w, box.n, box.e)
        val query = """[out:json][timeout:9];(
            node["natural"="peak"]["name"]($b);
            nwr["tourism"="viewpoint"]($b);
            nwr["man_made"="tower"]["tower:type"="observation"]($b);
            nwr["amenity"="shelter"]($b);
            nwr["tourism"~"^(alpine_hut|wilderness_hut)$"]($b);
            node["natural"="spring"]["name"]($b);
            node["information"="guidepost"]["name"]($b);
        );out center 120;"""
        val content = Overpass.queryLocal(query) ?: return@withContext emptyList()
        val elements = Json.obj(content)?.get("elements").asMaps().orEmpty()
        elements.mapNotNull { row ->
            val tags = row["tags"].asMap().orEmpty()
            if (tags["access"] in setOf("private", "no")) return@mapNotNull null
            val coord = point(row["center"].asMap() ?: row) ?: return@mapNotNull null
            val dist = coord.distanceTo(at)
            if (dist > radiusMeters) return@mapNotNull null
            val id = row["id"].long() ?: return@mapNotNull null
            val ele = (tags["ele"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            val cat = when {
                tags["natural"] == "peak" -> if (ele != null) "Peak · ${ele} m" else "Peak"
                tags["tower:type"] == "observation" -> if (ele != null) "Observation tower · ${ele} m" else "Observation tower"
                tags["tourism"] == "viewpoint" -> if (ele != null) "Viewpoint · ${ele} m" else "Viewpoint"
                tags["tourism"] in listOf("alpine_hut", "wilderness_hut") -> "Mountain hut"
                tags["amenity"] == "shelter" -> "Shelter"
                tags["natural"] == "spring" -> "Spring"
                tags["information"] == "guidepost" -> "Trail guidepost"
                else -> "Outdoor"
            }
            val rawName = (tags["name:cs"] as? String)?.takeIf { PlaceContentLanguage.czech && it.isNotBlank() }
                ?: (tags["name"] as? String)?.takeIf(String::isNotBlank)
                ?: cat
            val fullName = if (tags["natural"] == "peak" && ele != null && !rawName.contains(ele)) "$rawName ($ele m)" else rawName
            Place(
                id = "osm:${(row["type"] as? String)?.firstOrNull()?.uppercaseChar() ?: 'N'}$id",
                name = fullName,
                location = coord,
                source = "osm",
                category = cat,
                distanceMeters = dist,
                wikidataId = tags["wikidata"] as? String,
                wikipediaTag = tags["wikipedia"] as? String,
            )
        }.distinctBy { it.id }.sortedWith(
            compareBy<Place>(
                {
                    when {
                        it.category?.startsWith("Peak") == true -> 0
                        it.category?.startsWith("Observation") == true -> 1
                        it.category?.startsWith("Viewpoint") == true -> 2
                        it.category == "Mountain hut" -> 3
                        it.category == "Shelter" -> 4
                        else -> 5
                    }
                },
                { it.distanceMeters ?: Double.MAX_VALUE },
            )
        ).take(40)
    }

    private fun point(row: Map<String, Any?>): LatLng? {
        val lat = row["lat"].num() ?: return null
        val lon = row["lon"].num() ?: return null
        return LatLng(lat, lon)
    }
}
