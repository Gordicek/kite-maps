package app.kite

import app.kite.core.Geo
import app.kite.core.LatLng
import app.kite.core.Place
import java.text.Normalizer
import kotlin.math.hypot

/**
 * Vela-grade POI decluttering & twin-hiding between Google ambient pins and OSM vector POIs.
 *
 * Works uniformly across both MapLibre and Mapbox:
 * - Normalizes names (diacritics/accents, punctuation, legal suffixes, parentheticals, branch tails,
 *   and multilingual + Czech generic category words).
 * - Detects duplicates using name equivalence, coordinate distance (80 m / 150 m), fuel-lot
 *   co-location (30 m), and viewport screen-space overlap (28 px).
 * - Computes viewport-only suppression sets so hidden OSM twins automatically reappear when the
 *   matching Google pin leaves the screen, without any arbitrary `.take(40)` truncation.
 */
internal object MapDeclutter {
    const val DEBOUNCE_FIRST_MS = 400L
    const val DEBOUNCE_SECOND_MS = 2_000L

    private const val DEDUPE_NAME_M = 80.0
    private const val DEDUPE_SAME_NAME_M = 150.0
    private const val FUEL_LOT_M = 30.0
    private const val SCREEN_OVERLAP_PX = 28.0

    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val PARENTHETICAL = Regex("\\s*\\([^)]*\\)\\s*")
    private val BRANCH_TAIL = Regex("\\s+[-–—|]\\s+.*$")
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

    private val LEGAL_SUFFIXES = setOf(
        "sro", "as", "spol", "vos", "ks", "zs", "ops", "po",
        "ltd", "llc", "inc", "corp", "gmbh", "ag", "kg", "ug", "sarl", "sas", "bv", "nv", "spa", "srl",
    )

    private val GENERIC_WORDS = setOf(
        // English
        "restaurant", "cafe", "coffee", "bar", "pub", "bistro", "pizzeria", "pizza", "bakery",
        "hotel", "hostel", "motel", "inn", "pension", "apartments", "apartment",
        "shop", "store", "market", "supermarket", "hypermarket", "grocery", "mall", "center", "centre",
        "pharmacy", "apothecary", "drugstore", "hospital", "clinic", "medical", "doctor", "dentist",
        "bank", "atm", "post", "office", "parking", "garage", "station", "gas", "fuel", "petrol", "service",
        "park", "garden", "museum", "gallery", "theatre", "theater", "cinema", "church", "cathedral", "chapel",
        "castle", "chateau", "school", "university", "library", "fitness", "gym", "club", "salon", "studio",
        "the", "and", "of", "at", "by", "in",
        // Czech / Slovak
        "restaurace", "kavarna", "kava", "hospoda", "pivnice", "vinarna", "pekarna", "pekarstvi", "cukrarna",
        "jidelna", "obcerstveni", "penzion", "ubytovani", "apartmany", "apartman",
        "obchod", "prodejna", "potraviny", "samoobsluha", "vecerka", "nakupni", "obchodni", "centrum", "galerie",
        "lekarna", "nemocnice", "poliklinika", "ordinace", "klinika", "zubar", "stomatologie",
        "banka", "bankomat", "sporitelna", "posta", "parkoviste", "garaz", "garaze",
        "cerpaci", "stanice", "benzina", "benzinka", "autoservis", "pneuservis", "automycka",
        "muzeum", "divadlo", "kino", "kostel", "katedrala", "kaple", "zamek", "hrad",
        "skola", "univerzita", "knihovna", "posilovna", "kadernictvi", "holicstvi", "kosmetika", "masaze",
        "u", "na", "v", "ve", "pod", "nad", "pri", "pro", "s", "z", "do",
        // German / Central European
        "gasthaus", "gasthof", "apotheke", "backerei", "bäckerei", "tankstelle", "bahnhof", "kirche", "schloss",
    )

    private val FUEL_BRANDS = setOf(
        "shell", "omv", "mol", "orlen", "benzina", "bp", "aral", "esso", "total", "totalenergies",
        "eurooil", "ono", "tank", "robin", "slovnaft", "eni", "agip", "jet", "avia", "q8", "texaco", "lukoil",
    )

    data class VisiblePin(
        val id: String?,
        val rawName: String,
        val location: LatLng,
        val screenX: Double,
        val screenY: Double,
        val category: String? = null,
        val isFuel: Boolean = false,
        val allNames: List<String> = emptyList(),
    )

    data class DeclutterResult(
        val hiddenOsmNames: Set<String>,
        val matchedCount: Int,
        val osmFillInRecommended: Boolean,
    )

