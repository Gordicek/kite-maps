package app.kite

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Bespoke Lucide / SF-Symbols-inspired geometric icon sets for the floating map controls.
 *
 * Every glyph is a crisp 24x24 stroke drawing: [MapControlIconPack.MODERN] uses a clean
 * rounded 1.9f stroke, while [MapControlIconPack.DUOTONE] layers a subtle translucent fill
 * inside the primary body under a crisp 1.8f rounded stroke. [MapControlIconPack.CLASSIC]
 * keeps the original Material icons. All vectors are tinted by [Icon]'s tint at render time,
 * so the glyphs are drawn in plain black and recolored by the app theme.
 */
object MapControlIcons {
    // region Public cached lookups ---------------------------------------------------------------

    fun iconFor(id: MapControlId, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> id.icon
            MapControlIconPack.MODERN -> modernById.getValue(id)
            MapControlIconPack.DUOTONE -> duotoneById.getValue(id)
        }

    fun voiceIcon(mode: VoiceMode, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> when (mode) {
                VoiceMode.ALL -> Icons.AutoMirrored.Rounded.VolumeUp
                VoiceMode.ALERTS -> Icons.Rounded.NotificationsActive
                VoiceMode.OFF -> Icons.AutoMirrored.Rounded.VolumeOff
            }
            MapControlIconPack.MODERN -> modernVoice.getValue(mode)
            MapControlIconPack.DUOTONE -> duotoneVoice.getValue(mode)
        }

    fun nightMapIcon(isDarkNow: Boolean, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> if (isDarkNow) Icons.Filled.LightMode else Icons.Filled.DarkMode
            MapControlIconPack.MODERN -> if (isDarkNow) modernSun else modernMoon
            MapControlIconPack.DUOTONE -> if (isDarkNow) duotoneSun else duotoneMoon
        }

    fun pauseIcon(paused: Boolean, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause
            MapControlIconPack.MODERN -> if (paused) modernPlay else modernPause
            MapControlIconPack.DUOTONE -> if (paused) duotonePlay else duotonePause
        }

    fun voiceAiIcon(open: Boolean, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> if (open) Icons.Filled.GraphicEq else Icons.Filled.AutoAwesome
            MapControlIconPack.MODERN -> if (open) modernAiActive else modernAiIdle
            MapControlIconPack.DUOTONE -> if (open) duotoneAiActive else duotoneAiIdle
        }

    /** The 2D/3D map-look button glyph: tilted shows the isometric cube, untilted the flat folded map. */
    fun mapLookIcon(tilted: Boolean, pack: MapControlIconPack = AppSettings.mapControlIconPack): ImageVector =
        when (pack) {
            MapControlIconPack.CLASSIC -> if (tilted) Icons.Filled.ViewInAr else Icons.Filled.Map
            MapControlIconPack.MODERN -> if (tilted) modernById.getValue(MapControlId.MAP_LOOK) else modernMapLook2D
            MapControlIconPack.DUOTONE -> if (tilted) duotoneById.getValue(MapControlId.MAP_LOOK) else duotoneMapLook2D
        }

    // endregion

    // region Lazy caches -------------------------------------------------------------------------

