package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Shared projection utilities to map external live traffic segments (DATEX II / Waze Live Jams)
 * onto an active navigation route as TrafficSpans.
 */
object LiveTraffic {
    // Conservative estimate for routers without traffic times. Never add this to a live ETA.
    fun delayEstimate(spans: List<TrafficSpan>, fromMeters: Double = 0.0): Double =
        mergeSpans(spans).sumOf { span ->
            val length = (span.startMeters + span.lengthMeters - max(fromMeters, span.startMeters)).coerceAtLeast(0.0)
            length / 1000.0 * when (span.level) { 3 -> 130.0; 2 -> 55.0; else -> 0.0 }
        }


    /**
     * Projects [segments] onto [routeLine], respecting travel direction (bearing within 70°)
     * and lateral tolerance (<= 35 m). Merges overlapping spans keeping the highest severity level.
     */
    fun projectToRoute(segments: List<LiveTrafficSegment>, routeLine: List<LatLng>): List<TrafficSpan> =
        project(segments, routeLine) { _, _ -> }

    /** Start with the router's unmodified quote every time. For overlapping reports,
     * charge the largest delay density once, prorated to the shared road. */
    fun preview(base: Route, segments: List<LiveTrafficSegment>): Route {
        if (segments.isEmpty() || base.mode != TravelMode.DRIVE) return base
        val rates = mutableListOf<Pair<TrafficSpan, Double>>()
        val spans = project(segments, base.polyline) { seg, span ->
            val length = seg.points.zipWithNext { a, b -> a.distanceTo(b) }.sum()
            val seconds = seg.delaySeconds?.takeIf { it > 0 }
            val rate = if (seconds != null) seconds / max(length, span.lengthMeters)
                else if (span.level == 1) .02 else delayEstimate(listOf(span)) / span.lengthMeters
            rates.add(span to rate)
        }
        if (spans.isEmpty()) return base
        val boundaries = rates.flatMap { (s, _) -> listOf(s.startMeters, s.startMeters + s.lengthMeters) }.distinct().sorted()
        val delay = boundaries.zipWithNext { start, end ->
            val rate = rates.maxOf { (s, r) ->
                if (start >= s.startMeters && end <= s.startMeters + s.lengthMeters) r else 0.0
            }
            (end - start) * rate
        }.sum()
        // A router that already returned a time in traffic (Google, Mapbox) has counted its own
        // jams in it: the feed's estimate only replaces the time of a router that has none
        // (OSRM, Valhalla, offline), it is never added on top of the router's.
        val seconds = base.trafficSeconds ?: max(base.durationSeconds, base.typicalSeconds + delay)
        return base.copy(trafficSpans = mergeSpans(base.trafficSpans + spans), trafficSeconds = seconds)
    }

    // A second router may pick entirely different roads. Only transfer measured
    // congestion on sections that run along our route in the same direction.
    fun roadMeasurements(other: Route): List<LiveTrafficSegment> {
        if (other.polyline.size < 2) return emptyList()
        val cum = Geo.cumulative(other.polyline)
        return other.trafficSpans.mapIndexedNotNull { i, span ->
            if (span.level !in 1..3 || span.lengthMeters <= 1.0) return@mapIndexedNotNull null
            val line = Geo.slice(other.polyline, span.startMeters, span.startMeters + span.lengthMeters, cum)
            if (line.size < 2) return@mapIndexedNotNull null
            LiveTrafficSegment("road-$i", line, span.level, source = TrafficProvider.DEFAULT)
        }
    }

