package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

    val minimal = AppSettings.pipMinimal
    val style = if (minimal) GuidanceCardStyle.COMPACT else AppSettings.guidanceCardStyle
    val arrowStyle = AppSettings.turnArrowStyle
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
        val activeLanes = if (!minimal && AppSettings.pipShowLanes && maxHeight >= 110.dp && maxWidth >= 120.dp && maneuver != null &&
            (nav?.progress?.distanceToNext ?: Double.MAX_VALUE) < 1_500.0
        ) {
            LaneGuide.lanes(maneuver, leftTraffic)
        } else null

        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(4.dp)
                .clip(cardShape)
                .background(drivePanel)
                .border(cardBorder, cardShape)
                .padding(horizontal = if (slim) 7.dp else 8.dp, vertical = if (compact || slim) 5.dp else 7.dp),
            verticalArrangement = Arrangement.spacedBy(if (portrait && activeLanes != null) 5.dp else 0.dp),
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
                        minOf(if (compact || slim) 19f else 23f, room).sp
                    } ?: 16.sp
                    val instructionLines = if (maxWidth >= 64.dp) 2 else 1
                    Column {
                        if (distance != null) {
                            Text(distance, color = if (vela || bold) drivePanelAccent else driveInk,
                                fontSize = fontSize, lineHeight = (fontSize.value + 2).sp,
                                fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
                        }
                        if ((!minimal && AppSettings.pipTurnText) || distance == null) {
                            Text(instruction, color = driveInk, fontSize = if (compact || slim) 12.sp else 14.sp,
                                lineHeight = if (compact || slim) 14.sp else 16.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = instructionLines, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (activeLanes != null && activeLanes.first.isNotEmpty() && maneuver != null) {
                if (horizonRoad || AppSettings.laneArrowStyle == LaneArrowStyle.PERSPECTIVE) {
                    PerspectiveLanePanel(
                        activeLanes.first,
                        maneuver.type,
                        null,
                        compact = true,
                        edgeToEdge = false,
                        highwayGreenHighlight = horizonRoad,
                        showAdvice = false,
                    )
                } else {
                    LaneStrip(
                        activeLanes.first,
                        maneuver.type,
                        null,
                        tileSize = 26.dp,
                        background = drivePanel,
                    )
                }
            }
        }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(4.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (showMapbox) MapboxAttribution(compact = true)
            Spacer(Modifier.weight(1f))
            if (!minimal && AppSettings.pipShowSpeed && nav != null && !nav.gpsLost && progress != null) {
                val speed = kotlin.math.round(nav.speedMps * (if (Fmt.metric) 3.6 else 2.23694)).toInt()
                val unit = if (Fmt.metric) "km/h" else "mph"
                Surface(color = drivePanel, shape = cardShape, border = cardBorder) {
                    Text("$speed $unit", color = driveInk, fontSize = if (compact) 9.sp else 11.sp,
                        maxLines = 1, modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp))
                }
            }
            if (!minimal && AppSettings.pipShowEta && eta != null) {
                val etaShape = RoundedCornerShape(if (horizon) 12.dp else 10.dp)
                Surface(
                    color = drivePanel,
                    shape = etaShape,
                    border = cardBorder,
                ) {
                    Text(
                        eta,
                        color = if (vela || bold) drivePanelAccent else driveInk,
                        fontSize = if (compact) 12.sp else 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}
