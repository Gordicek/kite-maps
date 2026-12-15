@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.kite.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.kite.interfaceAccent
import app.kite.interfaceAccentText
import app.kite.interfaceSurface
import kotlin.math.roundToInt

/** Which way a row is slid: not at all, to the right (its first actions show), or to the left (its last ones). */
internal enum class RevealSide { CLOSED, START, END }

/** An action waiting behind a row. Nothing runs until the action is tapped. */
internal class RevealAction(val icon: ImageVector, val label: String, val destructive: Boolean = false, val run: () -> Unit)

/** The width one action takes behind a row. */
internal val RevealActionWidth = 64.dp

/**
 * The rows of one list that can be slid open. At most one is open at a time: sliding another
 * closes the one that was open, and so does a tap anywhere else or the list starting to scroll.
 */
internal class RevealController {
    var openKey by mutableStateOf<Any?>(null)
        private set

    fun close() { openKey = null }

    /** [key] is on its way open: it takes the place of the row that was open. */
    internal fun claim(key: Any) { if (openKey != key) openKey = key }
}

@Composable
internal fun rememberRevealController(): RevealController = remember { RevealController() }

/** Closes the open row as soon as the list it is in starts to scroll. */
@Composable
internal fun RevealController.CloseOnScroll(scrolling: Boolean) {
    LaunchedEffect(scrolling) { if (scrolling) close() }
}

/**
 * A row with actions behind it.
 *
 * A sideways drag only uncovers them, and they snap open or shut; a swipe all the way does
 * nothing by itself. An action runs when it is tapped. Tapping the open row closes it without
 * pressing what is in it, tapping another row closes it and presses that row, a long press
 * still reaches the row (it begins before any sideways movement) and a vertical drag still
 * scrolls the list.
 */
@Composable
internal fun RevealRow(
    controller: RevealController,
    key: Any,
    start: List<RevealAction>,
    end: List<RevealAction>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    surface: Color = interfaceSurface,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val unit = with(density) { RevealActionWidth.toPx() }
    val hasStart = start.isNotEmpty()
    val hasEnd = end.isNotEmpty()
    val startPx = start.size * unit
    val endPx = end.size * unit
    val state = remember(key) {
        AnchoredDraggableState(
            initialValue = RevealSide.CLOSED,
            positionalThreshold = { distance -> distance * 0.5f },
            velocityThreshold = { with(density) { 120.dp.toPx() } },
            snapAnimationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            decayAnimationSpec = exponentialDecay(),
        )
    }
    DisposableEffect(key) {
        onDispose { if (controller.openKey == key) controller.close() }
    }
    // The anchors follow the actions the row has.
    SideEffect {
        state.updateAnchors(DraggableAnchors {
            RevealSide.CLOSED at 0f
            if (hasStart) RevealSide.START at startPx
            if (hasEnd) RevealSide.END at -endPx
        }, state.settledValue.takeIf { it.usable(hasStart, hasEnd) } ?: RevealSide.CLOSED)
    }
    val target = state.targetValue
    val settled = state.settledValue
    LaunchedEffect(target) { if (target != RevealSide.CLOSED) controller.claim(key) }
    val mine = controller.openKey == key
    // Another row took over, or something asked for it: slide shut.
    LaunchedEffect(mine, settled) { if (!mine && settled != RevealSide.CLOSED) state.animateTo(RevealSide.CLOSED) }
    LaunchedEffect(settled) {
        if (settled != RevealSide.CLOSED) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val open = settled != RevealSide.CLOSED && !state.isAnimationRunning
    val offset = state.offset.takeIf { it.isFinite() } ?: 0f

    Box(modifier.fillMaxWidth().background(surface)) {
        if (hasStart) Row(Modifier.matchParentSize()) {
            for (action in start) RevealCell(action, active = open && settled == RevealSide.START, controller)
        }
        if (hasEnd) Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.fillMaxHeight()) {
                for (action in end) RevealCell(action, active = open && settled == RevealSide.END, controller)
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset.roundToInt(), 0) }
                .background(surface)
                .anchoredDraggable(state = state, orientation = Orientation.Horizontal, enabled = enabled && (hasStart || hasEnd))
                // Touches are read before anything in the row gets them. A tap on the open row
                // closes it and presses nothing in it; a tap anywhere else in this row closes the
                // row that is open. Only the release of such a tap is taken: the press stays free
                // for the slide, so the open row can also be pushed shut.
                .pointerInput(open) {
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val finger = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            // A drag is the row's own gesture (the slide, or the list scrolling).
                            if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                            if (!finger.pressed) {
                                if (open) finger.consume()
                                break
                            }
                        }
                        controller.close()
                    }
                },
            content = content,
        )
    }
}

private fun RevealSide.usable(hasStart: Boolean, hasEnd: Boolean): Boolean = when (this) {
    RevealSide.START -> hasStart
    RevealSide.END -> hasEnd
    RevealSide.CLOSED -> true
}

/**
 * One action behind a row: a strip of colour with an icon, pressable only once it is uncovered.
 * While it is covered it is also hidden from screen readers, as it is from the eyes.
 */
@Composable
private fun RevealCell(action: RevealAction, active: Boolean, controller: RevealController) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier
            .then(if (active) Modifier else Modifier.clearAndSetSemantics { })
            .width(RevealActionWidth)
            .fillMaxHeight()
            .background(if (action.destructive) MaterialTheme.colorScheme.errorContainer else interfaceAccent.copy(alpha = 0.20f))
            .clickable(enabled = active) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                controller.close()
                action.run()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            action.icon, action.label,
            tint = if (action.destructive) MaterialTheme.colorScheme.onErrorContainer else interfaceAccentText,
            modifier = Modifier.size(21.dp),
        )
    }
}
