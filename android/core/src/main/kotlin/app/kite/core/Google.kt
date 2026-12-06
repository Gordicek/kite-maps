package app.kite.core

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import java.io.IOException

class KiteError(message: String, val statusCode: Int? = null) : IOException(message) {
    companion object {
        fun http(code: Int) = KiteError("The server answered with error $code.", code)
        fun unexpected() = KiteError("The search answer came back in a shape Kite doesn't understand.")
    }
}

/** Locale for names, hours, and reviews. Routing instructions keep their own language handling. */
object PlaceContentLanguage {
    @Volatile var czech: Boolean = false
}

/**
 * Keyless Google Maps web search, the way Vela's Android extractor does it: warm a session once
 * (cookies), then call `/search?tbm=map` with Vela's `pb` and a desktop Chrome header set. No key
 * and no account. EU consent cookies are pre-seeded so no consent wall appears.
 */
class GoogleClient {
    companion object {
        val shared = GoogleClient()
        const val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36"
        const val secChUa = "\"Not:A-Brand\";v=\"8\", \"Chromium\";v=\"156\", \"Google Chrome\";v=\"156\""
        const val searchEndpoint = "https://www.google.com/search?tbm=map&authuser=0&hl=en-GB&gl=gb"
        const val directionsEndpoint = "https://www.google.com/maps/preview/directions?authuser=0&hl=en-GB&gl=gb"
        const val suggestEndpoint = "https://www.google.com/s?tbm=map&gs_ri=maps&suggest=p&authuser=0&hl=en-GB&gl=gb"
        const val suggestPb = "!2i5!4m12!1m3!1d{SPAN}!2d{LNG}!3d{LAT}!2m3!1f0!2f0!3f0!3m2!1i1024!2i768!4f13.1" +
            "!7i20!10b1!12m6!1m2!18b1!30b1!2m2!1i203!2i100!19m4!1m3!1i1!2i1!3i1!20m1!1e1"
        const val sessionWarmUrl = "https://www.google.com/maps?hl=en-GB&gl=gb"
        private const val acceptLanguage = "en-GB,en;q=0.9"
    }

    private fun placeUrl(url: String): String = if (PlaceContentLanguage.czech)
        url.replace(Regex("([?&])hl=[^&]+"), "$1hl=cs")
            .replace(Regex("([?&])gl=[^&]+"), "$1gl=cz")
        else url

    private fun languageHeader(url: String): String =
        if (url.contains("&hl=cs&")) "cs-CZ,cs;q=0.9,en;q=0.5" else acceptLanguage

    private val cookies = Http.MemoryCookies(listOf("SOCS" to "CAESHAgBEhIaAB", "CONSENT" to "YES+").map { (n, v) ->
        Cookie.Builder().domain("google.com").path("/").name(n).value(v).secure()
            .expiresAt(System.currentTimeMillis() + 365L * 86_400_000).build()
    })
    private val client = Http.client(15, cookies)
    private val warmLock = Mutex()
    @Volatile private var warmed = false
    private var ech = 0

    /** Search Google around [center]; a full first page fetches pages two and three too, as Vela does. */
    suspend fun search(query: String, center: LatLng, spanMeters: Double?, pages: Int = 3): List<Place> = coroutineScope {
        warm()
        val first = page(query, center, spanMeters, 0)
        if (pages <= 1 || first.size < 18) return@coroutineScope first
        val more = (1 until pages).map { i -> async { runCatching { page(query, center, spanMeters, 20 * i) }.getOrDefault(emptyList()) } }.awaitAll()
        val seen = first.map { it.id }.toMutableSet()
        first + more.flatten().filter { seen.add(it.id) }
    }

    /** A first page for interactive search, even if the cookie warmup is still pending. */
    suspend fun quickSearch(query: String, center: LatLng, span: Double): List<Place> {
        kotlinx.coroutines.withTimeoutOrNull(850) { warm() }
        return page(query, center, span, 0)
    }

    /** Quietly warms the Google cookie session at startup so first POI/ETA calls don't wait. */
    suspend fun prewarm() { warm() }

    private val ambientParseGate = kotlinx.coroutines.sync.Semaphore(4)

