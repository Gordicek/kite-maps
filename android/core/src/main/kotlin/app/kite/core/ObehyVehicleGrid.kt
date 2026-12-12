package app.kite.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.floor

/**
 * The vehicle map's canonical grid (`.obehy-specs/grid.ts`): the map asks for vehicles by fixed
 * cells, not by its viewport — every viewer asks for the same URLs, so the caches in front serve
 * them all, and the API accepts these cells only. A cell answering the API's most vehicles is
 * checkpointed and asked as quarters next round, down to a quarter degree; answers merge one row
 * per vehicle with the newest `position_at ?: last_seen` fix kept (`.obehy-specs/queries.ts`),
 * and a vehicle already drawn at a newer fix keeps that position.
 */

/** Shared canonical tile grid described by the Oběhy web client. */
object ObehyVehicleGrid {
    val area = Box(48.4, 11.8, 51.2, 19.1)
    const val VEHICLES_LIMIT = 3000

    data class Cell(val x: Int, val y: Int, val quarters: Int) {
        val key: String get() = listOf(x, y, x + quarters, y + quarters).joinToString(",") { (it / 4.0).plain() }

        fun children(): List<Cell> {
            if (quarters <= 1) return emptyList()
            val half = quarters / 2
            return listOf(Cell(x, y, half), Cell(x + half, y, half), Cell(x, y + half, half), Cell(x + half, y + half, half))
        }
    }

    fun cellsFor(bounds: Box, split: (String) -> Boolean = { false }): List<Cell> {
        val west = maxOf(bounds.w, area.w)
        val east = minOf(bounds.e, area.e)
        val south = maxOf(bounds.s, area.s)
        val north = minOf(bounds.n, area.n)
        if (!(west < east && south < north)) return emptyList()
        return buildList {
            fun addCell(cell: Cell) {
                val parts = if (split(cell.key)) cell.children() else emptyList()
                if (parts.isEmpty()) add(cell)
                else parts.filter {
                    it.x / 4.0 < east && (it.x + it.quarters) / 4.0 > west &&
                        it.y / 4.0 < north && (it.y + it.quarters) / 4.0 > south
                }.forEach(::addCell)
            }
            for (y in floor(south).toInt() until kotlin.math.ceil(north).toInt()) {
                for (x in floor(west).toInt() until kotlin.math.ceil(east).toInt()) addCell(Cell(x * 4, y * 4, 4))
            }
        }
    }

    fun mergeVehicles(vehicles: Iterable<ObehyVehicle>): List<ObehyVehicle> {
        val merged = LinkedHashMap<String, ObehyVehicle>()
        for (row in vehicles) {
            val existing = merged[row.id]
            if (existing == null || row.reportedAt > existing.reportedAt) merged[row.id] = row
        }
        return merged.values.toList()
    }
}

// --- The spec-exact port: bounds, cells and keys (.obehy-specs/grid.ts). ---

/** A viewport or a cell's area: west/south/east/north degrees. */
data class ObehyBounds(val west: Double, val south: Double, val east: Double, val north: Double)

/** Czechia with a margin: the map's reach and the cells' clamp. */
val OBEHY_AREA = ObehyBounds(west = 11.8, south = 48.4, east = 19.1, north = 51.2)

/** The API's most vehicles in one answer (api-v1.toml `vehicles.limit`); a full cell is split. */
const val OBEHY_VEHICLES_LIMIT = 3000

/** Vehicles poll at the worker's tick; the map re-asks the cells on the wall clock's 10 s. */
const val OBEHY_VEHICLES_POLL_MS = 10_000L
const val OBEHY_TICK_LAG_MS = 1_500L

/** One grid cell counted in quarter degrees, so its edges print exactly (14.25, not 14.249999). */
data class ObehyCell(val key: String, val x: Int, val y: Int, val size: Int)

