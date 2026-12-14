package app.kite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import app.kite.RoadStripStyle
import app.kite.core.RoadCamera
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.CarCrash
import androidx.compose.material.icons.filled.ChangeHistory
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CarCrash
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.Forest
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Traffic
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WarningAmber
import app.kite.core.TravelMode
import app.kite.core.TrafficSpan
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.AppSettings
import app.kite.Navigator
import app.kite.MapIcons
import app.kite.core.WazeAlert
import androidx.compose.foundation.clickable
import app.kite.Fmt
import app.kite.core.Overpass
import app.kite.glass
import app.kite.interfaceSurface
import app.kite.interfaceSheet
import app.kite.interfaceGround
import app.kite.interfaceChip
import app.kite.interfaceAccentText
import app.kite.mapPalette
import app.kite.LocalDark
import app.kite.LocalMapChrome
import kotlinx.coroutines.delay
import app.kite.primaryText
import app.kite.secondaryText
import app.kite.KType
import app.kite.kt
import app.kite.localizeLabel
import app.kite.interfaceAccent
import app.kite.interfaceOnAccent

private data class AheadMarker(val distance: Double, val name: String, val icon: ImageVector, val color: Color, val alert: WazeAlert? = null, val scalable: Boolean = alert != null, val warning: Boolean = false)

internal fun warningSignLabel(kind: Overpass.ControlKind): String = when (kind) {
    Overpass.ControlKind.WILDLIFE -> kt("Wildlife", "Zvěř")
    Overpass.ControlKind.ANIMALS -> kt("Animals", "Zvířata")
    Overpass.ControlKind.ROADWORKS -> kt("Roadworks", "Práce na silnici")
    Overpass.ControlKind.SLIPPERY -> kt("Slippery road", "Nebezpečí smyku")
    Overpass.ControlKind.BUMP -> kt("Speed bump", "Zpomalovací práh")
    Overpass.ControlKind.CHILDREN -> kt("Children", "Děti")
    Overpass.ControlKind.NARROW -> kt("Road narrows", "Zúžená vozovka")
    else -> kt("Road warning", "Dopravní upozornění")
}

internal fun warningSignIcon(kind: Overpass.ControlKind): ImageVector = when (kind) {
    Overpass.ControlKind.WILDLIFE -> Icons.Filled.Forest
    Overpass.ControlKind.ANIMALS -> Icons.Filled.Pets
    Overpass.ControlKind.ROADWORKS -> Icons.Filled.Construction
    Overpass.ControlKind.SLIPPERY -> Icons.Filled.CarCrash
    Overpass.ControlKind.BUMP -> Icons.Filled.Speed
    Overpass.ControlKind.CHILDREN -> Icons.Filled.ChildCare
    Overpass.ControlKind.NARROW -> Icons.Filled.Compress
    else -> Icons.Filled.WarningAmber
}

