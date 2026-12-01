package app.kite.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.kite.*
import app.kite.core.ChmiNowcast
import java.util.Date
import kotlin.math.roundToInt

@Composable
internal fun RadarControls(showToggle: Boolean = true) {
    val s = AppSettings
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showToggle) Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WaterDrop, null, tint = interfaceAccentText)
            Text(kt("Rain radar", "Srážkový radar"), Modifier.weight(1f).padding(start = 10.dp), color = primaryText)
            Switch(s.rainRadar, { s.rainRadar = it })
        }
        if (!s.rainRadar) return@Column
        RadarPlayback()
        RadarLegend()
        Text(kt("Layer opacity", "Průhlednost vrstvy") + " · ${s.radarOpacity} %", color = secondaryText)
        Slider(s.radarOpacity.toFloat().coerceIn(10f, 90f), { s.radarOpacity = it.roundToInt() }, valueRange = 10f..90f)
        RadarAttribution()
    }
}

@Composable
private fun RadarPlayback() {
    LaunchedEffect(Unit) { RadarState.forecastRequested = true }
    val frames = RadarState.frames
    if (frames.isEmpty()) {
        if (RadarState.unavailable && RadarState.forecastLoaded)
            Text(kt("Radar temporarily unavailable", "Radar je dočasně nedostupný"), color = secondaryText)
        else LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }

    var scrub by remember(frames) { mutableStateOf<Int?>(null) }
    val shown = scrub?.let(frames::getOrNull) ?: RadarState.displayed ?: RadarState.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val playing = RadarState.playing
        IconButton({ RadarState.playing = !playing }, enabled = frames.size > 1) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                if (playing) kt("Pause radar", "Pozastavit radar") else kt("Play radar", "Přehrát radar"))
        }
        Column(Modifier.weight(1f)) {
            Text(shown?.let { Fmt.time(Date(it.timestamp)) }.orEmpty(), fontWeight = FontWeight.SemiBold, color = primaryText)
            Text(when {
                shown?.forecast == true -> kt("Forecast · CHMI", "Předpověď · ČHMÚ")
                RadarState.unavailable -> kt("Last available", "Poslední dostupný snímek")
                else -> kt("Observed · RainViewer", "Měření · RainViewer")
            }, fontSize = KType.caption2, color = if (shown?.forecast == true) interfaceAccentText else secondaryText)
        }
        TextButton({
            scrub = null
            RadarState.playing = false
            RadarState.latestObserved()
        }, enabled = frames.any { !it.forecast }) { Text(kt("Now", "Teď")) }
    }
    if (frames.size > 1) Slider((scrub ?: RadarState.index).coerceIn(frames.indices).toFloat(),
        onValueChange = {
            RadarState.playing = false
            val index = it.roundToInt().coerceIn(frames.indices)
            scrub = index
            RadarState.index = index
        },
        onValueChangeFinished = {
            scrub?.let { RadarState.index = it.coerceIn(frames.indices) }
            scrub = null
        },
        valueRange = 0f..frames.lastIndex.toFloat(), steps = (frames.size - 2).coerceAtLeast(0))
    if (frames.any { it.forecast }) {
        TextButton({
            scrub = null
            RadarState.playing = false
            RadarState.firstForecast()
        }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
            Text(kt("Forecast on map · Czechia", "Předpověď na mapě · Česko"), fontSize = KType.caption)
        }
    } else if (RadarState.forecastLoaded) {
        Text(kt("Radar forecast for Czechia is temporarily unavailable.", "Radarová předpověď pro Česko teď není dostupná."),
            fontSize = KType.caption2, color = secondaryText)
    }
}

private val rainColors = listOf(Color(0xFF88DDEE), Color(0xFF00699C), Color(0xFFFFC500), Color(0xFFA80000))
private val snowColors = listOf(Color(0xFF9FDFFF), Color(0xFF5898FF), Color(0xFF3575FF), Color(0xFF0C4BFF))

