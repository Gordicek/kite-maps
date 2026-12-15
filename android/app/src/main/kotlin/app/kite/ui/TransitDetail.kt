@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ───────────── Reading Oběhy.cz records ───────────── */

private fun Any?.maps(): List<ObehyRecord> = (this as? List<Any?>)?.filterIsInstance<ObehyRecord>().orEmpty()
private fun ObehyRecord.sub(key: String): ObehyRecord = this[key] as? ObehyRecord ?: emptyMap()
private fun ObehyRecord.rows(key: String): List<ObehyRecord> = this[key].maps()
private fun ObehyRecord.text(key: String): String? = (this[key] as? String)?.takeIf(String::isNotBlank)
private fun ObehyRecord.at(key: String): Long? = Transitous.date(this[key])
private fun localizedLabel(value: Any?): String? {
    val label = value as? ObehyRecord ?: return null
    val cs = label["cs"] as? String
    val en = label["en"] as? String
    return (if (czechUi) cs ?: en else en ?: cs)?.takeIf(String::isNotBlank)
}

/** Where a stop's picture on the timeline stands: behind the vehicle, under it, or still ahead. */
internal enum class StopStage { PASSED, CURRENT, NEXT, UPCOMING }

internal fun stopStage(index: Int, run: TransitTripRun, now: Long): StopStage = when {
    run.isPassed(index, now) && index != run.currentIndex -> StopStage.PASSED
    index == run.currentIndex -> StopStage.CURRENT
    index == run.currentIndex + 1 -> StopStage.NEXT
    else -> StopStage.UPCOMING
}

/* ───────────── The page ───────────── */

/**
 * A line or a live vehicle: its route stays on the map above, the stops run down a timeline
 * below, and a stop picked on either side is highlighted on the other. The map is the app's own
 * map, not a second renderer.
 */
