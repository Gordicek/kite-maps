package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    val lanes = maneuver?.takeIf { progress != null && !progress.offRoute && progress.distanceToNext < 750.0 }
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
    val ink = style == GuidanceCardStyle.INK
    val air = style == GuidanceCardStyle.AIR
    val glass = style == GuidanceCardStyle.GLASS
    val dark = LocalDark.current
    val horizonGreen = if (dark) Color(0xFF23663E) else Color(0xFF2D7B4A)

    val cardShape = RoundedCornerShape(if (ink) 10.dp else if (air) 28.dp else if (slim) 12.dp else if (horizon) 18.dp else if (horizonRoad) 16.dp else if (vela) 14.dp else 16.dp)
    val drivePanel = when {
        ink -> interfaceAccent
        air -> interfaceSurface
        horizonRoad -> horizonGreen
        glass -> interfaceSheet.copy(alpha = 0.80f)
        bold -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> interfaceSheet
    }
    val drivePanelInset = if (horizonRoad) Color(0xFF132026) else if (glass) interfaceChip.copy(alpha = 0.84f) else interfaceChip
    val drivePanelAccent = if (ink) interfaceOnAccent else if (horizonRoad) Color.White else interfaceAccentText
    val driveInk = if (ink) interfaceOnAccent else if (horizonRoad) Color.White else primaryText

    val arrowUsesAccent = !horizonRoad && (arrowStyle == TurnArrowStyle.M3_PILL ||
        (arrowStyle == TurnArrowStyle.STANDARD && bold) ||
        (arrowStyle == TurnArrowStyle.VELA_LARGE && vela))
    val iconBackground = when {
        ink -> interfaceOnAccent
        air -> interfaceTonal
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
        ink -> interfaceAccent
        air -> guidanceInk(interfaceTonal)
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
                            ?: if (transit) Icons.Filled.DirectionsTransit else Icons.Filled.Navigation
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

        val showEta = !minimal && eta != null && AppSettings.pipShowEta
        val showSpeed = !minimal && speed != null && AppSettings.pipShowSpeed
        val showLimit = !minimal && limit != null && AppSettings.pipShowSpeedLimit
        val showRemaining = !minimal && remaining != null && AppSettings.pipShowRemaining
        val hasAnyMetric = showEta || showSpeed || showLimit || showRemaining
        if (attribution) {
            Box(Modifier.align(if (cardAtBottom) Alignment.TopStart else Alignment.BottomStart)
                .padding(start = 5.dp, top = if (cardAtBottom && hasAnyMetric) 30.dp else 4.dp,
                    bottom = if (!cardAtBottom && hasAnyMetric) 30.dp else 4.dp)) {
                MapboxAttribution(compact = true)
            }
        }
        if (hasAnyMetric) {
            val align = if (cardAtBottom) Alignment.TopEnd else Alignment.BottomEnd
            when (AppSettings.pipMetricsStyle) {
                PipMetricsStyle.COMPACT_TEXT -> {
                    val metrics = listOfNotNull(
                        eta.takeIf { showEta },
                        speed.takeIf { showSpeed },
                        limit?.takeIf { showLimit }?.let { "($it)" },
                        remaining.takeIf { showRemaining },
                    )
                    Surface(
                        modifier = Modifier.align(align)
                            .padding(5.dp).widthIn(max = (maxWidth - 10.dp).coerceAtLeast(1.dp)),
                        color = drivePanel.copy(alpha = 0.94f), shape = CircleShape, border = cardBorder,
                    ) {
                        val label = metrics.joinToString(" · ")
                        val fontSize = minOf(if (compact) 10.5f else 12f,
                            ((maxWidth.value - 22f) / (label.length * 0.56f)).coerceAtLeast(9.5f))
                        Text(label, color = driveInk, fontWeight = FontWeight.Bold, fontSize = fontSize.sp,
                            lineHeight = (fontSize + 2).sp, overflow = TextOverflow.Ellipsis, maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp))
                    }
                }
                PipMetricsStyle.SIGN_AND_SPEED -> {
                    Row(
                        modifier = Modifier.align(align).padding(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showLimit && limit != null) {
                            Box(
                                modifier = Modifier
                                    .size(if (compact) 22.dp else 26.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .border(2.2.dp, Color(0xFFD92D20), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(limit, color = Color(0xFF111111), fontWeight = FontWeight.Black, fontSize = if (compact) 9.sp else 10.5.sp, maxLines = 1)
                            }
                        }
                        if (showSpeed && speed != null) {
                            Surface(color = drivePanel.copy(alpha = 0.95f), shape = RoundedCornerShape(8.dp), border = cardBorder) {
                                Text(speed, color = driveInk, fontWeight = FontWeight.ExtraBold, fontSize = if (compact) 10.sp else 11.5.sp,
                                    maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                            }
                        }
                        val tail = listOfNotNull(eta.takeIf { showEta }, remaining.takeIf { showRemaining }).joinToString(" · ")
                        if (tail.isNotEmpty()) {
                            Surface(color = drivePanel.copy(alpha = 0.92f), shape = RoundedCornerShape(8.dp), border = cardBorder) {
                                Text(tail, color = driveInk, fontWeight = FontWeight.Bold, fontSize = if (compact) 9.5.sp else 11.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                            }
                        }
                    }
                }
                PipMetricsStyle.HUD_PILLS -> {
                    Row(
                        modifier = Modifier.align(align).padding(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showSpeed && speed != null) {
                            Surface(color = interfaceAccent, shape = CircleShape) {
                                Text(speed, color = interfaceOnAccent, fontWeight = FontWeight.ExtraBold, fontSize = if (compact) 9.5.sp else 11.sp,
                                    maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                            }
                        }
                        if (showLimit && limit != null) {
                            Surface(color = Color(0xFFD92D20), shape = CircleShape) {
                                Text(limit, color = Color.White, fontWeight = FontWeight.Black, fontSize = if (compact) 9.5.sp else 11.sp,
                                    maxLines = 1, modifier = Modifier.padding(horizontal = 5.5.dp, vertical = 3.dp))
                            }
                        }
                        if (showEta && eta != null) {
                            Surface(color = drivePanel.copy(alpha = 0.94f), shape = CircleShape, border = cardBorder) {
                                Text(eta, color = driveInk, fontWeight = FontWeight.Bold, fontSize = if (compact) 9.5.sp else 11.sp,
                                    maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                            }
                        }
                        if (showRemaining && remaining != null) {
                            Surface(color = drivePanel.copy(alpha = 0.90f), shape = CircleShape, border = cardBorder) {
                                Text(remaining, color = driveInk, fontWeight = FontWeight.SemiBold, fontSize = if (compact) 9.5.sp else 11.sp,
                                    maxLines = 1, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PipStudio(close: () -> Unit) {
    val settings = AppSettings
    val wide = settings.widePip
    val preview = remember {
        Maneuver(ManeuverType.TURN_RIGHT, "", LatLng(49.938, 17.902), 240.0, 1000.0,
            lanes = listOf(Lane(listOf("straight"), false), Lane(listOf("right"), true)))
    }
    val dark = LocalDark.current
    val routeColor = interfaceAccent

    TripSheet(kt("Picture-in-picture studio", "Studio obrazu v obraze"), kt("Done", "Hotovo"), close) {
        Column(Modifier.fillMaxSize()) {
            // Pinned live PiP preview stage — stays visible while scrolling settings below!
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(interfaceGround)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .width(if (wide) 224.dp else 136.dp)
                        .aspectRatio(if (wide) 1.62f else 0.72f)
                        .shadow(10.dp, RoundedCornerShape(18.dp))
                        .clip(RoundedCornerShape(18.dp))
                        .background(interfaceSurface)
                        .border(1.5.dp, interfaceAccent.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                ) {
                    RenderedMapPreview(mapPalette(dark), dark, Modifier.fillMaxSize(), fillContainer = true)
                    // Authentic mini route line & vehicle chevron so preview reflects real driving PiP
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width * 0.52f
                        val startY = size.height * 0.86f
                        val turnY = size.height * 0.56f
                        val path = Path().apply {
                            moveTo(cx, startY)
                            lineTo(cx, turnY + 12.dp.toPx())
                            quadraticTo(cx, turnY, cx + 14.dp.toPx(), turnY)
                            lineTo(size.width * 0.92f, turnY)
                        }
                        drawPath(path, Color.Black.copy(alpha = 0.35f), style = Stroke(8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        drawPath(path, routeColor, style = Stroke(5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        val puckY = size.height * (if (settings.pipCardAtBottom) 0.44f else 0.78f)
                        drawCircle(Color.White, 8.dp.toPx(), Offset(cx, puckY))
                        drawCircle(routeColor, 5.5.dp.toPx(), Offset(cx, puckY))
                    }
                    PipGuidance(
                        preview,
                        "240 m",
                        kt("Turn right", "Odbočte vpravo"),
                        preview.lanes,
                        "16:42",
                        if (Fmt.metric) "73 km/h" else "45 mph",
                        if (Fmt.metric) "90" else "55",
                        if (Fmt.metric) "18 km" else "11 mi",
                    )
                }

                // Window aspect ratio segmented pill
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(interfaceChip)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        true to kt("Wide (16:10)", "Široké (16:10)"),
                        false to kt("Portrait", "Na výšku"),
                    ).forEach { (isWide, label) ->
                        val active = wide == isWide
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (active) interfaceAccent else Color.Transparent)
                                .clickable { settings.widePip = isWide }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                label,
                                color = if (active) interfaceOnAccent else secondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = secondaryText.copy(alpha = 0.14f))

            // Scrollable Material 3 customization controls
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // One-tap presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        kt("QUICK PRESETS", "RYCHLÉ PŘEDVOLBY"),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = secondaryText,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PipPresetChip(kt("Minimal", "Minimální"), Icons.Filled.Minimize, settings.pipMinimal) {
                            settings.pipMinimal = true
                        }
                        PipPresetChip(
                            kt("Compact", "Kompaktní"),
                            Icons.Filled.CropFree,
                            !settings.pipMinimal && !settings.pipShowLanes && settings.pipShowEta && !settings.pipShowRemaining,
                        ) {
                            settings.pipMinimal = false
                            settings.pipTurnText = true
                            settings.pipShowLanes = false
                            settings.pipShowEta = true
                            settings.pipShowSpeed = true
                            settings.pipShowSpeedLimit = false
                            settings.pipShowRemaining = false
                            settings.pipLargeText = false
                        }
                        PipPresetChip(
                            kt("Classic", "Klasický"),
                            Icons.Filled.Navigation,
                            !settings.pipMinimal && settings.pipShowLanes && settings.pipShowEta && settings.pipShowSpeed && !settings.pipShowRemaining,
                        ) {
                            settings.pipMinimal = false
                            settings.pipTurnText = true
                            settings.pipShowLanes = true
                            settings.pipShowEta = true
                            settings.pipShowSpeed = true
                            settings.pipShowSpeedLimit = true
                            settings.pipShowRemaining = false
                            settings.pipLargeText = false
                        }
                        PipPresetChip(
                            kt("Full HUD", "Kompletní"),
                            Icons.Filled.Dashboard,
                            !settings.pipMinimal && settings.pipShowLanes && settings.pipShowEta && settings.pipShowSpeed && settings.pipShowSpeedLimit && settings.pipShowRemaining,
                        ) {
                            settings.pipMinimal = false
                            settings.pipTurnText = true
                            settings.pipShowLanes = true
                            settings.pipShowEta = true
                            settings.pipShowSpeed = true
                            settings.pipShowSpeedLimit = true
                            settings.pipShowRemaining = true
                        }
                    }
                }

                SettingsGroup(kt("Layout", "Rozložení")) {
                    ToggleRow(kt("Minimal mode", "Minimální režim"), Icons.Filled.Minimize, 0x6366F1, settings.pipMinimal) { settings.pipMinimal = it }
                    if (!settings.pipMinimal) {
                        RowDivider()
                        ToggleRow(kt("Instruction card at bottom", "Pokyn dole"), Icons.Filled.VerticalAlignBottom, 0x0EA5E9,
                            settings.pipCardAtBottom) { settings.pipCardAtBottom = it }
                        RowDivider()
                        ToggleRow(kt("Larger distance text", "Větší text vzdálenosti"), Icons.Filled.TextFields, 0x8B5CF6,
                            settings.pipLargeText) { settings.pipLargeText = it }
                    }
                }

                if (!settings.pipMinimal) {
                    SettingsGroup(kt("Visible information", "Zobrazené údaje")) {
                        ToggleRow(kt("Turn instructions", "Text pokynu"), Icons.Filled.TurnRight, 0x0F766E, settings.pipTurnText) { settings.pipTurnText = it }
                        RowDivider()
                        ToggleRow(kt("Lane guidance", "Jízdní pruhy"), Icons.Filled.AltRoute, 0x0284C7, settings.pipShowLanes) { settings.pipShowLanes = it }
                        RowDivider()
                        ToggleRow(kt("Arrival time (ETA)", "Čas příjezdu"), Icons.Filled.Schedule, 0x16A34A, settings.pipShowEta) { settings.pipShowEta = it }
                        RowDivider()
                        ToggleRow(kt("Current speed", "Aktuální rychlost"), Icons.Filled.Speed, 0x2563EB, settings.pipShowSpeed) { settings.pipShowSpeed = it }
                        RowDivider()
                        ToggleRow(kt("Speed limit", "Rychlostní limit"), Icons.Filled.DoNotDisturbOn, 0xDC2626, settings.pipShowSpeedLimit) { settings.pipShowSpeedLimit = it }
                        RowDivider()
                        ToggleRow(kt("Remaining distance", "Zbývající vzdálenost"), Icons.Filled.Straighten, 0xD97706,
                            settings.pipShowRemaining) { settings.pipShowRemaining = it }
                    }

                    SettingsGroup(kt("Card, numbers & arrow style", "Styl karty, čísel a šipky")) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(kt("Bottom numbers style", "Styl spodních údajů"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(
                                    PipMetricsStyle.SIGN_AND_SPEED to kt("Sign & speed", "Značka + tachometr"),
                                    PipMetricsStyle.HUD_PILLS to kt("HUD pills", "HUD pilulky"),
                                    PipMetricsStyle.COMPACT_TEXT to kt("Compact text", "Textový proužek"),
                                ).forEach { (style, label) ->
                                    val active = settings.pipMetricsStyle == style
                                    Surface(
                                        onClick = { settings.pipMetricsStyle = style },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (active) interfaceAccent else interfaceGround,
                                        border = BorderStroke(1.dp, if (active) interfaceAccent else secondaryText.copy(alpha = 0.24f)),
                                    ) {
                                        Text(
                                            label,
                                            color = if (active) interfaceOnAccent else primaryText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }
                        RowDivider()
                        PipHorizontalStylePicker(
                            title = kt("Card style", "Styl karty"),
                            selected = settings.pipCardStyle,
                            values = GuidanceCardStyle.entries,
                            label = GuidanceCardStyle::displayName,
                            onSelect = { settings.pipCardStyle = it },
                        )
                        RowDivider()
                        PipHorizontalStylePicker(
                            title = kt("Arrow style", "Styl šipky"),
                            selected = settings.pipArrowStyle,
                            values = TurnArrowStyle.entries,
                            label = TurnArrowStyle::displayName,
                            onSelect = { settings.pipArrowStyle = it },
                        )
                    }
                }
                Spacer(Modifier.height(64.dp))
            }
        }
    }
}

@Composable
private fun PipPresetChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) interfaceAccent else interfaceSheet)
            .border(1.dp, if (active) interfaceAccent else secondaryText.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = if (active) interfaceOnAccent else interfaceAccentText, modifier = Modifier.size(16.dp))
        Text(
            label,
            color = if (active) interfaceOnAccent else primaryText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun <T> PipHorizontalStylePicker(
    title: String,
    selected: T?,
    values: List<T>,
    label: (T) -> String,
    onSelect: (T?) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val inheritActive = selected == null
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (inheritActive) interfaceAccent else interfaceChip)
                    .clickable { onSelect(null) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    kt("From navigation", "Z navigace"),
                    color = if (inheritActive) interfaceOnAccent else primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            values.forEach { value ->
                val active = selected == value
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (active) interfaceAccent else interfaceChip)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        label(value),
                        color = if (active) interfaceOnAccent else primaryText,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}
