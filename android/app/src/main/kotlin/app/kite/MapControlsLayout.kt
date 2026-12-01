package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.ui.graphics.vector.ImageVector
import app.kite.core.Json
import app.kite.core.TravelMode
import app.kite.core.asMap
import app.kite.core.asMaps
import kotlin.math.abs

enum class MapControlMode(val en: String, val cs: String, val isNav: Boolean) {
    BROWSE("Classic map", "Mapa", false),
    NAV_DRIVE("Drive", "Auto", true),
    NAV_BIKE("Bike", "Kolo", true),
    NAV_WALK("Walk", "Chůze", true);

    val title: String get() = kt(en, cs)

    companion object {
        val ALL_NAV = setOf(NAV_DRIVE, NAV_BIKE, NAV_WALK)
        val ALL = entries.toSet()

        fun forTravelMode(mode: TravelMode): MapControlMode = when (mode) {
            TravelMode.DRIVE -> NAV_DRIVE
            TravelMode.BIKE -> NAV_BIKE
            TravelMode.WALK -> NAV_WALK
        }
    }
}

enum class MapControlId(
    val en: String,
    val cs: String,
    val icon: ImageVector,
    val supportedModes: Set<MapControlMode>,
) {
    LAYERS("Layers", "Vrstvy", Icons.Outlined.Layers, MapControlMode.ALL),
    MY_LOCATION("My location", "Moje poloha", Icons.Filled.MyLocation, MapControlMode.ALL),
    ZOOM_IN("Zoom in", "Přiblížit", Icons.Filled.Add, MapControlMode.ALL),
    ZOOM_OUT("Zoom out", "Oddálit", Icons.Filled.Remove, MapControlMode.ALL),
    MAP_LOOK("2D / 3D", "2D / 3D", Icons.Filled.ViewInAr, MapControlMode.ALL),
    COMPASS("Compass", "Kompas", Icons.Filled.Explore, MapControlMode.ALL),
    STREET_VIEW("Street View", "Street View", Icons.Filled.Streetview, setOf(MapControlMode.BROWSE)),
    VEHICLE_PROFILE("Vehicle / Vignette", "Profil / Známka", Icons.Filled.Toll, setOf(MapControlMode.BROWSE, MapControlMode.NAV_DRIVE)),
    FUEL_SEARCH("Fuel prices", "Benzínky", Icons.Filled.LocalGasStation, setOf(MapControlMode.BROWSE, MapControlMode.NAV_DRIVE)),
    PARKING("Parking", "Parkování", Icons.Filled.LocalParking, setOf(MapControlMode.BROWSE)),
    DEPARTURES("Departures", "Odjezdy", Icons.Filled.DirectionsTransit, setOf(MapControlMode.BROWSE)),
    MEASURE("Measure", "Měření", Icons.Filled.Straighten, setOf(MapControlMode.BROWSE)),
    POLICE_RISK("Police risk", "Riziko policie", Icons.Filled.Shield, setOf(MapControlMode.BROWSE, MapControlMode.NAV_DRIVE, MapControlMode.NAV_BIKE)),
    SPEED_CAMS("Speed cams", "Radary", Icons.Filled.Speed, setOf(MapControlMode.BROWSE, MapControlMode.NAV_DRIVE)),
    SATELLITE("Satellite", "Satelit", Icons.Filled.SatelliteAlt, MapControlMode.ALL),
    NIGHT_MAP("Dark map", "Tmavá mapa", Icons.Filled.DarkMode, MapControlMode.ALL),
    VOICE("Voice", "Hlas", Icons.AutoMirrored.Filled.VolumeUp, MapControlMode.ALL_NAV),
    ADD_STOP("Add stop", "Zastávka", Icons.Filled.AddLocationAlt, MapControlMode.ALL_NAV),
    SHARE_ETA("Share ETA", "Sdílet ETA", Icons.Filled.ShareLocation, MapControlMode.ALL_NAV),
    ROUTE_OVERVIEW("Overview", "Přehled trasy", Icons.Filled.ZoomOutMap, MapControlMode.ALL_NAV),
    PAUSE_NAV("Pause", "Pauza", Icons.Filled.Pause, MapControlMode.ALL_NAV),
    SPEEDOMETER("Speedometer", "Rychloměr", Icons.Filled.Speed, MapControlMode.ALL_NAV);

    val label: String get() = kt(en, cs)

    companion object {
        fun forMode(mode: MapControlMode): List<MapControlId> = entries.filter { mode in it.supportedModes }
    }
}