@Composable
internal fun TransitDetailOverlay(model: AppModel, height: Dp, showMapbox: Boolean) {
    val detail = model.transitDetail ?: return
    val showsRun = detail !is AppModel.TransitDetail.Line
    val haptic = LocalHapticFeedback.current
    androidx.activity.compose.BackHandler { model.backFromTransitDetail() }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val cardColor = if (amoled) Color.Black else interfaceSurface
    val reduced = AppSettings.reducedMotion

    val info = model.transitLineInfo
    val run = model.transitTripRun
    val line = if (showsRun) run?.line else info?.line
    val pattern = info?.patterns?.getOrNull(model.transitDetailDirection)
    val colorHex = line?.color?.let { String.format("#%06X", it and 0xFFFFFF) } ?: model.activeObehyColor ?: "#7664D8"
    val lineColor = Color(android.graphics.Color.parseColor(TransitColors.strokeHex(colorHex, dark)))
    val headsign = if (showsRun) run?.headsign ?: (detail as? AppModel.TransitDetail.Service)?.departure?.headsign else pattern?.headsign

    val minuteTick by produceState(System.currentTimeMillis() / 15_000L) {
        while (true) {
            delay(15_000L)
            value = System.currentTimeMillis() / 15_000L
        }
    }
    val nowMs = remember(minuteTick) { System.currentTimeMillis() }
    fun clock(time: Long) = Fmt.time(java.util.Date(time))

    val requested = model.transitDetailDetent
    val isMini = requested == SheetDetent.PEEK
    val isFull = requested == SheetDetent.FULL
    var dragFraction by remember { mutableFloatStateOf(if (isMini) 0f else 1f) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val list = rememberLazyListState()

    val stops: List<TransitStopTime> = run?.stops.orEmpty()
    val lineStops: List<Place> = pattern?.stops.orEmpty()
    // The page of a line shows one of its services: the one a vehicle is running this way now,
    // else the next of the day. Read here, so every vehicle refresh and minute shows at once.
    val lineRun = remember(model.transitLineTimetable, pattern, model.transitDetailDirection, model.liveTransitVehicles, nowMs) {
        val timetable = model.transitLineTimetable
        if (timetable == null || pattern == null || showsRun) null
        else TransitDetailParser.run(timetable, pattern, model.transitDetailDirection, model.liveTransitVehicles, nowMs, info?.agency)
    }
    val shownStops: List<TransitStopTime> = if (showsRun) stops else lineRun?.stops ?: lineStops.mapIndexed { index, place ->
        TransitStopTime(place, index, null, null, null, null, false, false, null, false)
    }
    val selectedId = model.selectedTransitStop?.id
    val selectedIndex = if (showsRun) stops.indexOfFirst { it.place.id == selectedId } else lineStops.indexOfFirst { it.id == selectedId }

    // A stop picked on the map scrolls the timeline to it; opening a vehicle shows where it is now.
    LaunchedEffect(model.transitStopScrollRequest, selectedIndex) {
        if (model.transitStopScrollRequest > 0 && selectedIndex >= 0) list.animateScrollToItem(selectedIndex.coerceAtLeast(0))
    }
    var positioned by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showsRun, run?.tripId, lineRun?.tripId, lineRun?.realtime) {
        if (positioned || selectedId != null || list.firstVisibleItemIndex != 0) return@LaunchedEffect
        // A vehicle on its way: the timeline opens where the vehicle is.
        val shown = if (showsRun) run else lineRun?.takeIf { it.realtime != TransitRealtimeKind.SCHEDULED }
        if (shown != null && shownStops.isNotEmpty()) {
            positioned = true
            val current = shown.currentIndex
            list.scrollToItem(current.coerceIn(0, shownStops.lastIndex))
        }
    }

    Box(Modifier.fillMaxSize()) {
        // The map stays visible and movable above the sheet; the bar only shades its own strip.
        Box(Modifier.fillMaxWidth().height(112.dp).background(Brush.verticalGradient(
            0f to interfaceSheet.copy(alpha = 0.94f), 0.62f to interfaceSheet.copy(alpha = 0.55f), 1f to Color.Transparent)))
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            M3TopCircleButton(Icons.AutoMirrored.Filled.ArrowBack, kt("Back", "Zpět")) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                model.closeTransitDetail()
            }
            Row(Modifier.clip(RoundedCornerShape(22.dp)).background(interfaceSheet.copy(alpha = 0.96f)).border(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f), RoundedCornerShape(22.dp))
                .padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line?.let { TransitLineBadge(it, compact = true) }
                Column {
                    Text(headsign ?: (detail as? AppModel.TransitDetail.Line)?.label.orEmpty(), color = primaryText, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (detail is AppModel.TransitDetail.Service) kt("Service", "Spoj") else if (showsRun) kt("Live vehicle", "Živé vozidlo") else kt("Line", "Linka"), color = secondaryText, fontSize = 11.sp, maxLines = 1)
                }
            }
        }

        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            BottomSheet(
                requested,
                { model.transitDetailDetent = it },
                height,
                peekHeight = 150.dp + navBottom,
                halfFraction = 0.54f,
                fullFraction = 0.94f,
                opaque = true,
                onDismiss = { model.closeTransitDetail() },
                dismissOnDragFromExpanded = false,
                stablePeekContent = true,
                onDragFraction = { dragFraction = it },
                detentAnimationMillis = if (reduced) 0 else 190,
                header = {
                    Column {
                        TransitDetailHeader(model, detail, line, headsign, isMini, colorHex, nowMs, tab, { tab = it })
                        if (showMapbox) MapboxAttribution(Modifier.align(Alignment.End).padding(end = 16.dp))
                    }
                },
            ) {
                Column(Modifier.fillMaxSize()) {
                    when {
                        model.transitLoadFailed -> Text(kt("No service details available.", "Podrobnosti spoje nejsou dostupné."),
                            Modifier.padding(20.dp), color = secondaryText)
                        line == null && !showsRun -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.4.dp, color = interfaceAccent)
                        }
                        showsRun && run == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.4.dp, color = interfaceAccent)
                        }
                        showsRun && tab == 1 -> Box(Modifier.weight(1f)) { VehicleInfoTab(model, run!!, navBottom) }
                        else -> LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            state = list,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = navBottom + 18.dp),
                        ) {
                            if (showsRun) {
                                timeline(model, run!!.stops, lineColor, selectedId, run, nowMs, ::clock) { model.focusTransitDetailStop(it) }
                                item("source") { Box(Modifier.padding(top = 10.dp)) { TransitSourceFooter(run.provider) } }
                            } else {
                                timeline(model, shownStops, lineColor, selectedId, lineRun, nowMs, ::clock) { model.focusTransitDetailStop(it) }
                                if (info != null) item("line-about") { LineAboutCard(info, cardColor) }
                                item("source") { Box(Modifier.padding(top = 10.dp)) { TransitSourceFooter(app.kite.core.TransitProviderId.OBEHY_API) } }
                            }
                        }
                    }
                }
            }
        }

    }
}

