package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Reader
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream

object FuelPrices {
    private val request = Regex(
        """\b(?:benzink\w*|pump(?:a|y|u|ou|e|ach|am|ami)?|cerpac\w*\s+stanic\w*|fuel|petrol|gas\s+stations?|tankstell\w*)\b"""
    )

    fun isFuelRequest(query: String): Boolean = request.containsMatchIn(Place.fold(query))

    data class Quote(val labels: List<String>, val updatedSeconds: Long, val isRegionalAverage: Boolean = false)

    private val priceNumber = Regex("""(\d+(?:[.,]\d+)?)""")

    /** Extracts the lowest numeric fuel price from live [quote] labels or a Google fallback label. */
    fun cheapestPrice(quote: Quote?, fallbackLabel: String? = null): Double? {
        val sources = quote?.labels?.takeIf { it.isNotEmpty() } ?: listOfNotNull(fallbackLabel)
        return sources.mapNotNull { label ->
            // Skip octane numbers like "95", "98", "E10", "B7" by stripping common fuel-type prefixes first.
            val cleaned = label.replace(Regex("""\b(?:Natural|BA|N|E|B)\s*\d+\b""", RegexOption.IGNORE_CASE), "")
            priceNumber.find(cleaned)?.groupValues?.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
                ?.takeIf { it > 0.5 && it < 500.0 }
        }.minOrNull()
    }
    internal data class Station(
        val position: LatLng,
        val quote: Quote,
        val name: String = "",
        val googlePlaceId: String? = null,
    )

    private const val GB_FEED = "https://github.com/PimpinPumpkin/Vela/releases/download/fuel-gb/fuel-gb.csv.gz"
    private const val KDE_TANKOVAT_NEAR = "https://kdetankovat.cz/api/stations/near"
    private const val TANK_ONO_URL = "https://m.tank-ono.cz/cz/index.php?page=cenik"
    private const val CESKY_BENZIN_N95 = "https://www.ceskybenzin.cz/mapa.php?typ_palivo=1"
    private const val CESKY_BENZIN_DIESEL = "https://www.ceskybenzin.cz/mapa.php?typ_palivo=3"
    private const val IPUMPUJ_N95 = "https://www.ipumpuj.cz/mapa.php?typ_palivo=1"
    private const val IPUMPUJ_DIESEL = "https://www.ipumpuj.cz/mapa.php?typ_palivo=3"
    private const val MAX_AGE = 7 * 24 * 60 * 60L
    private const val CZ_MAX_AGE_DAYS = 7L

    private val lock = Mutex()
    private var checkedAt = 0L
    private var stations = emptyList<Station>()

    private data class CzTileCache(val fetchedDay: LocalDate, val checkedAt: Long, val stations: List<Station>)
    private val czLock = Mutex()
    private val kdeTiles = LinkedHashMap<Long, CzTileCache>()
    private var onoCheckedAt = 0L
    private var onoFetchedDay: LocalDate? = null
    private var onoQuote: Quote? = null
    private var czStationsCheckedAt = 0L
    private var czFetchedDay: LocalDate? = null
    private var czStations = emptyList<Station>()
    private val globusCache = LinkedHashMap<String, Triple<LocalDate, Long, Quote>>()
    private val webFuelCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Quote>>()

    fun cachedWebQuote(key: String): Quote? {
        val now = System.currentTimeMillis()
        val entry = webFuelCache[key] ?: return null
        return if (now - entry.first <= 30 * 60_000L) entry.second else {
            webFuelCache.remove(key)
            null
        }
    }

    fun putWebQuote(key: String, quote: Quote) {
        webFuelCache[key] = System.currentTimeMillis() to quote
    }

    private data class GlobusStore(val slug: String, val pos: LatLng)
    private val globusStores = listOf(
        GlobusStore("olomouc", LatLng(49.5919, 17.2036)),
        GlobusStore("brno", LatLng(49.2610, 16.5880)),
        GlobusStore("ostrava", LatLng(49.8390, 18.1490)),
        GlobusStore("plzen", LatLng(49.7765, 13.3895)),
        GlobusStore("pardubice", LatLng(50.0562, 15.7924)),
        GlobusStore("liberec", LatLng(50.7689, 15.0168)),
        GlobusStore("chomutov", LatLng(50.4712, 13.4280)),
        GlobusStore("karlovy-vary", LatLng(50.2335, 12.8280)),
        GlobusStore("opava", LatLng(49.9482, 17.8780)),
        GlobusStore("havirov", LatLng(49.7966, 18.4190)),
        GlobusStore("ceske-budejovice", LatLng(49.0005, 14.4420)),
        GlobusStore("usti-nad-labem", LatLng(50.6400, 13.9985)),
        GlobusStore("praha-cerny-most", LatLng(50.1086, 14.5815)),
        GlobusStore("praha-zlicin", LatLng(50.0558, 14.2940)),
        GlobusStore("praha-cakovice", LatLng(50.1552, 14.5142)),
        GlobusStore("praha-sterboholy", LatLng(50.0706, 14.5415)),
    )

