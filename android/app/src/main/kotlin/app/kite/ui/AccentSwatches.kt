@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.AppSettings
import app.kite.LocalDark
import app.kite.MapPalette
import app.kite.kt
import app.kite.previewSeedTriad
import app.kite.primaryText
import app.kite.secondaryText

/** The accents Settings offers as circles; Layers shows the same ones. */
internal val accentSeedPresets = listOf(
    "#3B82F6" to "Cobalt",
    "#22C55E" to "Emerald",
    "#F97316" to "Sunset",
    "#84CC16" to "Moss",
    "#EAB308" to "Amber",
    "#06B6D4" to "Ocean",
    "#EC4899" to "Rose",
    "#8B5CF6" to "Violet",
)

/**
 * The accent circles of Settings → Appearance: the wallpaper's colours, the curated seeds and a
 * custom colour. One component over one setting (`AppSettings.mapUiAccent`), so everywhere it
 * appears follows every change at once, without a restart.
 */
@Composable
internal fun AccentSwatches(size: Dp = 52.dp, modifier: Modifier = Modifier) {
    val s = AppSettings
    val dark = LocalDark.current
    val haptic = LocalHapticFeedback.current
    var pickingCustom by remember { mutableStateOf(false) }
    fun choose(hex: String?) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        s.mapUiAccent = hex
    }
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy((size.value * 0.23f).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The wallpaper's own colours.
        SwatchCircle(size, s.mapUiAccent == null, MaterialTheme.colorScheme.primaryContainer, { choose(null) }) {
            if (s.mapUiAccent == null) CheckDot(size)
            Icon(Icons.Filled.Palette, kt("Dynamic wallpaper", "Dynamické barvy tapety"),
                tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(size * 0.42f))
        }
        // Curated seeds, each drawn with the three tones it grows into.
        accentSeedPresets.forEach { (hex, _) ->
            val seed = remember(hex) { Color(android.graphics.Color.parseColor(hex)) }
            val triad = remember(hex, s.m3PaletteVariant, dark) { previewSeedTriad(seed, s.m3PaletteVariant, dark) }
            val selected = s.mapUiAccent.equals(hex, ignoreCase = true)
            SwatchCircle(size, selected, MaterialTheme.colorScheme.surface, { choose(hex) }) {
                Canvas(Modifier.fillMaxSize()) {
                    drawArc(color = triad.first, startAngle = 180f, sweepAngle = 180f, useCenter = true)
                    drawArc(color = triad.second, startAngle = 90f, sweepAngle = 90f, useCenter = true)
                    drawArc(color = triad.third, startAngle = 0f, sweepAngle = 90f, useCenter = true)
                }
                if (selected) CheckDot(size)
            }
        }
        // A colour of the user's own.
        val customOther = s.mapUiAccent != null && accentSeedPresets.none { it.first.equals(s.mapUiAccent, ignoreCase = true) }
        SwatchCircle(size, customOther, MaterialTheme.colorScheme.surfaceContainerHighest, {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            pickingCustom = true
        }) {
            Icon(Icons.Filled.Add, kt("Custom color", "Vlastní barva"), tint = primaryText, modifier = Modifier.size(size * 0.42f))
        }
    }
    if (pickingCustom) {
        val currentHex = s.mapUiAccent?.takeIf { MapPalette.isColor(it) } ?: "#3B82F6"
        MapColorPicker(
            title = kt("Custom accent color", "Vlastní akcentní barva"),
            initial = currentHex,
            swatches = accentSeedPresets.associate { (hex, name) -> name to hex },
            close = { pickingCustom = false },
            reset = { s.mapUiAccent = null; pickingCustom = false },
            save = { hex -> s.mapUiAccent = hex; pickingCustom = false },
        )
    }
}

@Composable
private fun SwatchCircle(size: Dp, selected: Boolean, fill: Color, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .border(
                width = if (selected) 2.5.dp else 1.2.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = CircleShape,
            )
            .padding(4.dp).clip(CircleShape).background(fill).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun CheckDot(size: Dp) {
    Box(Modifier.size(size * 0.38f).clip(CircleShape).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(size * 0.27f))
    }
}

/** The name of the chosen accent, as the compact picker shows it. */
internal fun accentChoiceLabel(accentHex: String?): String = when {
    accentHex == null -> kt("Wallpaper", "Tapeta")
    else -> accentSeedPresets.firstOrNull { it.first.equals(accentHex, ignoreCase = true) }?.second ?: kt("Custom", "Vlastní")
}

/**
 * The accent choice in the size of a sheet: its name and the very circles Settings uses, where
 * Layers used to list its own rows for the same settings.
 */
@Composable
internal fun CompactAccentPicker(modifier: Modifier = Modifier) {
    val accent = AppSettings.mapUiAccent
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Accent color", "Barva akcentu"), Modifier.weight(1f), color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(accentChoiceLabel(accent), color = secondaryText, fontSize = 13.sp)
        }
        AccentSwatches(size = 44.dp)
    }
}
