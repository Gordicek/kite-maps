package app.kite.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * One piece of the transit network between two consecutive stops, shared by every trip and line
 * that uses it. The geometry lives in one primitive array (`lat, lng, lat, lng, …`), so a dense
 * city such as Prague costs a few hundred kilobytes instead of hundreds of thousands of objects.
 */
class TransitHop(
    @JvmField val coords: DoubleArray,
    @JvmField val mode: String,
    @JvmField val vehicle: TransitLeg.Vehicle,
    /** The feed's colour, or the mode's natural colour, as `#RRGGBB` (not yet contrast-lifted). */
    @JvmField val colorHex: String,
    /** Distinct lines serving this hop inside the loaded time window. */
    @JvmField val lineCount: Int,
    /** A line name for the shield on the map, when the hop carries exactly one service. */
    @JvmField val line: String?,
    /** Two points only: the feed has no shape for this hop. */
    @JvmField val straight: Boolean,
) {
    val pointCount: Int get() = coords.size / 2
    val lengthMeters: Double by lazy { TransitNetwork.lengthMeters(coords) }

    fun points(): List<LatLng> = ArrayList<LatLng>(pointCount).also { out ->
        var i = 0
        while (i + 1 < coords.size) {
            out += LatLng(coords[i], coords[i + 1])
            i += 2
        }
    }

    /** Style family: rail, metro, tram, trolley, bus, ferry or other. */
    val styleClass: String get() = TransitNetwork.styleClass(mode, vehicle)

    /** How early the hop appears: 0 from far out, 1 at city zoom, 2 only when zoomed in. */
    val level: Int get() = TransitNetwork.levelFor(vehicle, lineCount)

    override fun toString() = "TransitHop($mode ${line ?: ""} pts=${pointCount} lines=$lineCount)"
}

/** One segment of a trip that is about to run, for drawing its vehicle without another request. */
class TransitTripPiece(
    @JvmField val tripId: String,
    @JvmField val line: String,
    @JvmField val mode: String,
    @JvmField val colorHex: String,
    @JvmField val toName: String,
    @JvmField val departure: Long,
    @JvmField val arrival: Long,
    @JvmField val scheduledDeparture: Long?,
    @JvmField val realTime: Boolean,
    @JvmField val coords: DoubleArray,
)

/** Everything the map layer needs from one `/map/trips` answer. */
class TransitNetworkSnapshot(
    val hops: List<TransitHop>,
    val pieces: List<TransitTripPiece>,
    val atMs: Long,
    val provider: TransitProviderId,
    /** Segments the server sent. */
    val segmentCount: Int = hops.size,
    /** Hops left out on purpose (no usable shape, too long, or over the vertex budget). */
    val dropped: Int = 0,
) {
    val vertexCount: Int by lazy { hops.sumOf { it.pointCount } }
}

/**
 * Reads MOTIS `/api/v6/map/trips` straight from the bytes, keeping only what the map draws.
 * Nothing here builds a generic JSON tree: a 6 MB answer for central Prague becomes about
 * 80 000 numbers in primitive arrays and a few thousand small objects.
 */
object TransitNetwork {
    /** Above this the answer is not read (the server does not normally send more). */
    const val MAX_RESPONSE_BYTES = 24 * 1024 * 1024
    const val MAX_HOPS = 8_000
    const val MAX_VERTICES = 260_000
    /** A straight hop longer than this hides turns, so it is not drawn at all. */
    const val MAX_STRAIGHT_ROAD_HOP_METERS = 600.0
    const val MAX_STRAIGHT_RAIL_HOP_METERS = 6_000.0
    const val MAX_SEGMENT_METERS = 200_000.0
    const val MAX_PIECES = 1_200
    private const val MAX_LINES_PER_HOP = 12

    fun styleClass(mode: String?, vehicle: TransitLeg.Vehicle): String = when (vehicle) {
        TransitLeg.Vehicle.TRAIN -> "rail"
        TransitLeg.Vehicle.METRO -> "metro"
        TransitLeg.Vehicle.TRAM -> if (TransitColors.isCable(mode)) "other" else "tram"
        TransitLeg.Vehicle.BUS -> "bus"
        TransitLeg.Vehicle.TROLLEYBUS -> "trolley"
        TransitLeg.Vehicle.FERRY -> "ferry"
        else -> "other"
    }