    private val csvComma = Regex(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")
    private val czArrayRegex = Regex("""(\[\s*\{\s*"id"\s*:.*?\}\s*\])""", RegexOption.DOT_MATCHES_ALL)
    private val czDateFmt = DateTimeFormatter.ofPattern("d.M.yyyy")
    private val currency = Regex(
        """(?:[$€£]\s*\d|\d[\d.,]*\s*(?:Kč|CZK|€|¢|£|p\s*/|zł|PLN|HUF|CHF|kr|/l))""",
        RegexOption.IGNORE_CASE,
    )

    internal fun googleLabel(value: String?): String? =
        value?.replace('\u00a0', ' ')?.replace('\u202f', ' ')?.trim()?.takeIf { it.length in 3..48 && currency.containsMatchIn(it) }

    fun isEvCharger(place: Place): Boolean {
        val cat = Place.fold(place.category.orEmpty())
        val name = Place.fold(place.name)
        return "charg" in cat || "nabij" in cat || "dobij" in cat || "ev " in cat || cat.startsWith("ev") ||
            "supercharger" in name || "ionity" in name || "wallbox" in name || "dobijeci" in name || "nabijeci" in name
    }

    private val browserHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        "Accept-Language" to "cs-CZ,cs;q=0.9,en;q=0.8",
    )

    private val fuelStationBrands = Regex("""\b(?:ono|orlen|benzina|shell|mol|omv|slovnaft|eurooil|euro oil|pap oil|eurobit|robin oil)\b""")

    fun isStation(place: Place): Boolean {
        if (isEvCharger(place)) return false
        if (place.fuelStation) return true
        val cat = Place.fold(place.category.orEmpty())
        if (OutdoorData.kind(cat) == "fuel") return true
        if (listOf("gas station", "petrol", "fuel station", "cerpaci", "benzin", "tankstelle", "station-service", "pumpa")
            .any { cat.contains(it) }) return true
        // Some mapped stations have no category or are tagged as a convenience store or rest area.
        val ambiguous = cat.isBlank() || listOf("convenience", "rest stop", "rest area", "odpociv", "smisene").any(cat::contains)
        val name = Place.fold(place.name)
        return ambiguous && nearCzechia(place.location) && fuelStationBrands.containsMatchIn(name)
    }

    private fun nearBritain(p: LatLng) = p.lat in 49.7..61.0 && p.lng in -8.3..2.0
    private fun nearCzechia(p: LatLng) = p.lat in 48.50..51.10 && p.lng in 12.05..18.90
    private fun nearAustria(p: LatLng) = p.lat in 46.35..49.05 && p.lng in 9.50..17.20

    /** Pick the main listing at each forecourt and order the stations by distance. */
    fun rankedStations(places: List<Place>, origin: LatLng): List<Place> {
        fun brand(p: Place) = Place.fold(p.name).replace(Regex("[^a-z0-9]+"), " ").trim()
            .removePrefix("cerpaci stanice ").removePrefix("benzinka ").removeSuffix(" express").trim()
        val primary = mutableListOf<Place>()
        val ordered = places.filterNot { it.permanentlyClosed || isEvCharger(it) }.sortedWith(
            compareByDescending<Place> { it.openNow == true }
                .thenByDescending { it.fuelPrice != null }
                .thenByDescending { it.source == "google" }
                .thenByDescending { it.reviewCount ?: 0 })
        for (place in ordered) {
            if (primary.none {
                val distance = it.location.distanceTo(place.location)
                it.id == place.id || it.featureId != null && it.featureId == place.featureId ||
                    distance < 20 && isStation(it) && isStation(place) ||
                    distance < 35 && brand(it).isNotBlank() && brand(it) == brand(place)
            }) primary += place
        }
        return primary.sortedBy { it.location.distanceTo(origin) }
    }

    /** Backwards-compatible alias for [quotes]. */
    suspend fun ukQuotes(places: List<Place>): Map<String, Quote> = quotes(places)