@Composable
private fun RadarLegend() {
    if ((RadarState.displayed ?: RadarState.current)?.forecast == true) {
        val palette = listOf(Color(0xFF380070), Color(0xFF0000FC), Color(0xFF00C800), Color(0xFFFFFF00), Color(0xFFFF0000))
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Weak", "Slabé"), fontSize = KType.caption2, color = secondaryText)
            palette.forEach { Box(Modifier.weight(1f).height(8.dp).background(it, CircleShape)) }
            Text(kt("Strong", "Silné"), fontSize = KType.caption2, color = secondaryText)
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(kt("Weak", "Slabé"), color = secondaryText, fontSize = KType.caption2)
            Text(kt("Strong", "Silné"), color = secondaryText, fontSize = KType.caption2)
        }
        for ((label, palette) in listOf(kt("Rain", "Déšť") to rainColors, kt("Snow", "Sníh") to snowColors)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, Modifier.width(44.dp), color = primaryText, fontSize = KType.caption)
                for (color in palette) Box(Modifier.weight(1f).height(8.dp).background(color, CircleShape))
            }
        }
    }
}

@Composable
private fun RadarAttribution() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val forecast = (RadarState.displayed ?: RadarState.current)?.forecast == true
    TextButton({ context.open(if (forecast) "https://opendata.chmi.cz/meteorology/weather/radar/" else "https://www.rainviewer.com/") }) {
        Text(if (forecast) ChmiNowcast.attribution else "RainViewer", fontSize = KType.caption)
    }
}

private enum class RadarHudState { MINIMIZED, COMPACT, EXPANDED }

@Composable
internal fun RadarCaption(modifier: Modifier, overview: (() -> Unit)? = null) {
    var hudState by remember { mutableStateOf(RadarHudState.COMPACT) }
    val s = AppSettings
    val frames = RadarState.frames
    val frame = RadarState.displayed ?: RadarState.current
    val time = frame?.let { Fmt.time(Date(it.timestamp)) }
    val title = when {
        frame?.forecast == true -> kt("CHMI forecast", "Předpověď ČHMÚ") + " · $time"
        RadarState.unavailable && time == null -> kt("Radar unavailable", "Radar nedostupný")
        RadarState.unavailable -> kt("Last frame", "Poslední snímek") + " · $time"
        time != null -> kt("Radar", "Radar") + " · $time"
        else -> kt("Loading radar…", "Načítám radar…")
    }
    if (hudState == RadarHudState.MINIMIZED) {
        Surface(
            modifier = modifier.clip(CircleShape).tap { hudState = RadarHudState.COMPACT },
            shape = CircleShape,
            color = interfaceSurface,
            shadowElevation = 4.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Filled.WaterDrop, kt("Show radar panel", "Zobrazit panel radaru"), Modifier.size(16.dp), tint = interfaceAccentText)
                if (time != null) {
                    Text(time, color = primaryText, fontSize = KType.caption, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }
    val expanded = hudState == RadarHudState.EXPANDED
    Surface(
        modifier.widthIn(max = if (expanded) 316.dp else 296.dp).animateContentSize(),
        shape = RoundedCornerShape(18.dp),
        color = interfaceSurface,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = if (expanded) 6.dp else 2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .tap { hudState = if (expanded) RadarHudState.COMPACT else RadarHudState.EXPANDED }
                        .padding(horizontal = 4.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.WaterDrop, null, Modifier.size(16.dp), tint = interfaceAccentText)
                    Text(title, color = primaryText, fontSize = KType.caption, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!expanded && frames.size > 1) {
                    val playing = RadarState.playing
                    IconButton({ RadarState.playing = !playing }, Modifier.size(32.dp)) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) kt("Pause radar", "Pozastavit radar") else kt("Play radar", "Přehrát radar"),
                            Modifier.size(18.dp),
                            tint = interfaceAccentText,
                        )
                    }
                }
                IconButton({ hudState = if (expanded) RadarHudState.COMPACT else RadarHudState.EXPANDED }, Modifier.size(32.dp)) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        kt("Radar controls", "Ovládání radaru"),
                        Modifier.size(18.dp),
                        tint = secondaryText,
                    )
                }
                IconButton({ hudState = RadarHudState.MINIMIZED }, Modifier.size(32.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        kt("Minimize radar bar", "Srolovat lištu radaru"),
                        Modifier.size(16.dp),
                        tint = secondaryText,
                    )
                }
            }
            if (expanded) {
                RadarPlayback()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kt("Opacity", "Průhlednost") + " ${s.radarOpacity}%", color = secondaryText, fontSize = KType.caption2)
                    Slider(
                        value = s.radarOpacity.toFloat().coerceIn(10f, 90f),
                        onValueChange = { s.radarOpacity = it.roundToInt() },
                        valueRange = 10f..90f,
                        modifier = Modifier.weight(1f),
                    )
                }
                RadarLegend()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    RadarAttribution()
                    if (overview != null) TextButton({ overview(); hudState = RadarHudState.COMPACT }) {
                        Text(kt("Regional view", "Přehled oblasti"), fontSize = KType.caption)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MapSmoothnessMeter(lifecycle: Lifecycle, modifier: Modifier) {
    var reading by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val refreshRate = (androidx.compose.ui.platform.LocalView.current.display?.refreshRate ?: 60f).coerceAtLeast(30f)
    LaunchedEffect(lifecycle, refreshRate) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var start = withFrameNanos { it }
            var previous = start
            var frames = 0
            var pauses = 0
            while (true) {
                val now = withFrameNanos { it }
                frames++
                if (now - previous > 2_000_000_000.0 / refreshRate) pauses++
                previous = now
                if (now - start >= 1_000_000_000L) {
                    reading = (frames * 1_000_000_000.0 / (now - start)).roundToInt() to pauses
                    frames = 0
                    pauses = 0
                    start = now
                }
            }
        }
    }
    reading?.let { (fps, pauses) ->
        Surface(modifier, shape = RoundedCornerShape(12.dp), color = interfaceSurface) {
            Text("UI · ${fps} FPS · ${pauses} " + kt("long frames", "delších snímků"),
                Modifier.padding(horizontal = 8.dp, vertical = 5.dp), color = primaryText, fontSize = KType.caption2)
        }
    }
}

