package app.kite.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.kite.AppModel
import app.kite.AppSettings
import app.kite.Fmt
import app.kite.HorizonSurvey
import app.kite.interfaceAccentText
import app.kite.interfaceSheet
import app.kite.interfaceSurface
import app.kite.kt
import app.kite.primaryText
import app.kite.secondaryText
import app.kite.core.HorizonPeaks
import app.kite.core.LatLng
import app.kite.core.Place
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun HorizonView(model: AppModel, survey: HorizonSurvey, onClose: () -> Unit) {
    var anchor by remember { mutableStateOf<LatLng?>(null) }
    val here = model.userLatLng
    val locale = AppSettings.language.locale.toLanguageTag()
    var peaks by remember { mutableStateOf<List<HorizonPeaks.Landmark>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(here) {
        if (here != null && anchor?.let { it.distanceTo(here) < 400 } != true) anchor = here
    }
    LaunchedEffect(anchor, locale, attempt) {
        val origin = anchor ?: return@LaunchedEffect
        loading = true
        peaks = null
        try {
            peaks = survey.load(origin, locale)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            peaks = null
        } finally {
            loading = false
        }
    }
    val heading by remember { derivedStateOf { model.phoneHeading?.roundToInt()?.mod(360) } }
    val angle = heading?.toDouble()
    val unblocked = remember(peaks) { peaks.orEmpty().filterNot(HorizonPeaks.Landmark::screened) }
    val visible = remember(angle, unblocked) {
        if (angle == null) unblocked.sortedBy(HorizonPeaks.Landmark::meters).take(7)
        else unblocked.filter { abs(HorizonPeaks.relativeBearing(it.bearing, angle)) <= 35 }
            .sortedBy { abs(HorizonPeaks.relativeBearing(it.bearing, angle)) }.take(7)
    }
    Dialog(onDismissRequest = onClose) {
        Surface(color = interfaceSheet, shape = RoundedCornerShape(26.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Landscape, null, tint = interfaceAccentText)
                    Spacer(Modifier.width(10.dp))
                    Text(kt("Horizon Peaks", "Vrcholy na obzoru"), Modifier.weight(1f), color = primaryText,
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    IconButton(onClose) { Icon(Icons.Filled.Close, kt("Close", "Zavřít")) }
                }
                when {
                    anchor == null -> Text(kt("A current location is needed. Enable location and wait for a fix.",
                        "Je potřeba aktuální poloha. Zapněte polohu a počkejte na její určení."), color = secondaryText)
                    loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(kt("Looking up peaks and elevation…", "Načítám vrcholy a výšková data…"), color = secondaryText)
                    }
                    peaks == null -> {
                        Text(kt("OpenStreetMap did not return peak data. Try again with a network connection.",
                            "OpenStreetMap neposlal data o vrcholech. Zkuste to znovu s připojením k internetu."), color = secondaryText)
                        TextButton({ attempt++ }) { Text(kt("Try again", "Zkusit znovu")) }
                    }
                    else -> {
                        if (heading != null) HorizonPlot(visible, heading!!)
                        Text(when {
                            peaks?.isEmpty() == true -> kt("There are no named peaks in the loaded area.", "V načtené oblasti nejsou pojmenované vrcholy.")
                            heading == null -> kt("Compass unavailable. Showing nearby peaks.", "Kompas není dostupný. Zobrazuji okolní vrcholy.")
                            visible.isEmpty() -> kt("No named peaks in this direction. Turn your phone to explore.",
                                "Tímto směrem nejsou pojmenované vrcholy. Zkuste pootočit telefon.")
                            else -> kt("Facing ${heading}°. Turn your phone to explore.", "Směr ${heading}°. Otáčením telefonu prozkoumáte obzor.")
                        }, color = secondaryText, style = MaterialTheme.typography.bodyMedium)
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(visible, key = { it.summit.id }) { peak ->
                                val summit = peak.summit
                                ListItem(
                                    headlineContent = { Text(summit.name, color = primaryText) },
                                    supportingContent = {
                                        Text(listOfNotNull(summit.elevation?.roundToInt()?.let {
                                            kt("$it m elevation", "$it m n. m.")
                                        }, Fmt.distance(peak.meters)).joinToString(" · "), color = secondaryText)
                                    },
                                    trailingContent = {
                                        IconButton({
                                            onClose()
                                            model.select(Place("osm:node:${summit.id}", summit.name, summit.at, "osm",
                                                category = kt("Peak", "Vrchol")))
                                        }) { Icon(Icons.Filled.Map, kt("Show ${summit.name} on map", "Zobrazit ${summit.name} na mapě")) }
                                    },
                                    colors = ListItemDefaults.colors(containerColor = interfaceSheet),
                                )
                            }
                        }
                        Text(kt("Visibility is a terrain estimate. Sources are OpenStreetMap and elevation tiles.",
                            "Viditelnost je odhad podle terénu. Zdroje jsou OpenStreetMap a výškové dlaždice."),
                            color = secondaryText, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun HorizonPlot(peaks: List<HorizonPeaks.Landmark>, heading: Int) {
    val ink = interfaceAccentText
    val guides = MaterialTheme.colorScheme.outlineVariant
    val scale = (peaks.maxOfOrNull { abs(it.angle ?: 0.0) } ?: 0.0).toFloat().coerceAtLeast(4f)
    Canvas(Modifier.fillMaxWidth().height(105.dp).clip(RoundedCornerShape(14.dp)).background(interfaceSurface)) {
        val horizon = size.height * .76f
        drawLine(guides, Offset(0f, horizon), Offset(size.width, horizon))
        drawLine(guides, Offset(center.x, size.height * .11f), Offset(center.x, size.height * .95f))
        peaks.filter { it.angle != null }.forEach { peak ->
            val x = center.x + (HorizonPeaks.relativeBearing(peak.bearing, heading.toDouble()) / 75 * size.width).toFloat()
            val y = (horizon - peak.angle!!.toFloat() / scale * size.height * .57f).coerceIn(12.dp.toPx(), size.height - 12.dp.toPx())
            val base = 6.dp.toPx()
            val summit = Path().apply {
                moveTo(x, y - base)
                lineTo(x + base, y + base)
                lineTo(x - base, y + base)
                close()
            }
            drawPath(summit, ink)
        }
    }
}