/** Badge, where it goes and how late it is; the direction switch for a line; STOPS | INFO for a vehicle. */
@Composable
private fun TransitDetailHeader(
    model: AppModel, detail: AppModel.TransitDetail, line: TransitLeg?, headsign: String?, isMini: Boolean,
    colorHex: String, nowMs: Long, tab: Int, onTab: (Int) -> Unit,
) {
    val run = model.transitTripRun
    val info = model.transitLineInfo
    val showsRun = detail !is AppModel.TransitDetail.Line
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            line?.let { TransitLineBadge(it) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(headsign ?: (detail as? AppModel.TransitDetail.Line)?.label.orEmpty(), color = primaryText, fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    showsRun && run != null -> listOfNotNull(run.agency, run.positionLabel()).joinToString(" · ")
                    showsRun -> kt("Looking for the service…", "Hledám spoj…")
                    else -> listOfNotNull(info?.agency, info?.line?.vehicle?.let(::transitModeName), info?.let { patternRange(it, model.transitDetailDirection) })
                        .joinToString(" · ")
                }
                if (sub.isNotBlank()) Text(sub, color = secondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (detail is AppModel.TransitDetail.Service) {
                TextButton(onClick = model::closeTransitDetail) { Text(kt("Done", "Hotovo")) }
            } else if (showsRun && run != null) {
                DelayChip(run, nowMs)
                M3TopCircleButton(Icons.Filled.Close, kt("Close", "Zavřít")) { model.closeTransitDetail() }
            } else {
                M3TopCircleButton(Icons.Filled.Close, kt("Close", "Zpět")) { model.closeTransitDetail() }
            }
        }
        if (!showsRun && info != null && info.patterns.size > 1) {
            Spacer(Modifier.height(8.dp))
            val patterns = info.patterns
            if (patterns.size <= 3) {
                Segmented(patterns.indices.toList(), model.transitDetailDirection, { patterns[it].headsign.substringAfter(',').trim() }) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    model.chooseTransitDetailDirection(it)
                }
            } else {
                var open by remember { mutableStateOf(false) }
                Box {
                    Surface(onClick = { open = true }, shape = CircleShape, color = interfaceSurface, border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(headsign.orEmpty(), Modifier.weight(1f, fill = false), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                            SectionArrow(open)
                        }
                    }
                    DropdownMenu(open, { open = false }) {
                        patterns.forEachIndexed { index, pattern ->
                            DropdownMenuItem(text = { Text(pattern.headsign) }, onClick = { open = false; model.chooseTransitDetailDirection(index) },
                                trailingIcon = { if (index == model.transitDetailDirection) Icon(Icons.Filled.Check, null, tint = interfaceAccentText) })
                        }
                    }
                }
            }
        }
        if (showsRun && !isMini) {
            Spacer(Modifier.height(8.dp))
            Segmented(listOf(0, 1), tab, { if (it == 0) kt("Stops", "Zastávky") else kt("Info", "Info") }, onTab)
            Spacer(Modifier.height(4.dp))
        } else if (!showsRun && !isMini) Spacer(Modifier.height(6.dp))
    }
}

private fun patternRange(info: TransitLineInfo, index: Int): String? {
    val pattern = info.patterns.getOrNull(index) ?: return null
    return listOfNotNull(pattern.firstDeparture?.substringAfter('T')?.take(5), pattern.lastDeparture?.substringAfter('T')?.take(5))
        .takeIf { it.isNotEmpty() }?.joinToString(" – ")
}

private fun TransitTripRun.positionLabel(): String = when (positionSource) {
    "gps" -> kt("GPS position", "Skutečná poloha GPS")
    "estimate-delay" -> kt("Estimated from the delay", "Odhad podle zpoždění")
    else -> kt("Estimated from the timetable", "Odhad podle jízdního řádu")
}