    /**
     * Fetches real per-station fuel quotes (strictly excluding EV chargers and never showing fake
     * national averages):
     * - Czechia: individual station prices from ceskybenzin.cz / ipumpuj.cz (~850 N95 + ~670 Nafta
     *   stations across ORLEN, Shell, MOL, OMV, EuroOil, Robin Oil, Globus, Makro, etc.) + live Tank ONO.
     * - Austria: official E-Control Spritpreisrechner API.
     * - Great Britain: GB open fuel CSV feed.
     */
    suspend fun quotes(places: List<Place>, forceRefresh: Boolean = false): Map<String, Quote> {
        val candidates = places.filter { (forceRefresh || it.fuelPrice == null) && isStation(it) && !isEvCharger(it) }
        if (candidates.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val out = LinkedHashMap<String, Quote>()
            val gb = candidates.filter { nearBritain(it.location) }
            val cz = candidates.filter { nearCzechia(it.location) }
            val at = candidates.filter { nearAustria(it.location) && !nearCzechia(it.location) }
            coroutineScope {
                val gbTask = async { if (gb.isNotEmpty()) fetchGbQuotes(gb, forceRefresh) else emptyMap() }
                val czTask = async { if (cz.isNotEmpty()) fetchCzechQuotes(cz, forceRefresh) else emptyMap() }
                val atTask = async { if (at.isNotEmpty()) fetchAustriaQuotes(at) else emptyMap() }
                out.putAll(gbTask.await())
                out.putAll(czTask.await())
                out.putAll(atTask.await())
            }
            out
        }
    }