data class PlacedMapControl(
    val id: MapControlId,
    val x: Float,
    val y: Float,
) {
    val isLeft: Boolean get() = x < 0.5f
}

data class ControlSnapResult(
    val x: Float,
    val y: Float,
    val guideX: Float? = null,
    val guideY: Float? = null,
    val spacedFromY: Float? = null,
)

data class MapControlsLayout(val items: List<PlacedMapControl>) {
    operator fun contains(id: MapControlId): Boolean = items.any { it.id == id }

    fun get(id: MapControlId): PlacedMapControl? = items.firstOrNull { it.id == id }

    fun withAdded(id: MapControlId, mode: MapControlMode, stepY: Float = EQUAL_STEP_Y): MapControlsLayout {
        if (id in this) return this
        val preferredX = if (id == MapControlId.SPEEDOMETER) 0f else 1f
        val step = stepY.coerceIn(0.08f, 0.16f)
        val candidates = (0..10).map { (0.04f + it * step).coerceAtMost(0.98f) }.distinct()
        val sameSide = items.filter { abs(it.x - preferredX) < 0.25f }
        val openY = candidates.firstOrNull { y -> sameSide.none { abs(it.y - y) < step * 0.85f } }
        val spot = if (openY != null) preferredX to openY else {
            val otherX = 1f - preferredX
            val otherSide = items.filter { abs(it.x - otherX) < 0.25f }
            val otherY = candidates.firstOrNull { y -> otherSide.none { abs(it.y - y) < step * 0.85f } } ?: 0.5f
            otherX to otherY
        }
        return copy(items = items + PlacedMapControl(id, spot.first, spot.second))
    }

    fun withRemoved(id: MapControlId): MapControlsLayout =
        copy(items = items.filterNot { it.id == id })

    /**
     * Computes magnetic snap coordinates using the real screen's [stepY] so editor spacing
     * matches the live map to the exact pixel.
     */
    fun snapPosition(
        id: MapControlId,
        rawX: Float,
        rawY: Float,
        stepY: Float = EQUAL_STEP_Y,
    ): ControlSnapResult {
        val cx = rawX.coerceIn(0f, 1f)
        val cy = rawY.coerceIn(0f, 1f)
        val others = items.filter { it.id != id }

        var sx = cx
        var gx: Float? = null
        when {
            cx <= 0.10f -> { sx = 0f; gx = 0f }
            cx >= 0.90f -> { sx = 1f; gx = 1f }
            abs(cx - 0.5f) <= 0.042f -> { sx = 0.5f; gx = 0.5f }
            else -> {
                val nearestX = others.minByOrNull { abs(it.x - cx) }
                if (nearestX != null && abs(nearestX.x - cx) <= 0.042f) {
                    sx = nearestX.x
                    gx = nearestX.x
                }
            }
        }

        var sy = cy
        var gy: Float? = null
        var spacedFromY: Float? = null

        val sameCol = others.filter { abs(it.x - sx) <= 0.14f }.sortedBy { it.y }

        // 1. Midpoint between two adjacent controls in the same column.
        var bestMidDist = 0.028f
        for (i in 0 until sameCol.size - 1) {
            val a = sameCol[i].y
            val b = sameCol[i + 1].y
            if (b - a >= stepY * 1.45f) {
                val mid = (a + b) / 2f
                val dist = abs(cy - mid)
                if (dist < bestMidDist) {
                    bestMidDist = dist
                    sy = mid.coerceIn(0f, 1f)
                    gy = sy
                    spacedFromY = a
                }
            }
        }

        // 2. Exact uniform spacing (10dp edge gap) above or below a neighbor in the same column.
        if (gy == null) {
            var bestStepDist = 0.028f
            for (neighbor in sameCol) {
                for (candidateY in listOf(neighbor.y - stepY, neighbor.y + stepY)) {
                    if (candidateY !in 0f..1f) continue
                    val dist = abs(cy - candidateY)
                    if (dist < bestStepDist) {
                        bestStepDist = dist
                        sy = candidateY
                        gy = candidateY
                        spacedFromY = neighbor.y
                    }
                }
            }
        }

        // 3. Align vertically (same Y) with a control on another column.
        if (gy == null) {
            val nearestY = others.filter { abs(it.x - sx) > 0.08f }.minByOrNull { abs(it.y - cy) }
            if (nearestY != null && abs(nearestY.y - cy) <= 0.026f) {
                sy = nearestY.y
                gy = nearestY.y
            }
        }

        // 4. Vertical center of the canvas.
        if (gy == null && abs(cy - 0.5f) <= 0.026f) {
            sy = 0.5f
            gy = 0.5f
        }

        return ControlSnapResult(sx, sy, gx, gy, spacedFromY)
    }