    private fun project(segments: List<LiveTrafficSegment>, routeLine: List<LatLng>,
        matched: (LiveTrafficSegment, TrafficSpan) -> Unit): List<TrafficSpan> {
        if (segments.isEmpty() || routeLine.size < 2) return emptyList()
        val cum = Geo.cumulative(routeLine)
        val total = cum.last()
        if (total < 10.0) return emptyList()

        // Precompute route bounding box for fast rejection
        var rMinLat = Double.POSITIVE_INFINITY
        var rMaxLat = Double.NEGATIVE_INFINITY
        var rMinLng = Double.POSITIVE_INFINITY
        var rMaxLng = Double.NEGATIVE_INFINITY
        for (p in routeLine) {
            if (p.lat < rMinLat) rMinLat = p.lat
            if (p.lat > rMaxLat) rMaxLat = p.lat
            if (p.lng < rMinLng) rMinLng = p.lng
            if (p.lng > rMaxLng) rMaxLng = p.lng
        }
        val pad = 0.002 // ~200m
        rMinLat -= pad; rMaxLat += pad; rMinLng -= pad; rMaxLng += pad

        val rawSpans = mutableListOf<TrafficSpan>()
        for (seg in segments) {
            if (seg.points.size < 2 || seg.level <= 0) continue
            // Quick bbox reject
            var touches = false
            for (pt in seg.points) {
                if (pt.lat in rMinLat..rMaxLat && pt.lng in rMinLng..rMaxLng) {
                    touches = true
                    break
                }
            }
            if (!touches) continue

            // Project each piece of the jam onto the route. The pieces that landed make up one or
            // more runs along the route: a jam that touches the route in two separate places
            // stays two spans, the road between them is not painted as jammed.
            val landed = mutableListOf<Pair<Double, Double>>()
            for (i in 0 until seg.points.lastIndex) {
                val p1 = seg.points[i]
                val p2 = seg.points[i + 1]
                val segDist = p1.distanceTo(p2)
                if (segDist < 1.5) continue
                val proj1 = Geo.project(p1, routeLine, cum)
                val proj2 = Geo.project(p2, routeLine, cum)
                if (proj1.offset > 38.0 || proj2.offset > 38.0) continue
                // Direction check: the jam flows along the route here, not against it or across it
                // (the other carriageway, a crossing street, a service road in the other direction).
                val jamBearing = Geo.bearing(p1, p2)
                val midAlong = ((proj1.along + proj2.along) * 0.5).coerceIn(0.0, total)
                val rBefore = Geo.point(routeLine, (midAlong - 12.0).coerceAtLeast(0.0), cum)
                val rAfter = Geo.point(routeLine, (midAlong + 12.0).coerceAtMost(total), cum)
                val routeBearing = Geo.bearing(rBefore, rAfter)
                if (Geo.diff(jamBearing, routeBearing) > 75.0) continue
                if (proj2.along < proj1.along - 20.0) continue

                val a = min(proj1.along, proj2.along).coerceIn(0.0, total)
                val b = max(proj1.along, proj2.along).coerceIn(0.0, total)
                // A road forking off at a steep angle runs within the lateral tolerance of the
                // route for a few metres, but along the route for much less than its own length.
                if (b - a > 1.0 && b - a >= 0.6 * segDist) landed += a to b
            }
            for (run in runs(landed)) {
                rawSpans += TrafficSpan(seg.level.coerceIn(1, 3), run.first, run.second - run.first).also { matched(seg, it) }
            }
            if (landed.isNotEmpty()) continue
            if (seg.source == TrafficProvider.DATEX_II && seg.points.size == 2 && seg.points[0].distanceTo(seg.points[1]) < 30.0) {
                // Short point-like closure/incident from DATEX II: mark a 160m span around it
                val mid = seg.points[0]
                val proj = Geo.project(mid, routeLine, cum)
                if (proj.offset <= 32.0) {
                    val a = (proj.along - 80.0).coerceAtLeast(0.0)
                    val b = (proj.along + 80.0).coerceAtMost(total)
                    if (b - a > 10.0) rawSpans += TrafficSpan(seg.level.coerceIn(1, 3), a, b - a).also { matched(seg, it) }
                }
            }
        }
        return mergeSpans(rawSpans)
    }

    /**
     * Joins the stretches of the route a jam's pieces landed on. Pieces up to [JOIN_GAP_METERS]
     * apart belong to one stretch (a bend or a skipped point between them); anything wider is a
     * piece of road the jam does not cover, and a stretch shorter than [MIN_RUN_METERS] is a
     * touch at a junction rather than a jam on the route.
     */
    private const val JOIN_GAP_METERS = 45.0
    private const val MIN_RUN_METERS = 25.0

    internal fun runs(landed: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val sorted = landed.sortedBy { it.first }
        val out = mutableListOf<Pair<Double, Double>>()
        for ((a, b) in sorted) {
            val last = out.lastOrNull()
            if (last != null && a <= last.second + JOIN_GAP_METERS) {
                out[out.lastIndex] = last.first to max(last.second, b)
            } else {
                out += a to b
            }
        }
        return out.filter { it.second - it.first >= MIN_RUN_METERS }
    }

