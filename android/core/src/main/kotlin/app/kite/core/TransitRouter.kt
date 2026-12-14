package app.kite.core

import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope

/**
 * Central transit source selection. A domestic Czech query can opt into Oběhy,
 * with Transitous as a supplement in Smart mode or as fallback and Google appended when enabled. Paging cursors are namespaced per
 * provider so following a cursor never crosses servers, and filters are never relaxed: a chain
 * step uses the caller's [TransitOptions] unchanged.
 */
object TransitRouter {

    private val motisProviders = setOf(TransitProviderId.TRANSITOUS, TransitProviderId.OBEHY_MOTIS)

    /** True when the chosen source prefers Oběhy.cz for Czech queries. */
    fun prefersObehy(preferred: CzechTransitSource): Boolean =
        preferred == CzechTransitSource.BOTH || preferred == CzechTransitSource.OBEHY

    /** Czech Oběhy is used for domestic journeys when BOTH (Smart) or OBEHY is selected, with automatic Transitous fallback. */
    fun planChain(from: LatLng, to: LatLng, preferred: CzechTransitSource, noGoogle: Boolean): List<TransitProviderId> =
        buildList {
            if (prefersObehy(preferred) && CzechGeography.isDomesticCzech(from, to)) {
                add(TransitProviderId.OBEHY_MOTIS)
            }
            add(TransitProviderId.TRANSITOUS)
            if (!noGoogle) add(TransitProviderId.GOOGLE)
        }

    fun nearbyMotis(point: LatLng, preferred: CzechTransitSource): List<MotisClient> =
        planChain(point, point, preferred, noGoogle = true).map(::motisFor)

