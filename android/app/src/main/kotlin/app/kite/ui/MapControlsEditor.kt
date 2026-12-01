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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen 1:1 WYSIWYG layout studio for map controls & Road Ahead bar.
 * Runs edge-to-edge at exact phone screen size with the exact same insets, 48dp button slots,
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
    var trayOpen by remember { mutableStateOf(true) }
    var liveStepY by remember { mutableFloatStateOf(MapControlsLayout.EQUAL_STEP_Y) }

    val layout = s.controlsLayout(mode)
    val available = remember(mode) { MapControlId.forMode(mode) }
    val roadAheadOn = s.roadAheadEnabled(mode)
    val roadAheadPos = s.roadAheadPos(mode)

    LaunchedEffect(mode) {
        selected = null
        draggingId = null
        activeGuideX = null
        activeGuideY = null
        activeSpacedFromY = null
    }

    fun updateLayout(next: MapControlsLayout) {
        s.setControlsLayout(mode, next)
        if (mode == MapControlMode.BROWSE) {
            s.parkingButton = MapControlId.PARKING in next
            s.nearbyDeparturesButton = MapControlId.DEPARTURES in next
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(interfaceSheet)) {
            // Real full-screen map background matching active theme
            MapAppearanceScene(mapPalette(dark), Modifier.fillMaxSize())
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (dark) 0.14f else 0.04f))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { selected = null },
            )

            // Exact 1:1 runtime layout skeleton matching BrowseOverlay / NavigationOverlay
            if (!mode.isNav) {
                // Browse mode ghost chrome + 1:1 controls canvas (top=156dp, bottom=86dp, horizontal=16dp)
                Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    // Ghost search bar + category strip at exact BrowseOverlay height
                    Column(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(top = 64.dp, start = 16.dp, end = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(CircleShape)
                                .background(interfaceSheet.copy(alpha = 0.50f)),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                kt("Search bar area", "Vyhledávání"),
                                color = secondaryText.copy(alpha = 0.7f),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(start = 18.dp),
                            )
                        }
                    }

                    // 1:1 real-size interactive control canvas (EXACT same padding as Browse.kt:137)
                    EditorDragCanvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 156.dp, bottom = 86.dp, start = 16.dp, end = 16.dp),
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
                            val snap = layout.snapPosition(id, rawX, rawY, step)
                            dragPreviewX = snap.x
                            dragPreviewY = snap.y
                            activeGuideX = snap.guideX
                            activeGuideY = snap.guideY
                            activeSpacedFromY = snap.spacedFromY
                        },
                        onDragEnd = { id, step ->
                            val moved = layout.withMoved(id, dragPreviewX, dragPreviewY, snapEdges = true, stepY = step)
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
                // Navigation mode (Drive / Bike / Walk) exact 1:1 Column matching Navigation.kt:180-411
                Column(
                    Modifier
                        .fillMaxSize()
                        .systemBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Ghost turn banner slot (leaves room for the floating studio bar cleanly)
                    Box(
                        Modifier
                            .padding(top = 56.dp, start = 12.dp, end = 12.dp)
                            .fillMaxWidth()
                            .height(64.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(Vela.teal.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Filled.TurnRight, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            Text(
                                "${mode.title} · ${kt("Turn banner area", "Navigační panel")}",
                                color = Color.White.copy(alpha = 0.92f),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    // Live Road Ahead bar preview when positioned at TOP
                    if (roadAheadOn && roadAheadPos == RoadStripPosition.TOP) {
                        RoadAheadGhostBar(
                            vertical = false,
                            modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth(),
                            onTap = {
                                val next = RoadStripPosition.entries[(roadAheadPos.ordinal + 1) % RoadStripPosition.entries.size]
                                s.setRoadAheadPos(mode, next)
                            },
                        )
                    }

                    // 1:1 real-size middle map stage matching Navigation.kt:284
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (roadAheadOn && (roadAheadPos == RoadStripPosition.LEFT || roadAheadPos == RoadStripPosition.RIGHT)) {
                            val edge = if (roadAheadPos == RoadStripPosition.LEFT) Alignment.CenterStart else Alignment.CenterEnd
                            RoadAheadGhostBar(
                                vertical = true,
                                modifier = Modifier
                                    .align(edge)
                                    .padding(horizontal = 10.dp)
                                    .height(maxHeight.coerceAtMost(240.dp)),
                                onTap = {
                                    val next = RoadStripPosition.entries[(roadAheadPos.ordinal + 1) % RoadStripPosition.entries.size]
                                    s.setRoadAheadPos(mode, next)
                                },
                            )
                        }

                        EditorDragCanvas(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp),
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
                                val snap = layout.snapPosition(id, rawX, rawY, step)
                                dragPreviewX = snap.x
                                dragPreviewY = snap.y
                                activeGuideX = snap.guideX
                                activeGuideY = snap.guideY
                                activeSpacedFromY = snap.spacedFromY
                            },
                            onDragEnd = { id, step ->
                                val moved = layout.withMoved(id, dragPreviewX, dragPreviewY, snapEdges = true, stepY = step)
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
                                s.setRoadAheadPos(mode, next)
                            },
                        )
                    }

                    // Ghost TripBar at exact 64.dp height
                    Box(
                        Modifier
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 4.dp)
                            .fillMaxWidth()
                            .height(64.dp)
                            .clip(CircleShape)
                            .background(interfaceSheet.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            kt("ETA & trip bar (1:1 scale)", "Spodní lišta příjezdu (1:1)"),
                            color = secondaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Floating compact top studio toolbar (overlaps status/top chrome only, zero canvas shrinkage!)
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(interfaceSheet.copy(alpha = 0.94f))
                        .border(1.dp, secondaryText.copy(alpha = 0.18f), CircleShape)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = onClose, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Done", "Hotovo"), tint = primaryText, modifier = Modifier.size(22.dp))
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
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    m.title,
                                    color = if (active) interfaceOnAccent else primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            updateLayout(layout.withAlignedColumns(liveStepY))
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.AutoFixHigh, kt("Align & space evenly", "Zarovnat"), tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                    }
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            s.resetControlsLayout(mode)
                            if (mode == MapControlMode.BROWSE) {
                                s.parkingButton = true
                                s.nearbyDeparturesButton = true
                            }
                            selected = null
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Filled.RestartAlt, kt("Reset", "Obnovit"), tint = secondaryText, modifier = Modifier.size(20.dp))
                    }
                }

                // Selected button quick action pill (snap Left / Center / Right / Remove)
                val sel = selected?.let(layout::get)
                AnimatedVisibility(visible = sel != null && draggingId == null, enter = fadeIn(), exit = fadeOut()) {
                    sel?.let { item ->
                        Row(
                            Modifier
                                .align(Alignment.CenterHorizontally)
                                .shadow(6.dp, CircleShape)
                                .clip(CircleShape)
                                .background(interfaceSheet.copy(alpha = 0.96f))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(item.id.label, color = primaryText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Vela.closed.copy(alpha = 0.16f))
                                    .clickable {
                                        updateLayout(layout.withRemoved(item.id))
                                        selected = null
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Close, kt("Remove", "Odebrat"), tint = Vela.closed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Floating bottom palette toggle + expandable drawer (stays out of the way during drags!)
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVisibility(
                    visible = trayOpen,
                    enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 2 },
                    exit = fadeOut(tween(110)) + slideOutVertically(tween(130)) { it / 2 },
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .shadow(10.dp, RoundedCornerShape(24.dp))
                            .clip(RoundedCornerShape(24.dp))
                            .background(interfaceSheet.copy(alpha = 0.96f))
                            .border(1.dp, secondaryText.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Road Ahead position control (for Drive / Bike / Walk navigation modes)
                        if (mode.isNav) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    kt("Ahead bar:", "Lišta před vámi:"),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = secondaryText,
                                )
                                QuickSideChip(kt("Off", "Skrytá"), !roadAheadOn) {
                                    s.setRoadAheadEnabled(mode, false)
                                }
                                listOf(
                                    RoadStripPosition.BOTTOM to kt("Bottom", "Dole"),
                                    RoadStripPosition.TOP to kt("Top", "Nahoře"),
                                    RoadStripPosition.LEFT to kt("Left", "Vlevo"),
                                    RoadStripPosition.RIGHT to kt("Right", "Vpravo"),
                                ).forEach { (pos, label) ->
                                    QuickSideChip(label, roadAheadOn && roadAheadPos == pos) {
                                        s.setRoadAheadEnabled(mode, true)
                                        s.setRoadAheadPos(mode, pos)
                                    }
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                kt("Buttons (${layout.items.size}/${available.size}) · drag anywhere 1:1",
                                    "Tlačítka (${layout.items.size}/${available.size}) · přetáhněte 1:1"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = secondaryText,
                            )
                            Text(
                                kt("Hide", "Skrýt"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = interfaceAccentText,
                                modifier = Modifier.clickable { trayOpen = false }.padding(horizontal = 4.dp),
                            )
                        }

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(available, key = { it.name }) { id ->
                                val present = id in layout
                                val chipBg by animateColorAsState(
                                    if (present) interfaceHighlight else interfaceSurface,
                                    tween(150),
                                    label = "chipBg",
                                )
                                Column(
                                    Modifier
                                        .width(74.dp)
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(chipBg)
                                        .border(
                                            width = if (present) 1.5.dp else 1.dp,
                                            color = if (present) interfaceAccent else secondaryText.copy(alpha = 0.22f),
                                            shape = RoundedCornerShape(16.dp),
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
                                        .padding(horizontal = 6.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            id.icon,
                                            null,
                                            tint = if (present) interfaceAccentText else secondaryText,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Box(
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .size(15.dp)
                                                .clip(CircleShape)
                                                .background(if (present) interfaceAccent else secondaryText.copy(alpha = 0.25f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                if (present) Icons.Filled.Remove else Icons.Filled.Add,
                                                null,
                                                tint = if (present) interfaceOnAccent else primaryText,
                                                modifier = Modifier.size(11.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        id.label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (!trayOpen) {
                    Row(
                        Modifier
                            .shadow(6.dp, CircleShape)
                            .clip(CircleShape)
                            .background(interfaceAccent)
                            .clickable { trayOpen = true }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Filled.Tune, null, tint = interfaceOnAccent, modifier = Modifier.size(18.dp))
                        Text(
                            kt("Buttons (+/−) & Road Ahead", "Tlačítka (+/−) a Lišta před vámi"),
                            color = interfaceOnAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoadAheadGhostBar(vertical: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    if (vertical) {
        Column(
            modifier
                .width(50.dp)
                .clip(shape)
                .background(interfaceSheet.copy(alpha = 0.88f))
                .border(1.5.dp, interfaceAccent.copy(alpha = 0.75f), shape)
                .clickable(onClick = onTap)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(Icons.Filled.Traffic, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(18.dp))
            Box(Modifier.width(3.dp).weight(1f).padding(vertical = 6.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.5f)))
            Icon(Icons.Filled.Speed, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
        }
    } else {
        Row(
            modifier
                .height(42.dp)
                .clip(shape)
                .background(interfaceSheet.copy(alpha = 0.88f))
                .border(1.5.dp, interfaceAccent.copy(alpha = 0.75f), shape)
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
    onDragSnap: (MapControlId, Float, Float, Float) -> Unit,
    onDragEnd: (MapControlId, Float) -> Unit,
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

        // Rail guides + magnetic snap lines while dragging
        Canvas(Modifier.fillMaxSize()) {
            val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
            val railColor = accentColor.copy(alpha = if (dark) 0.24f else 0.18f)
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

        layout.items.forEach { placed ->
            val isDragging = draggingId == placed.id
            val isSelected = selected == placed.id
            val currentX = if (isDragging) dragPreviewX else placed.x
            val currentY = if (isDragging) dragPreviewY else placed.y
            val scale by animateFloatAsState(if (isDragging) 1.12f else if (isSelected) 1.05f else 1f, tween(110), label = "ctrlScale")
            val latestPlaced by rememberUpdatedState(placed)
            val latestTravelX by rememberUpdatedState(travelX)
            val latestTravelY by rememberUpdatedState(travelY)
            val latestStepY by rememberUpdatedState(stepY)

            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (currentX * travelX).roundToInt(),
                            (currentY * travelY).roundToInt(),
                        )
                    }
                    .size(controlSize)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .shadow(if (isDragging) 12.dp else 4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(if (isDragging || isSelected) interfaceAccent else interfaceSheet.copy(alpha = 0.95f))
                    .border(
                        width = if (isDragging || isSelected) 2.dp else 1.dp,
                        color = if (isDragging || isSelected) interfaceOnAccent else secondaryText.copy(alpha = 0.28f),
                        shape = CircleShape,
                    )
                    .pointerInput(placed.id) {
                        var rawX = 0f
                        var rawY = 0f
                        detectDragGestures(
                            onDragStart = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                rawX = latestPlaced.x
                                rawY = latestPlaced.y
                                onDragStart(latestPlaced.id, rawX, rawY)
                            },
                            onDragEnd = {
                                onDragEnd(latestPlaced.id, latestStepY)
                            },
                            onDragCancel = { onDragCancel() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                rawX = (rawX + dragAmount.x / latestTravelX).coerceIn(0f, 1f)
                                rawY = (rawY + dragAmount.y / latestTravelY).coerceIn(0f, 1f)
                                onDragSnap(latestPlaced.id, rawX, rawY, latestStepY)
                            },
                        )
                    }
                    .clickable { onSelect(placed.id) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    placed.id.icon,
                    placed.id.label,
                    tint = if (isDragging || isSelected) interfaceOnAccent else mapControlTint,
                    modifier = Modifier.size(22.dp),
                )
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
 * safe-area [BoxWithConstraints]. Every control is centered inside a fixed [controlSize] slot so
 * icons (compass, location, voice, etc.) never drift off-center, and gaps match the 1:1 editor.
 */
@Composable
internal fun FloatingMapControlsLayer(
    layout: MapControlsLayout,
    visibleIds: Set<MapControlId>,
    modifier: Modifier = Modifier,
    controlSize: Dp = 48.dp,
    render: @Composable (placed: PlacedMapControl) -> Unit,
) {
    val active = remember(layout, visibleIds) {
        layout.items.filter { it.id in visibleIds }
    }
    if (active.isEmpty()) return
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val fabPx = with(density) { controlSize.toPx() }
        // Only prevent actual overlap (4dp safety cushion), preserving exact user-chosen spacing.
        val minGapPx = with(density) { (controlSize + 4.dp).toPx() }
        val travelX = (constraints.maxWidth - fabPx).coerceAtLeast(1f)
        val travelY = (constraints.maxHeight - fabPx).coerceAtLeast(1f)

        val resolvedOffsets = remember(active, travelX, travelY, minGapPx) {
            val positions = active.map { it to Offset(it.x * travelX, it.y * travelY) }.toMutableList()
            val sortedIndices = positions.indices.sortedBy { positions[it].second.y }
            for (idxPos in 1 until sortedIndices.size) {
                val i = sortedIndices[idxPos]
                val (ctrl, pos) = positions[i]
                var y = pos.y
                for (prevPosIdx in 0 until idxPos) {
                    val prev = positions[sortedIndices[prevPosIdx]].second
                    if (abs(pos.x - prev.x) < fabPx * 0.88f && abs(y - prev.y) < minGapPx) {
                        y = (prev.y + minGapPx).coerceAtMost(travelY)
                    }
                }
                positions[i] = ctrl to Offset(pos.x, y)
            }
            positions.toList()
        }

        for ((placed, offset) in resolvedOffsets) {
            Box(
                Modifier
                    .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                    .size(controlSize),
                contentAlignment = Alignment.Center,
            ) {
                render(placed)
            }
        }
    }
}