    /** Coalesces overlapping TrafficSpans, preserving the maximum congestion level on overlapping ranges. */
    fun mergeSpans(spans: List<TrafficSpan>): List<TrafficSpan> {
        if (spans.size <= 1) return spans.filter { it.level > 0 && it.lengthMeters > 1.0 }
        val events = mutableListOf<Double>()
        for (s in spans) {
            if (s.level <= 0 || s.lengthMeters <= 1.0) continue
            events += s.startMeters
            events += s.startMeters + s.lengthMeters
        }
        if (events.size < 2) return emptyList()
        events.sort()
        val unique = mutableListOf(events[0])
        for (i in 1 until events.size) {
            if (events[i] - unique.last() > 1.0) unique += events[i]
        }
        val out = mutableListOf<TrafficSpan>()
        for (i in 0 until unique.lastIndex) {
            val a = unique[i]
            val b = unique[i + 1]
            val mid = (a + b) * 0.5
            var maxLevel = 0
            for (s in spans) {
                if (s.startMeters <= mid && s.startMeters + s.lengthMeters >= mid && s.level > maxLevel) {
                    maxLevel = s.level
                }
            }
            if (maxLevel > 0) {
                val prev = out.lastOrNull()
                if (prev != null && prev.level == maxLevel && abs((prev.startMeters + prev.lengthMeters) - a) <= 2.0) {
                    out[out.lastIndex] = prev.copy(lengthMeters = b - prev.startMeters)
                } else {
                    out += TrafficSpan(maxLevel, a, b - a)
                }
            }
        }
        return out
    }
}

/**
 * Open Data / DATEX II traffic feed client.
 * Natively supports Czech public NDIC / DopravniInfo.cz DATEX II feeds as well as any custom
 * European DATEX II (XML / gzip XML / GeoJSON-DATEX) endpoint configured in Advanced Settings.
 */
object DatexTraffic {
    /** Official Czech ŘSD / NDIC public DATEX II situations feed (DopravniInfo.cz open data). */
    const val DEFAULT_URL = "https://mobilitydata.rsd.cz/Resources/Dynamic/TrafficSituations/datex2.xml"
    private val FALLBACK_URLS = listOf(
        "https://dopravniinfo.cz/geoserver/ndic/ows?service=WFS&version=1.0.0&request=GetFeature&typeName=ndic:traffic_situations&outputFormat=application/json&maxFeatures=400",
    )

    @Volatile var customUrl: String = ""
    private val client = Http.client(22)

    @Volatile private var cachedUrl: String = ""
    @Volatile private var cachedAt: Long = 0L
    @Volatile private var cachedSegments: List<LiveTrafficSegment> = emptyList()
    private const val CACHE_TTL_MS = 60_000L

    fun activeUrl(): String = customUrl.trim().ifBlank { DEFAULT_URL }

