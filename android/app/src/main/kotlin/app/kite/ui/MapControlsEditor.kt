@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import app.kite.*
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Dedicated Material 3 visual layout studio for customizing map icons/buttons independently
 * for Classic Map (browse) mode and Navigation mode.
 */
@Composable
internal fun MapControlsEditorScreen(
    initialMode: MapControlMode = MapControlMode.BROWSE,
) {
    val s = AppSettings
    val dark = LocalDark.current
    val haptic = LocalHapticFeedback.current
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    var selected by remember { mutableStateOf<MapControlId?>(null) }
    var draggingId by remember { mutableStateOf<MapControlId?>(null) }
    var dragPreviewX by remember { mutableFloatStateOf(0f) }
    var dragPreviewY by remember { mutableFloatStateOf(0f) }
    var activeGuideX by remember { mutableStateOf<Float?>(null) }
    var activeGuideY by remember { mutableStateOf<Float?>(null) }
    var activeSpacedFromY by remember { mutableStateOf<Float?>(null) }

    val layout = s.controlsLayout(mode)
    val available = remember(mode) { MapControlId.forMode(mode) }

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

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
            .padding(bottom = 86.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Mode switcher + Auto-align (equal spacing & center) + Reset row
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                Segmented(MapControlMode.entries, mode, { it.title }) { mode = it }
            }
            FilledTonalIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    updateLayout(layout.withAlignedColumns())
                },
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = interfaceHighlight,
                    contentColor = interfaceOnHighlight,
                ),
            ) {
                Icon(Icons.Filled.AutoFixHigh, kt("Align & space evenly", "Zarovnat a vyrovnat rozestupy"))
            }
            FilledTonalIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    s.resetControlsLayout(mode)
                    if (mode == MapControlMode.BROWSE) {
                        s.parkingButton = true
                        s.nearbyDeparturesButton = true
                    }
                    selected = null
                },
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = interfaceSurface,
                    contentColor = interfaceAccentText,
                ),
            ) {
                Icon(Icons.Filled.RestartAlt, kt("Reset layout", "Obnovit výchozí rozložení"))
            }
        }

        // Interactive live phone-frame map stage
        val stageShape = RoundedCornerShape(26.dp)
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(stageShape)
                .background(interfaceSheet)
                .border(1.dp, secondaryText.copy(alpha = if (dark) 0.24f else 0.16f), stageShape),
        ) {
            MapAppearanceScene(mapPalette(dark), Modifier.fillMaxSize())

            // Soft vignette so icons and guides pop cleanly
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (dark) 0.14f else 0.04f))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { selected = null },
            )

            // Context chrome preview (non-interactive ghost UI for the selected mode)
            if (mode == MapControlMode.BROWSE) {
                // Ghost search bar at top
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(interfaceSurface.copy(alpha = 0.86f))
                        .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.16f else 0.55f), CircleShape)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    Text(kt("Search map", "Hledat na mapě"), color = secondaryText, fontSize = KType.caption)
                }
                // Ghost bottom dock
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .width(154.dp)
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(interfaceSurface.copy(alpha = 0.86f))
                        .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.16f else 0.55f), CircleShape),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Map, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                    Icon(Icons.Filled.Bookmark, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    Icon(Icons.Filled.Settings, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            } else {
                // Ghost navigation turn banner at top
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(interfaceAccent.copy(alpha = 0.90f))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Filled.TurnRight, null, tint = interfaceOnAccent, modifier = Modifier.size(26.dp))
                    Column {
                        Text("340 m", color = interfaceOnAccent, fontWeight = FontWeight.ExtraBold, fontSize = KType.footnote)
                        Text("Komenského", color = interfaceOnAccent.copy(alpha = 0.85f), fontSize = KType.caption2)
                    }
                }
                // Ghost speed tile + trip bar at bottom
                val speedOnRight = !s.swapNavigationSides
                Box(
                    Modifier
                        .align(if (speedOnRight) Alignment.BottomEnd else Alignment.BottomStart)
                        .padding(horizontal = 14.dp, vertical = 60.dp)
                        .size(width = 48.dp, height = 56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(interfaceSurface.copy(alpha = 0.86f))
                        .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.16f else 0.5f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("50", color = primaryText, fontWeight = FontWeight.ExtraBold, fontSize = KType.footnote)
                        Text(Fmt.speedUnit, color = secondaryText, fontSize = 9.sp)
                    }
                }
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(interfaceSurface.copy(alpha = 0.88f))
                        .border(0.75.dp, Color.White.copy(alpha = if (dark) 0.16f else 0.55f), CircleShape)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Icon(Icons.Filled.Close, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    Text("12 min · 8.4 km", color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.caption)
                    Icon(Icons.Filled.FormatListBulleted, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            }

            // Draggable safe placement canvas
            val topInset = if (mode == MapControlMode.BROWSE) 62.dp else 76.dp
            val bottomInset = if (mode == MapControlMode.BROWSE) 56.dp else 58.dp
            val sideInset = 12.dp
            val fabSize = 42.dp
            val accent = interfaceAccent
            val guideMuted = primaryText.copy(alpha = 0.18f)

            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .padding(top = topInset, bottom = bottomInset, start = sideInset, end = sideInset),
            ) {
                val density = LocalDensity.current
                val fabPx = with(density) { fabSize.toPx() }
                val travelX = (constraints.maxWidth - fabPx).coerceAtLeast(1f)
                val travelY = (constraints.maxHeight - fabPx).coerceAtLeast(1f)

                // Smart magnetic alignment & equal-spacing guides while dragging
                Canvas(Modifier.fillMaxSize()) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 10f))
                    val halfFab = fabPx / 2f
                    if (draggingId != null) {
                        // Base reference rails (left, center, right)
                        for (rail in listOf(0f, 0.5f, 1f)) {
                            val rx = halfFab + rail * travelX
                            val locked = activeGuideX != null && abs(activeGuideX!! - rail) < 0.005f
                            drawLine(
                                color = if (locked) accent else guideMuted,
                                start = Offset(rx, 0f),
                                end = Offset(rx, size.height),
                                strokeWidth = if (locked) 2.5.dp.toPx() else 1.dp.toPx(),
                                pathEffect = if (locked) null else dash,
                            )
                        }
                        // Custom matched X column guide (between rails)
                        val gx = activeGuideX
                        if (gx != null && gx != 0f && gx != 0.5f && gx != 1f) {
                            val rx = halfFab + gx * travelX
                            drawLine(accent, Offset(rx, 0f), Offset(rx, size.height), strokeWidth = 2.dp.toPx())
                        }
                        // Active horizontal Y guide (center, same-row match, midpoint, or equal-step lock)
                        val gy = activeGuideY
                        if (gy != null) {
                            val ry = halfFab + gy * travelY
                            drawLine(accent, Offset(0f, ry), Offset(size.width, ry), strokeWidth = 2.dp.toPx())
                        }
                        // Highlight exact equal-spacing segment connecting dragged icon to snapped neighbor
                        val sy = activeSpacedFromY
                        if (sy != null && gy != null) {
                            val rx = halfFab + dragPreviewX * travelX
                            val fromY = halfFab + sy * travelY
                            val toY = halfFab + gy * travelY
                            drawLine(accent, Offset(rx, fromY), Offset(rx, toY), strokeWidth = 3.dp.toPx())
                            drawCircle(accent, 4.dp.toPx(), Offset(rx, (fromY + toY) / 2f))
                        }
                    }
                }

                // Placed draggable controls
                for (placed in layout.items) {
                    key(mode, placed.id) {
                        val isDragging = draggingId == placed.id
                        val isSelected = selected == placed.id
                        val currentX = if (isDragging) dragPreviewX else placed.x
                        val currentY = if (isDragging) dragPreviewY else placed.y
                        val latestPlaced by rememberUpdatedState(placed)
                        val latestLayout by rememberUpdatedState(layout)

                        val scale by animateFloatAsState(
                            if (isDragging) 1.16f else if (isSelected) 1.07f else 1f,
                            spring(stiffness = Spring.StiffnessMediumLow),
                            label = "controlScale",
                        )
                        val elevation by animateDpAsState(if (isDragging) 10.dp else 3.dp, label = "controlElev")
                        val ringColor by animateColorAsState(
                            if (isDragging || isSelected) interfaceAccent else Color.Transparent,
                            tween(150),
                            label = "controlRing",
                        )

                        val offsetX = (currentX * travelX).roundToInt()
                        val offsetY = (currentY * travelY).roundToInt()

                        Box(
                            Modifier
                                .offset { IntOffset(offsetX, offsetY) }
                                .size(fabSize)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .shadow(elevation, CircleShape)
                                .glass(CircleShape, solid = true)
                                .border(2.dp, ringColor, CircleShape)
                                .pointerInput(placed.id, travelX, travelY) {
                                    var pxX = 0f
                                    var pxY = 0f
                                    var lastSnapKey: Pair<Float?, Float?> = null to null
                                    detectDragGestures(
                                        onDragStart = {
                                            selected = placed.id
                                            draggingId = placed.id
                                            pxX = latestPlaced.x * travelX
                                            pxY = latestPlaced.y * travelY
                                            dragPreviewX = latestPlaced.x
                                            dragPreviewY = latestPlaced.y
                                            activeGuideX = null
                                            activeGuideY = null
                                            activeSpacedFromY = null
                                            lastSnapKey = null to null
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        },
                                        onDragEnd = {
                                            updateLayout(latestLayout.withMoved(placed.id, dragPreviewX, dragPreviewY, snapEdges = true))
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
                                    ) { change, dragAmount ->
                                        change.consume()
                                        pxX = (pxX + dragAmount.x).coerceIn(0f, travelX)
                                        pxY = (pxY + dragAmount.y).coerceIn(0f, travelY)
                                        val normX = (pxX / travelX).coerceIn(0f, 1f)
                                        val normY = (pxY / travelY).coerceIn(0f, 1f)
                                        val snap = latestLayout.snapPosition(placed.id, normX, normY)
                                        val snapKey = snap.guideX to snap.guideY
                                        if ((snap.guideX != null || snap.guideY != null) && snapKey != lastSnapKey) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        lastSnapKey = snapKey
                                        dragPreviewX = snap.x
                                        dragPreviewY = snap.y
                                        activeGuideX = snap.guideX
                                        activeGuideY = snap.guideY
                                        activeSpacedFromY = snap.spacedFromY
                                    }
                                }
                                .clickable {
                                    selected = if (selected == placed.id) null else placed.id
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                placed.id.icon,
                                placed.id.label,
                                tint = if (isSelected || isDragging) interfaceAccentText else mapControlTint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            // Floating quick-actions pill when a control is selected
            val activeSelected = selected?.takeIf { it in layout }
            androidx.compose.animation.AnimatedVisibility(
                visible = activeSelected != null && draggingId == null,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (mode == MapControlMode.BROWSE) 58.dp else 72.dp),
            ) {
                activeSelected?.let { id ->
                    val current = layout.get(id)
                    Surface(
                        shape = CircleShape,
                        color = interfaceSheet.copy(alpha = 0.96f),
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                id.label,
                                color = primaryText,
                                fontWeight = FontWeight.Bold,
                                fontSize = KType.caption2,
                                modifier = Modifier.padding(start = 4.dp, end = 4.dp),
                            )
                            QuickSideChip(
                                label = kt("Left", "Vlevo"),
                                active = current != null && current.x <= 0.05f,
                            ) {
                                current?.let { updateLayout(layout.withMoved(id, 0f, it.y, snapEdges = false)) }
                            }
                            QuickSideChip(
                                label = kt("Center", "Střed"),
                                active = current != null && abs(current.x - 0.5f) <= 0.05f,
                            ) {
                                current?.let { updateLayout(layout.withMoved(id, 0.5f, it.y, snapEdges = false)) }
                            }
                            QuickSideChip(
                                label = kt("Right", "Vpravo"),
                                active = current != null && current.x >= 0.95f,
                            ) {
                                current?.let { updateLayout(layout.withMoved(id, 1f, it.y, snapEdges = false)) }
                            }
                            IconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    updateLayout(layout.withRemoved(id))
                                    selected = null
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Filled.RemoveCircleOutline, kt("Remove", "Odebrat"),
                                    tint = if (dark) Vela.closedDark else Vela.closed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Bottom Material 3 Control Picker Tray (+ / -)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = interfaceSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        kt("Map icons", "Ikonky na mapě") + " · ${layout.items.size}/${available.size}",
                        color = primaryText,
                        fontWeight = FontWeight.Bold,
                        fontSize = KType.footnote,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        kt("Drag anywhere on map", "Přetáhni kamkoliv"),
                        color = secondaryText,
                        fontSize = KType.caption2,
                    )
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(available, key = { it.name }) { controlId ->
                        val active = controlId in layout
                        val isSelected = selected == controlId
                        val cardShape = RoundedCornerShape(16.dp)
                        val bg = when {
                            isSelected -> interfaceHighlight
                            active -> interfaceAccent.copy(alpha = if (dark) 0.16f else 0.11f)
                            else -> interfaceGround
                        }
                        val borderCol = when {
                            isSelected -> interfaceAccent
                            active -> interfaceAccent.copy(alpha = 0.55f)
                            else -> secondaryText.copy(alpha = 0.20f)
                        }
                        Column(
                            Modifier
                                .width(84.dp)
                                .clip(cardShape)
                                .background(bg)
                                .border(1.dp, borderCol, cardShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (active) {
                                        updateLayout(layout.withRemoved(controlId))
                                        if (selected == controlId) selected = null
                                    } else {
                                        updateLayout(layout.withAdded(controlId, mode))
                                        selected = controlId
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.fillMaxWidth()) {
                                Icon(
                                    controlId.icon,
                                    null,
                                    tint = if (active) interfaceAccentText else secondaryText,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(22.dp),
                                )
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(if (active) (if (dark) Vela.closedDark else Vela.closed) else interfaceAccent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (active) Icons.Filled.Remove else Icons.Filled.Add,
                                        if (active) kt("Remove", "Odebrat") else kt("Add", "Přidat"),
                                        tint = if (active) Color.White else interfaceOnAccent,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                            Text(
                                controlId.label,
                                color = if (active) primaryText else secondaryText,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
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
 * safe-area [BoxWithConstraints], gently resolving vertical overlap when screens are compact.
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
        val minGapPx = with(density) { (controlSize + 8.dp).toPx() }
        val travelX = (constraints.maxWidth - fabPx).coerceAtLeast(1f)
        val travelY = (constraints.maxHeight - fabPx).coerceAtLeast(1f)

        // Resolve vertical collisions within the same horizontal band so buttons stay cleanly tappable.
        val resolvedOffsets = remember(active, travelX, travelY, minGapPx) {
            val positions = active.map { it to Offset(it.x * travelX, it.y * travelY) }.toMutableList()
            val sortedIndices = positions.indices.sortedBy { positions[it].second.y }
            for (idxPos in 1 until sortedIndices.size) {
                val i = sortedIndices[idxPos]
                val (ctrl, pos) = positions[i]
                var y = pos.y
                for (prevPosIdx in 0 until idxPos) {
                    val prev = positions[sortedIndices[prevPosIdx]].second
                    if (abs(pos.x - prev.x) < fabPx * 0.9f && abs(y - prev.y) < minGapPx) {
                        y = (prev.y + minGapPx).coerceAtMost(travelY)
                    }
                }
                positions[i] = ctrl to Offset(pos.x, y)
            }
            positions.toList()
        }

        for ((placed, offset) in resolvedOffsets) {
            Box(
                Modifier.offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) },
            ) {
                render(placed)
            }
        }
    }
}
