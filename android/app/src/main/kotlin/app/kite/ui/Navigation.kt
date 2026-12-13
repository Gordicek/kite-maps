@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

import kotlinx.coroutines.async

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.text.drawText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RecordVoiceOver
import kotlinx.coroutines.launch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.*

private fun hex(v: Long) = Color(0xFF000000 or v)

/** Turn-by-turn: the see-through turn strip, map buttons, and the slim trip bar. */
@Composable
fun NavigationOverlay(model: AppModel, nav: Navigator, showMapbox: Boolean,
                      transitWalk: TransitGuidance? = null, onTransitTrip: (() -> Unit)? = null) {
    model.navAlternativePreview?.takeIf { nav === model.nav }?.let { route ->
        NavAlternativeMapCard(model, route)
        return
    }
    val dark = LocalDark.current
    val ctx = LocalContext.current
    val assistant = AssistantSettings.session
    var showSteps by remember { mutableStateOf(false) }
    var showAltRoutes by remember { mutableStateOf(false) }
    var showStopsEditor by remember { mutableStateOf(false) }
    var showVoicePicker by remember(nav) { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    val parkingShown = nav.offerParking && !confirmEnd && !nav.paused
    LaunchedEffect(nav, parkingShown) {
        if (parkingShown) {
            delay(10_000)
            nav.dismissParkingOffer()
        }
    }
    var turnPreview by remember(nav) { mutableStateOf(false) }
    var requestedTurn by remember(nav.route.id) { mutableStateOf<Maneuver?>(null) }
    // Screenshot run: the end trip question.
    if (DemoScript.step == "endtrip") LaunchedEffect(Unit) { kotlinx.coroutines.delay(4000); confirmEnd = true }

    // Every warning that's up, most important first. Only the first gets the big card, like Waze;
    // the rest wait in one small pill. Whatever you'll reach first along the route wins, except a
    // camera while you're over its limit, which always wins (that's the one that costs a fine).
    // An average check and a police aircraft aren't a spot on the road ahead, so they only get the
    // big card when nothing else is up.
    // Traffic jams don't get a card up top: they show as a small line over the trip bar instead.
    val alertsUp = buildList {
        if (nav.arrived || nav.paused) return@buildList
        val ahead = listOfNotNull(nav.cameraAhead?.let { NavAlert.CAMERA to it.meters }, nav.wazeAhead?.takeIf { it.alert.kind != WazeAlert.Kind.JAM }?.let { NavAlert.WAZE to it.meters })
        addAll(ahead.sortedBy { it.second }.map { it.first })
        val cam = nav.cameraAhead
        val limit = cam?.limitKmh ?: nav.speedLimitKmh
        if (cam != null && limit != null && nav.speedMps * 3.6 > limit + 3 && indexOf(NavAlert.CAMERA) > 0) {
            remove(NavAlert.CAMERA); add(0, NavAlert.CAMERA)
        }
        if (nav.averageCheck != null) add(NavAlert.AVERAGE)
        if (nav.aircraftNear != null) add(NavAlert.AIRCRAFT)
    }
    // The warning shown for a few seconds after tapping the "also ahead" pill.
    var peek by remember { mutableStateOf<NavAlert?>(null) }
    LaunchedEffect(peek) { if (peek != null) { delay(4000); peek = null } }
    val mainAlert = peek?.takeIf { it in alertsUp } ?: alertsUp.firstOrNull()
    val others = alertsUp.filter { it != mainAlert }
    // The voice or map view just picked, shown by its button for a moment.
    var buttonNote by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(buttonNote) { if (buttonNote != null) { delay(2500); buttonNote = null } }
    val north = AppSettings.driveNorthUp || AppSettings.driveLook == MapLook.NORTH
    val risk = nav.policeRisk
    val showRiskChip = AppSettings.wazeOn && AppSettings.wazePolice && AppSettings.policeRisk &&
        risk != null && !nav.arrived && !nav.paused && PoliceRisk.level(risk) != PoliceRisk.Level.LOW

    fun etaText(): String {
        val left = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
        val meters = nav.progress?.remainingMeters ?: nav.route.distanceMeters
        return formatShareEta(
            destination = nav.destination,
            mode = nav.route.mode,
            remainingSeconds = left,
            remainingMeters = meters,
            currentLocation = LocationService.last?.coord,
            stops = nav.stops,
        )
    }

    val scope = rememberCoroutineScope()
    val sheetAnim = remember(nav) { Animatable(0f) }
    var dragging by remember(nav) { mutableStateOf<Float?>(null) }
    val sheetProgress = dragging ?: sheetAnim.value.coerceIn(0f, 1f)
    fun animateSheet(target: Float) {
        scope.launch {
            dragging?.let { sheetAnim.snapTo(it) }
            dragging = null
            sheetAnim.animateTo(
                target.coerceIn(0f, 1f),
                spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            )
        }
    }
    fun closeSheet() = animateSheet(0f)
    fun openSheet() = animateSheet(1f)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        val w = maxWidth
        val expandedSheetHeight = (h * 0.50f).coerceIn(184.dp, 460.dp)
        val collapsedSheetHeight = 64.dp
        val flingThreshold = with(LocalDensity.current) { 200.dp.toPx() }
        val dragTravelPx = with(LocalDensity.current) { (expandedSheetHeight - collapsedSheetHeight).toPx().coerceAtLeast(1f) }
        val walking = nav.route.mode == TravelMode.WALK
        val navControlMode = MapControlMode.forTravelMode(nav.route.mode)
        val inOverview = model.navOverview && !nav.following && !nav.arrived
        val viewingPlaceOrStop = model.navigationPlace != null || model.navStopPreview != null
        val hideNavChrome = inOverview || viewingPlaceOrStop
        val sheetCanExpand = !nav.arrived && !confirmEnd && nav.fasterOffer == null && !hideNavChrome
        LaunchedEffect(sheetCanExpand) {
            if (!sheetCanExpand) {
                dragging = null
                sheetAnim.snapTo(0f)
            }
        }
        LaunchedEffect(sheetProgress, expandedSheetHeight) {
            model.glide.setNavSheet(sheetProgress, expandedSheetHeight.value)
        }
        DisposableEffect(Unit) {
            onDispose { model.glide.setNavSheet(0f, 0f) }
        }
        val chromeAlpha = (1f - sheetProgress * 1.45f).coerceIn(0f, 1f)
        val showRoadAhead = AppSettings.roadAheadEnabled(navControlMode) &&
            !nav.arrived && !nav.paused && !confirmEnd && !hideNavChrome && !turnPreview && (h >= 480.dp || mainAlert == null)
        val roadPosition = AppSettings.roadAheadPos(navControlMode)
        var showNavVehicleSheet by remember { mutableStateOf(false) }
        val bottomStrip = showRoadAhead && roadPosition == RoadStripPosition.BOTTOM
        val leftStrip = showRoadAhead && roadPosition == RoadStripPosition.LEFT
        val rightStrip = showRoadAhead && roadPosition == RoadStripPosition.RIGHT
        val sideStrip = leftStrip || rightStrip
        val compactSideStrip = sideStrip && (h < 620.dp || (mainAlert != null && h < 720.dp))
        // Draw the vehicle over the camera's padded center with its heading relative to the map.
        if (model.glide.carOnScreen) {
            val marker = if (nav.route.mode == TravelMode.DRIVE) AppSettings.driveMarker else DriveMarker.ARROW
            val accentArgb = interfaceAccent.toArgb()
            val puck = remember(dark, marker, accentArgb) { MapIcons.drivePuck(marker, dark, false, accentArgb).asImageBitmap() }
            val density = LocalDensity.current
            Box(Modifier.fillMaxWidth().offset {
                IntOffset(0, with(density) { (model.glide.markerY(h.value).dp - 44.dp).roundToPx() })
            }, contentAlignment = Alignment.TopCenter) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // Apply screen-space foreshortening (outer) AFTER ground-plane rotation (inner) so rotating cars never skew/bend.
                    Box(
                        Modifier.size(88.dp)
                            .combinedClickable(onClick = model::tapNavigationLocation)
                            .graphicsLayer { scaleY = model.glide.carSquash },
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            puck,
                            localizeLabel("Current position"),
                            Modifier.fillMaxSize().graphicsLayer { rotationZ = model.glide.carTurn },
                        )
                    }
                    nav.currentRoad?.takeUnless { nav.progress?.offRoute == true }?.let { road ->
                        Text(road, fontSize = KType.caption, fontWeight = FontWeight.Bold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = primaryText,
                            modifier = Modifier.offset(y = (-15).dp).widthIn(max = w * 0.53f)
                                .glass(CircleShape, solid = true).padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
        // One column, so however many warnings are up, they push the map buttons down rather than cover them.
        Column(Modifier.fillMaxSize().systemBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.padding(horizontal = 12.dp).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (transitWalk != null) {
                    val nextRide = transitWalk.trip.legs.getOrNull(transitWalk.legIndex + 1)?.takeUnless { it.isWalk }
                    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp), solid = true).padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                        Text(nextRide?.fromName?.let { kt("Walk to $it", "Pěšky na zastávku $it") } ?: localizeLabel("Walk to destination"),
                            color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (nextRide != null) LineChip(nextRide)
                        TextButton(model::advanceTransitLeg) { Text(localizeLabel(if (nextRide != null) "At the stop" else "Arrived")) }
                    }
                }
                if (nav.arrived) {
                    ArrivedCard(nav.destination.name, if (nav.route.mode == TravelMode.DRIVE) ({ model.saveParking() }) else null,
                        note = if (nav.wazeWarned > 0) "Waze drivers warned you about ${nav.wazeWarned} report${if (nav.wazeWarned == 1) "" else "s"} on the way" else null) {
                        model.endNavigation()
                    }
                    nav.originalParkingDestination?.let { destination ->
                        Button({
                            model.saveParking()
                            model.endNavigation()
                            model.openDirections(destination, TravelMode.WALK)
                        }, Modifier.align(Alignment.CenterHorizontally)) { Text(kt("Walk to ${destination.name}", "Pěšky do cíle ${destination.name}")) }
                    }
                } else if (nav.paused) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).glass(RoundedCornerShape(22.dp), solid = true)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PauseCircle, null, tint = interfaceAccentText)
                        Text(kt("Navigation paused", "Navigace pozastavena"), color = primaryText,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton({ showStopsEditor = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Text(kt("Stops", "Zastávky"))
                        }
                        FilledTonalButton(model::toggleNavigationPause, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            Text(kt("Resume", "Pokračovat"), fontWeight = FontWeight.Bold)
                        }
                    }
                } else if (inOverview) {
                    val leftSec = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
                    val leftM = nav.progress?.remainingMeters ?: nav.route.distanceMeters
                    Row(
                        Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), solid = true)
                            .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Route, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                nav.destination.name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                kt("Route overview · ${Fmt.duration(leftSec)} · ${Fmt.distance(leftM)}",
                                    "Přehled trasy · ${Fmt.duration(leftSec)} · ${Fmt.distance(leftM)}"),
                                fontSize = 12.sp,
                                color = secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(interfaceGround.copy(alpha = 0.7f))
                                .tap { model.recenterNav() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Close, kt("Back to navigation", "Zpět k navigaci"), tint = primaryText, modifier = Modifier.size(18.dp))
                        }
                    }
                } else {
                    DrivingTurns(nav, compact = h < 480.dp, previewing = turnPreview, requested = requestedTurn,
                        onTurn = { turn ->
                            if (turn != null) {
                                turnPreview = true
                                model.previewNavTurn(turn)
                            } else if (turnPreview) {
                                requestedTurn = null
                                turnPreview = false
                                model.recenterNav()
                            }
                        }, onSteps = { if (onTransitTrip != null) onTransitTrip() else showSteps = true })
                    // Material 3 Quick Step Scrubber Pill when inspecting upcoming turns
                    val previewed = model.navigatingStep
                    if (turnPreview && previewed != null && isM3Expressive()) {
                        val allTurns = remember(nav.route.id) {
                            nav.route.maneuvers.filter { !it.silent && it.type != ManeuverType.DEPART }
                        }
                        val idx = allTurns.indexOf(previewed)
                        if (idx >= 0) {
                            val haptic = LocalHapticFeedback.current
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                shadowElevation = 4.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    IconButton(
                                        onClick = {
                                            if (idx > 0) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                val prev = allTurns[idx - 1]
                                                requestedTurn = prev
                                                model.previewNavTurn(prev)
                                            }
                                        },
                                        enabled = idx > 0,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, kt("Previous step", "Předchozí krok"), modifier = Modifier.size(20.dp))
                                    }
                                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(
                                            "${idx + 1} / ${allTurns.size} · ${previewed.road?.takeIf { it.isNotBlank() } ?: SpokenText.forScreen(previewed.instruction)}",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            if (idx < allTurns.lastIndex) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                val next = allTurns[idx + 1]
                                                requestedTurn = next
                                                model.previewNavTurn(next)
                                            }
                                        },
                                        enabled = idx < allTurns.lastIndex,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, kt("Next step", "Další krok"), modifier = Modifier.size(20.dp))
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier.clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            requestedTurn = null
                                            turnPreview = false
                                            model.recenterNav()
                                        },
                                    ) {
                                        Text(
                                            kt("Resume", "Pokračovat"),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // One warning at a time; the others wait in the pill under it.
                when (mainAlert) {
                    NavAlert.CAMERA -> nav.cameraAhead?.let { CameraCard(it, nav.speedMps * 3.6, nav.speedLimitKmh) }
                    NavAlert.WAZE -> nav.wazeAhead?.let { WazeCard(it, nav::dismissWaze) }
                    NavAlert.AVERAGE -> nav.averageCheck?.let { AverageCheckCard(it) }
                    NavAlert.AIRCRAFT -> nav.aircraftNear?.let { AircraftCard(it.aircraft, it.meters) }
                    null -> {
                        // Gentle visual hazard pill when approaching an enabled OSM warning sign (works even if Road Ahead is hidden)
                        val along = nav.progress?.alongMeters
                        val upcomingWarning = if (!nav.arrived && !nav.paused && along != null && nav.route.mode != TravelMode.WALK) {
                            nav.roadControls.firstOrNull { ctrl ->
                                ctrl.kind.warning && AppSettings.showsControl(ctrl.kind) &&
                                    (ctrl.along - along) in 15.0..(if (ctrl.kind == Overpass.ControlKind.BUMP) 140.0 else 320.0)
                            }
                        } else null
                        if (upcomingWarning != null && along != null) {
                            val dist = upcomingWarning.along - along
                            val dark = LocalDark.current
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (dark) Color(0xFF2B2113).copy(alpha = 0.94f) else Color(0xFFFFFBEB),
                                border = BorderStroke(1.2.dp, Color(0xFFF59E0B).copy(alpha = 0.72f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(32.dp).clip(CircleShape).background(Color(0xFFF59E0B).copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            warningSignIcon(upcomingWarning.kind),
                                            null,
                                            tint = if (dark) Color(0xFFFCD34D) else Color(0xFFB45309),
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            warningSignLabel(upcomingWarning.kind),
                                            color = if (dark) Color.White else Color(0xFF78350F),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                        )
                                        upcomingWarning.sectionMeters?.let { sec ->
                                            Text(
                                                kt("Section ${Fmt.distance(sec)}", "Úsek ${Fmt.distance(sec)}"),
                                                color = if (dark) Color(0xFFFDE68A) else Color(0xFF92400E),
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                    Text(
                                        Fmt.distance(dist),
                                        color = if (dark) Color(0xFFFCD34D) else Color(0xFFB45309),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                }
                            }
                        }
                    }
                }
                if (AppSettings.rainRadar && model.stopSearch == null && model.profileRoute == null) {
                    RadarCaption(Modifier.graphicsLayer { alpha = chromeAlpha })
                }
                if (showMapbox) MapboxAttribution(Modifier.align(Alignment.End))
                if (others.isNotEmpty()) AlsoAheadPill(nav, others) { peek = others.first() }
                // On a short phone with a warning card and lane arrows up there's no room for a third
                // row: the card matters more, and the GPS and rerouting notes come back once it's gone.
                if (!nav.paused && Voice.missing && nav.voiceMode != VoiceMode.OFF && !nav.arrived && mainAlert == null) {
                    // No voice on this phone (GrapheneOS can come without one): say so, with the way to fix it.
                    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).tap { Voice.openSettings(ctx) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.AutoMirrored.Filled.VolumeOff, null, tint = Vela.closed, modifier = Modifier.size(30.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(localizeLabel("No voice on this phone"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(localizeLabel("Kite can't speak until a text-to-speech app is installed (RHVoice from F-Droid is a free one). Tap to open the phone's voice settings."),
                                fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText, lineHeight = 19.sp)
                        }
                    }
                }
                if (mainAlert != null && h < 700.dp) {
                } else if (nav.estimating && !nav.arrived) {
                    // In a tunnel Kite carries on along the route at the speed you went in: say it's a best guess.
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocationOff, null, tint = primaryText)
                        Text(localizeLabel("No GPS · estimated"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                } else if (nav.gpsLost && !nav.arrived) {
                    // In a tunnel the speed and the next turn stop moving: say why, so it doesn't look live.
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.LocationOff, null, tint = primaryText)
                        Text(localizeLabel("GPS signal lost"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                } else if (nav.rerouting) {
                    Row(Modifier.align(Alignment.CenterHorizontally).height(38.dp).glass(CircleShape).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Sync, null, tint = primaryText)
                        Text(localizeLabel("Rerouting…"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    }
                }
            }
            val tappedWaze = model.wazeInfo?.takeIf { model.stopSearch == null && !model.addingStop && !model.placingStop }
            if (showRoadAhead && roadPosition == RoadStripPosition.TOP && tappedWaze == null)
                RoadAheadStrip(
                    nav,
                    Modifier.padding(horizontal = 12.dp).graphicsLayer { alpha = chromeAlpha },
                    showLabels = h >= 550.dp,
                ) { if (sheetProgress < 0.08f) model.wazeInfo = it }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = tappedWaze != null,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .zIndex(12f),
                    enter = fadeIn(tween(140)) + slideInVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 3 },
                    exit = fadeOut(tween(110)) + slideOutVertically(tween(130)) { -it / 4 },
                ) {
                    tappedWaze?.let { alert -> WazeInfoToast(model, alert, Modifier.fillMaxWidth()) }
                }
                if (sideStrip && !compactSideStrip && maxHeight >= 54.dp) {
                    val stripH = maxHeight.coerceAtMost(if (AppSettings.roadStripStyle == RoadStripStyle.VELA) 330.dp else 240.dp)
                    val sideY = AppSettings.roadAheadSideY(navControlMode)
                    val travelY = (maxHeight - stripH).coerceAtLeast(0.dp)
                    val edge = if (leftStrip) Alignment.TopStart else Alignment.TopEnd
                    RoadAheadStrip(
                        nav,
                        Modifier
                            .align(edge)
                            .padding(horizontal = 10.dp)
                            .offset(y = travelY * sideY)
                            .graphicsLayer { alpha = chromeAlpha },
                        showLabels = false,
                        verticalHeight = stripH,
                    ) { if (sheetProgress < 0.08f) model.wazeInfo = it }
                }
                var dismissedNextStopId by remember(nav) { mutableStateOf<String?>(null) }
                val rawNextStop = nav.stops.firstOrNull()
                val nextNavStop = rawNextStop?.takeIf {
                    it.id != dismissedNextStopId && !nav.arrived && !nav.paused && !confirmEnd &&
                        nav.following && !hideNavChrome
                }
                val stopHeight = remember(nav) { mutableIntStateOf(0) }
                val reserved = if (nextNavStop == null) 0.dp else with(LocalDensity.current) {
                    stopHeight.intValue.toDp().coerceAtLeast(52.dp)
                }
                val visibleNavIds = buildSet {
                    if (risk != null && showRiskChip) add(MapControlId.POLICE_RISK)
                    if (!nav.arrived) {
                        add(MapControlId.ZOOM_IN)
                        add(MapControlId.ZOOM_OUT)
                        add(MapControlId.ADD_STOP)
                        if (assistant != null) add(MapControlId.ASK_AI_VOICE)
                        add(MapControlId.SHARE_ETA)
                        add(MapControlId.ROUTE_OVERVIEW)
                        if (nav === model.nav) add(MapControlId.PAUSE_NAV)
                    }
                    add(MapControlId.MAP_LOOK)
                    add(MapControlId.COMPASS)
                    add(MapControlId.VOICE)
                    add(MapControlId.LAYERS)
                    add(MapControlId.MY_LOCATION)
                    add(MapControlId.SATELLITE)
                    add(MapControlId.NIGHT_MAP)
                    if (nav.route.mode == TravelMode.DRIVE || walking) {
                        add(MapControlId.SPEEDOMETER)
                    }
                    if (nav.route.mode == TravelMode.DRIVE) {
                        add(MapControlId.VEHICLE_PROFILE)
                        add(MapControlId.FUEL_SEARCH)
                        add(MapControlId.SPEED_CAMS)
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !hideNavChrome,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = chromeAlpha },
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(110)),
                ) {
                FloatingMapControlsLayer(
                    guidance = true,
                    layout = AppSettings.controlsLayout(navControlMode),
                    visibleIds = visibleNavIds,
                    modifier = Modifier.fillMaxSize().padding(bottom = reserved).padding(horizontal = 16.dp, vertical = 4.dp),
                    controlSize = 48.dp,
                ) { placed ->
                    when (placed.id) {
                        MapControlId.SPEEDOMETER -> {
                            if (nav.route.mode == TravelMode.DRIVE) GuidanceSpeedBadge(nav)
                            else SpeedBadge(nav.speedMps, nav.speedLimitKmh, reliable = !nav.gpsLost)
                        }
                        MapControlId.POLICE_RISK -> if (risk != null) PoliceRiskButton(risk, opensLeft = !placed.isLeft)
                        MapControlId.ZOOM_OUT -> MapFab(Icons.Filled.Remove, size = 48.dp, controlId = placed.id,
                            modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom out") }) { model.zoomNavigation(-1) }
                        MapControlId.ZOOM_IN -> MapFab(Icons.Filled.Add, size = 48.dp, controlId = placed.id,
                            modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom in") }) { model.zoomNavigation(1) }
                        MapControlId.ASK_AI_VOICE -> MapFab(
                            MapControlIcons.voiceAiIcon(model.voiceAssistantOpen),
                            size = 48.dp,
                            tint = if (model.voiceAssistantOpen) interfaceAccentText else null,
                            controlId = placed.id,
                            preserveIcon = true,
                            modifier = Modifier.semantics {
                                contentDescription = if (model.voiceAssistantOpen) kt("Close Voice AI", "Zavřít hlasovou AI") else MapControlId.ASK_AI_VOICE.label
                            },
                            onClick = { model.voiceAssistantOpen = !model.voiceAssistantOpen },
                        )
                        MapControlId.ADD_STOP -> MapFab(Icons.Filled.AddLocationAlt, size = 48.dp, controlId = placed.id,
                            modifier = Modifier.semantics { contentDescription = localizeLabel("Add stop") }) { model.addingStop = true }
                        MapControlId.MAP_LOOK -> MapLookButton(AppSettings.driveLook, size = 48.dp) {
                            model.cycleDriveLook()
                            val look = AppSettings.driveLook
                            buttonNote = localizeLabel(look.title) to localizeLabel(look.detail)
                        }
                        MapControlId.COMPASS -> CompassButton({ model.mapHeading }, model.guidanceCompass, size = 48.dp, onClick = model::toggleDriveCompass)
                        MapControlId.VOICE -> {
                            MapFab(MapControlIcons.voiceIcon(nav.voiceMode), tint = if (showVoicePicker || nav.voiceMode == VoiceMode.ALERTS) interfaceAccentText else null, size = 48.dp, controlId = placed.id, preserveIcon = true,
                                modifier = Modifier.semantics { contentDescription = localizeLabel("Voice") + " · " + localizeLabel(nav.voiceMode.title) }) {
                                showVoicePicker = !showVoicePicker
                            }
                        }
                        MapControlId.LAYERS -> MapFab(Icons.Outlined.Layers, size = 48.dp, controlId = placed.id) { model.showLayers = true }
                        MapControlId.MY_LOCATION -> MapFab(Icons.Filled.MyLocation, size = 48.dp, controlId = placed.id,
                            tint = if (nav.following) interfaceAccentText else null) { model.tapNavigationLocation() }
                        MapControlId.SHARE_ETA -> MapFab(Icons.Filled.ShareLocation, size = 48.dp, controlId = placed.id) { ctx.share(etaText()) }
                        MapControlId.ROUTE_OVERVIEW -> MapFab(Icons.Filled.ZoomOutMap, size = 48.dp, controlId = placed.id) { model.overviewNav() }
                        MapControlId.PAUSE_NAV -> MapFab(
                            MapControlIcons.pauseIcon(nav.paused),
                            size = 48.dp,
                            tint = if (nav.paused) interfaceAccentText else null,
                            controlId = placed.id,
                            preserveIcon = true,
                        ) { model.toggleNavigationPause() }
                        MapControlId.VEHICLE_PROFILE -> MapFab(
                            Icons.Filled.Toll,
                            size = 48.dp,
                            tint = if (AppSettings.vehicleProfile != VehicleProfile.CAR_VIGNETTE) interfaceAccentText else null,
                            controlId = placed.id,
                        ) { showNavVehicleSheet = true }
                        MapControlId.FUEL_SEARCH -> MapFab(Icons.Filled.LocalGasStation, size = 48.dp, controlId = placed.id) {
                            model.searchStops(kt("gas stations", "čerpací stanice"))
                        }
                        MapControlId.SPEED_CAMS -> MapFab(
                            Icons.Filled.Speed,
                            size = 48.dp,
                            tint = if (AppSettings.speedCameras) interfaceAccentText else null,
                            controlId = placed.id,
                        ) { AppSettings.speedCameras = !AppSettings.speedCameras }
                        MapControlId.SATELLITE -> MapFab(
                            Icons.Filled.SatelliteAlt,
                            size = 48.dp,
                            tint = if (AppSettings.satellite) interfaceAccentText else null,
                            controlId = placed.id,
                        ) { AppSettings.satellite = !AppSettings.satellite }
                        MapControlId.NIGHT_MAP -> {
                            val isDarkNow = AppSettings.mapStyleMode == MapStyleMode.DARK || (AppSettings.mapStyleMode != MapStyleMode.LIGHT && dark)
                            MapFab(MapControlIcons.nightMapIcon(isDarkNow), size = 48.dp, controlId = placed.id, preserveIcon = true) {
                                AppSettings.mapStyleMode = if (isDarkNow) MapStyleMode.LIGHT else MapStyleMode.DARK
                            }
                        }
                        else -> Unit
                    }
                }
                }
                if (showNavVehicleSheet) {
                    VehicleVignetteSheet(model) { showNavVehicleSheet = false }
                }
                buttonNote?.let { (title, detail) ->
                    val expressive = AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE
                    val noteShape = RoundedCornerShape(if (expressive) 24.dp else 20.dp)
                    val noteBg = if (expressive) MaterialTheme.colorScheme.surfaceContainerHigh else interfaceSheet
                    val noteBorder = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else secondaryText.copy(alpha = 0.16f))
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 6.dp),
                        shape = noteShape,
                        color = noteBg,
                        border = noteBorder,
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Explore, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = primaryText)
                                Text(detail, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = secondaryText)
                            }
                        }
                    }
                }
                if (leftStrip && compactSideStrip) {
                    RoadAheadStrip(nav, Modifier.align(Alignment.CenterStart).padding(start = 10.dp).graphicsLayer { alpha = chromeAlpha },
                        showLabels = false, verticalHeight = if (AppSettings.roadStripStyle == RoadStripStyle.VELA) 188.dp else 128.dp) { if (sheetProgress < 0.08f) model.wazeInfo = it }
                }
                if (rightStrip && compactSideStrip) {
                    RoadAheadStrip(nav, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).graphicsLayer { alpha = chromeAlpha },
                        showLabels = false, verticalHeight = if (AppSettings.roadStripStyle == RoadStripStyle.VELA) 188.dp else 128.dp) { if (sheetProgress < 0.08f) model.wazeInfo = it }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = nextNavStop != null,
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { stopHeight.intValue = it.height }
                        .padding(horizontal = 16.dp, vertical = 4.dp).graphicsLayer { alpha = chromeAlpha },
                    enter = fadeIn(tween(180)) + slideInVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { it / 2 },
                    exit = fadeOut(tween(130)),
                ) {
                    nextNavStop?.let { ns ->
                        var confirmRemoval by remember(ns.id) { mutableStateOf(false) }
                        LaunchedEffect(confirmRemoval) {
                            if (confirmRemoval) { kotlinx.coroutines.delay(6000); confirmRemoval = false }
                        }
                        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                        val stopDist = model.userLatLng?.let { Fmt.distance(it.distanceTo(ns.location)) }
                        Row(
                            Modifier
                                .glass(CircleShape, solid = true)
                                .combinedClickable(
                                    onClick = { if (confirmRemoval) confirmRemoval = false else model.previewNavStop(ns) },
                                    onLongClickLabel = kt("Remove from route", "Odebrat z trasy"),
                                    onLongClick = {
                                        if (!nav.rerouting && !nav.arrived && nav.stops.firstOrNull()?.id == ns.id) {
                                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                            confirmRemoval = true
                                        }
                                    },
                                )
                                .padding(start = 7.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape).background(interfaceAccent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Flag, null, tint = interfaceOnAccent, modifier = Modifier.size(14.dp))
                            }
                            Column(Modifier.widthIn(max = if (confirmRemoval) 136.dp else 176.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        kt("Next stop", "Další zastávka"),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = interfaceAccentText,
                                        lineHeight = 11.sp,
                                    )
                                    stopDist?.let {
                                        Text("· $it", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = secondaryText, lineHeight = 11.sp)
                                    }
                                }
                                Text(
                                    ns.name,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 14.sp,
                                )
                            }
                            androidx.compose.animation.AnimatedVisibility(confirmRemoval,
                                enter = expandHorizontally(tween(190)) + fadeIn(), exit = shrinkHorizontally(tween(140)) + fadeOut()) {
                                IconButton(onClick = {
                                    if (!nav.rerouting && !nav.arrived && nav.stops.firstOrNull()?.id == ns.id) nav.removeNextStop()
                                    confirmRemoval = false
                                }, modifier = Modifier.size(44.dp).clip(CircleShape).background(Vela.closed.copy(alpha = .14f))) {
                                    Icon(Icons.Filled.DeleteOutline, kt("Remove from route", "Odebrat z trasy"), tint = Vela.closed)
                                }
                            }
                            if (!confirmRemoval) Icon(Icons.Filled.Map, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                            Box(
                                Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(secondaryText.copy(alpha = 0.14f))
                                    .tap { dismissedNextStopId = ns.id },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Close, kt("Hide", "Skrýt"), tint = secondaryText, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
            val stopPreview = model.navStopPreview?.takeIf { !nav.following && !nav.arrived }
            LaunchedEffect(nav.following) {
                if (nav.following && model.navStopPreview != null) model.navStopPreview = null
            }
            AnimatedVisibility(
                visible = stopPreview != null,
                enter = fadeIn(tween(190)) + slideInVertically(spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)) { it / 2 } + scaleIn(tween(190), initialScale = 0.94f),
                exit = fadeOut(tween(130)) + slideOutVertically(tween(140)) { it / 3 },
            ) {
                stopPreview?.let { previewStop ->
                    val dist = model.userLatLng?.let { Fmt.distance(it.distanceTo(previewStop.location)) }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        shape = RoundedCornerShape(22.dp),
                        color = interfaceSheet.copy(alpha = 0.97f),
                        border = BorderStroke(1.2.dp, interfaceAccent.copy(alpha = 0.35f)),
                        shadowElevation = 8.dp,
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Place, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    val stopIdx = nav.stops.indexOfFirst { it.id == previewStop.id }
                                    Text(
                                        when {
                                            stopIdx == 0 -> kt("Next stop on map", "Další zastávka na mapě")
                                            stopIdx > 0 -> kt("Stop ${stopIdx + 1} on map", "Zastávka ${stopIdx + 1} na mapě")
                                            previewStop.id == nav.destination.id -> kt("Destination on map", "Cíl na mapě")
                                            else -> kt("Stop on map", "Zastávka na mapě")
                                        },
                                        fontSize = KType.caption,
                                        fontWeight = FontWeight.SemiBold,
                                        color = interfaceAccentText,
                                    )
                                    Text(previewStop.name, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    dist?.let { Text(it, fontSize = KType.caption, color = secondaryText) }
                                }
                                IconButton({ showStopsEditor = true }, Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.EditLocationAlt, kt("Edit stops", "Upravit zastávky"), tint = secondaryText)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (nav.stops.any { it.id == previewStop.id }) {
                                    OutlinedButton(
                                        onClick = {
                                            nav.updateStops(nav.stops.filterNot { it.id == previewStop.id })
                                            model.returnFromNavStopPreview()
                                        },
                                        enabled = !nav.rerouting,
                                        shape = CircleShape,
                                    ) {
                                        Text(kt("Remove", "Odebrat"))
                                    }
                                }
                                Button(
                                    onClick = model::returnFromNavStopPreview,
                                    modifier = Modifier.weight(1f),
                                    shape = CircleShape,
                                ) {
                                    Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(kt("Back to navigation", "Zpět k navigaci"), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            if (!nav.following && stopPreview == null) {
                Row(Modifier.align(Alignment.CenterHorizontally).height(52.dp).shadow(3.dp, CircleShape).clip(CircleShape).background(interfaceAccent)
                    .combinedClickable(onClick = model::tapNavigationLocation)
                    .padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Navigation, null, tint = interfaceOnAccent)
                    Text(localizeLabel("Re-centre"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
                }
            }
            // A traffic jam ahead: small and calm over the trip bar, so the top stays for turns and cameras.
            val jam = nav.wazeAhead?.takeIf { it.alert.kind == WazeAlert.Kind.JAM && !nav.arrived && !confirmEnd }
            if (parkingShown) {
                Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().glass(RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(localizeLabel("Near your destination"), color = primaryText, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ nav.dismissParkingOffer() }) { Text(localizeLabel("Continue to destination")) }
                        Button({ nav.dismissParkingOffer(); model.searchStops("parking", parking = true) }) { Text(localizeLabel("Find parking")) }
                    }
                }
            }
            if (bottomStrip) RoadAheadStrip(nav, Modifier.padding(horizontal = 12.dp).graphicsLayer { alpha = chromeAlpha }, showLabels = h >= 550.dp) {
                if (sheetProgress < 0.08f) model.wazeInfo = it
            }
            if (jam != null && !nav.paused && !showRoadAhead) TrafficLine(jam, Modifier.align(Alignment.CenterHorizontally).graphicsLayer { alpha = chromeAlpha }.tap { if (sheetProgress < 0.08f) nav.dismissWaze() })
            // Reserve the collapsed TripBar height so the expandable sheet overlays cleanly without shifting map controls.
            Spacer(Modifier.height(collapsedSheetHeight + 4.dp))
        }
        if (sheetProgress > 0.03f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = (if (dark) 0.24f else 0.10f) * sheetProgress))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { closeSheet() },
            )
        }
        // A faster way: two big buttons instead of the route just changing under you.
        // Arriving answers the end-trip question: the trip bar's Done takes over.
        val offer = nav.fasterOffer?.takeIf { !nav.arrived }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()) {
            AnimatedContent(if (offer != null) 2 else if (confirmEnd && !nav.arrived) 1 else 0, label = "tripbar") { showing ->
                if (showing == 2) (offer ?: nav.fasterOffer)?.let { FasterRouteCard(it, onKeep = { nav.keepRoute() }, onTake = { nav.takeFaster() }) }
                else if (showing == 1) EndTripCard(nav.destination.name, onKeep = { confirmEnd = false }, onEnd = { model.endNavigation() })
                else ExpandableTripBar(
                    nav = nav,
                    progress = sheetProgress,
                    collapsedHeight = collapsedSheetHeight,
                    expandedHeight = expandedSheetHeight,
                    canExpand = sheetCanExpand,
                    onDragDelta = { deltaPx ->
                        if (sheetCanExpand) {
                            dragging = ((dragging ?: sheetAnim.value) - deltaPx / dragTravelPx).coerceIn(0f, 1f)
                        }
                    },
                    onDragEnd = { velocity ->
                        if (sheetCanExpand) {
                            when {
                                velocity < -flingThreshold -> openSheet()
                                velocity > flingThreshold -> closeSheet()
                                (dragging ?: sheetAnim.value) >= (if (sheetAnim.value > 0.5f) 0.78f else 0.22f) -> openSheet()
                                else -> closeSheet()
                            }
                        }
                    },
                    onToggleExpand = {
                        if (sheetCanExpand) {
                            if (sheetProgress < 0.5f) openSheet() else closeSheet()
                        }
                    },
                    onEnd = { closeSheet(); if (nav.arrived) model.endNavigation() else confirmEnd = true },
                    onPause = { closeSheet(); model.toggleNavigationPause() }.takeIf { nav === model.nav && !nav.arrived },
                    onShareEta = { closeSheet(); ctx.share(etaText()) }.takeUnless { nav.arrived },
                    onSteps = { closeSheet(); if (onTransitTrip != null) onTransitTrip() else showSteps = true },
                    onAlternatives = { closeSheet(); showAltRoutes = false; model.openNavAlternativesOnMap() },
                    onStops = {
                        closeSheet()
                        if (nav.stops.isEmpty()) model.addingStop = true else showStopsEditor = true
                    },
                    onAddStop = { closeSheet(); model.addingStop = true },
                    onVoice = { closeSheet(); showVoicePicker = true },
                    onOverview = { closeSheet(); model.overviewNav() },
                    onQuickSearch = { query, parking ->
                        closeSheet()
                        model.searchStops(query, parking = parking)
                    },
                )
            }
        }
        if (showVoicePicker) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (dark) 0.36f else 0.18f))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { showVoicePicker = false },
            )
        }
        val reducedMotion = AppSettings.reducedMotion
        AnimatedVisibility(
            visible = showVoicePicker,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 92.dp),
            enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 },
            exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 3 },
        ) {
            val expressive = AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE
            val cardShape = RoundedCornerShape(if (expressive) 28.dp else 24.dp)
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                shape = cardShape,
                color = if (expressive) MaterialTheme.colorScheme.surfaceContainerHigh else interfaceSheet,
                border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else secondaryText.copy(alpha = 0.16f)),
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(kt("Voice & sound", "Hlas a hlášení"), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(kt("Choose what Kite speaks while driving", "Vyber, co má Kite během jízdy hlásit"), fontSize = KType.caption, color = secondaryText)
                        }
                        IconButton({ showVoicePicker = false }) {
                            Icon(Icons.Rounded.Close, localizeLabel("Close"), tint = secondaryText)
                        }
                    }
                    VoiceModeCards(
                        selected = nav.voiceMode,
                        onSelect = { mode ->
                            nav.voiceMode = mode
                            showVoicePicker = false
                            buttonNote = null
                        },
                    )
                }
            }
        }
    }
    androidx.activity.compose.BackHandler {
        if (showVoicePicker) showVoicePicker = false
        else if (sheetProgress > 0.05f) closeSheet()
        else if (model.navStopPreview != null) model.returnFromNavStopPreview()
        else if (confirmEnd) confirmEnd = false
        else if (!nav.arrived) confirmEnd = true
        else model.endNavigation()
    }

    if (showSteps) {
        val fromIndex = nav.progress?.nextIndex ?: 0
        val stepItems = remember(nav.route.maneuvers, fromIndex) {
            val out = mutableListOf<Maneuver>()
            for (m in nav.route.maneuvers.drop(fromIndex.coerceIn(0, nav.route.maneuvers.size))) {
                if (m.silent && out.isNotEmpty()) out[out.size - 1] = out.last().copy(distanceMeters = out.last().distanceMeters + m.distanceMeters)
                else if (!m.silent) out += m
            }
            out
        }
        TripSheet("Your trip", "Done", { showSteps = false }) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "actions-row-1") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TripAction(Icons.Filled.Search, localizeLabel("Add stop")) { showSteps = false; model.addingStop = true }
                        TripAction(Icons.Filled.AltRoute, kt("Routes", "Jiné trasy")) {
                            showSteps = false
                            showAltRoutes = false
                            model.openNavAlternativesOnMap()
                        }
                        TripAction(Icons.Filled.ShareLocation, kt("Share ETA", "Sdílet ETA")) { ctx.share(etaText()) }
                        TripAction(Icons.Filled.ZoomOutMap, kt("Overview", "Přehled")) { showSteps = false; model.overviewNav() }
                    }
                }
                item(key = "actions-row-2") {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val stopsLabel = if (nav.stops.isEmpty()) kt("Edit stops", "Zastávky") else kt("Stops (${nav.stops.size})", "Zastávky (${nav.stops.size})")
                        TripAction(Icons.Filled.EditLocationAlt, stopsLabel) {
                            showSteps = false
                            showStopsEditor = true
                        }
                        TripAction(Icons.Filled.Terrain, kt("Profile", "Profil")) { showSteps = false; model.openProfile(nav.route) }
                    }
                }
                nav.stops.firstOrNull()?.let { stop ->
                    item(key = "next-stop") {
                        Surface(
                            onClick = {
                                showSteps = false
                                model.previewNavStop(stop)
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = interfaceSurface,
                            border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Place, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(localizeLabel("Next stop"), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                                        Text("· ${kt("Show on map", "Ukázat na mapě")}", fontSize = KType.caption, color = secondaryText)
                                    }
                                    Text(stop.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, color = primaryText)
                                }
                                TextButton(nav::removeNextStop, enabled = !nav.rerouting && !nav.arrived) { Text(localizeLabel("Skip stop")) }
                            }
                        }
                    }
                }
                item(key = "steps-header") {
                    Surface(color = interfaceSurface, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 8.dp, bottomEnd = 8.dp)) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Filled.FormatListNumbered, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                            Text(localizeLabel("Steps"), fontWeight = FontWeight.Bold, color = primaryText, modifier = Modifier.weight(1f))
                            Text("${stepItems.size}", fontSize = KType.caption, color = secondaryText)
                        }
                    }
                }
                items(stepItems, key = { "${it.alongMeters}-${it.type.name}-${it.instruction.hashCode()}" }) { m ->
                    Surface(
                        color = interfaceSurface,
                        shape = RoundedCornerShape(14.dp),
                        onClick = {
                            showSteps = false
                            turnPreview = true
                            requestedTurn = m
                            model.previewNavTurn(m)
                        },
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Icon(maneuverIcon(m.type), null, tint = primaryText, modifier = Modifier.size(28.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(Banner.headline(m), fontSize = 17.sp, fontWeight = FontWeight.Medium, color = primaryText)
                                m.signDestination?.takeIf(String::isNotBlank)?.let {
                                    Text(it, fontSize = KType.subheadline, color = interfaceAccentText, fontWeight = FontWeight.SemiBold)
                                }
                                m.laneHint?.let { Text(it, fontSize = KType.subheadline, color = secondaryText) }
                                if (m.distanceMeters > 0) Text(Fmt.distance(m.distanceMeters), fontSize = KType.subheadline, color = secondaryText)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showStopsEditor) {
        NavigationStopsEditorSheet(
            model = model,
            nav = nav,
            onClose = { showStopsEditor = false },
            onInspectStop = { stop ->
                showStopsEditor = false
                model.previewNavStop(stop)
            },
            onAddStop = {
                showStopsEditor = false
                model.addingStop = true
            },
        )
    }
    if (showAltRoutes) {
        val currentRemaining = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
        TripSheet(kt("Alternative routes", "Alternativní trasy"), kt("Close", "Zavřít"), { showAltRoutes = false }) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        kt("Pick a route to switch live", "Klepnutím přepneš trasu za jízdy"),
                        color = secondaryText,
                        fontSize = KType.footnote,
                    )
                    TextButton(model::fetchNavAlternatives, enabled = !model.navAlternativesLoading) {
                        Text(kt("Refresh", "Obnovit"))
                    }
                }
                model.navAlternatives?.firstOrNull()?.let { route ->
                    OutlinedButton(onClick = {
                        showAltRoutes = false
                        model.previewNavAlternatives(route)
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Map, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(kt("See on the map", "Zobrazit na mapě"))
                    }
                }
                if (model.navAlternativesLoading && model.navAlternatives == null) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(kt("Finding alternative routes…", "Hledám alternativní trasy…"), color = secondaryText)
                    }
                }
                model.navAlternativesError?.let { err ->
                    Text(err, color = Vela.closed, fontSize = KType.footnote)
                }
                for (alt in model.navAlternatives.orEmpty()) {
                    val deltaMin = kotlin.math.round((alt.durationSeconds - currentRemaining) / 60.0).toInt()
                    val deltaLabel = when {
                        deltaMin < 0 -> "${deltaMin} min"
                        deltaMin > 0 -> "+$deltaMin min"
                        else -> kt("Similar time", "Stejný čas")
                    }
                    val deltaColor = when {
                        deltaMin < 0 -> Color(0xFF16A34A)
                        deltaMin > 0 -> secondaryText
                        else -> interfaceAccentText
                    }
                    Surface(
                        color = interfaceGround,
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                        onClick = {
                            showAltRoutes = false
                            model.switchNavRoute(alt)
                        },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    alt.summary?.takeIf(String::isNotBlank) ?: kt("Alternative route", "Alternativní trasa"),
                                    color = primaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = KType.headline,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${Fmt.duration(alt.durationSeconds)} · ${Fmt.distance(alt.distanceMeters)}",
                                    color = secondaryText,
                                    fontSize = KType.footnote,
                                )
                            }
                            Surface(color = deltaColor.copy(alpha = 0.14f), shape = RoundedCornerShape(10.dp)) {
                                Text(
                                    deltaLabel,
                                    Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    color = deltaColor,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = KType.caption,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationStopsEditorSheet(
    model: AppModel,
    nav: Navigator,
    onClose: () -> Unit,
    onInspectStop: (Place) -> Unit,
    onAddStop: () -> Unit,
) {
    TripSheet(kt("Trip stops", "Zastávky na trase"), kt("Done", "Hotovo"), onClose) {
        if (nav.rerouting) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = interfaceAccent)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Origin (Current location)
            item(key = "origin") {
                Surface(color = interfaceSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF0EA5A4).copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.MyLocation, null, tint = Color(0xFF0EA5A4), modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(kt("Current position", "Aktuální poloha"), fontSize = KType.caption, color = secondaryText)
                            Text(kt("Live navigation start", "Aktuální pozice jízdy"), fontWeight = FontWeight.SemiBold, color = primaryText)
                        }
                    }
                }
            }

            // Intermediate stops (interactive: tap to inspect on map, reorder up/down, delete)
            if (nav.stops.isEmpty()) {
                item(key = "no-stops") {
                    Surface(
                        color = interfaceSurface.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.14f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.AddLocationAlt, null, tint = secondaryText, modifier = Modifier.size(24.dp))
                            Text(
                                kt("No intermediate stops yet", "Zatím žádné mezizastávky"),
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText,
                            )
                            Text(
                                kt("Add fuel, coffee or any waypoint along your active route.", "Přidej benzínku, kávu nebo libovolný bod po trase."),
                                fontSize = KType.caption,
                                color = secondaryText,
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(nav.stops, key = { idx, p -> "${p.id}-$idx" }) { index, stop ->
                    val dist = model.userLatLng?.let { Fmt.distance(it.distanceTo(stop.location)) }
                    Surface(
                        onClick = { onInspectStop(stop) },
                        color = interfaceSurface,
                        shape = RoundedCornerShape(18.dp),
                        border = if (index == 0) BorderStroke(1.2.dp, interfaceAccent.copy(alpha = 0.35f)) else null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).background(interfaceAccent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${index + 1}", color = interfaceOnAccent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (index == 0) kt("Next stop", "Další zastávka") else kt("Stop ${index + 1}", "Zastávka ${index + 1}"),
                                        fontSize = KType.caption,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (index == 0) interfaceAccentText else secondaryText,
                                    )
                                    dist?.let { Text("· $it", fontSize = KType.caption, color = secondaryText) }
                                }
                                Text(stop.name, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    kt("Tap to locate on map", "Klepnutím zobrazíš na mapě"),
                                    fontSize = 11.sp,
                                    color = interfaceAccentText,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        val updated = nav.stops.toMutableList().apply { add(index - 1, removeAt(index)) }
                                        nav.updateStops(updated)
                                    },
                                    enabled = !nav.rerouting && index > 0,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Filled.KeyboardArrowUp, kt("Move earlier", "Posunout výš"), modifier = Modifier.size(20.dp))
                                }
                                IconButton(
                                    onClick = {
                                        val updated = nav.stops.toMutableList().apply { add(index + 1, removeAt(index)) }
                                        nav.updateStops(updated)
                                    },
                                    enabled = !nav.rerouting && index < nav.stops.lastIndex,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Filled.KeyboardArrowDown, kt("Move later", "Posunout níž"), modifier = Modifier.size(20.dp))
                                }
                                IconButton(
                                    onClick = {
                                        val updated = nav.stops.filterIndexed { i, _ -> i != index }
                                        nav.updateStops(updated)
                                    },
                                    enabled = !nav.rerouting,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.Filled.Close, kt("Remove stop", "Odebrat zastávku"), tint = secondaryText, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            // Add stop button
            if (nav.stops.size < 8 && !nav.arrived) {
                item(key = "add-stop") {
                    FilledTonalButton(
                        onClick = onAddStop,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                        enabled = !nav.rerouting,
                    ) {
                        Icon(Icons.Filled.AddLocationAlt, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(kt("Add stop along route", "Přidat zastávku po trase"), fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Destination
            item(key = "destination") {
                Surface(
                    onClick = { onInspectStop(nav.destination) },
                    color = interfaceSurface,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFEF4444).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Flag, null, tint = Color(0xFFEF4444), modifier = Modifier.size(16.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(kt("Destination", "Cíl"), fontSize = KType.caption, color = secondaryText)
                            Text(nav.destination.name, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Filled.Map, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun NavAlternativeMapCard(model: AppModel, route: Route) {
    val alternatives = model.navAlternatives.orEmpty()
    val nav = model.nav
    val current = nav?.progress?.remainingSeconds ?: nav?.route?.durationSeconds
    val delta = current?.let { ((route.durationSeconds - it) / 60.0).roundToInt() }
    val dark = LocalDark.current
    val expressive = AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE
    val shape = RoundedCornerShape(if (expressive) 28.dp else 22.dp)
    androidx.activity.compose.BackHandler(onBack = model::closeNavAlternativePreview)
    Box(Modifier.fillMaxSize().systemBarsPadding()) {
        Surface(
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).widthIn(max = 540.dp).fillMaxWidth(),
            shape = shape,
            color = if (expressive) MaterialTheme.colorScheme.surfaceContainerHigh else interfaceSheet,
            border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.18f)),
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(interfaceAccent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.AltRoute, null, tint = interfaceAccentText, modifier = Modifier.size(22.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(kt("Alternative routes", "Alternativní trasy"), fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium, color = primaryText)
                        route.summary?.takeIf(String::isNotBlank)?.let {
                            Text(it, color = secondaryText, fontSize = KType.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = model::closeNavAlternativePreview) {
                        Icon(Icons.Filled.Close, kt("Return to navigation", "Zpět k navigaci"), tint = primaryText)
                    }
                }
                if (alternatives.size > 1) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        alternatives.forEachIndexed { index, alternative ->
                            val selected = route.id == alternative.id
                            Surface(onClick = { model.selectNavAlternative(alternative.id) },
                                selected = selected, shape = RoundedCornerShape(15.dp),
                                color = if (selected) interfaceAccent.copy(alpha = if (dark) 0.18f else 0.12f) else interfaceGround,
                                border = BorderStroke(1.dp, if (selected) interfaceAccent.copy(alpha = 0.55f) else secondaryText.copy(alpha = 0.15f))) {
                                Column(Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                    Text(kt("Route ${index + 1}", "Trasa ${index + 1}"), color = secondaryText, fontSize = KType.caption)
                                    Text(Fmt.duration(alternative.durationSeconds), color = if (selected) interfaceAccentText else primaryText,
                                        fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("${Fmt.duration(route.durationSeconds)} · ${Fmt.distance(route.distanceMeters)}", color = primaryText,
                            fontWeight = FontWeight.SemiBold)
                        delta?.let {
                            val label = when {
                                it < 0 -> kt("${-it} min faster", "O ${-it} min rychlejší")
                                it > 0 -> kt("$it min slower", "O $it min pomalejší")
                                else -> kt("Similar time", "Podobná doba jízdy")
                            }
                            Text(label, color = if (it < 0) interfaceAccentText else secondaryText, fontSize = KType.caption)
                        }
                    }
                    Button(onClick = { model.switchNavRoute(route) }, enabled = nav?.arrived == false) {
                        Text(kt("Use route", "Použít trasu"))
                    }
                }
            }
        }
    }
}

/** Material 3 & theme-aware selectable cards for navigation voice/sound modes. */
@Composable
internal fun VoiceModeCards(
    selected: VoiceMode,
    onSelect: (VoiceMode) -> Unit,
    compact: Boolean = false,
) {
    val dark = LocalDark.current
    val expressive = AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE
    val cardShape = RoundedCornerShape(if (expressive) 20.dp else 16.dp)
    val options = listOf(
        Triple(
            VoiceMode.ALL,
            Icons.AutoMirrored.Rounded.VolumeUp,
            kt("All voice guidance", "Všechna hlášení") to kt("Turn instructions, cameras & alerts", "Pokyny k odbočkám, radary i upozornění"),
        ),
        Triple(
            VoiceMode.ALERTS,
            Icons.Rounded.NotificationsActive,
            kt("Alerts only", "Jen upozornění") to kt("Cameras, police & hazards — no turns", "Jen radary, policie a rizika bez odboček"),
        ),
        Triple(
            VoiceMode.OFF,
            Icons.AutoMirrored.Rounded.VolumeOff,
            kt("Muted", "Ztlumeno") to kt("Silent guidance, visual cards only", "Tichá navigace, jen vizuální karty"),
        ),
    )
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 8.dp)) {
        for ((mode, icon, copy) in options) {
            val active = mode == selected
            val fill = when {
                active && expressive -> MaterialTheme.colorScheme.primaryContainer
                active -> interfaceTonal
                expressive -> MaterialTheme.colorScheme.surfaceContainerHighest
                else -> interfaceSurface
            }
            val border = if (active) {
                BorderStroke(1.5.dp, interfaceAccent)
            } else {
                BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.10f) else secondaryText.copy(alpha = 0.14f))
            }
            val titleInk = when {
                active && expressive -> MaterialTheme.colorScheme.onPrimaryContainer
                active -> interfaceAccentText
                else -> primaryText
            }
            Surface(
                onClick = { onSelect(mode) },
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape,
                color = fill,
                border = border,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = if (compact) 56.dp else 64.dp)
                        .padding(horizontal = 12.dp, vertical = if (compact) 9.dp else 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier
                            .size(if (compact) 38.dp else 42.dp)
                            .clip(CircleShape)
                            .background(if (active) interfaceAccent else interfaceGround),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            icon,
                            null,
                            tint = if (active) interfaceOnAccent else primaryText,
                            modifier = Modifier.size(if (compact) 20.dp else 22.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            copy.first,
                            fontSize = if (compact) 15.sp else 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = titleInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            copy.second,
                            fontSize = KType.caption,
                            color = if (active && expressive) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f) else secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (active) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            null,
                            tint = interfaceAccent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }
        }
    }
}

/** A full-screen sheet with a title and one button on the right (Done or Close), with Material 3 shrink-to-center back motion. */
@Composable
fun TripSheet(title: String, button: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val reduced = AppSettings.reducedMotion
    val progress = remember { androidx.compose.animation.core.Animatable(if (reduced) 0f else 1f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!reduced) {
            progress.animateTo(
                0f,
                androidx.compose.animation.core.tween(240, easing = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)),
            )
        }
    }
    fun dismissAnimated() {
        if (closing) return
        closing = true
        if (reduced) {
            close()
        } else {
            scope.launch {
                progress.animateTo(
                    1f,
                    androidx.compose.animation.core.tween(210, easing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)),
                )
                close()
            }
        }
    }
    fun dismissNow() {
        if (closing) return
        closing = true
        close()
    }
    FullScreenDialog(::dismissNow, dismissOnBack = false) {
        androidx.activity.compose.PredictiveBackHandler(enabled = !closing) { events ->
            try {
                events.collect { event ->
                    progress.snapTo(event.progress.coerceIn(0f, 0.92f))
                }
                dismissAnimated()
            } catch (_: kotlinx.coroutines.CancellationException) {
                scope.launch {
                    progress.animateTo(0f, androidx.compose.animation.core.tween(160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                }
            }
        }
        val sheetShape = remember { RoundedCornerShape(24.dp) }
        Box(Modifier.fillMaxSize().drawBehind {
            val p = progress.value.coerceIn(0f, 1f)
            drawRect(Color.Black, alpha = 0.28f * (1f - p))
        }) {
            Column(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val p = progress.value.coerceIn(0f, 1f)
                        val scale = 1f - 0.16f * p
                        scaleX = scale
                        scaleY = scale
                        alpha = (1f - (p * 1.15f - 0.15f).coerceIn(0f, 1f))
                        if (p > 0.01f) {
                            shape = sheetShape
                            clip = true
                        }
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                    }
                    .background(interfaceGround)
                    .systemBarsPadding(),
            ) {
                Box(Modifier.fillMaxWidth().height(56.dp)) {
                    IconButton(::dismissNow, Modifier.align(Alignment.CenterStart).padding(start = 4.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"), tint = interfaceAccentText)
                    }
                    Text(localizeLabel(title), fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(localizeLabel(button), fontSize = KType.body, fontWeight = FontWeight.SemiBold, color = interfaceAccentText,
                        modifier = Modifier.align(Alignment.CenterEnd)
                            .padding(end = 8.dp).clip(RoundedCornerShape(10.dp)).tap(::dismissNow).padding(horizontal = 10.dp, vertical = 8.dp))
                }
                Column(Modifier.weight(1f).fillMaxWidth(), content = content)
            }
        }
    }
}

@Composable
private fun RowScope.TripAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.weight(1f).heightIn(min = 78.dp).clip(RoundedCornerShape(18.dp)).background(interfaceChip).tap(onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
        Icon(icon, null, tint = primaryText, modifier = Modifier.size(26.dp))
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
    }
}

object Banner {
    /** "At the end of the road, turn left onto Burgess Road" is "At the end of the road, turn left" and "Burgess Road". */
    fun split(text: String): Pair<String, String>? {
        if (text.length <= 26) return null
        for (word in listOf(" onto ", " towards ", " toward ", " směrem na ", " směr ", " na ")) {
            val i = text.lastIndexOf(word)
            if (i < 0) continue
            val place = text.substring(i + word.length).trim()
            val action = if (word == " onto " || word == " směrem na " || word == " směr " || word == " na ") {
                text.substring(0, i).trim()
            } else {
                text.substring(0, i + word.length).trim()
            }
            if (place.isEmpty() || action.length < 4) continue
            return action to place
        }
        return null
    }

    /** "6th exit" for a roundabout (the picture says the rest), else the instruction. */
    fun headline(m: Maneuver?): String {
        m ?: return kt("Follow the route", "Pokračujte po trase")
        val n = m.exit
        if (m.type == ManeuverType.ROUNDABOUT && n != null) return kt("${ordinal(n)} exit", "$n. výjezd")
        if (czechUi) return m.czechInstruction()
        return SpokenText.forScreen(m.instruction)
    }

    fun ordinal(n: Int): String {
        if (n % 100 in 11..13) return "${n}th"
        return when (n % 10) { 1 -> "${n}st"; 2 -> "${n}nd"; 3 -> "${n}rd"; else -> "${n}th" }
    }
}

@Composable
private fun DrivingTurns(
    nav: Navigator, compact: Boolean, previewing: Boolean,
    requested: Maneuver?, onTurn: (Maneuver?) -> Unit, onSteps: () -> Unit,
) {
    val next = nav.progress?.nextIndex ?: 0
    val upcoming = remember(nav.route.maneuvers, next) {
        nav.route.maneuvers.drop(next + 1).filter { !it.silent && !it.leavesRoundabout }
    }
    val liveOnTurn by rememberUpdatedState(onTurn)
    // Key ONLY by route.id so advancing to the next maneuver updates the banner in-place
    // instead of tearing down and re-inflating HorizontalPager + LaneStrip + RoundaboutDiagram.
    key(nav.route.id) {
        val pager = rememberPagerState { 1 + upcoming.size }
        var firstSettledPage by remember { mutableStateOf(true) }
        LaunchedEffect(next) {
            if (!previewing && pager.currentPage != 0) pager.scrollToPage(0)
        }
        LaunchedEffect(requested) {
            if (requested != null) {
                val index = upcoming.indexOfFirst { it.alongMeters == requested.alongMeters && it.type == requested.type }
                if (index >= 0) pager.scrollToPage(index + 1)
            }
        }
        LaunchedEffect(pager.settledPage) {
            val ignoreInitial = firstSettledPage && pager.settledPage == 0
            firstSettledPage = false
            if (!ignoreInitial) liveOnTurn(upcoming.getOrNull(pager.settledPage - 1))
        }
        LaunchedEffect(nav.following) {
            if (nav.following && previewing && pager.currentPage != 0) pager.scrollToPage(0)
        }
        HorizontalPager(pager, Modifier.widthIn(max = 452.dp).fillMaxWidth(),
            userScrollEnabled = upcoming.isNotEmpty(), verticalAlignment = Alignment.Top) { page ->
            val turn = upcoming.getOrNull(page - 1) ?: requested?.takeIf { !nav.following && page == 0 }
            val distance = nav.progress?.let { progress ->
                turn?.let { (it.alongMeters - progress.alongMeters).coerceAtLeast(0.0) } ?: progress.distanceToNext
            }
            val along = nav.progress?.alongMeters
            val approach = if (page == 0 && turn == null && along != null && !nav.arrived && nav.progress?.offRoute == false) {
                val next = nav.nextManeuver
                val approaches = nav.effectiveLaneApproaches
                if (next != null && NavigationDrawing.isExitApproach(next)) {
                    NavigationDrawing.exitLanes(next, approaches)?.takeIf {
                        it.alongMeters > along + 5 && it.alongMeters <= along + 750
                    }
                } else approaches.firstOrNull {
                    it.alongMeters > along + 2 && it.alongMeters <= along + 380 &&
                        it.alongMeters <= (next?.alongMeters ?: Double.POSITIVE_INFINITY) + 15.0 &&
                        (next == null || it.alongMeters < next.alongMeters - 35 ||
                            (next.type != ManeuverType.ROUNDABOUT && (next.lanes.size < 2 || next.lanes.none { lane -> lane.valid })))
                }
            } else null
            DrivingBanner(turn ?: nav.nextManeuver, distance, nav.thenManeuver.takeIf { page == 0 },
                compact, preview = page > 0, onSteps = onSteps, laneApproach = approach,
                approachDistance = if (approach != null && along != null) approach.alongMeters - along else null)
        }
    }
}

@Composable
internal fun GuidanceStylePreview() {
    var previewApproach by remember { mutableStateOf(false) }
    val exampleSign = remember(czechUi) {
        Maneuver(
            ManeuverType.RAMP_RIGHT,
            kt("Take exit 272 toward Brno, Prostějov", "Sjeďte výjezdem 272 směr Brno, Prostějov"),
            LatLng(49.59, 17.25),
            0.0,
            340.0,
            road = "Olomoucká",
            lanes = listOf(
                Lane(listOf("straight"), false),
                Lane(listOf("straight"), false),
                Lane(listOf("straight", "slight right"), true),
                Lane(listOf("slight right"), true),
            ),
            signDestination = "Brno, Prostějov",
            signRefs = listOf("D35", "E462"),
            exitCode = "272",
        )
    }
    val farTurn = remember(czechUi) {
        Maneuver(
            ManeuverType.TURN_RIGHT,
            kt("Turn right onto Třída Svobody", "Odbočte vpravo na Třída Svobody"),
            LatLng(49.59, 17.25),
            2100.0,
            2100.0,
            road = "Třída Svobody",
        )
    }
    val intersectionApproach = remember(czechUi) {
        LaneApproach(
            180.0,
            listOf(
                Lane(listOf("left"), false),
                Lane(listOf("straight"), true),
                Lane(listOf("straight"), true),
                Lane(listOf("right"), false),
            ),
        )
    }
    val following = remember(czechUi) {
        exampleSign.copy(
            type = ManeuverType.TURN_LEFT,
            instruction = kt("Turn left", "Odbočte vlevo"),
            road = "Pražská",
            lanes = emptyList(),
            signDestination = null,
            signRefs = emptyList(),
            exitCode = null,
        )
    }
    SettingsGroup(kt("Guidance card studio", "Vzhled navigačních pokynů"), searchAnchor = "Guidance card style") {
        var studioTab by rememberSaveable { mutableIntStateOf(0) }
        val cardStyle = AppSettings.guidanceCardStyle
        val laneStyle = AppSettings.laneArrowStyle
        val arrowStyle = AppSettings.turnArrowStyle

        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Live preview pinned at top so every style tap gives immediate feedback.
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))) {
                RenderedMapPreview(mapPalette(LocalDark.current), LocalDark.current, Modifier.matchParentSize())
                Box(Modifier.fillMaxWidth().padding(8.dp)) {
                    if (previewApproach) {
                        DrivingBanner(
                            farTurn, 2100.0, null, compact = false, preview = false, onSteps = null,
                            laneApproach = intersectionApproach, approachDistance = 180.0, forcePromoteLanes = true,
                        )
                    } else {
                        DrivingBanner(exampleSign, 220.0, following, compact = false, preview = false, onSteps = null)
                    }
                }
            }

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(tripCorners())).background(tripPanel()).padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Close, null, tint = tripInk())
                Text("14:28   ·   18 min   ·   12 km", Modifier.weight(1f), color = tripInk(), fontWeight = FontWeight.Bold)
                Icon(Icons.Filled.Pause, null, tint = tripInk())
                Icon(Icons.AutoMirrored.Filled.List, null, tint = tripInk())
            }
            // Clearly labeled preview-scenario switcher (not a setting).
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        kt("Preview:", "Ukázka:"),
                        color = secondaryText,
                        fontSize = KType.caption2,
                        fontWeight = FontWeight.SemiBold,
                    )
                    listOf(
                        false to kt("Highway exit", "Výjezd a pruhy"),
                        true to kt("Upcoming lanes", "Řazení v pruzích"),
                    ).forEach { (isApproach, title) ->
                        val active = previewApproach == isApproach
                        Surface(
                            color = if (active) interfaceHighlight else interfaceGround,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, if (active) interfaceAccent.copy(alpha = 0.55f) else Color.Transparent),
                            modifier = Modifier.weight(1f).clip(CircleShape).clickable { previewApproach = isApproach },
                        ) {
                            Text(
                                title,
                                color = if (active) interfaceAccentText else secondaryText,
                                fontSize = KType.caption2,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Text(
                    kt("Switches the preview example only — does not change settings.", "Přepíná jen ukázku náhledu — nemění žádné nastavení."),
                    color = secondaryText.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }

            // Sleek 3-tab studio bar replacing 3 stacked scrolling chip rows.
            val tabs = listOf(
                Triple(0, kt("Card", "Karta"), Icons.Filled.ViewAgenda),
                Triple(1, kt("Lanes", "Pruhy"), Icons.AutoMirrored.Filled.AltRoute),
                Triple(2, kt("Arrow", "Šipka"), Icons.Filled.TurnRight),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(interfaceGround)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEach { (idx, label, icon) ->
                    val active = studioTab == idx
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) interfaceSurface else Color.Transparent)
                            .then(if (active) Modifier.border(1.dp, interfaceAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { studioTab = idx }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = if (active) interfaceAccentText else secondaryText, modifier = Modifier.size(16.dp))
                        Text(
                            label,
                            color = if (active) interfaceAccentText else secondaryText,
                            fontSize = KType.caption,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            when (studioTab) {
                0 -> {
                    val items = GuidanceCardStyle.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { style ->
                                    val selected = cardStyle == style
                                    val subtitle = when (style) {
                                        GuidanceCardStyle.HORIZON_ROAD -> kt("Green sign + 3D road", "Zelená cedule + 3D silnice")
                                        GuidanceCardStyle.HORIZON -> kt("Floating split card", "Plovoucí dělená karta")
                                        GuidanceCardStyle.INK -> kt("Solid accent, high contrast", "Výrazná barva, vysoký kontrast")
                                        GuidanceCardStyle.AIR -> kt("Light outline, rounded corners", "Jemný obrys, oblé rohy")
                                        GuidanceCardStyle.CLASSIC -> kt("Balanced Material 3", "Vyvážený Material 3")
                                        GuidanceCardStyle.VELA -> kt("Large bold distance", "Velká výrazná vzdálenost")
                                        GuidanceCardStyle.BOLD -> kt("High contrast accent", "Vysoký kontrast a akcent")
                                        GuidanceCardStyle.COMPACT -> kt("Slim single strip", "Úzký kompaktní pruh")
                                        GuidanceCardStyle.GLASS -> kt("Translucent frosted", "Průsvitné sklo")
                                    }
                                    StudioStyleTile(
                                        title = style.displayName,
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            AppSettings.guidanceCardStyle = style
                                            if (style == GuidanceCardStyle.HORIZON_ROAD) {
                                                AppSettings.laneArrowStyle = LaneArrowStyle.PERSPECTIVE
                                            }
                                        },
                                    ) {
                                        CardStyleMiniPreview(style)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                1 -> {
                    val items = LaneArrowStyle.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { style ->
                                    val selected = laneStyle == style
                                    val subtitle = when (style) {
                                        LaneArrowStyle.PERSPECTIVE -> kt("3D asphalt perspective", "3D asfalt v perspektivě")
                                        LaneArrowStyle.HORIZON -> kt("Dark capsule strip", "Tmavá kapsle")
                                        LaneArrowStyle.HIGHWAY -> kt("Blue motorway sign", "Modrá dálniční cedule")
                                        LaneArrowStyle.M3_TONAL -> kt("Soft tinted tiles", "Jemné tónované dlaždice")
                                        LaneArrowStyle.STANDARD -> kt("Classic outlined box", "Klasický rámeček")
                                        LaneArrowStyle.MINIMAL -> kt("Clean bare arrows", "Čisté šipky bez pozadí")
                                    }
                                    StudioStyleTile(
                                        title = style.displayName,
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = { previewApproach = true; AppSettings.laneArrowStyle = style },
                                    ) {
                                        LaneStyleMiniPreview(style)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                else -> {
                    val items = TurnArrowStyle.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { style ->
                                    val selected = arrowStyle == style
                                    val subtitle = when (style) {
                                        TurnArrowStyle.STANDARD -> kt("Balanced tile size", "Vyvážená velikost")
                                        TurnArrowStyle.VELA_LARGE -> kt("Larger accented box", "Větší zvýrazněný blok")
                                        TurnArrowStyle.VELA_HUGE -> kt("Extra large arrow", "Extra velká šipka")
                                        TurnArrowStyle.M3_PILL -> kt("Rounded accent pill", "Zaoblená barevná pilulka")
                                        TurnArrowStyle.MINIMAL -> kt("No background box", "Bez podkladového boxu")
                                    }
                                    StudioStyleTile(
                                        title = style.displayName,
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = { previewApproach = false; AppSettings.turnArrowStyle = style },
                                    ) {
                                        TurnArrowMiniPreview(style)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioStyleTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    thumbnail: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (selected) interfaceHighlight else interfaceGround
    val borderColor = if (selected) interfaceAccent else secondaryText.copy(alpha = 0.14f)
    Column(
        modifier
            .clip(shape)
            .background(bg)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            thumbnail()
            if (selected) {
                Icon(Icons.Filled.CheckCircle, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                color = if (selected) interfaceAccentText else primaryText,
                fontSize = KType.caption,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = secondaryText,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CardStyleMiniPreview(style: GuidanceCardStyle) {
    val accent = interfaceAccent
    val surface = interfaceSurface
    val chip = interfaceChip
    Box(Modifier.size(44.dp, 28.dp)) {
        when (style) {
            GuidanceCardStyle.HORIZON_ROAD -> {
                Column(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Color(0xFF287447))) {
                    Box(Modifier.fillMaxWidth().height(9.dp))
                    Box(Modifier.fillMaxWidth().weight(1f).background(Color(0xFF132026))) {
                        Box(Modifier.fillMaxHeight().width(15.dp).padding(start = 5.dp).background(Color(0xFF3EA88A).copy(alpha = 0.78f)))
                    }
                    Box(Modifier.fillMaxWidth().height(4.dp).background(Color(0xFF287447)))
                }
            }
            GuidanceCardStyle.HORIZON -> {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(6.dp)).background(surface).border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp)))
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(chip))
                }
            }
            GuidanceCardStyle.COMPACT -> {
                Box(Modifier.align(Alignment.Center).fillMaxWidth().height(13.dp).clip(RoundedCornerShape(5.dp)).background(surface).border(1.dp, secondaryText.copy(alpha = 0.3f), RoundedCornerShape(5.dp)))
            }
            GuidanceCardStyle.GLASS -> {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp)).background(surface.copy(alpha = 0.55f)).border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(7.dp)))
            }
            GuidanceCardStyle.BOLD -> {
                Row(Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp)).background(chip).border(1.3.dp, accent, RoundedCornerShape(7.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.55f)))
                }
            }
            GuidanceCardStyle.VELA -> {
                Row(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(surface).border(1.2.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(chip))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.7f)))
                        Box(Modifier.fillMaxWidth(0.65f).height(3.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.5f)))
                    }
                }
            }
            GuidanceCardStyle.INK, GuidanceCardStyle.AIR -> {
                val ink = style == GuidanceCardStyle.INK
                val shape = RoundedCornerShape(if (ink) 3.dp else 12.dp)
                val fg = if (ink) interfaceOnAccent else interfaceAccentText
                Row(Modifier.fillMaxSize().clip(shape).background(if (ink) interfaceAccent else interfaceSurface)
                    .border(1.dp, interfaceAccent.copy(alpha = .45f), shape).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(13.dp).clip(shape).background(fg))
                    Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(fg))
                }
            }
            GuidanceCardStyle.CLASSIC -> {
                Row(Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp)).background(surface).border(1.dp, secondaryText.copy(alpha = 0.28f), RoundedCornerShape(7.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(13.dp).clip(RoundedCornerShape(4.dp)).background(chip))
                    Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.5f)))
                }
            }
        }
    }
}