    /** Fetches (with 60 s memory cache) all active congestion/closure segments from the configured DATEX II feed. */
    suspend fun fetchAll(forceRefresh: Boolean = false): List<LiveTrafficSegment>? = withContext(Dispatchers.IO) {
        val primary = activeUrl()
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedUrl == primary && now - cachedAt < CACHE_TTL_MS && cachedSegments.isNotEmpty()) {
            return@withContext cachedSegments
        }
        val candidates = if (customUrl.trim().isNotBlank()) listOf(primary) else listOf(primary) + FALLBACK_URLS
        for (url in candidates) {
            val res = try {
                Http.getOrNull(
                    url,
                    mapOf(
                        "User-Agent" to OSRM.userAgent,
                        "Accept" to "application/xml, text/xml, application/json, */*",
                        "Accept-Encoding" to "gzip",
                    ),
                    client,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (res == null || !res.ok || res.body.isEmpty()) continue
            val rawBytes = maybeGunzip(res.body)
            val parsed = parse(rawBytes)
            if (parsed != null) {
                cachedUrl = primary
                cachedAt = System.currentTimeMillis()
                cachedSegments = parsed
                return@withContext parsed
            }
        }
        if (cachedUrl == primary && now - cachedAt < 5 * CACHE_TTL_MS && cachedSegments.isNotEmpty()) cachedSegments else null
    }

    /** Segments intersecting the given map viewport box. */
    suspend fun inBox(south: Double, west: Double, north: Double, east: Double): List<LiveTrafficSegment>? {
        val all = fetchAll() ?: return null
        return all.filter { seg ->
            seg.points.any { it.lat in south..north && it.lng in west..east }
        }
    }

    /** Segments near a route polyline. */
    suspend fun alongRoute(line: List<LatLng>, forceRefresh: Boolean = false): List<LiveTrafficSegment>? {
        if (line.size < 2) return emptyList()
        val all = fetchAll(forceRefresh = forceRefresh) ?: return null
        val pad = 0.02
        val minLat = line.minOf { it.lat } - pad
        val maxLat = line.maxOf { it.lat } + pad
        val minLng = line.minOf { it.lng } - pad
        val maxLng = line.maxOf { it.lng } + pad
        return all.filter { seg ->
            seg.points.any { it.lat in minLat..maxLat && it.lng in minLng..maxLng }
        }
    }

    private fun maybeGunzip(bytes: ByteArray): ByteArray {
        if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            return runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).readBytes() }.getOrDefault(bytes)
        }
        return bytes
    }

    /** Parses either DATEX II XML (v2/v3) or GeoJSON/WFS JSON feed into LiveTrafficSegments. */
    internal fun parse(data: ByteArray): List<LiveTrafficSegment>? {
        val text = data.toString(Charsets.UTF_8).trimStart()
        if (text.isEmpty()) return null
        return if (text.startsWith("{") || text.startsWith("[")) {
            parseGeoJson(data)
        } else if (text.startsWith("<")) {
            parseDatexXml(text)
        } else {
            null
        }
    }

    /**
     * Lightweight, resilient DATEX II XML parser supporting v2 and v3 schemas:
     * extracts `<situation>` / `<situationRecord>` elements, severity/probability/type
     * (AbnormalTraffic, RoadOrCarriagewayOrLaneManagement, MaintenanceWorks, Accident, GeneralObstruction),
     * delay/speed, road name, description, and coordinates (`posList`, `pointCoordinates`, `from`/`to`).
     */
    private fun parseDatexXml(xml: String): List<LiveTrafficSegment> {
        val out = mutableListOf<LiveTrafficSegment>()
        // Split by situationRecord blocks (handles namespaced tags like <sit:situationRecord ...> or <situationRecord ...>)
        val recordRegex = Regex("""<(?:\w+:)?situationRecord\b([^>]*)>([\s\S]*?)</(?:\w+:)?situationRecord>""")
        val posListRegex = Regex("""<(?:\w+:)?posList\b[^>]*>([^<]+)</(?:\w+:)?posList>""")
        val latRegex = Regex("""<(?:\w+:)?latitude\b[^>]*>\s*([-+]?\d+(?:\.\d+)?)\s*</(?:\w+:)?latitude>""")
        val lonRegex = Regex("""<(?:\w+:)?longitude\b[^>]*>\s*([-+]?\d+(?:\.\d+)?)\s*</(?:\w+:)?longitude>""")
        val idRegex = Regex("""id="([^"]+)"""")

        var index = 0
        for (match in recordRegex.findAll(xml)) {
            index++
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val id = idRegex.find(attrs)?.groupValues?.get(1) ?: "datex-$index"

            // Skip clearly expired/ended situations if validityStatus is suspended/definedByValidityTimeSpec ended
            if (body.contains(">suspended<", ignoreCase = true)) continue

            val lowerBody = body.lowercase(Locale.ROOT)
            val isTrafficRelevant =
                "abnormaltraffic" in lowerBody ||
                "roadclosed" in lowerBody ||
                "carriagewayclosed" in lowerBody ||
                "lanemanagement" in lowerBody ||
                "queuingtraffic" in lowerBody ||
                "stationarytraffic" in lowerBody ||
                "slowtraffic" in lowerBody ||
                "heavytraffic" in lowerBody ||
                "congestion" in lowerBody ||
                "accident" in lowerBody ||
                "maintenanceworks" in lowerBody ||
                "roadworks" in lowerBody ||
                "obstruction" in lowerBody ||
                "closed" in lowerBody
            if (!isTrafficRelevant) continue

            // Extract coordinates: prefer GML posList (ordered polyline), else collect latitude/longitude pairs
            val points = mutableListOf<LatLng>()
            val posMatch = posListRegex.find(body)
            if (posMatch != null) {
                val nums = posMatch.groupValues[1].trim().split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
                var k = 0
                while (k + 1 < nums.size) {
                    val a = nums[k]
                    val b = nums[k + 1]
                    // GML in DATEX II Europe is typically lat lon (e.g. 50.08 14.43)
                    val pt = if (a in 30.0..75.0 && b in -25.0..45.0) LatLng(a, b)
                    else if (b in 30.0..75.0 && a in -25.0..45.0) LatLng(b, a)
                    else if (a in -90.0..90.0 && b in -180.0..180.0) LatLng(a, b)
                    else null
                    if (pt != null) points += pt
                    k += 2
                }
            }
            if (points.size < 2) {
                val lats = latRegex.findAll(body).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()
                val lons = lonRegex.findAll(body).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()
                val count = min(lats.size, lons.size)
                for (i in 0 until count) {
                    val lat = lats[i]; val lon = lons[i]
                    if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                        val pt = LatLng(lat, lon)
                        if (points.lastOrNull()?.distanceTo(pt)?.let { it < 1.0 } != true) points += pt
                    }
                }
            }
            if (points.isEmpty()) continue
            // If only 1 point was provided, create a tiny 2-point segment so it can still render & project
            if (points.size == 1) {
                val p = points[0]
                points += LatLng(p.lat + 0.00015, p.lng + 0.00015)
            }

            val level = when {
                "stationarytraffic" in lowerBody || "roadclosed" in lowerBody || "carriagewayclosed" in lowerBody ||
                    "highest" in lowerBody || "severe" in lowerBody -> 3
                "queuingtraffic" in lowerBody || "heavytraffic" in lowerBody || "accident" in lowerBody ||
                    "high" in lowerBody || "laneclosed" in lowerBody -> 2
                else -> 1
            }

            val road = extractXmlTag(body, "roadNumber") ?: extractXmlTag(body, "roadName")
            val comment = extractXmlTag(body, "value")
            val delaySec = extractXmlTag(body, "delayTimeValue")?.toDoubleOrNull()?.toInt()
            val speedKmh = extractXmlTag(body, "averageVehicleSpeed")?.toDoubleOrNull()

            out += LiveTrafficSegment(
                id = "datex-$id",
                points = points,
                level = level,
                speedKmh = speedKmh,
                delaySeconds = delaySec,
                road = road,
                description = comment ?: road,
                source = TrafficProvider.DATEX_II,
            )
            if (out.size >= 800) break
        }
        return out
    }

    private fun extractXmlTag(xml: String, tagName: String): String? {
        val m = Regex("""<(?:\w+:)?$tagName\b[^>]*>([^<]+)</(?:\w+:)?$tagName>""").find(xml) ?: return null
        return m.groupValues[1].trim().takeIf(String::isNotBlank)
    }

    private fun parseGeoJson(data: ByteArray): List<LiveTrafficSegment>? {
        val root = Json.obj(data) ?: return null
        val features = root["features"].asMaps() ?: return emptyList()
        val out = mutableListOf<LiveTrafficSegment>()
        for ((idx, f) in features.withIndex()) {
            val geom = f["geometry"].asMap() ?: continue
            val type = geom["type"] as? String ?: continue
            val pts = mutableListOf<LatLng>()
            when (type) {
                "LineString" -> {
                    for (c in geom["coordinates"].asList().orEmpty()) {
                        val pair = c.asList() ?: continue
                        val lng = pair.getOrNull(0).num() ?: continue
                        val lat = pair.getOrNull(1).num() ?: continue
                        pts += LatLng(lat, lng)
                    }
                }
                "MultiLineString" -> {
                    val first = geom["coordinates"].asList()?.firstOrNull().asList().orEmpty()
                    for (c in first) {
                        val pair = c.asList() ?: continue
                        val lng = pair.getOrNull(0).num() ?: continue
                        val lat = pair.getOrNull(1).num() ?: continue
                        pts += LatLng(lat, lng)
                    }
                }
                "Point" -> {
                    val pair = geom["coordinates"].asList() ?: continue
                    val lng = pair.getOrNull(0).num() ?: continue
                    val lat = pair.getOrNull(1).num() ?: continue
                    pts += LatLng(lat, lng)
                    pts += LatLng(lat + 0.00015, lng + 0.00015)
                }
            }
            if (pts.size < 2) continue
            val props = f["properties"].asMap().orEmpty()
            val text = props.values.filterIsInstance<String>().joinToString(" ").lowercase(Locale.ROOT)
            val level = when {
                "closed" in text || "uzavír" in text || "stationary" in text || "kolon" in text -> 3
                "heavy" in text || "nehod" in text || "accident" in text || "queue" in text -> 2
                else -> 1
            }
            val id = (f["id"]?.toString()) ?: "datex-geo-$idx"
            val road = (props["roadNumber"] as? String) ?: (props["road"] as? String)
            val desc = (props["description"] as? String) ?: (props["title"] as? String) ?: road
            out += LiveTrafficSegment(
                id = "datex-$id",
                points = pts,
                level = level,
                road = road,
                description = desc,
                source = TrafficProvider.DATEX_II,
            )
        }
        return out
    }
}
