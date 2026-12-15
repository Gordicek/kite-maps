@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.kite.*
import app.kite.core.Lane
import app.kite.core.LatLng
import app.kite.core.Maneuver
import app.kite.core.ManeuverType
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen 1:1 WYSIWYG layout studio rendered directly over the LIVE map in the main window.
 * Uses the exact same real-world insets, SearchBar/DrivingBanner/TripBar chrome, 48dp button slots,
 * and pixel-accurate spacing as BrowseOverlay and NavigationOverlay.
 */
@Composable
internal fun MapControlsEditorScreen(
    initialMode: MapControlMode = MapControlMode.BROWSE,
    onClose: () -> Unit = {},
) {
    val s = AppSettings
    val dark = LocalDark.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var selected by remember { mutableStateOf<MapControlId?>(null) }
    var draggingId by remember { mutableStateOf<MapControlId?>(null) }
    var dragPreviewX by remember { mutableFloatStateOf(0f) }
    var dragPreviewY by remember { mutableFloatStateOf(0f) }
    var activeGuideX by remember { mutableStateOf<Float?>(null) }
    var activeGuideY by remember { mutableStateOf<Float?>(null) }
    var activeSpacedFromY by remember { mutableStateOf<Float?>(null) }
    var draggingRoadAhead by remember { mutableStateOf(false) }
    var roadAheadPreviewY by remember { mutableFloatStateOf(s.roadAheadSideY(initialMode)) }
    var trayOpen by remember { mutableStateOf(false) }
    var chromeHidden by remember { mutableStateOf(false) }
    var snapEnabled by remember { mutableStateOf(true) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var liveStepY by remember { mutableFloatStateOf(MapControlsLayout.EQUAL_STEP_Y) }

    // Draft state: all edits stay in memory until the user explicitly taps Save.
    val draftLayouts = remember {
        mutableStateMapOf<MapControlMode, MapControlsLayout>().apply {
            MapControlMode.entries.forEach { put(it, s.controlsLayout(it)) }
        }
    }
    val draftRoadAheadOn = remember {
        mutableStateMapOf<MapControlMode, Boolean>().apply {
            MapControlMode.entries.forEach { put(it, s.roadAheadEnabled(it)) }
        }
    }
    val draftRoadAheadPos = remember {
        mutableStateMapOf<MapControlMode, RoadStripPosition>().apply {
            MapControlMode.entries.forEach { put(it, s.roadAheadPos(it)) }
        }
    }
    val draftRoadAheadY = remember {
        mutableStateMapOf<MapControlMode, Float>().apply {
            MapControlMode.entries.forEach { put(it, s.roadAheadSideY(it)) }
        }
    }
    val undoStacks = remember { mutableStateMapOf<MapControlMode, List<MapControlsLayout>>() }

    val layout = draftLayouts[mode] ?: s.controlsLayout(mode)
    val undoStack = undoStacks[mode].orEmpty()
    val available = remember(mode) { MapControlId.forMode(mode) }
    val roadAheadOn = draftRoadAheadOn[mode] ?: s.roadAheadEnabled(mode)
    val roadAheadPos = draftRoadAheadPos[mode] ?: s.roadAheadPos(mode)
    val savedRoadAheadY = draftRoadAheadY[mode] ?: s.roadAheadSideY(mode)

    val hasUnsavedChanges = MapControlMode.entries.any { m ->
        (draftLayouts[m] ?: s.controlsLayout(m)) != s.controlsLayout(m) ||
            (m.isNav && (
                (draftRoadAheadOn[m] ?: s.roadAheadEnabled(m)) != s.roadAheadEnabled(m) ||
                    (draftRoadAheadPos[m] ?: s.roadAheadPos(m)) != s.roadAheadPos(m) ||
                    abs((draftRoadAheadY[m] ?: s.roadAheadSideY(m)) - s.roadAheadSideY(m)) > 0.001f
                ))
    }

    LaunchedEffect(mode, savedRoadAheadY) {
        if (!draggingRoadAhead) roadAheadPreviewY = savedRoadAheadY
    }

    LaunchedEffect(mode) {
        selected = null
        draggingId = null
        activeGuideX = null
        activeGuideY = null
        activeSpacedFromY = null
        draggingRoadAhead = false
    }

    fun requestClose() {
        if (hasUnsavedChanges) confirmDiscard = true else onClose()
    }

    fun saveAllAndClose() {
        MapControlMode.entries.forEach { m ->
            val targetLayout = draftLayouts[m] ?: return@forEach
            s.setControlsLayout(m, targetLayout)
            if (m == MapControlMode.BROWSE) {
                s.parkingButton = MapControlId.PARKING in targetLayout
                s.nearbyDeparturesButton = MapControlId.DEPARTURES in targetLayout
            } else {
                draftRoadAheadOn[m]?.let { s.setRoadAheadEnabled(m, it) }
                draftRoadAheadPos[m]?.let { s.setRoadAheadPos(m, it) }
                draftRoadAheadY[m]?.let { s.setRoadAheadSideY(m, it) }
            }
        }
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        onClose()
    }

    androidx.activity.compose.BackHandler(onBack = ::requestClose)

    fun updateLayout(next: MapControlsLayout) {
        val current = draftLayouts[mode] ?: s.controlsLayout(mode)
        if (next != current) {
            undoStacks[mode] = (undoStacks[mode].orEmpty() + current).takeLast(25)
            draftLayouts[mode] = next
        }
    }

    // Real sample maneuver for authentic live-looking DrivingBanner preview in navigation modes
    val sampleTurn = remember(czechUi) {
        Maneuver(
            ManeuverType.TURN_RIGHT,
            kt("Turn right", "Odbočte vpravo"),
            LatLng(50.08, 14.42),
            0.0,
            340.0,
            road = kt("Main St", "Václavská"),
            lanes = listOf(Lane(listOf("left"), false), Lane(listOf("straight"), false), Lane(listOf("right"), true)),
        )
    }

    // Transparent over the REAL LIVE KiteMapSurface underneath!
    Box(Modifier.fillMaxSize()) {
        // Transparent touch interceptor so background clicks deselect active icon while keeping live map crystal clear
        Box(
            Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { selected = null },
        )

        val hideEditorChrome = chromeHidden || draggingId != null || draggingRoadAhead

        // Exact 1:1 runtime layout matching BrowseOverlay / NavigationOverlay
        if (!mode.isNav) {
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                // Authentic SearchBar chrome at the exact real Browse.kt position & style
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp, start = 14.dp, end = 14.dp)
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                    color = interfaceSheet.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)),
                    shadowElevation = 9.dp,
                    tonalElevation = 6.dp,
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(start = 8.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Search, null, tint = interfaceAccentText, modifier = Modifier.size(21.dp))
                        }
                        Text(
                            kt("Where to?", "Kam jedete?"),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = secondaryText,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(interfaceSurface),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Mic, null, tint = primaryText, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Clean-view preview of the real compact bottom dock (Map · Saved · Settings), non-interactive
                if (hideEditorChrome) {
                    Row(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp, vertical = 6.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = interfaceSheet.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)),
                            shadowElevation = 9.dp,
                            tonalElevation = 6.dp,
                            modifier = Modifier.fillMaxWidth().widthIn(max = 312.dp).height(50.dp),
                        ) {
                            Row(
                                Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf(
                                    Triple(Icons.Filled.Map, kt("Map", "Mapa"), true),
                                    Triple(Icons.Filled.Bookmark, kt("Saved", "Uložené"), false),
                                    Triple(Icons.Filled.Settings, kt("Settings", "Nastavení"), false),
                                ).forEach { (icon, title, on) ->
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(if (on) interfaceAccent.copy(alpha = if (dark) 0.22f else 0.14f) else Color.Transparent),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                                    ) {
                                        Icon(icon, title, tint = if (on) interfaceAccentText else secondaryText, modifier = Modifier.size(18.dp))
                                        Text(
                                            title,
                                            fontSize = 10.sp,
                                            lineHeight = 11.sp,
                                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                            color = if (on) interfaceAccentText else secondaryText,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 1:1 real-size interactive control canvas (EXACT same padding as Browse.kt)
                EditorDragCanvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 156.dp, bottom = 72.dp, start = 16.dp, end = 16.dp),
                    canvasKey = mode,
                    layout = layout,
                    selected = selected,
                    draggingId = draggingId,
                    dragPreviewX = dragPreviewX,
                    dragPreviewY = dragPreviewY,
                    activeGuideX = activeGuideX,
                    activeGuideY = activeGuideY,
                    activeSpacedFromY = activeSpacedFromY,
                    onStepY = { liveStepY = it },
                    onSelect = { selected = it },
                    onDragStart = { id, x, y ->
                        trayOpen = false
                        selected = id
                        draggingId = id
                        dragPreviewX = x
                        dragPreviewY = y
                    },
                    onDragSnap = { id, rawX, rawY, step ->
                        val current = draftLayouts[mode] ?: s.controlsLayout(mode)
                        if (snapEnabled) {
                            val snap = current.snapPosition(id, rawX, rawY, step)
                            dragPreviewX = snap.x
                            dragPreviewY = snap.y
                            activeGuideX = snap.guideX
                            activeGuideY = snap.guideY
                            activeSpacedFromY = snap.spacedFromY
                            snap.x to snap.y
                        } else {
                            val cx = rawX.coerceIn(0f, 1f)
                            val cy = rawY.coerceIn(0f, 1f)
                            dragPreviewX = cx
                            dragPreviewY = cy
                            activeGuideX = null
                            activeGuideY = null
                            activeSpacedFromY = null
                            cx to cy
                        }
                    },
                    onDragEnd = { id, finalX, finalY, step ->
                        val current = draftLayouts[mode] ?: s.controlsLayout(mode)
                        val moved = current.withMoved(id, finalX, finalY, snapEdges = snapEnabled, stepY = step)
                        updateLayout(moved)
                        draggingId = null
                        activeGuideX = null
                        activeGuideY = null
                        activeSpacedFromY = null
                    },
                    onDragCancel = {
                        draggingId = null
                        activeGuideX = null
                        activeGuideY = null
                        activeSpacedFromY = null
                    },
                )
            }
        } else {
            // Navigation mode (Drive / Bike / Walk) exact 1:1 Column matching NavigationOverlay!
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Authentic real DrivingBanner at the exact real Navigation.kt position
                Box(Modifier.padding(top = 4.dp, start = 12.dp, end = 12.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    DrivingBanner(sampleTurn, 340.0, null, compact = true, preview = false, onSteps = null)
                }

                // Live Road Ahead bar preview when positioned at TOP
                if (roadAheadOn && roadAheadPos == RoadStripPosition.TOP) {
                    RoadAheadGhostBar(
                        vertical = false,
                        modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth(),
                        onTap = {
                            val next = RoadStripPosition.entries[(roadAheadPos.ordinal + 1) % RoadStripPosition.entries.size]
                            draftRoadAheadPos[mode] = next
                        },
                    )
                }

                // 1:1 real-size middle stage matching Navigation.kt:282
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val stripH = maxHeight.coerceAtMost(240.dp)
                    val travelStripPx = with(density) { (maxHeight - stripH).coerceAtLeast(1.dp).toPx() }
                    val sideY = if (draggingRoadAhead) roadAheadPreviewY else savedRoadAheadY

                    // Center guide line while dragging vertical Road Ahead bar
                    if (draggingRoadAhead && abs(sideY - 0.5f) < 0.01f) {
                        val centerLineColor = interfaceAccent
                        Canvas(Modifier.fillMaxSize()) {
                            drawLine(centerLineColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 3f)
                        }
                    }

                    if (roadAheadOn && (roadAheadPos == RoadStripPosition.LEFT || roadAheadPos == RoadStripPosition.RIGHT)) {
                        val edge = if (roadAheadPos == RoadStripPosition.LEFT) Alignment.TopStart else Alignment.TopEnd
                        val latestTravel by rememberUpdatedState(travelStripPx)
                        val latestSavedY by rememberUpdatedState(savedRoadAheadY)
                        RoadAheadGhostBar(
                            vertical = true,
                            dragging = draggingRoadAhead,
                            modifier = Modifier
                                .align(edge)
                                .padding(horizontal = 10.dp)
                                .offset { IntOffset(0, (sideY * latestTravel).roundToInt()) }
                                .height(stripH)
                                .pointerInput(mode, roadAheadPos) {
                                    var rawY = 0f
                                    detectDragGestures(
                                        onDragStart = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            trayOpen = false
                                            draggingRoadAhead = true
                                            rawY = latestSavedY
                                            roadAheadPreviewY = rawY
                                        },
                                        onDragEnd = {
                                            draftRoadAheadY[mode] = roadAheadPreviewY
                                            draggingRoadAhead = false
                                        },
                                        onDragCancel = { draggingRoadAhead = false },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            rawY = (rawY + dragAmount.y / latestTravel).coerceIn(0f, 1f)
                                            // Magnetic snap to vertical center (0.5f), top (0f), bottom (1f)
                                            roadAheadPreviewY = when {
                                                abs(rawY - 0.5f) <= 0.045f -> 0.5f
                                                rawY <= 0.04f -> 0f
                                                rawY >= 0.96f -> 1f
                                                else -> rawY
                                            }
                                        },
                                    )
                                },
                            onTap = {
                                // Quick tap centers the side bar or cycles position if already centered
                                if (abs(savedRoadAheadY - 0.5f) > 0.02f) {
                                    draftRoadAheadY[mode] = 0.5f
                                } else {
                                    val next = RoadStripPosition.entries[(roadAheadPos.ordinal + 1) % RoadStripPosition.entries.size]
                                    draftRoadAheadPos[mode] = next
                                }
                            },
                        )
                    }

                    EditorDragCanvas(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp),
                        canvasKey = mode,
                        layout = layout,
                        selected = selected,
                        draggingId = draggingId,
                        dragPreviewX = dragPreviewX,
                        dragPreviewY = dragPreviewY,
                        activeGuideX = activeGuideX,
                        activeGuideY = activeGuideY,
                        activeSpacedFromY = activeSpacedFromY,
                        onStepY = { liveStepY = it },
                        onSelect = { selected = it },
                        onDragStart = { id, x, y ->
                            trayOpen = false
                            selected = id
                            draggingId = id
                            dragPreviewX = x
                            dragPreviewY = y
                        },
                        onDragSnap = { id, rawX, rawY, step ->
                            val current = draftLayouts[mode] ?: s.controlsLayout(mode)
                            if (snapEnabled) {
                                val snap = current.snapPosition(id, rawX, rawY, step)
                                dragPreviewX = snap.x
                                dragPreviewY = snap.y
                                activeGuideX = snap.guideX
                                activeGuideY = snap.guideY
                                activeSpacedFromY = snap.spacedFromY
                                snap.x to snap.y
                            } else {
                                val cx = rawX.coerceIn(0f, 1f)
                                val cy = rawY.coerceIn(0f, 1f)
                                dragPreviewX = cx
                                dragPreviewY = cy
                                activeGuideX = null
                                activeGuideY = null
                                activeSpacedFromY = null
                                cx to cy
                            }
                        },
                        onDragEnd = { id, finalX, finalY, step ->
                            val current = draftLayouts[mode] ?: s.controlsLayout(mode)
                            val moved = current.withMoved(id, finalX, finalY, snapEdges = snapEnabled, stepY = step)
                            updateLayout(moved)
                            draggingId = null
                            activeGuideX = null
                            activeGuideY = null
                            activeSpacedFromY = null
                        },
                        onDragCancel = {
                            draggingId = null
                            activeGuideX = null
                            activeGuideY = null
                            activeSpacedFromY = null
                        },
                    )
                }

                // Live Road Ahead bar preview when positioned at BOTTOM
                if (roadAheadOn && roadAheadPos == RoadStripPosition.BOTTOM) {
                    RoadAheadGhostBar(
                        vertical = false,
                        modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth(),
                        onTap = {
                            val next = RoadStripPosition.entries[(roadAheadPos.ordinal + 1) % RoadStripPosition.entries.size]
                            draftRoadAheadPos[mode] = next
                        },
                    )
                }

                // Authentic glass TripBar at exact 64.dp height
                Row(
                    Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 4.dp)
                        .fillMaxWidth()
                        .height(64.dp)
                        .glass(CircleShape)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Icon(Icons.Filled.Close, null, tint = if (dark) Color(0xFFFCA5A5) else Vela.closed, modifier = Modifier.size(26.dp))
                    Text("14:35   18 min · 14 km", color = primaryText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Icon(Icons.AutoMirrored.Filled.List, null, tint = primaryText, modifier = Modifier.size(24.dp))
                }
            }
        }

        // Floating M3 two-tier studio toolbar — auto-hides while dragging or when user taps Clean View!
        AnimatedVisibility(
            visible = !hideEditorChrome,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            enter = fadeIn(tween(150)) + slideInVertically(tween(170)) { -it / 2 },
            exit = fadeOut(tween(100)) + slideOutVertically(tween(120)) { -it / 2 },
        ) {
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .studioPanel()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = ::requestClose, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Close", "Zavřít"), tint = primaryText, modifier = Modifier.size(21.dp))
                }
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MapControlMode.entries.forEach { m ->
                        val active = m == mode
                        Box(
                            Modifier
                                .clip(CircleShape)
                                .background(if (active) interfaceAccent else interfaceChip)
                                .clickable { mode = m }
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                        ) {
                            Text(
                                m.title,
                                color = if (active) interfaceOnAccent else primaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(if (hasUnsavedChanges) interfaceAccent else interfaceChip)
                        .clickable { saveAllAndClose() }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Filled.Check,
                        null,
                        tint = if (hasUnsavedChanges) interfaceOnAccent else primaryText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        kt("Save", "Uložit"),
                        color = if (hasUnsavedChanges) interfaceOnAccent else primaryText,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            // Keep actions scrollable at large font scales.
            Row(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .fillMaxWidth()
                    .studioPanel()
                    .height(52.dp)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(if (undoStack.isNotEmpty()) interfaceChip else Color.Transparent)
                            .clickable(enabled = undoStack.isNotEmpty()) {
                                val prev = undoStack.lastOrNull() ?: return@clickable
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                undoStacks[mode] = undoStack.dropLast(1)
                                draftLayouts[mode] = prev
                                selected = null
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            kt("Undo", "Zpět"),
                            tint = if (undoStack.isNotEmpty()) primaryText else secondaryText.copy(alpha = 0.36f),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            kt("Undo", "Zpět"),
                            color = if (undoStack.isNotEmpty()) primaryText else secondaryText.copy(alpha = 0.36f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(if (snapEnabled) interfaceAccent.copy(alpha = 0.16f) else interfaceChip)
                            .border(
                                1.dp,
                                if (snapEnabled) interfaceAccent.copy(alpha = 0.55f) else Color.Transparent,
                                CircleShape,
                            )
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                snapEnabled = !snapEnabled
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            if (snapEnabled) Icons.Filled.GridOn else Icons.Filled.GridOff,
                            null,
                            tint = if (snapEnabled) interfaceAccentText else secondaryText,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            if (snapEnabled) kt("Snap", "Magnet") else kt("Free", "Volně"),
                            color = if (snapEnabled) interfaceAccentText else secondaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(interfaceChip)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                updateLayout(layout.withAlignedColumns(liveStepY))
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.AutoFixHigh, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                        Text(kt("Align", "Zarovnat"), color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(interfaceChip)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val packs = MapControlIconPack.entries
                                s.mapControlIconPack = packs[(s.mapControlIconPack.ordinal + 1) % packs.size]
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.AutoAwesomeMosaic, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                        Text(s.mapControlIconPack.shortLabel, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(interfaceChip)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val styles = MapControlIconStyle.entries
                                s.mapControlIconStyle = styles[(s.mapControlIconStyle.ordinal + 1) % styles.size]
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.Palette, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                        Text(s.mapControlIconStyle.shortLabel, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(interfaceChip)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val def = MapControlsLayout.defaultFor(mode)
                                updateLayout(def)
                                if (mode.isNav) {
                                    draftRoadAheadY[mode] = 0.5f
                                }
                                selected = null
                            }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.RestartAlt, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                        Text(kt("Reset", "Výchozí"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        }
        AnimatedVisibility(
            visible = chromeHidden && draggingId == null && !draggingRoadAhead,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                // Nav mode clears the TripBar; Browse mode clears the 50.dp dock preview below.
                .padding(bottom = if (mode.isNav) 76.dp else 68.dp),
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(100)),
        ) {
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .shadow(8.dp, CircleShape)
                    .glass(CircleShape, solid = true)
                    .clickable { chromeHidden = false }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Visibility, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                Text(
                    kt("Show tools", "Zobrazit ovládání"),
                    color = primaryText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // Bottom icon & Road Ahead tray — auto-hides while dragging or in clean preview mode!
        val sel = selected?.let(layout::get)
        AnimatedVisibility(
            visible = !hideEditorChrome,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(bottom = if (mode.isNav) 74.dp else 14.dp),
            enter = fadeIn(tween(150)) + slideInVertically(tween(170)) { it / 2 },
            exit = fadeOut(tween(100)) + slideOutVertically(tween(120)) { it / 2 },
        ) {
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(visible = sel != null && draggingId == null, enter = fadeIn(), exit = fadeOut()) {
                sel?.let { item ->
                    Row(
                        Modifier
                            .shadow(8.dp, CircleShape)
                            .clip(CircleShape)
                            .background(interfaceSheet.copy(alpha = 0.97f))
                            .border(1.dp, secondaryText.copy(alpha = 0.20f), CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(item.id.label, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        QuickSideChip(kt("L", "L"), item.x < 0.34f) {
                            updateLayout(layout.withMoved(item.id, 0f, item.y, snapEdges = false))
                        }
                        QuickSideChip(kt("C", "S"), item.x in 0.34f..0.66f) {
                            updateLayout(layout.withMoved(item.id, 0.5f, item.y, snapEdges = false))
                        }
                        QuickSideChip(kt("R", "P"), item.x > 0.66f) {
                            updateLayout(layout.withMoved(item.id, 1f, item.y, snapEdges = false))
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Vela.closed.copy(alpha = 0.16f))
                                .clickable {
                                    updateLayout(layout.withRemoved(item.id))
                                    selected = null
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Close, kt("Remove", "Odebrat"), tint = Vela.closed, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (!trayOpen) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier
                            .heightIn(min = 48.dp)
                            .shadow(10.dp, CircleShape)
                            .clip(CircleShape)
                            .background(interfaceAccent)
                            .clickable { trayOpen = true }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.KeyboardArrowUp, null, tint = interfaceOnAccent, modifier = Modifier.size(20.dp))
                        Text(
                            if (mode.isNav) kt("Edit buttons (${layout.items.size}/${available.size}) & Road Ahead", "Tlačítka (${layout.items.size}/${available.size}) a Lišta")
                            else kt("Edit buttons (${layout.items.size}/${available.size})", "Upravit tlačítka (${layout.items.size}/${available.size})"),
                            color = interfaceOnAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Row(
                        Modifier
                            .heightIn(min = 48.dp)
                            .shadow(8.dp, CircleShape)
                            .clip(CircleShape)
                            .background(interfaceSheet.copy(alpha = 0.96f))
                            .border(1.dp, secondaryText.copy(alpha = 0.22f), CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                chromeHidden = true
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.VisibilityOff, null, tint = primaryText, modifier = Modifier.size(20.dp))
                        Text(
                            kt("Hide", "Skrýt"),
                            color = primaryText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = trayOpen,
                enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 2 },
                exit = fadeOut(tween(110)) + slideOutVertically(tween(130)) { it / 2 },
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .shadow(14.dp, RoundedCornerShape(28.dp))
                        .clip(RoundedCornerShape(28.dp))
                        .background(interfaceSheet.copy(alpha = 0.98f))
                        .border(1.dp, secondaryText.copy(alpha = 0.18f), RoundedCornerShape(28.dp))
                        .padding(top = 8.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Tap handle to quickly collapse
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clickable { trayOpen = false }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(secondaryText.copy(alpha = 0.35f)),
                        )
                    }
                    if (mode.isNav) {
                        ToggleRow(kt("Match guidance card", "Barvy navigační karty"), Icons.Filled.Palette,
                            0x2563EB, s.matchGuidanceControls,
                            detail = kt("Apply to map buttons and Road Ahead.", "Pro tlačítka mapy a lištu před vámi.")) {
                            s.matchGuidanceControls = it
                        }
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    kt("Ahead bar:", "Lišta před vámi:"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = secondaryText,
                                )
                                QuickSideChip(kt("Off", "Skrytá"), !roadAheadOn) { draftRoadAheadOn[mode] = false }
                                listOf(
                                    RoadStripPosition.BOTTOM to kt("Bottom", "Dole"),
                                    RoadStripPosition.TOP to kt("Top", "Nahoře"),
                                    RoadStripPosition.LEFT to kt("Left", "Vlevo"),
                                    RoadStripPosition.RIGHT to kt("Right", "Vpravo"),
                                ).forEach { (pos, label) ->
                                    QuickSideChip(label, roadAheadOn && roadAheadPos == pos) {
                                        draftRoadAheadOn[mode] = true
                                        draftRoadAheadPos[mode] = pos
                                    }
                                }
                            }
                            if (roadAheadOn && (roadAheadPos == RoadStripPosition.LEFT || roadAheadPos == RoadStripPosition.RIGHT)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        kt("Vertical position", "Svislá poloha"),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = secondaryText,
                                    )
                                    Slider(
                                        value = savedRoadAheadY,
                                        onValueChange = { raw ->
                                            val snapped = if (abs(raw - 0.5f) <= 0.04f) 0.5f else raw
                                            draftRoadAheadY[mode] = snapped
                                        },
                                        modifier = Modifier.weight(1f).height(26.dp),
                                    )
                                    QuickSideChip(kt("Center", "Střed"), abs(savedRoadAheadY - 0.5f) < 0.02f) {
                                        draftRoadAheadY[mode] = 0.5f
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                kt("Map buttons (${layout.items.size}/${available.size})",
                                    "Tlačítka na mapě (${layout.items.size}/${available.size})"),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                            )
                            Text(
                                kt("Tap to show/hide · Drag freely on map", "Klepnutím přidej · Přetáhni kamkoliv"),
                                fontSize = 11.5.sp,
                                color = secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (mode.isNav) {
                            FilledTonalButton(
                                onClick = {
                                    updateLayout(MapControlsLayout(layout.items.map { item -> item.copy(x = 1f - item.x) }))
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 42.dp),
                                shape = CircleShape,
                            ) {
                                Icon(Icons.Filled.SwapHoriz, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(kt("Swap", "Prohodit"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        FilledTonalButton(
                            onClick = { trayOpen = false },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.heightIn(min = 44.dp),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.KeyboardArrowDown, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(kt("Hide", "Skrýt"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(available, key = { it.name }) { id ->
                            val present = id in layout
                            val chipBg by animateColorAsState(
                                if (present) interfaceAccent.copy(alpha = 0.14f) else interfaceSurface,
                                tween(150),
                                label = "chipBg",
                            )
                            Column(
                                Modifier
                                    .width(92.dp)
                                    .height(78.dp)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(chipBg)
                                    .border(
                                        width = if (present) 2.dp else 1.dp,
                                        color = if (present) interfaceAccent else secondaryText.copy(alpha = 0.22f),
                                        shape = RoundedCornerShape(18.dp),
                                    )
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (present) {
                                            updateLayout(layout.withRemoved(id))
                                            if (selected == id) selected = null
                                        } else {
                                            updateLayout(layout.withAdded(id, mode, liveStepY))
                                            selected = id
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(if (present) interfaceAccent.copy(alpha = 0.18f) else interfaceChip),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            MapControlIcons.iconFor(id),
                                            null,
                                            tint = if (present) interfaceAccentText else secondaryText,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Icon(
                                        if (present) Icons.Filled.CheckCircle else Icons.Filled.AddCircleOutline,
                                        null,
                                        tint = if (present) interfaceAccent else secondaryText.copy(alpha = 0.6f),
                                        modifier = Modifier.align(Alignment.TopEnd).size(16.dp),
                                    )
                                }
                                Text(
                                    id.label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (present) FontWeight.Bold else FontWeight.Medium,
                                    color = primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        if (confirmDiscard) {
            AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                containerColor = interfaceSheet,
                title = {
                    Text(
                        kt("Save layout changes?", "Uložit změny rozložení?"),
                        color = primaryText,
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Text(
                        kt(
                            "You have unsaved button layout changes. Would you like to save them before leaving?",
                            "Máte neuložené úpravy tlačítek na mapě. Chcete je před odchodem uložit?",
                        ),
                        color = secondaryText,
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmDiscard = false
                            saveAllAndClose()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = interfaceAccent,
                            contentColor = interfaceOnAccent,
                        ),
                    ) {
                        Text(kt("Save", "Uložit"), fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            confirmDiscard = false
                            onClose()
                        },
                    ) {
                        Text(kt("Discard", "Zahodit"), color = Vela.closed, fontWeight = FontWeight.SemiBold)
                    }
                },
            )
        }
    }
}

@Composable
private fun RoadAheadGhostBar(
    vertical: Boolean,
    modifier: Modifier,
    dragging: Boolean = false,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val borderColor = if (dragging) interfaceAccent else interfaceAccent.copy(alpha = 0.78f)
    if (vertical) {
        Column(
            modifier
                .width(50.dp)
                .shadow(if (dragging) 10.dp else 4.dp, shape)
                .clip(shape)
                .background(interfaceSheet.copy(alpha = 0.92f))
                .border(if (dragging) 2.dp else 1.5.dp, borderColor, shape)
                .clickable(onClick = onTap)
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(Icons.Filled.Traffic, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(17.dp))
            Icon(Icons.Filled.UnfoldMore, kt("Drag vertically", "Posunout svisle"), tint = interfaceAccentText, modifier = Modifier.size(18.dp))
            Box(Modifier.width(3.dp).weight(1f).padding(vertical = 4.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.5f)))
            Icon(Icons.Filled.Speed, null, tint = interfaceAccentText, modifier = Modifier.size(17.dp))
        }
    } else {
        Row(
            modifier
                .height(42.dp)
                .clip(shape)
                .background(interfaceSheet.copy(alpha = 0.92f))
                .border(1.5.dp, borderColor, shape)
                .clickable(onClick = onTap)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Speed, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
            Box(Modifier.height(3.dp).weight(1f).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.5f)))
            Text(
                kt("Road Ahead (tap to move)", "Lišta před vámi (klepnutím přesunout)"),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = primaryText,
            )
            Icon(Icons.Filled.Traffic, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun EditorDragCanvas(
    modifier: Modifier,
    canvasKey: Any,
    layout: MapControlsLayout,
    selected: MapControlId?,
    draggingId: MapControlId?,
    dragPreviewX: Float,
    dragPreviewY: Float,
    activeGuideX: Float?,
    activeGuideY: Float?,
    activeSpacedFromY: Float?,
    onStepY: (Float) -> Unit,
    onSelect: (MapControlId) -> Unit,
    onDragStart: (MapControlId, Float, Float) -> Unit,
    onDragSnap: (MapControlId, Float, Float, Float) -> Pair<Float, Float>,
    onDragEnd: (MapControlId, Float, Float, Float) -> Unit,
    onDragCancel: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val accentColor = interfaceAccent
    val dark = LocalDark.current
    val controlSize = 48.dp

    BoxWithConstraints(modifier) {
        val fabPx = with(density) { controlSize.toPx() }
        val gapPx = with(density) { 10.dp.toPx() }
        val travelX = (constraints.maxWidth - fabPx).coerceAtLeast(1f)
        val travelY = (constraints.maxHeight - fabPx).coerceAtLeast(1f)
        val stepY = ((fabPx + gapPx) / travelY).coerceIn(0.08f, 0.16f)

        LaunchedEffect(stepY) { onStepY(stepY) }

        Canvas(Modifier.fillMaxSize()) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
            val railColor = accentColor.copy(alpha = if (dark) 0.28f else 0.22f)
            val leftCenter = fabPx / 2f
            val rightCenter = size.width - fabPx / 2f
            val midCenter = size.width / 2f
            drawLine(railColor, Offset(leftCenter, 0f), Offset(leftCenter, size.height), strokeWidth = 2f, pathEffect = dash)
            drawLine(railColor, Offset(rightCenter, 0f), Offset(rightCenter, size.height), strokeWidth = 2f, pathEffect = dash)
            drawLine(railColor.copy(alpha = railColor.alpha * 0.65f), Offset(midCenter, 0f), Offset(midCenter, size.height), strokeWidth = 1.5f, pathEffect = dash)

            if (draggingId != null) {
                val guideColor = accentColor.copy(alpha = 0.92f)
                activeGuideX?.let { gx ->
                    val x = gx * travelX + fabPx / 2f
                    drawLine(guideColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
                }
                activeGuideY?.let { gy ->
                    val y = gy * travelY + fabPx / 2f
                    drawLine(guideColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f)
                }
                val fromY = activeSpacedFromY
                val curY = activeGuideY
                if (fromY != null && curY != null) {
                    val x = (activeGuideX ?: dragPreviewX) * travelX + fabPx / 2f
                    val y1 = fromY * travelY + fabPx / 2f
                    val y2 = curY * travelY + fabPx / 2f
                    drawLine(Color(0xFFF59E0B), Offset(x, y1), Offset(x, y2), strokeWidth = 4f)
                }
            }
        }

        val measuredSizes = remember { mutableStateMapOf<MapControlId, IntSize>() }
        val defaultSpeedSize = with(density) { IntSize(68.dp.roundToPx(), 106.dp.roundToPx()) }
        val latestLayout by rememberUpdatedState(layout)
        val latestSelected by rememberUpdatedState(selected)
        val latestStepY by rememberUpdatedState(stepY)
        val latestOnSelect by rememberUpdatedState(onSelect)
        val latestOnDragStart by rememberUpdatedState(onDragStart)
        val latestOnDragSnap by rememberUpdatedState(onDragSnap)
        val latestOnDragEnd by rememberUpdatedState(onDragEnd)
        val latestOnDragCancel by rememberUpdatedState(onDragCancel)
        val canvasWidth = constraints.maxWidth
        val canvasHeight = constraints.maxHeight
        val touchSlopPx = with(density) { 6.dp.toPx() }

        // Parent-space pointer gesture: dragging NEVER shifts the pointer coordinate origin,
        // and all callbacks go through rememberUpdatedState so edits NEVER revert to stale state!
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(canvasKey, canvasWidth, canvasHeight) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val items = latestLayout.items
                        fun rectFor(placed: PlacedMapControl): Triple<Float, Float, IntSize> {
                            val sz = measuredSizes[placed.id]
                                ?: if (placed.id == MapControlId.SPEEDOMETER) defaultSpeedSize
                                else IntSize(fabPx.roundToInt(), fabPx.roundToInt())
                            val tx = (canvasWidth - sz.width).toFloat().coerceAtLeast(1f)
                            val ty = (canvasHeight - sz.height).toFloat().coerceAtLeast(1f)
                            return Triple(placed.x * tx, placed.y * ty, sz)
                        }
                        val pad = with(density) { 8.dp.toPx() }
                        val hit = items
                            .sortedByDescending { if (it.id == latestSelected) 1 else 0 }
                            .firstOrNull { placed ->
                                val (px, py, sz) = rectFor(placed)
                                down.position.x in (px - pad)..(px + sz.width + pad) &&
                                    down.position.y in (py - pad)..(py + sz.height + pad)
                            } ?: return@awaitEachGesture

                        val (_, _, hitSz) = rectFor(hit)
                        val hitTravelX = (canvasWidth - hitSz.width).toFloat().coerceAtLeast(1f)
                        val hitTravelY = (canvasHeight - hitSz.height).toFloat().coerceAtLeast(1f)
                        val startX = hit.x
                        val startY = hit.y
                        var curX = startX
                        var curY = startY
                        val downPos = down.position
                        var moved = false
                        down.consume()

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: run {
                                if (moved) latestOnDragCancel()
                                break
                            }
                            if (!change.pressed) {
                                change.consume()
                                if (moved) latestOnDragEnd(hit.id, curX, curY, latestStepY) else latestOnSelect(hit.id)
                                break
                            }
                            val dx = change.position.x - downPos.x
                            val dy = change.position.y - downPos.y
                            if (!moved && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) >= touchSlopPx) {
                                moved = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                latestOnDragStart(hit.id, startX, startY)
                            }
                            if (moved) {
                                change.consume()
                                val rawX = (startX + dx / hitTravelX).coerceIn(0f, 1f)
                                val rawY = (startY + dy / hitTravelY).coerceIn(0f, 1f)
                                val (sx, sy) = latestOnDragSnap(hit.id, rawX, rawY, latestStepY)
                                curX = sx
                                curY = sy
                            }
                        }
                    }
                },
        ) {
            layout.items.forEach { placed ->
                key(placed.id) {
                    val isSpeed = placed.id == MapControlId.SPEEDOMETER
                    val itemSize = measuredSizes[placed.id] ?: if (isSpeed) defaultSpeedSize else IntSize(fabPx.roundToInt(), fabPx.roundToInt())
                    val itemTravelX = (canvasWidth - itemSize.width).toFloat().coerceAtLeast(1f)
                    val itemTravelY = (canvasHeight - itemSize.height).toFloat().coerceAtLeast(1f)
                    val isDragging = draggingId == placed.id
                    val isSelected = selected == placed.id
                    val currentX = if (isDragging) dragPreviewX else placed.x
                    val currentY = if (isDragging) dragPreviewY else placed.y
                    val scale by animateFloatAsState(if (isDragging) 1.08f else if (isSelected) 1.04f else 1f, tween(110), label = "ctrlScale")

                    val itemModifier = Modifier
                        .zIndex(if (isDragging) 10f else if (isSelected) 5f else 1f)
                        .onSizeChanged { if (it.width > 0 && it.height > 0) measuredSizes[placed.id] = it }
                        .offset {
                            IntOffset(
                                (currentX * itemTravelX).roundToInt(),
                                (currentY * itemTravelY).roundToInt(),
                            )
                        }
                        .graphicsLayer { scaleX = scale; scaleY = scale }

                    if (isSpeed) {
                        Box(
                            itemModifier
                                .clip(RoundedCornerShape(18.dp))
                                .then(
                                    if (isDragging || isSelected) Modifier.border(2.5.dp, interfaceAccent, RoundedCornerShape(18.dp))
                                    else Modifier,
                                ),
                        ) {
                            SpeedBadge(mps = 13.9, limitKmh = 50.0, reliable = true)
                        }
                    } else androidx.compose.runtime.CompositionLocalProvider(
                        LocalGuidanceControls provides ((canvasKey as? MapControlMode)?.isNav == true && AppSettings.matchGuidanceControls)
                    ) {
                        val ctrlShape = mapControlButtonShape()
                        Box(
                            itemModifier
                                .size(controlSize)
                                .shadow(if (isDragging) 12.dp else 4.dp, ctrlShape)
                                .then(if (isDragging || isSelected) Modifier.clip(ctrlShape)
                                    .background(interfaceAccent).border(2.dp, interfaceOnAccent, ctrlShape)
                                    else Modifier.mapButtonSurface(ctrlShape)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                MapControlIcons.iconFor(placed.id),
                                placed.id.label,
                                tint = if (isDragging || isSelected) interfaceOnAccent else mapControlIconTint(placed.id),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickSideChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (active) interfaceAccent else interfaceChip)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(
            label,
            color = if (active) interfaceOnAccent else primaryText,
            fontSize = KType.caption2,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/**
 * Places live map controls according to the user's saved [MapControlsLayout] inside the available
 * safe-area [BoxWithConstraints]. Fixed controls use a [controlSize] slot while variable-size widgets
 * (such as the speedometer) are measured dynamically so edges stay flush without clipping.
 */
@Composable
internal fun FloatingMapControlsLayer(
    layout: MapControlsLayout,
    visibleIds: Set<MapControlId>,
    modifier: Modifier = Modifier,
    controlSize: Dp = 48.dp,
    guidance: Boolean = false,
    stripLeft: Boolean? = null,
    stripHeight: Dp = 0.dp,
    stripY: Float = 0.5f,
    strip: @Composable (Dp) -> Unit = {},
    render: @Composable (placed: PlacedMapControl) -> Unit,
) {
    val active = remember(layout, visibleIds) {
        layout.items.filter { it.id in visibleIds }
    }
    if (active.isEmpty() && stripLeft == null) return
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val fabPx = with(density) { controlSize.toPx() }
        val defaultSpeedSize = with(density) { IntSize(68.dp.roundToPx(), 106.dp.roundToPx()) }
        val gap = with(density) { 6.dp.roundToPx() }
        val measuredSizes = remember { mutableStateMapOf<MapControlId, IntSize>() }
        val buttonSize = IntSize(fabPx.roundToInt(), fabPx.roundToInt())
        val sizes = active.associate { ctrl ->
            ctrl.id to (measuredSizes[ctrl.id] ?: if (ctrl.id == MapControlId.SPEEDOMETER) defaultSpeedSize else buttonSize)
        }
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val (road, resolvedOffsets) = remember(active, w, h, sizes, density, stripLeft, stripHeight, stripY) {
            fun target(ctrl: PlacedMapControl): ControlSlot {
                val sz = sizes.getValue(ctrl.id)
                return ControlSlot((ctrl.x * (w - sz.width)).roundToInt(), (ctrl.y * (h - sz.height)).roundToInt(),
                    sz.width, sz.height)
            }
            val busy = mutableListOf<ControlSlot>()
            val speed = active.find { it.id == MapControlId.SPEEDOMETER }?.let { target(it).place(w, h, gap, busy) }
            if (speed != null) busy.add(speed)
            val reserved = stripLeft?.let { left ->
                with(density) {
                    ControlSlot.roadStrip(w, h, left, 72.dp.roundToPx(), stripHeight.roundToPx(),
                        54.dp.roundToPx(), gap, stripY, speed)
                }
            }
            if (reserved != null) busy.add(reserved)
            reserved to active.map { ctrl ->
                val slot = if (ctrl.id == MapControlId.SPEEDOMETER) requireNotNull(speed)
                    else target(ctrl).place(w, h, gap, busy).also { busy.add(it) }
                ctrl to slot
            }
        }
        if (road != null) {
            val height = with(density) { road.height.toDp() }
            Box(Modifier.offset { IntOffset(road.x, road.y) }.size(with(density) { road.width.toDp() }, height),
                contentAlignment = if (stripLeft == true) Alignment.CenterStart else Alignment.CenterEnd) {
                strip(height)
            }
        }
        for ((placed, offset) in resolvedOffsets) {
            val baseMod = Modifier
                .onSizeChanged { if (it.width > 0 && it.height > 0) measuredSizes[placed.id] = it }
                .offset { IntOffset(offset.x, offset.y) }
            val slotMod = if (placed.id == MapControlId.SPEEDOMETER) baseMod else baseMod.size(controlSize)
            Box(
                slotMod,
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalGuidanceControls provides (guidance && AppSettings.matchGuidanceControls)
                ) { render(placed) }
            }
        }
    }
}