/** A quarter-degree count as the API sees it: 56 → "14", 57 → "14.25", 58 → "14.5", -2 → "-0.5". */
internal fun obehyQuarter(n: Int): String {
    if (n % 4 == 0) return (n / 4).toString()
    val sign = if (n < 0) "-" else ""
    val a = if (n < 0) -n else n
    val fraction = when (a % 4) { 1 -> "25"; 2 -> "5"; else -> "75" }
    return "$sign${a / 4}.$fraction"
}

/** The cell at quarter-degree coordinates [x], [y] with a [size] in quarter degrees; its key is
 * the bbox parameter, "minlon,minlat,maxlon,maxlat". */
internal fun obehyCell(x: Int, y: Int, size: Int): ObehyCell =
    ObehyCell("${obehyQuarter(x)},${obehyQuarter(y)},${obehyQuarter(x + size)},${obehyQuarter(y + size)}",
        x, y, size)

/** A cell's four quarters, or none when it is already the smallest (a quarter degree). */
internal fun ObehyCell.quarters(): List<ObehyCell> {
    if (size <= 1) return emptyList()
    val h = size / 2
    return listOf(obehyCell(x, y, h), obehyCell(x + h, y, h), obehyCell(x, y + h, h), obehyCell(x + h, y + h, h))
}

private fun obehyOverlaps(c: ObehyCell, west: Double, south: Double, east: Double, north: Double): Boolean =
    c.x / 4.0 < east && (c.x + c.size) / 4.0 > west && c.y / 4.0 < north && (c.y + c.size) / 4.0 > south

/** The cells covering the part of [bounds] inside [OBEHY_AREA]; a cell whose [split] says so is
 * replaced by its quarters (and theirs, when they split too). Hostile bounds — NaN, inverted,
 * empty after the clamp — answer nothing. */
internal fun obehyCells(bounds: ObehyBounds?, split: (String) -> Boolean = { false }): List<ObehyCell> {
    if (bounds == null) return emptyList()
    val west = maxOf(bounds.west, OBEHY_AREA.west)
    val east = minOf(bounds.east, OBEHY_AREA.east)
    val south = maxOf(bounds.south, OBEHY_AREA.south)
    val north = minOf(bounds.north, OBEHY_AREA.north)
    if (!(west < east && south < north)) return emptyList()
    val out = ArrayList<ObehyCell>()
    fun add(c: ObehyCell) {
        val parts = if (split(c.key)) c.quarters() else emptyList()
        if (parts.isEmpty()) { out += c; return }
        for (p in parts) if (obehyOverlaps(p, west, south, east, north)) add(p)
    }
    var y = floor(south).toInt()
    while (y < north) {
        var x = floor(west).toInt()
        while (x < east) { add(obehyCell(x * 4, y * 4, 4)); x++ }
        y++
    }
    return out
}

// --- The merge (.obehy-specs/queries.ts), on the API's own vehicle rows. ---

/** When a vehicle's position was fixed: its report's time, or its last heard time when the
 * answer gives none. An unparsable stamp sorts oldest, never a crash. */
internal fun obehyFixedAt(v: ObehyVehicleData): Long =
    obehyMoment(v.position_at) ?: obehyMoment(v.last_seen) ?: 0L

/** A vehicle row the map can draw: coordinates present, finite and in range. */
internal fun obehyPlacedAt(v: ObehyVehicleData): LatLng? {
    val lat = v.latitude ?: return null
    val lng = v.longitude ?: return null
    return if (lat in -90.0..90.0 && lng in -180.0..180.0) LatLng(lat, lng) else null
}

/** One row per vehicle across cells: one on a cell's edge comes in both, the newer fix kept. A
 * vehicle [held] (drawn from an earlier answer) at a newer fix keeps that position: an answer
 * older than one already drawn (a proxy's stale copy, a cell's cached answer after a pan or a
 * zoom) would draw it back along its way, and the next answer forward again. */
