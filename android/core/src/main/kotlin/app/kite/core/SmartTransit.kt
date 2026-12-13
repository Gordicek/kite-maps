package app.kite.core

import kotlinx.coroutines.*
import kotlin.math.abs

/** Keep provider-specific IDs and realtime data on every row. Never merge rows within one feed. */
object SmartTransit {
    private suspend fun <T> query(load: suspend () -> T?): T? = try {
        withTimeoutOrNull(12_000) { load() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun <T> combine(primary: suspend () -> T?, extra: suspend () -> T?, merge: (T, T) -> T): T? =
        withContext(Dispatchers.IO) {
            val supplement = async { query(extra) }
            val first = query(primary)
            val second = supplement.await()
            when {
                first == null -> second
                second == null -> first
                else -> merge(first, second)
            }
        }

    private fun <T, K> fill(first: List<T>, second: List<T>, key: (T) -> K, matches: (T, T) -> Boolean): List<T> {
        if (first.isEmpty() || second.isEmpty()) return first.ifEmpty { second }
        val index = first.groupBy(key)
        return first + second.filter { row -> index[key(row)].orEmpty().none { matches(it, row) } }
    }

    private fun name(value: String?) = TransitMapStop.nameKey(value.orEmpty())
    private fun line(value: String?) = name(value).replace(" ", "")
    private fun sameStop(a: String?, b: String?): Boolean {
        val x = name(a)
        val y = name(b)
        return x == y || minOf(x.length, y.length) >= 5 && (x.endsWith(" $y") || y.endsWith(" $x"))
    }
    private fun scheduled(time: Long, delay: Int?) = time - (delay ?: 0) * 60_000L

    fun departures(a: List<Transitous.Departure>, b: List<Transitous.Departure>) =
        fill(a, b, { it.vehicle to line(it.line) }) { x, y ->
            sameStop(x.headsign, y.headsign) && sameStop(x.stopName, y.stopName) &&
                abs(scheduled(x.time, x.delayMinutes) - scheduled(y.time, y.delayMinutes)) < 60_000
        }.sortedBy { it.time }

    fun stops(a: List<Transitous.Stop>, b: List<Transitous.Stop>) =
        fill(a, b, { name(it.name) }) { x, y -> x.at.distanceTo(y.at) < 14 && x.vehicles.containsAll(y.vehicles) }

    // A provider can split a line into several shapes, reverse its geometry or
    // use a different realtime estimate. Compare services within this viewport,
    // keeping every variant from the primary feed and only missing lines from the other.
    private fun service(mode: String, raw: String?) = TransitLeg.Vehicle.of(mode) to
        line(raw).removePrefix("tramvaj").removePrefix("tram").removePrefix("bus").trimStart('0')

    // Provider IDs differ, and a route number alone cannot identify a segment.
    // Index both ends so the reverse direction and slightly shifted platforms match.
    fun lines(a: List<Transitous.MapLine>, b: List<Transitous.MapLine>): List<Transitous.MapLine> {
        if (a.isEmpty() || b.isEmpty()) return a.ifEmpty { b }
        fun key(m: Transitous.MapLine) = service(m.mode, m.line)
        // A single busy service may account for hundreds of hops. Index by service
        // and latitude of either endpoint before doing any geodesic comparisons.
        fun band(at: LatLng) = kotlin.math.floor(at.lat * 1000).toInt()
        val byLine = a.filter { it.points.size >= 2 }.groupBy(::key).mapValues { (_, rows) ->
            val index = mutableMapOf<Int, MutableList<Transitous.MapLine>>()
            for (hop in rows) {
                val start = band(hop.points.first())
                val end = band(hop.points.last())
                index.getOrPut(start) { mutableListOf() }.add(hop)
                if (start != end) index.getOrPut(end) { mutableListOf() }.add(hop)
            }
            index
        }
        val added = b.filter { extra ->
            val p = extra.points
            if (p.size < 2) return@filter false
            val index = byLine[key(extra)] ?: return@filter true
            val row = band(p.first())
            (row - 1..row + 1).none { cell ->
                index[cell].orEmpty().any { local ->
                    val q = local.points
                    ((q.first().distanceTo(p.first()) < 70 && q.last().distanceTo(p.last()) < 70) ||
                        (q.first().distanceTo(p.last()) < 70 && q.last().distanceTo(p.first()) < 70)) &&
                        (p.size == 2 || q.size == 2 || q[q.size / 2].distanceTo(p[p.size / 2]) < 160)
                }
            }
        }
        return if (added.isEmpty()) a else a + added
    }

    fun vehicles(a: List<ObehyVehicle>, b: List<ObehyVehicle>) =
        fill(a, b, { service(it.mode, it.line) }) { x, y ->
            !x.line.isNullOrBlank() || x.id == y.id || x.tripId != null && x.tripId == y.tripId ||
                sameStop(x.headsign, y.headsign) && x.position != null && y.position != null &&
                x.position.distanceTo(y.position) < 240
        }.distinctBy { it.id }

    // Length prefix leaves opaque MOTIS tokens intact even when they contain separators.
    private fun pair(a: String?, b: String?) = when {
        a == null -> b
        b == null -> a
        else -> "both:${a.length}:$a$b"
    }
    fun split(cursor: String?): Pair<String, String>? {
        if (cursor == null || !cursor.startsWith("both:")) return null
        val body = cursor.removePrefix("both:")
        val n = body.substringBefore(':').toIntOrNull() ?: return null
        val data = body.substringAfter(':', "")
        if (n !in 1 until data.length) return null
        val a = data.take(n)
        val b = data.drop(n)
        if (decodeProviderCursor(a)?.first !in setOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.OBEHY_API) ||
            decodeProviderCursor(b)?.first != TransitProviderId.TRANSITOUS) return null
        return a to b
    }

    fun boards(a: Transitous.Board, b: Transitous.Board): Transitous.Board =
        if (a.departures.isEmpty()) b else a.copy(departures = departures(a.departures, b.departures),
            nextCursor = pair(a.nextCursor, b.nextCursor))

    fun plans(a: TransitPage, b: TransitPage): TransitPage {
        if (a.trips.isEmpty()) return if (b.trips.isEmpty() && a.status == TransitQueryStatus.NO_RESULTS) a else b
        val trips = fill(a.trips, b.trips, { t -> t.rides.map { it.vehicle to line(it.line) } }) { x, y ->
            x.rides.isNotEmpty() && x.rides.zip(y.rides).all { (u, v) ->
                u.depart != null && v.depart != null && sameStop(u.fromName, v.fromName) && sameStop(u.toName, v.toName) &&
                    abs(scheduled(u.depart, u.delayMinutes) - scheduled(v.depart, v.delayMinutes)) < 60_000
            }
        }
        return a.copy(trips = trips.sortedWith(fastestTransitOrder), earlier = pair(a.earlier, b.earlier),
            later = pair(a.later, b.later))
    }
}