@Composable
internal fun RouteReplayBanner(replay: RouteReplayFrame, stop: () -> Unit, modifier: Modifier) {
    Surface(modifier.padding(12.dp), shape = RoundedCornerShape(20.dp), color = interfaceSurface, shadowElevation = 4.dp) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.widthIn(max = 220.dp)) {
                Text(kt("Route rehearsal", "Trasa nanečisto"), fontWeight = FontWeight.Bold, color = primaryText)
                Text(replay.instruction, color = secondaryText, fontSize = KType.caption, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { replay.progress }, Modifier.fillMaxWidth().padding(top = 5.dp))
            }
            IconButton(stop) { Icon(Icons.Filled.Close, kt("End rehearsal", "Ukončit přehrávání")) }
        }
    }
}


@Composable
internal fun RouteDownloadConfirmation() {
    val estimate = RouteOfflineStore.estimate ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = RouteOfflineStore::closeEstimate,
        title = { Text(kt("Offline map along the route", "Offline mapa podél trasy")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(estimate.name, fontWeight = FontWeight.SemiBold)
                val size = estimate.bytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
                if (size != null) Text(kt("Estimated tile size", "Odhad velikosti dlaždic") + " · $size")
                else if (estimate.pending) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Text(kt("Size estimate unavailable", "Odhad velikosti není dostupný"))
            }
        },
        confirmButton = {
            Button(RouteOfflineStore::acceptEstimate, enabled = !estimate.pending && Connectivity.online) {
                Text(kt("Download", "Stáhnout"))
            }
        },
        dismissButton = {
            TextButton(RouteOfflineStore::closeEstimate) { Text(kt("Cancel", "Zrušit")) }
        },
    )
}