@Composable
private fun LaneStyleMiniPreview(style: LaneArrowStyle) {
    val accent = interfaceAccent
    Box(Modifier.size(44.dp, 26.dp), contentAlignment = Alignment.Center) {
        when (style) {
            LaneArrowStyle.PERSPECTIVE -> {
                Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Color(0xFF132026))) {
                    val w = size.width; val h = size.height
                    val leftLane = Path().apply {
                        moveTo(w * 0.16f, h * 0.14f); lineTo(w * 0.48f, h * 0.14f)
                        lineTo(w * 0.44f, h * 0.88f); lineTo(w * 0.08f, h * 0.88f); close()
                    }
                    drawPath(leftLane, Color(0xFF3EA88A))
                    drawLine(Color.White, Offset(w * 0.16f, h * 0.14f), Offset(w * 0.08f, h * 0.88f), strokeWidth = 1.6.dp.toPx())
                    drawLine(Color.White, Offset(w * 0.84f, h * 0.14f), Offset(w * 0.92f, h * 0.88f), strokeWidth = 1.6.dp.toPx())
                    drawLine(
                        Color.White.copy(alpha = 0.85f),
                        Offset(w * 0.50f, h * 0.14f),
                        Offset(w * 0.50f, h * 0.88f),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx())),
                    )
                }
            }
            LaneArrowStyle.HORIZON -> {
                Row(
                    Modifier.fillMaxSize().clip(RoundedCornerShape(7.dp)).background(Color(0xFF171C24)).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Icon(Icons.Filled.ArrowUpward, null, tint = Color.White.copy(alpha = 0.35f), modifier = Modifier.size(11.dp))
                }
            }
            LaneArrowStyle.HIGHWAY -> {
                Row(
                    Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Color(0xFF0B57D0)).border(1.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Icon(Icons.Filled.ArrowUpward, null, tint = Color.White.copy(alpha = 0.38f), modifier = Modifier.size(11.dp))
                }
            }
            LaneArrowStyle.M3_TONAL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp).clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = 0.24f)).border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.ArrowUpward, null, tint = interfaceAccentText, modifier = Modifier.size(12.dp))
                    }
                    Icon(Icons.Filled.ArrowUpward, null, tint = secondaryText.copy(alpha = 0.45f), modifier = Modifier.size(11.dp))
                }
            }
            LaneArrowStyle.MINIMAL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ArrowUpward, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                    Icon(Icons.Filled.ArrowUpward, null, tint = secondaryText.copy(alpha = 0.35f), modifier = Modifier.size(12.dp))
                }
            }
            LaneArrowStyle.STANDARD -> {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(interfaceChip).border(1.dp, primaryText.copy(alpha = 0.55f), RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.ArrowUpward, null, tint = primaryText, modifier = Modifier.size(12.dp))
                    }
                    Icon(Icons.Filled.ArrowUpward, null, tint = secondaryText.copy(alpha = 0.45f), modifier = Modifier.size(11.dp))
                }
            }
        }
    }
}