    /**
     * How early a hop appears. Far out: main rail and busy bus corridors. City zoom adds trams
     * and every shared bus corridor; only a close view shows the streets a single line uses.
     */
    fun levelFor(vehicle: TransitLeg.Vehicle, lineCount: Int): Int = when (vehicle) {
        TransitLeg.Vehicle.TRAIN, TransitLeg.Vehicle.METRO -> 0
        TransitLeg.Vehicle.BUS, TransitLeg.Vehicle.TROLLEYBUS -> when {
            lineCount >= BUS_CORRIDOR_LINES -> 0
            lineCount >= 2 -> 1
            else -> 2
        }
        else -> 1
    }

    /** Lines that have to share a street before it counts as a backbone corridor far out. */
    const val BUS_CORRIDOR_LINES = 4

    /** Draw order: buses at the bottom, rail on top. */
    fun tierFor(cls: String): Int = when (cls) {
        "bus" -> 0
        "trolley" -> 1
        "ferry", "other" -> 2
        "tram" -> 3
        "metro" -> 4
        else -> 5
    }

    /** Sideways lane in pixels: buses left of the street's direction, rail right, trams centred. */
    fun laneFor(cls: String): Double = when (cls) {
        "bus", "trolley" -> -1.0
        "metro", "rail" -> 1.0
        else -> 0.0
    }

    /** Simplification in metres for a map showing [zoom]: about a pixel or two. */
    fun toleranceMeters(zoom: Int): Double = when {
        zoom >= 15 -> 2.0
        zoom >= 14 -> 3.0
        zoom >= 13 -> 8.0
        zoom >= 12 -> 14.0
        else -> 30.0
    }

    fun feedColor(routeColor: String?, mode: String, vehicle: TransitLeg.Vehicle): String {
        var s = routeColor?.trim().orEmpty()
        if (s.startsWith("#")) s = s.substring(1)
        if (s.length == 6 && s.all { it in "0123456789abcdefABCDEF" }) return "#" + s.uppercase()
        return TransitColors.baseModeHex(mode, vehicle)
    }

    /** Great-circle length of a `lat, lng` array in metres. */
    fun lengthMeters(coords: DoubleArray): Double {
        var total = 0.0
        var i = 2
        while (i + 1 < coords.size) {
            total += distance(coords[i - 2], coords[i - 1], coords[i], coords[i + 1])
            i += 2
        }
        return total
    }