@Composable
fun RoadAheadStrip(nav: Navigator, modifier: Modifier = Modifier, showLabels: Boolean = true,
                   verticalHeight: androidx.compose.ui.unit.Dp? = null, onFocus: (Double) -> Unit = {}, onAlert: (WazeAlert) -> Unit = {}) {
    val progress = nav.progress
    if ((progress?.offsetMeters ?: 0.0) > 120 || (progress?.remainingMeters ?: nav.route.distanceMeters) <= 0) return
    val start = progress?.alongMeters ?: 0.0
    val walking = nav.route.mode == TravelMode.WALK
    val onHighway = nav.speedMps >= 22.0 || (nav.speedLimitKmh ?: 0.0) >= 100.0
    val drivingKm = if (onHighway) AppSettings.effectiveDrivingAheadHighwayKm()
        else AppSettings.effectiveDrivingAheadCityKm()
    val drivingRange = (drivingKm * 1_000).toDouble()
    val range = (progress?.remainingMeters ?: nav.route.distanceMeters).coerceIn(1.0, if (walking) AppSettings.walkingAheadRange.coerceIn(300, 1000).toDouble() else drivingRange)
    val end = start + range
    val dark = LocalDark.current
    val startBucket = (start / 25.0).toInt()
    val endBucket = (end / 50.0).toInt()
    val traffic = remember(nav.roadTraffic, AppSettings.aheadTraffic, startBucket, endBucket) {
        nav.roadTraffic.takeIf { AppSettings.aheadTraffic }.orEmpty().filter { it.startMeters < end && it.startMeters + it.lengthMeters > start }
    }
    val markers = remember(nav.roadControls, nav.routeCameras, nav.routeWaze, startBucket, endBucket, walking, dark) {
        val controls = nav.roadControls.asSequence().filter { it.along in start..end && (if (walking) AppSettings.showsWalkingControl(it.kind) else AppSettings.showsControl(it.kind)) }.map {
            val distance = it.along - start
            when (it.kind) {
                Overpass.ControlKind.SIGNAL -> AheadMarker(distance, "Traffic lights", Icons.Filled.Traffic,
                    if (dark) Color(0xFFA8CBFF) else Color(0xFF29558C))
                Overpass.ControlKind.STOP -> AheadMarker(distance, kt("Stop sign", "STOP"), Icons.Filled.StopCircle,
                    if (dark) Color(0xFFFF8D88) else Color(0xFFB11F32))
                Overpass.ControlKind.GIVE_WAY -> AheadMarker(distance, kt("Give way", "Dej přednost"), Icons.Filled.ChangeHistory,
                    if (dark) Color(0xFFFF9E99) else Color(0xFFC81E2B))
                Overpass.ControlKind.CROSSING -> AheadMarker(distance, localizeLabel("Pedestrian crossing"), Icons.AutoMirrored.Filled.DirectionsWalk,
                    if (dark) Color(0xFF98D9F0) else Color(0xFF126782))
                Overpass.ControlKind.RAIL -> AheadMarker(distance, localizeLabel("Railroad crossing"), Icons.Filled.Train,
                    if (dark) Color(0xFFFFCD80) else Color(0xFF835021))
                else -> AheadMarker(distance,
                    warningSignLabel(it.kind) + it.sectionMeters?.let { meters -> " · ${Fmt.distance(meters)}" }.orEmpty(), warningSignIcon(it.kind),
                    if (dark) Color(0xFFFFCB8C) else Color(0xFF92400E), warning = true)
            }
        }
        val cameras = nav.routeCameras.asSequence().filter {
            val showCam = if (walking) AppSettings.walkingCameras
            else AppSettings.aheadCameras && (if (it.camera.kind == RoadCamera.Kind.SPEED) (AppSettings.speedCameras || AppSettings.cameraWarnings) else AppSettings.plateCameras)
            showCam && it.along in start..end
        }.map { AheadMarker(it.along - start, localizeLabel("Camera"), Icons.Filled.PhotoCamera, if (dark) Color(0xFFDBC5FF) else Color(0xFF643894), scalable = true) }
        val reports = nav.routeWaze.asSequence().filter {
            it.along in start..end && (!walking || AppSettings.walkingWaze) && AppSettings.showsInStrip(it.alert)
        }.map { AheadMarker(it.along - start, localizeLabel(it.alert.title), MapIcons.wazeIcon(it.alert.kind),
            Color(0xFF000000 or MapIcons.wazeColor(it.alert.kind)), it.alert) }
        (reports + controls + cameras).sortedBy { it.distance }.toList()
    }

    if (walking && markers.isEmpty()) return
    val hasEvents = markers.isNotEmpty() || traffic.any { it.level > 0 }
    val autoHide = !walking && AppSettings.hideQuietRoadAhead
    var idleTimedOut by remember(nav) { mutableStateOf(false) }
    LaunchedEffect(autoHide, hasEvents) {
        idleTimedOut = false
        if (autoHide && !hasEvents) {
            delay(32_000)
            idleTimedOut = true
        }
    }
    AnimatedVisibility(!autoHide || hasEvents || !idleTimedOut, modifier, enter = fadeIn(), exit = fadeOut()) {
        RoadAheadContent(markers, traffic, start, range, Modifier, showLabels, verticalHeight,
            AppSettings.wazeStripPercent.coerceIn(60, 160) / 100f, onAlert, onFocus)
    }
}

