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
    private val client = Http.client(9)
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, List<Photo>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Photo>>?): Boolean = size > 64
    }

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
    )

    private val outdoorBoostTokens = listOf(
        "rozhledna", "vyhlídka", "vyhlidka", "viewpoint", "tower", "peak", "vrchol", "hora",
        "kopec", "přístřešek", "pristresek", "shelter", "chata", "hut", "studánka", "studanka",
        "pramen", "spring", "rozcestník", "rozcestnik", "guidepost", "stezka", "trail", "lavička",
        "hrad", "zřícenina", "castle", "ruin", "vodopád", "waterfall", "skála", "rock",
    )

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

    suspend fun nearby(
        at: LatLng,
        queryName: String = "",
        profile: Profile = Profile.TRANSIT_STOP,
        maxPhotos: Int = 8,
    ): List<Photo> {
        val key = "${profile.name}:${(at.lat * 2000).roundToInt()}:${(at.lng * 2000).roundToInt()}:${Place.fold(queryName).take(24)}"
        synchronized(cacheLock) { cache[key] }?.let { return it }

        val coord = String.format(Locale.US, "%.5f|%.5f", at.lat, at.lng)
        val url = "$API?action=query&format=json&origin=*" +
            "&generator=geosearch&ggsnamespace=6" +
            "&ggscoord=${URLEncoder.encode(coord, "UTF-8")}" +
            "&ggsradius=${profile.radiusMeters}&ggslimit=${profile.limit}" +
            "&prop=imageinfo%7Ccoordinates" +
            "&iiprop=url%7Cextmetadata%7Cmime&iiurlwidth=500&iiurlheight=500&iiextmetadatafilter=Artist%7CCredit%7CLicenseShortName"

        val resp = Http.getOrNull(url, mapOf("User-Agent" to "KiteMaps/1.16 (https://github.com/Gordicek/kite-maps)"), client = client)?.takeIf { it.ok } ?: return emptyList()
        val parsed = parseResponse(resp.body, at, queryName, profile).take(maxPhotos)
        if (parsed.isNotEmpty()) synchronized(cacheLock) { cache[key] = parsed }
        return parsed
    }

    internal fun parseResponse(
        data: ByteArray,
        origin: LatLng,
        queryName: String,
        profile: Profile,
    ): List<Photo> {
        val root = Json.obj(data) ?: return emptyList()
        val pages = root["query"].asMap()?.get("pages").asMap() ?: return emptyList()
        val queryTokens = Place.fold(queryName).split(Regex("\\s+")).filter { it.length >= 3 }
        val boostTokens = if (profile == Profile.TRANSIT_STOP) transitBoostTokens else outdoorBoostTokens

        data class Scored(val photo: Photo, val score: Double)
        val results = mutableListOf<Scored>()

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
            val dist = if (lat != null && lon != null) origin.distanceTo(LatLng(lat, lon)) else profile.radiusMeters * 0.6

            var score = (profile.radiusMeters - dist).coerceAtLeast(0.0) * 0.4
            if (queryTokens.isNotEmpty()) {
                val hits = queryTokens.count { foldedTitle.contains(it) }
                score += hits * 45.0
            }
            if (boostTokens.any { foldedTitle.contains(it) }) score += 26.0
            val cleanTitle = rawTitle.substringBeforeLast('.').replace('_', ' ').trim()
            val id = (page["pageid"]?.long()?.toString() ?: rawTitle)
            results += Scored(
                Photo(
                    id = id,
                    title = cleanTitle,
                    thumbUrl = thumbUrl,
                    fullUrl = fullUrl,
                    pageUrl = pageUrl,
                    author = author,
                    license = license,
                    distanceMeters = dist,
                ),
                score = score,
            )
        }
        return results.sortedByDescending { it.score }.map { it.photo }
    }
}
