package app.kite.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** Booking links and the public train-restriction lookup used by České dráhy. */
object CzechRail {
    private const val cd = "https://www.cd.cz"
    const val restrictions = "$cd/jizdni-rad/omezeni-provozu/"
    private val zone = ZoneId.of("Europe/Prague")
    private val day = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val moment = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm", Locale.ROOT)
    private val station = Regex("""^cz-CZPTT_czptt:stop:CZ:(\d{5})(?::platform:[^:]+)?$""")
    private val trainNumber = Regex("""^(?:(?:Os|Sp|R|Rx|Ex|IC|EC|SC|EN|NJ|RJ|LE|LET|rj)\s*)?(\d{1,6})(?!\d)(?:\s|$)""", RegexOption.IGNORE_CASE)
    private val restrictionPath = Regex("""/jizdni-rad/omezeni-provozu/(?:vyluka|mimoradnost|zahranicni-vyluka|zahranicni-mimoradnost)/\d+/?""")
    private val client = Http.client(6)

    data class TrainDay(val number: String, val date: LocalDate)

    fun isCd(leg: TransitLeg): Boolean = leg.vehicle == TransitLeg.Vehicle.TRAIN &&
        leg.operator?.name?.startsWith("České dráhy") == true

    fun booking(leg: TransitLeg, czech: Boolean): String? {
        val operator = leg.operator ?: return null
        operator.ticketUrl?.let { return it }
        val timestamp = leg.scheduledDeparture ?: leg.depart
        if (timestamp == null || leg.fromName.isBlank() || leg.toName.isBlank()) return operator.salesUrl
        val local = Instant.ofEpochMilli(timestamp).atZone(zone)
        val language = if (czech) "cs" else "en"
        return when {
            isCd(leg) -> "$cd/eshop/apiform?cmdSearch=true&date=${day.format(local)}&time=${clock.format(local)}" +
                "&f=${urlEnc(leg.fromName)}&t=${urlEnc(leg.toName)}&lang=$language"
            operator.name?.startsWith("Leo Express", ignoreCase = true) == true -> {
                val from = railStation(leg.calls.firstOrNull()?.stopId) ?: return operator.salesUrl
                val to = railStation(leg.calls.lastOrNull()?.stopId) ?: return operator.salesUrl
                val host = if (czech) "https://www.leoexpress.com/cs/vysledky-vyhledavani" else "https://www.leoexpress.com/en/search-results"
                "$host?currency=CZK&lang=$language&from=$from&to=$to&date=${day.format(local)}&returnDate=" +
                    "&fromName=${urlEnc(leg.fromName)}&toName=${urlEnc(leg.toName)}"
            }
            else -> operator.salesUrl
        }
    }

    private data class RegioStations(val fetched: Long, val ids: Map<String, Long>)
    @Volatile private var regioStations: RegioStations? = null

    /** RegioJet uses its own station IDs, which its public catalog maps to railway SR70 IDs. */
    suspend fun resolveBooking(leg: TransitLeg, czech: Boolean, fallback: String): String {
        val operator = leg.operator ?: return fallback
        if (operator.ticketUrl != null || !operator.name.orEmpty().startsWith("RegioJet", ignoreCase = true) ||
            leg.vehicle != TransitLeg.Vehicle.TRAIN) return fallback
        val from = railStation(leg.calls.firstOrNull()?.stopId) ?: return fallback
        val to = railStation(leg.calls.lastOrNull()?.stopId) ?: return fallback
        val dep = leg.scheduledDeparture ?: leg.depart ?: return fallback
        val stations = regioStations?.takeIf { System.currentTimeMillis() - it.fetched in 0..43_200_000 }?.ids
            ?: Http.getOrNull("https://brn-ybus-pubapi.sa.cz/restapi/consts/locations",
                mapOf("X-Lang" to "cs"), client)?.takeIf { it.ok }?.let { parseRegioStations(it.body) }?.takeIf { it.isNotEmpty() }
                ?.also { regioStations = RegioStations(System.currentTimeMillis(), it) } ?: return fallback
        val startId = stations[from] ?: return fallback
        val endId = stations[to] ?: return fallback
        val date = Instant.ofEpochMilli(dep).atZone(zone).toLocalDate()
        val host = if (czech) "https://regiojet.cz/" else "https://regiojet.com/"
        return "$host?search=true&departureDate=$date&tariffs=REGULAR&direction=there" +
            "&fromLocationId=$startId&fromLocationType=STATION&toLocationId=$endId&toLocationType=STATION"
    }

