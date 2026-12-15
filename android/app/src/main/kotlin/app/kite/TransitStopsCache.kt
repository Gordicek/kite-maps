package app.kite

import app.kite.core.Box
import app.kite.core.CzechTransitSource
import app.kite.core.LatLng
import app.kite.core.Place
import kotlin.math.floor

/**
 * Dedicated spatial RAM cache for public-transit stops, completely isolated from the POI engine.
 *
 * Partitions the map into fixed ~4.4 km x 4.3 km geographic cells so panning/zooming paints
 * immediately from memory (0 ms) with zero viewport-moving blocks and zero random stop drops.
 */
object TransitStopsCache {
    private const val CELL_LAT = 0.040
    private const val CELL_LNG = 0.060
    private const val MAX_CELLS = 140
    private const val TTL_MS = 8 * 60_000L

    data class Cell(val row: Int, val col: Int) {
        val key: String get() = "$row:$col"
        val bounds: Box
            get() = Box(
                s = row * CELL_LAT,
                w = col * CELL_LNG,
                n = (row + 1) * CELL_LAT,
                e = (col + 1) * CELL_LNG,
            )
        val center: LatLng
            get() = LatLng((row + 0.5) * CELL_LAT, (col + 0.5) * CELL_LNG)
    }

    private data class Entry(val fetchedAt: Long, val stops: List<Place>)

    private var cachedSource: CzechTransitSource? = null
    private val cells = object : LinkedHashMap<String, Entry>(160, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_CELLS
    }

    @Synchronized
    fun ensureSource(source: CzechTransitSource) {
        if (cachedSource != source) {
            cachedSource = source
            cells.clear()
        }
    }

    @Synchronized
    fun clear() {
        cells.clear()
    }

    /** Keeps only the most recently used cells when memory is tight. */
    @Synchronized
    fun trim() {
        val keep = 24
        while (cells.size > keep) cells.remove(cells.keys.first())
    }

    fun cellsFor(bounds: Box, maxCells: Int = 12): List<Cell> {
        val r0 = floor(bounds.s / CELL_LAT).toInt()
        val r1 = floor(bounds.n / CELL_LAT).toInt()
        val c0 = floor(bounds.w / CELL_LNG).toInt()
        val c1 = floor(bounds.e / CELL_LNG).toInt()
        if (r1 < r0 || c1 < c0) return emptyList()
        val midRow = (r0 + r1) / 2.0
        val midCol = (c0 + c1) / 2.0
        val all = ArrayList<Cell>((r1 - r0 + 1) * (c1 - c0 + 1))
        for (r in r0..r1) {
            for (c in c0..c1) all += Cell(r, c)
        }
        return all
            .sortedBy { (it.row - midRow) * (it.row - midRow) + (it.col - midCol) * (it.col - midCol) }
            .take(maxCells)
    }

    @Synchronized
    fun missingCells(bounds: Box, source: CzechTransitSource, nowMs: Long = System.currentTimeMillis(), maxCells: Int = 9): List<Cell> {
        ensureSource(source)
        return cellsFor(bounds, 36).filter { cell ->
            val entry = cells[cell.key]
            entry == null || nowMs - entry.fetchedAt > TTL_MS
        }.take(maxCells)
    }

    @Synchronized
    fun put(cell: Cell, source: CzechTransitSource, stops: List<Place>, nowMs: Long = System.currentTimeMillis()) {
        ensureSource(source)
        cells[cell.key] = Entry(nowMs, stops)
    }

    /**
     * Immediate 0ms spatial read for all cached transit stops inside [bounds], sorted closest to [center].
     * Caps count smoothly by zoom level so dense city centers stay fast and readable.
     */
    @Synchronized
    fun query(bounds: Box, center: LatLng, zoom: Double, source: CzechTransitSource, nowMs: Long = System.currentTimeMillis()): List<Place> {
        ensureSource(source)
        val marginLat = (bounds.n - bounds.s) * 0.18
        val marginLng = (bounds.e - bounds.w) * 0.18
        val expanded = Box(bounds.s - marginLat, bounds.w - marginLng, bounds.n + marginLat, bounds.e + marginLng)
        val byId = LinkedHashMap<String, Place>()
        for (cell in cellsFor(expanded, maxCells = 24)) {
            val entry = cells[cell.key] ?: continue
            if (nowMs - entry.fetchedAt > TTL_MS * 2) continue
            for (stop in entry.stops) {
                if (stop.location.lat in expanded.s..expanded.n && stop.location.lng in expanded.w..expanded.e) {
                    byId.putIfAbsent(stop.id, stop)
                }
            }
        }
        val cap = when {
            zoom < 12.0 -> 950
            zoom < 13.5 -> 720
            else -> 440
        }
        return byId.values
            .map { it to it.location.distanceTo(center) }
            .sortedBy { it.second }
            .take(cap)
            .map { it.first }
    }
}
