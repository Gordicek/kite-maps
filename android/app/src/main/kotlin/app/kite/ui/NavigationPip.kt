package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.R
import app.kite.core.Geo
import app.kite.core.ManeuverType
import app.kite.core.Maneuver
import app.kite.core.LatLng
import app.kite.core.Lane
import app.kite.core.TravelMode

@Composable
internal fun NavigationPictureInPicture(model: AppModel, showMapbox: Boolean) {
    val nav = model.mapNavigator
    val transit = model.transitGuidance
    val maneuver = nav?.nextManeuver
    val progress = nav?.progress
    val distance = progress?.takeUnless { nav?.paused == true }?.distanceToNext?.let(Fmt::distance)
    val leftTraffic = maneuver?.let { Geo.drivesOnLeft(it.location) } ?: false
    val instruction = when {
        nav?.paused == true -> kt("Navigation paused", "Navigace pozastavena")
        nav?.arrived == true || transit?.phase == TransitGuidance.Phase.COMPLETE -> stringResource(R.string.nav_arrived)
        maneuver != null -> maneuver.signDestination?.takeIf(String::isNotBlank)
            ?: maneuver.road?.takeIf(String::isNotBlank)
            ?: Banner.headline(maneuver)
        transit != null -> transit.nextStop?.name ?: transit.leg?.toName ?: transit.destination.name
        else -> "Kite"
    }
    val eta = progress?.takeUnless { nav?.paused == true }?.remainingSeconds?.let(Fmt::arrival)
    val unit = if (Fmt.metric) "km/h" else "mph"
    val conversion = if (Fmt.metric) 3.6 else 2.23694
    val speed = nav?.takeIf { !it.gpsLost && progress != null }?.let { "${kotlin.math.round(it.speedMps * conversion).toInt()} $unit" }
    val limit = nav?.speedLimitKmh?.let { kotlin.math.round(it * if (Fmt.metric) 1.0 else 0.621371).toInt().toString() }
    val lanes = maneuver?.takeIf { (progress?.distanceToNext ?: Double.MAX_VALUE) < 1_500.0 }
        ?.let { LaneGuide.lanes(it, leftTraffic)?.first }.orEmpty()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 125.dp
        val markerSize = if (compact) 32.dp else 42.dp
        if (nav != null && model.glide.carOnScreen) {
            val marker = if (nav.route.mode == TravelMode.DRIVE) AppSettings.driveMarker else DriveMarker.ARROW
            val dark = LocalDark.current
            val accentArgb = interfaceAccent.toArgb()
            val puck = remember(marker, dark, accentArgb) { MapIcons.drivePuck(marker, dark, false, accentArgb).asImageBitmap() }
            val density = LocalDensity.current
            val height = maxHeight.value
            Box(
                Modifier.align(Alignment.TopCenter).offset {
                    IntOffset(0, with(density) { (model.glide.markerY(height, compact = true).dp - markerSize / 2).roundToPx() })
                }.size(markerSize).graphicsLayer { scaleY = model.glide.carSquash },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    puck,
                    null,
                    Modifier.fillMaxSize().graphicsLayer { rotationZ = model.glide.carTurn },
                )
            }
        }

        PipGuidance(maneuver, distance, instruction, lanes, eta, speed, limit, progress?.remainingMeters?.let(Fmt::distance),
            leftTraffic, transit != null, showMapbox)
    }
}