    fun distance(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lng2 - lng1)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * 6_371_000.0 * kotlin.math.asin(min(1.0, kotlin.math.sqrt(h)))
    }

    /** Hops from the static route shapes (`/api/experimental/map/routes`), used abroad to fill gaps. */
    fun fromStaticLines(lines: List<Transitous.Line>, provider: TransitProviderId, simplifyMeters: Double = 3.0,
                        nowMs: Long = System.currentTimeMillis()): TransitNetworkSnapshot? {
        val hops = ArrayList<TransitHop>(lines.size)
        for (line in lines) {
            val pts = line.points
            if (pts.size < 2) continue
            val vehicle = TransitLeg.Vehicle.of(line.mode)
            var coords = DoubleArray(pts.size * 2)
            for ((i, p) in pts.withIndex()) { coords[i * 2] = p.lat; coords[i * 2 + 1] = p.lng }
            coords = simplify(coords, simplifyMeters)
            val mode = line.mode.uppercase()
            hops += TransitHop(coords, mode, vehicle, "#%06X".format(line.color and 0xFFFFFF), max(1, line.names.size),
                line.names.singleOrNull(), false)
        }
        if (hops.isEmpty()) return null
        hops.sortBy { tierFor(it.styleClass) }
        return TransitNetworkSnapshot(hops, emptyList(), nowMs, provider)
    }

    /** [filler] hops that [primary] does not already draw, behind the provider's own network. */
    fun merge(primary: TransitNetworkSnapshot, filler: TransitNetworkSnapshot): TransitNetworkSnapshot {
        val drawn = HashSet<Long>(primary.hops.size * 2)
        for (hop in primary.hops) if (!hop.straight) drawn.add(geometryKey(hop.coords) * 31L + tierFor(hop.styleClass))
        val extra = filler.hops.filter { it.coords.size > 4 && drawn.add(geometryKey(it.coords) * 31L + tierFor(it.styleClass)) }
        if (extra.isEmpty()) return primary
        return TransitNetworkSnapshot(extra + primary.hops, primary.pieces, primary.atMs, primary.provider,
            primary.segmentCount, primary.dropped)
    }

    /** Position `fraction` of the way along a `lat, lng` array. */
    fun pointAlong(coords: DoubleArray, fraction: Double, lengths: DoubleArray? = null): DoubleArray {
        val n = coords.size / 2
        if (n == 0) return DoubleArray(0)
        if (n == 1) return doubleArrayOf(coords[0], coords[1])
        val cum = lengths ?: DoubleArray(n).also { c ->
            c[0] = 0.0
            var i = 1
            while (i < n) {
                c[i] = c[i - 1] + distance(coords[(i - 1) * 2], coords[(i - 1) * 2 + 1], coords[i * 2], coords[i * 2 + 1])
                i++
            }
        }
        val total = cum[n - 1]
        if (total <= 0.0) return doubleArrayOf(coords[0], coords[1])
        val target = total * fraction.coerceIn(0.0, 1.0)
        var i = 1
        while (i < n - 1 && cum[i] < target) i++
        val segLen = (cum[i] - cum[i - 1]).coerceAtLeast(1e-9)
        val t = ((target - cum[i - 1]) / segLen).coerceIn(0.0, 1.0)
        return doubleArrayOf(
            coords[(i - 1) * 2] + (coords[i * 2] - coords[(i - 1) * 2]) * t,
            coords[(i - 1) * 2 + 1] + (coords[i * 2 + 1] - coords[(i - 1) * 2 + 1]) * t,
        )
    }

    private fun straightLimit(vehicle: TransitLeg.Vehicle): Double =
        if (vehicle == TransitLeg.Vehicle.TRAIN || vehicle == TransitLeg.Vehicle.METRO) MAX_STRAIGHT_RAIL_HOP_METERS else MAX_STRAIGHT_ROAD_HOP_METERS

    private class Builder {
        var coords: DoubleArray? = null
        var mode = ""
        var vehicle = TransitLeg.Vehicle.OTHER
        var colorHex = ""
        var lines: ArrayList<String>? = null
        var extraLines = 0
        var straight = false
        var length = 0.0
    }

    /**
     * Parses one answer. [scale] is `10^precision` of the polylines; [simplifyMeters] comes from
     * [toleranceMeters] for the zoom the map is at. Trips leaving within [activeWithinMs] are
     * also kept as pieces so their vehicles can be placed without a second request.
     */
    fun parseMapTrips(
        data: ByteArray, scale: Double, nowMs: Long, provider: TransitProviderId,
        simplifyMeters: Double = 3.0, activeWithinMs: Long = 5 * 60_000L,
    ): TransitNetworkSnapshot? {
        if (data.size > MAX_RESPONSE_BYTES || data.isEmpty()) return null
        val sc = JsonBytes(data)
        sc.ws()
        if (sc.peek() != '['.code) return null
        sc.i++
        val hops = LinkedHashMap<String, Builder>(1024)
        val pieces = ArrayList<TransitTripPiece>(256)
        var segments = 0
        while (true) {
            sc.ws()
            val c = sc.peek()
            if (c == ']'.code || c < 0) break
            if (c == ','.code) { sc.i++; continue }
            if (c == '{'.code) {
                segments++
                if (hops.size < MAX_HOPS * 2) parseSegment(sc, scale, nowMs, simplifyMeters, activeWithinMs, hops, pieces)
                else sc.skipValue()
            } else sc.skipValue()
        }

        val out = ArrayList<TransitHop>(hops.size)
        var dropped = 0
        for (b in hops.values) {
            val coords = b.coords ?: continue
            if (b.length > MAX_SEGMENT_METERS) { dropped++; continue }
            if (b.straight && b.length > straightLimit(b.vehicle)) { dropped++; continue }
            val lines = b.lines
            val count = (lines?.size ?: 0) + b.extraLines
            // A shield names the line only where a single line runs; a shared corridor stays unlabelled.
            out += TransitHop(coords, b.mode, b.vehicle, b.colorHex, max(1, count), lines?.singleOrNull(), b.straight)
        }
        out.sortBy { tierFor(it.styleClass) }
        // Keep the network under a fixed vertex budget: local bus hops go first.
        var vertices = 0L
        for (hop in out) vertices += hop.pointCount
        if (vertices > MAX_VERTICES || out.size > MAX_HOPS) {
            val ranked = out.sortedWith(compareBy<TransitHop> { it.level }.thenBy { it.lineCount }.thenBy { it.lengthMeters })
            val kept = ArrayList<TransitHop>(out.size)
            var count = 0L
            for (hop in ranked) {
                if (kept.size >= MAX_HOPS) break
                val pts = hop.pointCount.toLong()
                if (count + pts > MAX_VERTICES && kept.size > 200) continue
                kept += hop
                count += pts
            }
            kept.sortBy { tierFor(it.styleClass) }
            return TransitNetworkSnapshot(kept, pieces, nowMs, provider, segments, dropped + (out.size - kept.size))
        }
        return TransitNetworkSnapshot(out, pieces, nowMs, provider, segments, dropped)
    }

    private fun parseSegment(
        sc: JsonBytes, scale: Double, nowMs: Long, simplifyMeters: Double, activeWithinMs: Long,
        hops: LinkedHashMap<String, Builder>, pieces: ArrayList<TransitTripPiece>,
    ) {
        sc.i++ // {
        var coords: DoubleArray? = null
        var mode = ""
        var routeColor: String? = null
        var departure = 0L
        var arrival = 0L
        var scheduledDeparture: Long? = null
        var realTime = false
        val fromStop = arrayOfNulls<String>(2)
        val toStop = arrayOfNulls<String>(2)
        var tripStart = -1
        var tripEnd = -1
        while (true) {
            sc.ws()
            val c = sc.peek()
            if (c == '}'.code || c < 0) break
            if (c == ','.code) { sc.i++; continue }
            val key = sc.readString() ?: run { sc.skipValue(); continue }
            sc.colon()
            when (key) {
                "polyline" -> coords = if (sc.peek() == '"'.code) decodePolyline(sc, scale) else run { sc.skipValue(); null }
                "mode" -> { mode = sc.readString() ?: ""; sc.ws() }
                "routeColor" -> { routeColor = sc.readString(); sc.ws() }
                "departure" -> { departure = sc.readTime() ?: 0L }
                "arrival" -> { arrival = sc.readTime() ?: 0L }
                "scheduledDeparture" -> { scheduledDeparture = sc.readTime() }
                "realTime" -> { realTime = sc.readBool() == true }
                "from" -> readStop(sc, fromStop)
                "to" -> readStop(sc, toStop)
                "trips" -> { sc.ws(); tripStart = sc.i; sc.skipValue(); tripEnd = sc.i }
                else -> sc.skipValue()
            }
        }
        if (sc.peek() == '}'.code) sc.i++
        // Where the next segment starts; the second look at the trips must not rewind past it.
        val objectEnd = sc.i
        val pts = coords ?: return
        if (pts.size < 4 || mode.isEmpty()) return
        val upper = mode.uppercase()
        if (upper == "WALK" || upper == "AIRPLANE" || upper == "BIKE" || upper == "CAR" || upper == "RENTAL") return
        val vehicle = TransitLeg.Vehicle.of(upper)
        val straight = pts.size == 4
        // The server's "distance" is the whole trip's, so the hop's own geometry decides.
        val length = lengthMeters(pts)
        val cls = styleClass(upper, vehicle)
        // The same street is drawn once however many lines, trips and directions use it.
        val key = if (straight) {
            val a = stopKey(fromStop, pts, 0)
            val b = stopKey(toStop, pts, 2)
            "s" + minOf(a, b) + ">" + maxOf(a, b) + "|" + cls
        } else {
            "g" + geometryKey(pts) + "|" + cls
        }
        var b = hops[key]
        val isNew = b == null
        if (isNew) {
            b = Builder()
            b.coords = if (straight || simplifyMeters <= 0.0) pts else simplify(pts, simplifyMeters)
            if (b.coords!!.size < 4) { b.coords = pts }
            b.mode = upper
            b.vehicle = vehicle
            b.colorHex = feedColor(routeColor, upper, vehicle)
            b.straight = straight
            b.length = length
            hops[key] = b
        }
        val builder = b!!
        // Second look at the trips: only line names and the trips about to leave are kept.
        if (tripStart < 0 || tripEnd <= tripStart) return
        val lines = builder.lines ?: ArrayList<String>(4).also { builder.lines = it }
        sc.i = tripStart
        sc.ws()
        if (sc.peek() != '['.code) { sc.i = objectEnd; return }
        sc.i++
        while (true) {
            sc.ws()
            val c = sc.peek()
            if (c == ']'.code || c < 0) break
            if (c == ','.code) { sc.i++; continue }
            if (c != '{'.code) { sc.skipValue(); continue }
            sc.i++
            var tripId: String? = null
            var name: String? = null
            while (true) {
                sc.ws()
                val c2 = sc.peek()
                if (c2 == '}'.code || c2 < 0) break
                if (c2 == ','.code) { sc.i++; continue }
                val k = sc.readString() ?: break
                sc.colon()
                when (k) {
                    "tripId" -> { tripId = sc.readString(); sc.ws() }
                    "routeShortName" -> { name = sc.readString()?.cleanLine(); sc.ws() }
                    "displayName" -> { if (name == null) name = sc.readString()?.cleanLine(); sc.ws() }
                    else -> sc.skipValue()
                }
            }
            if (sc.peek() == '}'.code) sc.i++
            if (name != null) {
                if (name !in lines) {
                    if (lines.size < MAX_LINES_PER_HOP) lines.add(name) else builder.extraLines++
                }
                // No vehicle glides along a straight hop that is too long to be drawn either.
                val drawn = !builder.straight || builder.length <= straightLimit(builder.vehicle)
                if (drawn && tripId != null && arrival > departure && departure <= nowMs + activeWithinMs && arrival >= nowMs - 60_000L &&
                    pieces.size < MAX_PIECES) {
                    pieces += TransitTripPiece(tripId, name, upper, builder.colorHex, toStop[1] ?: "",
                        departure, arrival, scheduledDeparture, realTime, builder.coords!!)
                }
            }
        }
        sc.i = objectEnd
    }

    private fun readStop(sc: JsonBytes, out: Array<String?>) {
        sc.ws()
        if (sc.peek() != '{'.code) { sc.skipValue(); return }
        sc.i++
        while (true) {
            sc.ws()
            val c = sc.peek()
            if (c == '}'.code || c < 0) break
            if (c == ','.code) { sc.i++; continue }
            val key = sc.readString() ?: run { sc.skipValue(); continue }
            sc.colon()
            when (key) {
                "stopId" -> { out[0] = sc.readString(); sc.ws() }
                "name" -> { out[1] = sc.readString(); sc.ws() }
                else -> sc.skipValue()
            }
        }
        if (sc.peek() == '}'.code) sc.i++
    }

    private fun String.cleanLine(): String? = trim().takeIf { it.isNotEmpty() && it.length <= 24 }

    private fun stopKey(stop: Array<String?>, pts: DoubleArray, at: Int): String {
        val id = stop[0]
        if (!id.isNullOrEmpty()) return id
        return "${Math.round(pts[at] * 1e4)}:${Math.round(pts[at + 1] * 1e4)}"
    }

    /** Direction-independent 64-bit signature of a polyline. */
    internal fun geometryKey(coords: DoubleArray): Long {
        var forward = -0x340d631b7bdddcdbL
        var reverse = -0x340d631b7bdddcdbL
        var i = 0
        var j = coords.size - 2
        while (i < coords.size) {
            forward = (forward xor Math.round(coords[i] * 1e5)) * 0x100000001b3L
            forward = (forward xor Math.round(coords[i + 1] * 1e5)) * 0x100000001b3L
            reverse = (reverse xor Math.round(coords[j] * 1e5)) * 0x100000001b3L
            reverse = (reverse xor Math.round(coords[j + 1] * 1e5)) * 0x100000001b3L
            i += 2
            j -= 2
        }
        return min(forward, reverse)
    }

    /** Douglas–Peucker on a `lat, lng` array, in place of the object lists the rest of the app uses. */
    fun simplify(pts: DoubleArray, toleranceMeters: Double): DoubleArray {
        val n = pts.size / 2
        if (n <= 2 || toleranceMeters <= 0.0) return pts
        val tolDeg = toleranceMeters / 111_320.0
        val tolSq = tolDeg * tolDeg
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = IntArray(n * 2)
        var top = 0
        stack[top++] = 0
        stack[top++] = n - 1
        while (top >= 2) {
            val end = stack[--top]
            val start = stack[--top]
            val ax = pts[start * 2 + 1]; val ay = pts[start * 2]
            val bx = pts[end * 2 + 1]; val by = pts[end * 2]
            val dx = bx - ax; val dy = by - ay
            val lenSq = dx * dx + dy * dy
            var maxDistSq = 0.0
            var index = start
            for (i in start + 1 until end) {
                val px = pts[i * 2 + 1]; val py = pts[i * 2]
                val distSq = if (lenSq < 1e-18) {
                    val ex = px - ax; val ey = py - ay
                    ex * ex + ey * ey
                } else {
                    val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
                    val qx = ax + t * dx - px
                    val qy = ay + t * dy - py
                    qx * qx + qy * qy
                }
                if (distSq > maxDistSq) { maxDistSq = distSq; index = i }
            }
            if (maxDistSq > tolSq && index != start && index != end) {
                keep[index] = true
                stack[top++] = start; stack[top++] = index
                stack[top++] = index; stack[top++] = end
            }
        }
        var count = 0
        for (i in 0 until n) if (keep[i]) count++
        if (count == n) return pts
        val out = DoubleArray(count * 2)
        var o = 0
        for (i in 0 until n) if (keep[i]) { out[o] = pts[i * 2]; out[o + 1] = pts[i * 2 + 1]; o += 2 }
        return out
    }

    /** Valhalla/Google encoded polyline read straight from the bytes. */
    private fun decodePolyline(sc: JsonBytes, scale: Double): DoubleArray? {
        sc.i++ // opening quote
        var out = DoubleArray(512)
        var count = 0
        var lat = 0L
        var lng = 0L
        var ended = false
        fun next(): Long {
            var result = 0L
            var shift = 0
            while (sc.i < sc.size) {
                val c = sc.b[sc.i].toInt()
                if (c < 63) { ended = true; return 0L }
                sc.i++
                val v = c - 63
                result = result or ((v and 0x1f).toLong() shl shift)
                shift += 5
                if (v < 0x20) break
            }
            ended = sc.i >= sc.size
            return if ((result and 1L) != 0L) (result shr 1).inv() else result shr 1
        }
        while (!ended) {
            lat += next(); if (ended) break
            lng += next(); if (ended) break
            val la = lat / scale
            val lo = lng / scale
            if (la < -85.051129 || la > 85.051129 || lo < -180.0 || lo > 180.0) return null
            if (count + 2 > out.size) out = out.copyOf(out.size * 2)
            out[count++] = la
            out[count++] = lo
        }
        if (sc.peek() == '"'.code) sc.i++
        return if (count >= 4) out.copyOf(count) else null
    }

    /** Vehicles inside the snapshot's pieces at [nowMs], in the shape the Oběhy feed also uses. */
    fun vehicles(pieces: List<TransitTripPiece>, nowMs: Long, provider: TransitProviderId = TransitProviderId.TRANSITOUS): List<ObehyVehicle> {
        val out = LinkedHashMap<String, ObehyVehicle>(128)
        for (piece in pieces) {
            if (nowMs < piece.departure - 15_000L || nowMs > piece.arrival + 15_000L) continue
            if (piece.tripId in out) continue
            val fraction = if (piece.arrival > piece.departure) (nowMs - piece.departure).toDouble() / (piece.arrival - piece.departure) else 1.0
            val at = pointAlong(piece.coords, fraction)
            out[piece.tripId] = ObehyVehicle(
                id = piece.tripId, position = LatLng(at[0], at[1]), bearing = null, reportedAt = nowMs,
                line = piece.line, mode = piece.mode, tripId = piece.tripId, serviceDate = null,
                headsign = piece.toName.takeIf(String::isNotBlank),
                delay = piece.scheduledDeparture?.let { ((piece.departure - it) / 60_000L).toInt() },
                source = "${provider.wire}-${if (piece.realTime) "rt" else "tt"}",
            )
        }
        return out.values.toList()
    }
}