    /** Lowercased, accent-stripped, punctuation-collapsed full name. */
    fun normalizeName(raw: String): String {
        if (raw.isBlank()) return ""
        val stripped = PARENTHETICAL.replace(raw, " ").trim()
        val nfd = Normalizer.normalize(stripped, Normalizer.Form.NFD)
        val ascii = DIACRITICS.replace(nfd, "").lowercase()
        return NON_ALNUM.replace(ascii, " ").trim()
    }

    /** Tokens with legal suffixes removed, preserving brand/place words. */
    fun cleanTokens(raw: String): List<String> {
        val withoutBranch = BRANCH_TAIL.replace(raw, "").trim()
        val normalized = normalizeName(withoutBranch)
        if (normalized.isEmpty()) return emptyList()
        return normalized.split(' ').filter { it.isNotEmpty() && it !in LEGAL_SUFFIXES }
    }

    /** Core brand/distinctive tokens with generic category words & local place names stripped. */
    fun coreName(raw: String, localGeneric: Set<String> = emptySet()): String {
        val tokens = cleanTokens(raw)
        if (tokens.isEmpty()) return ""
        val core = tokens.filter { it.length >= 2 && it !in GENERIC_WORDS && it !in localGeneric }
        return (if (core.isNotEmpty()) core else tokens).joinToString(" ")
    }

    fun isFuelCategory(category: String?, name: String = ""): Boolean {
        val c = normalizeName(category.orEmpty())
        if ("fuel" in c || "gas" in c || "petrol" in c || "cerpaci" in c || "benzin" in c || "tankstelle" in c || "charging" in c) {
            return true
        }
        val tokens = cleanTokens(name)
        return tokens.any { it in FUEL_BRANDS }
    }

    fun sameFuelLot(a: VisiblePin, b: VisiblePin, distMeters: Double): Boolean =
        distMeters <= FUEL_LOT_M && a.isFuel && b.isFuel

    /**
     * Checks whether an OSM pin and a Google pin represent the same real-world business/place.
     * Combines Vela's normalized-name equivalence, core-brand containment, fuel-lot co-location,
     * and tight screen-space collision.
     */
    fun sameBusiness(
        osm: VisiblePin,
        google: VisiblePin,
        localGeneric: Set<String> = emptySet(),
    ): Boolean {
        val distMeters = osm.location.distanceTo(google.location)
        if (distMeters > DEDUPE_SAME_NAME_M) return false

        if (sameFuelLot(osm, google, distMeters)) return true

        val osmNorm = normalizeName(osm.rawName)
        val gNorm = normalizeName(google.rawName)
        if (osmNorm.isEmpty() || gNorm.isEmpty()) return false

        // Exact normalized match up to 150 m (large supermarkets, stations, malls, parks).
        if (osmNorm == gNorm) return true

        val osmCore = coreName(osm.rawName, localGeneric)
        val gCore = coreName(google.rawName, localGeneric)
        if (osmCore.isNotEmpty() && osmCore == gCore) return true

        if (distMeters <= DEDUPE_NAME_M) {
            if (osmCore.length >= 3 && gCore.length >= 3 && (osmCore in gCore || gCore in osmCore)) {
                return true
            }
            val osmTokens = osmCore.split(' ').filter { it.length >= 3 }.toSet()
            val gTokens = gCore.split(' ').filter { it.length >= 3 }.toSet()
            if (osmTokens.isNotEmpty() && gTokens.isNotEmpty()) {
                val shared = osmTokens.intersect(gTokens)
                val smaller = minOf(osmTokens.size, gTokens.size)
                if (shared.size >= smaller && shared.any { it.length >= 4 }) return true
            }
        }

        // Tight screen-space overlap (< 28 px) with any shared distinctive token or close physical footprint (< 22 m).
        val screenDist = hypot(osm.screenX - google.screenX, osm.screenY - google.screenY)
        if (screenDist <= SCREEN_OVERLAP_PX && distMeters <= 35.0) {
            if (osmCore.length >= 3 && gCore.length >= 3) {
                val osmFirst = osmCore.substringBefore(' ')
                val gFirst = gCore.substringBefore(' ')
                if (osmFirst == gFirst && osmFirst.length >= 3) return true
            }
            if (distMeters <= 18.0 && sameBroadCategory(osm.category, google.category)) return true
        }
        return false
    }