@Composable
private fun PipGuidance(
    maneuver: Maneuver?, distance: String?, instruction: String, lanes: List<Lane>, eta: String?, speed: String?,
    limit: String?, remaining: String?, leftTraffic: Boolean = false, transit: Boolean = false, attribution: Boolean = false,
) {
    val minimal = AppSettings.pipMinimal
    val style = if (minimal) GuidanceCardStyle.COMPACT else AppSettings.pipCardStyle ?: AppSettings.guidanceCardStyle
    val arrowStyle = AppSettings.pipArrowStyle ?: AppSettings.turnArrowStyle
    val slim = style == GuidanceCardStyle.COMPACT
    val vela = style == GuidanceCardStyle.VELA
    val bold = style == GuidanceCardStyle.BOLD
    val horizon = style == GuidanceCardStyle.HORIZON
    val horizonRoad = style == GuidanceCardStyle.HORIZON_ROAD
    val glass = style == GuidanceCardStyle.GLASS
    val dark = LocalDark.current
    val horizonGreen = if (dark) Color(0xFF23663E) else Color(0xFF2D7B4A)

    val cardShape = RoundedCornerShape(if (slim) 12.dp else if (horizon) 18.dp else if (horizonRoad) 16.dp else if (vela) 14.dp else 16.dp)
    val drivePanel = when {
        horizonRoad -> horizonGreen
        glass -> interfaceSheet.copy(alpha = 0.80f)
        bold -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> interfaceSheet
    }
    val drivePanelInset = if (horizonRoad) Color(0xFF132026) else if (glass) interfaceChip.copy(alpha = 0.84f) else interfaceChip
    val drivePanelAccent = if (horizonRoad) Color.White else interfaceAccentText
    val driveInk = if (horizonRoad) Color.White else primaryText

    val arrowUsesAccent = !horizonRoad && (arrowStyle == TurnArrowStyle.M3_PILL ||
        (arrowStyle == TurnArrowStyle.STANDARD && bold) ||
        (arrowStyle == TurnArrowStyle.VELA_LARGE && vela))
    val iconBackground = when {
        horizonRoad && arrowStyle == TurnArrowStyle.M3_PILL -> Color.Black.copy(alpha = 0.22f)
        horizonRoad -> Color.Transparent
        arrowStyle == TurnArrowStyle.MINIMAL || (arrowStyle == TurnArrowStyle.STANDARD && slim) -> Color.Transparent
        arrowUsesAccent -> interfaceAccent
        arrowStyle == TurnArrowStyle.VELA_HUGE || vela -> drivePanelInset
        glass -> interfaceAccent.copy(alpha = 0.16f)
        horizon -> interfaceAccent.copy(alpha = 0.18f)
        else -> drivePanelInset
    }
    val iconInk = when {
        horizonRoad -> Color.White
        iconBackground == Color.Transparent -> if (vela || arrowStyle == TurnArrowStyle.MINIMAL) drivePanelAccent else guidanceInk(drivePanel)
        arrowUsesAccent -> guidanceInk(interfaceAccent)
        glass || horizon -> interfaceAccentText
        else -> guidanceInk(iconBackground)
    }
    val cardBorder = when {
        horizonRoad -> BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
        bold || vela -> BorderStroke(1.2.dp, drivePanelAccent.copy(alpha = if (vela) 0.44f else 0.58f))
        horizon -> BorderStroke(1.dp, drivePanelAccent.copy(alpha = 0.30f))
        glass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
        else -> BorderStroke(1.dp, secondaryText.copy(alpha = 0.20f))
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 125.dp
        val portrait = maxHeight > maxWidth
        val largeText = AppSettings.pipLargeText && !compact
        val cardAtBottom = AppSettings.pipCardAtBottom && !minimal
        val arrowBoxSize = when (arrowStyle) {
            TurnArrowStyle.VELA_HUGE -> if (compact) 42.dp else 50.dp
            TurnArrowStyle.VELA_LARGE -> if (compact) 38.dp else 46.dp
            TurnArrowStyle.M3_PILL -> if (compact) 36.dp else 44.dp
            TurnArrowStyle.MINIMAL -> if (compact) 34.dp else 40.dp
            TurnArrowStyle.STANDARD -> if (compact) 36.dp else 44.dp
        }
        val arrowShape = RoundedCornerShape(
            when (arrowStyle) {
                TurnArrowStyle.M3_PILL -> 16.dp
                TurnArrowStyle.VELA_HUGE, TurnArrowStyle.VELA_LARGE -> 13.dp
                else -> if (bold || horizon || vela) 12.dp else 10.dp
            },
        )
        val activeLanes = lanes.takeIf { !minimal && AppSettings.pipShowLanes && maxHeight >= 110.dp && maxWidth >= 120.dp }.orEmpty()

        Column(
            Modifier
                .align(if (cardAtBottom) Alignment.BottomCenter else Alignment.TopCenter)
                .fillMaxWidth()
                .padding(4.dp)
                .clip(cardShape)
                .background(drivePanel)
                .border(cardBorder, cardShape)
                .padding(horizontal = if (slim) 7.dp else 8.dp, vertical = if (compact || slim) 5.dp else 7.dp),
            verticalArrangement = Arrangement.spacedBy(if (portrait && activeLanes.isNotEmpty()) 5.dp else 0.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(arrowBoxSize).background(iconBackground, arrowShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (maneuver?.type == ManeuverType.ROUNDABOUT) {
                        RoundaboutDiagram(
                            maneuver.roundabout,
                            maneuver.exit,
                            leftTraffic,
                            Modifier.size(arrowBoxSize - 6.dp),
                            inkColor = iconInk,
                            routeColor = if (iconBackground == interfaceAccent) iconInk else drivePanelAccent,
                        )
                    } else {
                        val icon = maneuver?.type?.let(::maneuverIcon)
                            ?: if (transit != null) Icons.Filled.DirectionsTransit else Icons.Filled.Navigation
                        Icon(icon, null, tint = iconInk, modifier = Modifier.size(arrowBoxSize * 0.72f))
                    }
                }
                BoxWithConstraints(Modifier.weight(1f)) {
                    val fontSize = distance?.let { label ->
                        val room = (maxWidth.value / (label.length.coerceAtLeast(1) * 0.64f)).coerceAtLeast(10f)
                        minOf(if (compact || slim) 19f else if (largeText) 27f else 23f, room).sp
                    } ?: 16.sp
                    val instructionLines = if (maxWidth >= 64.dp) 2 else 1
                    Column {
                        if (distance != null) {
                            Text(distance, color = if (vela || bold) drivePanelAccent else driveInk,
                                fontSize = fontSize, lineHeight = (fontSize.value + 2).sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
                        }
                        if ((!minimal && AppSettings.pipTurnText) || distance == null) {
                            Text(instruction, color = driveInk, fontSize = if (compact || slim) 12.sp else if (largeText) 16.sp else 14.sp,
                                lineHeight = if (compact || slim) 14.sp else if (largeText) 18.sp else 16.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = instructionLines, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (activeLanes.isNotEmpty() && maneuver != null) {
                if (horizonRoad || AppSettings.laneArrowStyle == LaneArrowStyle.PERSPECTIVE) {
                    PerspectiveLanePanel(
                        activeLanes,
                        maneuver.type,
                        null,
                        compact = true,
                        edgeToEdge = false,
                        highwayGreenHighlight = horizonRoad,
                        showAdvice = false,
                    )
                } else {
                    LaneStrip(
                        activeLanes,
                        maneuver.type,
                        null,
                        tileSize = 26.dp,
                        background = drivePanel,
                    )
                }
            }
        }

        val metrics = if (minimal) emptyList() else listOfNotNull(
            eta?.takeIf { AppSettings.pipShowEta },
            speed?.takeIf { AppSettings.pipShowSpeed },
            limit?.takeIf { AppSettings.pipShowSpeedLimit }?.let { kt("Limit $it", "Limit $it") },
            remaining?.takeIf { AppSettings.pipShowRemaining },
        )
        if (attribution) {
            Box(Modifier.align(if (cardAtBottom) Alignment.TopStart else Alignment.BottomStart)
                .padding(start = 4.dp, top = if (cardAtBottom && metrics.isNotEmpty()) 25.dp else 4.dp,
                    bottom = if (!cardAtBottom && metrics.isNotEmpty()) 25.dp else 4.dp)) {
                MapboxAttribution(compact = true)
            }
        }
        if (metrics.isNotEmpty()) {
            Surface(
                modifier = Modifier.align(if (cardAtBottom) Alignment.TopEnd else Alignment.BottomEnd)
                    .padding(4.dp).widthIn(max = (maxWidth - 8.dp).coerceAtLeast(1.dp)),
                color = drivePanel, shape = cardShape, border = cardBorder,
            ) {
                val label = metrics.joinToString("  ·  ")
                val fontSize = minOf(if (compact) 11f else 13f,
                    ((maxWidth.value - 20f) / (label.length * 0.52f)).coerceAtLeast(9f))
                Text(label, color = driveInk, fontWeight = FontWeight.SemiBold, fontSize = fontSize.sp,
                    lineHeight = (fontSize + 2).sp, overflow = TextOverflow.Ellipsis, maxLines = 2,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
    }
}

@Composable
internal fun PipStudio(close: () -> Unit) {
    val settings = AppSettings
    TripSheet(kt("Picture-in-picture studio", "Studio obrazu v obraze"), kt("Done", "Hotovo"), close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val wide = settings.widePip
            val preview = remember {
                Maneuver(ManeuverType.TURN_RIGHT, "", LatLng(49.938, 17.902), 240.0, 1000.0,
                    lanes = listOf(Lane(listOf("straight"), false), Lane(listOf("right"), true)))
            }
            val theme = LocalDark.current
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(if (wide) 248.dp else 158.dp).aspectRatio(if (wide) 1.6f else .625f)
                    .clip(RoundedCornerShape(18.dp)).background(interfaceSurface)) {
                    RenderedMapPreview(mapPalette(theme), theme, Modifier.fillMaxSize())
                    PipGuidance(preview, "240 m", kt("Turn right", "Odboč doprava"), preview.lanes, "16:42",
                        if (Fmt.metric) "73 km/h" else "45 mph", if (Fmt.metric) "90" else "55",
                        if (Fmt.metric) "18 km" else "11 mi")
                }
            }
            SettingsGroup(kt("Layout", "Rozložení")) {
                ToggleRow(kt("Wide window", "Široké okno"), Icons.Filled.CropLandscape, 0x2563EB, wide) { settings.widePip = it }
                RowDivider()
                ToggleRow(kt("Minimal mode", "Minimální režim"), Icons.Filled.Minimize, 0x2563EB, settings.pipMinimal) { settings.pipMinimal = it }
                if (!settings.pipMinimal) {
                    RowDivider()
                    ToggleRow(kt("Instruction card at the bottom", "Pokyn dole"), Icons.Filled.VerticalAlignBottom, 0x2563EB,
                        settings.pipCardAtBottom) { settings.pipCardAtBottom = it }
                    RowDivider()
                    ToggleRow(kt("Larger text", "Větší text"), Icons.Filled.TextFields, 0x2563EB,
                        settings.pipLargeText) { settings.pipLargeText = it }
                }
            }
            if (!settings.pipMinimal) {
                SettingsGroup(kt("Visible information", "Zobrazené údaje")) {
                    ToggleRow(kt("Turn instructions", "Text pokynu"), Icons.Filled.TurnRight, 0x2563EB, settings.pipTurnText) { settings.pipTurnText = it }
                    RowDivider()
                    ToggleRow(kt("Lane guidance", "Doporučené jízdní pruhy"), Icons.Filled.AltRoute, 0x2563EB, settings.pipShowLanes) { settings.pipShowLanes = it }
                    RowDivider()
                    ToggleRow(kt("Arrival time", "Čas příjezdu"), Icons.Filled.Schedule, 0x2563EB, settings.pipShowEta) { settings.pipShowEta = it }
                    RowDivider()
                    ToggleRow(kt("Current speed", "Aktuální rychlost"), Icons.Filled.Speed, 0x2563EB, settings.pipShowSpeed) { settings.pipShowSpeed = it }
                    RowDivider()
                    ToggleRow(kt("Speed limit", "Rychlostní limit"), Icons.Filled.Speed, 0x2563EB, settings.pipShowSpeedLimit) { settings.pipShowSpeedLimit = it }
                    RowDivider()
                    ToggleRow(kt("Remaining distance", "Zbývající vzdálenost"), Icons.Filled.Straighten, 0x2563EB,
                        settings.pipShowRemaining) { settings.pipShowRemaining = it }
                }
                SettingsGroup(kt("Card and arrow", "Karta a šipka")) {
                    PipStyleChoices(kt("Card style", "Styl karty"), settings.pipCardStyle,
                        GuidanceCardStyle.entries, GuidanceCardStyle::displayName) { settings.pipCardStyle = it }
                    RowDivider()
                    PipStyleChoices(kt("Arrow style", "Styl šipky"), settings.pipArrowStyle,
                        TurnArrowStyle.entries, TurnArrowStyle::displayName) { settings.pipArrowStyle = it }
                }
            }
        }
    }
}

@Composable
private fun <T> PipStyleChoices(title: String, selected: T?, values: List<T>, label: (T) -> String, set: (T?) -> Unit) {
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth()) {
            Text(title, Modifier.weight(1f))
            Text(selected?.let(label) ?: kt("From navigation", "Z navigace"))
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(kt("From navigation", "Z navigace")) }, { set(null); open = false })
            for (value in values) DropdownMenuItem({ Text(label(value)) }, { set(value); open = false })
        }
    }
}