    /** Deep single-page ambient map POI search (up to 60 results per category, zoom-tracked, slim parsing to prevent OOM). */
    suspend fun searchAmbient(query: String, center: LatLng, spanMeters: Double, pageSize: Int = 60): List<Place> {
        val url = searchUrl(query, center, spanMeters, offset = 0, pageSize = pageSize, zoomTrack = true)
        val referer = "https://www.google.com/maps/"
        val body = try {
            get(url, referer, true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: KiteError) {
            if (error.statusCode != 401 && error.statusCode != 403) throw error
            kotlinx.coroutines.withTimeoutOrNull(850) { warm() }
            get(url, referer, true)
        }
        return ambientParseGate.withPermit {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            SearchParser.parse(GoogleJSON.parse(body) ?: throw KiteError.unexpected(), center, slim = true)
        }
    }

    private data class BusySnapshot(val days: List<BusyDay>, val expiresAt: Long, val retried: Boolean)
    private val busyCache = object : LinkedHashMap<String, BusySnapshot>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BusySnapshot>?) = size > 80
    }

    private data class PriceSnapshot(val info: Triple<String?, Int?, Int?>?, val expiresAt: Long)
    private val priceCache = object : LinkedHashMap<String, PriceSnapshot>(120, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PriceSnapshot>?) = size > 120
    }

    private fun previewPlaceUrl(featureId: String, at: LatLng): String {
        val pb = "!1m17!1s${featureId.replace("!", "")}!3m12!1m3!1d1000!2d${at.lng.plain()}!3d${at.lat.plain()}!2m3!1f0!2f0!3f0!3m2!1i1024!2i768!4f13.1!4m2!3d${at.lat.plain()}!4d${at.lng.plain()}!12m4!2m3!1i360!2i120!4i8!13m1!1e1!16m1!1b1"
        return placeUrl("https://www.google.com/maps/preview/place?authuser=0&hl=en-GB&gl=gb") + "&pb=" + enc(pb)
    }

    private fun previewPlaceFullUrl(featureId: String, at: LatLng): String {
        val cleanId = featureId.replace("!", "")
        val lat = at.lat.plain()
        val lng = at.lng.plain()
        val pb = "!1m17!1s$cleanId!3m12!1m3!1d500!2d$lng!3d$lat!2m3!1f0!2f0!3f0!3m2!1i1024!2i768!4f13.1!4m2!3d$lat!4d$lng" +
            "!12m4!2m3!1i360!2i120!4i8!13m57!2m2!1i203!2i100!3m2!2i4!5b1!6m6!1m2!1i86!2i86!1m2!1i408!2i240" +
            "!7m42!1m3!1e1!2b0!3e3!1m3!1e2!2b1!3e2!1m3!1e2!2b0!3e3!1m3!1e8!2b0!3e3!1m3!1e10!2b0!3e3" +
            "!1m3!1e10!2b1!3e2!1m3!1e9!2b1!3e2!1m3!1e10!2b0!3e3!1m3!1e10!2b1!3e2!1m3!1e10!2b0!3e4!2b1!4b1!9b0" +
            "!14m5!1s!4m1!2i5210!7e81!12e3!15m109!1m31!4e2!13m9!2b1!3b1!4b1!6i1!8b1!9b1!14b1!20b1!25b1" +
            "!18m19!3b1!4b1!5b1!6b1!9b1!12b1!13b1!14b1!17b1!20b1!21b1!22b1!25b1!27m1!1b0!28b0!32b1!33m1!1b1" +
            "!10m1!8e3!11m1!3e1!14m1!3b0!17b1!20m2!1e3!1e6!24b1!25b1!26b1!27b1!29b1!30m1!2b1!36b1!37b1" +
            "!39m3!2m2!2i1!3i1!43b1!52b1!54m1!1b1!55b1!56m1!1b1!61m2!1m1!1e1!65m5!3m4!1m3!1m2!1i224!2i298" +
            "!72m22!1m8!2b1!5b1!7b1!12m4!1b1!2b1!4m1!1e1!4b1!8m10!1m6!4m1!1e1!4m1!1e3!4m1!1e4!3sother_user_reviews" +
            "!6m1!1e1!9b1!89b1!98m3!1b1!2b1!3b1!103b1!113b1!114m3!1b1!2m1!1b1!117b1!122m1!1b1!125b0!126b1!127b1" +
            "!21m0!22m1!1e81!30m0!34m5!7b1!10b1!14b1!15m1!1b0!37i715"
        return placeUrl("https://www.google.com/maps/preview/place?authuser=0&hl=en-GB&gl=gb") + "&pb=" + enc(pb)
    }

    /**
     * Fetches restaurant price tier (`1..4`) and median per-person spend (`"400–500 Kč"`) from
     * `/maps/preview/place`, falling back to structured review attributes (`E:CZK_...`) when
     * Google's search list omits `p[4][1]` / `p[4][10]`.
     */
    suspend fun placePrice(place: Place): Triple<String?, Int?, Int?>? {
        val fid = place.featureId ?: return null
        val cacheKey = "$fid:${if (PlaceContentLanguage.czech) "cs" else "en"}"
        val now = System.currentTimeMillis()
        synchronized(priceCache) {
            priceCache[cacheKey]?.takeIf { it.expiresAt > now }?.let { return it.info }
        }
        warm()
        val body = runCatching { get(previewPlaceFullUrl(fid, place.location), "https://www.google.com/maps/", true) }
            .getOrElse { e -> if (e is CancellationException) throw e; return null }
        val root = GoogleJSON.parse(body) ?: return null
        val parsed = PlacePriceParser.extractFromPreview(root)
        val hasPrice = parsed.first != null || parsed.second != null
        val stored = parsed.takeIf { hasPrice }
        val ttl = if (hasPrice) 30 * 60_000L else 5 * 60_000L
        synchronized(priceCache) { priceCache[cacheKey] = PriceSnapshot(stored, now + ttl) }
        return stored
    }

    /** Fast direct `/maps/preview/place` + focused search for popular times, with warmed desktop Chromium fallback. */
    suspend fun popularTimes(
        place: Place, waitForSecondReply: Boolean, browserLookup: (suspend (String) -> String?)? = null,
    ): List<BusyDay> {
        if (place.popularTimes.isNotEmpty()) return place.popularTimes
        val id = place.featureId ?: return emptyList()
        synchronized(busyCache) {
            busyCache[id]?.takeIf {
                it.expiresAt > System.currentTimeMillis() && (it.days.isNotEmpty() || it.retried || !waitForSecondReply)
            }
        }?.let { return it.days }
        val address = place.address.orEmpty().replace(',', ' ').replace(Regex("\\s+"), " ").trim()
        val query = listOf(place.name, address).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) return emptyList()
        var authoritativeReply = false
        suspend fun lookup(retry: Boolean): List<BusyDay> = try {
            warm()
            if (!retry) {
                val directBody = runCatching { get(previewPlaceUrl(id, place.location), "https://www.google.com/maps/", true) }.getOrNull()
                val directChart = directBody?.let(GoogleJSON::parse)?.let { GooglePlaceMedia.previewPopularTimes(it, id) }
                if (!directChart.isNullOrEmpty()) {
                    authoritativeReply = true
                    return directChart
                }
                val url = searchUrl(query, place.location, spanMeters = 350.0, offset = 0)
                val body = get(url, "https://www.google.com/maps/", true)
                val chart = SearchParser.popularTimesFor(GoogleJSON.parse(body), id)
                if (!chart.isNullOrEmpty()) authoritativeReply = true
                chart.orEmpty()
            } else {
                val url = searchUrl(query, place.location, spanMeters = 350.0, offset = 0)
                val body = if (browserLookup != null) browserLookup(url) else get(url, "https://www.google.com/maps/", true)
                val chart = if (body?.startsWith("maps-bootstrap:") == true) {
                    GooglePlaceMedia.listingPopularTimes(body.removePrefix("maps-bootstrap:"), id).takeIf { it.isNotEmpty() }
                } else SearchParser.popularTimesFor(body?.let(GoogleJSON::parse), id)
                if (!chart.isNullOrEmpty()) authoritativeReply = true
                chart.orEmpty()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val result = resolvePopularTimes(waitForSecondReply, ::lookup) { kotlinx.coroutines.delay(900) }
        if (authoritativeReply || result.isNotEmpty()) {
            val ttl = if (result.isEmpty()) 3 * 60_000L else 15 * 60_000L
            synchronized(busyCache) { busyCache[id] = BusySnapshot(result, System.currentTimeMillis() + ttl, waitForSecondReply) }
        }
        return result
    }

    private suspend fun page(
        query: String, center: LatLng, spanMeters: Double?, offset: Int, pageSize: Int = 20, zoomTrack: Boolean = false,
    ): List<Place> =
        SearchParser.parse(GoogleJSON.parse(get(searchUrl(query, center, spanMeters, offset, pageSize, zoomTrack), "https://www.google.com/", true))
            ?: throw KiteError.unexpected(), center)

    private fun searchUrl(
        query: String, center: LatLng, spanMeters: Double?, offset: Int, pageSize: Int = 20, zoomTrack: Boolean = false,
    ): String {
        val pb = SearchPb.build(query, center, spanMeters, offset, pageSize, zoomTrack)
        return placeUrl(searchEndpoint) + "&q=" + enc(query) + "&pb=" + enc(pb)
    }

    /** Google's autocomplete while typing: places with a position, and suggested searches. */
    suspend fun suggest(query: String, near: LatLng, spanMeters: Double = 20_000.0): SuggestParser.Result {
        warm()
        ech += 1
        val span = spanMeters.coerceIn(2_000.0, 500_000.0)
        val pb = suggestPb.replace("{SPAN}", span.toString()).replace("{LNG}", near.lng.plain()).replace("{LAT}", near.lat.plain())
        val body = get(placeUrl(suggestEndpoint) + "&pb=" + enc(pb) + "&q=" + enc(query) + "&tch=1&ech=$ech", "https://www.google.com/", true)
        return SuggestParser.parse(body, near)
    }

    /** Driving, cycling or walking routes with live traffic times, alternates first-to-last. */
    suspend fun directions(
        origin: LatLng, destination: LatLng, mode: TravelMode,
        avoidHighways: Boolean = false, avoidTolls: Boolean = false, via: List<LatLng> = emptyList(),
    ): List<Route> {
        val body = directionsBody(origin, destination, mode, avoidHighways, avoidTolls, via)
        val root = GoogleJSON.parse(body) ?: throw KiteError.unexpected()
        return DirectionsParser.parse(root, mode).filter { route ->
            route.polyline.first().distanceTo(origin) <= 500 && route.polyline.last().distanceTo(destination) <= 500
        }
    }

    suspend fun directionsBody(
        origin: LatLng, destination: LatLng, mode: TravelMode,
        avoidHighways: Boolean = false, avoidTolls: Boolean = false, via: List<LatLng> = emptyList(),
    ): String {
        warm()
        val pb = DirectionsPb.build(origin, destination, mode, avoidHighways, avoidTolls, via)
        return get(directionsEndpoint + "&pb=" + enc(pb), "https://www.google.com/", true)
    }

    suspend fun reviews(featureId: String): List<PlaceReview> = reviewsPage(featureId).reviews

    suspend fun reviewsPage(featureId: String, token: String? = null): PlaceReviewPage {
        val legacyOffset = token?.takeIf { it.startsWith("legacy:") }?.substringAfter(':')?.toIntOrNull()
        val url = GoogleReviews.url(featureId, offset = legacyOffset ?: 0)?.let(::placeUrl) ?: return PlaceReviewPage(emptyList())
        warm()
        if (legacyOffset != null) return legacyReviews(url, legacyOffset)
        val request = GooglePlaceMedia.reviewFeedRequest(featureId, token.orEmpty())
        val page = try {
            if (request == null) PlaceReviewPage(emptyList()) else GooglePlaceMedia.reviewPage(placeBatch("qv9Egd", request))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (token != null) throw KiteError.unexpected()
            PlaceReviewPage(emptyList())
        }
        val feed = page.reviews
        if (token != null || page.nextToken != null) return page
        val legacy = try {
            legacyReviews(url, 0)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PlaceReviewPage(emptyList())
        }
        val both = (feed + legacy.reviews).distinctBy { Triple(it.author, it.stars, it.text) }
        if (both.isNotEmpty()) return PlaceReviewPage(both, legacy.nextToken)
        return PlaceReviewPage(emptyList())
    }

    /**
     * Paginates reviews until at least [targetTextCount] reviews with non-blank text are collected
     * (or [maxPages] additional pages / end of feed are reached). Used by AI review summaries and Q&A.
     */
    suspend fun reviewsForAi(
        featureId: String,
        existing: List<PlaceReview>,
        startToken: String?,
        targetTextCount: Int = 30,
        maxPages: Int = 3,
    ): Pair<List<PlaceReview>, String?> {
        val merged = existing.toMutableList()
        val seen = existing.mapTo(HashSet()) { it.id ?: "${it.author}|${it.stars}|${it.text}" }
        fun textCount() = merged.count { !it.text.isNullOrBlank() }
        var token = startToken
        var fetchedPages = 0

        if (merged.isEmpty() && token == null) {
            val first = runCatching { reviewsPage(featureId) }.getOrElse { e ->
                if (e is CancellationException) throw e
                return merged to null
            }
            for (r in first.reviews) {
                val key = r.id ?: "${r.author}|${r.stars}|${r.text}"
                if (seen.add(key)) merged += r
            }
            token = first.nextToken
            fetchedPages++
        }

        while (token != null && textCount() < targetTextCount && fetchedPages < maxPages) {
            val currentToken = token
            val page = try {
                reviewsPage(featureId, currentToken)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                break
            }
            var added = 0
            for (r in page.reviews) {
                val key = r.id ?: "${r.author}|${r.stars}|${r.text}"
                if (seen.add(key)) {
                    merged += r
                    added++
                }
            }
            fetchedPages++
            val next = page.nextToken
            if (next == null || next == currentToken || added == 0) {
                token = null
                break
            }
            token = next
        }
        return merged to token
    }

    private suspend fun legacyReviews(url: String, offset: Int): PlaceReviewPage =
        GooglePlaceMedia.legacyReviewPage(GoogleJSON.parse(get(url, "https://www.google.com/", true)), offset)

    suspend fun photos(featureId: String): List<String> {
        val request = GooglePlaceMedia.photoRequest(featureId) ?: return emptyList()
        warm()
        return GooglePlaceMedia.photos(placeBatch("hspqX", request))
    }

    private suspend fun placeBatch(rpc: String, request: String): String {
        val url = placeUrl("https://www.google.com/maps/_/MapsWizUi/data/batchexecute?rpcids=$rpc&source-path=%2Fmaps&hl=en&gl=us&rt=c")
        val response = Http.post(url, ("f.req=" + urlEnc(request)).toByteArray(), "application/x-www-form-urlencoded",
            mapOf("User-Agent" to userAgent, "Accept-Language" to languageHeader(url), "Origin" to "https://www.google.com", "Referer" to "https://www.google.com/maps/",
                "X-Same-Domain" to "1", "x-maps-diversion-context-bin" to "CAE="), client)
        if (!response.ok) throw KiteError.http(response.code)
        return response.text
    }

    private suspend fun warm() = warmLock.withLock {
        if (warmed) return@withLock
        // Only counts once Google answered: opened with no signal, try again on the next search.
        try {
            get(sessionWarmUrl, null, false)
            warmed = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    private suspend fun get(url: String, referer: String?, xhr: Boolean): String {
        val h = mutableMapOf(
            "User-Agent" to userAgent,
            "Accept" to if (xhr) "*/*" else "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            "Accept-Language" to languageHeader(url),
            "Sec-CH-UA" to secChUa,
            "Sec-CH-UA-Mobile" to "?0",
            "Sec-CH-UA-Platform" to "\"Windows\"",
            "Sec-Fetch-Dest" to if (xhr) "empty" else "document",
            "Sec-Fetch-Mode" to if (xhr) "cors" else "navigate",
            "Sec-Fetch-Site" to if (xhr) "same-origin" else "none",
        )
        if (referer != null) h["Referer"] = referer
        val r = Http.get(url, h, client)
        if (!r.ok) throw KiteError.http(r.code)
        return r.text
    }

    /** Percent-encoding like the iPhone app's: everything but unreserved and a few safe marks. */
    private fun enc(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            if (c < 0x80 && (ch.isLetterOrDigit() || ch in "-._~!$'()*,;:@/")) sb.append(ch)
            else sb.append(String.format("%%%02X", c))
        }
        return sb.toString()
    }
}

/** Builds the `pb` parameter for Google's `/search?tbm=map` (port of Vela's SearchPb). */
object SearchPb {
    const val minSpanMeters = 1_000.0

    const val template = "!1s{QUERY}!4m8!1m3!1d25229.167291701906!2d{LNG}!3d{LAT}!3m2!1i1024!2i768!4f13.1!7i20!10b1!" +
        "12m52!1m5!18b1!30b1!31m1!1b1!34e1!2m4!5m1!6e2!20e3!39b1!6m25!32i1!49b1!63m0!66b1!85b1!114b" +
        "1!149b1!206b1!209b1!212b1!216b1!222b1!223b1!232b1!234b1!235b1!244b1!246b1!250b1!253b1!260b" +
        "1!266b1!273b1!281b1!291m0!10b1!12b1!13b1!14b1!16b1!17m1!3e1!20m3!5e2!6b1!14b1!46m1!1b0!96b" +
        "1!99b1!19m4!2m3!1i360!2i120!4i8!20m57!2m2!1i203!2i100!3m2!2i4!5b1!6m6!1m2!1i86!2i86!1m2!1i" +
        "408!2i240!7m33!1m3!1e1!2b0!3e3!1m3!1e2!2b1!3e2!1m3!1e2!2b0!3e3!1m3!1e8!2b0!3e3!1m3!1e10!2b" +
        "0!3e3!1m3!1e10!2b1!3e2!1m3!1e10!2b0!3e4!1m3!1e9!2b1!3e2!2b1!9b0!15m8!1m7!1m2!1m1!1e2!2m2!1" +
        "i195!2i195!3i20!15i9937!24m107!1m25!13m9!2b1!3b1!4b1!6i1!8b1!9b1!14b1!20b1!25b1!18m14!3b1!" +
        "4b1!5b1!6b1!13b1!14b1!17b1!21b1!22b1!32b1!33m1!1b1!34b1!36e2!10m1!8e3!11m1!3e1!17b1!20m2!1" +
        "e3!1e6!24b1!25b1!26b1!27b1!29b1!30m1!2b1!36b1!37b1!39m3!2m2!2i1!3i1!43b1!52b1!54m1!1b1!55b" +
        "1!56m1!1b1!61m2!1m1!1e1!65m5!3m4!1m3!1m2!1i224!2i298!72m22!1m8!2b1!5b1!7b1!12m4!1b1!2b1!4m" +
        "1!1e1!4b1!8m10!1m6!4m1!1e1!4m1!1e3!4m1!1e4!3sother_user_google_review_posts__and__hotel_an" +
        "d_vr_partner_review_posts!6m1!1e1!9b1!89b1!90m2!1m1!1e2!98m3!1b1!2b1!3b1!103b1!113b1!114m3" +
        "!1b1!2m1!1b1!117b1!122m1!1b1!126b1!127b1!128m1!1b0!26m4!2m3!1i80!2i92!4i8!30m28!1m6!1m2!1i" +
        "0!2i0!2m2!1i530!2i768!1m6!1m2!1i974!2i0!2m2!1i1024!2i768!1m6!1m2!1i0!2i0!2m2!1i1024!2i20!1" +
        "m6!1m2!1i0!2i748!2m2!1i1024!2i768!34m19!2b1!3b1!4b1!6b1!8m6!1b1!3b1!4b1!5b1!6b1!7b1!9b1!12" +
        "b1!14b1!20b1!23b1!25b1!26b1!31b1!37m1!1e81!42b1!49m10!3b1!6m2!1b1!2b1!7m2!1e3!2b1!8b1!9b1!" +
        "10e2!50m3!2e2!3m1!3b1!61b1!67m5!7b1!10b1!14b1!15m1!1b0!69i782!77b1"

    fun build(
        query: String, center: LatLng, spanMeters: Double? = null, offset: Int = 0, pageSize: Int = 20, zoomTrack: Boolean = false,
    ): String {
        var pb = template.replace("{QUERY}", query.replace("!", " ").trim())
            .replace("{LNG}", center.lng.plain()).replace("{LAT}", center.lat.plain())
        if (spanMeters != null) {
            val span = spanMeters.coerceIn(minSpanMeters, 500_000.0)
            Regex("!1d[0-9.]+").find(pb)?.let { pb = pb.replaceRange(it.range, "!1d$span") }
            if (zoomTrack) {
                // Match Vela's zoom-tracked !4f so Google returns local street-level businesses at closer zooms.
                val z = (14.5 - kotlin.math.ln(span / 4_500.0) / kotlin.math.ln(2.0)).coerceIn(10.5, 18.0)
                val zStr = String.format(java.util.Locale.US, "%.1f", z)
                Regex("!4f[0-9.]+").find(pb)?.let { pb = pb.replaceRange(it.range, "!4f$zStr") }
            }
        }
        val size = pageSize.coerceIn(10, 60)
        val i = pb.indexOf("!7i20")
        if (i >= 0) {
            val replacement = if (offset > 0) "!7i$size!8i$offset" else "!7i$size"
            pb = pb.substring(0, i) + replacement + pb.substring(i + 5)
        }
        return pb
    }
}

internal suspend fun resolvePopularTimes(
    waitForSecondReply: Boolean, lookup: suspend (retry: Boolean) -> List<BusyDay>, wait: suspend () -> Unit,
): List<BusyDay> {
    val first = lookup(false)
    if (first.isNotEmpty() || !waitForSecondReply) return first
    wait()
    return lookup(true)
}

/** Reads Google's `/search?tbm=map` answer (port of Vela's SearchParser). */
object SearchParser {
    val paths: Map<String, List<Int>> = mapOf(
        "results" to listOf(64),
        "single" to listOf(0, 1, 0, 14),
        "atThisPlace" to listOf(0, 1, 0, 14, 68),
        "name" to listOf(1, 11),
        "lat" to listOf(1, 9, 2),
        "lng" to listOf(1, 9, 3),
        "address" to listOf(1, 39),
        "addressComponents" to listOf(1, 2),
        "category" to listOf(1, 13, 0),
        "rating" to listOf(1, 4, 7),
        "reviewCount" to listOf(1, 4, 8),
        "priceLevel" to listOf(1, 4, 1),
        "priceText" to listOf(1, 4, 2),
        "priceRange" to listOf(1, 4, 10),
        "fuelPrice" to listOf(1, 88, 0),
        "popularTimes" to listOf(1, 84),
        "placeType" to listOf(1, 88, 1),
        "website" to listOf(1, 7, 0),
        "phone" to listOf(1, 178, 0, 0),
        "featureId" to listOf(1, 10),
        "placeId" to listOf(1, 78),
        "photos" to listOf(1, 72, 0),
        "featuredReview" to listOf(1, 142, 1, 0, 1, 0, 0),
        "about" to listOf(1, 100, 1),
        "editorialSummary" to listOf(1, 32, 1, 1),
        "openStatus" to listOf(1, 203, 1, 8, 0),
        "statusRich" to listOf(1, 203, 1, 4, 0),
        "status118" to listOf(1, 118, 0, 3, 1, 4, 0),
        "hours203" to listOf(1, 203, 0),
        "hours118" to listOf(1, 118, 0, 3, 0),
        "closedFlag" to listOf(1, 23),
    )

    fun parse(root: Any?, near: LatLng?, slim: Boolean = false): List<Place> {
        val entries: List<Any?> = arr(atPath(root, paths["results"]!!))?.takeIf { it.isNotEmpty() }
            ?: (singleEntry(root).orEmpty() + atThisPlaceEntries(root).orEmpty()).takeIf { it.isNotEmpty() }
            ?: emptyList()
        val seen = HashSet<String>()
        return entries.mapNotNull { toPlace(it, near, slim) }.filter { seen.add(it.featureId ?: it.id) }
    }

    internal fun popularTimesFor(root: Any?, id: String): List<BusyDay>? {
        if (root == null) return null
        val focusedNode = atPath(root, paths.getValue("single"))
        val focusedChart = if (focusedNode != null) {
            val focused = listOf(null, focusedNode)
            val focusedId = gstr(field(focused, "featureId"))
            if (focusedId == null || focusedId.equals(id, ignoreCase = true)) {
                GooglePlaceMedia.popularTimes(field(focused, "popularTimes"))
            } else null
        } else null
        if (!focusedChart.isNullOrEmpty()) return focusedChart
        val match = parse(root, null).firstOrNull { it.featureId?.equals(id, ignoreCase = true) == true }
        if (match != null) return match.popularTimes
        return focusedChart
    }

    private fun singleEntry(root: Any?): List<Any?>? {
        val node = atPath(root, paths["single"]!!) ?: return null
        val entry = listOf(null, node)
        return if (gstr(field(entry, "name")) == null) null else listOf(entry)
    }

    private fun atThisPlaceEntries(root: Any?): List<Any?>? {
        val list = arr(atPath(root, paths["atThisPlace"]!!)) ?: return null
        val entries = list.mapNotNull { e ->
            val node = at(e, 0) ?: return@mapNotNull null
            val entry = listOf(null, node)
            if (gstr(field(entry, "name")) == null) null else entry
        }
        return entries.ifEmpty { null }
    }

    private fun field(entry: Any?, key: String) = atPath(entry, paths[key]!!)

    /** Extracts live per-fuel prices from Google's structured gas price list `[1, 86, 0]` when available. */
    private fun extractGoogleFuelPrices(entry: Any?): String? {
        val list = arr(at(entry, 1, 86, 0)) ?: return null
        val labels = mutableListOf<String>()
        for (item in list) {
            val row = arr(item) ?: continue
            val price = row.firstNotNullOfOrNull { v ->
                FuelPrices.googleLabel(gstr(v) ?: gstr(at(v, 0)))
            } ?: continue
            val name = row.firstNotNullOfOrNull { v ->
                gstr(v)?.takeIf { it != price && it.length in 2..28 && !it.startsWith("http") }
            }
            val shortName = when {
                name == null -> null
                "95" in name || "regular" in name.lowercase() || "natural" in name.lowercase() -> "N95"
                "nafta" in name.lowercase() || "diesel" in name.lowercase() -> "Nafta"
                else -> name
            }
            val formatted = if (shortName != null && !price.contains(shortName, ignoreCase = true)) "$shortName $price" else price
            if (formatted !in labels) labels += formatted
            if (labels.size >= 2) break
        }
        return labels.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun toPlace(entry: Any?, near: LatLng?, slim: Boolean = false): Place? {
        val name = gstr(field(entry, "name")) ?: return null
        val lat = gdbl(field(entry, "lat")) ?: return null
        val lng = gdbl(field(entry, "lng")) ?: return null
        val loc = LatLng(lat, lng)
        if (!loc.isWebMercatorCoordinate()) return null
        val p = Place("g:" + (gstr(field(entry, "featureId")) ?: "$name|${(lat * 1e4).toInt()}|${(lng * 1e4).toInt()}"), name, loc, "google")
        p.category = gstr(field(entry, "category"))
        p.rating = gdbl(field(entry, "rating"))
        p.reviewCount = gint(field(entry, "reviewCount"))
        p.fuelStation = gstr(field(entry, "placeType")) == "SearchResult.TYPE_GAS_STATION"
        if (FuelPrices.isStation(p)) {
            p.fuelPrice = extractGoogleFuelPrices(entry) ?: FuelPrices.googleLabel(gstr(field(entry, "fuelPrice")))
        }
        p.featureId = gstr(field(entry, "featureId"))
        p.placeId = gstr(field(entry, "placeId"))
        p.distanceMeters = near?.distanceTo(loc)
        if (slim) return p
        val components = arr(field(entry, "addressComponents"))?.mapNotNull { gstr(it) }?.filter { !it.equals(name, ignoreCase = true) }
        val joined = components?.joinToString(", ")?.ifEmpty { null }
        p.address = (gstr(field(entry, "address")) ?: joined)?.let { stripNamePrefix(it, name) }
        p.popularTimes = GooglePlaceMedia.popularTimes(field(entry, "popularTimes"))
        val (parsedPrice, parsedLevel, parsedAvg) = PlacePriceParser.parse(
            rawText = gstr(field(entry, "priceText")),
            rawRange = field(entry, "priceRange"),
            rawLevel = gint(field(entry, "priceLevel")),
        )
        p.priceText = parsedPrice
        p.priceLevel = parsedLevel
        p.avgPricePerPerson = parsedAvg
        p.website = gstr(field(entry, "website"))
        p.phone = gstr(field(entry, "phone"))
        val rich = gstr(field(entry, "statusRich"))
        val s118 = gstr(field(entry, "status118"))
        val open = gstr(field(entry, "openStatus"))
        val status = rich ?: s118 ?: open
        p.statusText = status
        p.openNow = openNow(status)
        p.permanentlyClosed = gint(field(entry, "closedFlag")) == 1 || listOf(rich, s118, open).any { it?.let(Place::fold)?.let { text -> "permanently" in text || "trvale uzavreno" in text || "trvale zavreno" in text } == true }
        val h203 = readHours(field(entry, "hours203"))
        val h118 = readHours(field(entry, "hours118"))
        p.hours = if (rich == null && s118 != null) h118.ifEmpty { h203 } else h203.ifEmpty { h118 }
        p.photoUrls = photos(entry)
        p.streetViewHint = sequenceOf(field(entry, "photos"), at(entry, 1, 204, 0))
            .mapNotNull(GooglePlaceMedia::streetViewHint).firstOrNull()
        p.featuredReview = gstr(field(entry, "featuredReview"))?.trim('"', '“', '”', ' ', '\n')?.nilIfBlank()
        p.editorialSummary = gstr(field(entry, "editorialSummary"))?.trim()?.nilIfBlank()
        p.about = (arr(field(entry, "about")) ?: emptyList()).mapNotNull { s ->
            val title = gstr(at(s, 1)) ?: return@mapNotNull null
            val items = (arr(at(s, 2)) ?: emptyList()).mapNotNull { gstr(at(it, 1))?.nilIfBlank() }
            if (items.isEmpty()) null else AboutSection(title, items)
        }
        return p
    }

    /** Open or closed from the status text; closed words are tested first ("Opens 5 AM" means closed). */
    fun openNow(status: String?): Boolean? {
        val s = status?.trim()?.let(Place::fold)
        if (s.isNullOrEmpty()) return null
        if (listOf("closed", "opens", "opening", "temporarily", "permanently", "zavreno", "otevira", "docasne", "trvale").any { s.startsWith(it) }) return false
        if (listOf("open", "closes", "closing", "otevreno", "zavira").any { s.startsWith(it) }) return true
        return null
    }

    /** Seven days starting today; each day is name `[0]` and time ranges `[3][i][0]`. */
    fun readHours(days: Any?): List<String> = (arr(days) ?: emptyList()).mapNotNull { day ->
        val name = gstr(at(day, 0)) ?: return@mapNotNull null
        val ranges = (arr(at(day, 3)) ?: emptyList()).mapNotNull { gstr(at(it, 0))?.nilIfBlank() }
        if (ranges.isEmpty()) return@mapNotNull null
        val note = gstr(at(day, 6, 1))?.nilIfBlank()
        "$name: ${ranges.joinToString(", ")}" + (note?.let { " · $it" } ?: "")
    }

    private fun photos(entry: Any?): List<String> = GooglePlaceMedia.imageUrls(
        listOf(field(entry, "photos"), at(entry, 1, 105, 0), at(entry, 1, 204, 0)), limit = 24)

    /** "Safeway, 1451 W Covell Blvd" reads the name twice under the title; drop the prefix. */
    fun stripNamePrefix(addr: String, name: String): String {
        if (name.isEmpty() || !addr.lowercase().startsWith(name.lowercase())) return addr
        val rest = addr.substring(name.length)
        rest.firstOrNull()?.let { if (it.isLetterOrDigit()) return addr }
        val trimmed = rest.trimStart(' ')
        trimmed.firstOrNull()?.let { if (!it.isDigit() && it !in ",·–-") return addr }
        val out = trimmed.trimStart(',', '·', '–', '-', ' ')
        return out.ifEmpty { addr }
    }
}

/**
 * Extracts normalized price tier (`1..4` -> `$`..`$$$$`), per-person price range string
 * (e.g. `"200–400 Kč"`, `"$10–20"`), and numeric midpoint [avgPricePerPerson] from Google Maps entries.
 */
object PlacePriceParser {
    private val rangeRegex = Regex("""(\d[\d\s\u00A0,.]*)\s*[–\-—~]\s*(\d[\d\s\u00A0,.]*)""")
    private val singleNumberRegex = Regex("""(\d[\d\s\u00A0]*)""")
    private val rangeCodeRegex = Regex("""^E:([A-Z]{3})_(\d+)_TO_(\d+)$""")
    private val upCodeRegex = Regex("""^E:([A-Z]{3})_(\d+)_UP$""")
    private val underCodeRegex = Regex("""^E:([A-Z]{3})_(?:UNDER|BELOW|TO)_(\d+)$""")

    private fun extractString(node: Any?): String? {
        gstr(node)?.takeIf { it.isNotBlank() }?.let { return it }
        val list = arr(node) ?: return null
        for (item in list) {
            extractString(item)?.let { s ->
                if (s.any(Char::isDigit) || s.any { it in "\$€£" } || "kč" in s.lowercase() || "czk" in s.lowercase()) {
                    return s
                }
            }
        }
        return list.firstNotNullOfOrNull(::extractString)
    }

    private fun cleanInt(token: String): Int? =
        token.replace("\u00A0", "").replace(" ", "").substringBefore(',').substringBefore('.').toIntOrNull()

    private fun currencySymbol(currency: String): String = when (currency.uppercase()) {
        "CZK" -> "Kč"
        "EUR" -> "€"
        "USD" -> "$"
        "GBP" -> "£"
        "PLN" -> "zł"
        else -> currency
    }

    private fun formatCurrencyAmount(amount: Int, currency: String): String {
        val grouped = if (amount >= 1000) String.format(java.util.Locale.US, "%,d", amount).replace(',', '\u00A0') else amount.toString()
        val sym = currencySymbol(currency)
        return when (currency.uppercase()) {
            "USD", "GBP" -> "$sym$grouped"
            "EUR" -> "$grouped\u00A0$sym"
            else -> "$grouped\u00A0$sym"
        }
    }

    /** Parses structured Google Maps review price codes like `"E:CZK_400_TO_500"` or `"E:CZK_1000_UP"`. */
    fun parsePriceCode(code: String, rawLabel: String? = null): Triple<String, Int, Int>? {
        val cleanCode = code.trim().uppercase()
        val labelOverride = rawLabel?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("E:") }
        rangeCodeRegex.matchEntire(cleanCode)?.let { m ->
            val cur = m.groupValues[1]
            val a = m.groupValues[2].toIntOrNull() ?: return null
            val b = m.groupValues[3].toIntOrNull() ?: return null
            val avg = ((a + b) / 2).coerceAtLeast(1)
            val label = labelOverride ?: if (a <= 1) {
                val upper = formatCurrencyAmount(b, cur)
                if (cur == "CZK") "do $upper" else "≤ $upper"
            } else {
                val sym = currencySymbol(cur)
                if (cur in setOf("USD", "GBP")) "$sym$a–$b" else "$a–$b\u00A0$sym"
            }
            return Triple(label, avg, inferLevelFromSpend(avg, "$label $cur"))
        }
        upCodeRegex.matchEntire(cleanCode)?.let { m ->
            val cur = m.groupValues[1]
            val a = m.groupValues[2].toIntOrNull() ?: return null
            val avg = (a * 1.15).toInt().coerceAtLeast(1)
            val label = labelOverride ?: "${formatCurrencyAmount(a, cur)}+"
            return Triple(label, avg, inferLevelFromSpend(avg, "$label $cur"))
        }
        underCodeRegex.matchEntire(cleanCode)?.let { m ->
            val cur = m.groupValues[1]
            val b = m.groupValues[2].toIntOrNull() ?: return null
            val avg = (b * 0.7).toInt().coerceAtLeast(1)
            val label = labelOverride ?: "≤ ${formatCurrencyAmount(b, cur)}"
            return Triple(label, avg, inferLevelFromSpend(avg, "$label $cur"))
        }
        return null
    }

    fun parseAvgSpend(text: String?): Int? {
        val raw = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        rangeRegex.find(raw)?.let { m ->
            val a = cleanInt(m.groupValues[1]) ?: return null
            val b = cleanInt(m.groupValues[2]) ?: return null
            if (a > 0 && b >= a) return (a + b) / 2
        }
        val num = singleNumberRegex.find(raw)?.groupValues?.get(1)?.let(::cleanInt) ?: return null
        val lower = raw.lowercase()
        return when {
            "+" in raw || "nad" in lower || "over" in lower || "more" in lower -> (num * 1.2).toInt()
            "do " in lower || "under" in lower || "méně" in lower || "<" in raw -> (num * 0.75).toInt()
            else -> num
        }
    }

    private fun symbolLevel(text: String?): Int? {
        val s = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        for (ch in listOf('$', '€', '£')) {
            val count = s.count { it == ch }
            if (count in 1..4 && !s.any(Char::isDigit)) return count
        }
        val kcCount = Regex("""kč""", RegexOption.IGNORE_CASE).findAll(s).count()
        if (kcCount in 1..4 && !s.any(Char::isDigit)) return kcCount
        return null
    }

    private fun inferLevelFromSpend(avg: Int, text: String): Int {
        val lower = text.lowercase()
        val isCzk = "kč" in lower || "czk" in lower || avg >= 70
        return if (isCzk) {
            when {
                avg <= 220 -> 1
                avg <= 450 -> 2
                avg <= 850 -> 3
                else -> 4
            }
        } else {
            when {
                avg <= 12 -> 1
                avg <= 25 -> 2
                avg <= 50 -> 3
                else -> 4
            }
        }
    }

    fun parse(rawText: String?, rawRange: Any?, rawLevel: Int?): Triple<String?, Int?, Int?> {
        val textTrimmed = rawText?.trim()?.takeIf { it.isNotEmpty() }
        val rangeStr = extractString(rawRange)?.trim()?.takeIf { it.isNotEmpty() }
        val preferredText = when {
            rangeStr != null && (rangeStr.any(Char::isDigit) || "kč" in rangeStr.lowercase() || "$" in rangeStr || "€" in rangeStr) -> rangeStr
            textTrimmed != null -> textTrimmed
            else -> rangeStr
        }
        val avg = parseAvgSpend(preferredText) ?: parseAvgSpend(textTrimmed)
        val level = rawLevel?.takeIf { it in 1..4 }
            ?: symbolLevel(textTrimmed)
            ?: symbolLevel(rangeStr)
            ?: if (avg != null && preferredText != null) inferLevelFromSpend(avg, preferredText) else null
        return Triple(preferredText, level, avg)
    }

    /**
     * Extracts price range, tier (`1..4`), and numeric avg spend from `/maps/preview/place` JSON,
     * falling back to walking `p[175]` review attributes (`E:CZK_...`) when `p[4]` omits pricing.
     */
    fun extractFromPreview(root: Any?): Triple<String?, Int?, Int?> {
        val p = at(root, 6) ?: return Triple(null, null, null)
        val direct = parse(gstr(at(p, 4, 2)), at(p, 4, 10), gint(at(p, 4, 1)))
        if (direct.first != null || direct.second != null) return direct

        val samples = mutableListOf<Triple<String, Int, Int>>()
        fun walk(node: Any?) {
            val list = arr(node) ?: return
            val code = gstr(at(list, 0, 0))
            if (code != null && code.startsWith("E:") && code.contains('_')) {
                val label = gstr(at(list, 1))
                parsePriceCode(code, label)?.let(samples::add)
                return
            }
            for (child in list) {
                if (child is List<*>) walk(child)
            }
        }
        walk(at(p, 175))
        if (samples.isEmpty()) return Triple(null, null, null)

        val sorted = samples.sortedBy { it.second }
        val median = sorted[sorted.size / 2]
        // Prefer the most frequent label among samples at/near the median bucket.
        val chosenLabel = sorted.groupBy { it.first }.maxByOrNull { (_, group) -> group.size }?.key ?: median.first
        val chosenAvg = median.second
        val chosenLevel = inferLevelFromSpend(chosenAvg, chosenLabel)
        return Triple(chosenLabel, chosenLevel, chosenAvg)
    }
}

/** Google Maps' search-as-you-type answer, ported from Vela. */
object SuggestParser {
    data class Result(val places: List<Place> = emptyList(), val queries: List<String> = emptyList())

    /** The new list, with every row that's still there kept on the line it was on. */
    fun <T> steady(new: List<T>, old: List<T>, key: (T) -> String): List<T> {
        val newKeys = new.map(key).toSet()
        val slots = MutableList<T?>(new.size) { null }
        val placed = HashSet<String>()
        for ((i, o) in old.withIndex()) {
            if (i >= new.size || key(o) !in newKeys) continue
            slots[i] = new.first { key(it) == key(o) }
            placed.add(key(o))
        }
        val rest = new.filter { key(it) !in placed }.iterator()
        return slots.mapNotNull { it ?: if (rest.hasNext()) rest.next() else null }
    }

    private val fidRe = Regex("^0x[0-9a-f]+:0x[0-9a-f]+$")

    fun parse(body: String, near: LatLng?): Result {
        val payload = unwrap(body) ?: return Result()
        val root = GoogleJSON.parse(payload) ?: return Result()
        val rows = arr(at(root, 0, 1)) ?: return Result()
        val places = mutableListOf<Place>()
        val queries = mutableListOf<String>()
        for (row in rows) {
            val block = (row as? List<*>)?.firstOrNull { el -> ((el as? List<*>)?.firstOrNull() as? List<*>)?.firstOrNull() is String } ?: continue
            val title = gstr(at(block, 0, 0))?.nilIfBlank() ?: continue
            val primary = gstr(at(block, 1, 0))?.nilIfBlank() ?: title
            val secondary = gstr(at(block, 2, 0))?.nilIfBlank()
            val lat = gdbl(at(block, 11, 2)) ?: gdbl(at(block, 13, 0, 3, 2))
            val lng = gdbl(at(block, 11, 3)) ?: gdbl(at(block, 13, 0, 3, 3))
            if (lat == null || lng == null) { queries.add(title); continue }
            val fid = gstr(at(block, 13, 0, 0))?.takeIf { fidRe.matches(it) }
            val p = Place(fid ?: String.format(java.util.Locale.US, "suggest:%.5f,%.5f", lat, lng), primary, LatLng(lat, lng), "google")
            p.address = if (secondary == primary) null else secondary
            p.featureId = fid
            if (near != null) p.distanceMeters = near.distanceTo(p.location)
            places.add(p)
        }
        return Result(closeMatchesFirst(places, gstr(at(root, 0, 0)) ?: ""), queries)
    }

    /** Places whose name is close to what was typed come first, keeping Google's order otherwise. */
    fun closeMatchesFirst(places: List<Place>, query: String): List<Place> {
        val q = words(query)
        if (q.isEmpty()) return places
        fun tier(p: Place): Int {
            val n = words(p.name)
            val hits = q.withIndex().count { (i, w) -> w in n || (i == q.size - 1 && n.any { it.startsWith(w) }) }
            if (hits == q.size && hits == n.size) return 0
            val share = hits.toDouble() / q.size
            return if (share >= 0.6) 1 else if (share > 0) 2 else 3
        }
        return places.withIndex().sortedWith(compareBy({ tier(it.value) }, { it.index })).map { it.value }
    }

    fun words(s: String): List<String> =
        Place.fold(s).replace("'", "").replace("’", "")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in setOf("the", "and", "of") }

    /** The `d` string of the first `{...}` object in the body. */
    fun unwrap(body: String): String? {
        val start = body.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        var end = -1
        var i = start
        while (i < body.length) {
            val c = body[i]
            if (inString) {
                if (escape) escape = false else if (c == '\\') escape = true else if (c == '"') inString = false
            } else if (c == '"') inString = true
            else if (c == '{') depth++
            else if (c == '}') {
                depth--
                if (depth == 0) { end = i; break }
            }
            i++
        }
        if (end < 0) return null
        return Json.obj(body.substring(start, end + 1))?.get("d") as? String
    }
}