    private fun sameBroadCategory(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        val na = normalizeName(a)
        val nb = normalizeName(b)
        if (na == nb) return true
        val food = setOf("restaurant", "cafe", "coffee", "bar", "pub", "fast", "food", "pizza", "bakery", "bistro")
        val shop = setOf("shop", "store", "supermarket", "convenience", "clothes", "bakery", "mall", "grocery")
        val health = setOf("pharmacy", "hospital", "clinic", "doctor", "dentist", "medical")
        val stay = setOf("hotel", "hostel", "motel", "guest", "lodging", "pension")
        for (bucket in listOf(food, shop, health, stay)) {
            if (bucket.any { it in na } && bucket.any { it in nb }) return true
        }
        return false
    }

    /**
     * Computes viewport-scoped OSM twins to hide given the rendered OSM POIs and rendered/in-viewport
     * Google POIs. Returns exact raw OSM names (matching `name`, `name:cs`, `name:en` values on the
     * vector tiles) so the style filter suppresses duplicates cleanly without touching unrelated POIs.
     */
    fun hideOpenTwins(
        osmPins: List<VisiblePin>,
        googlePins: List<VisiblePin>,
        density: MapPoiDensity = MapPoiDensity.BALANCED,
    ): DeclutterResult {
        if (osmPins.isEmpty() || googlePins.isEmpty()) {
            return DeclutterResult(
                hiddenOsmNames = emptySet(),
                matchedCount = 0,
                osmFillInRecommended = osmFillIn(googlePins.size, density),
            )
        }
        // Detect hyper-local repeated tokens (e.g. a town or street name appearing in >30% of visible pins)
        // so two different businesses on the same square aren't falsely merged as twins.
        val tokenCounts = HashMap<String, Int>()
        val total = osmPins.size + googlePins.size
        for (pin in osmPins) {
            for (t in cleanTokens(pin.rawName).distinct()) {
                if (t.length >= 4 && t !in GENERIC_WORDS) tokenCounts[t] = (tokenCounts[t] ?: 0) + 1
            }
        }
        for (pin in googlePins) {
            for (t in cleanTokens(pin.rawName).distinct()) {
                if (t.length >= 4 && t !in GENERIC_WORDS) tokenCounts[t] = (tokenCounts[t] ?: 0) + 1
            }
        }
        val localThreshold = maxOf(4, (total * 0.28).toInt())
        val localGeneric = tokenCounts.entries.asSequence()
            .filter { it.value >= localThreshold }
            .map { it.key }
            .toSet()

        // The largest permitted match is 150 m. Three adjacent latitude bands
        // cover that radius everywhere, including near the date line.
        fun band(pin: VisiblePin) = kotlin.math.floor(pin.location.lat * 110_000 / DEDUPE_SAME_NAME_M).toInt()
        val nearby = googlePins.groupBy(::band)
        val hidden = LinkedHashSet<String>()
        var matched = 0
        for (osm in osmPins) {
            if (osm.rawName.isBlank()) continue
            val row = band(osm)
            val isTwin = (row - 1..row + 1).any { key ->
                nearby[key]?.any { g -> sameBusiness(osm, g, localGeneric) } == true
            }
            if (isTwin) {
                matched++
                hidden += osm.rawName.trim().lowercase()
                val folded = normalizeName(osm.rawName)
                if (folded.isNotEmpty()) hidden += folded
                for (alt in osm.allNames) {
                    val trimmed = alt.trim().lowercase()
                    if (trimmed.isNotEmpty()) hidden += trimmed
                    val normAlt = normalizeName(alt)
                    if (normAlt.isNotEmpty()) hidden += normAlt
                }
            }
        }
        return DeclutterResult(
            hiddenOsmNames = hidden,
            matchedCount = matched,
            osmFillInRecommended = osmFillIn(googlePins.size, density),
        )
    }

    /**
     * Vela's `osmFillIn`: in Smart ("Both") mode, decides whether OSM should actively fill gaps
     * around the visible Google pins based on current Google pin count and density preference.
     */
    fun osmFillIn(visibleGoogleCount: Int, density: MapPoiDensity = MapPoiDensity.BALANCED): Boolean = when (density) {
        MapPoiDensity.LESS -> visibleGoogleCount < 6
        MapPoiDensity.BALANCED -> visibleGoogleCount < 28
        MapPoiDensity.MORE -> true
    }

    /** Fast non-viewport fallback when Google places arrive before the first rendered query completes. */
    fun quickSuppressionNames(places: List<Place>): Set<String> {
        if (places.isEmpty()) return emptySet()
        val out = LinkedHashSet<String>()
        for (place in places) {
            val raw = place.name.trim().lowercase()
            if (raw.length >= 2) out += raw
            val norm = normalizeName(place.name)
            if (norm.length >= 2) out += norm
            val short = BRANCH_TAIL.replace(place.name, "").trim().lowercase()
            if (short.length >= 3) out += short
        }
        return out
    }
}