    private val modernById: Map<MapControlId, ImageVector> by lazy {
        buildMap {
            for (id in MapControlId.entries) put(id, glyphFor(id, duotone = false))
        }
    }
    private val duotoneById: Map<MapControlId, ImageVector> by lazy {
        buildMap {
            for (id in MapControlId.entries) put(id, glyphFor(id, duotone = true))
        }
    }
    private val modernVoice: Map<VoiceMode, ImageVector> by lazy {
        mapOf(
            VoiceMode.ALL to voiceAllGlyph(duotone = false),
            VoiceMode.ALERTS to voiceAlertsGlyph(duotone = false),
            VoiceMode.OFF to voiceOffGlyph(duotone = false),
        )
    }
    private val duotoneVoice: Map<VoiceMode, ImageVector> by lazy {
        mapOf(
            VoiceMode.ALL to voiceAllGlyph(duotone = true),
            VoiceMode.ALERTS to voiceAlertsGlyph(duotone = true),
            VoiceMode.OFF to voiceOffGlyph(duotone = true),
        )
    }
    private val modernSun by lazy { sunGlyph(duotone = false) }
    private val modernMoon by lazy { moonGlyph(duotone = false) }
    private val duotoneSun by lazy { sunGlyph(duotone = true) }
    private val duotoneMoon by lazy { moonGlyph(duotone = true) }
    private val modernPlay by lazy { playGlyph(duotone = false) }
    private val modernPause by lazy { pauseGlyph(duotone = false) }
    private val duotonePlay by lazy { playGlyph(duotone = true) }
    private val duotonePause by lazy { pauseGlyph(duotone = true) }
    private val modernAiIdle by lazy { aiIdleGlyph(duotone = false) }
    private val modernAiActive by lazy { aiActiveGlyph(duotone = false) }
    private val duotoneAiIdle by lazy { aiIdleGlyph(duotone = true) }
    private val duotoneAiActive by lazy { aiActiveGlyph(duotone = true) }
    private val modernMapLook2D by lazy { mapLook2DGlyph(duotone = false) }
    private val duotoneMapLook2D by lazy { mapLook2DGlyph(duotone = true) }

    // endregion

    private fun glyphFor(id: MapControlId, duotone: Boolean): ImageVector = when (id) {
        MapControlId.LAYERS -> layersGlyph(duotone)
        MapControlId.MY_LOCATION -> myLocationGlyph(duotone)
        MapControlId.ZOOM_IN -> zoomInGlyph(duotone)
        MapControlId.ZOOM_OUT -> zoomOutGlyph(duotone)
        MapControlId.MAP_LOOK -> mapLookGlyph(duotone)
        MapControlId.COMPASS -> compassGlyph(duotone)
        MapControlId.STREET_VIEW -> streetViewGlyph(duotone)
        MapControlId.VEHICLE_PROFILE -> vehicleProfileGlyph(duotone)
        MapControlId.FUEL_SEARCH -> fuelSearchGlyph(duotone)
        MapControlId.PARKING -> parkingGlyph(duotone)
        MapControlId.TRANSIT, MapControlId.DEPARTURES -> departuresGlyph(duotone)
        MapControlId.MEASURE -> measureGlyph(duotone)
        MapControlId.POLICE_RISK -> policeRiskGlyph(duotone)
        MapControlId.SPEED_CAMS -> speedCamsGlyph(duotone)
        MapControlId.SATELLITE -> satelliteGlyph(duotone)
        MapControlId.NIGHT_MAP -> moonGlyph(duotone)
        MapControlId.VOICE -> voiceAllGlyph(duotone)
        MapControlId.ASK_AI_VOICE -> aiIdleGlyph(duotone)
        MapControlId.ADD_STOP -> addStopGlyph(duotone)
        MapControlId.SHARE_ETA -> shareEtaGlyph(duotone)
        MapControlId.ROUTE_OVERVIEW -> routeOverviewGlyph(duotone)
        MapControlId.PAUSE_NAV -> pauseGlyph(duotone)
        MapControlId.SPEEDOMETER -> speedometerGlyph(duotone)
    }

    // region Vector scaffolding ------------------------------------------------------------------

    /** Builds a 24x24 vector; [duotone] adds a translucent layered fill under a 1.8f stroke. */
    private fun buildIcon(name: String, duotone: Boolean, draw: ImageVector.Builder.(Boolean) -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply { draw(duotone) }.build()

    /** Primary body: rounded stroke, plus a subtle 0.22f fill in the Duotone pack. */
    private fun ImageVector.Builder.body(duotone: Boolean, block: PathBuilder.() -> Unit) = path(
        fill = if (duotone) SolidColor(Color.Black) else null,
        fillAlpha = 0.22f,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = if (duotone) 1.8f else 1.9f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )

    /** Supporting stroke-only detail (ticks, arcs, inner lines). */
    private fun ImageVector.Builder.detail(duotone: Boolean, block: PathBuilder.() -> Unit) = path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = if (duotone) 1.8f else 1.9f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )

    /** Small solid dot (map pin hub, gauge hub, wheels). */
    private fun ImageVector.Builder.solidDot(cx: Float, cy: Float, r: Float) = path(
        fill = SolidColor(Color.Black),
        fillAlpha = 1f,
    ) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        close()
    }

    // endregion

    // region Glyphs ------------------------------------------------------------------------------

    /** LAYERS: 3 stacked diamond planes. */
    private fun layersGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Layers", duotone) { d ->
        body(d) {
            moveTo(12f, 2.2f); lineTo(21.5f, 7f); lineTo(12f, 11.8f); lineTo(2.5f, 7f); close()
            moveTo(2.5f, 12f); lineTo(12f, 16.8f); lineTo(21.5f, 12f)
            moveTo(2.5f, 17f); lineTo(12f, 21.8f); lineTo(21.5f, 17f)
        }
    }

    /** MY_LOCATION: precision ring + 4 outer crosshair ticks + center dot. */
    private fun myLocationGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.MyLocation", duotone) { d ->
        body(d) { circle(12f, 12f, 5.6f) }
        detail(d) {
            moveTo(2.2f, 12f); lineTo(4.6f, 12f)
            moveTo(19.4f, 12f); lineTo(21.8f, 12f)
            moveTo(12f, 2.2f); lineTo(12f, 4.6f)
            moveTo(12f, 19.4f); lineTo(12f, 21.8f)
        }
        solidDot(12f, 12f, 1.4f)
    }

    /** ZOOM_IN: crisp rounded plus. */
    private fun zoomInGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.ZoomIn", duotone) { d ->
        body(d) {
            moveTo(12f, 5f); lineTo(12f, 19f)
            moveTo(5f, 12f); lineTo(19f, 12f)
        }
    }

    /** ZOOM_OUT: crisp rounded minus. */
    private fun zoomOutGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.ZoomOut", duotone) { d ->
        body(d) { moveTo(5f, 12f); lineTo(19f, 12f) }
    }

    /** MAP_LOOK: clean isometric 3D cube wireframe. */
    private fun mapLookGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.MapLook", duotone) { d ->
        body(d) {
            moveTo(12f, 2.3f); lineTo(21f, 7.2f); lineTo(21f, 16.8f); lineTo(12f, 21.7f); lineTo(3f, 16.8f); lineTo(3f, 7.2f); close()
            moveTo(3f, 7.2f); lineTo(12f, 12f); lineTo(21f, 7.2f)
            moveTo(12f, 12f); lineTo(12f, 21.7f)
        }
    }

    /** MAP_LOOK 2D (untilted): flat folded map with three panels and crisp fold lines. */
    private fun mapLook2DGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.MapLook2D", duotone) { d ->
        body(d) {
            moveTo(3.2f, 5.7f)
            lineTo(9.1f, 3.7f)
            lineTo(14.9f, 5.7f)
            lineTo(20.8f, 3.7f)
            lineTo(20.8f, 20.3f)
            lineTo(14.9f, 18.3f)
            lineTo(9.1f, 20.3f)
            lineTo(3.2f, 18.3f)
            close()
        }
        detail(d) {
            moveTo(9.1f, 3.7f); lineTo(9.1f, 20.3f)
            moveTo(14.9f, 5.7f); lineTo(14.9f, 18.3f)
        }
    }

    /** COMPASS: diamond needle inside a sleek ring. */
    private fun compassGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Compass", duotone) { d ->
        body(d) {
            circle(12f, 12f, 9.2f)
            moveTo(15.9f, 8.1f); lineTo(13.8f, 13.8f); lineTo(8.1f, 15.9f); lineTo(10.2f, 10.2f); close()
        }
    }

    /** STREET_VIEW: minimalist 360° orbit arc + pin head. */
    private fun streetViewGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.StreetView", duotone) { d ->
        body(d) {
            circle(12f, 7.1f, 2.3f)
            moveTo(9.9f, 8.8f); lineTo(12f, 13.2f); lineTo(14.1f, 8.8f)
        }
        detail(d) {
            moveTo(4f, 15.4f)
            arcTo(8f, 2.9f, 0f, false, true, 20f, 15.4f)
        }
    }

    /** VEHICLE_PROFILE: sleek front car silhouette. */
    private fun vehicleProfileGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Vehicle", duotone) { d ->
        body(d) {
            moveTo(5.2f, 17.5f)
            lineTo(5.2f, 12.3f)
            lineTo(6.9f, 11.5f)
            lineTo(8.2f, 6.9f)
            quadTo(8.5f, 6.1f, 9.3f, 6.1f)
            lineTo(14.7f, 6.1f)
            quadTo(15.5f, 6.1f, 15.8f, 6.9f)
            lineTo(17.1f, 11.5f)
            lineTo(18.8f, 12.3f)
            lineTo(18.8f, 17.5f)
            close()
        }
        detail(d) {
            moveTo(7.5f, 14.2f); lineTo(9.1f, 14.2f)
            moveTo(14.9f, 14.2f); lineTo(16.5f, 14.2f)
        }
    }

    /** FUEL_SEARCH: minimalist fuel pump with curved nozzle. */
    private fun fuelSearchGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Fuel", duotone) { d ->
        body(d) {
            moveTo(5.6f, 19.4f)
            lineTo(5.6f, 6.2f)
            quadTo(5.6f, 4.6f, 7.2f, 4.6f)
            lineTo(12.8f, 4.6f)
            quadTo(14.4f, 4.6f, 14.4f, 6.2f)
            lineTo(14.4f, 19.4f)
            moveTo(8.1f, 7.4f); lineTo(11.9f, 7.4f); lineTo(11.9f, 10.9f); lineTo(8.1f, 10.9f); close()
        }
        detail(d) {
            moveTo(4f, 19.4f); lineTo(16f, 19.4f)
            moveTo(14.4f, 8.6f)
            lineTo(16.4f, 8.6f)
            quadTo(18.5f, 8.6f, 18.5f, 10.9f)
            lineTo(18.5f, 14.8f)
        }
    }

    /** PARKING: clean rounded square frame with geometric P. */
    private fun parkingGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Parking", duotone) { d ->
        body(d) {
            moveTo(7.2f, 4.5f)
            lineTo(16.8f, 4.5f)
            quadTo(19.5f, 4.5f, 19.5f, 7.2f)
            lineTo(19.5f, 16.8f)
            quadTo(19.5f, 19.5f, 16.8f, 19.5f)
            lineTo(7.2f, 19.5f)
            quadTo(4.5f, 19.5f, 4.5f, 16.8f)
            lineTo(4.5f, 7.2f)
            quadTo(4.5f, 4.5f, 7.2f, 4.5f)
            close()
        }
        detail(d) {
            moveTo(9.3f, 16.9f)
            lineTo(9.3f, 7.6f)
            lineTo(12.5f, 7.6f)
            quadTo(14.9f, 7.6f, 14.9f, 10.1f)
            quadTo(14.9f, 12.6f, 12.5f, 12.6f)
            lineTo(9.3f, 12.6f)
        }
    }

    /** DEPARTURES: sleek minimal train front outline. */
    private fun departuresGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Departures", duotone) { d ->
        body(d) {
            moveTo(5.2f, 15.8f)
            lineTo(5.2f, 7.2f)
            quadTo(5.2f, 4.4f, 8f, 4.4f)
            lineTo(16f, 4.4f)
            quadTo(18.8f, 4.4f, 18.8f, 7.2f)
            lineTo(18.8f, 15.8f)
            close()
            moveTo(8.2f, 7f); lineTo(15.8f, 7f); lineTo(15.8f, 10.4f); lineTo(8.2f, 10.4f); close()
        }
        detail(d) {
            moveTo(6.6f, 20.2f); lineTo(8.6f, 16.6f)
            moveTo(17.4f, 20.2f); lineTo(15.4f, 16.6f)
        }
        solidDot(8.6f, 13.2f, 1.05f)
        solidDot(15.4f, 13.2f, 1.05f)
    }

    /** MEASURE: clean diagonal ruler with tick notches. */
    private fun measureGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Measure", duotone) { d ->
        body(d) {
            moveTo(3.2f, 16.6f)
            lineTo(16.6f, 3.2f)
            lineTo(20.8f, 7.4f)
            lineTo(7.4f, 20.8f)
            close()
        }
        detail(d) {
            moveTo(6.55f, 13.25f); lineTo(7.61f, 14.31f)
            moveTo(9.9f, 9.9f); lineTo(10.96f, 10.96f)
            moveTo(13.25f, 6.55f); lineTo(14.31f, 7.61f)
        }
    }

    /** POLICE_RISK: sleek pointed shield outline. */
    private fun policeRiskGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.PoliceRisk", duotone) { d ->
        body(d) {
            moveTo(12f, 2.9f)
            lineTo(18.8f, 5.6f)
            lineTo(18.8f, 11.4f)
            quadTo(18.8f, 16.5f, 12f, 21.1f)
            quadTo(5.2f, 16.5f, 5.2f, 11.4f)
            lineTo(5.2f, 5.6f)
            close()
        }
    }

    /** SPEED_CAMS: minimal camera body + lens ring + radar arc. */
    private fun speedCamsGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.SpeedCams", duotone) { d ->
        body(d) {
            moveTo(6.1f, 7.1f)
            lineTo(17.9f, 7.1f)
            quadTo(20.5f, 7.1f, 20.5f, 9.7f)
            lineTo(20.5f, 15.9f)
            quadTo(20.5f, 18.5f, 17.9f, 18.5f)
            lineTo(6.1f, 18.5f)
            quadTo(3.5f, 18.5f, 3.5f, 15.9f)
            lineTo(3.5f, 9.7f)
            quadTo(3.5f, 7.1f, 6.1f, 7.1f)
            close()
            moveTo(8.7f, 7.1f); lineTo(9.9f, 4.7f); lineTo(14.1f, 4.7f); lineTo(15.3f, 7.1f)
        }
        detail(d) {
            moveTo(16.9f, 4.5f)
            arcTo(3f, 3f, 0f, false, true, 20.1f, 2.5f)
        }
        body(d) { circle(12f, 12.7f, 3.1f) }
    }

    /** SATELLITE: crisp orbiting satellite with tilted solar panels. */
    private fun satelliteGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Satellite", duotone) { d ->
        body(d) {
            moveTo(8f, 12f); lineTo(12f, 16f); lineTo(16f, 12f); lineTo(12f, 8f); close()
            moveTo(13f, 7f); lineTo(9f, 3f); lineTo(5f, 7f); lineTo(9f, 11f); close()
            moveTo(17f, 11f); lineTo(21f, 15f); lineTo(17f, 19f); lineTo(13f, 15f); close()
        }
        detail(d) {
            moveTo(16f, 8f); lineTo(19f, 5f)
            moveTo(9f, 21f)
            arcTo(6f, 6f, 0f, false, true, 3f, 15f)
        }
    }

    /** NIGHT_MAP: sleek crescent moon. */
    private fun moonGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.NightMap", duotone) { d ->
        body(d) {
            moveTo(12f, 3.2f)
            arcTo(6f, 6f, 0f, false, false, 21f, 12f)
            arcTo(9f, 9f, 0f, true, true, 12f, 3.2f)
            close()
        }
    }

    /** NIGHT_MAP active dark mode: sun with 8 crisp rays. */
    private fun sunGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.NightMapOn", duotone) { d ->
        body(d) { circle(12f, 12f, 4f) }
        detail(d) {
            moveTo(12f, 2.6f); lineTo(12f, 4.9f)
            moveTo(12f, 19.1f); lineTo(12f, 21.4f)
            moveTo(2.6f, 12f); lineTo(4.9f, 12f)
            moveTo(19.1f, 12f); lineTo(21.4f, 12f)
            moveTo(5.2f, 5.2f); lineTo(6.9f, 6.9f)
            moveTo(17.1f, 6.9f); lineTo(18.8f, 5.2f)
            moveTo(17.1f, 17.1f); lineTo(18.8f, 18.8f)
            moveTo(5.2f, 18.8f); lineTo(6.9f, 17.1f)
        }
    }

    /** VOICE (ALL): sleek speaker + 2 sound arcs. */
    private fun voiceAllGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.VoiceAll", duotone) { d ->
        body(d) {
            moveTo(11f, 4.6f)
            lineTo(6.7f, 8.4f)
            lineTo(4f, 8.4f)
            quadTo(3.2f, 8.4f, 3.2f, 9.2f)
            lineTo(3.2f, 14.8f)
            quadTo(3.2f, 15.6f, 4f, 15.6f)
            lineTo(6.7f, 15.6f)
            lineTo(11f, 19.4f)
            close()
        }
        detail(d) {
            moveTo(14.4f, 9.4f)
            arcTo(3.2f, 3.2f, 0f, false, true, 14.4f, 14.6f)
            moveTo(17.3f, 6.8f)
            arcTo(6.2f, 6.2f, 0f, false, true, 17.3f, 17.2f)
        }
    }

    /** VOICE (ALERTS): sleek bell + wave. */
    private fun voiceAlertsGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.VoiceAlerts", duotone) { d ->
        body(d) {
            moveTo(4.9f, 8.4f)
            arcTo(5.6f, 5.6f, 0f, false, true, 16.1f, 8.4f)
            quadTo(16.1f, 12.3f, 17.8f, 16.9f)
            lineTo(3.2f, 16.9f)
            quadTo(4.9f, 12.3f, 4.9f, 8.4f)
            close()
        }
        detail(d) {
            moveTo(9.1f, 20.2f)
            arcTo(1.5f, 1.5f, 0f, false, true, 11.9f, 20.2f)
            moveTo(19.4f, 9.6f)
            arcTo(2.9f, 2.9f, 0f, false, true, 19.4f, 14.4f)
        }
    }

    /** VOICE (OFF): speaker + diagonal slash. */
    private fun voiceOffGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.VoiceOff", duotone) { d ->
        body(d) {
            moveTo(11f, 4.6f)
            lineTo(6.7f, 8.4f)
            lineTo(4f, 8.4f)
            quadTo(3.2f, 8.4f, 3.2f, 9.2f)
            lineTo(3.2f, 14.8f)
            quadTo(3.2f, 15.6f, 4f, 15.6f)
            lineTo(6.7f, 15.6f)
            lineTo(11f, 19.4f)
            close()
        }
        detail(d) {
            moveTo(15.6f, 9.7f); lineTo(20.4f, 14.5f)
            moveTo(20.4f, 9.7f); lineTo(15.6f, 14.5f)
        }
    }

    /** ASK_AI_VOICE idle: crisp 4-point dual sparkle star. */
    private fun aiIdleGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.VoiceAi", duotone) { d ->
        body(d) {
            moveTo(10.4f, 6.4f)
            lineTo(12.4f, 11f)
            lineTo(17.2f, 13f)
            lineTo(12.4f, 15f)
            lineTo(10.4f, 19.6f)
            lineTo(8.4f, 15f)
            lineTo(3.6f, 13f)
            lineTo(8.4f, 11f)
            close()
            moveTo(18.7f, 3.9f)
            lineTo(19.6f, 5.4f)
            lineTo(21.1f, 6.3f)
            lineTo(19.6f, 7.2f)
            lineTo(18.7f, 8.7f)
            lineTo(17.8f, 7.2f)
            lineTo(16.3f, 6.3f)
            lineTo(17.8f, 5.4f)
            close()
        }
    }

    /** ASK_AI_VOICE active: 5 vertical rounded equalizer bars. */
    private fun aiActiveGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.VoiceAiActive", duotone) { d ->
        body(d) {
            moveTo(3.9f, 10f); lineTo(3.9f, 14f)
            moveTo(7.45f, 7.2f); lineTo(7.45f, 16.8f)
            moveTo(11f, 4.6f); lineTo(11f, 19.4f)
            moveTo(14.55f, 7.6f); lineTo(14.55f, 16.4f)
            moveTo(18.1f, 10.2f); lineTo(18.1f, 13.8f)
        }
    }

    /** ADD_STOP: sleek teardrop pin + crisp plus. */
    private fun addStopGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.AddStop", duotone) { d ->
        body(d) {
            moveTo(12f, 20.4f)
            lineTo(9.06f, 11.9f)
            arcTo(4.3f, 4.3f, 0f, true, true, 14.94f, 11.9f)
            close()
        }
        detail(d) {
            moveTo(12f, 6.7f); lineTo(12f, 10.9f)
            moveTo(9.9f, 8.8f); lineTo(14.1f, 8.8f)
        }
    }

    /** SHARE_ETA: modern share paper-plane. */
    private fun shareEtaGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.ShareEta", duotone) { d ->
        body(d) {
            moveTo(20.7f, 3.3f)
            lineTo(3.3f, 10.2f)
            lineTo(10.1f, 12.9f)
            close()
            moveTo(20.7f, 3.3f)
            lineTo(12.9f, 20.7f)
            lineTo(10.1f, 12.9f)
        }
    }

    /** ROUTE_OVERVIEW: 4 crisp corner expand brackets. */
    private fun routeOverviewGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.RouteOverview", duotone) { d ->
        body(d) {
            moveTo(3.4f, 8.4f)
            lineTo(3.4f, 4.9f)
            quadTo(3.4f, 3.4f, 4.9f, 3.4f)
            lineTo(8.4f, 3.4f)
            moveTo(15.6f, 3.4f)
            lineTo(19.1f, 3.4f)
            quadTo(20.6f, 3.4f, 20.6f, 4.9f)
            lineTo(20.6f, 8.4f)
            moveTo(20.6f, 15.6f)
            lineTo(20.6f, 19.1f)
            quadTo(20.6f, 20.6f, 19.1f, 20.6f)
            lineTo(15.6f, 20.6f)
            moveTo(8.4f, 20.6f)
            lineTo(4.9f, 20.6f)
            quadTo(3.4f, 20.6f, 3.4f, 19.1f)
            lineTo(3.4f, 15.6f)
        }
    }

    /** PAUSE_NAV (running): two clean rounded vertical bars. */
    private fun pauseGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.PauseNav", duotone) { d ->
        body(d) {
            moveTo(8.7f, 5.2f); lineTo(8.7f, 18.8f)
            moveTo(15.3f, 5.2f); lineTo(15.3f, 18.8f)
        }
    }

    /** PAUSE_NAV (paused): sleek rounded play triangle. */
    private fun playGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.PauseNavPaused", duotone) { d ->
        body(d) {
            moveTo(7.4f, 4.9f)
            lineTo(19.2f, 12f)
            lineTo(7.4f, 19.1f)
            close()
        }
    }

    /** SPEEDOMETER: sleek gauge arc + needle. */
    private fun speedometerGlyph(duotone: Boolean): ImageVector = buildIcon("KiteIcon.Speedometer", duotone) { d ->
        detail(d) {
            moveTo(5.07f, 16.6f)
            arcTo(8f, 8f, 0f, true, true, 18.93f, 16.6f)
            moveTo(12f, 12.6f); lineTo(16.2f, 8.4f)
        }
        solidDot(12f, 12.6f, 1.3f)
    }

    // endregion
}