    /** Fast map stops query with automatic Oběhy -> Transitous fallback in BOTH mode. */
    suspend fun mapStops(box: Box, center: LatLng, preferred: CzechTransitSource, grouped: Boolean = false,
                         onLocal: suspend (List<Transitous.Stop>) -> Unit = {}): List<Transitous.Stop>? {
        val clients = nearbyMotis(center, preferred)
        if (preferred == CzechTransitSource.BOTH && clients.size == 2) {
            return SmartTransit.combine(
                { if (ObehyMotisClient.coolingDown()) null else ObehyMotisClient.stops(box, grouped)?.also {
                    if (it.isNotEmpty()) onLocal(it)
                } },
                { if (TransitousClient.coolingDown()) null else TransitousClient.stops(box, grouped) },
                SmartTransit::stops)
        }
        var empty: List<Transitous.Stop>? = null
        for (client in clients) {
            if (client.coolingDown()) continue
            val stops = try {
                client.stops(box, grouped)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            if (stops.isNotEmpty()) return stops
            empty = stops
        }
        return empty
    }

    /** Smart network lines query with automatic Oběhy -> Transitous fallback. */
    suspend fun mapNetworkLines(box: Box, center: LatLng, zoom: Int, preferred: CzechTransitSource,
                                onLocal: suspend (List<Transitous.MapLine>) -> Unit = {}): List<Transitous.MapLine>? {
        // Timetabled trips alone leave holes between infrequent services and after hours.
        // Query the cached network concurrently and never use static shapes as live vehicles.
        return coroutineScope {
            val scheduled = async(Dispatchers.IO) {
                if (zoom < 12 || TransitousClient.coolingDown()) return@async emptyList()
                try {
                    Transitous.lines(box.s, box.w, box.n, box.e, zoom).orEmpty().mapIndexed { i, shape ->
                        Transitous.MapLine("network:$i", shape.mode, "#%06X".format(shape.color and 0xffffffL),
                            shape.points, shape.names.firstOrNull())
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { emptyList() }
            }
            val trips = activeNetwork(box, center, zoom, preferred, onLocal)
            val base = scheduled.await()
            if (base.isEmpty()) trips else kotlinx.coroutines.withContext(Dispatchers.Default) {
                SmartTransit.lines(trips.orEmpty(), base)
            }
        }
    }

    private suspend fun activeNetwork(box: Box, center: LatLng, zoom: Int, preferred: CzechTransitSource,
                                      onLocal: suspend (List<Transitous.MapLine>) -> Unit): List<Transitous.MapLine>? {
        val clients = nearbyMotis(center, preferred)
        if (preferred == CzechTransitSource.BOTH && clients.size == 2) {
            return SmartTransit.combine(
                { if (ObehyMotisClient.coolingDown()) null else ObehyMotisClient.mapNetworkLines(box, zoom)?.also { if (it.isNotEmpty()) onLocal(it) } },
                { if (TransitousClient.coolingDown()) null else TransitousClient.mapNetworkLines(box, zoom) },
                SmartTransit::lines)
        }
        var empty: List<Transitous.MapLine>? = null
        for (client in clients) {
            if (client.coolingDown()) continue
            val lines = try {
                client.mapNetworkLines(box, zoom)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            if (lines.isNotEmpty()) { onLocal(lines); return lines }
            empty = lines
        }
        return empty
    }

    suspend fun nearbyDepartures(point: LatLng, radiusMeters: Int, preferred: CzechTransitSource): List<Transitous.Departure>? {
        if (preferred == CzechTransitSource.BOTH && CzechGeography.isInCzechia(point)) {
            return SmartTransit.combine(
                { nearbyDepartures(point, radiusMeters, CzechTransitSource.OBEHY) },
                { TransitousClient.nearbyDepartures(point, radiusMeters) }, SmartTransit::departures)
        }
        if (prefersObehy(preferred) && CzechGeography.isInCzechia(point) && !ObehyApi.isRateLimited()) {
            val native = try {
                ObehyApi.nearbyBoard(point, radiusMeters)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!native.isNullOrEmpty()) return native
        }
        var empty: List<Transitous.Departure>? = null
        for (client in nearbyMotis(point, preferred)) {
            val result = client.nearbyDepartures(point, radiusMeters) ?: continue
            if (result.isNotEmpty()) return result
            empty = result
        }
        return empty
    }

    suspend fun board(place: Place, preferred: CzechTransitSource, at: Long?, arrivals: Boolean,
                      grouped: Boolean = place.id.startsWith(TransitMapStop.STATION_PREFIX), cursor: String? = null): Transitous.Board? {
        val pair = SmartTransit.split(cursor)
        if (pair != null || cursor == null && preferred == CzechTransitSource.BOTH && CzechGeography.isInCzechia(place.location)) {
            // Resolve the corresponding platform in each feed. Stop IDs are local to the feed.
            suspend fun load(client: MotisClient, token: String?): Transitous.Board? {
                val local = place.source == client.provider.wire ||
                    client == ObehyMotisClient && place.source == TransitProviderId.OBEHY_API.wire
                val stop = if (local) place else {
                    val nearby = client.stops(OutdoorData.bounds(place.location, 180.0), grouped).orEmpty()
                    val match = client.matchMapStop(place, nearby) ?: return null
                    if (!grouped && match.at.distanceTo(place.location) > 30) return null
                    match.asPlace(grouped)
                }
                return board(stop, if (client == ObehyMotisClient) CzechTransitSource.OBEHY else CzechTransitSource.TRANSITOUS,
                    at, arrivals, grouped, token)
            }
            return SmartTransit.combine({ load(ObehyMotisClient, pair?.first) },
                { load(TransitousClient, pair?.second) }, SmartTransit::boards)
        }
        val page = cursor?.let(::decodeProviderCursor)
        if (cursor != null && page == null) return null
        val exact = place.id.startsWith(TransitMapStop.PLATFORM_PREFIX) || place.id.startsWith(TransitMapStop.STATION_PREFIX)
        val native = place.source == TransitProviderId.OBEHY_API.wire
        val useObehy = prefersObehy(preferred) && CzechGeography.isInCzechia(place.location) && !ObehyApi.isRateLimited()
        if (exact && (native || useObehy || page?.first == TransitProviderId.OBEHY_API) &&
            (page == null || page.first == TransitProviderId.OBEHY_API)) {
            val stopId = place.id.substringAfter(':').removePrefix("jdf_")
            val result = try {
                ObehyApi.nativeBoard(ObehyApi.stopBoard(stopId, arrivals, at, minutes = if (at != null) 1440 else null,
                    limit = 60, cursor = page?.second, group = grouped), stopId, arrivals, grouped)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (native || page != null || !result?.departures.isNullOrEmpty()) return result
        }
        val wanted = if (grouped && !place.id.startsWith(TransitMapStop.STATION_PREFIX)) {
            place.copy(id = "area:${place.id}")
        } else place
        val pinned = if (exact && !grouped) {
            motisProviders.firstOrNull { it.wire == place.source }
        } else null
        val chain = when {
            page != null && page.first !in motisProviders -> return null
            page != null -> listOf(motisFor(page.first))
            pinned != null -> listOf(motisFor(pinned))
            else -> nearbyMotis(place.location, preferred)
        }
        var empty: Transitous.Board? = null
        for ((index, client) in chain.withIndex()) {
            val result = client.departuresAtStop(wanted, timeMillis = at, arriveBy = arrivals, cursor = page?.second) ?: continue
            if (page != null || result.departures.isNotEmpty()) return result.copy(fallbackReason = if (index > 0) chain.first().provider.wire else null)
            if (empty == null) empty = result
        }
        return empty
    }

    /** The MOTIS server behind [provider]; anything that is not Obehy's MOTIS routes to Transitous. */
    fun motisFor(provider: TransitProviderId): MotisClient = when (provider) {
        TransitProviderId.OBEHY_MOTIS -> ObehyMotisClient
        else -> TransitousClient
    }

    /**
     * The service date a MOTIS server operates on at [epochMillis] — in the operator's zone, not
     * the device's. An explicit service date supplied by a feed takes precedence.
     */
    fun operationalServiceDate(epochMillis: Long, zoneId: String = "Europe/Prague"): String =
        java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.of(zoneId)).toLocalDate().toString()

    /**
     * Plans across the Czech MOTIS servers with bounded fallback. A returned page keeps its raw
     * provider cursors re-encoded with the winning provider's namespace, and records why earlier
     * providers were skipped in [TransitPage.fallbackReason].
     */
    suspend fun planMotisChain(
        from: LatLng, to: LatLng, timeMillis: Long?, arriveBy: Boolean,
        options: TransitOptions, preferred: CzechTransitSource, noGoogle: Boolean, cursor: String?,
    ): TransitPage {
        val pair = SmartTransit.split(cursor)
        if (pair != null || cursor == null && preferred == CzechTransitSource.BOTH && CzechGeography.isDomesticCzech(from, to)) {
            suspend fun load(client: MotisClient, token: String?): TransitPage? {
                if (client.coolingDown()) return null
                val page = client.plan(from, to, timeMillis = timeMillis, arriveBy = arriveBy,
                    options = options, cursor = token?.let(::decodeProviderCursor)?.second)
                return page.copy(provider = client.provider,
                    earlier = page.earlier?.let { encodeProviderCursor(client.provider, it) },
                    later = page.later?.let { encodeProviderCursor(client.provider, it) })
            }
            return SmartTransit.combine({ load(ObehyMotisClient, pair?.first) },
                { load(TransitousClient, pair?.second) }, SmartTransit::plans)
                ?: TransitPage(emptyList(), status = TransitQueryStatus.UNAVAILABLE)
        }
        // A paging cursor pins the whole chain to its own provider: never mix pages from two servers.
        val pinned = cursor?.let(::decodeProviderCursor)?.takeIf { (provider, _) -> provider in motisProviders }
        if (cursor != null && pinned == null) {
            return TransitPage(emptyList(), provider = TransitProviderId.TRANSITOUS,
                status = TransitQueryStatus.UNAVAILABLE, fallbackReason = "cursor belongs to another provider")
        }
        val chain = if (pinned != null) listOf(pinned.first)
        else planChain(from, to, preferred, noGoogle).filter { it in motisProviders }
        val attempted = mutableListOf<String>()
        var sawNoResults = false
        for (candidate in chain) {
            val client = motisFor(candidate)
            if (client.coolingDown()) {
                attempted += "${candidate.wire}: skipped, cooling down after a recent failure"
                continue
            }
            val page = try {
                client.plan(from, to, timeMillis = timeMillis, arriveBy = arriveBy,
                    options = options, cursor = pinned?.second)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                attempted += "${candidate.wire}: ${e.message?.take(120) ?: e.javaClass.simpleName}"
                continue
            }
            if (page.trips.isNotEmpty()) {
                return page.copy(
                    provider = candidate,
                    status = TransitQueryStatus.OK,
                    fallbackReason = attempted.takeIf { it.isNotEmpty() }?.joinToString("; "),
                    trips = page.trips.map { it.copy(fallbackReason = attempted.takeIf { reasons -> reasons.isNotEmpty() }?.joinToString("; ")) },
                    earlier = page.earlier?.let { encodeProviderCursor(candidate, it) },
                    later = page.later?.let { encodeProviderCursor(candidate, it) },
                )
            }
            sawNoResults = true
            attempted += "${candidate.wire}: no itineraries"
        }
        return TransitPage(emptyList(),
            provider = chain.firstOrNull() ?: TransitProviderId.TRANSITOUS,
            status = when {
                sawNoResults -> TransitQueryStatus.NO_RESULTS
                chain.isEmpty() -> TransitQueryStatus.NO_DATA
                else -> TransitQueryStatus.UNAVAILABLE
            },
            fallbackReason = attempted.takeIf { it.isNotEmpty() }?.joinToString("; ") ?: "no provider available")
    }
}