@Composable
internal fun RoadAheadPreview(percent: Int = AppSettings.wazeStripPercent, showMapBackdrop: Boolean = false) {
    val dark = LocalDark.current
    val position = AppSettings.roadStripPosition
    val color = if (dark) Color(0xFFA8CBFF) else Color(0xFF29558C)
    val markers = listOf(
        AheadMarker(250.0, kt("Traffic light", "Semafor"), Icons.Filled.Traffic, color),
        AheadMarker(1200.0, kt("Police", "Policie"), MapIcons.wazeIcon(WazeAlert.Kind.POLICE), Color(0xFF1E88E5), scalable = true),
        AheadMarker(2260.0, kt("Railroad crossing", "Železniční přejezd"), Icons.Filled.Train,
            if (dark) Color(0xFFFFCD80) else Color(0xFF835021)),
    )
    val vertical = position == app.kite.RoadStripPosition.LEFT || position == app.kite.RoadStripPosition.RIGHT
    if (showMapBackdrop) {
        val align = when (position) {
            app.kite.RoadStripPosition.LEFT -> Alignment.CenterStart
            app.kite.RoadStripPosition.RIGHT -> Alignment.CenterEnd
            app.kite.RoadStripPosition.TOP -> Alignment.TopCenter
            app.kite.RoadStripPosition.BOTTOM -> Alignment.BottomCenter
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(if (vertical) 182.dp else 132.dp)
                .clip(RoundedCornerShape(18.dp)),
        ) {
            RenderedMapPreview(mapPalette(dark), dark, Modifier.matchParentSize())
            Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = align) {
                RoadAheadContent(
                    markers, listOf(TrafficSpan(2, 1450.0, 660.0)), 0.0, 3000.0,
                    Modifier, true, if (vertical) 156.dp else null, percent / 100f, {},
                )
            }
        }
    } else {
        RoadAheadContent(
            markers, listOf(TrafficSpan(2, 1450.0, 660.0)), 0.0, 3000.0,
            Modifier, true, if (vertical) 156.dp else null, percent / 100f, {},
        )
    }
}

internal fun horizonReadableColor(color: Color): Color =
    if (color.luminance() < 0.24f) lerp(color, Color.White, 0.52f) else color

private fun m3RoadIcon(icon: ImageVector): ImageVector = when (icon) {
    Icons.Filled.Traffic -> Icons.Rounded.Traffic
    Icons.Filled.StopCircle -> Icons.Rounded.Report
    Icons.AutoMirrored.Filled.DirectionsWalk -> Icons.AutoMirrored.Rounded.DirectionsWalk
    Icons.Filled.Train -> Icons.Rounded.Train
    Icons.Filled.PhotoCamera -> Icons.Rounded.PhotoCamera
    Icons.Filled.Shield -> Icons.Rounded.Shield
    Icons.Filled.CarCrash -> Icons.Rounded.CarCrash
    Icons.Filled.Warning -> Icons.Rounded.Warning
    Icons.Filled.Cloud -> Icons.Rounded.Cloud
    Icons.Filled.Construction -> Icons.Rounded.Construction
    Icons.Filled.Block -> Icons.Rounded.Block
    Icons.Filled.Forest -> Icons.Rounded.Forest
    Icons.Filled.Pets -> Icons.Rounded.Pets
    Icons.Filled.ChildCare -> Icons.Rounded.ChildCare
    Icons.Filled.Compress -> Icons.Rounded.Compress
    Icons.Filled.Speed -> Icons.Rounded.Speed
    Icons.Filled.WarningAmber -> Icons.Rounded.WarningAmber
    else -> icon
}