    internal fun parseRegioStations(data: ByteArray): Map<String, Long> =
        Json.parse(data).asMaps().orEmpty().flatMap { it["cities"].asMaps().orEmpty() }
            .flatMap { it["stations"].asMaps().orEmpty() }.mapNotNull { station ->
                if (station["available"] != true || "TRAIN_STATION" !in station["stationsTypes"].asList().orEmpty()) return@mapNotNull null
                val code = station["sr70Number"].long()?.takeIf { it in 5400000L..5499999L } ?: return@mapNotNull null
                val id = station["id"].long()?.takeIf { it > 0 } ?: return@mapNotNull null
                code.toString() to id
            }.groupBy({ it.first }, { it.second })
            .mapNotNull { (code, ids) -> ids.distinct().singleOrNull()?.let { code to it } }.toMap()

    private fun railStation(stopId: String?): String? =
        stopId?.let { station.matchEntire(it)?.groupValues?.get(1) }?.let { "54$it" }

    fun lookup(leg: TransitLeg): TrainDay? {
        if (!isCd(leg)) return null
        val number = listOfNotNull(leg.trainName, leg.line).firstNotNullOfOrNull {
            trainNumber.find(it.trim())?.groupValues?.get(1)
        } ?: return null
        val departure = leg.scheduledDeparture ?: leg.depart ?: return null
        return TrainDay(number, Instant.ofEpochMilli(departure).atZone(zone).toLocalDate())
    }

    data class Restriction(val title: String, val sections: List<String>, val url: String?,
                           val from: Long?, val until: Long?) {
        fun appliesToTime(leg: TransitLeg): Boolean {
            val start = leg.depart ?: leg.scheduledDeparture ?: return true
            val end = leg.arrive?.coerceAtLeast(start) ?: start
            return (from == null || from <= end) && (until == null || until >= start)
        }
    }

    private data class CacheEntry(val fetched: Long, val notices: List<Restriction>)
    private val cache = LinkedHashMap<TrainDay, CacheEntry>()

    suspend fun serviceRestrictions(key: TrainDay): List<Restriction>? {
        val cached = synchronized(cache) { cache[key] }
        if (cached != null && System.currentTimeMillis() - cached.fetched in 0..300_000) return cached.notices
        val data = "train=${urlEnc(key.number)}&date=${day.format(key.date)}".encodeToByteArray()
        val reply = try {
            Http.post("${restrictions}Ajax_LoadDataTrain", data, "application/x-www-form-urlencoded",
                mapOf("X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json", "Referer" to restrictions), client)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!reply.ok) return null
        val parsed = parseRestrictions(reply.body) ?: return null
        synchronized(cache) {
            if (cache.size >= 48 && key !in cache) cache.remove(cache.keys.first())
            cache[key] = CacheEntry(System.currentTimeMillis(), parsed)
        }
        return parsed
    }

    internal fun parseRestrictions(data: ByteArray): List<Restriction>? {
        val root = Json.obj(data) ?: return null
        val trains = root["Trains"].asMaps() ?: return null
        return trains.flatMap { train -> train["Vyluky"].asMaps().orEmpty() + train["Mimo"].asMaps().orEmpty() }
            .mapNotNull { item ->
                val sections = item["Useky"].asList().orEmpty().filterIsInstance<String>().map(String::trim).filter(String::isNotEmpty)
                val reason = item["Icons"].asMaps().orEmpty().mapNotNull { (it["Type"] as? String)?.takeIf(String::isNotBlank) }
                val url = (item["Href"] as? String)?.takeIf(restrictionPath::matches)?.let { "$cd$it" }
                val title = reason.distinct().joinToString(" · ").ifBlank { (item["Title"] as? String).orEmpty() }
                if (sections.isEmpty() && url == null && title.isBlank()) return@mapNotNull null
                Restriction(title, sections, url, date(item["Od"]), date(item["Do"]))
            }.distinctBy { it.url ?: it }
    }

    private fun date(value: Any?): Long? = (value as? String)?.let {
        runCatching { LocalDateTime.parse(it, moment).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
    }
}
