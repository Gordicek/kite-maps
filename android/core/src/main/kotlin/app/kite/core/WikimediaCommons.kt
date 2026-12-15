package app.kite.core

import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Publit-inspired Wikimedia Commons geotagged photo lookup with strict free-license filtering
 * (CC0 / Public Domain / CC BY / CC BY-SA only) and mandatory author/license attribution.
 */
object WikimediaCommons {
    enum class Profile(val radiusMeters: Int, val limit: Int) {
        TRANSIT_STOP(radiusMeters = 300, limit = 32),
        OUTDOOR_PLACE(radiusMeters = 350, limit = 16),
    }

    data class Photo(
        val id: String,
        val title: String,
        val thumbUrl: String,
        val fullUrl: String,
        val pageUrl: String,
        val author: String,
        val license: String,
        val distanceMeters: Double,
    )

    private const val API = "https://commons.wikimedia.org/w/api.php"
    private const val USER_AGENT = "KiteMaps/1.18 (https://github.com/Gordicek/kite-maps) kite-maps-android/1.18.0"
    private val client = Http.client(9)
    private val cacheLock = Any()

    private class Entry(val at: Long, val photos: List<Photo>)
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 64
    }

    /** A found photo lives for hours; "nothing here" is asked again sooner, as uploads continue. */
    private const val EMPTY_TTL_MS = 5 * 60_000L
    private const val PHOTO_TTL_MS = 6 * 60 * 60_000L

    private val allowedLicenses = listOf(
        "cc0",
        "public domain",
        "pd",
        "cc by-sa",
        "cc-by-sa",
        "cc by",
        "cc-by",
    )

    private val blockedTitleTokens = listOf(
        "logo", "icon", "map", "mapa", "diagram", "schema", "schéma", "coat of arms",
        "znak", "erb", "flag", "vlajka", "ticket", "jízdenka", "timetable", "jízdní řád",
        "poster", "plakát", "svg", "pdf", "djvu", "webm", "ogg", "mp4",
    )

    private val transitBoostTokens = listOf(
        "station", "stanice", "zastávka", "zastavka", "nádraží", "nadrazi", "metro",
        "tram", "bus", "autobus", "trolejbus", "nástupiště", "nastupiste", "platform",
        "vestibul", "podchod", "vchod", "vstup", "entrance", "underpass", "exit", "výstup",
        "zastávce", "zastavce", "zastávky", "zastavky", "nádražím", "eskalátor", "eskalator",
        "výtah", "vytah", "čekárna", "cekarana", "terminál", "terminal", "vlak", "vlaku", "vlaky",
    )

    private val outdoorBoostTokens = listOf(
        "rozhledna", "vyhlídka", "vyhlidka", "viewpoint", "tower", "peak", "vrchol", "hora",
        "kopec", "přístřešek", "pristresek", "shelter", "chata", "hut", "studánka", "studanka",
        "pramen", "spring", "rozcestník", "rozcestnik", "guidepost", "stezka", "trail", "lavička",
        "hrad", "zřícenina", "castle", "ruin", "vodopád", "waterfall", "skála", "rock",
    )

    /** Words of a stop name that say where in the town it is rather than what it is called. */
    private val genericStopWords = listOf("zastávka", "zastavka", "stanice", "autobusové", "autobusove", "autobusová", "autobusova",
        "nahradní", "nahradni", "substituce", "obec", "město", "mesto", "u", "v", "na", "nad", "pod", "centrum")

    internal fun isAllowedLicense(rawLicense: String?): Boolean {
        val norm = rawLicense?.trim()?.lowercase(Locale.ROOT)?.replace('_', ' ') ?: return false
        if (norm.isBlank()) return false
        if (norm.contains("non-commercial") || norm.contains("-nc") || norm.contains("no-derivatives") || norm.contains("-nd")) {
            return false
        }
        return allowedLicenses.any { token ->
            norm == token || norm.startsWith("$token ") || norm.startsWith("$token-") || norm.contains(token)
        }
    }

    internal fun stripHtml(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw
            .replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Wikimedia answers "Search is currently too busy" as a normal HTTP 200 with an error object,
     * at random and often. Without looking into the body that reads as "no photos here".
     */
    internal fun isApiError(body: ByteArray): Boolean {
        var i = 0
        while (i < body.size && (body[i] == ' '.code.toByte() || body[i] == '\n'.code.toByte())) i++
        if (i >= body.size || body[i] != '{'.code.toByte()) return false
        val headText = String(body, i, minOf(400, body.size - i), Charsets.ISO_8859_1)
        return headText.contains("\"error\":")
    }

    /** Up to four attempts with growing pauses; a long Retry-After gives up at once. */
    private suspend fun get(url: String): ByteArray? {
        var wait = 350L
        repeat(4) { attempt ->
            val resp = try {
                Http.getOrNull(url, mapOf("User-Agent" to USER_AGENT), client)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (resp != null) {
                if (resp.ok && !isApiError(resp.body)) return resp.body
                if (!resp.ok && resp.code !in setOf(429, 500, 502, 503, 504)) return null
                val retryAfter = resp.headers["Retry-After"]?.trim()?.toLongOrNull()?.times(1000L)
                if (retryAfter != null && retryAfter > 6_000L) return null
                wait = maxOf(wait, retryAfter ?: 0L)
            }
            if (attempt < 3) {
                kotlinx.coroutines.delay(wait)
                wait *= 2
            }
        }
        return null
    }

    /**
     * Photos of a stop or a landmark nearby. For a stop the titles matter more than the map pin:
     * the nearest geotagged files are often a batch from one afternoon somewhere else, while the
     * pictures of the platform itself carry its name. So stops search by name first and only add
     * geotagged files whose title clearly belongs to the stop.
     */
    suspend fun nearby(
        at: LatLng,
        queryName: String = "",
        profile: Profile = Profile.TRANSIT_STOP,
        maxPhotos: Int = 8,
    ): List<Photo> {
        val key = "${profile.name}:${(at.lat * 2000).roundToInt()}:${(at.lng * 2000).roundToInt()}:${Place.fold(queryName).take(24)}"
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            cache[key]?.let { entry ->
                if (now - entry.at < (if (entry.photos.isEmpty()) EMPTY_TTL_MS else PHOTO_TTL_MS)) return entry.photos
            }
        }
        val result = if (profile == Profile.TRANSIT_STOP) stopPhotos(at, queryName) else landmarkPhotos(at, queryName)
        val parsed = result.distinctBy { it.id }.take(maxPhotos)
        synchronized(cacheLock) { cache[key] = Entry(System.currentTimeMillis(), parsed) }
        return parsed
    }

    private val infoProps = "&prop=imageinfo%7Ccoordinates&iiprop=url%7Cextmetadata%7Cmime&iiurlwidth=640&iiurlheight=480" +
        "&iiextmetadatafilter=Artist%7CCredit%7CLicenseShortName"

    private suspend fun landmarkPhotos(at: LatLng, queryName: String): List<Photo> {
        val coord = String.format(Locale.US, "%.5f|%.5f", at.lat, at.lng)
        val url = "$API?action=query&format=json&generator=geosearch&ggsnamespace=6" +
            "&ggscoord=${URLEncoder.encode(coord, "UTF-8")}&ggsradius=${Profile.OUTDOOR_PLACE.radiusMeters}" +
            "&ggslimit=${Profile.OUTDOOR_PLACE.limit}$infoProps"
        val body = get(url) ?: return emptyList()
        val tokens = Place.fold(queryName).split(Regex("\\s+")).filter { it.length >= 3 }
        return parseFiles(body, at, tokens, Profile.OUTDOOR_PLACE).sortedByDescending { it.first }.map { it.second }
    }

    class StopQuery(val search: String, val required: List<String>, val locality: List<String>)

    /**
     * "Olomouc,Envelopa" is searched as "Envelopa Olomouc". A photo of the stop has to name the
     * stop itself: for "Praha hlavní nádraží" that is "hlavní" and "nádraží" (the town alone would
     * let in every picture of Prague), for "Náměstí Republiky" both words, for "Envelopa" the one.
     */
    internal fun searchQuery(name: String): StopQuery? {
        val parts = name.split(',', ';').map(String::trim).filter(String::isNotEmpty)
        val place = parts.lastOrNull() ?: return null
        val words = { text: String -> text.split(Regex("[\\s.]+")).map(String::trim).filter { it.length >= 2 } }
        val localityWords = parts.dropLast(1).flatMap(words)
        val tokens = Place.fold(place).split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        val specific = tokens.filter { it !in genericStopWords }
        val required = when {
            specific.size >= 3 -> specific.drop(1)
            else -> specific
        }
        val search = (words(place) + localityWords).take(8).joinToString(" ")
        if (search.isEmpty()) return null
        val locality = localityWords.map(Place::fold).filter { it.length >= 3 }
        return StopQuery(search, required, locality)
    }

    private suspend fun stopPhotos(at: LatLng, queryName: String): List<Photo> {
        val query = searchQuery(queryName)
        val required = query?.required.orEmpty()
        val tokens = required + (query?.locality.orEmpty())
        val scored = ArrayList<Pair<Double, Photo>>(48)
        if (query != null) {
            val searchUrl = "$API?action=query&format=json&list=search&srnamespace=6&srlimit=40&srprop=" +
                "&srsearch=${URLEncoder.encode(query.search, "UTF-8")}"
            val titles = get(searchUrl)?.let(::parseSearchTitles).orEmpty()
            if (titles.isNotEmpty()) {
                val infoUrl = "$API?action=query&format=json&titles=${URLEncoder.encode(titles.take(50).joinToString("|"), "UTF-8")}$infoProps"
                get(infoUrl)?.let { scored += parseFiles(it, at, tokens, Profile.TRANSIT_STOP) }
            }
        }
        val coord = String.format(Locale.US, "%.5f|%.5f", at.lat, at.lng)
        val geoUrl = "$API?action=query&format=json&generator=geosearch&ggsnamespace=6" +
            "&ggscoord=${URLEncoder.encode(coord, "UTF-8")}&ggsradius=${Profile.TRANSIT_STOP.radiusMeters}" +
            "&ggslimit=${Profile.TRANSIT_STOP.limit}$infoProps"
        get(geoUrl)?.let { scored += parseFiles(it, at, tokens, Profile.TRANSIT_STOP) }
        return scored
            .filter { (_, photo) -> isRelevantToStop(photo.title, required, photo.distanceMeters.takeIf { it.isFinite() }) }
            .sortedByDescending { it.first }
            .map { it.second }
    }

    /** File titles from `list=search`, in the engine's own order of relevance. */
    internal fun parseSearchTitles(data: ByteArray): List<String> {
        val search = Json.obj(data)?.get("query").asMap()?.get("search").asMaps() ?: return emptyList()
        return search.mapNotNull { row -> (row["title"] as? String)?.takeIf { it.startsWith("File:") } }
    }

    /**
     * A stop photo shows the stop: its title names it (every required word), or it plainly is a
     * station, platform or the like and sits right here. A nearby church or a batch of street
     * pictures from one afternoon never does.
     */
    internal fun isRelevantToStop(title: String, required: List<String>, distanceMeters: Double?): Boolean {
        val folded = Place.fold(title)
        if (required.isNotEmpty() && required.all { folded.contains(it) }) return true
        val transit = transitBoostTokens.any { folded.contains(it) }
        return transit && distanceMeters != null && distanceMeters <= 160.0
    }

    /**
     * (score, photo) for every usable file of an `imageinfo` answer. `index` is the rank the engine
     * sent the page with (distance for a geosearch, request order for a title lookup).
     */
    internal fun parseFiles(
        data: ByteArray,
        origin: LatLng,
        tokens: List<String>,
        profile: Profile,
    ): List<Pair<Double, Photo>> {
        val root = Json.obj(data) ?: return emptyList()
        val pages = root["query"].asMap()?.get("pages").asMap() ?: return emptyList()
        val boostTokens = if (profile == Profile.TRANSIT_STOP) transitBoostTokens else outdoorBoostTokens
        val results = mutableListOf<Pair<Double, Photo>>()

        for ((_, pageRaw) in pages) {
            val page = pageRaw.asMap() ?: continue
            val rawTitle = (page["title"] as? String)?.removePrefix("File:") ?: continue
            val foldedTitle = Place.fold(rawTitle)
            if (blockedTitleTokens.any { foldedTitle.contains(it) }) continue

            val info = page["imageinfo"].asMaps()?.firstOrNull() ?: continue
            val mime = (info["mime"] as? String)?.lowercase(Locale.ROOT).orEmpty()
            if (mime != "image/jpeg" && mime != "image/png" && mime != "image/webp") continue

            val thumbUrl = (info["thumburl"] as? String)?.takeIf { it.startsWith("https://") }
                ?: (info["url"] as? String)?.takeIf { it.startsWith("https://") }
                ?: continue
            val fullUrl = (info["url"] as? String)?.takeIf { it.startsWith("https://") } ?: thumbUrl
            val pageUrl = (info["descriptionurl"] as? String)?.takeIf { it.startsWith("https://") }
                ?: "https://commons.wikimedia.org/wiki/File:${URLEncoder.encode(rawTitle.replace(' ', '_'), "UTF-8")}"

            val ext = info["extmetadata"].asMap() ?: continue
            val license = stripHtml(ext["LicenseShortName"].asMap()?.get("value") as? String)
            if (!isAllowedLicense(license)) continue
            val author = stripHtml(ext["Artist"].asMap()?.get("value") as? String)
                .ifBlank { stripHtml(ext["Credit"].asMap()?.get("value") as? String) }
                .ifBlank { "Wikimedia Commons" }
                .take(64)

            val coords = page["coordinates"].asMaps()?.firstOrNull()
            val lat = coords?.get("lat").num()
            val lon = coords?.get("lon").num()
            val known = lat != null && lon != null
            val dist = if (known) origin.distanceTo(LatLng(lat, lon)) else profile.radiusMeters * 0.6

            var score = if (known) (profile.radiusMeters - dist).coerceAtLeast(0.0) * 0.4 else 0.0
            score += tokens.count { foldedTitle.contains(it) } * 60.0
            if (boostTokens.any { foldedTitle.contains(it) }) score += 26.0
            score += (40 - (page["index"].num()?.toInt() ?: 40)).coerceAtLeast(0) / 4.0
            val cleanTitle = rawTitle.substringBeforeLast('.').replace('_', ' ').trim()
            val id = (page["pageid"]?.long()?.toString() ?: rawTitle)
            results += score to Photo(
                id = id, title = cleanTitle, thumbUrl = thumbUrl, fullUrl = fullUrl, pageUrl = pageUrl,
                author = author, license = license, distanceMeters = if (known) dist else Double.NaN,
            )
        }
        return results
    }
}
