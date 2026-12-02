package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import kotlin.math.abs

/**
 * Apple Maps-inspired 3D Flyover orbit HUD over Mapbox Standard 3D buildings and terrain.
 */
@Composable
fun FlyoverOverlay(model: AppModel, scenery: MapboxScenery) {
    val state = model.flyover ?: return
    BackHandler { model.stopFlyover() }

    var entered by remember(state.center) { mutableStateOf(false) }
    var bearing by remember(state.center) { mutableDoubleStateOf(state.startBearing) }
    val latestState by rememberUpdatedState(state)

    DisposableEffect(Unit) {
        scenery.flyoverActive = true
        onDispose { scenery.flyoverActive = false }
    }

    LaunchedEffect(state.center) {
        entered = false
        scenery.flyoverEnter(state.center, state.zoom, state.startBearing, state.pitch) {
            entered = true
        }
    }

    LaunchedEffect(entered, state.paused, state.speed, state.pitch) {
        if (!entered) return@LaunchedEffect
        var lastNanos = 0L
        var lastPitch = latestState.pitch
        while (true) {
            val now = withFrameNanos { it }
            val cur = latestState
            if (cur.paused) {
                lastNanos = 0L
                kotlinx.coroutines.delay(60)
                continue
            }
            val dt = if (lastNanos == 0L) 1.0 / 60.0 else ((now - lastNanos) / 1e9).coerceIn(0.0, 0.06)
            lastNanos = now
            bearing = (bearing + dt * 12.0 * cur.speed) % 360.0
            if (abs(cur.pitch - lastPitch) > 0.1) {
                lastPitch += (cur.pitch - lastPitch) * (dt * 6.0).coerceAtMost(1.0)
            } else {
                lastPitch = cur.pitch
            }
            scenery.flyoverStep(cur.center, cur.zoom, bearing, lastPitch)
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Top translucent Flyover title capsule
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                .shadow(10.dp, CircleShape)
                .clip(CircleShape)
                .background(interfaceSheet.copy(alpha = 0.92f))
                .border(1.dp, secondaryText.copy(alpha = 0.18f), CircleShape)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(interfaceAccent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.ViewInAr, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.widthIn(max = 220.dp)) {
                Text(
                    state.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    kt("3D Flyover · Drag map to explore", "3D Flyover · Tažením se rozhlédni"),
                    fontSize = 11.sp,
                    color = secondaryText,
                    maxLines = 1,
                )
            }
        }

        // Bottom translucent control pill
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 22.dp)
                .shadow(12.dp, CircleShape)
                .clip(CircleShape)
                .background(interfaceSheet.copy(alpha = 0.94f))
                .border(1.dp, secondaryText.copy(alpha = 0.20f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                onClick = { model.flyover = state.copy(paused = !state.paused) },
                modifier = Modifier.size(44.dp).clip(CircleShape).background(interfaceAccent),
            ) {
                Icon(
                    if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    if (state.paused) kt("Resume", "Pokračovat") else kt("Pause", "Pozastavit"),
                    tint = interfaceOnAccent,
                    modifier = Modifier.size(22.dp),
                )
            }

            // Speed cycle chip: 0.5x -> 1x -> 2x
            val nextSpeed = when {
                state.speed < 0.75f -> 1.0f
                state.speed < 1.5f -> 2.0f
                else -> 0.5f
            }
            val speedLabel = when {
                state.speed < 0.75f -> "0.5×"
                state.speed < 1.5f -> "1×"
                else -> "2×"
            }
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(interfaceChip)
                    .clickable { model.flyover = state.copy(speed = nextSpeed) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(speedLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText)
            }

            // Tilt angle toggle: 48° <-> 62°
            val steep = state.pitch >= 56.0
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(interfaceChip)
                    .clickable { model.flyover = state.copy(pitch = if (steep) 48.0 else 62.0) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (steep) "62°" else "48°", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText)
            }

            IconButton(
                onClick = { model.stopFlyover() },
                modifier = Modifier.size(42.dp).clip(CircleShape).background(Vela.closed.copy(alpha = 0.14f)),
            ) {
                Icon(Icons.Filled.Close, kt("Exit Flyover", "Ukončit Flyover"), tint = Vela.closed, modifier = Modifier.size(20.dp))
            }
        }
    }
}
