package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Currency
import java.util.Date

@Composable
internal fun LeaveCountdownPill(
    trip: TransitTrip,
    live: Map<String, TransitLive>,
    compact: Boolean = false,
    nowOverride: Long? = null,
) {
    var localNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    if (nowOverride == null) {
        LaunchedEffect(trip.id) {
            while (true) {
                localNow = System.currentTimeMillis()
                kotlinx.coroutines.delay(15_000L)
            }
        }
    }
    val now = nowOverride ?: localNow
    val pace = AppSettings.learnedWalkingPace
    val countdown = remember(trip.id, live, pace, now / 15_000L) {
        trip.leaveCountdown(now, live, pace)
    } ?: return
    val urgent = countdown.secondsUntilLeave <= 90L
    val mins = kotlin.math.ceil(countdown.secondsUntilLeave.coerceAtLeast(0L) / 60.0).toInt()
    val label = when {
        countdown.secondsUntilLeave <= 60L -> kt("Leave now!", "Vyraz teď!")
        compact -> kt("Leave in $mins min", "Vyraz za $mins min")
        else -> kt("Leave in $mins min · ${tripTime(countdown.leaveAtMillis)}", "Vyraz za $mins min · ${tripTime(countdown.leaveAtMillis)}")
    }
    val bg = if (urgent) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val fg = if (urgent) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(color = bg, shape = androidx.compose.foundation.shape.CircleShape) {
        Row(
            Modifier.padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 4.dp else 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = fg, modifier = Modifier.size(if (compact) 14.dp else 16.dp))
            Text(label, color = fg, fontSize = if (compact) KType.caption else KType.footnote, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun TransitDetailHeader(model: AppModel, trip: TransitTrip, section: Int?, back: () -> Unit) {
    val leg = section?.let(trip.legs::getOrNull)
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Back", "Zpět")) }
        Column(Modifier.weight(1f)) {
            Text(when {
                leg == null -> kt("Journey details", "Detail spojení")
                leg.isWalk -> kt("On foot", "Pěší úsek")
                else -> kt("Stops · ${leg.line}", "Zastávky · ${leg.line}")
            }, fontSize = KType.headline, color = primaryText, fontWeight = FontWeight.Bold)
            Text(if (leg == null) "${tripTime(trip.depart)} → ${tripTime(trip.arrive)} · ${Fmt.duration(trip.durationSeconds)}"
                else "${section + 1} / ${trip.legs.size} · ${Fmt.duration(leg.durationSeconds)}",
                color = secondaryText, fontSize = KType.caption)
        }
        val onMap = model.detent != SheetDetent.FULL
        IconButton({
            when {
                onMap -> model.detent = SheetDetent.FULL
                leg != null -> {
                    val stop = model.transitStepPreview?.takeIf { it.plannerLegIndex == section }?.stop
                    model.previewTransitStep(leg, stop, plannerLegIndex = section)
                }
                else -> model.showWholeTransitTrip()
            }
        }) {
            Icon(if (onMap) Icons.Filled.ExpandLess else Icons.Filled.Map,
                if (onMap) kt("Expand details", "Rozbalit detail") else kt("Show on map", "Zobrazit na mapě"),
                tint = interfaceAccentText)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitPlannerDetail(model: AppModel, original: TransitTrip, section: Int?, openSection: (Int, TransitLeg) -> Unit) {
    val trip = model.latestTransit(original) ?: original
    val itineraryScroll = rememberLazyListState()
    val current = section?.let(trip.legs::getOrNull)
    if (section != null && current != null) {
        key(section) { TransitPlannerLeg(model, trip, section, current, openSection) }
        return
    }

    val context = LocalContext.current
    val live = model.transitLive
    val plan = model.routePlan("", original)
    // The same connection is recognised whatever a delay did to its times, and the mark follows a save at once.
    val saved = plan != null && model.isTripSaved(original)
    val disrupted = trip.rides.any { it.cancelled || live[it.tripId]?.cancelled == true } ||
        trip.transferWarnings(live, AppSettings.learnedWalkingPace).any { it.kind == TransferTiming.Kind.MISSED }

    val dark = LocalDark.current
    val cardBorder = androidx.compose.foundation.BorderStroke(
        1.dp,
        if (dark) Color.White.copy(alpha = 0.11f) else secondaryText.copy(alpha = 0.15f),
    )
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = itineraryScroll, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)) {
            item {
                val pillBorder = BorderStroke(
                    1.dp,
                    if (dark) Color.White.copy(alpha = 0.14f) else secondaryText.copy(alpha = 0.18f),
                )
                val firstRide = trip.rides.firstOrNull()
                val firstLive = firstRide?.let { live[it.tripId] }
                val firstDelay = firstLive?.board?.departureDelay ?: firstRide?.delayMinutes
                val anyCancelled = trip.rides.any { it.cancelled || live[it.tripId]?.cancelled == true }
                val hasGps = trip.rides.any { live[it.tripId]?.gps == true }
                val minFareLabel = remember(trip.fares) {
                    val locale = java.util.Locale.getDefault()
                    trip.fares.flatMap { it.ticketChoices }.flatten().minByOrNull { it.amount }?.let { fare ->
                        runCatching {
                            NumberFormat.getCurrencyInstance(locale).apply {
                                currency = Currency.getInstance(fare.currency)
                            }.format(fare.amount)
                        }.getOrNull()
                    }
                }
                val providerLabel = when (trip.provider) {
                    TransitProviderId.OBEHY_MOTIS, TransitProviderId.OBEHY_API -> "Oběhy.cz"
                    TransitProviderId.TRANSITOUS -> "Transitous"
                    TransitProviderId.GOOGLE -> "Google"
                    TransitProviderId.OFFLINE -> kt("Offline", "Offline")
                }
                val changes = when (trip.transfers) {
                    0 -> kt("Direct", "Přímé")
                    1 -> kt("1 transfer", "1 přestup")
                    in 2..4 -> kt("${trip.transfers} transfers", "${trip.transfers} přestupy")
                    else -> kt("${trip.transfers} transfers", "${trip.transfers} přestupů")
                }
                Surface(
                    color = interfaceSurface,
                    shape = RoundedCornerShape(24.dp),
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(trip.depart?.let { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                                .format(Date(it)) }.orEmpty(), Modifier.weight(1f), color = secondaryText, fontSize = KType.caption)
                            Text(providerLabel, color = secondaryText, fontSize = KType.caption)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(kt("Depart", "Odjezd"), color = secondaryText, fontSize = KType.caption)
                                Text(tripTime(trip.depart), color = primaryText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1.1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(Fmt.duration(trip.durationSeconds), color = interfaceAccentText,
                                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f).height(2.dp).background(interfaceAccent.copy(alpha = 0.45f)))
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = interfaceAccentText)
                                }
                            }
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                                Text(kt("Arrive", "Příjezd"), color = secondaryText, fontSize = KType.caption)
                                Text(tripTime(trip.arrive), color = primaryText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        LeaveCountdownPill(trip, live)
                        Box(Modifier.fillMaxWidth().height(1.dp).background(secondaryText.copy(alpha = .14f)))
                        // Compact metadata pills matching Leave now / Options style.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(changes + "  ·  " + Fmt.duration(trip.walkSeconds) + " " + kt("walk", "pěšky"),
                                modifier = Modifier.padding(vertical = 5.dp), color = secondaryText,
                                fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            when {
                                anyCancelled -> PlannerMetaPill(
                                    icon = Icons.Filled.Cancel,
                                    text = kt("Cancelled", "Zrušeno"),
                                    tint = transitAlertInk(),
                                    bg = transitAlertInk().copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, transitAlertInk().copy(alpha = 0.35f)),
                                )
                                firstDelay != null && firstDelay > 0 -> PlannerMetaPill(
                                    icon = Icons.Filled.Schedule,
                                    text = transitDelay(firstDelay),
                                    tint = transitAlertInk(),
                                    bg = transitAlertInk().copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, transitAlertInk().copy(alpha = 0.35f)),
                                )
                                hasGps -> PlannerMetaPill(
                                    icon = Icons.Filled.Sensors,
                                    text = if (firstDelay != null) kt("Live · ${transitDelay(firstDelay)}", "Živě · ${transitDelay(firstDelay)}") else kt("Live GPS", "Živě GPS"),
                                    tint = if (dark) Vela.openDark else Vela.open,
                                    bg = (if (dark) Vela.openDark else Vela.open).copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, (if (dark) Vela.openDark else Vela.open).copy(alpha = 0.34f)),
                                )
                                firstDelay != null -> PlannerMetaPill(
                                    icon = Icons.Filled.CheckCircle,
                                    text = transitDelay(firstDelay),
                                    tint = if (dark) Vela.openDark else Vela.open,
                                    bg = (if (dark) Vela.openDark else Vela.open).copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, (if (dark) Vela.openDark else Vela.open).copy(alpha = 0.30f)),
                                )
                                else -> PlannerMetaPill(
                                    icon = Icons.Filled.EventNote,
                                    text = kt("Timetable", "Jízdní řád"),
                                    border = pillBorder,
                                )
                            }
                            if (minFareLabel != null) {
                                PlannerMetaPill(
                                    icon = Icons.Filled.ConfirmationNumber,
                                    text = minFareLabel,
                                    tint = interfaceAccentText,
                                    bg = interfaceAccent.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.30f)),
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            trip.legs.forEachIndexed { idx, leg ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (idx > 0) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(13.dp), tint = secondaryText.copy(alpha = 0.7f))
                                    }
                                    if (leg.isWalk) {
                                        Row(
                                            Modifier.heightIn(min = 26.dp).clip(RoundedCornerShape(8.dp)).background(interfaceChip)
                                                .padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(12.dp), tint = interfaceAccentText)
                                            Text(Fmt.duration(leg.durationSeconds), color = secondaryText, fontSize = KType.caption,
                                                fontWeight = FontWeight.Medium)
                                        }
                                    } else {
                                        LineChip(leg)
                                    }
                                }
                            }
                        }
                        TransitTimeBar(trip, live)
                        TransitTransferNotes(trip, live)
                    }
                }
            }
            itemsIndexed(trip.legs) { index, leg ->
                val prev = trip.legs.getOrNull(index - 1)
                val prevColor = prev?.let { if (it.isWalk) interfaceAccentText else plannerLineColor(it) }
                val prevDashed = prev?.isWalk == true
                // A same-vehicle continuation has no gap to wait for, so no wait node is shown.
                val wait = trip.boardingWait(index, live)?.takeIf { it.seconds >= 60 && !leg.continuesFromPrevious }
                if (wait != null) {
                    TimelineNode(
                        time = wait.readyAt,
                        inColor = prevColor,
                        inDashed = prevDashed,
                        outColor = secondaryText.copy(alpha = 0.45f),
                        dotColor = secondaryText.copy(alpha = 0.45f),
                        ring = true,
                    ) {
                        Surface(color = interfaceChip, shape = RoundedCornerShape(14.dp), border = cardBorder,
                            modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Filled.Schedule, null, Modifier.size(16.dp), tint = interfaceAccentText)
                                    Text(kt("Wait for departure", "Čekání na spoj") + " · " + Fmt.duration(wait.seconds),
                                        color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
                                }
                                Text(listOf(leg.fromName, "${tripTime(wait.readyAt)}–${tripTime(wait.departure)}")
                                    .filter(String::isNotBlank).joinToString(" · "), color = secondaryText, fontSize = KType.caption)
                            }
                        }
                    }
                    PlannerLegRow(leg, trip.legs.getOrNull(index + 1), live[leg.tripId], null, false) { openSection(index, leg) }
                } else {
                    PlannerLegRow(leg, trip.legs.getOrNull(index + 1), live[leg.tripId], prevColor, prevDashed) { openSection(index, leg) }
                }
            }
            item {
                val lastLeg = trip.legs.lastOrNull()
                trip.arrive?.let {
                    TimelineNode(
                        time = it,
                        inColor = lastLeg?.let { l -> if (l.isWalk) interfaceAccentText else plannerLineColor(l) },
                        inDashed = lastLeg?.isWalk == true,
                        outColor = null,
                        dotColor = interfaceAccentText,
                    ) {
                        Column {
                            Text(kt("Arrival · ${tripTime(it)}", "V cíli · ${tripTime(it)}"),
                                color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.subheadline)
                            lastLeg?.toName?.takeUnless { n -> n.isBlank() || n == "END" }?.let { dest ->
                                Text(dest, color = secondaryText, fontSize = KType.caption)
                            }
                        }
                    }
                }
                if (trip.fares.isNotEmpty() || trip.rides.any { it.operator?.let { o -> o.salesUrl != null || o.fareInfoUrl != null } == true }) {
                    PlannerTickets(trip)
                }
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
            Button(if (disrupted) model::loadTransit else model::startTransitNavigation, Modifier.fillMaxWidth()) {
                Icon(if (disrupted) Icons.Filled.Refresh else Icons.Filled.Navigation, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (disrupted) kt("Find another connection", "Najít jiné spojení") else kt("Start navigation", "Spustit navigaci"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton({ model.saveTransitPlan(original) }, enabled = !saved && plan != null && original.depart != null) {
                    Icon(if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"))
                }
                TextButton({ plan?.let { context.share(shareConnection(it, trip)) } }, enabled = plan != null) {
                    Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(kt("Share", "Sdílet"))
                }
            }
        }
    }
}

@Composable
private fun PlannerLegRow(
    leg: TransitLeg,
    nextLeg: TransitLeg?,
    live: TransitLive?,
    inColor: Color?,
    inDashed: Boolean,
    select: () -> Unit,
) {
    val dark = LocalDark.current
    val board = live?.board ?: leg.calls.firstOrNull()
    val exit = live?.exit ?: leg.calls.lastOrNull()
    val tint = if (leg.isWalk) interfaceAccentText else plannerLineColor(leg)
    val legBorder = androidx.compose.foundation.BorderStroke(
        1.dp,
        if (dark) Color.White.copy(alpha = 0.12f) else secondaryText.copy(alpha = 0.15f),
    )
    TimelineNode(
        time = board?.departure ?: leg.depart,
        inColor = inColor,
        inDashed = inDashed,
        outColor = tint,
        outDashed = leg.isWalk,
        dotColor = tint,
    ) {
        Surface(onClick = select, shape = RoundedCornerShape(16.dp), color = interfaceSurface, border = legBorder) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!leg.isWalk && leg.continuesFromPrevious) {
                        Surface(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(8.dp)) {
                            Text(kt("Stay on board", "Zůstaňte ve vozidle"),
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = tint, fontSize = KType.caption, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (leg.isWalk) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(vehicleIcon(leg.vehicle), null, Modifier.size(18.dp), tint = tint)
                            Text(kt("Walk", "Pěšky") + " · ${Fmt.duration(leg.durationSeconds)} · ${Fmt.distance(leg.distanceMeters)}",
                                color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
                        }
                        val walkDest = leg.toName.takeUnless { it.isBlank() || it == "END" } ?: kt("Destination", "Cíl")
                        Text(walkDest, color = secondaryText, fontSize = KType.caption, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            LineChip(leg)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                val headsign = leg.headsign?.takeIf(String::isNotBlank)
                                Text(
                                    headsign?.let { kt("Towards $it", "Směr $it") }
                                        ?: leg.operator?.name?.takeIf(String::isNotBlank)
                                        ?: leg.line.ifBlank { leg.mode },
                                    color = primaryText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (headsign != null) leg.operator?.name?.takeIf(String::isNotBlank)?.let {
                                    Text(it, color = secondaryText, fontSize = KType.caption,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        HorizontalDivider(color = if (dark) Color.White.copy(alpha = 0.08f) else secondaryText.copy(alpha = 0.12f))
                        CompactEndpoint(leg.fromName, board?.departure ?: leg.depart, board?.platform,
                            board?.scheduledDeparture ?: leg.scheduledDeparture, board?.departureDelay ?: leg.delayMinutes,
                            emphasized = true)
                        val stopSummary = buildList {
                            add(Fmt.duration(leg.durationSeconds))
                            if (leg.stops > 0) add(when (leg.stops) {
                                1 -> kt("1 stop", "1 zastávka")
                                in 2..4 -> kt("${leg.stops} stops", "${leg.stops} zastávky")
                                else -> kt("${leg.stops} stops", "${leg.stops} zastávek")
                            })
                            val nextPoint = leg.path.lastOrNull()?.let { endPt ->
                                nextLeg?.path?.firstOrNull()?.takeIf { it.distanceTo(endPt) > 12.0 }
                            }
                            StationExits.boardingAdvice(leg, nextPoint)?.let { advice ->
                                add(kt(advice.boarding.en, advice.boarding.cs))
                            }
                        }.joinToString(" · ")
                        Text(stopSummary, Modifier.padding(start = 54.dp), color = secondaryText, fontSize = KType.caption, fontWeight = FontWeight.Medium)
                        CompactEndpoint(leg.toName, exit?.arrival ?: leg.arrive, exit?.platform,
                            exit?.scheduledArrival ?: leg.scheduledArrival, exit?.arrivalDelay)
                        PlannerLegStatus(leg, live)
                    }
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(end = 9.dp), tint = secondaryText)
            }
        }
    }
}

/**
 * One node of the journey's narrow time/dots axis: the time sits left of the dot and the spine runs
 * from the previous node's color through this node's color, dashed on walking stretches.
 */
@Composable
private fun TimelineNode(
    time: Long?,
    inColor: Color?,
    inDashed: Boolean,
    outColor: Color?,
    dotColor: Color,
    outDashed: Boolean = false,
    ring: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(tripTime(time),
            Modifier.width(52.dp).padding(top = 1.dp, end = 9.dp, bottom = 6.dp),
            color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline, textAlign = TextAlign.End)
        Box(Modifier.width(20.dp).fillMaxHeight().drawBehind {
            val x = size.width / 2f
            val dot = Offset(x, 11.dp.toPx())
            val stroke = 2.dp.toPx()
            inColor?.let { drawLine(it, Offset(x, 0f), dot, stroke, pathEffect = if (inDashed) walkDash() else null) }
            outColor?.let { drawLine(it, dot, Offset(x, size.height), stroke, pathEffect = if (outDashed) walkDash() else null) }
            if (ring) drawCircle(dotColor, radius = 4.dp.toPx(), center = dot, style = Stroke(width = stroke))
            else drawCircle(dotColor, radius = 4.5.dp.toPx(), center = dot)
        })
        Column(Modifier.weight(1f).padding(bottom = 12.dp), content = content)
    }
}

@Composable
private fun PlannerMetaPill(
    icon: ImageVector,
    text: String,
    border: BorderStroke,
    tint: Color = primaryText,
    bg: Color = interfaceChip,
) {
    Surface(
        shape = CircleShape,
        color = bg,
        border = border,
    ) {
        Row(
            Modifier.height(28.dp).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, Modifier.size(13.dp), tint = if (tint == primaryText) interfaceAccentText else tint)
            Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1)
        }
    }
}