    fun withMoved(
        id: MapControlId,
        rawX: Float,
        rawY: Float,
        snapEdges: Boolean = true,
        stepY: Float = EQUAL_STEP_Y,
    ): MapControlsLayout {
        var (sx, sy) = if (snapEdges) {
            val snap = snapPosition(id, rawX, rawY, stepY)
            snap.x to snap.y
        } else {
            rawX.coerceIn(0f, 1f) to rawY.coerceIn(0f, 1f)
        }
        // Prevent two controls from ever landing on top of each other (e.g. + and - sticking together).
        val others = items.filter { it.id != id }
        val minY = (stepY * 0.78f).coerceAtLeast(0.065f)
        val minX = 0.14f
        fun overlaps(cx: Float, cy: Float) = others.any { abs(it.x - cx) < minX && abs(it.y - cy) < minY }
        if (overlaps(sx, sy)) {
            val step = stepY.coerceIn(0.08f, 0.16f)
            val candidates = listOf(
                sx to (sy + step).coerceIn(0f, 1f),
                sx to (sy - step).coerceIn(0f, 1f),
                (sx + minX).coerceIn(0f, 1f) to sy,
                (sx - minX).coerceIn(0f, 1f) to sy,
                sx to (sy + step * 2).coerceIn(0f, 1f),
                sx to (sy - step * 2).coerceIn(0f, 1f),
            )
            candidates.firstOrNull { (cx, cy) -> !overlaps(cx, cy) }?.let { (cx, cy) ->
                sx = cx
                sy = cy
            }
        }
        return copy(items = items.map { if (it.id == id) it.copy(x = sx, y = sy) else it })
    }

    /**
     * Auto-aligns every control to Left (0), Center (0.5), or Right (1) and distributes controls
     * in each column centered vertically with exact equal spacing ([stepY]).
     */
    fun withAlignedColumns(stepY: Float = EQUAL_STEP_Y): MapControlsLayout {
        if (items.isEmpty()) return this
        val left = items.filter { it.x < 0.34f }.sortedBy { it.y }
        val center = items.filter { it.x in 0.34f..0.66f }.sortedBy { it.y }
        val right = items.filter { it.x > 0.66f }.sortedBy { it.y }
        fun layoutColumn(col: List<PlacedMapControl>, targetX: Float): List<PlacedMapControl> {
            if (col.isEmpty()) return emptyList()
            if (col.size == 1) return listOf(col[0].copy(x = targetX, y = 0.5f))
            val step = minOf(stepY, 0.94f / (col.size - 1))
            val span = step * (col.size - 1)
            val startY = ((1f - span) / 2f).coerceIn(0.02f, 0.98f)
            return col.mapIndexed { index, item ->
                item.copy(x = targetX, y = (startY + index * step).coerceIn(0f, 1f))
            }
        }
        return copy(items = layoutColumn(left, 0f) + layoutColumn(center, 0.5f) + layoutColumn(right, 1f))
    }

    fun encode(): String = Json.write(items.map {
        mapOf("id" to it.id.name, "x" to it.x.toDouble(), "y" to it.y.toDouble())
    })