    private suspend fun fetchGbQuotes(candidates: List<Place>, forceRefresh: Boolean = false): Map<String, Quote> {
        val now = System.currentTimeMillis() / 1000
        val ttl = if (stations.isEmpty() || forceRefresh) 15 * 60 else 3 * 60 * 60
        val data = lock.withLock {
            if (now - checkedAt >= ttl) {
                val incoming = try {
                    val response = Http.get(GB_FEED)
                    if (!response.ok) emptyList() else GZIPInputStream(response.body.inputStream()).bufferedReader().use(::readStations)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                if (incoming.isNotEmpty()) stations = incoming
                checkedAt = now
            }
            stations
        }
        return candidates.mapNotNull { place -> match(place.location, data, now)?.let { place.id to it } }.toMap()
    }

    internal fun parseGlobusHtml(html: String, nowSec: Long): Quote? {
        fun findFuel(pattern: String): String? {
            val m = Regex(pattern, RegexOption.IGNORE_CASE).find(html) ?: return null
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull()?.takeIf { it in 15.0..95.0 } ?: return null
            return String.format(Locale.US, "%.2f", v).replace('.', ',') + " Kč"
        }
        val n95 = findFuel("""Natural\s*95(?!\s*Plus)["',\s:]{1,20}(\d{2}[.,]\d{2})""")
            ?: findFuel("""Natural\s*95(?!\s*Plus)[^0-9]{1,80}(\d{2}[.,]\d{2})""")
        val diesel = findFuel("""Diesel(?!\s*Plus)["',\s:]{1,20}(\d{2}[.,]\d{2})""")
            ?: findFuel("""(?:Diesel|Nafta)(?!\s*Plus)[^0-9]{1,80}(\d{2}[.,]\d{2})""")
        val labels = buildList {
            n95?.let { add("N95 $it") }
            diesel?.let { add("Nafta $it") }
        }
        return if (labels.isEmpty()) null else Quote(labels, nowSec, isRegionalAverage = false)
    }

    /** Parses live per-fuel prices extracted from a Google Maps station page (innerText or bootstrap). */
    fun parseGoogleFuelSnapshot(text: String, nowSec: Long = System.currentTimeMillis() / 1000): Quote? {
        if (text.isBlank()) return null
        val clean = text.replace('\u00a0', ' ').replace('\u202f', ' ').replace(Regex("\\s+"), " ")
        fun find(pattern: String): String? {
            val m = Regex(pattern, RegexOption.IGNORE_CASE).find(clean) ?: return null
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull()?.takeIf { it in 20.0..95.0 } ?: return null
            return String.format(Locale.US, "%.2f", v).replace('.', ',') + " Kč"
        }
        val n95 = find("""(?:Natural\s*95|BA\s*95|Benz[ií]n\s*95|Regular|Unleaded|E10)[^0-9]{0,28}(\d{2}[.,]\d{1,2})\s*(?:Kč|CZK)""")
            ?: find("""(\d{2}[.,]\d{1,2})\s*(?:Kč|CZK)[^A-Za-z0-9]{0,12}(?:Natural\s*95|BA\s*95|Benz[ií]n|Regular|E10)""")
        val diesel = find("""(?:Nafta|Diesel|B7)[^0-9]{0,28}(\d{2}[.,]\d{1,2})\s*(?:Kč|CZK)""")
            ?: find("""(\d{2}[.,]\d{1,2})\s*(?:Kč|CZK)[^A-Za-z0-9]{0,12}(?:Nafta|Diesel|B7)""")
        val labels = buildList {
            n95?.let { add("N95 $it") }
            diesel?.let { add("Nafta $it") }
        }
        return if (labels.isEmpty()) null else Quote(labels, nowSec, isRegionalAverage = false)
    }

    internal fun parseTankOnoHtml(html: String, nowSec: Long): Quote? {
        // Tank ONO renders prices as `35<sup>90</sup>` (convert to `35,90` before stripping tags).
        val withDecimals = html.replace(Regex("""(\d{2,3})\s*<sup[^>]*>\s*(\d{2})\s*</sup>""", RegexOption.IGNORE_CASE), "$1,$2")
        val clean = withDecimals.replace(Regex("<[^>]+>"), " ").replace("&nbsp;", " ").replace(Regex("\\s+"), " ")
        fun findPrice(pattern: String): String? {
            val m = Regex(pattern, RegexOption.IGNORE_CASE).find(clean) ?: return null
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull()?.takeIf { it in 15.0..95.0 } ?: return null
            return String.format(Locale.US, "%.2f", v).replace('.', ',') + " Kč"
        }
        val n95 = findPrice("""(?:Natural\s*95(?!\+)|N\s*95(?!\+))[^\d]{1,25}(\d{2}[.,]\d{1,2})""")
        val diesel = findPrice("""(?:Diesel(?!\+)|Nafta(?!\+))[^\d]{1,25}(\d{2}[.,]\d{1,2})""")
        val labels = buildList {
            n95?.let { add("N95 $it") }
            diesel?.let { add("Nafta $it") }
        }
        return if (labels.isEmpty()) null else Quote(labels, nowSec, isRegionalAverage = false)
    }

    internal fun parseCzechAverageJson(body: String, nowSec: Long): Quote? {
        val items = Json.parse(body).asMaps().orEmpty()
        fun readFuel(kod: String): Double? {
            val entry = items.firstOrNull { (it["kod"] as? String).equals(kod, ignoreCase = true) } ?: return null
            val series = entry["data"].asMaps().orEmpty()
            return series.lastOrNull()?.let { (it["hodnota"] as? Number)?.toDouble() }?.takeIf { it in 15.0..95.0 }
        }
        val n95 = readFuel("benzin-cz")
        val diesel = readFuel("motorova-nafta")
        val labels = buildList {
            n95?.let { add("Ø ČR N95 ${String.format(Locale.US, "%.2f", it).replace('.', ',')} Kč") }
            diesel?.let { add("Nafta ${String.format(Locale.US, "%.2f", it).replace('.', ',')} Kč") }
        }
        return if (labels.isEmpty()) null else Quote(labels, nowSec, isRegionalAverage = true)
    }

    private data class CzEntry(val id: Long, val pos: LatLng, val name: String, val price: Double, val updatedSec: Long)

    internal fun parseCeskyBenzinStations(n95Html: String?, dieselHtml: String?, nowSec: Long): List<Station> {
        val minEpochSec = nowSec - CZ_MAX_AGE_DAYS * 86_400L
        fun extract(html: String?): List<CzEntry> {
            if (html.isNullOrBlank()) return emptyList()
            val match = czArrayRegex.find(html) ?: return emptyList()
            val arr = runCatching { Json.parse(match.groupValues[1]).asMaps() }.getOrNull().orEmpty()
            return arr.mapNotNull { m ->
                val id = (m["id"] as? Number)?.toLong() ?: (m["id"] as? String)?.toLongOrNull() ?: return@mapNotNull null
                val lat = (m["x"] as? Number)?.toDouble() ?: (m["x"] as? String)?.toDoubleOrNull() ?: return@mapNotNull null
                val lng = (m["y"] as? Number)?.toDouble() ?: (m["y"] as? String)?.toDoubleOrNull() ?: return@mapNotNull null
                val price = ((m["cena"] as? Number)?.toDouble() ?: (m["cena"] as? String)?.replace(',', '.')?.toDoubleOrNull())
                    ?.takeIf { it in 15.0..95.0 } ?: return@mapNotNull null
                val name = (m["nazev"] as? String).orEmpty().trim()
                val updatedSec = (m["z_dne"] as? String)?.trim()?.let { raw ->
                    runCatching {
                        LocalDate.parse(raw, czDateFmt).atStartOfDay(ZoneId.of("Europe/Prague")).toEpochSecond()
                    }.getOrNull()
                } ?: nowSec
                if (updatedSec < minEpochSec) return@mapNotNull null
                val pos = LatLng(lat, lng)
                if (!nearCzechia(pos)) return@mapNotNull null
                CzEntry(id, pos, name, price, updatedSec)
            }
        }
        val n95List = extract(n95Html)
        val dieselList = extract(dieselHtml)
        val byId = LinkedHashMap<Long, Pair<CzEntry?, CzEntry?>>()
        for (e in n95List) byId[e.id] = e to null
        for (e in dieselList) {
            val prev = byId[e.id]
            byId[e.id] = (prev?.first) to e
        }
        fun fmtCz(v: Double) = String.format(Locale.US, "%.2f", v).replace('.', ',') + " Kč"
        return byId.values.mapNotNull { (n, d) ->
            val ref = n ?: d ?: return@mapNotNull null
            val labels = buildList {
                n?.let { add("N95 ${fmtCz(it.price)}") }
                d?.let { add("Nafta ${fmtCz(it.price)}") }
            }
            if (labels.isEmpty()) null
            else Station(ref.pos, Quote(labels, maxOf(n?.updatedSec ?: 0L, d?.updatedSec ?: 0L)), ref.name)
        }
    }

    private data class KdeEntry(
        val id: Long,
        val pos: LatLng,
        val name: String,
        val googlePlaceId: String?,
        val price: Double,
        val updatedSec: Long,
    )

    internal fun parseKdeTankovatNear(n95Json: String?, dieselJson: String?, nowSec: Long): List<Station> {
        val minEpochSec = nowSec - CZ_MAX_AGE_DAYS * 86_400L
        fun parseIsoEpoch(raw: String?): Long? = raw?.trim()?.takeIf(String::isNotBlank)?.let { s ->
            runCatching { java.time.OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()
                ?: runCatching { java.time.Instant.parse(s).epochSecond }.getOrNull()
        }
        fun extract(json: String?): List<KdeEntry> {
            if (json.isNullOrBlank()) return emptyList()
            val root = runCatching { Json.parse(json).asMap() }.getOrNull() ?: return emptyList()
            val list = root["stations"].asMaps().orEmpty()
            return list.mapNotNull { m ->
                val id = (m["id"] as? Number)?.toLong() ?: return@mapNotNull null
                val lat = (m["lat"] as? Number)?.toDouble() ?: return@mapNotNull null
                val lng = (m["lng"] as? Number)?.toDouble() ?: return@mapNotNull null
                val priceObj = m["price"]?.asMap() ?: return@mapNotNull null
                val price = (priceObj["price_czk"] as? Number)?.toDouble()?.takeIf { it in 15.0..95.0 }
                    ?: return@mapNotNull null
                if (priceObj["stale"] == true) return@mapNotNull null
                val updatedSec = parseIsoEpoch(priceObj["updated_at"] as? String) ?: nowSec
                if (updatedSec < minEpochSec) return@mapNotNull null
                val pos = LatLng(lat, lng)
                if (!nearCzechia(pos)) return@mapNotNull null
                val title = listOfNotNull(m["brand"] as? String, m["title"] as? String, m["name"] as? String)
                    .map(String::trim).filter(String::isNotBlank).distinct().joinToString(" ")
                val placeId = (m["google_place_id"] as? String)?.trim()?.takeIf(String::isNotBlank)
                KdeEntry(id, pos, title, placeId, price, updatedSec)
            }
        }
        val n95List = extract(n95Json)
        val dieselList = extract(dieselJson)
        val byId = LinkedHashMap<Long, Pair<KdeEntry?, KdeEntry?>>()
        for (e in n95List) byId[e.id] = e to null
        for (e in dieselList) {
            val prev = byId[e.id]
            byId[e.id] = (prev?.first) to e
        }
        fun fmtCz(v: Double) = String.format(Locale.US, "%.2f", v).replace('.', ',') + " Kč"
        return byId.values.mapNotNull { (n, d) ->
            val ref = n ?: d ?: return@mapNotNull null
            val labels = buildList {
                n?.let { add("N95 ${fmtCz(it.price)}") }
                d?.let { add("Nafta ${fmtCz(it.price)}") }
            }
            if (labels.isEmpty()) null
            else Station(
                position = ref.pos,
                quote = Quote(labels, maxOf(n?.updatedSec ?: 0L, d?.updatedSec ?: 0L)),
                name = ref.name,
                googlePlaceId = ref.googlePlaceId,
            )
        }
    }

    internal fun matchCzechStation(place: Place, list: List<Station>): Quote? {
        val pid = place.placeId?.trim()?.takeIf(String::isNotBlank)
        if (pid != null) {
            list.firstOrNull { it.googlePlaceId == pid }?.let { return it.quote }
        }
        val point = place.location
        val targetBrand = brandToken(place.name)
        val nearby = list.mapNotNull { st ->
            if (kotlin.math.abs(point.lat - st.position.lat) > 0.0036 ||
                kotlin.math.abs(point.lng - st.position.lng) > 0.0055) return@mapNotNull null
            val dist = point.distanceTo(st.position)
            if (dist > 320.0) return@mapNotNull null
            val stBrand = brandToken(st.name)
            // Never attribute a different major brand's price across the street.
            if (targetBrand.isNotEmpty() && stBrand.isNotEmpty() && targetBrand != stBrand) return@mapNotNull null
            val brandMatch = targetBrand.isNotEmpty() && stBrand == targetBrand
            Triple(st, dist, brandMatch)
        }
        if (nearby.isEmpty()) return null
        // Prefer exact brand match within 320 m (newest date first, then closest);
        // otherwise accept closest station within 140 m if unambiguous.
        val brandMatched = nearby.filter { it.third }.sortedWith(
            compareByDescending<Triple<Station, Double, Boolean>> { it.first.quote.updatedSeconds }
                .thenBy { it.second },
        ).firstOrNull()
        if (brandMatched != null) return brandMatched.first.quote
        val byDist = nearby.filter { it.second <= 140.0 }.sortedWith(
            compareBy<Triple<Station, Double, Boolean>> { it.second }
                .thenByDescending { it.first.quote.updatedSeconds },
        )
        val best = byDist.firstOrNull() ?: return null
        if (byDist.getOrNull(1)?.let { it.second - best.second < 25.0 } == true) return null
        return best.first.quote
    }

    private fun brandToken(raw: String): String {
        val f = Place.fold(raw)
        return when {
            "ono" in f -> "ono"
            "orlen" in f || "benzina" in f -> "orlen"
            "shell" in f -> "shell"
            "mol" in f || "pap oil" in f || "slovnaft" in f -> "mol"
            "omv" in f -> "omv"
            "eurooil" in f || "euro oil" in f || "cepro" in f -> "eurooil"
            "robin" in f -> "robin"
            "globus" in f -> "globus"
            "makro" in f -> "makro"
            "albert" in f -> "albert"
            "tesco" in f -> "tesco"
            "km prona" in f || "km-prona" in f -> "kmprona"
            "eurobit" in f -> "eurobit"
            "avia" in f -> "avia"
            "prim" in f -> "prim"
            "bonett" in f -> "bonett"
            else -> ""
        }
    }

    private fun decodeCzHtml(body: ByteArray): String =
        runCatching { String(body, java.nio.charset.Charset.forName("windows-1250")) }.getOrElse { body.toString(Charsets.UTF_8) }

    private val kdeHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        "Accept" to "application/json",
        "Referer" to "https://kdetankovat.cz/",
    )

    private fun kdeTileKey(p: LatLng): Long {
        val latCell = kotlin.math.round(p.lat * 10.0).toLong()
        val lngCell = kotlin.math.round(p.lng * 10.0).toLong()
        return (latCell shl 32) xor (lngCell and 0xFFFFFFFFL)
    }

    private suspend fun fetchKdeTankovatArea(anchor: LatLng, today: LocalDate, now: Long, minTtl: Long): List<Station> {
        val key = kdeTileKey(anchor)
        val cached = czLock.withLock {
            kdeTiles[key]?.takeIf { it.fetchedDay == today && now - it.checkedAt < minTtl }?.stations
        }
        if (cached != null) return cached
        val latStr = String.format(Locale.US, "%.4f", anchor.lat)
        val lngStr = String.format(Locale.US, "%.4f", anchor.lng)
        val (n95Json, dieselJson) = coroutineScope {
            val n = async {
                runCatching {
                    Http.get("$KDE_TANKOVAT_NEAR?lat=$latStr&lng=$lngStr&radius_km=10&fuel=natural95&sort=distance", kdeHeaders)
                        .takeIf { it.ok }?.text
                }.getOrNull()
            }
            val d = async {
                runCatching {
                    Http.get("$KDE_TANKOVAT_NEAR?lat=$latStr&lng=$lngStr&radius_km=10&fuel=nafta&sort=distance", kdeHeaders)
                        .takeIf { it.ok }?.text
                }.getOrNull()
            }
            n.await() to d.await()
        }
        val parsed = parseKdeTankovatNear(n95Json, dieselJson, now)
        if (parsed.isNotEmpty()) {
            czLock.withLock {
                if (kdeTiles.size > 24) kdeTiles.entries.iterator().apply { if (hasNext()) { next(); remove() } }
                kdeTiles[key] = CzTileCache(today, now, parsed)
            }
        }
        return parsed
    }

    private suspend fun fetchCzechQuotes(candidates: List<Place>, forceRefresh: Boolean = false): Map<String, Quote> {
        val now = System.currentTimeMillis() / 1000
        val today = LocalDate.now(ZoneId.of("Europe/Prague"))
        val hasOno = candidates.any { "ono" in Place.fold(it.name) }
        val minTtl = if (forceRefresh) 2 * 60L else 30 * 60L

        // Cluster candidates into at most 6 spatial tiles (radius 10 km covers ~20 km diameter each) so highway corridors get full coverage.
        val tileAnchors = mutableListOf<LatLng>()
        for (p in candidates) {
            if (tileAnchors.none { it.distanceTo(p.location) <= 8_000.0 }) {
                tileAnchors += p.location
                if (tileAnchors.size >= 6) break
            }
        }

        val (kdeStations, ono) = coroutineScope {
            val kdeJob = async {
                tileAnchors.map { anchor ->
                    async { fetchKdeTankovatArea(anchor, today, now, minTtl) }
                }.flatMap { it.await() }
            }
            val onoJob = async {
                if (!hasOno) return@async null
                czLock.withLock {
                    val onoDayChanged = onoFetchedDay != today
                    if (onoQuote == null || onoDayChanged || now - onoCheckedAt >= minTtl) {
                        runCatching {
                            val resp = Http.get(TANK_ONO_URL, browserHeaders)
                            if (resp.ok) parseTankOnoHtml(resp.text, now)?.let {
                                onoQuote = it
                                onoCheckedAt = now
                                onoFetchedDay = today
                            }
                        }
                    }
                    onoQuote
                }
            }
            kdeJob.await() to onoJob.await()
        }

        val out = LinkedHashMap<String, Quote>()
        // Match against fresh live per-station Czech feed (kdetankovat.cz: Google Places + chain feeds).
        if (kdeStations.isNotEmpty()) {
            for (p in candidates) {
                matchCzechStation(p, kdeStations)?.let { out[p.id] = it }
            }
        }

        // Direct official Globus live prices (override only if fresher or missing).
        val globusHits = candidates.mapNotNull { p ->
            if ("globus" !in Place.fold(p.name)) return@mapNotNull null
            val store = globusStores.minByOrNull { it.pos.distanceTo(p.location) }
                ?.takeIf { it.pos.distanceTo(p.location) <= 2_500.0 } ?: return@mapNotNull null
            p to store
        }
        if (globusHits.isNotEmpty()) {
            val fetchedGlobus = coroutineScope {
                globusHits.map { (p, store) ->
                    async {
                        val cached = czLock.withLock {
                            globusCache[store.slug]?.takeIf { it.first == today && now - it.second < minTtl }?.third
                        }
                        val quote = cached ?: runCatching {
                            val url = "https://www.globus.cz/${store.slug}/sluzby/cerpaci-stanice-a-myci-linka"
                            val resp = Http.get(url, browserHeaders)
                            if (resp.ok) parseGlobusHtml(resp.text, now) else null
                        }.getOrNull()?.also { fresh ->
                            czLock.withLock { globusCache[store.slug] = Triple(today, now, fresh) }
                        }
                        p.id to quote
                    }
                }.mapNotNull { def -> def.await().let { (id, q) -> q?.let { id to it } } }
            }
            for ((id, q) in fetchedGlobus) {
                val existing = out[id]
                if (existing == null || q.updatedSeconds >= existing.updatedSeconds) out[id] = q
            }
        }

        // Direct official Tank ONO nationwide price list.
        if (ono != null) {
            for (p in candidates) {
                if ("ono" in Place.fold(p.name)) {
                    val existing = out[p.id]
                    if (existing == null || ono.updatedSeconds >= existing.updatedSeconds) out[p.id] = ono
                }
            }
        }

        // Fallback to ceskybenzin.cz / ipumpuj.cz ONLY for any still-unmatched stations (within 7 days).
        val remaining = candidates.filter { it.id !in out }
        if (remaining.isNotEmpty()) {
            val fallbackData = czLock.withLock {
                val dayChanged = czFetchedDay != today
                if (czStations.isEmpty() || dayChanged || now - czStationsCheckedAt >= minTtl) {
                    val parsed = coroutineScope {
                        val n95Deferred = async {
                            runCatching { Http.get(CESKY_BENZIN_N95, browserHeaders).takeIf { it.ok }?.body?.let(::decodeCzHtml) }.getOrNull()
                                ?.takeIf { czArrayRegex.containsMatchIn(it) }
                                ?: runCatching { Http.get(IPUMPUJ_N95, browserHeaders).takeIf { it.ok }?.body?.let(::decodeCzHtml) }.getOrNull()
                        }
                        val dieselDeferred = async {
                            runCatching { Http.get(CESKY_BENZIN_DIESEL, browserHeaders).takeIf { it.ok }?.body?.let(::decodeCzHtml) }.getOrNull()
                                ?.takeIf { czArrayRegex.containsMatchIn(it) }
                                ?: runCatching { Http.get(IPUMPUJ_DIESEL, browserHeaders).takeIf { it.ok }?.body?.let(::decodeCzHtml) }.getOrNull()
                        }
                        parseCeskyBenzinStations(n95Deferred.await(), dieselDeferred.await(), now)
                    }
                    if (parsed.isNotEmpty()) {
                        czStations = parsed
                        czStationsCheckedAt = now
                        czFetchedDay = today
                    }
                }
                czStations
            }
            for (p in remaining) {
                matchCzechStation(p, fallbackData)?.let { out[p.id] = it }
            }
        }
        return out
    }

    private suspend fun fetchAustriaQuotes(candidates: List<Place>): Map<String, Quote> {
        val anchor = candidates.first().location
        val now = System.currentTimeMillis() / 1000
        suspend fun loadType(fuelType: String): List<Pair<LatLng, Double>> {
            val url = "https://api.e-control.at/sprit/1.0/search/gas-stations/by-address?latitude=${anchor.lat.plain()}&longitude=${anchor.lng.plain()}&fuelType=$fuelType&includeClosed=true"
            val resp = runCatching { Http.get(url) }.getOrNull() ?: return emptyList()
            if (!resp.ok) return emptyList()
            val arr = Json.parse(resp.text).asList().orEmpty()
            return arr.mapNotNull { item ->
                val m = item.asMap() ?: return@mapNotNull null
                val loc = m["location"]?.asMap() ?: return@mapNotNull null
                val lat = (loc["latitude"] as? Number)?.toDouble() ?: return@mapNotNull null
                val lng = (loc["longitude"] as? Number)?.toDouble() ?: return@mapNotNull null
                val price = m["prices"].asMaps()?.firstNotNullOfOrNull { (it["amount"] as? Number)?.toDouble() }
                    ?.takeIf { it in 0.8..4.5 } ?: return@mapNotNull null
                LatLng(lat, lng) to price
            }
        }
        val (sup, die) = coroutineScope {
            val s = async { loadType("SUP") }
            val d = async { loadType("DIE") }
            s.await() to d.await()
        }
        if (sup.isEmpty() && die.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Quote>()
        for (p in candidates) {
            val sPrice = sup.filter { it.first.distanceTo(p.location) <= 120.0 }.minByOrNull { it.first.distanceTo(p.location) }?.second
            val dPrice = die.filter { it.first.distanceTo(p.location) <= 120.0 }.minByOrNull { it.first.distanceTo(p.location) }?.second
            val labels = buildList {
                sPrice?.let { add("E5 ${String.format(Locale.US, "%.3f", it).replace('.', ',')} €") }
                dPrice?.let { add("Diesel ${String.format(Locale.US, "%.3f", it).replace('.', ',')} €") }
            }
            if (labels.isNotEmpty()) out[p.id] = Quote(labels, now)
        }
        return out
    }

    internal fun match(point: LatLng, stations: List<Station>, now: Long): Quote? {
        val nearby = stations.mapNotNull { station ->
            if (kotlin.math.abs(point.lat - station.position.lat) > 0.001 ||
                kotlin.math.abs(point.lng - station.position.lng) > 0.002) return@mapNotNull null
            val distance = point.distanceTo(station.position)
            if (distance <= 75) station to distance else null
        }.sortedBy { it.second }
        val (best, distance) = nearby.firstOrNull() ?: return null
        if (nearby.getOrNull(1)?.let { it.second - distance < 25 } == true) return null
        return best.quote.takeIf { now - it.updatedSeconds in -3600..MAX_AGE }
    }

    internal fun readStations(reader: Reader): List<Station> {
        val csv = reader.buffered()
        val columns = csv.readLine()?.split(',').orEmpty()
        if (!columns.containsAll(listOf("lat", "lng", "e10", "updated"))) return emptyList()
        val indices = columns.withIndex().associate { it.value to it.index }
        return csv.lineSequence().take(20_000).mapNotNull { line ->
            val fields = line.split(csvComma)
            fun field(key: String) = indices[key]?.let(fields::getOrNull)?.trim()?.trim('"')
            val lat = field("lat")?.toDoubleOrNull() ?: return@mapNotNull null
            val lng = field("lng")?.toDoubleOrNull() ?: return@mapNotNull null
            val updated = field("updated")?.toLongOrNull() ?: return@mapNotNull null
            val position = LatLng(lat, lng)
            if (!nearBritain(position)) return@mapNotNull null
            val values = listOf("e10" to "E10", "e5" to "E5", "b7s" to "Diesel", "b7p" to "Premium diesel").mapNotNull fuel@{ (column, label) ->
                val price = field(column)?.toDoubleOrNull()?.takeIf { it in 60.0..450.0 } ?: return@fuel null
                val formatted = String.format(Locale.UK, "%.1f", price).removeSuffix(".0")
                "$label $formatted p/L"
            }
            if (values.isEmpty()) null else Station(position, Quote(values, updated))
        }.toList()
    }
}