@Composable
private fun RoadGlyph(
    icon: ImageVector,
    label: String,
    size: Dp,
    tint: Color,
    material3Rounded: Boolean = false,
) {
    when (icon) {
        Icons.Filled.ChangeHistory -> {
            // Crisp inverted red-and-white Give Way (Dej přednost) triangle
            Canvas(Modifier.size(size)) {
                val w = this.size.width
                val h = this.size.height
                val pad = w * 0.08f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(pad, pad * 1.4f)
                    lineTo(w - pad, pad * 1.4f)
                    lineTo(w / 2f, h - pad * 1.1f)
                    close()
                }
                drawPath(path, Color.White)
                drawPath(
                    path,
                    Color(0xFFD92626),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = w * 0.16f,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    ),
                )
            }
        }
        Icons.Filled.StopCircle -> {
            // Crisp red octagon STOP sign with white border
            Canvas(Modifier.size(size)) {
                val w = this.size.width
                val h = this.size.height
                val p = w * 0.07f
                val c = (w - 2 * p) * 0.2929f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(p + c, p)
                    lineTo(w - p - c, p)
                    lineTo(w - p, p + c)
                    lineTo(w - p, h - p - c)
                    lineTo(w - p - c, h - p)
                    lineTo(p + c, h - p)
                    lineTo(p, h - p - c)
                    lineTo(p, p + c)
                    close()
                }
                drawPath(path, Color(0xFFD92626))
                drawPath(
                    path,
                    Color.White,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.08f),
                )
            }
        }
        else -> Icon(if (material3Rounded) m3RoadIcon(icon) else icon, label, Modifier.size(size), tint = tint)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RoadAheadContent(
    markers: List<AheadMarker>, traffic: List<TrafficSpan>, start: Double, range: Double,
    modifier: Modifier, showLabels: Boolean, verticalHeight: Dp?, iconScale: Float, onAlert: (WazeAlert) -> Unit, onFocus: (Double) -> Unit = {},
) {
    val vertical = verticalHeight != null
    val dark = LocalDark.current
    val style = AppSettings.roadStripStyle
    val vela = style == RoadStripStyle.VELA
    val beside = (vela || AppSettings.roadStripIconsBeside) && markers.isNotEmpty()
    val linked = AppSettings.matchGuidanceControls
    val railColor = if (linked) tripInk() else interfaceAccent
    val origin = LocalMapChrome.current?.accent ?: if (dark) Color(0xFF82E6D8) else Color(0xFF0B8074)
    var opened by remember { mutableStateOf<List<AheadMarker>?>(null) }
    var openedAt by remember { mutableDoubleStateOf(0.0) }
    fun action(group: List<AheadMarker>): Modifier = Modifier.clickable {
        openedAt = start
        opened = group
    }
    opened?.let { group ->
        androidx.compose.material3.ModalBottomSheet(onDismissRequest = { opened = null },
            containerColor = app.kite.interfaceSheet) {
            Text(kt("Road ahead", "Co je před vámi"), fontWeight = FontWeight.Bold,
                color = primaryText, style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 22.dp))
            LazyColumn(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(group) { marker ->
                    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                        .background(app.kite.interfaceSurface).clickable {
                            opened = null
                            onFocus(openedAt + marker.distance)
                            marker.alert?.let(onAlert)
                        }.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RoadGlyph(marker.icon, marker.name, 32.dp, marker.color, material3Rounded = true)
                        Column(Modifier.weight(1f)) {
                            Text(marker.name, color = primaryText, fontWeight = FontWeight.SemiBold)
                            Text(marker.alert?.street ?: kt("Show on map", "Ukázat na mapě"), color = secondaryText, fontSize = KType.caption)
                        }
                        Text(Fmt.distance((openedAt + marker.distance - start).coerceAtLeast(0.0)), color = interfaceAccent)
                    }
                }
            }
        }
    }
    if (style == RoadStripStyle.CONTRAST && markers.isNotEmpty()) {
        val n = if (vertical) ((requireNotNull(verticalHeight).value - 10) / 53).toInt().coerceIn(1, 4) else 4
        @Composable
        fun event(group: List<AheadMarker>, width: Modifier) {
            val marker = group.first()
            val label = Fmt.distance(marker.distance)
            val cardShape = RoundedCornerShape(14.dp)
            Column(
                width.then(action(group))
                    .clip(cardShape)
                    .background(interfaceSheet)
                    .border(1.dp, marker.color.copy(alpha = 0.42f), cardShape),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(marker.color))
                Column(Modifier.padding(horizontal = 6.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val icon = 20.dp * if (marker.scalable) iconScale else 1f
                    Box {
                        RoadGlyph(marker.icon, marker.name, icon, marker.color)
                        if (group.size > 1) GroupCount(group.size, Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-3).dp))
                    }
                    Text(label, color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.caption2)
                }
            }
        }
        Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val groups = markers.take(n - 1).map { listOf(it) } + listOf(markers.drop(n - 1)).filter { it.isNotEmpty() }
            if (vertical) groups.forEach { event(it, Modifier.width(66.dp)) }
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                groups.forEach { event(it, Modifier.weight(1f)) }
            }
            if (traffic.isNotEmpty() && !vertical) {
                Canvas(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)) {
                    drawLine(railColor.copy(alpha = 0.35f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height, cap = StrokeCap.Round)
                    for (span in traffic) {
                        val a = ((span.startMeters - start) / range).coerceIn(0.0, 1.0).toFloat() * size.width
                        val b = ((span.startMeters + span.lengthMeters - start) / range).coerceIn(0.0, 1.0).toFloat() * size.width
                        drawLine(trafficInk(span.level), Offset(a, size.height / 2), Offset(b, size.height / 2), size.height, cap = StrokeCap.Round)
                    }
                }
            }
        }
        return
    }

    val isHorizon = style == RoadStripStyle.HORIZON
    val isM3 = style == RoadStripStyle.MATERIAL3
    val isTimeline = style == RoadStripStyle.TIMELINE
    val isMinimal = vela || style == RoadStripStyle.MINIMAL
    val railWidth = when (style) {
        RoadStripStyle.VELA -> 4.dp
        RoadStripStyle.MINIMAL -> 3.5.dp
        RoadStripStyle.TIMELINE -> 4.dp
        RoadStripStyle.HORIZON -> 5.5.dp
        RoadStripStyle.MATERIAL3 -> 6.dp
        RoadStripStyle.CLASSIC -> 6.dp
        RoadStripStyle.CONTRAST -> 7.dp
    }
    val railEdge = when {
        linked -> tripPanel()
        isHorizon -> Color(0xFF21313B)
        isM3 -> MaterialTheme.colorScheme.surfaceContainerHighest
        dark -> Color(0xFF1E2B41)
        else -> Color(0xFFDCE6EF)
    }
    val trackColor = when {
        linked -> railColor
        isHorizon -> Color(0xFF38BDF8)
        isTimeline -> interfaceAccent.copy(alpha = 0.72f)
        else -> railColor
    }
    val shape = RoundedCornerShape(if (vertical) 27.dp else if (isM3) 22.dp else 19.dp)
    val badge = if (vela) maxOf(24.dp, 23.dp * iconScale + 2.dp) else maxOf(32.dp, 23.dp * iconScale + 7.dp)
    val railRadius = (railWidth + if (isMinimal) 0.dp else 5.dp) / 2
    val railAt = railRadius + 1.dp
    val badgeBesideAt = railAt + railRadius + if (vela) 1.dp else 3.dp
    val besideInset = badgeBesideAt + badge
    val stripSize = if (vertical) Modifier.width(if (beside) besideInset + 10.dp else
        maxOf(if (isTimeline) 60.dp else 52.dp, 23.dp * iconScale + 22.dp)).height(requireNotNull(verticalHeight))
        else Modifier.fillMaxWidth()
    val chrome = when {
        isMinimal -> Modifier
        linked -> Modifier.clip(shape).background(tripPanel()).border(1.dp, tripInk().copy(alpha = .18f), shape)
        isHorizon -> Modifier.clip(shape).background(Color(0xFF131D24).copy(alpha = 0.94f)).border(1.dp, Color.White.copy(alpha = 0.16f), shape)
        isM3 -> Modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).border(1.dp, interfaceAccent.copy(alpha = 0.24f), shape)
        else -> Modifier.glass(shape, solid = true)
    }
    val headerInk = if (linked) tripInk() else if (isHorizon) Color.White else primaryText
    val subInk = if (linked) tripInk().copy(alpha = 0.78f) else if (isHorizon) Color.White.copy(alpha = 0.68f) else secondaryText

    Column(modifier.then(stripSize).then(chrome).padding(if (isMinimal) 0.dp else if (vertical) 5.dp else 9.dp)) {
        if (showLabels && !vertical && !isMinimal) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 1.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Road ahead", "Co je před vámi"), color = headerInk, fontSize = KType.caption, fontWeight = FontWeight.Bold)
            val incident = traffic.minByOrNull { it.startMeters }
            val label = when (incident?.level) {
                1 -> kt("Slow traffic", "Zpomalený provoz")
                2 -> kt("Heavy traffic", "Hustý provoz")
                3 -> kt("Standstill traffic", "Stojící kolona")
                else -> null
            }
            Text(
                label?.let {
                    if (incident != null && incident.startMeters > start) "$it · ${Fmt.distance(incident.startMeters - start)}" else it
                } ?: Fmt.distance(range),
                color = if (incident != null) trafficInk(incident.level) else subInk,
                fontSize = KType.caption,
                fontWeight = if (incident != null) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
        val laneHeight = when {
            markers.isEmpty() -> 14.dp
            beside -> besideInset + if (isTimeline) 15.dp else 0.dp
            isTimeline -> badge + 19.dp
            else -> badge + 6.dp
        }
        BoxWithConstraints(if (vertical) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(laneHeight)) {
            val length = (if (vertical) maxHeight else maxWidth) - badge
            Canvas(Modifier.fillMaxSize()) {
                val inset = (badge / 2).toPx()
                val railY = when {
                    beside -> size.height - railAt.toPx()
                    isTimeline && !vertical -> (badge / 2 + 2.dp).toPx()
                    else -> size.height / 2
                }
                val railX = if (beside) railAt.toPx() else size.width / 2
                fun point(distance: Double): Offset {
                    val f = (distance / range).coerceIn(0.0, 1.0).toFloat()
                    return if (vertical) Offset(railX, size.height - inset - f * (size.height - 2 * inset))
                    else Offset(inset + f * (size.width - 2 * inset), railY)
                }
                if (!isMinimal) {
                    drawLine(railEdge, point(0.0), point(range), strokeWidth = (railWidth + 5.dp).toPx(), cap = StrokeCap.Round)
                }
                drawLine(trackColor, point(0.0), point(range), strokeWidth = railWidth.toPx(), cap = StrokeCap.Round)
                for (span in traffic) {
                    val color = trafficInk(span.level)
                    drawLine(
                        color,
                        point(span.startMeters - start),
                        point(span.startMeters + span.lengthMeters - start),
                        strokeWidth = railWidth.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                if (isHorizon) {
                    drawCircle(Color(0xFF38BDF8).copy(alpha = 0.28f), radius = 9.dp.toPx(), center = point(0.0))
                    drawCircle(Color.White, radius = 4.5.dp.toPx(), center = point(0.0))
                } else {
                    drawCircle(origin, radius = (if (isMinimal) 3.5.dp else 5.dp).toPx(), center = point(0.0))
                }
            }
            val spacing = range * ((badge + 4.dp) / length.coerceAtLeast(1.dp))
            for (bucket in roadAheadGroups(markers.map { it.distance }, spacing)) {
                val group = bucket.map(markers::get)
                val marker = group.firstOrNull { it.alert != null } ?: group.first()
                val offset = length * (group.first().distance / range).toFloat()
                val position = when {
                    vertical && beside -> Modifier.align(Alignment.TopStart).offset(x = badgeBesideAt, y = length - offset)
                    vertical -> Modifier.align(Alignment.TopCenter).offset(y = length - offset)
                    beside -> Modifier.align(Alignment.TopStart).offset(x = offset, y = if (isTimeline) 0.dp else 1.dp)
                    isTimeline -> Modifier.align(Alignment.TopStart).offset(x = offset, y = 2.dp)
                    else -> Modifier.align(Alignment.CenterStart).offset(x = offset)
                }
                val size = 19.dp * if (marker.scalable) iconScale else 1f
                val badgeShape = CircleShape
                val readable = when {
                    linked && !marker.warning && marker.alert == null -> tripInk()
                    isHorizon -> horizonReadableColor(marker.color)
                    dark && marker.color.luminance() < 0.24f -> horizonReadableColor(marker.color)
                    else -> marker.color
                }
                val badgeBg = when {
                    linked -> tripPanel()
                    isHorizon -> Color(0xFF1B2A34)
                    isM3 -> lerp(MaterialTheme.colorScheme.surfaceContainerHighest, readable, if (dark) 0.22f else 0.14f)
                    else -> interfaceSurface
                }
                val ring = when (style) {
                    RoadStripStyle.MINIMAL, RoadStripStyle.VELA -> 0.dp
                    RoadStripStyle.TIMELINE -> 1.5.dp
                    RoadStripStyle.MATERIAL3 -> 1.25.dp
                    RoadStripStyle.HORIZON -> 1.5.dp
                    RoadStripStyle.CLASSIC -> 1.5.dp
                    RoadStripStyle.CONTRAST -> 2.dp
                }
                val backing = if (isMinimal) Modifier else Modifier.background(badgeBg, badgeShape)
                    .border(ring, readable.copy(alpha = if (isHorizon) 0.88f else if (isM3) 0.56f else 0.65f), badgeShape)
                if (isTimeline && !vertical) {
                    Column(position.width(if (beside) badge else badge + 8.dp).then(action(group)),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        val distanceLabel: @Composable () -> Unit = {
                            Text(Fmt.distance(marker.distance), color = secondaryText, fontSize = 10.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, lineHeight = 12.sp)
                        }
                        if (beside) Box(Modifier.height(15.dp), contentAlignment = Alignment.Center) { distanceLabel() }
                        Box(Modifier.size(badge).then(backing), contentAlignment = Alignment.Center) {
                            RoadGlyph(marker.icon, "${marker.name} · ${Fmt.distance(marker.distance)}", size, readable, material3Rounded = isM3)
                            if (group.size > 1) GroupCount(group.size, Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp))
                        }
                        if (!beside) distanceLabel()
                    }
                } else {
                    Box(position.size(badge).then(backing).then(action(group)), contentAlignment = Alignment.Center) {
                        RoadGlyph(marker.icon, "${marker.name} · ${Fmt.distance(marker.distance)}", size, readable, material3Rounded = isM3)
                        if (group.size > 1) GroupCount(group.size, Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp))
                    }
                }
            }
        }
    }
}

private fun trafficInk(level: Int): Color = when (level) {
    1 -> Color(0xFFF59E0B)
    2 -> Color(0xFFF05240)
    else -> Color(0xFFC01E40)
}

@Composable
private fun GroupCount(count: Int, modifier: Modifier) {
    Text(count.toString(), modifier.background(interfaceAccent.compositeOver(interfaceSheet.copy(alpha = 1f)), CircleShape).padding(horizontal = 4.dp, vertical = 1.dp),
        color = interfaceOnAccent, fontSize = KType.caption2, fontWeight = FontWeight.ExtraBold)
}

internal fun roadAheadGroups(distances: List<Double>, spacing: Double): List<List<Int>> {
    val groups = mutableListOf<MutableList<Int>>()
    for (index in distances.indices) {
        val current = groups.lastOrNull()
        if (current == null || distances[index] - distances[current.first()] >= spacing) groups += mutableListOf(index)
        else current += index
    }
    return groups
}