/** On time, or the delay in the colour it means. */
@Composable
private fun DelayChip(run: TransitTripRun, nowMs: Long) {
    val dark = LocalDark.current
    val delay = run.delayMinutes
    val late = delay != null && delay > 0
    val early = delay != null && delay < 0
    val text = when {
        run.realtime == TransitRealtimeKind.STALE -> transitRealtimeLabel(TransitRealtimeKind.STALE)
        delay == null -> transitRealtimeLabel(TransitRealtimeKind.SCHEDULED)
        late -> transitDelay(delay)
        early -> transitDelay(delay)
        else -> kt("On time", "Na čas")
    }
    val ink = when {
        run.realtime == TransitRealtimeKind.STALE -> secondaryText
        late -> if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)
        else -> Vela.open
    }
    val bg = if (late) ink.copy(alpha = 0.14f) else ink.copy(alpha = 0.12f)
    Surface(shape = CircleShape, color = bg) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(if (run.realtime == TransitRealtimeKind.SCHEDULED) Icons.Filled.CalendarToday else Icons.Filled.Schedule,
                null, Modifier.size(13.dp), tint = ink)
            Text(text, color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/* ───────────── Timeline ───────────── */

private fun LazyListScope.timeline(
    model: AppModel,
    stops: List<TransitStopTime>,
    lineColor: Color,
    selectedId: String?,
    run: TransitTripRun?,
    nowMs: Long,
    clock: (Long) -> String,
    onFocus: (Place) -> Unit,
) {
    val selectedIndex = stops.indexOfFirst { it.place.id == selectedId }
    itemsIndexed(stops, key = { index, stop -> "${stop.place.id}-$index" }) { index, stop ->
        val selected = index == selectedIndex
        var expanded by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(selected) { if (!selected) expanded = false }
        Column {
            TimelineRow(stop, index, stops.lastIndex, lineColor, selected, run, nowMs, clock, onClick = { onFocus(stop.place) })
            SectionReveal(selected) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(onClick = { expanded = !expanded }, shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.weight(1f)) {
                            Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(kt("Departures from here", "Odjezdy odsud"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                SectionArrow(expanded)
                            }
                        }
                        FilledTonalIconButton(onClick = { model.tapRouteStop(stop.place) }) {
                            Icon(Icons.Filled.Info, kt("Stop details", "Detail zastávky"))
                        }
                    }
                    SectionReveal(expanded) {
                        InlineDepartures(model, interfaceSurface, BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant), nowMs, clock)
                    }
                }
            }
        }
    }
}

/** Ink that reads on a colour of any lightness. */
private fun inkOn(color: Color): Color =
    if (androidx.core.graphics.ColorUtils.calculateLuminance(color.toArgb()) > 0.45) Color(0xFF14181F) else Color.White

/**
 * One stop of the timeline. On the left the time the vehicle is due, with the timetable's time
 * struck out above it when the vehicle is off it, and under both how it stands: late, early or
 * on time. The rail shows where the vehicle is: the line behind its icon has been travelled
 * and is light, the line ahead keeps the line's colour.
 */