internal fun mergeObehyVehicles(
    answers: List<List<ObehyVehicleData>?>,
    held: List<ObehyVehicleData> = emptyList(),
): List<ObehyVehicleData> {
    val byId = LinkedHashMap<String, ObehyVehicleData>()
    for (vehicles in answers) for (v in vehicles.orEmpty()) {
        val id = v.vehicle_id?.takeIf(String::isNotBlank) ?: continue
        if (obehyPlacedAt(v) == null) continue
        val had = byId[id]
        if (had == null || obehyFixedAt(v) > obehyFixedAt(had)) byId[id] = v
    }
    for (was in held) {
        val id = was.vehicle_id ?: continue
        val now = byId[id] ?: continue
        if (obehyFixedAt(was) > obehyFixedAt(now)) byId[id] = now.copy(
            latitude = was.latitude, longitude = was.longitude, bearing = was.bearing, position_at = was.position_at)
    }
    return byId.values.toList()
}

/** A vehicle's newest fix among the cell answers (the one it was clicked on). */
internal fun obehyRowAmong(answers: List<List<ObehyVehicleData>?>, vehicleId: String): ObehyVehicleData? {
    var best: ObehyVehicleData? = null
    for (vehicles in answers) for (v in vehicles.orEmpty()) {
        if (v.vehicle_id != vehicleId) continue
        if (best == null || obehyFixedAt(v) > obehyFixedAt(best)) best = v
    }
    return best
}

/**
 * The grid checkpoint: which cells last answered full, and the vehicles the last round drew.
 * [cells] asks full cells as quarters; [vehiclesIn] fetches a viewport's cells together (a few
 * at a time, each request bounded and cancellable, one lost cell costing only its own rows),
 * records their sizes and merges one list per round.
 */
class ObehyVehicleGridCheckpoint {
    private val counts = HashMap<String, Int>()
    private val limiter = Semaphore(8)

    /** The vehicles the last round drew; a vehicle held at a newer fix keeps that position. */
    var held: List<ObehyVehicleData> = emptyList()
        private set

    /** The cell keys whose last answer hit the limit: they are asked as quarters instead. */
    val fullCells: Set<String>
        get() = synchronized(counts) { counts.filterValues { it >= OBEHY_VEHICLES_LIMIT }.keys }

    /** The cells a viewport asks now, from the checkpoint's full-cell knowledge. */
    fun cells(bounds: ObehyBounds?): List<ObehyCell> =
        obehyCells(bounds) { key -> synchronized(counts) { counts[key] ?: 0 } >= OBEHY_VEHICLES_LIMIT }

    /** Note how many rows a cell's answer carried (0 after a lost cell). */
    fun record(key: String, rows: Int) { synchronized(counts) { counts[key] = rows } }

    /** One list per round: [answers] merged with the held positions, which this keeps for the next round. */
    fun merge(answers: List<List<ObehyVehicleData>?>, held: List<ObehyVehicleData> = this.held): List<ObehyVehicleData> =
        mergeObehyVehicles(answers, held).also { this.held = it }

    fun rowAmong(answers: List<List<ObehyVehicleData>?>, vehicleId: String): ObehyVehicleData? =
        obehyRowAmong(answers, vehicleId)

    /** The vehicles in view (none for `null`), from the grid cells it covers. A cell whose answer
     * is full may be missing vehicles: it is asked as quarters instead. Cancellation stops every
     * cell at once and leaves the checkpoint's held positions for the next round. */
    suspend fun vehiclesIn(bounds: ObehyBounds?): List<ObehyVehicleData> {
        val asked = cells(bounds)
        if (asked.isEmpty()) { held = emptyList(); return emptyList() }
        val answers: List<List<ObehyVehicleData>> = coroutineScope {
            asked.map { cell -> async { limiter.withPermit { cellVehicles(cell.key) } } }.map { it.await() }
        }
        asked.forEachIndexed { index, cell -> record(cell.key, answers[index].size) }
        return merge(answers)
    }

    private suspend fun cellVehicles(key: String): List<ObehyVehicleData> =
        try { ObehyApi.vehicles(bbox = key).vehicles }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { emptyList() }
}