@Composable
private fun TurnArrowMiniPreview(style: TurnArrowStyle) {
    val accent = interfaceAccent
    val boxSize = when (style) {
        TurnArrowStyle.VELA_HUGE -> 28.dp
        TurnArrowStyle.VELA_LARGE -> 25.dp
        TurnArrowStyle.M3_PILL -> 24.dp
        TurnArrowStyle.STANDARD -> 23.dp
        TurnArrowStyle.MINIMAL -> 22.dp
    }
    val bg = when (style) {
        TurnArrowStyle.M3_PILL, TurnArrowStyle.VELA_LARGE -> accent
        TurnArrowStyle.MINIMAL -> Color.Transparent
        else -> interfaceChip
    }
    val tint = when (style) {
        TurnArrowStyle.M3_PILL, TurnArrowStyle.VELA_LARGE -> guidanceInk(accent)
        TurnArrowStyle.MINIMAL -> interfaceAccentText
        else -> primaryText
    }
    Box(
        Modifier.size(boxSize).clip(RoundedCornerShape(if (style == TurnArrowStyle.M3_PILL) 10.dp else 7.dp)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.TurnRight, null, tint = tint, modifier = Modifier.size(boxSize * 0.76f))
    }
}

@Composable
internal fun DrivingBanner(
    maneuver: Maneuver?, distance: Double?, then: Maneuver?, compact: Boolean, preview: Boolean, onSteps: (() -> Unit)?,
    laneApproach: LaneApproach? = null, approachDistance: Double? = null, forcePromoteLanes: Boolean = false,
) {
    val leftTraffic = maneuver?.let { Geo.drivesOnLeft(it.location) } ?: false
    val headline = Banner.headline(maneuver)
    val parts = Banner.split(headline)
    val signDest = maneuver?.signDestination?.takeIf(String::isNotBlank)
    val rawRoad = signDest ?: parts?.second ?: maneuver?.road?.takeIf { it.isNotBlank() && it != headline }
    val rawInstruction = parts?.first ?: headline
    val refs = remember(maneuver?.signRefs, maneuver?.instruction, maneuver?.road) {
        val explicit = maneuver?.signRefs.orEmpty().distinct()
        val parsed = RoadRefs.find(listOfNotNull(maneuver?.instruction, maneuver?.road).joinToString(" "))
        (explicit + parsed).distinct().take(3)
    }
    val road = remember(rawRoad, refs) {
        if (refs.isEmpty()) rawRoad else stripDisplayedRoadRefs(rawRoad, refs)
    }
    val instruction = remember(rawInstruction, refs) {
        if (refs.isEmpty()) rawInstruction else stripDisplayedRoadRefs(rawInstruction, refs) ?: rawInstruction
    }
    val numberedCircle = maneuver?.type == ManeuverType.ROUNDABOUT && maneuver.exit != null
    val mainLabel = if (numberedCircle) headline else road ?: instruction
    val exitCode = maneuver?.exitCode?.takeIf(String::isNotBlank)
    val lanes = laneApproach?.let { LaneGuide.named(it.lanes, allowAllValid = true) }
        ?: if (maneuver != null && (preview || distance != null && distance < 1_500)) {
            LaneGuide.named(maneuver.lanes, allowAllValid = true) ?: LaneGuide.lanes(maneuver, leftTraffic)
        } else null
    val separateApproach = laneApproach != null && (maneuver == null || laneApproach.alongMeters < maneuver.alongMeters - 35.0)
    val promoteLanes = (forcePromoteLanes || (AppSettings.focusApproachLanes && !preview && (distance == null || distance > 450.0))) &&
        laneApproach != null && lanes != null && lanes.first.isNotEmpty() && approachDistance != null && approachDistance <= 350.0
    val farAway = !preview && distance != null && distance > 3_200 && maneuver?.type != ManeuverType.ARRIVE
    val style = AppSettings.guidanceCardStyle
    val arrowStyle = AppSettings.turnArrowStyle
    val small = compact || farAway
    val slim = style == GuidanceCardStyle.COMPACT
    val vela = style == GuidanceCardStyle.VELA
    val bold = style == GuidanceCardStyle.BOLD
    val horizon = style == GuidanceCardStyle.HORIZON
    val horizonRoad = style == GuidanceCardStyle.HORIZON_ROAD
    val ink = style == GuidanceCardStyle.INK
    val air = style == GuidanceCardStyle.AIR
    val glass = style == GuidanceCardStyle.GLASS
    val dark = LocalDark.current
    val usePerspectiveLanes = AppSettings.laneArrowStyle == LaneArrowStyle.PERSPECTIVE
    val shape = RoundedCornerShape(if (ink) 10.dp else if (air) 28.dp else if (slim) 16.dp else if (horizon) 24.dp else if (horizonRoad) 20.dp else if (vela) 18.dp else 22.dp)
    val horizonGreen = if (dark) Color(0xFF23663E) else Color(0xFF2D7B4A)
    val horizonAsphalt = Color(0xFF132026)
    val drivePanel = when {
        ink -> interfaceAccent
        air -> interfaceSurface
        horizonRoad -> horizonGreen
        glass -> interfaceSheet.copy(alpha = 0.78f)
        bold -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> interfaceSheet
    }
    val drivePanelInset = when {
        horizonRoad -> horizonAsphalt
        glass -> interfaceChip.copy(alpha = 0.82f)
        else -> interfaceChip
    }
    val drivePanelAccent = if (ink) interfaceOnAccent else if (horizonRoad) Color.White else interfaceAccentText
    val driveInk = if (ink) interfaceOnAccent else if (horizonRoad) Color.White else primaryText
    val insetInk = if (horizonRoad) Color.White.copy(alpha = 0.94f) else guidanceInk(drivePanelInset)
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
        ink -> BorderStroke(1.dp, interfaceOnAccent.copy(alpha = .26f))
        air -> BorderStroke(1.dp, interfaceAccent.copy(alpha = .40f))
        horizonRoad -> BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
        bold || vela -> BorderStroke(1.2.dp, drivePanelAccent.copy(alpha = if (vela) 0.42f else 0.56f))
        horizon -> BorderStroke(1.dp, drivePanelAccent.copy(alpha = 0.30f))
        glass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.24f))
        else -> BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
    }

    AnimatedContent(promoteLanes, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) }, label = "laneFocus") { laneFocused ->
        if (laneFocused && laneApproach != null && lanes != null && approachDistance != null) {
            val laneAdvice = remember(lanes.first, czechUi) {
                LaneGuide.bannerAdvice(lanes.first, czechUi).ifBlank { lanes.second }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (horizon) 6.dp else 0.dp)) {
                Column(
                    Modifier.fillMaxWidth().clip(shape).background(drivePanel).border(cardBorder, shape)
                        .then(if (onSteps != null) Modifier.clickable(onClickLabel = localizeLabel("Show route steps"), onClick = onSteps) else Modifier),
                ) {
                    if (horizonRoad) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                maneuverIcon(maneuver?.type ?: ManeuverType.STRAIGHT),
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(if (compact) 34.dp else 44.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    Fmt.distance(approachDistance),
                                    color = Color.White,
                                    fontSize = if (compact) 24.sp else 32.sp,
                                    lineHeight = if (compact) 27.sp else 35.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                )
                                Text(
                                    mainLabel,
                                    color = Color.White.copy(alpha = 0.90f),
                                    fontSize = if (compact) 14.sp else 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (usePerspectiveLanes) {
                            PerspectiveLanePanel(
                                lanes.first,
                                ManeuverType.STRAIGHT,
                                null,
                                compact = compact,
                                edgeToEdge = true,
                                highwayGreenHighlight = true,
                            )
                        } else {
                            Box(
                                Modifier.fillMaxWidth().background(horizonAsphalt).padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                LaneStrip(
                                    lanes.first,
                                    ManeuverType.STRAIGHT,
                                    null,
                                    tileSize = if (compact) 38.dp else 46.dp,
                                    background = horizonAsphalt,
                                )
                            }
                        }
                        val progress = (1 - approachDistance / 350.0).toFloat().coerceIn(0.15f, 1f)
                        Box(
                            Modifier.fillMaxWidth().background(horizonGreen).padding(horizontal = 16.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f))) {
                                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(Color.White))
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Surface(color = interfaceAccent.copy(alpha = 0.16f), shape = RoundedCornerShape(9.dp)) {
                                        Text(
                                            Fmt.distance(approachDistance),
                                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            color = drivePanelAccent,
                                            fontSize = if (compact) 18.sp else 22.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        )
                                    }
                                    Text(
                                        laneAdvice,
                                        color = driveInk,
                                        fontSize = if (compact) 14.sp else 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (usePerspectiveLanes) {
                                    PerspectiveLanePanel(
                                        lanes.first,
                                        ManeuverType.STRAIGHT,
                                        null,
                                        compact = compact,
                                        edgeToEdge = false,
                                        showAdvice = false,
                                    )
                                } else {
                                    LaneStrip(
                                        lanes.first,
                                        ManeuverType.STRAIGHT,
                                        null,
                                        tileSize = if (compact) 40.dp else 48.dp,
                                        background = drivePanel,
                                    )
                                }
                            }
                        }
                        if (!horizon && maneuver != null && distance != null) {
                            Row(
                                Modifier.fillMaxWidth().background(drivePanelInset).padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(maneuverIcon(maneuver.type), null, tint = insetInk, modifier = Modifier.size(18.dp))
                                Text(
                                    "${Fmt.distance(distance)} · ${mainLabel}",
                                    color = insetInk,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (horizon && maneuver != null && distance != null) {
                    val amoledDark = LocalDark.current && AppSettings.amoledDark
                    val splitBg = if (amoledDark) Color.Black else drivePanelInset
                    val splitInk = guidanceInk(splitBg)
                    val splitBorder = Color.White.copy(alpha = if (amoledDark) 0.22f else 0.14f)
                    Surface(color = splitBg, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, splitBorder)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(maneuverIcon(maneuver.type), null, tint = splitInk, modifier = Modifier.size(18.dp))
                            Text(
                                "${Fmt.distance(distance)} · ${mainLabel}",
                                color = splitInk,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            return@AnimatedContent
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (horizon) 6.dp else 0.dp)) {
            Column(
                Modifier.fillMaxWidth().clip(shape).background(drivePanel)
                    .border(cardBorder, shape)
                    .then(if (onSteps != null) Modifier.clickable(onClickLabel = localizeLabel("Show route steps"), onClick = onSteps) else Modifier),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (small || slim) 7.dp else 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (slim) 10.dp else 13.dp),
                ) {
                    val size = when (arrowStyle) {
                        TurnArrowStyle.VELA_HUGE -> if (slim) 66.dp else if (small) 70.dp else 98.dp
                        TurnArrowStyle.VELA_LARGE -> if (slim) 58.dp else if (small) 64.dp else 86.dp
                        TurnArrowStyle.M3_PILL -> if (slim) 52.dp else if (small) 58.dp else 78.dp
                        TurnArrowStyle.MINIMAL -> if (slim) 44.dp else if (small) 50.dp else 66.dp
                        TurnArrowStyle.STANDARD -> when {
                            slim -> 47.dp
                            small -> 55.dp
                            bold || vela -> 80.dp
                            else -> 74.dp
                        }
                    }
                    val iconFraction = when (arrowStyle) {
                        TurnArrowStyle.VELA_HUGE -> 0.88f
                        TurnArrowStyle.VELA_LARGE -> 0.83f
                        TurnArrowStyle.MINIMAL -> 0.86f
                        TurnArrowStyle.M3_PILL -> 0.74f
                        TurnArrowStyle.STANDARD -> if (bold || vela) 0.78f else 0.72f
                    }
                    val arrowShape = RoundedCornerShape(
                        when (arrowStyle) {
                            TurnArrowStyle.M3_PILL -> 22.dp
                            TurnArrowStyle.VELA_HUGE, TurnArrowStyle.VELA_LARGE -> 18.dp
                            else -> if (bold || horizon || vela) 18.dp else 14.dp
                        },
                    )
                    Box(
                        Modifier.size(size).background(iconBackground, arrowShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        val ink = iconInk
                        if (maneuver?.type == ManeuverType.ROUNDABOUT && maneuver.exit != null) {
                            RoundaboutDiagram(maneuver.roundabout, maneuver.exit, leftTraffic, Modifier.size(size - 5.dp),
                                inkColor = ink, routeColor = ink)
                        } else {
                            Icon(maneuverIcon(maneuver?.type ?: ManeuverType.STRAIGHT), null, tint = ink, modifier = Modifier.size(size * iconFraction))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (preview) Text(localizeLabel("Upcoming turn"), color = driveInk, fontSize = 12.sp, maxLines = 1)
                        val primaryLabel = mainLabel.takeIf { it.isNotBlank() }
                        val secondaryText = if (numberedCircle) road else if (road != null && (!small || maneuver?.type == ManeuverType.ROUNDABOUT || signDest != null)) {
                            val cleanStreet = stripDisplayedRoadRefs(maneuver?.road, refs)
                            if (signDest != null && !cleanStreet.isNullOrBlank() && cleanStreet != signDest) {
                                "$instruction · $cleanStreet"
                            } else instruction.takeIf { it.isNotBlank() && it != road }
                        } else null
                        if (slim) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    distance?.let {
                                        Text(Fmt.distance(it), color = driveInk, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1, modifier = Modifier.widthIn(max = 110.dp), overflow = TextOverflow.Ellipsis)
                                    }
                                    if (refs.isNotEmpty() && primaryLabel == null) {
                                        refs.take(2).forEach { RoadShield(it) }
                                    } else if (primaryLabel != null) {
                                        Text(primaryLabel, color = driveInk, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                                if (refs.isNotEmpty() && primaryLabel != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { refs.take(2).forEach { RoadShield(it) } }
                                }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (distance != null) {
                                    Text(
                                        Fmt.distance(distance),
                                        color = driveInk,
                                        fontSize = if (small) 26.sp else if (vela) 37.sp else 35.sp,
                                        lineHeight = if (small) 29.sp else 39.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                    )
                                }
                                if (exitCode != null) {
                                    Surface(color = interfaceAccent, shape = RoundedCornerShape(7.dp)) {
                                        Text(
                                            kt("EXIT $exitCode", "VÝJEZD $exitCode"),
                                            Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            color = interfaceOnAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            if (refs.isNotEmpty()) {
                                Row(Modifier.padding(top = 1.dp, bottom = 1.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    refs.take(3).forEach { RoadShield(it) }
                                }
                            }
                            if (primaryLabel != null) {
                                Text(
                                    primaryLabel,
                                    color = driveInk,
                                    fontSize = if (small) 16.sp else if (vela) 20.sp else 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!secondaryText.isNullOrBlank()) {
                                Text(secondaryText, color = driveInk.copy(alpha = 0.84f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (bold && !farAway && then != null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(43.dp).background(drivePanelInset, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                                Icon(maneuverIcon(then.type), null, tint = insetInk, modifier = Modifier.size(24.dp))
                            }
                            Text(localizeLabel("Then"), color = driveInk, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                if (!horizon && lanes != null && maneuver != null) {
                    val turn = if (separateApproach) ManeuverType.STRAIGHT else maneuver.type
                    val exit = if (!separateApproach) maneuver.roundabout?.let { it.exits.getOrNull(it.taken) } else null
                    if (lanes.first.isNotEmpty() && usePerspectiveLanes) {
                        if (horizonRoad) {
                            PerspectiveLanePanel(
                                lanes.first,
                                turn,
                                exit,
                                compact = compact || slim,
                                edgeToEdge = true,
                                highwayGreenHighlight = true,
                            )
                        } else {
                            Box(Modifier.fillMaxWidth().background(drivePanelInset).padding(horizontal = 10.dp, vertical = 6.dp)) {
                                PerspectiveLanePanel(
                                    lanes.first,
                                    turn,
                                    exit,
                                    compact = compact || slim,
                                    edgeToEdge = false,
                                )
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().background(drivePanelInset).padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (lanes.first.isNotEmpty()) {
                                LaneStrip(lanes.first, turn, exit, tileSize = if (compact || slim) 33.dp else 40.dp, background = drivePanelInset)
                            } else {
                                LaneHintText(lanes.second, insetInk)
                            }
                            if (approachDistance != null) Text(Fmt.distance(approachDistance), color = insetInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (!horizon && !horizonRoad && !farAway && then != null && !bold) {
                    Row(
                        Modifier.fillMaxWidth().background(drivePanelInset).padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(maneuverIcon(then.type), null, tint = insetInk, modifier = Modifier.size(19.dp))
                        Text(localizeLabel("Then"), color = insetInk, fontSize = 13.sp)
                        Text(Banner.headline(then), color = insetInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (horizonRoad) {
                    val showProgress = !preview && distance != null && distance < 450 && maneuver?.type != ManeuverType.ARRIVE
                    val progress = if (showProgress) (1 - distance!! / 450).toFloat().coerceIn(0.08f, 1f) else 0f
                    Box(
                        Modifier.fillMaxWidth().background(horizonGreen).padding(horizontal = 16.dp, vertical = if (showProgress) 5.dp else 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (showProgress) {
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f))) {
                                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(Color.White))
                            }
                        }
                    }
                } else if (!preview && distance != null && distance < 450 && maneuver?.type != ManeuverType.ARRIVE) {
                    val progress = (1 - distance / 450).toFloat().coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(3.dp).background(drivePanelInset)) {
                        Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(drivePanelAccent))
                    }
                }
            }
            if (horizonRoad && !farAway && then != null && lanes == null) {
                Surface(
                    color = horizonAsphalt,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.padding(top = 5.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(maneuverIcon(then.type), null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(18.dp))
                        Text(localizeLabel("Then"), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
                        Text(Banner.headline(then), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (horizon && ((lanes != null && maneuver != null) || (!farAway && then != null))) {
                val amoledDark = LocalDark.current && AppSettings.amoledDark
                val laneStyle = AppSettings.laneArrowStyle
                val showingLanes = lanes != null && maneuver != null
                val (splitBg, splitBorder) = if (showingLanes) {
                    when (laneStyle) {
                        LaneArrowStyle.STANDARD, LaneArrowStyle.MINIMAL ->
                            (if (amoledDark) Color.Black else drivePanelInset) to Color.White.copy(alpha = if (amoledDark) 0.22f else 0.16f)
                        LaneArrowStyle.M3_TONAL ->
                            (if (amoledDark) interfaceAccent.copy(alpha = 0.18f).compositeOver(Color.Black)
                            else interfaceAccent.copy(alpha = 0.20f).compositeOver(drivePanel)) to interfaceAccent.copy(alpha = 0.45f)
                        LaneArrowStyle.HORIZON ->
                            (if (amoledDark) Color.Black else if (LocalDark.current) Color(0xFF151920) else Color(0xFF1E242E)) to
                                Color.White.copy(alpha = if (amoledDark) 0.22f else 0.16f)
                        LaneArrowStyle.HIGHWAY ->
                            Color(0xFF0B57D0) to Color.White.copy(alpha = 0.85f)
                        LaneArrowStyle.PERSPECTIVE ->
                            (if (amoledDark) Color.Black else Color(0xFF132026)) to Color.White.copy(alpha = if (amoledDark) 0.22f else 0.16f)
                    }
                } else {
                    (if (amoledDark) Color.Black else drivePanelInset) to Color.White.copy(alpha = if (amoledDark) 0.22f else 0.16f)
                }
                val splitInk = guidanceInk(splitBg)
                Surface(
                    color = splitBg,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, splitBorder),
                ) {
                    if (lanes != null && maneuver != null && lanes.first.isNotEmpty() && usePerspectiveLanes) {
                        val turn = if (separateApproach) ManeuverType.STRAIGHT else maneuver.type
                        val exit = if (!separateApproach) maneuver.roundabout?.let { it.exits.getOrNull(it.taken) } else null
                        PerspectiveLanePanel(lanes.first, turn, exit, compact = compact, edgeToEdge = true)
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (lanes != null && maneuver != null) {
                                val turn = if (separateApproach) ManeuverType.STRAIGHT else maneuver.type
                                val exit = if (!separateApproach) maneuver.roundabout?.let { it.exits.getOrNull(it.taken) } else null
                                if (lanes.first.isNotEmpty()) {
                                    LaneStrip(lanes.first, turn, exit, tileSize = if (compact) 33.dp else 38.dp, background = splitBg, edgeToEdge = true)
                                } else {
                                    LaneHintText(lanes.second, splitInk)
                                }
                                if (approachDistance != null) Text(Fmt.distance(approachDistance), color = splitInk, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            } else if (then != null) {
                                Icon(maneuverIcon(then.type), null, tint = splitInk, modifier = Modifier.size(18.dp))
                                Text(localizeLabel("Then"), color = splitInk, fontSize = 13.sp)
                                Text(Banner.headline(then), color = splitInk, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LaneHintText(hint: String, color: Color) {
    val czechHint = when {
        hint.startsWith("rightmost lane", ignoreCase = true) -> "Použijte krajní pravý pruh"
        hint.startsWith("leftmost lane", ignoreCase = true) -> "Použijte krajní levý pruh"
        hint.startsWith("right lane", ignoreCase = true) -> "Použijte pravý pruh"
        hint.startsWith("left lane", ignoreCase = true) -> "Použijte levý pruh"
        hint.startsWith("middle lane", ignoreCase = true) -> "Použijte prostřední pruh"
        else -> Regex("^([0-9]+)\\s+(left|right) lanes?", RegexOption.IGNORE_CASE).find(hint)?.let {
            val count = it.groupValues[1].toIntOrNull() ?: 0
            "Použijte $count ${if (count in 2..4) "pruhy" else "pruhů"} ${if (it.groupValues[2].equals("left", true)) "vlevo" else "vpravo"}"
        } ?: hint
    }
    Text(kt(hint, czechHint), color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/**
 * The next turn on one see-through strip (the light look): the arrow or the real roundabout in teal,
 * the distance the biggest thing on it, the road, and a second row only when there are lanes to show.
 */
@Composable
fun InstructionBanner(nav: Navigator) {
    val dark = LocalDark.current
    val m = nav.nextManeuver
    val leftTraffic = Geo.drivesOnLeft(m?.location ?: LatLng(0.0, 0.0))
    val refs = RoadRefs.find(m?.instruction ?: "")
    val p = nav.progress
    val approaching = !nav.arrived && (m == null || m.type == ManeuverType.ARRIVE)
    val instruction = if (approaching) "Continue to ${nav.destination.name}" else Banner.headline(m)
    // A long way to the next turn (over 2 miles, on a motorway say): one slim line, and the map gets
    // the room. It grows back to full size well before the first spoken heads-up.
    if (nav.route.mode == TravelMode.DRIVE && p != null && p.distanceToNext > 3200 && m?.type != ManeuverType.ARRIVE) {
        val head = instruction
        Row(Modifier.fillMaxWidth()) {
            Row(Modifier.height(48.dp).glass(CircleShape).padding(horizontal = 16.dp)
                .clearAndSetSemantics { contentDescription = kt("In ${Fmt.distance(p.distanceToNext)}, $head", "Za ${Fmt.distance(p.distanceToNext)} $head") },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(maneuverIcon(if (approaching) ManeuverType.STRAIGHT else m?.type ?: ManeuverType.STRAIGHT), null, tint = interfaceAccentText, modifier = Modifier.size(28.dp))
                Text(Fmt.distance(p.distanceToNext), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
                if (refs.isNotEmpty()) refs.take(2).forEach { RoadShield(it) }
                else Text(Banner.split(head)?.second ?: head, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
        }
        return
    }
    val lanes = if (m != null && p != null && p.distanceToNext < 1_500) LaneGuide.lanes(m, leftTraffic) else null
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), solid = true).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (m?.type == ManeuverType.ROUNDABOUT) {
                val turnInk = guidanceInk(interfaceSheet)
                RoundaboutDiagram(m.roundabout, m.exit, leftTraffic, Modifier.size(76.dp), turnInk, turnInk)
            }
            else Box(Modifier.size(64.dp, 72.dp), contentAlignment = Alignment.Center) {
                Icon(maneuverIcon(if (approaching) ManeuverType.STRAIGHT else m?.type ?: ManeuverType.STRAIGHT), null, tint = interfaceAccentText, modifier = Modifier.size(58.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (p != null && !nav.arrived) Text(Fmt.distance(if (approaching) p.remainingMeters else p.distanceToNext), fontSize = 38.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, lineHeight = 40.sp)
                val head = instruction
                val cleanHead = if (refs.isEmpty()) head else stripDisplayedRoadRefs(head, refs) ?: ""
                val parts = Banner.split(cleanHead)
                if (parts != null) {
                    Text(parts.first, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (parts.second.isNotBlank()) {
                        Text(parts.second, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                    }
                } else if (cleanHead.isNotBlank()) {
                    Text(cleanHead, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 24.sp)
                }
                if (refs.isNotEmpty()) Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { refs.forEach { RoadShield(it) } }
                else if (m?.type == ManeuverType.ROUNDABOUT) m.road?.let {
                    Text("onto $it", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // No lanes to show: "Then" tucks into the corner instead of taking a row of its own.
            if (lanes == null) Box(Modifier.align(Alignment.Bottom)) { ThenView(nav) }
        }
        if (lanes != null && m != null) {
            if (AppSettings.laneArrowStyle == LaneArrowStyle.PERSPECTIVE && lanes.first.isNotEmpty()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PerspectiveLanePanel(lanes.first, m.type, m.roundabout?.let { it.exits.getOrNull(it.taken) })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { ThenView(nav) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LaneStrip(lanes.first, m.type, m.roundabout?.let { it.exits.getOrNull(it.taken) })
                    Text(lanes.second, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, modifier = Modifier.weight(1f))
                    ThenView(nav)
                }
            }
        }
    }
}

@Composable
private fun ThenView(nav: Navigator) {
    val then = nav.thenManeuver ?: return
    val dark = LocalDark.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(localizeLabel("Then"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
        Icon(maneuverIcon(then.type), null, tint = primaryText, modifier = Modifier.size(22.dp))
        val n = then.exit
        if (then.type == ManeuverType.ROUNDABOUT && n != null) {
            // Which exit, so the next roundabout is known before the banner changes.
            Box(Modifier.defaultMinSize(22.dp, 22.dp).clip(CircleShape).background(interfaceAccent), contentAlignment = Alignment.Center) {
                Text("$n", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = interfaceOnAccent)
            }
        }
        // How soon after this turn it comes, so there's time to pick the lane for it.
        nav.thenGap?.let { Text(kt("after ${Fmt.distance(it)}", "za ${Fmt.distance(it)}"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, softWrap = false) }
    }
}

/**
 * The limit as its road sign with your speed in a small see-through tile under it. The tile turns red
 * when you're over, so that's the only loud thing about it.
 */
@Composable
private fun GuidanceSpeedBadge(nav: Navigator) {
    var clock by remember(nav) { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    val moving = nav.speedMps > 1 && !nav.paused && (!nav.gpsLost || nav.estimating)
    LaunchedEffect(nav, moving) {
        if (moving) while (true) {
            delay(if (nav.limitDropAhead != null) 220 else 650)
            clock = android.os.SystemClock.elapsedRealtime()
        }
    }
    val signs by remember(nav) { derivedStateOf { nav.displayedSpeedSigns(clock) } }
    SpeedBadge(nav.speedMps, signs.first, signs.second, reliable = !nav.gpsLost || nav.estimating)
}

@Composable
fun SpeedBadge(mps: Double, limitKmh: Double?, coming: LimitDrop? = null, reliable: Boolean = true) {
    val dark = LocalDark.current
    val metric = Fmt.metric
    val v = (mps * (if (metric) 3.6 else 2.23694)).roundToInt()
    // Red once more than a little over the limit.
    val over = reliable && (limitKmh?.let { mps * 3.6 > it + 5 } ?: false)
    val tile = RoundedCornerShape(20.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The next limit sits in the same column as the signs, never out toward the arrow.
        if (coming != null) NextLimitTile(coming)
        if (limitKmh != null) SpeedLimitSign(limitKmh, 66.dp)
        Column(Modifier.size(68.dp, 62.dp).glass(tile).background(if (over) Vela.closed else Color.Transparent),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(if (reliable) "$v" else "–", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = if (over) Color.White else primaryText, lineHeight = 32.sp)
            Text(if (metric) "km/h" else "mph", fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (over) Color.White.copy(alpha = 0.85f) else secondaryText, lineHeight = 13.sp)
        }
    }
}

/**
 * The next lower limit, a little sign with how far to go under it, in a small tile the width of the
 * speed tile below. It counts down, and goes once the new limit starts and takes the big sign's place.
 */
@Composable
fun NextLimitTile(drop: LimitDrop) {
    val kmh = drop.kmh
    val distance = Fmt.distance(drop.meters)
    val description = if (kmh == null) kt("End of speed limit in $distance", "Konec omezení rychlosti za $distance")
        else kt("Speed limit changes in $distance", "Změna povolené rychlosti za $distance")
    Column(Modifier.width(68.dp).glass(RoundedCornerShape(18.dp)).padding(top = 8.dp, bottom = 6.dp)
        .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (kmh != null) SpeedLimitSign(kmh, 40.dp)
        else Box(
            Modifier.size(40.dp).clip(CircleShape).background(Color.White).border(2.dp, Color(0xFF374151), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // European end-of-all-restrictions diagonal bars
            Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                val stroke = 2.dp.toPx()
                for (delta in listOf(-4.5f, 0f, 4.5f)) {
                    val d = delta.dp.toPx()
                    drawLine(
                        Color(0xFF374151),
                        Offset(size.width * 0.22f + d, size.height * 0.82f + d * 0.4f),
                        Offset(size.width * 0.78f + d, size.height * 0.18f + d * 0.4f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        Text(distance, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
    }
}

/** The posted limit: a US-style white sign in miles, a round red-ringed one in kilometers or in Britain. */
@Composable
fun SpeedLimitSign(kmh: Double, size: Dp = 56.dp) {
    if (Fmt.metric || Fmt.yards) {
        val n = if (Fmt.metric) kmh.roundToInt() else Fmt.postedMph(kmh)
        Box(Modifier.size(size).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White)
            .border(size * 0.11f, hex(0xD93025), CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
    } else {
        // OSM limits in the US are mapped in mph; round back to the posted number.
        val mph = Fmt.postedMph(kmh)
        Column(Modifier.size(size * 0.86f, size * 1.07f).shadow(5.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp))
            .background(Color.White).padding(2.dp).border(2.dp, Color.Black, RoundedCornerShape(5.dp)),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("SPEED\nLIMIT", fontSize = (size.value * 0.14f).sp, fontWeight = FontWeight.Bold, color = Color.Black, textAlign = TextAlign.Center,
                lineHeight = (size.value * 0.15f).sp)
            Text("$mph", fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.ExtraBold, color = Color.Black, lineHeight = (size.value * 0.42f).sp)
        }
    }
}

/** The chips under the faster route's title: further or shorter, and any charge it adds (text, and whether it's amber). */
fun fasterFacts(o: FasterOffer): List<Pair<String, Boolean>> {
    val out = mutableListOf<Pair<String, Boolean>>()
    // Under a quarter of a mile either way isn't worth a word.
    if (abs(o.extraMeters) >= 400) {
        val d = Fmt.distance(abs(o.extraMeters))
        out += if (o.extraMeters > 0) "$d longer" to true else "$d shorter" to false
    }
    o.newCharges.forEach { out += it to true }
    return out
}

/** A faster route found on the way, in place of the trip bar: keep yours or take it. Left alone, it's taken. */
@Composable
fun FasterRouteCard(offer: FasterOffer, onKeep: () -> Unit, onTake: () -> Unit) {
    val dark = LocalDark.current
    // How much of the wait is left, as the bar under the words.
    val left = remember(offer) { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(offer) {
        left.animateTo(0f, tween(max(100L, offer.untilMillis - System.currentTimeMillis()).toInt().coerceAtMost(60_000),
            easing = androidx.compose.animation.core.LinearEasing))
    }
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(kt("Faster route · saves ${offer.minutes} min", "Rychlejší trasa · úspora ${offer.minutes} min"), fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(offer.via?.let { "Switch via $it?" } ?: "Switch to this route?", fontSize = 16.sp, fontWeight = FontWeight.Medium,
                color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (offer.congestionAhead) Text(localizeLabel("Heavy traffic on your current route"),
                color = secondaryText, fontSize = KType.caption)
        }
        // What else changes: only shown when something does, so a plain faster way looks as before.
        val facts = fasterFacts(offer)
        if (facts.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                facts.forEach { (text, warn) ->
                    Row(Modifier.height(32.dp).clip(CircleShape).background(if (warn) Vela.warnFill(dark) else interfaceChip).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        val c = if (warn) Vela.warnText(dark) else primaryText
                        Icon(if (text.endsWith("longer") || text.endsWith("shorter")) Icons.Filled.SwapHoriz else Icons.Filled.CurrencyPound, null,
                            tint = c, modifier = Modifier.size(17.dp))
                        Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            Box(Modifier.fillMaxWidth(left.value).fillMaxHeight().clip(CircleShape).background(interfaceAccent))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(interfaceChip).tap(onKeep), contentAlignment = Alignment.Center) {
                Text(localizeLabel("Keep mine"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = primaryText)
            }
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(interfaceAccent).tap(onTake), contentAlignment = Alignment.Center) {
                Text(localizeLabel("Take it"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
            }
        }
    }
}

/** Asks before ending a trip, in place of the trip bar: two big buttons, easy to hit in a phone holder. */
@Composable
fun EndTripCard(destination: String, onKeep: () -> Unit, onEnd: () -> Unit) {
    val dark = LocalDark.current
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localizeLabel("End this trip?"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
            Text("to $destination", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(interfaceAccent).tap(onKeep), contentAlignment = Alignment.Center) {
                Text(localizeLabel("Keep going"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
            }
            Box(Modifier.weight(1f).height(60.dp).clip(CircleShape).background(Vela.closed).tap(onEnd), contentAlignment = Alignment.Center) {
                Text(localizeLabel("End trip"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

/**
 * Expandable bottom trip bar while driving/walking:
 * - Collapsed (progress = 0): preserves the compact 64.dp glass pill look with a centered rounded drag handle in interfaceAccent.
 * - Expanded (progress = 1): rises smoothly to half-screen via drag or tap, showing all navigation actions & quick along-route searches.
 */
@Composable
internal fun tripPanel() = when (AppSettings.guidanceCardStyle) {
    GuidanceCardStyle.INK -> interfaceAccent
    GuidanceCardStyle.HORIZON_ROAD -> if (LocalDark.current) Color(0xFF23663E) else Color(0xFF2D7B4A)
    GuidanceCardStyle.AIR -> interfaceSurface
    GuidanceCardStyle.BOLD -> MaterialTheme.colorScheme.surfaceContainerHighest
    GuidanceCardStyle.GLASS -> interfaceSheet.copy(alpha = .90f)
    else -> interfaceSheet
}

@Composable
internal fun tripInk() = when (AppSettings.guidanceCardStyle) {
    GuidanceCardStyle.INK -> interfaceOnAccent
    GuidanceCardStyle.HORIZON_ROAD -> Color.White
    else -> primaryText
}

@Composable
private fun tripCorners() = when (AppSettings.guidanceCardStyle) {
    GuidanceCardStyle.INK -> 10.dp
    GuidanceCardStyle.COMPACT -> 14.dp
    GuidanceCardStyle.AIR -> 28.dp
    else -> 18.dp
}

@Composable
fun ExpandableTripBar(
    nav: Navigator,
    progress: Float,
    collapsedHeight: Dp,
    expandedHeight: Dp,
    canExpand: Boolean,
    onDragDelta: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onToggleExpand: () -> Unit,
    onEnd: () -> Unit,
    onPause: (() -> Unit)? = null,
    onShareEta: (() -> Unit)? = null,
    onSteps: () -> Unit,
    onAlternatives: () -> Unit,
    onStops: () -> Unit,
    onAddStop: () -> Unit,
    onVoice: () -> Unit,
    onOverview: () -> Unit,
    onQuickSearch: (String, Boolean) -> Unit,
) {
    val dark = LocalDark.current
    val p = progress.coerceIn(0f, 1f)
    val currentHeight = lerp(collapsedHeight, expandedHeight, p)
    val horizPad = lerp(12.dp, 8.dp, p)
    val topCorner = tripCorners()
    val bottomCorner = lerp(topCorner, tripCorners() * .88f, p)
    val cardShape = RoundedCornerShape(topStart = topCorner, topEnd = topCorner, bottomStart = bottomCorner, bottomEnd = bottomCorner)
    val collapsedAlpha = (1f - p * 2.8f).coerceIn(0f, 1f)
    val expandedAlpha = ((p - 0.18f) / 0.65f).coerceIn(0f, 1f)
    val remaining = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
    val meters = nav.progress?.remainingMeters ?: nav.route.distanceMeters

    val dragModifier = if (canExpand) {
        Modifier.draggable(
            orientation = Orientation.Vertical,
            state = rememberDraggableState { delta -> onDragDelta(delta) },
            onDragStopped = { velocity -> onDragEnd(velocity) },
        )
    } else Modifier

    Box(
        Modifier
            .padding(horizontal = horizPad)
            .padding(bottom = 4.dp)
            .fillMaxWidth()
            .height(currentHeight)
            .then(dragModifier)
            .clip(cardShape)
            .background(tripPanel()),
    ) {
        // Centered drag handle bar in interfaceAccent at the top edge
        if (canExpand) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(18.dp)
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleExpand,
                    ),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(
                    Modifier
                        .padding(top = lerp(5.dp, 8.dp, p))
                        .width(lerp(34.dp, 44.dp, p))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(tripInk().copy(alpha = .68f)),
                )
            }
        }

        // Collapsed compact TripBar row (preserves exact 64.dp look & height)
        if (collapsedAlpha > 0.01f) {
            TripBarContent(
                nav = nav,
                remaining = remaining,
                meters = meters,
                onEnd = onEnd,
                onPause = onPause,
                onShareEta = onShareEta,
                onSteps = onSteps,
                onBodyClick = if (canExpand) onToggleExpand else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(collapsedHeight)
                    .align(Alignment.TopCenter)
                    .graphicsLayer { alpha = collapsedAlpha },
            )
        }

        // Expanded half-screen navigation actions sheet
        if (expandedAlpha > 0.01f) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(top = 18.dp, start = 14.dp, end = 14.dp, bottom = 12.dp)
                    .graphicsLayer { alpha = expandedAlpha },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header: arrival summary + close button
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = onToggleExpand,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val arrive = arrivalParts(remaining)
                    val late = if (tripInk() != primaryText) tripInk() else delayColor(nav.route, dark)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                arrive.first + arrive.second,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = late,
                                maxLines = 1,
                            )
                            Text(
                                if (nav.paused) kt("Paused", "Pozastaveno")
                                else "${Fmt.duration(remaining)} · ${Fmt.distance(meters)}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = tripInk(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                        Text(
                            nav.destination.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = tripInk().copy(alpha = .76f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(interfaceChip)
                            .tap(onToggleExpand),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.KeyboardArrowDown, localizeLabel("Close"), tint = interfaceAccentText, modifier = Modifier.size(26.dp))
                    }
                }

                // Keep the summary fixed, so the entire header drags even when the actions scroll.
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Quick search along route chips
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NavQuickSearchChip(Icons.Filled.LocalGasStation, kt("Fuel", "Palivo")) {
                            onQuickSearch(kt("gas stations", "čerpací stanice"), false)
                        }
                        NavQuickSearchChip(Icons.Filled.LocalParking, kt("Parking", "Parkování")) {
                            onQuickSearch("parking", true)
                        }
                        NavQuickSearchChip(Icons.Filled.Restaurant, kt("Food", "Jídlo")) {
                            onQuickSearch(kt("restaurant", "restaurace"), false)
                        }
                        NavQuickSearchChip(Icons.Filled.LocalCafe, kt("Coffee", "Káva")) {
                            onQuickSearch(kt("cafe", "kavárna"), false)
                        }
                        if (nav.stops.isNotEmpty()) {
                            NavQuickSearchChip(Icons.Filled.AddLocationAlt, kt("Add stop", "Přidat zastávku")) {
                                onAddStop()
                            }
                        }
                    }

                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = if (maxWidth.value / LocalDensity.current.fontScale < 316f) 2 else 4
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            maxItemsInEachRow = columns,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            NavSheetActionTile(
                                icon = Icons.AutoMirrored.Filled.AltRoute,
                                label = kt("Routes", "Jiné trasy"),
                                modifier = Modifier.weight(1f),
                                onClick = onAlternatives,
                            )
                            NavSheetActionTile(
                                icon = if (nav.stops.isEmpty()) Icons.Filled.AddLocationAlt else Icons.Filled.EditLocationAlt,
                                label = if (nav.stops.isEmpty()) kt("Add stop", "Zastávka") else kt("Stops (${nav.stops.size})", "Zastávky (${nav.stops.size})"),
                                modifier = Modifier.weight(1f),
                                onClick = onStops,
                            )
                            NavSheetActionTile(
                                icon = MapControlIcons.voiceIcon(nav.voiceMode),
                                label = kt("Voice", "Hlas"),
                                accent = nav.voiceMode == VoiceMode.ALERTS,
                                modifier = Modifier.weight(1f),
                                onClick = onVoice,
                            )
                            NavSheetActionTile(
                                icon = Icons.Filled.ShareLocation,
                                label = kt("Share ETA", "Sdílet ETA"),
                                modifier = Modifier.weight(1f),
                                onClick = { onShareEta?.invoke() },
                            )
                            NavSheetActionTile(
                                icon = MapControlIcons.pauseIcon(nav.paused),
                                label = if (nav.paused) kt("Resume", "Pokračovat") else kt("Pause", "Pozastavit"),
                                accent = nav.paused,
                                modifier = Modifier.weight(1f),
                                onClick = { onPause?.invoke() },
                            )
                            NavSheetActionTile(
                                icon = Icons.Filled.ZoomOutMap,
                                label = kt("Overview", "Přehled"),
                                modifier = Modifier.weight(1f),
                                onClick = onOverview,
                            )
                            NavSheetActionTile(
                                icon = Icons.AutoMirrored.Filled.List,
                                label = kt("Steps", "Seznam kroků"),
                                modifier = Modifier.weight(1f),
                                onClick = onSteps,
                            )
                            NavSheetActionTile(
                                icon = Icons.Filled.Close,
                                label = kt("End", "Ukončit"),
                                destructive = true,
                                modifier = Modifier.weight(1f),
                                onClick = onEnd,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavQuickSearchChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(tripCorners()))
            .background(interfaceChip)
            .tap(onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = interfaceAccentText, modifier = Modifier.size(23.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
    }
}

@Composable
private fun NavSheetActionTile(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val dark = LocalDark.current
    val bg = when {
        destructive -> Vela.closed.copy(alpha = if (dark) 0.28f else 0.14f)
        accent -> interfaceTonal
        else -> interfaceChip
    }
    val tint = when {
        destructive -> if (dark) hex(0xFCA5A5) else Vela.closed
        accent -> interfaceAccentText
        else -> interfaceAccentText
    }
    Column(
        modifier
            .heightIn(min = 90.dp)
            .clip(RoundedCornerShape(tripCorners()))
            .background(bg)
            .tap(onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(30.dp))
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (destructive) tint else primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** The bottom bar while driving, one slim see-through pill: end, when you get there, time and miles left, and the trip menu. */
@Composable
fun TripBar(nav: Navigator, onEnd: () -> Unit, onPause: (() -> Unit)? = null, onShareEta: (() -> Unit)? = null, onSteps: () -> Unit) {
    val remaining = nav.progress?.remainingSeconds ?: nav.route.durationSeconds
    val meters = nav.progress?.remainingMeters ?: nav.route.distanceMeters
    Box(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp).fillMaxWidth().height(64.dp).clip(RoundedCornerShape(tripCorners())).background(tripPanel())) {
        TripBarContent(nav, remaining, meters, onEnd, onPause, onShareEta, onSteps, onBodyClick = null, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun TripBarContent(
    nav: Navigator,
    remaining: Double,
    meters: Double,
    onEnd: () -> Unit,
    onPause: (() -> Unit)?,
    onShareEta: (() -> Unit)?,
    onSteps: () -> Unit,
    onBodyClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val dark = LocalDark.current
    Row(
        modifier.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).tap(onEnd), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, localizeLabel("End trip"), tint = if (tripInk() != primaryText) tripInk() else if (dark) hex(0xFCA5A5) else Vela.closed, modifier = Modifier.size(28.dp))
        }
        // One slim line: when you get there in teal, then the minutes and miles left.
        // The arrival time turns orange (or red) when traffic is making you late.
        val arrive = arrivalParts(remaining)
        val left = timeParts(remaining)
        val dist = distanceParts(meters)
        val spoken = "Arrive at ${Fmt.arrival(remaining)}, ${Fmt.duration(remaining)}, ${Fmt.distance(meters)} to go"
        val bodyTap = if (onBodyClick != null) Modifier.clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
            onClick = onBodyClick,
        ) else Modifier
        // There: no "1 min · 20 yd" left over from the last moment of the drive.
        if (nav.arrived) Box(Modifier.weight(1f).fillMaxHeight().then(bodyTap), contentAlignment = Alignment.Center) {
            Text(localizeLabel("Arrived"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = tripInk())
        } else if (nav.paused) {
            Box(Modifier.weight(1f).fillMaxHeight().then(bodyTap), contentAlignment = Alignment.CenterStart) {
                Text(kt("Paused", "Pozastaveno"), color = tripInk(), fontWeight = FontWeight.Bold)
            }
        } else BoxWithConstraints(
            Modifier.weight(1f).fillMaxHeight().then(bodyTap).clearAndSetSemantics { contentDescription = spoken },
            contentAlignment = Alignment.Center,
        ) {
            val measurer = rememberTextMeasurer()
            val avail = with(LocalDensity.current) { maxWidth.toPx() }
            val late = if (tripInk() != primaryText) tripInk() else delayColor(nav.route, dark)
            val activeFont = LocalAppFont.current
            val chosenLine = remember(arrive, left, dist, avail, late, activeFont) {
                fun line(size: Int, ampm: Boolean) = buildAnnotatedString {
                    withStyle(SpanStyle(color = late, fontSize = size.sp, fontWeight = FontWeight.ExtraBold)) { append(arrive.first) }
                    if (ampm && arrive.second.isNotEmpty()) withStyle(SpanStyle(color = late, fontSize = (size * 0.58f).sp, fontWeight = FontWeight.Bold)) { append(arrive.second) }
                    withStyle(SpanStyle(fontSize = (size * 0.73f).sp, fontWeight = FontWeight.SemiBold)) { append("   ${left.first} ${left.second} · ${dist.first} ${dist.second}") }
                }
                val candidates = listOf(26 to true, 24 to true, 22 to true, 22 to false, 20 to false, 18 to false)
                val (size, ampm) = candidates.firstOrNull { (s, a) ->
                    measurer.measure(line(s, a), TextStyle(fontFamily = activeFont), maxLines = 1, softWrap = false).size.width <= avail
                } ?: candidates.last()
                line(size, ampm)
            }
            Text(chosenLine, color = tripInk(), maxLines = 1, softWrap = false)
        }
        if (onShareEta != null && onBodyClick == null) IconButton(onShareEta, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.ShareLocation, kt("Share live ETA", "Sdílet čas příjezdu"), tint = tripInk(), modifier = Modifier.size(22.dp))
        }
        if (onPause != null) IconButton(onPause, enabled = !nav.rerouting, modifier = Modifier.size(48.dp)) {
            Icon(if (nav.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                if (nav.paused) kt("Resume navigation", "Pokračovat v navigaci") else kt("Pause navigation", "Pozastavit navigaci"),
                tint = tripInk(), modifier = Modifier.size(24.dp))
        }
        if (onBodyClick == null) Box(Modifier.size(48.dp).clip(CircleShape).tap(onSteps), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.List, "Trip and steps", tint = tripInk(), modifier = Modifier.size(26.dp))
        }
    }
}

private val AM_PM_STRINGS: Array<String> by lazy { java.text.DateFormatSymbols.getInstance().amPmStrings }

/** "9:18" and " pm" (nothing on a 24 hour clock), so the time stays big and the pm small. */
internal fun arrivalParts(s: Double): Pair<String, String> {
    val full = Fmt.arrival(s)
    for (sym in AM_PM_STRINGS) if (sym.isNotEmpty() && full.contains(sym)) {
        return full.replace(sym, "").trim { it.isWhitespace() || it == '\u202F' || it == '\u00A0' } to " " + sym.lowercase()
    }
    return full to ""
}

/** "8" min, or "1:20" hr once it's an hour or more. */
internal fun timeParts(s: Double): Pair<String, String> {
    val mins = maxOf(1, Math.round(s / 60).toInt())
    return if (mins < 60) "$mins" to "min" else String.format(java.util.Locale.US, "%d:%02d", mins / 60, mins % 60) to "hr"
}

/** "2.1" and "mi" from "2.1 mi". */
internal fun distanceParts(m: Double): Pair<String, String> {
    val s = Fmt.distance(m)
    val i = s.lastIndexOf(' ')
    return if (i < 0) s to "" else s.substring(0, i) to s.substring(i + 1)
}

@Composable
fun ArrivedCard(name: String, onPark: (() -> Unit)?, note: String?, done: () -> Unit) {
    var parked by remember { mutableStateOf(false) }
    val dark = LocalDark.current
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Filled.SportsScore, null, tint = interfaceAccentText, modifier = Modifier.size(38.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(localizeLabel("You've arrived"), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
                Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 3)
                if (note != null) Text(note, fontSize = KType.subheadline, color = secondaryText, maxLines = 2)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End)) {
            if (onPark != null && !parked) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(interfaceChip).tap { onPark(); parked = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LocalParking, "Save parking", tint = primaryText, modifier = Modifier.size(26.dp))
                }
            }
            Box(Modifier.height(56.dp).clip(CircleShape).background(interfaceAccent).tap(done).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                Text(localizeLabel("Done"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
            }
        }
    }
}

/**
 * The camera warning, the one loud thing on the driving screen: a bright orange pill with the
 * camera, the distance and the limit it checks. It pulses as it appears, and turns red while you're over.
 */
@Composable
fun CameraCard(alert: CameraAlert, speedKmh: Double, roadLimitKmh: Double? = null) {
    val over = alert.limitKmh?.let { speedKmh > it + 3 } ?: false
    val fill = if (over) Vela.closed else if (alert.kind == RoadCamera.Kind.SPEED) Vela.camera else hex(0x8E44AD)
    // Dark words on the orange, the way a road sign does it; white on the red and the purple.
    val ink = if (!over && alert.kind == RoadCamera.Kind.SPEED) hex(0x1F1300) else Color.White
    // The limit by the speed badge already says it: only shown here when the camera checks a different one.
    val sign = alert.limitKmh?.takeIf { l -> roadLimitKmh?.let { abs(it - l) > 1 } ?: true }
    var pulse by remember { mutableStateOf(false) }
    LaunchedEffect(alert.startMeters) {
        // Two quick pulses when it first shows, so it catches the eye.
        repeat(2) { pulse = true; delay(300); pulse = false; delay(300) }
    }
    val scale by animateFloatAsState(if (pulse) 1.04f else 1f, tween(250), label = "pulse")
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.scale(scale).height(62.dp).clip(CircleShape).background(fill)
            .border(3.dp, Color.White.copy(alpha = if (pulse) 0.9f else 0f), CircleShape).padding(start = 10.dp, end = if (sign == null) 18.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CameraBadge(alert.kind, 40.dp)
            Column {
                Text(Fmt.distance(alert.meters), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = ink, maxLines = 1, lineHeight = 30.sp)
                Text(if (over) "Slow down" else if (alert.kind == RoadCamera.Kind.SPEED) "Speed camera" else "Plate camera",
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ink, maxLines = 1, lineHeight = 16.sp)
            }
            if (sign != null) SpeedLimitSign(sign, 46.dp)
        }
    }
}

@Composable
private fun ProgressStrip(left: Float, height: Dp) {
    Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(Color.White.copy(alpha = 0.3f))) {
        Box(Modifier.fillMaxWidth(left).fillMaxHeight().clip(CircleShape).background(Color.White))
    }
}

/** Age of a report in the current app language. */
val WazeAlert.reportedText: String
    get() {
        val mins = max(((System.currentTimeMillis() - reportedAtMillis) / 60_000).toInt(), 0)
        return when {
            mins < 1 -> kt("Reported just now", "Nahlášeno právě teď")
            mins < 60 -> kt("Reported $mins min ago", "Nahlášeno před $mins min")
            mins < 1440 -> kt("Reported ${mins / 60} h ago", "Nahlášeno před ${mins / 60} h")
            else -> kt("Reported ${mins / 1440} d ago", "Nahlášeno před ${mins / 1440} d")
        }
    }

/** A traffic jam ahead, kept small and calm just over the trip bar: "Standstill traffic in 140 yd". */
@Composable
fun TrafficLine(ahead: WazeAhead, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    val ink = if (dark) hex(0xFF8A80) else Vela.closed
    Row(modifier.height(34.dp).glass(CircleShape).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WazeBadge(ahead.alert.kind, 20.dp)
        Text(localizeLabel(ahead.alert.title) + " · " + Fmt.distance(ahead.meters), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A compact warning in the report's color, below the guidance card. */
@Composable
fun WazeCard(ahead: WazeAhead, close: () -> Unit) {
    val a = ahead.alert
    val left = (ahead.meters / ahead.startMeters.coerceAtLeast(1.0)).coerceIn(0.0, 1.0).toFloat()
    val detail = a.street?.takeIf(String::isNotBlank) ?: a.reportedText
    val fill = hex(MapIcons.wazeColor(a.kind))
    val ink = if (fill.luminance() > 0.18f) Color(0xFF09111A) else Color.White
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = fill,
        border = BorderStroke(1.dp, ink.copy(alpha = 0.24f)), shadowElevation = 3.dp) {
        Column {
            Row(Modifier.padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(ink.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center) {
                    Icon(if (a.isSpeedCamera) Icons.Filled.Speed else MapIcons.wazeIcon(a.kind), null,
                        tint = ink, modifier = Modifier.size(24.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(localizeLabel(a.title), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, fontSize = KType.caption2, color = ink.copy(alpha = 0.86f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.distance(ahead.meters), fontSize = KType.subheadline, fontWeight = FontWeight.ExtraBold, color = ink)
                    Text("Waze", fontSize = KType.caption2, color = ink.copy(alpha = 0.86f))
                }
                IconButton(close, Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Close, localizeLabel("Close"), tint = ink, modifier = Modifier.size(20.dp))
                }
            }
            Box(Modifier.fillMaxWidth().height(3.dp).background(ink.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(left).background(ink.copy(alpha = 0.65f)))
            }
        }
    }
}

/** A Waze report tapped on the map: what, where, how fresh, how many drivers agree. Goes by itself after a while. */
@Composable
fun WazeInfoToast(model: AppModel, info: WazeAlert, modifier: Modifier = Modifier) {
    LaunchedEffect(info.id) {
        if (DemoScript.active) return@LaunchedEffect
        delay(9_000)
        if (model.wazeInfo?.id == info.id) model.wazeInfo = null
    }
    Box(modifier.fillMaxWidth()) { WazeInfoCard(info) { model.wazeInfo = null } }
}

/** Dynamically docks a tapped Waze report directly above an open bottom sheet (full card width). */
@Composable
internal fun SheetWazeOverlay(model: AppModel, detent: SheetDetent) {
    val alert = model.wazeInfo?.takeIf {
        detent != SheetDetent.FULL && model.nav == null && model.stopSearch == null && !model.addingStop && !model.placingStop
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = alert != null,
        enter = fadeIn(tween(140)) + slideInVertically(tween(170, easing = FastOutSlowInEasing)) { it / 4 },
        exit = fadeOut(tween(100)) + slideOutVertically(tween(120)) { it / 5 },
    ) {
        alert?.let { WazeInfoToast(model, it, Modifier.fillMaxWidth()) }
    }
}

@Composable
fun WazeInfoCard(alert: WazeAlert, close: () -> Unit) {
    val icon = if (alert.isSpeedCamera) Icons.Filled.Speed else when (alert.kind) {
        WazeAlert.Kind.POLICE -> Icons.Filled.LocalPolice
        WazeAlert.Kind.ACCIDENT -> Icons.Filled.CarCrash
        WazeAlert.Kind.HAZARD -> Icons.Filled.WarningAmber
        WazeAlert.Kind.WEATHER -> Icons.Filled.Cloud
        WazeAlert.Kind.ROADWORKS -> Icons.Filled.Construction
        WazeAlert.Kind.CLOSURE -> Icons.Filled.Block
        WazeAlert.Kind.JAM -> Icons.Filled.Traffic
    }
    val shape = RoundedCornerShape(24.dp)
    Surface(Modifier.fillMaxWidth(), shape = shape, color = interfaceSheet,
        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.25f)), shadowElevation = 4.dp) {
        Row(Modifier.padding(start = 14.dp, top = 13.dp, bottom = 13.dp, end = 5.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp))
                .background(lerp(interfaceSurface, interfaceAccent, 0.16f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = interfaceAccentText, modifier = Modifier.size(24.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(localizeLabel(alert.title), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                Text(listOfNotNull(alert.street, alert.reportedText).joinToString(" · "), fontSize = KType.subheadline,
                    color = secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(localizeLabel("via Waze"), fontSize = KType.caption, color = interfaceAccentText)
                    if (alert.thumbsUp > 0) Text(
                        kt("${alert.thumbsUp} confirmed", "${alert.thumbsUp} potvrzení"),
                        fontSize = KType.caption, color = secondaryText)
                    Box(Modifier.size(24.dp, 4.dp).clip(CircleShape).background(interfaceChip)
                        .semantics { contentDescription = kt("Report confidence ${alert.reliability} out of 10",
                            "Spolehlivost hlášení ${alert.reliability} z 10") }) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(alert.reliability.coerceIn(0, 10) / 10f).background(interfaceAccent))
                    }
                }
            }
            IconButton(close, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.Close, localizeLabel("Close"), tint = secondaryText, modifier = Modifier.size(19.dp))
            }
        }
    }
}

/**
 * Before starting a drive: what Waze drivers have reported along this route right now, like
 * "2 police · 1 crash". Quiet when Waze is off or didn't answer.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteWazeSummary(route: Route, onShow: ((WazeAlert) -> Unit)? = null, onFound: ((List<WazeAlert>) -> Unit)? = null) {
    val s = AppSettings
    val dark = LocalDark.current
    var found by remember(route.id) { mutableStateOf<List<Pair<WazeAlert, Double>>?>(null) }
    var demo by remember(route.id) { mutableStateOf<List<Pair<WazeAlert.Kind, Int>>?>(null) }
    var picked by remember(route.id) { mutableStateOf<WazeAlert.Kind?>(null) }
    LaunchedEffect(route.id) {
        // For the build's screenshots, since Waze turns away the build's computers.
        if (DemoScript.step == "wazeroute") { demo = listOf(WazeAlert.Kind.POLICE to 2, WazeAlert.Kind.ACCIDENT to 1, WazeAlert.Kind.HAZARD to 3); return@LaunchedEffect }
        found = null
        onFound?.invoke(emptyList())
        if (!s.wazeOn || route.mode != TravelMode.DRIVE) return@LaunchedEffect
        // Closures from the live map, and drivers' reports (crashes, police, hazards) from Waze's
        // app servers for the first 40 km, the same as once you're driving.
        val line = route.polyline
        val (fromMap, live) = withContext(Dispatchers.IO) {
            val closures = async { runCatching { Waze.alongRoute(line) }.getOrNull() }
            val l = runCatching { WazeLive.shared.alongRoute(line, line.first()) }.getOrNull()
            closures.await() to l
        }
        if (fromMap == null && live == null) return@LaunchedEffect
        val merged = LinkedHashMap<String, WazeAlert>()
        for (a in (fromMap ?: emptyList()) + (live ?: emptyList())) merged[a.id] = a
        val on = Waze.project(merged.values.toList(), line).filter { s.shows(it.alert) && it.alert.kind != WazeAlert.Kind.JAM }
        found = on.map { it.alert to it.along }
        onFound?.invoke(on.map { it.alert })
    }
    val c = demo ?: found?.let { list ->
        val grouped = list.groupBy { it.first.kind }
        WazeAlert.Kind.entries.mapNotNull { k -> grouped[k]?.let { k to it.size } }
    } ?: return
    if (c.isEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.VerifiedUser, null, tint = Vela.open, modifier = Modifier.size(18.dp))
            Text(localizeLabel("No crashes, roadworks or closures reported on this route"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Vela.open)
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            c.forEach { (k, n) ->
                Row(Modifier.height(38.dp).clip(CircleShape).background(hex(MapIcons.wazeColor(k)).copy(alpha = 0.18f)).tap { picked = k }
                    .padding(start = 6.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WazeBadge(k, 24.dp)
                    Text("$n ${wazeLabel(k, n)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    val kind = picked ?: return
    // Where each one is along the way; tap one to see it on the map.
    ModalBottomSheet(onDismissRequest = { picked = null }, containerColor = interfaceSheet, dragHandle = null) {
        Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(kt(wazeLabel(kind, 2).replaceFirstChar { it.uppercase() } + " on this route", "Hlášení na trase"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                    color = primaryText, modifier = Modifier.weight(1f))
                CircleIconButton(Icons.Filled.Close) { picked = null }
            }
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items((found ?: emptyList()).filter { it.first.kind == kind }, key = { it.first.id }) { (a, along) ->
                    Row(Modifier.fillMaxWidth().tap { picked = null; onShow?.invoke(a) }, verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WazeBadge(a.kind, 34.dp)
                        Column(Modifier.weight(1f)) {
                            Text(localizeLabel(a.title), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(kt("${Fmt.distance(along)} along the way", "${Fmt.distance(along)} po trase"),
                                fontSize = 14.sp, color = secondaryText)
                            Text(listOfNotNull(a.street, a.reportedText).joinToString(" · "), fontSize = 15.sp, color = secondaryText)
                        }
                        Icon(Icons.Filled.Map, null, tint = secondaryText, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

fun wazeLabel(k: WazeAlert.Kind, n: Int) = when (k) {
    WazeAlert.Kind.POLICE -> kt("police", if (n == 1) "hlídka" else if (n in 2..4) "hlídky" else "hlídek")
    WazeAlert.Kind.ACCIDENT -> kt(if (n == 1) "crash" else "crashes", if (n == 1) "nehoda" else if (n in 2..4) "nehody" else "nehod")
    WazeAlert.Kind.HAZARD -> kt(if (n == 1) "hazard" else "hazards", if (n == 1) "nebezpečí" else "hlášení o nebezpečí")
    WazeAlert.Kind.WEATHER -> kt("weather", "hlášení o počasí")
    WazeAlert.Kind.ROADWORKS -> kt("roadworks", "práce na silnici")
    WazeAlert.Kind.CLOSURE -> kt(if (n == 1) "closure" else "closures", if (n == 1) "uzavírka" else if (n in 2..4) "uzavírky" else "uzavírek")
    WazeAlert.Kind.JAM -> kt(if (n == 1) "jam" else "jams", if (n == 1) "kolona" else if (n in 2..4) "kolony" else "kolon")
}

private val aircraftBlue = hex(0x1E88E5)

/** The warnings that can take the big card while driving. */
enum class NavAlert { CAMERA, WAZE, AVERAGE, AIRCRAFT }

/** "Also ahead": the warnings waiting their turn, small, in one pill. Tap to peek at the next one. */
@Composable
fun AlsoAheadPill(nav: Navigator, alerts: List<NavAlert>, onTap: () -> Unit) {
    Row(Modifier.height(40.dp).glass(CircleShape).tap(onTap).padding(horizontal = 14.dp)
        .semantics { contentDescription = localizeLabel("Also ahead. Tap to show the next warning") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // Two at most, with "+1" for any more. On a small phone the words "Also ahead" go first,
        // then the second warning, so the pill never runs off the screen.
        val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val shown = if (width < 360) 1 else 2
        if (width >= 400) Text(localizeLabel("Also ahead"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText)
        for (a in alerts.take(shown)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val label = when (a) {
                NavAlert.CAMERA -> nav.cameraAhead?.let { CameraBadge(it.kind, 24.dp); Fmt.distance(it.meters) }
                NavAlert.WAZE -> nav.wazeAhead?.let { WazeBadge(it.alert.kind, 24.dp); Fmt.distance(it.meters) }
                NavAlert.AVERAGE -> nav.averageCheck?.let {
                    Icon(Icons.Filled.Speed, null, tint = primaryText, modifier = Modifier.size(20.dp)); "Avg ${Fmt.speed(it.averageKmh)} ${Fmt.speedUnit}"
                }
                NavAlert.AIRCRAFT -> nav.aircraftNear?.let {
                    Icon(if (it.aircraft.helicopter) Icons.Filled.Toys else Icons.Filled.Flight, null, tint = primaryText, modifier = Modifier.size(20.dp))
                    Fmt.distance(it.meters)
                }
            }
            if (label != null) Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
        }
        if (alerts.size > shown) Text("+${alerts.size - shown}", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1)
    }
}

/** The aircraft card made small, for when the screen is already full of warnings. */
@Composable
fun AircraftChip(aircraft: PoliceAircraft, meters: Double) {
    Row(Modifier.height(40.dp).shadow(3.dp, CircleShape).clip(CircleShape).background(aircraftBlue).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (aircraft.helicopter) Icons.Filled.Toys else Icons.Filled.Flight, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text("${aircraft.title} · ${Fmt.distance(meters)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

/** A police plane or helicopter nearby: what, how far, how high. */
@Composable
fun AircraftCard(aircraft: PoliceAircraft, meters: Double) {
    val dark = LocalDark.current
    val detail = listOfNotNull(aircraft.altitudeFeet?.let { if (!Fmt.metric) "${it.toInt()} ft up" else "${(it * 0.3048).toInt()} m up" },
        aircraft.callsign ?: aircraft.registration).joinToString(" · ")
    Row(Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(interfaceSheet).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(aircraftBlue), contentAlignment = Alignment.Center) {
            Icon(if (aircraft.helicopter) Icons.Filled.Toys else Icons.Filled.Flight, null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Fmt.distance(meters), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = primaryText)
                Text(aircraft.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
            }
            if (detail.isNotEmpty()) Text(detail, fontSize = KType.subheadline, color = secondaryText, maxLines = 1)
        }
    }
}

@Composable
fun WazeBadge(kind: WazeAlert.Kind, size: Dp = 28.dp) {
    val theme = AppSettings.markerTheme
    val bmp = remember(kind, theme) { MapIcons.waze(kind).asImageBitmap() }
    Image(bmp, null, Modifier.size(size))
}

@Composable
fun CameraBadge(kind: RoadCamera.Kind, size: Dp = 28.dp) {
    val bmp = remember(kind) { (if (kind == RoadCamera.Kind.SPEED) MapIcons.speedCamera() else MapIcons.plateCamera()).asImageBitmap() }
    Image(bmp, null, Modifier.size(size))
}

/** Inside an average speed check: your average so far against the limit, and how much is left. */
@Composable
fun AverageCheckCard(check: AverageCheck) {
    val dark = LocalDark.current
    val over = check.limitKmh?.let { check.averageKmh > it + 2 } ?: false
    val fg = if (over) Color.White else primaryText
    val sub = if (over) Color.White.copy(alpha = 0.9f) else secondaryText
    Row(Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(if (over) Vela.closed else interfaceSheet).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Filled.Speed, null, tint = if (over) Color.White else hex(0xF9AB00), modifier = Modifier.size(30.dp))
        Column(Modifier.weight(1f)) {
            Text(localizeLabel("Average speed check"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = fg)
            Text("${Fmt.distance(max(check.metersLeft, 0.0))} left", fontSize = KType.caption, color = sub)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${Fmt.speed(check.averageKmh)}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = fg, lineHeight = 26.sp)
            Text("avg ${Fmt.speedUnit}", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = sub, lineHeight = 11.sp)
        }
        check.limitKmh?.let { SpeedLimitSign(it) }
    }
}

internal fun stripDisplayedRoadRefs(text: String?, refs: List<String>): String? {
    if (text.isNullOrBlank()) return null
    if (refs.isEmpty()) return text.trim().takeIf { it.isNotEmpty() }
    var out: String = text.trim()
    for (ref in refs) {
        val raw = ref.trim()
        if (raw.isEmpty()) continue
        val variants = buildList {
            add(Regex.escape(raw))
            if (raw.startsWith("I-")) add(Regex.escape("I " + raw.drop(2)))
            val m = Regex("""^([A-Z]+)(\d+[A-Z]?)$""").matchEntire(raw)
            if (m != null) add(Regex.escape(m.groupValues[1]) + """\s+""" + Regex.escape(m.groupValues[2]))
        }
        val pattern = """(?:^|(?<=[\s(/,;·]))(?:${variants.joinToString("|")})(?=$|[\s)/,;·:])"""
        out = out.replace(Regex(pattern, RegexOption.IGNORE_CASE), " ")
    }
    out = out
        .replace(Regex("""\(\s*[/,;·\s]*\)"""), " ")
        .replace(Regex("""\s*[/·,;]+\s*(?=[/·,;]|$)"""), " ")
        .replace(Regex("""^\s*[/·,;:\-]+\s*"""), "")
        .replace(Regex("""\s*[/·,;:\-]+\s*$"""), "")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
    // Trim dangling single- or multi-word prepositions left behind right before a stripped road ref
    // ("Zařaďte se do provozu směrem na" -> "Zařaďte se do provozu", "Držte se vlevo směrem" -> "Držte se vlevo").
    out = out.replace(
        Regex("""(?:\s+(?:směrem\s+(?:na|k|ke|do)|směrem|směr|na|po|k|ke|do|on|onto|to|toward|towards))+\s*$""", RegexOption.IGNORE_CASE),
        "",
    ).trim()
    return out.takeIf { it.isNotEmpty() }
}

/** Road numbers in an instruction ("I-80", "US 50", "I/35", "D35", "E462", "A9", "M4"), for shields in the banner. */
object RoadRefs {
    private val czClassRe = Regex("""\b(I|II|III)/(\d{1,5}[A-Z]?)\b""")
    private val re = Regex("""\b(I-|US |CA |SR |State Route |Route |Hwy |Highway )(\d{1,4}[A-Z]?)\b|\b(A|B|M|E|N|D|R|SS)(\d{1,4}[A-Z]?)\b""")
    fun find(text: String): List<String> {
        val out = mutableListOf<String>()
        for (m in czClassRe.findAll(text)) {
            val ref = "${m.groupValues[1]}/${m.groupValues[2]}"
            if (ref !in out) out += ref
        }
        for (m in re.findAll(text)) {
            val ref = if (m.groupValues[1].isNotEmpty()) {
                val net = m.groupValues[1].trimEnd('-', ' ')
                val num = m.groupValues[2]
                when (net) {
                    "I" -> "I-$num"
                    "US" -> "US $num"
                    else -> "SR $num"
                }
            } else {
                m.groupValues[3] + m.groupValues[4]
            }
            if (ref !in out) out += ref
        }
        return out.take(3)
    }
}

/** A road number drawn like its sign: British blue or green plates, Interstate blue-and-red, US white, others plain. */
@Composable
fun RoadShield(ref: String) {
    val british = if (!Fmt.yards) null else when {
        Regex("^(M\\d+|A\\d+\\(M\\))$").matches(ref) -> true
        Regex("^A\\d+$").matches(ref) -> false
        else -> null
    }
    when {
        Regex("^(?:D|R)\\d+$").matches(ref) -> Box(
            Modifier.height(24.dp).clip(RoundedCornerShape(5.dp)).background(hex(0xD32F2F))
                .border(1.2.dp, Color.White, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(ref, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        Regex("^E\\d+$").matches(ref) -> Box(
            Modifier.height(24.dp).clip(RoundedCornerShape(5.dp)).background(hex(0x008751))
                .border(1.2.dp, Color.White, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(ref, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        Regex("^(?:I|II|III)/\\d+$").matches(ref) -> Box(
            Modifier.height(24.dp).clip(RoundedCornerShape(5.dp)).background(hex(0x0B57D0))
                .border(1.2.dp, Color.White, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(ref, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        }
        ref.startsWith("I-") -> {
            val n = ref.drop(2)
            Box(Modifier.size(if (n.length > 2) 40.dp else 32.dp, 32.dp).clip(ShieldShape).background(hex(0x003F87)).border(1.5.dp, Color.White, ShieldShape)) {
                Box(Modifier.fillMaxWidth().height(9.dp).background(hex(0xC8102E)))
                Text(n, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(top = 9.dp))
            }
        }
        ref.startsWith("US ") -> Box(Modifier.defaultMinSize(minWidth = 30.dp).height(30.dp).clip(ShieldShape).background(Color.White)
            .border(1.5.dp, Color.Black, ShieldShape).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
            Text(ref.drop(3), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
        british != null -> Box(Modifier.height(26.dp).clip(RoundedCornerShape(4.dp)).background(if (british) hex(0x0079C1) else hex(0x00703C))
            .padding(1.5.dp).border(1.dp, Color.White, RoundedCornerShape(3.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            // British plates: blue for motorways, green with yellow numbers for primary A roads.
            Text(ref, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = if (british) Color.White else hex(0xFFD200))
        }
        else -> Box(Modifier.height(26.dp).clip(RoundedCornerShape(5.dp)).background(Color.White).padding(1.5.dp)
            .border(1.5.dp, Color.Black, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text(if (ref.startsWith("SR ")) ref.drop(3) else ref, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.Black)
        }
    }
}

/** A shield outline: flat top with dips, sides curving into a point. */
private val ShieldShape = GenericShape { size, _ ->
    val w = size.width; val h = size.height
    moveTo(0f, h * 0.08f)
    quadraticTo(w * 0.25f, -h * 0.04f, w / 2, h * 0.06f)
    quadraticTo(w * 0.75f, -h * 0.04f, w, h * 0.08f)
    cubicTo(w * 1.05f, h * 0.6f, w * 0.8f, h * 0.95f, w / 2, h)
    cubicTo(w * 0.2f, h * 0.95f, -w * 0.05f, h * 0.6f, 0f, h * 0.08f)
    close()
}

internal fun guidanceInk(background: Color): Color =
    if (background.luminance() > 0.179f) Color.Black else Color.White

private fun pickLaneIndication(lane: Lane, turn: ManeuverType, exitAngle: Double?): String {
    if (!lane.valid || lane.indications.size <= 1) return lane.indications.firstOrNull() ?: "straight"
    var t = turn
    if (t == ManeuverType.ROUNDABOUT && exitAngle != null) {
        t = if (exitAngle > 200 && exitAngle < 340) ManeuverType.TURN_LEFT else if (exitAngle > 20 && exitAngle < 160) ManeuverType.TURN_RIGHT else ManeuverType.STRAIGHT
    }
    val want = when (t) {
        ManeuverType.TURN_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.RAMP_LEFT -> listOf("left", "sharp left", "slight left")
        ManeuverType.SLIGHT_LEFT, ManeuverType.FORK_LEFT, ManeuverType.KEEP_LEFT -> listOf("slight left", "left")
        ManeuverType.TURN_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.RAMP_RIGHT -> listOf("right", "sharp right", "slight right")
        ManeuverType.SLIGHT_RIGHT, ManeuverType.FORK_RIGHT, ManeuverType.KEEP_RIGHT -> listOf("slight right", "right")
        ManeuverType.UTURN -> listOf("uturn")
        else -> listOf("straight")
    }
    return want.firstOrNull { it in lane.indications } ?: lane.indications.firstOrNull() ?: "straight"
}

/** Horizon-style 3D trapezoidal perspective road lane panel with glowing active lane highlights. */
@Composable
internal fun PerspectiveLanePanel(
    lanes: List<Lane>,
    turn: ManeuverType,
    exitBearing: Double?,
    compact: Boolean = false,
    edgeToEdge: Boolean = false,
    highwayGreenHighlight: Boolean = false,
    showAdvice: Boolean = !compact,
) {
    val shown = lanes.take(6)
    if (shown.isEmpty()) return
    val accent = interfaceAccent
    val advice = remember(shown, czechUi) { LaneGuide.bannerAdvice(shown, czechUi) }
    val recommendedLabel = kt("Recommended lane", "Doporučený jízdní pruh")
    val otherLabel = kt("Other lane", "Jiný jízdní pruh")
    val panelShape = if (edgeToEdge) RectangleShape else RoundedCornerShape(14.dp)
    val amoledDark = LocalDark.current && AppSettings.amoledDark
    val panelBg = if (amoledDark) Color.Black else Color(0xFF132026)
    val roadColors = if (amoledDark) listOf(Color(0xFF0A0F13), Color(0xFF131C22)) else listOf(Color(0xFF1A2830), Color(0xFF22333D))

    Column(
        Modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(panelBg)
            .then(if (!edgeToEdge) Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), panelShape) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(if (compact) 48.dp else 86.dp),
        ) {
            val n = shown.size
            val boxW = maxWidth
            val boxH = maxHeight
            val topHighlight = if (highwayGreenHighlight) Color(0xFF2B826B).copy(alpha = 0.72f)
                else lerp(Color(0xFF2E856E), accent, 0.22f).copy(alpha = 0.68f)
            val botHighlight = if (highwayGreenHighlight) Color(0xFF4AC2A2).copy(alpha = 0.88f)
                else lerp(Color(0xFF49BE9E), accent, 0.22f).copy(alpha = 0.86f)

            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val topLeft = w * 0.13f
                val topRight = w * 0.87f
                val botLeft = w * 0.04f
                val botRight = w * 0.96f
                val topY = if (compact) 4.dp.toPx() else 7.dp.toPx()
                val botY = h - if (compact) 3.dp.toPx() else 5.dp.toPx()
                fun xTop(t: Float) = topLeft + (topRight - topLeft) * t
                fun xBot(t: Float) = botLeft + (botRight - botLeft) * t

                val roadPath = Path().apply {
                    moveTo(topLeft, topY)
                    lineTo(topRight, topY)
                    lineTo(botRight, botY)
                    lineTo(botLeft, botY)
                    close()
                }
                drawPath(
                    roadPath,
                    brush = Brush.verticalGradient(roadColors, startY = topY, endY = botY),
                )
                shown.forEachIndexed { i, lane ->
                    if (!lane.valid) return@forEachIndexed
                    val t0 = i / n.toFloat()
                    val t1 = (i + 1) / n.toFloat()
                    val lanePath = Path().apply {
                        moveTo(xTop(t0), topY)
                        lineTo(xTop(t1), topY)
                        lineTo(xBot(t1), botY)
                        lineTo(xBot(t0), botY)
                        close()
                    }
                    drawPath(
                        lanePath,
                        brush = Brush.verticalGradient(listOf(topHighlight, botHighlight), startY = topY, endY = botY),
                    )
                }
                val dashPx = if (compact) 4.dp.toPx() else 6.5.dp.toPx()
                val gapPx = if (compact) 3.5.dp.toPx() else 5.5.dp.toPx()
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f)
                val dividerWidth = if (compact) 1.3.dp.toPx() else 1.9.dp.toPx()
                for (i in 1 until n) {
                    val t = i / n.toFloat()
                    drawLine(
                        color = Color.White.copy(alpha = 0.88f),
                        start = Offset(xTop(t), topY),
                        end = Offset(xBot(t), botY),
                        strokeWidth = dividerWidth,
                        cap = StrokeCap.Round,
                        pathEffect = dashEffect,
                    )
                }
                val edgeWidth = if (compact) 1.7.dp.toPx() else 2.5.dp.toPx()
                drawLine(Color.White, Offset(topLeft, topY), Offset(botLeft, botY), strokeWidth = edgeWidth, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(topRight, topY), Offset(botRight, botY), strokeWidth = edgeWidth, cap = StrokeCap.Round)
            }

            val arrowSize = minOf(if (compact) 22.dp else 36.dp, (boxW * 0.76f / n) * 0.68f)
            shown.forEachIndexed { i, lane ->
                val centerFrac = 0.085f + 0.83f * ((i + 0.5f) / n.toFloat())
                val xOff = boxW * centerFrac - arrowSize / 2
                val yOff = boxH * 0.52f - arrowSize / 2
                Box(
                    Modifier
                        .offset(x = xOff, y = yOff)
                        .size(arrowSize)
                        .semantics { contentDescription = if (lane.valid) recommendedLabel else otherLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        laneIcon(pickLaneIndication(lane, turn, exitBearing)),
                        null,
                        tint = if (lane.valid) Color.White else Color.White.copy(alpha = 0.34f),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        if (showAdvice && advice.isNotBlank()) {
            Text(
                advice,
                color = Color.White.copy(alpha = 0.94f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** The bright arrow and contrasting tile both identify the recommended lanes. */
@Composable
fun LaneStrip(
    lanes: List<Lane>, turn: ManeuverType, exitAngle: Double?, tileSize: Dp = 42.dp,
    background: Color = Color.Unspecified,
    edgeToEdge: Boolean = false,
) {
    fun pick(lane: Lane): String = pickLaneIndication(lane, turn, exitAngle)
    val base = if (background != Color.Unspecified) background else interfaceSheet
    val ink = guidanceInk(base)
    val selectedInk = ink
    val selectedFill = (if (ink == Color.White) Color(0xFF2E343C) else Color(0xFFE0E3E9))
        .copy(alpha = 0.92f).compositeOver(base)
    val style = AppSettings.laneArrowStyle
    if (style == LaneArrowStyle.PERSPECTIVE) {
        PerspectiveLanePanel(lanes, turn, exitAngle, compact = tileSize <= 32.dp, edgeToEdge = false)
        return
    }
    val accentColor = interfaceAccent
    val accentInk = interfaceAccentText
    val recommendedLabel = kt("Recommended lane", "Doporučený jízdní pruh")
    val otherLabel = kt("Other lane", "Jiný jízdní pruh")
    BoxWithConstraints {
        val shown = lanes.take(6)
        if (shown.isEmpty()) return@BoxWithConstraints
        val spacing = if (style == LaneArrowStyle.HORIZON || style == LaneArrowStyle.HIGHWAY) 0.dp else 4.dp
        val tile = minOf(tileSize, (maxWidth - spacing * (shown.size - 1)) / shown.size.toFloat())
        if (tile <= 0.dp) return@BoxWithConstraints

        when (style) {
            LaneArrowStyle.PERSPECTIVE -> Unit
            LaneArrowStyle.HORIZON -> {
                val pillShape = RoundedCornerShape(14.dp)
                val amoledDark = LocalDark.current && AppSettings.amoledDark
                val capsuleBg = if (amoledDark) Color.Black else if (LocalDark.current) Color(0xFF151920) else Color(0xFF1E242E)
                val rowMod = if (edgeToEdge) {
                    Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                } else {
                    Modifier
                        .clip(pillShape)
                        .background(capsuleBg)
                        .border(1.dp, Color.White.copy(alpha = if (amoledDark) 0.22f else 0.14f), pillShape)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                }
                Row(
                    rowMod,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    shown.forEachIndexed { idx, lane ->
                        if (idx > 0) {
                            Box(Modifier.width(1.dp).height(tile * 0.62f).background(Color.White.copy(alpha = 0.16f)))
                        }
                        val cellModifier = if (lane.valid) {
                            Modifier.size(tile).background(accentColor.copy(alpha = 0.24f), RoundedCornerShape(10.dp))
                        } else Modifier.size(tile)
                        Box(
                            cellModifier.semantics { contentDescription = if (lane.valid) recommendedLabel else otherLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                laneIcon(pick(lane)),
                                null,
                                tint = if (lane.valid) Color.White else Color.White.copy(alpha = 0.34f),
                                modifier = Modifier.size(tile * if (lane.valid) 0.84f else 0.66f),
                            )
                        }
                    }
                }
            }
            LaneArrowStyle.HIGHWAY -> {
                val signBlue = Color(0xFF0B57D0)
                val signShape = RoundedCornerShape(10.dp)
                val rowMod = if (edgeToEdge) {
                    Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                } else {
                    Modifier
                        .clip(signShape)
                        .background(signBlue)
                        .border(1.5.dp, Color.White.copy(alpha = 0.88f), signShape)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                }
                Row(
                    rowMod,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    shown.forEachIndexed { idx, lane ->
                        if (idx > 0) {
                            Box(Modifier.width(1.dp).height(tile * 0.65f).background(Color.White.copy(alpha = 0.36f)))
                        }
                        Box(
                            Modifier.size(tile).semantics { contentDescription = if (lane.valid) recommendedLabel else otherLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                laneIcon(pick(lane)),
                                null,
                                tint = if (lane.valid) Color.White else Color.White.copy(alpha = 0.34f),
                                modifier = Modifier.size(tile * if (lane.valid) 0.84f else 0.64f),
                            )
                        }
                    }
                }
            }
            LaneArrowStyle.M3_TONAL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    shown.forEach { lane ->
                        val shape = RoundedCornerShape(tile * 0.32f)
                        val fill = if (lane.valid) accentColor.copy(alpha = 0.22f).compositeOver(base) else Color.Transparent
                        Box(
                            Modifier.size(tile)
                                .then(if (lane.valid) Modifier.background(fill, shape).border(1.dp, accentInk.copy(alpha = 0.55f), shape) else Modifier)
                                .semantics { contentDescription = if (lane.valid) recommendedLabel else otherLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                laneIcon(pick(lane)),
                                null,
                                tint = if (lane.valid) accentInk else ink.copy(alpha = 0.38f),
                                modifier = Modifier.size(tile * if (lane.valid) 0.84f else 0.66f),
                            )
                        }
                    }
                }
            }
            LaneArrowStyle.MINIMAL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    shown.forEach { lane ->
                        Box(
                            Modifier.size(tile).semantics { contentDescription = if (lane.valid) recommendedLabel else otherLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                laneIcon(pick(lane)),
                                null,
                                tint = if (lane.valid) accentInk else ink.copy(alpha = 0.30f),
                                modifier = Modifier.size(tile * if (lane.valid) 0.88f else 0.64f),
                            )
                        }
                    }
                }
            }
            LaneArrowStyle.STANDARD -> {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    shown.forEach { lane ->
                        val shape = RoundedCornerShape(tile * 0.26f)
                        val frame = if (lane.valid) Modifier.background(selectedFill, shape)
                            .border(1.dp, selectedInk.copy(alpha = 0.72f), shape) else Modifier
                        Box(
                            Modifier.size(tile).then(frame).semantics {
                                contentDescription = if (lane.valid) recommendedLabel else otherLabel
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                laneIcon(pick(lane)),
                                null,
                                tint = if (lane.valid) selectedInk else ink.copy(alpha = 0.44f),
                                modifier = Modifier.size(tile * if (lane.valid) 0.84f else 0.68f),
                            )
                        }
                    }
                }
            }
        }
    }
}

fun laneIcon(indication: String): ImageVector = when (indication) {
    "left" -> Icons.Filled.TurnLeft
    "sharp left" -> Icons.Filled.TurnSharpLeft
    "slight left" -> Icons.Filled.TurnSlightLeft
    "right" -> Icons.Filled.TurnRight
    "sharp right" -> Icons.Filled.TurnSharpRight
    "slight right" -> Icons.Filled.TurnSlightRight
    "uturn" -> Icons.Filled.UTurnLeft
    else -> Icons.Filled.ArrowUpward
}

/**
 * The roundabout as it really is: the way in at the bottom, every road around the circle, and
 * only your way round and out lit up. Without the real layout, the exits are spread evenly.
 */
@Composable
fun RoundaboutDiagram(
    shape: RoundaboutShape?, exit: Int?, clockwise: Boolean, modifier: Modifier = Modifier,
    inkColor: Color = Color.Unspecified, routeColor: Color = Color.Unspecified,
) {
    if (exit == null && (shape == null || shape.taken !in shape.exits.indices)) {
        Icon(Icons.Filled.Autorenew, "Roundabout", modifier = modifier,
            tint = if (routeColor != Color.Unspecified) routeColor else interfaceAccentText)
        return
    }
    val l = remember(shape, clockwise) {
        val known = shape?.takeIf { it.taken in it.exits.indices }
        if (known?.complete == true) known
        else RoundaboutShape(listOf(known?.exits?.get(known.taken) ?: 0.0), 0,
            clockwise = known?.clockwise ?: clockwise, complete = false)
    }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val font = LocalAppFont.current
    val lit = if (routeColor != Color.Unspecified) routeColor else interfaceAccentText
    val ink = if (inkColor != Color.Unspecified) inkColor else primaryText
    Canvas(modifier) {
        val w = size.width
        val c = Offset(w / 2, size.height / 2)
        val ring = w * 0.2f
        val edge = w * 0.47f
        fun pt(deg: Double, r: Float): Offset {
            val a = Math.toRadians(deg)
            return Offset(c.x + (sin(a) * r).toFloat(), c.y - (cos(a) * r).toFloat())
        }
        val faint = ink.copy(alpha = 0.26f)
        val roadW = w * 0.075f
        // Every road and the circle, dim.
        for (a in l.exits + 180.0) drawLine(faint, pt(a, ring), pt(a, edge), roadW, StrokeCap.Round)
        drawCircle(faint, ring, c, style = Stroke(roadW))
        // Yours: in from the bottom, round the way traffic goes, and out.
        val out = l.exits[l.taken]
        val sweep = l.turn(l.taken)
        val path = Path().apply {
            val s0 = pt(180.0, edge); moveTo(s0.x, s0.y)
            val s1 = pt(180.0, ring); lineTo(s1.x, s1.y)
            val steps = max((sweep / 6).toInt(), 2)
            val sign = if (l.clockwise) 1 else -1
            for (i in 1..steps) { val p = pt(180 + sign * sweep * i / steps, ring); lineTo(p.x, p.y) }
            val tip = pt(out, edge - w * 0.07f); lineTo(tip.x, tip.y)
        }
        drawPath(path, lit, style = Stroke(w * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // The arrowhead on the way out.
        val tip = pt(out, edge - w * 0.07f)
        val a = Math.toRadians(out)
        val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
        val side = Offset(-dir.y, dir.x)
        val hw = w * 0.12f; val len = w * 0.14f
        val base = tip - dir * 2f
        val head = Path().apply {
            val nose = base + dir * len; moveTo(nose.x, nose.y)
            val left = base + side * hw; lineTo(left.x, left.y)
            val right = base - side * hw; lineTo(right.x, right.y)
            close()
        }
        drawPath(head, lit)
        if (exit != null) {
            val t = measurer.measure("$exit", TextStyle(color = ink, fontWeight = FontWeight.ExtraBold, fontFamily = font,
                fontSize = (w * (if (exit >= 10) 0.23f else 0.31f) / density).sp))
            drawText(t, topLeft = Offset(c.x - t.size.width / 2, c.y - t.size.height / 2))
        }
    }
}

/** "+3 min" for a stop's detour; "On the way" when it costs next to nothing. */
fun detourShort(s: Double): String = if (s < 60) localizeLabel("On the way") else "+${Math.round(s / 60)} min"

fun detourColor(s: Double): Color = when {
    s < 180 -> Vela.open
    s < 600 -> hex(0xE37400)
    else -> Vela.closed
}