@Composable
private fun TimelineRow(
    stop: TransitStopTime, index: Int, lastIndex: Int, lineColor: Color, selected: Boolean, run: TransitTripRun?,
    nowMs: Long, clock: (Long) -> String, onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val timed = run != null
    val live = timed && run!!.realtime != TransitRealtimeKind.SCHEDULED
    val stage = if (timed) stopStage(index, run!!, nowMs) else StopStage.UPCOMING
    val passed = stage == StopStage.PASSED
    val current = stage == StopStage.CURRENT
    val next = stage == StopStage.NEXT
    val ink = if (passed) primaryText.copy(alpha = 0.48f) else primaryText
    val subInk = if (passed) secondaryText.copy(alpha = 0.7f) else secondaryText
    val dark = LocalDark.current
    val vehicleHere = current && live
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }.background(if (selected) interfaceAccent.copy(alpha = 0.10f) else Color.Transparent)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.width(82.dp).padding(top = 11.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (timed) {
                val moment = stop.departure ?: stop.arrival
                val shift = stop.scheduledMoment?.let { planned -> moment?.let { ((it - planned) / 60_000.0).toInt() } }
                if (shift != null && shift != 0 && stop.scheduledMoment != null) {
                    Text(clock(stop.scheduledMoment!!), color = subInk, fontSize = 12.sp,
                        textDecoration = TextDecoration.LineThrough, maxLines = 1)
                }
                Text(moment?.let(clock) ?: "·", color = if (stop.cancelled) Vela.closed else ink, fontSize = 16.sp,
                    fontWeight = if (current || next) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1,
                    textDecoration = if (stop.cancelled) TextDecoration.LineThrough else null)
                // How the vehicle stands against the timetable, the same at every stop it has
                // left behind it and at every one still ahead.
                val standing = run!!.delayMinutes?.takeIf { live }
                standing?.let {
                    val text = when {
                        it > 0 -> kt("$it min late", "$it min zpoždění")
                        it < 0 -> kt("${-it} min early", "${-it} min před časem")
                        else -> kt("on time", "podle jízdního řádu")
                    }
                    Text(text, color = when {
                        it > 0 -> Vela.warnText(dark)
                        it < 0 -> Vela.open
                        else -> subInk
                    }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        // The rail with the stop on it: behind the vehicle light, ahead in the line's colour.
        Column(Modifier.width(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (vehicleHere) {
                // The vehicle, on its way from the stop above to this one.
                Box(
                    Modifier.padding(top = 4.dp).size(30.dp).clip(CircleShape).background(lineColor)
                        .border(2.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(vehicleIcon(run!!.line.vehicle), kt("Live vehicle", "Živé vozidlo"), tint = inkOn(lineColor), modifier = Modifier.size(18.dp))
                }
                Canvas(Modifier.width(4.dp).height(12.dp)) {
                    drawLine(subInk.copy(alpha = 0.55f), center.copy(y = 0f), center.copy(y = size.height), strokeWidth = 3.dp.toPx())
                }
            }
            val markY = 20.dp
            Canvas(Modifier.width(32.dp).height(if (timed) 60.dp else 56.dp)) {
                val x = center.x
                val y = markY.toPx()
                val stroke = 3.dp.toPx()
                if (index > 0) drawLine(if (passed || current) subInk.copy(alpha = 0.55f) else lineColor, Offset(x, 0f), Offset(x, y), strokeWidth = stroke)
                if (index < lastIndex) drawLine(if (passed) subInk.copy(alpha = 0.55f) else lineColor, Offset(x, y), Offset(x, size.height), strokeWidth = stroke)
                // The stop: a dot on the line, a ring around the one picked or the one the vehicle is heading for.
                val radius = (if (current || selected) 7.dp else 5.dp).toPx()
                drawCircle(Color.White, radius + 1.5.dp.toPx(), Offset(x, y))
                drawCircle(if (passed) subInk.copy(alpha = 0.8f) else lineColor, radius, Offset(x, y))
                if (selected) drawCircle(Color.White, radius - 3.dp.toPx(), Offset(x, y))
            }
        }
        Column(Modifier.weight(1f).padding(top = 11.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stop.place.name, color = ink, fontSize = 16.sp, fontWeight = when {
                current || next || selected -> FontWeight.Bold
                index == 0 || index == lastIndex -> FontWeight.SemiBold
                else -> FontWeight.Medium
            }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val notes = buildList {
                stop.platform?.takeIf(String::isNotBlank)?.let { add(kt("Platform $it", "nást. $it")) }
                if (stop.requestStop) add(kt("On request", "Na znamení"))
                if (stop.cancelled) add(kt("Cancelled", "Zrušeno"))
            }
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), color = if (stop.cancelled) Vela.closed else subInk, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (vehicleHere) Text(kt("Vehicle on its way here", "Vozidlo sem jede"), color = lineColor, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/* ───────────── Selected stop ───────────── */

/** Under the picked stop: the next services of this line from there, live where the feed has them. */
@Composable
private fun InlineDepartures(model: AppModel, cardColor: Color, cardBorder: BorderStroke, nowMs: Long, clock: (Long) -> String) {
    if (model.selectedTransitStop == null) return
    val board = model.selectedStopBoard
    Column(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 6.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(cardColor).border(cardBorder, RoundedCornerShape(20.dp)).padding(vertical = 6.dp)) {
            when {
                board == null && model.boardFinished -> Text(kt("Departures unavailable", "Odjezdy nejsou dostupné"), Modifier.padding(14.dp), color = secondaryText)
                board == null -> Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = interfaceAccent)
                    Text(kt("Departures from here", "Odjezdy odsud"), color = secondaryText, fontSize = 13.sp)
                }
                board.departures.isEmpty() -> Text(kt("No more departures of this line today.", "Dnes už žádné další odjezdy této linky."),
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = secondaryText, fontSize = 13.sp)
                else -> {
                    Text(kt("Departures from here", "Odjezdy odsud"), Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp),
                        color = interfaceAccentText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    board.departures.take(4).forEach { row ->
                        StopDepartureRow(row, nowMs, clock, guiding = false, onClick = { model.previewDeparture(row) })
                    }
                }
            }
        }
    }
}

@Composable
private fun LineAboutCard(info: TransitLineInfo, cardColor: Color) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cardColor).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(kt("About the line", "O lince"), color = interfaceAccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        info.description?.let { Text(it, color = primaryText, fontSize = 14.sp) }
        val runs = listOfNotNull(info.runsFrom, info.runsUntil).joinToString(" – ")
        if (runs.isNotBlank()) Text(kt("Runs $runs", "Jede $runs"), color = secondaryText, fontSize = 13.sp)
        info.features.forEach { Text("· $it", color = secondaryText, fontSize = 13.sp) }
        info.notes.forEach { Text("· $it", color = secondaryText, fontSize = 13.sp) }
    }
}

/* ───────────── INFO ───────────── */

/** Everything else the feed knows about this service, folded into sections that open on demand. */
@Composable
private fun VehicleInfoTab(model: AppModel, run: TransitTripRun, navBottom: Dp) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = navBottom + 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (model.transitDetail is AppModel.TransitDetail.Vehicle) item("position") {
            DetailSection(Icons.Filled.MyLocation, kt("Vehicle position", "Poloha vozidla"), startOpen = true) {
                InfoLine(Icons.Filled.Schedule, run.positionLabel() ?: kt("No position", "Bez polohy"))
                run.positionAt?.let { InfoLine(Icons.Filled.Update, kt("Position at %s", "Poloha v %s").format(Fmt.time(java.util.Date(it)))) }
                run.updatedAt?.let { InfoLine(Icons.Filled.Update, kt("Times updated %s", "Časy aktualizovány %s").format(Fmt.time(java.util.Date(it)))) }
                run.vehicleLabel?.let { InfoLine(Icons.Filled.DirectionsTransit, kt("Vehicle %s", "Vozidlo %s").format(it)) }
                if (run.offRoute) InfoLine(Icons.Filled.WarningAmber, kt("Off the planned route", "Mimo plánovanou trasu"), warn = true)
            }
        }
        item("service") {
            val extras = run.extras
            val journey = extras.sub("journey")
            DetailSection(Icons.Filled.Info, kt("Service", "Spoj"), startOpen = true) {
                InfoLine(Icons.Filled.DirectionsTransit, "${transitModeName(run.line.vehicle)} ${run.line.line}")
                run.tripId?.let { InfoLine(Icons.Filled.Tag, it) }
                run.serviceDate?.let { InfoLine(Icons.Filled.CalendarMonth, it) }
                journey.text("namespace")?.let { ns -> InfoLine(Icons.Filled.VpnKey, "$ns : ${journey.text("key").orEmpty()}") }
                extras.text("trip_short_name")?.let { InfoLine(Icons.Filled.Numbers, it) }
                extras.rows("features").forEach { f -> localizedLabel(f["label"])?.let { InfoLine(Icons.Filled.CheckCircle, it) } }
                extras.rows("links").forEach { link ->
                    val j = link.sub("journey")
                    InfoLine(Icons.Filled.Link, listOfNotNull(link.text("kind"), j.text("namespace"), j.text("key")).joinToString(" · "))
                }
                extras.rows("connections").forEach { c ->
                    InfoLine(Icons.Filled.TransferWithinAStation, listOfNotNull(c.text("line"), c.text("destination"), c.text("note")).joinToString(" · "))
                }
                extras.sub("notes")["long"].let { notes -> (notes as? List<Any?>)?.filterIsInstance<String>()?.forEach { InfoLine(Icons.Filled.Notes, it) } }
            }
        }
        item("alerts") {
            val alerts = run.extras.rows("alerts")
            if (alerts.isNotEmpty()) DetailSection(Icons.Filled.WarningAmber, kt("Service alerts", "Výluky a omezení")) {
                alerts.forEach { alert ->
                    Row(Modifier.fillMaxWidth().tap { alert.text("alert_id")?.let { model.obehyScreen = ObehyScreen.Alert(it) } }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(localizedLabel(alert["header"]) ?: kt("Service alert", "Výluka"), Modifier.weight(1f), color = primaryText, fontSize = 14.sp)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
                    }
                }
            }
        }
        item("composition") {
            if (run.provider == app.kite.core.TransitProviderId.OBEHY_API && run.tripId != null) {
                DetailSection(Icons.Filled.ViewStream, kt("Composition", "Řazení")) {
                    CompositionLines(run.tripId!!, run.serviceDate ?: todayPrague())
                }
            }
        }
        item("circulation") {
            if (run.provider == app.kite.core.TransitProviderId.OBEHY_API && run.tripId != null) {
                DetailSection(Icons.Filled.Loop, kt("Circulation", "Oběh")) {
                    CirculationLines(run.tripId!!, run.serviceDate ?: todayPrague())
                }
            }
        }
        item("history") {
            if (run.provider == app.kite.core.TransitProviderId.OBEHY_API && run.tripId != null) {
                DetailSection(Icons.Filled.History, kt("History", "Historie")) {
                    HistoryLines(run.tripId!!)
                }
            }
        }
        item("vehicle") {
            if (run.vehicleId != null && run.provider == app.kite.core.TransitProviderId.OBEHY_API) {
                DetailSection(Icons.Filled.DirectionsTransit, kt("Vehicle", "Vozidlo")) {
                    VehicleLines(run.vehicleId!!, model)
                }
            }
        }
        item("source") { Box(Modifier.padding(top = 10.dp)) { TransitSourceFooter(run.provider) } }
    }
}

private fun todayPrague() = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Prague")).toString()

/** A titled card that opens on tap; its content is loaded the first time it opens. */
@Composable
private fun DetailSection(icon: ImageVector, title: String, startOpen: Boolean = false, warn: Boolean = false, content: @Composable () -> Unit) {
    KiteDisclosure(title, icon, initiallyOpen = startOpen) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { content() }
    }
}