    companion object {
        /** Calibrated for a real full-screen ~540dp travel height: ~58dp center-to-center = 10dp edge gap. */
        const val EQUAL_STEP_Y = 0.112f

        fun defaultBrowse(): MapControlsLayout = MapControlsLayout(
            listOf(
                PlacedMapControl(MapControlId.LAYERS, 1f, 0.04f),
                PlacedMapControl(MapControlId.DEPARTURES, 1f, 0.152f),
                PlacedMapControl(MapControlId.PARKING, 1f, 0.264f),
                PlacedMapControl(MapControlId.MAP_LOOK, 1f, 0.376f),
                PlacedMapControl(MapControlId.COMPASS, 1f, 0.488f),
                PlacedMapControl(MapControlId.POLICE_RISK, 1f, 0.600f),
                PlacedMapControl(MapControlId.MY_LOCATION, 1f, 0.96f),
            )
        )

        fun defaultNavigation(mode: MapControlMode = MapControlMode.NAV_DRIVE, swapped: Boolean = false): MapControlsLayout {
            val x = if (swapped) 0f else 1f
            val speedX = if (swapped) 1f else 0f
            return when (mode) {
                MapControlMode.NAV_BIKE -> MapControlsLayout(
                    listOf(
                        PlacedMapControl(MapControlId.ZOOM_IN, x, 0.30f),
                        PlacedMapControl(MapControlId.ZOOM_OUT, x, 0.412f),
                        PlacedMapControl(MapControlId.MAP_LOOK, x, 0.524f),
                        PlacedMapControl(MapControlId.COMPASS, x, 0.636f),
                        PlacedMapControl(MapControlId.SHARE_ETA, x, 0.748f),
                        PlacedMapControl(MapControlId.VOICE, x, 0.96f),
                        PlacedMapControl(MapControlId.SPEEDOMETER, speedX, 0.96f),
                    )
                )
                MapControlMode.NAV_WALK -> MapControlsLayout(
                    listOf(
                        PlacedMapControl(MapControlId.ZOOM_IN, x, 0.34f),
                        PlacedMapControl(MapControlId.ZOOM_OUT, x, 0.452f),
                        PlacedMapControl(MapControlId.COMPASS, x, 0.564f),
                        PlacedMapControl(MapControlId.SHARE_ETA, x, 0.676f),
                        PlacedMapControl(MapControlId.MY_LOCATION, x, 0.788f),
                        PlacedMapControl(MapControlId.VOICE, x, 0.96f),
                        PlacedMapControl(MapControlId.SPEEDOMETER, speedX, 0.96f),
                    )
                )
                else -> MapControlsLayout(
                    listOf(
                        PlacedMapControl(MapControlId.POLICE_RISK, x, 0.18f),
                        PlacedMapControl(MapControlId.ZOOM_IN, x, 0.292f),
                        PlacedMapControl(MapControlId.ZOOM_OUT, x, 0.404f),
                        PlacedMapControl(MapControlId.ADD_STOP, x, 0.516f),
                        PlacedMapControl(MapControlId.MAP_LOOK, x, 0.628f),
                        PlacedMapControl(MapControlId.COMPASS, x, 0.740f),
                        PlacedMapControl(MapControlId.VOICE, x, 0.96f),
                        PlacedMapControl(MapControlId.SPEEDOMETER, speedX, 0.96f),
                    )
                )
            }
        }

        fun decode(raw: String?, mode: MapControlMode): MapControlsLayout? {
            if (raw.isNullOrBlank()) return null
            val list = runCatching { Json.parse(raw).asMaps() }.getOrNull() ?: return null
            val seen = HashSet<MapControlId>()
            val items = list.mapNotNull { entry ->
                val map = entry.asMap() ?: return@mapNotNull null
                val name = map["id"] as? String ?: return@mapNotNull null
                val id = MapControlId.entries.firstOrNull { it.name == name && mode in it.supportedModes }
                    ?: return@mapNotNull null
                if (!seen.add(id)) return@mapNotNull null
                val x = (map["x"] as? Number)?.toFloat()?.coerceIn(0f, 1f) ?: return@mapNotNull null
                val y = (map["y"] as? Number)?.toFloat()?.coerceIn(0f, 1f) ?: return@mapNotNull null
                PlacedMapControl(id, x, y)
            }
            return MapControlsLayout(items)
        }
    }
}