/** Compact endpoint line for the overview rows: crisp bold time, optional struck-through schedule, stop name and tonal platform pill. */
@Composable
private fun CompactEndpoint(
    name: String,
    time: Long?,
    platform: String?,
    scheduled: Long? = null,
    delay: Int? = null,
    emphasized: Boolean = false,
) {
    val dark = LocalDark.current
    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.widthIn(min = 45.dp)) {
            val changed = delay != null && delay != 0
            Text(
                tripTime(time),
                color = if (changed && delay > 0) transitAlertInk() else primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = if (emphasized) 15.sp else KType.subheadline,
            )
            if (changed && scheduled != null && tripTime(time) != tripTime(scheduled)) {
                Text(tripTime(scheduled), color = secondaryText, fontSize = KType.caption2,
                    textDecoration = TextDecoration.LineThrough)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                name.ifBlank { "—" },
                color = primaryText,
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = KType.subheadline,
            )
            platform?.takeIf(String::isNotBlank)?.let { plat ->
                Surface(
                    shape = CircleShape,
                    color = interfaceAccent.copy(alpha = if (dark) 0.20f else 0.13f),
                ) {
                    Text(
                        kt("Platform $plat", "Nástupiště $plat"),
                        Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        color = interfaceAccentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** Dash pattern marking walking stretches of the axis. */
private fun DrawScope.walkDash(): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))

@Composable
private fun JourneyEndpoint(
    name: String,
    time: Long?,
    platform: String?,
    scheduled: Long? = null,
    delay: Int? = null,
    dotColor: Color = interfaceAccentText,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.widthIn(min = 45.dp)) {
            val changed = delay != null && delay != 0
            Text(tripTime(time), color = if (changed && delay > 0) transitAlertInk() else primaryText,
                fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
            if (changed && scheduled != null && tripTime(time) != tripTime(scheduled)) {
                Text(tripTime(scheduled), color = secondaryText, fontSize = KType.caption,
                    textDecoration = TextDecoration.LineThrough)
            }
        }
        Box(
            Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(dotColor),
        )
        Column {
            Text(name, color = primaryText, fontSize = KType.subheadline)
            platform?.takeIf(String::isNotBlank)?.let {
                Text(kt("Platform $it", "Nástupiště $it"), color = interfaceAccentText, fontSize = KType.caption)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlannerLegStatus(leg: TransitLeg, live: TransitLive?) {
    val alert = transitAlertInk()
    val delay = live?.board?.departureDelay ?: leg.delayMinutes
    val notices = live?.notices?.ifEmpty { leg.notices } ?: leg.notices
    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        when {
            leg.cancelled || live?.cancelled == true -> Text(kt("Cancelled", "Zrušeno"), color = alert, fontSize = KType.caption)
            delay != null -> Text(transitDelay(delay), color = if (delay > 0) alert else interfaceAccentText, fontSize = KType.caption)
            else -> Text(kt("Scheduled times", "Časy podle jízdního řádu"), color = secondaryText, fontSize = KType.caption)
        }
        if (notices.isNotEmpty()) Text(kt("Service alert", "Omezení provozu"), color = alert, fontSize = KType.caption)
        if (leg.wheelchairAccessible) Icon(Icons.Filled.Accessible, kt("Wheelchair accessible", "Bezbariérový spoj"), Modifier.size(16.dp), tint = secondaryText)
        if (leg.bikesAllowed) Icon(Icons.Filled.PedalBike, kt("Carries bicycles", "Přeprava kol"), Modifier.size(16.dp), tint = secondaryText)
        if (leg.reservationRequired) Text(kt("Reservation required", "Povinná místenka"), color = secondaryText, fontSize = KType.caption)
    }
}

@Composable
private fun transitAlertInk() = if (LocalDark.current) Vela.closedDark else Vela.closed

@Composable
private fun TransitPlannerLeg(model: AppModel, trip: TransitTrip, index: Int, leg: TransitLeg, openSection: (Int, TransitLeg) -> Unit) {
    val live = model.transitLive[leg.tripId]
    val openTicket = rememberOpenTicket()
    val tint = plannerLineColor(leg)
    val selectedStop = model.transitStepPreview?.stop
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (leg.isWalk) Text("${Fmt.distance(leg.distanceMeters)} · ${leg.toName}", color = primaryText)
                    else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LineChip(leg)
                            Text(leg.operator?.name.orEmpty(), color = primaryText)
                        }
                        leg.headsign?.let { Text(kt("Towards $it", "Směr $it"), color = secondaryText, fontSize = KType.subheadline) }
                        TransitStatus(leg, live)
                        val obehyId = leg.obehyTripId
                        val serviceDate = leg.obehyServiceDate
                        if (obehyId != null && serviceDate != null) {
                            TextButton({
                                model.previewDeparture(app.kite.core.Transitous.Departure(
                                    leg.line, leg.mode, leg.color, leg.textColor, leg.headsign ?: leg.toName,
                                    leg.depart ?: System.currentTimeMillis(), leg.delayMinutes, leg.tripId,
                                    provider = leg.provider, obehyTripId = obehyId, serviceDate = serviceDate,
                                ))
                            }) { Text(kt("Service in Oběhy.cz", "Spoj v Oběhy.cz")) }
                        }
                    }
                }
            }
            if (CzechRail.lookup(leg) != null) item { RailRestrictions(leg) }
            if (leg.isWalk) {
                itemsIndexed(leg.walkSteps) { _, step ->
                    Surface(onClick = { model.previewTransitStep(leg, step.location, plannerLegIndex = index) },
                        color = interfaceGround, shape = RoundedCornerShape(14.dp)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(maneuverIcon(step.type), null, tint = interfaceAccentText)
                            Text(step.instruction, Modifier.weight(1f), color = primaryText)
                        }
                    }
                }
            } else {
                itemsIndexed(leg.calls, key = { i, c -> "${c.stopId ?: c.name}:$i" }) { stopIndex, scheduled ->
                    val call = live?.matchCall(scheduled) ?: scheduled
                    val first = stopIndex == 0
                    val last = stopIndex == leg.calls.lastIndex
                    val validAt = scheduled.at.takeIf { it.lat != 0.0 || it.lng != 0.0 }
                    val selected = validAt != null && selectedStop == validAt
                    val time = if (last) call.arrival ?: call.departure else call.departure ?: call.arrival
                    val delay = if (last) call.arrivalDelay else call.departureDelay
                    val showMissingMiddle = first && leg.calls.size == 2 && leg.stops > 1
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp)).background(if (selected) interfaceChip else interfaceGround)
                                .clickable { model.previewTransitStep(leg, validAt, plannerLegIndex = index) }
                                .drawBehind {
                                    val x = (10.dp + 52.dp + 10.dp).toPx()
                                    val y = size.height / 2f
                                    drawLine(tint.copy(alpha = 0.62f), Offset(x, if (first) y else 0f),
                                        Offset(x, if (last) y else size.height), strokeWidth = 2.dp.toPx())
                                    drawCircle(tint, radius = (if (selected || first || last) 5.dp else 3.5.dp).toPx(), center = Offset(x, y))
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.width(52.dp)) {
                                Text(tripTime(time), color = primaryText, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold)
                                if (delay != null && delay != 0) Text(transitDelay(delay), color = if (delay > 0) Vela.closed else interfaceAccentText,
                                    fontSize = KType.caption2)
                            }
                            Spacer(Modifier.width(20.dp))
                            Column(Modifier.weight(1f).padding(start = 6.dp, top = 6.dp, bottom = 6.dp)) {
                                Text(call.name, color = primaryText, fontWeight = if (first || last) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = KType.subheadline)
                                val label = when {
                                    call.cancelled -> kt("Stop skipped", "Zastávka vynechána")
                                    first -> kt("Board", "Nástup")
                                    last -> kt("Get off", "Výstup")
                                    else -> ""
                                }
                                val platform = call.platform?.takeIf(String::isNotBlank)?.let { kt("Platform $it", "Nástupiště $it") }
                                val secondary = listOfNotNull(label.takeIf(String::isNotEmpty), platform).joinToString(" · ")
                                if (secondary.isNotEmpty()) Text(secondary, color = if (call.cancelled) Vela.closed else secondaryText,
                                    fontSize = KType.caption)
                            }
                        }
                        if (showMissingMiddle) {
                            Text(
                                kt("${leg.stops - 1} intermediate stops · ${Fmt.duration(leg.durationSeconds)}",
                                    "${leg.stops - 1} mezizastávek · ${Fmt.duration(leg.durationSeconds)}"),
                                color = secondaryText,
                                fontSize = KType.caption,
                                modifier = Modifier.padding(start = 88.dp, top = 2.dp, bottom = 2.dp),
                            )
                        }
                    }
                }
            }
            val operator = leg.operator
            val booking = CzechRail.booking(leg, czechUi)
            val link = booking ?: operator?.fareInfoUrl ?: operator?.website
            if (operator != null && link != null) item {
                TextButton({ openTicket(leg, link) }) {
                    Text(when {
                        booking != null -> kt("Buy ticket", "Koupit jízdenku")
                        operator.fareInfoUrl != null -> kt("Fare information", "Informace o jízdném")
                        else -> kt("Operator website", "Web dopravce")
                    })
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.OpenInNew, null, Modifier.size(16.dp))
                }
            }
            if ((leg.isWalk && leg.walkSteps.isEmpty()) || (!leg.isWalk && leg.calls.isEmpty())) {
                item {
                    JourneyEndpoint(leg.fromName, leg.depart, null)
                    JourneyEndpoint(leg.toName, leg.arrive, null)
                }
            }
        }
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ trip.legs.getOrNull(index - 1)?.let { openSection(index - 1, it) } }, enabled = index > 0) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(kt("Previous leg", "Předchozí úsek"))
            }
            TextButton({ trip.legs.getOrNull(index + 1)?.let { openSection(index + 1, it) } }, enabled = index < trip.legs.lastIndex) {
                Text(kt("Next leg", "Další úsek"))
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun RailRestrictions(leg: TransitLeg) {
    val key = CzechRail.lookup(leg) ?: return
    val context = LocalContext.current
    var restrictions by remember(key) { mutableStateOf<List<CzechRail.Restriction>?>(null) }
    var loaded by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        restrictions = optionalData("Rail") { CzechRail.serviceRestrictions(key) }
        loaded = true
    }
    val relevant = restrictions?.filter { it.appliesToTime(leg) }
    if (relevant?.isEmpty() == true) return
    Surface(color = interfaceChip, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(kt("Restrictions on this train · ČD", "Omezení na trase vlaku · ČD"),
                color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
            when {
                !loaded -> LinearProgressIndicator(Modifier.fillMaxWidth())
                relevant == null -> TextButton({ context.open(CzechRail.restrictions) }) { Text(kt("Check on ČD", "Ověřit u ČD")) }
                else -> {
                    Text(kt("May include sections outside your ride.", "Přehled může zahrnovat i úseky mimo vaši jízdu."),
                        color = secondaryText, fontSize = KType.caption)
                    relevant.forEach { restriction ->
                        Row(Modifier.fillMaxWidth().then(restriction.url?.let { url -> Modifier.clickable { context.open(url) } } ?: Modifier)
                            .padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Icon(Icons.Filled.Warning, null, Modifier.size(18.dp), tint = Vela.closed)
                            Column(Modifier.weight(1f)) {
                                Text(restriction.sections.joinToString("\n").ifBlank { kt("Traffic restriction", "Omezení provozu") },
                                    color = primaryText, fontWeight = FontWeight.Medium, fontSize = KType.caption)
                                if (restriction.title.isNotBlank()) Text(restriction.title, color = secondaryText, fontSize = KType.caption)
                            }
                            if (restriction.url != null) Icon(Icons.Filled.OpenInNew, kt("Open details", "Otevřít detail"),
                                Modifier.size(16.dp), tint = interfaceAccentText)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlannerTickets(trip: TransitTrip) {
    val openTicket = rememberOpenTicket()
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val offers = trip.rides.mapNotNull { leg ->
        val operator = leg.operator ?: return@mapNotNull null
        val booking = CzechRail.booking(leg, czechUi)
        val link = booking ?: operator.fareInfoUrl ?: return@mapNotNull null
        Triple(leg, link, booking != null)
    }.distinct()
    Surface(color = interfaceChip, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(kt("Tickets", "Jízdenky"), color = primaryText, fontSize = KType.headline, fontWeight = FontWeight.Bold)
            for (group in trip.fares) {
                val legs = group.rideIndices.mapNotNull(trip.legs::getOrNull)
                if (legs.isEmpty()) continue
                Text("${legs.first().fromName} → ${legs.last().toName}", color = primaryText, fontWeight = FontWeight.Medium)
                for (choices in group.ticketChoices) {
                    Text(choices.joinToString(" / ") { fare ->
                        val price = NumberFormat.getCurrencyInstance(locale).apply { currency = Currency.getInstance(fare.currency) }
                        listOfNotNull(fare.name, fare.riderCategory, price.format(fare.amount)).joinToString(" · ")
                    }, color = secondaryText, fontSize = KType.caption)
                }
            }
            for ((leg, url, sale) in offers) {
                OutlinedButton({ openTicket(leg, url) }, Modifier.fillMaxWidth()) {
                    Icon(if (sale) Icons.Filled.ConfirmationNumber else Icons.Filled.Info, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text((if (sale) kt("Buy ticket", "Koupit jízdenku") else kt("Fare information", "Informace o jízdném")) +
                            " · ${leg.operator?.name ?: leg.line}")
                        Text("${leg.fromName} → ${leg.toName}", color = secondaryText, fontSize = KType.caption)
                    }
                    Icon(Icons.Filled.OpenInNew, null, Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun rememberOpenTicket(): (TransitLeg, String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    return { leg, url ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    val resolved = optionalData("Rail") { CzechRail.resolveBooking(leg, czechUi, url) } ?: url
                    context.open(resolved)
                } finally {
                    opening = false
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitPlannerOptionsSheet(
    options: TransitOptions,
    close: () -> Unit,
    apply: (TransitOptions) -> Unit,
) {
    var draft by remember(options) { mutableStateOf(options) }
    TripSheet(kt("Connection options", "Možnosti spojení"), kt("Cancel", "Zrušit"), close) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(color = interfaceSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(kt("Travel by", "Dopravní prostředky"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((mode, icon, label) in listOf(
                            Triple(TransitModeFilter.TRAIN, Icons.Filled.Train, kt("Train", "Vlak")),
                            Triple(TransitModeFilter.METRO, Icons.Filled.Subway, kt("Metro", "Metro")),
                            Triple(TransitModeFilter.TRAM, Icons.Filled.Tram, kt("Tram", "Tramvaj")),
                            Triple(TransitModeFilter.BUS, Icons.Filled.DirectionsBus, kt("Bus", "Autobus")),
                            Triple(TransitModeFilter.TROLLEYBUS, Icons.Filled.DirectionsBus, kt("Trolleybus", "Trolejbus")),
                            Triple(TransitModeFilter.FERRY, Icons.Filled.DirectionsBoat, kt("Ferry", "Přívoz")),
                            Triple(TransitModeFilter.CABLE, Icons.Filled.Terrain, kt("Cable car", "Lanovka")),
                        )) {
                            val on = mode in draft.modes
                            FilterChip(
                                selected = on,
                                onClick = { draft = draft.copy(modes = if (on) draft.modes - mode else draft.modes + mode) },
                                leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
                                label = { Text(label) },
                                enabled = !on || draft.modes.size > 1,
                            )
                        }
                    }
                }
            }
            Surface(color = interfaceSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(kt("Comfort & access", "Pohodlí a přístupnost"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(draft.direct, { draft = draft.copy(direct = !draft.direct) },
                            leadingIcon = { Icon(Icons.Filled.TrendingFlat, null, Modifier.size(16.dp)) },
                            label = { Text(kt("Direct only", "Bez přestupu")) })
                        FilterChip(draft.bicycle, { draft = draft.copy(bicycle = !draft.bicycle) },
                            leadingIcon = { Icon(Icons.Filled.PedalBike, null, Modifier.size(16.dp)) },
                            label = { Text(kt("With a bike", "S kolem")) })
                        FilterChip(draft.wheelchair, { draft = draft.copy(wheelchair = !draft.wheelchair) },
                            leadingIcon = { Icon(Icons.Filled.Accessible, null, Modifier.size(16.dp)) },
                            label = { Text(kt("Wheelchair", "Bezbariérové")) })
                    }
                }
            }
            Surface(color = interfaceSurface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(kt("Maximum transfers", "Maximálně přestupů"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            for (limit in listOf(null, 0, 1, 2, 3)) {
                                val on = draft.maxTransfers == limit
                                FilterChip(on, { draft = draft.copy(maxTransfers = if (on) null else limit) },
                                    label = { Text(if (limit == null) kt("Any", "Neomezeně") else "$limit") })
                            }
                        }
                    }
                    HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(kt("Maximum walking", "Maximální chůze"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            for (minutes in listOf(null, 5, 10, 15, 25)) {
                                val on = draft.maxWalkMinutes == minutes
                                FilterChip(on, { draft = draft.copy(maxWalkMinutes = if (on) null else minutes) },
                                    label = { Text(minutes?.let { kt("$it min", "$it min") } ?: kt("Default", "Výchozí")) })
                            }
                        }
                    }
                    HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(kt("Minimum transfer time", "Minimální čas na přestup"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            for (minutes in listOf(null, 3, 5, 10)) {
                                val on = draft.minTransferMinutes == minutes
                                FilterChip(on, { draft = draft.copy(minTransferMinutes = if (on) null else minutes) },
                                    label = { Text(minutes?.let { kt("$it min", "$it min") } ?: kt("Default", "Výchozí")) })
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { draft = TransitOptions() },
                    enabled = draft != TransitOptions(),
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) { Text(kt("Reset", "Výchozí")) }
                Button(
                    onClick = { apply(draft) },
                    shape = CircleShape,
                    modifier = Modifier.weight(1.4f),
                ) { Text(kt("Apply", "Použít")) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransitPlannerOptions(options: TransitOptions, apply: (TransitOptions) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val customized = options != TransitOptions()
    Surface(
        color = interfaceSurface,
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (customized) interfaceAccent.copy(alpha = 0.35f) else secondaryText.copy(alpha = 0.14f),
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Tune, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
            Text(kt("Connection options", "Možnosti spojení"), Modifier.weight(1f), color = primaryText, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold)
            if (customized) {
                Surface(color = interfaceAccent.copy(alpha = 0.16f), shape = CircleShape) {
                    Text(kt("Active", "Aktivní"), Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        color = interfaceAccentText, fontSize = KType.caption, fontWeight = FontWeight.Bold)
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(20.dp))
        }
    }
    if (open) TransitPlannerOptionsSheet(options, close = { open = false }) { updated ->
        open = false
        if (updated != options) apply(updated)
    }
}

@Composable
private fun plannerLineColor(leg: TransitLeg): Color =
    Color(0xFF000000 or if (LocalDark.current) NavigationDrawing.nightTransit(leg.mapColor) else leg.mapColor)

private fun shareConnection(plan: SavedPlan, trip: TransitTrip): String = buildString {
    appendLine(plan.name)
    trip.depart?.let {
        appendLine(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(Date(it)) +
            " · ${tripTime(it)}–${tripTime(trip.arrive)} · ${Fmt.duration(trip.durationSeconds)}")
    }
    appendLine()
    for (leg in trip.legs) {
        val mode = if (leg.isWalk) kt("Walk", "Pěšky") else leg.line.ifBlank { leg.operator?.name ?: leg.mode }
        appendLine("${tripTime(leg.depart)}–${tripTime(leg.arrive)} · $mode · ${leg.fromName} → ${leg.toName}")
    }
    appendLine()
    append(plan.shareText().substringAfterLast('\n'))
}

private fun tripTime(time: Long?): String = time?.let { Fmt.time(Date(it)) } ?: "—"