@Composable
private fun InfoLine(icon: ImageVector, text: String, warn: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = if (warn) Vela.warnText(LocalDark.current) else interfaceAccentText)
        Text(text, Modifier.weight(1f), color = primaryText, fontSize = 14.sp)
    }
}

/** Lazy content: loaded the first time the section is composed, i.e. when it opens. */
@Composable
private fun <T> LazyInfo(load: suspend () -> T?, content: @Composable (T) -> Unit) {
    var data by remember { mutableStateOf<T?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        failed = false
        val result = optionalData("Obehy detail") { load() }
        if (result == null) failed = true else data = result
    }
    when {
        data != null -> content(data!!)
        failed -> Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Not available right now.", "Zatím není dostupné."), Modifier.weight(1f), color = secondaryText, fontSize = 13.sp)
            TextButton({ attempt++ }) { Text(kt("Retry", "Opakovat")) }
        }
        else -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
    }
}

@Composable
private fun CompositionLines(tripId: String, date: String) {
    LazyInfo(load = {
        // The API answers 202 while it gathers the report; one wait is enough for most requests.
        var response = ObehyApi.Passenger.composition(tripId, date, null)
        if (response.status == 202 || response.json["status"] == "pending") {
            delay((response.retrySeconds ?: 3) * 1000L)
            response = ObehyApi.Passenger.composition(tripId, date, null)
        }
        response.json
    }) { record ->
        val units = record.rows("units")
        if (units.isEmpty()) InfoLine(Icons.Filled.Info, kt("No composition report yet.", "Zatím žádné údaje o řazení."))
        units.forEach { unit ->
            val label = listOfNotNull(unit.text("coach_number"), unit.text("vehicle_type") ?: localizedLabel(unit["label"])).joinToString(" · ")
            val detail = unit.rows("features").mapNotNull { localizedLabel(it["label"]) ?: it.text("text") }.joinToString(" · ")
            InfoLine(Icons.Filled.Train, listOfNotNull(label, detail.takeIf(String::isNotBlank)).joinToString("  ·  "))
        }
    }
}

