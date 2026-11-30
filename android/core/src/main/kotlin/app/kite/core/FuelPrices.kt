package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Reader
import java.util.Locale
import java.util.zip.GZIPInputStream

object FuelPrices {
    data class Quote(val labels: List<String>, val updatedSeconds: Long, val isRegionalAverage: Boolean = false)
    internal data class Station(val position: LatLng, val quote: Quote)

    private const val GB_FEED = "https://github.com/PimpinPumpkin/Vela/releases/download/fuel-gb/fuel-gb.csv.gz"
    private const val TANK_ONO_URL = "https://m.tank-ono.cz/cz/index.php?page=cenik"
    private const val CZ_AVG_URL = "https://data.kurzy.cz/json/komodity/id[motorova-nafta;benzin-cz]mena[czk].json"
    private const val MAX_AGE = 7 * 24 * 60 * 60L

    private val lock = Mutex()
    private var checkedAt = 0L
    private var stations = emptyList<Station>()

    private val czLock = Mutex()
    private var onoCheckedAt = 0L
    private var onoQuote: Quote? = null
    private var czAvgCheckedAt = 0L
    private var czAvgQuote: Quote? = null

    private val csvComma = Regex(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)")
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

    fun isStation(place: Place): Boolean {
        if (isEvCharger(place)) return false
        if (place.fuelStation) return true
        val cat = Place.fold(place.category.orEmpty())
        if (OutdoorData.kind(cat) == "fuel") return true
        return listOf("gas station", "petrol", "fuel station", "cerpaci", "benzin", "tankstelle", "station-service")
            .any { cat.contains(it) }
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
                    distance < 85 && brand(it).isNotBlank() && brand(it) == brand(place)
            }) primary += place
        }
        return primary.sortedBy { it.location.distanceTo(origin) }
    }

    /** Backwards-compatible alias for [quotes]. */
    suspend fun ukQuotes(places: List<Place>): Map<String, Quote> = quotes(places)

    /**
     * Fetches live fuel quotes for fuel stations (strictly excluding EV chargers) across
     * Czechia (Tank ONO exact live prices + Kurzy.cz live CZ average), Austria (E-Control official API),
     * and Great Britain (GB open fuel feed).
     */
    suspend fun quotes(places: List<Place>): Map<String, Quote> {
        val candidates = places.filter { it.fuelPrice == null && isStation(it) && !isEvCharger(it) }
        if (candidates.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val out = LinkedHashMap<String, Quote>()
            val gb = candidates.filter { nearBritain(it.location) }
            val cz = candidates.filter { nearCzechia(it.location) }
            val at = candidates.filter { nearAustria(it.location) && !nearCzechia(it.location) }
            coroutineScope {
                val gbTask = async { if (gb.isNotEmpty()) fetchGbQuotes(gb) else emptyMap() }
                val czTask = async { if (cz.isNotEmpty()) fetchCzechQuotes(cz) else emptyMap() }
                val atTask = async { if (at.isNotEmpty()) fetchAustriaQuotes(at) else emptyMap() }
                out.putAll(gbTask.await())
                out.putAll(czTask.await())
                out.putAll(atTask.await())
            }
            out
        }
    }

    private suspend fun fetchGbQuotes(candidates: List<Place>): Map<String, Quote> {
        val now = System.currentTimeMillis() / 1000
        val data = lock.withLock {
            if (now - checkedAt >= if (stations.isEmpty()) 15 * 60 else 3 * 60 * 60) {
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
        // Live Kurzy.cz format: [{"kod":"benzin-cz","data":[{"den":"...","hodnota":37.33}]}, ...]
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

    private suspend fun fetchCzechQuotes(candidates: List<Place>): Map<String, Quote> {
        val now = System.currentTimeMillis() / 1000
        val hasOno = candidates.any { "ono" in Place.fold(it.name) }
        val (ono, avg) = czLock.withLock {
            if (hasOno && (onoQuote == null && now - onoCheckedAt > 300 || now - onoCheckedAt > 3600)) {
                onoCheckedAt = now
                runCatching {
                    val resp = Http.get(TANK_ONO_URL)
                    if (resp.ok) parseTankOnoHtml(resp.text, now)?.let { onoQuote = it }
                }
            }
            if (czAvgQuote == null && now - czAvgCheckedAt > 300 || now - czAvgCheckedAt > 6 * 3600) {
                czAvgCheckedAt = now
                runCatching {
                    val resp = Http.get(CZ_AVG_URL)
                    if (resp.ok) parseCzechAverageJson(resp.text, now)?.let { czAvgQuote = it }
                }
            }
            onoQuote to czAvgQuote
        }
        val out = LinkedHashMap<String, Quote>()
        for (p in candidates) {
            val folded = Place.fold(p.name)
            val q = if ("ono" in folded && ono != null) ono else avg
            if (q != null) out[p.id] = q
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
