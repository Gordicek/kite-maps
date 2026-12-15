@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.kite.*
import java.util.Locale

private data class PickerColor(val hue: Float, val saturation: Float, val brightness: Float) {
    val argb: Int get() = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness))
    val hex: String get() = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0').uppercase(Locale.ROOT)

    companion object {
        fun parse(hex: String): PickerColor {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(android.graphics.Color.parseColor(hex), hsv)
            return PickerColor(hsv[0], hsv[1], hsv[2])
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapColorPicker(
    title: String, initial: String, swatches: Map<String, String>, close: () -> Unit,
    reset: (() -> Unit)? = null, page: Boolean = false, save: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(PickerColor.parse(initial)) }
    var typed by remember(initial) { mutableStateOf<String?>(null) }
    val color = Color(value.argb)
    val hex = value.hex
    val shape = RoundedCornerShape(18.dp)
    val valid = typed == null || MapPalette.isColor("#" + typed.orEmpty().removePrefix("#"))
    val items = remember(swatches) { swatches.entries.distinctBy { it.value }.take(12) }

    fun choose(new: PickerColor) {
        value = new
        typed = null
    }

    val editor: @Composable () -> Unit = {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    localizeLabel(title),
                    fontSize = KType.title3,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    color = primaryText,
                )
                reset?.let {
                    TextButton(it) { Text(localizeLabel("Use default")) }
                }
            }
            SaturationBoard(value.hue, value.saturation, value.brightness) { x, y ->
                choose(value.copy(saturation = x, brightness = 1f - y))
            }
            HueRail(value.hue) { hue ->
                choose(value.copy(hue = hue, saturation = value.saturation.takeIf { it > 0f } ?: 1f,
                    brightness = value.brightness.takeIf { it > 0f } ?: 1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .size(52.dp)
                        .background(color, shape)
                        .border(1.2.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .semantics { contentDescription = kt("Selected color", "Vybraná barva") + " " + hex },
                )
                OutlinedTextField(
                    value = typed ?: hex,
                    onValueChange = { raw ->
                        val normalized = raw.trim().uppercase(Locale.ROOT)
                        if (normalized.length <= 7) {
                            typed = normalized
                            val code = "#" + normalized.removePrefix("#")
                            if (MapPalette.isColor(code)) value = PickerColor.parse(code)
                        }
                    },
                    label = { Text(kt("HEX color", "Barva HEX")) },
                    singleLine = true,
                    shape = shape,
                    isError = !valid,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f),
                )
            }
            val favorites = AppSettings.savedSwatches
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(kt("Swatches", "Vzorník"), fontSize = KType.caption, color = secondaryText)
                TextButton(enabled = valid, onClick = {
                    AppSettings.savedSwatches = if (hex in favorites) favorites - hex else listOf(hex) + favorites
                }) {
                    Text(if (hex in favorites) kt("Remove saved", "Odebrat uloženou") else kt("Save color", "Uložit barvu"))
                }
            }
            if (favorites.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (code in favorites) {
                        val swatch = Color(android.graphics.Color.parseColor(code))
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(swatch)
                                .border(if (hex == code) 2.5.dp else 1.dp, primaryText.copy(alpha = if (hex == code) 1f else 0.35f), CircleShape)
                                .semantics { contentDescription = code }.clickable { choose(PickerColor.parse(code)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hex == code) Icon(Icons.Filled.Check, kt("Selected", "Vybráno"),
                                Modifier.size(19.dp), tint = guidanceInk(swatch))
                        }
                    }
                }
                HorizontalDivider(color = secondaryText.copy(alpha = 0.14f))
            }
            if (items.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((name, code) in items) {
                        val swatch = Color(android.graphics.Color.parseColor(code))
                        val selected = hex.equals(code, ignoreCase = true)
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(swatch)
                                .border(if (selected) 2.5.dp else 1.dp, primaryText.copy(alpha = if (selected) 1f else 0.35f), CircleShape)
                                .semantics { contentDescription = name }.clickable { choose(PickerColor.parse(code)) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) Icon(Icons.Filled.Check, kt("Selected", "Vybráno"),
                                Modifier.size(19.dp), tint = guidanceInk(swatch))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(close, shape = CircleShape, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text(localizeLabel("Cancel"))
                }
                Button({ save(hex) }, enabled = valid, shape = CircleShape, modifier = Modifier.weight(1.4f).height(48.dp)) {
                    Text(localizeLabel("Apply"), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
            }
        }
    }
    if (page) {
        androidx.activity.compose.BackHandler(onBack = close)
        Box(Modifier.fillMaxSize().background(interfaceGround)) { editor() }
    } else {
        ModalBottomSheet(
            onDismissRequest = close,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = interfaceSheet,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) { editor() }
    }
}

@Composable
private fun SaturationBoard(hue: Float, saturation: Float, brightness: Float, pick: (Float, Float) -> Unit) {
    val marker by rememberUpdatedState(Offset(saturation, 1f - brightness))
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().height(158.dp).clip(shape).pickAt(pick)
        .drawWithCache {
            val hueRamp = Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f)))
            val shade = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
            val inset = 10.dp.toPx()
            onDrawBehind {
                drawRect(hueRamp)
                drawRect(shade)
                val point = Offset(marker.x * (size.width - 2 * inset) + inset, marker.y * (size.height - 2 * inset) + inset)
                drawCircle(Color.Black, inset * 0.84f, point, style = Stroke(4.dp.toPx()))
                drawCircle(Color.White, inset * 0.84f, point, style = Stroke(2.dp.toPx()))
            }
        })
}

@Composable
private fun HueRail(hue: Float, pick: (Float) -> Unit) {
    val position by rememberUpdatedState(hue / 359.99f)
    Box(Modifier.fillMaxWidth().height(37.dp).clip(CircleShape).pickAt { x, _ -> pick(x * 359.99f) }
        .drawWithCache {
            val spectrum = Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f, 1f, 1f) })
            val inset = 10.dp.toPx()
            onDrawBehind {
                drawRect(spectrum)
                val at = position * (size.width - 2 * inset) + inset
                drawCircle(Color.Black, inset * 0.95f, Offset(at, center.y), style = Stroke(4.dp.toPx()))
                drawCircle(Color.White, inset * 0.95f, Offset(at, center.y), style = Stroke(2.dp.toPx()))
            }
        })
}

@Composable
private fun Modifier.pickAt(update: (Float, Float) -> Unit): Modifier {
    val onPick by rememberUpdatedState(update)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun select(point: Offset) {
                val inset = 10.dp.toPx()
                val x = (point.x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)
                val y = (point.y - inset) / (size.height - 2 * inset).coerceAtLeast(1f)
                onPick(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            }
            down.consume()
            select(down.position)
            do {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.pressed) {
                    change.consume()
                    if (change.position != change.previousPosition) select(change.position)
                }
            } while (change.pressed)
        }
    }
}