@Composable
private fun CirculationLines(tripId: String, date: String) {
    LazyInfo(load = { ObehyApi.Passenger.circulation(tripId, date) }) { record ->
        val observed = record.rows("observed")
        val planned = record.sub("planned").rows("trips")
        if (observed.isEmpty() && planned.isEmpty()) InfoLine(Icons.Filled.Info, kt("No circulation known for this service.", "Oběh tohoto spoje není znám."))
        observed.forEach { vehicle ->
            InfoLine(Icons.Filled.DirectionsTransit, kt("Observed · %s", "Pozorovaný oběh · %s").format(vehicle.text("display_name") ?: vehicle.text("vehicle_id").orEmpty()))
            vehicle.rows("journeys").forEach { journey ->
                InfoLine(Icons.Filled.TripOrigin, listOfNotNull(journey.sub("line").text("short_name"), journey.text("headsign"), journey.text("origin"), journey.text("destination"),
                    journey.at("departure")?.let { Fmt.time(java.util.Date(it)) }).filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
        if (planned.isNotEmpty()) InfoLine(Icons.Filled.Assignment, kt("Planned block", "Plánovaný oběh"))
        planned.forEach { trip ->
            InfoLine(Icons.Filled.TripOrigin, listOfNotNull(trip.sub("line").text("short_name"), trip.text("headsign"), trip.text("origin"), trip.text("destination"),
                trip.at("departure")?.let { Fmt.time(java.util.Date(it)) }).filter { it.isNotBlank() }.joinToString(" · "))
        }
    }
}

@Composable
private fun HistoryLines(tripId: String) {
    LazyInfo(load = { ObehyApi.Passenger.history(tripId, null, null) }) { record ->
        val segment = record.sub("segment")
        val days = record.rows("days").size
        val summary = listOfNotNull(
            kt("$days recorded days", "Zaznamenaných dní: $days"),
            segment["median_delay_min"].num()?.let { kt("Median %d min", "Medián %d min").format(it.toInt()) },
            segment["runs"].num()?.let { kt("Samples: %d", "Počet jízd: %d").format(it.toInt()) },
        )
        if (summary.size == 1) InfoLine(Icons.Filled.Info, kt("No history recorded yet.", "Historie zatím není zaznamenaná."))
        summary.forEach { InfoLine(Icons.Filled.Insights, it) }
        record.rows("days").take(7).forEach { day ->
            InfoLine(Icons.Filled.CalendarMonth, listOfNotNull(day.text("service_date"), if (day["cancelled"] == true) kt("cancelled", "zrušeno") else null).joinToString(" · "))
        }
    }
}

@Composable
private fun VehicleLines(vehicleId: String, model: AppModel) {
    LazyInfo(load = { ObehyApi.Passenger.vehicle(vehicleId) }) { record ->
        val traits = record.sub("vehicle").sub("traits")
        val registry = record.sub("registry")
        InfoLine(Icons.Filled.DirectionsTransit, registry.text("public_label") ?: traits.text("fleet_number") ?: vehicleId)
        record.rows("attributes").forEach { attribute ->
            InfoLine(Icons.Filled.Label, listOfNotNull(localizedLabel(attribute["label"]) ?: attribute.text("attribute"), attribute.text("value")).joinToString(": "))
        }
        registry.text("manufacturer")?.let { InfoLine(Icons.Filled.Build, it) }
        registry.text("model")?.let { InfoLine(Icons.Filled.ModelTraining, it) }
        traits.text("operator")?.let { InfoLine(Icons.Filled.Business, it) }
        traits.text("licence_plate")?.let { InfoLine(Icons.Filled.Pin, it) }
        traits["low_floor"]?.let { InfoLine(Icons.Filled.Accessible, if (it == true) kt("Low floor", "Nízkopodlažní") else kt("Not low floor", "Není nízkopodlažní")) }
        traits["air_conditioning"]?.let { InfoLine(Icons.Filled.AcUnit, if (it == true) kt("Air conditioning", "Klimatizace") else kt("No air conditioning", "Bez klimatizace")) }
        record.rows("reports").forEach { source -> InfoLine(Icons.Filled.Sensors, listOfNotNull(localizedLabel(source["label"]) ?: source.text("source"), source.at("last_seen")?.let { Fmt.time(java.util.Date(it)) }).joinToString(" · ")) }
        Row(Modifier.fillMaxWidth().tap { model.obehyScreen = ObehyScreen.Vehicle(vehicleId) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Operating history of the vehicle", "Provozní historie vozidla"), Modifier.weight(1f), color = interfaceAccentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
    }
}
