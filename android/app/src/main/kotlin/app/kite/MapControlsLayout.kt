package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.ui.graphics.vector.ImageVector
import app.kite.core.Json
import app.kite.core.asMap
import app.kite.core.asMaps
import kotlin.math.abs

enum class MapControlMode(val en: String, val cs: String) {
    BROWSE("Classic map", "Klasická mapa"),
    NAVIGATION("Navigation", "Navigace");

    val title: String get() = kt(en, cs)
}

enum class MapControlId(
    val en: String,
    val cs: String,
    val icon: ImageVector,
    val supportedModes: Set<MapControlMode>,
) {
    LAYERS("Layers", "Vrstvy", Icons.Outlined.Layers, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    MY_LOCATION("My location", "Moje poloha", Icons.Filled.MyLocation, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    ZOOM_IN("Zoom in", "Přiblížit", Icons.Filled.Add, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    ZOOM_OUT("Zoom out", "Oddálit", Icons.Filled.Remove, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    MAP_LOOK("2D / 3D", "2D / 3D", Icons.Filled.ViewInAr, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    COMPASS("Compass", "Kompas", Icons.Filled.Explore, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    PARKING("Parking", "Parkování", Icons.Filled.LocalParking, setOf(MapControlMode.BROWSE)),
    DEPARTURES("Departures", "Odjezdy", Icons.Filled.DirectionsTransit, setOf(MapControlMode.BROWSE)),
    POLICE_RISK("Police risk", "Riziko policie", Icons.Filled.Shield, setOf(MapControlMode.BROWSE, MapControlMode.NAVIGATION)),
    VOICE("Voice", "Hlas", Icons.AutoMirrored.Filled.VolumeUp, setOf(MapControlMode.NAVIGATION)),
    ADD_STOP("Add stop", "Zastávka", Icons.Filled.AddLocationAlt, setOf(MapControlMode.NAVIGATION));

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

    fun withAdded(id: MapControlId, mode: MapControlMode): MapControlsLayout {
        if (id in this) return this
        val preferredX = if (mode == MapControlMode.BROWSE) 1f else 0f
        val candidates = listOf(0.06f, 0.195f, 0.33f, 0.465f, 0.60f, 0.735f, 0.87f, 0.98f)
        val sameSide = items.filter { abs(it.x - preferredX) < 0.25f }
        val openY = candidates.firstOrNull { y -> sameSide.none { abs(it.y - y) < 0.11f } }
        val spot = if (openY != null) preferredX to openY else {
            val otherX = 1f - preferredX
            val otherSide = items.filter { abs(it.x - otherX) < 0.25f }
            val otherY = candidates.firstOrNull { y -> otherSide.none { abs(it.y - y) < 0.11f } } ?: 0.5f
            otherX to otherY
        }
        return copy(items = items + PlacedMapControl(id, spot.first, spot.second))
    }

    fun withRemoved(id: MapControlId): MapControlsLayout =
        copy(items = items.filterNot { it.id == id })

    /**
     * Computes magnetic snap coordinates:
     * - X snaps to left rail (0), center (0.5), right rail (1), or any other control's X.
     * - Y snaps to exact midpoint between two controls in the same column, exact equal step (EQUAL_STEP_Y)
     *   from a neighbor in the same column, horizontal alignment with another control, or vertical center (0.5).
     */
    fun snapPosition(id: MapControlId, rawX: Float, rawY: Float): ControlSnapResult {
        val cx = rawX.coerceIn(0f, 1f)
        val cy = rawY.coerceIn(0f, 1f)
        val others = items.filter { it.id != id }

        var sx = cx
        var gx: Float? = null
        when {
            cx <= 0.11f -> { sx = 0f; gx = 0f }
            cx >= 0.89f -> { sx = 1f; gx = 1f }
            abs(cx - 0.5f) <= 0.045f -> { sx = 0.5f; gx = 0.5f }
            else -> {
                val nearestX = others.minByOrNull { abs(it.x - cx) }
                if (nearestX != null && abs(nearestX.x - cx) <= 0.045f) {
                    sx = nearestX.x
                    gx = nearestX.x
                }
            }
        }

        var sy = cy
        var gy: Float? = null
        var spacedFromY: Float? = null

        val sameCol = others.filter { abs(it.x - sx) <= 0.14f }.sortedBy { it.y }

        // 1. Midpoint between two adjacent controls in the same column ("doprostřed mezi sebou").
        var bestMidDist = 0.032f
        for (i in 0 until sameCol.size - 1) {
            val a = sameCol[i].y
            val b = sameCol[i + 1].y
            if (b - a >= EQUAL_STEP_Y * 1.45f) {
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

        // 2. Equal uniform spacing above or below a neighbor in the same column.
        if (gy == null) {
            var bestStepDist = 0.034f
            for (neighbor in sameCol) {
                for (candidateY in listOf(neighbor.y - EQUAL_STEP_Y, neighbor.y + EQUAL_STEP_Y)) {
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
            if (nearestY != null && abs(nearestY.y - cy) <= 0.030f) {
                sy = nearestY.y
                gy = nearestY.y
            }
        }

        // 4. Vertical center of the canvas.
        if (gy == null && abs(cy - 0.5f) <= 0.030f) {
            sy = 0.5f
            gy = 0.5f
        }

        return ControlSnapResult(sx, sy, gx, gy, spacedFromY)
    }

    fun withMoved(id: MapControlId, rawX: Float, rawY: Float, snapEdges: Boolean = true): MapControlsLayout {
        val (sx, sy) = if (snapEdges) {
            val snap = snapPosition(id, rawX, rawY)
            snap.x to snap.y
        } else {
            rawX.coerceIn(0f, 1f) to rawY.coerceIn(0f, 1f)
        }
        return copy(items = items.map { if (it.id == id) it.copy(x = sx, y = sy) else it })
    }

    /**
     * Auto-aligns every control to Left (0), Center (0.5), or Right (1) and distributes controls
     * in each column centered vertically with exact equal spacing between them.
     */
    fun withAlignedColumns(): MapControlsLayout {
        if (items.isEmpty()) return this
        val left = items.filter { it.x < 0.34f }.sortedBy { it.y }
        val center = items.filter { it.x in 0.34f..0.66f }.sortedBy { it.y }
        val right = items.filter { it.x > 0.66f }.sortedBy { it.y }
        fun layoutColumn(col: List<PlacedMapControl>, targetX: Float): List<PlacedMapControl> {
            if (col.isEmpty()) return emptyList()
            if (col.size == 1) return listOf(col[0].copy(x = targetX, y = 0.5f))
            val step = minOf(EQUAL_STEP_Y, 0.92f / (col.size - 1))
            val span = step * (col.size - 1)
            val startY = ((1f - span) / 2f).coerceIn(0.04f, 0.96f)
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
        const val EQUAL_STEP_Y = 0.135f
        fun defaultBrowse(): MapControlsLayout = MapControlsLayout(
            listOf(
                PlacedMapControl(MapControlId.LAYERS, 1f, 0.04f),
                PlacedMapControl(MapControlId.DEPARTURES, 1f, 0.17f),
                PlacedMapControl(MapControlId.PARKING, 1f, 0.30f),
                PlacedMapControl(MapControlId.MAP_LOOK, 1f, 0.43f),
                PlacedMapControl(MapControlId.COMPASS, 1f, 0.56f),
                PlacedMapControl(MapControlId.POLICE_RISK, 1f, 0.69f),
                PlacedMapControl(MapControlId.MY_LOCATION, 1f, 0.96f),
            )
        )

        fun defaultNavigation(swapped: Boolean = false): MapControlsLayout {
            val x = if (swapped) 1f else 0f
            return MapControlsLayout(
                listOf(
                    PlacedMapControl(MapControlId.POLICE_RISK, x, 0.20f),
                    PlacedMapControl(MapControlId.ZOOM_IN, x, 0.34f),
                    PlacedMapControl(MapControlId.ZOOM_OUT, x, 0.46f),
                    PlacedMapControl(MapControlId.ADD_STOP, x, 0.59f),
                    PlacedMapControl(MapControlId.MAP_LOOK, x, 0.72f),
                    PlacedMapControl(MapControlId.COMPASS, x, 0.84f),
                    PlacedMapControl(MapControlId.VOICE, x, 0.98f),
                )
            )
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
