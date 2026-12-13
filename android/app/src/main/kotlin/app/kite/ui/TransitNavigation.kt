@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.Place
import app.kite.core.TransitAboard
import app.kite.core.TransitCall
import app.kite.core.TransitColors
import app.kite.core.TransitLeg
import app.kite.core.TransitLive
import app.kite.core.TransitMapStop
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import java.util.Date

@Composable
fun TransitNavigationOverlay(model: AppModel, journey: TransitGuidance, showMapbox: Boolean) {
    val leg = journey.leg
    val phase = journey.phase
    val status = model.transitLive[leg?.tripId]
    val refreshedTrip = model.latestTransit(journey.trip) ?: journey.trip
    val station = leg?.takeIf { it.vehicle in setOf(TransitLeg.Vehicle.METRO, TransitLeg.Vehicle.TRAIN) }
    val accessAt = when (phase) {
        TransitGuidance.Phase.BOARD -> station?.let { it.calls.firstOrNull()?.at ?: it.path.firstOrNull() }
        TransitGuidance.Phase.RIDE -> station?.let { it.calls.lastOrNull()?.at ?: it.path.lastOrNull() }
        else -> null
    }
    val entrances = rememberStationEntrances(accessAt)
    var showTrip by remember { mutableStateOf(false) }
    var tripDetent by remember { mutableStateOf(SheetDetent.FULL) }
    var showDepartures by remember(journey.legIndex) { mutableStateOf(false) }
    var showSwitchTrip by remember { mutableStateOf(false) }
    var showAboardPicker by remember { mutableStateOf(false) }
    var showAccess by remember(journey.legIndex, phase) { mutableStateOf(false) }
    var confirmEnd by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(journey) {
        while (true) { delay(5000); now = System.currentTimeMillis() }
    }
    val transferAtRisk = remember(refreshedTrip, journey.legIndex, model.transitLive) {
        val current = refreshedTrip.legs.getOrNull(journey.legIndex) ?: return@remember false
        val nextTransit = refreshedTrip.legs.drop(journey.legIndex + 1).firstOrNull { !it.isWalk } ?: return@remember false
        val arrDelay = (model.transitLive[current.tripId]?.exit?.arrivalDelay ?: current.delayMinutes ?: 0)
        val arr = (model.transitLive[current.tripId]?.exit?.arrival ?: current.arrive)?.plus(if (model.transitLive[current.tripId]?.exit?.arrival != null) 0L else arrDelay * 60_000L)
            ?: return@remember false
        val dep = model.transitLive[nextTransit.tripId]?.board?.departure ?: nextTransit.depart ?: return@remember false
        arr + 60_000L > dep
    }
    val walking = journey.walking
    if (walking != null && !showTrip) {
        NavigationOverlay(model, walking, showMapbox, transitWalk = journey,
            onTransitTrip = { tripDetent = SheetDetent.FULL; showTrip = true })
        return
    }
    BackHandler {
        if (showTrip) {
            showTrip = false
            model.stopTransitOverview()
        } else confirmEnd = true
    }
    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
        val full = maxHeight
        if (showMapbox) MapboxAttribution(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 112.dp))
        if (!showTrip && AppSettings.rainRadar) {
            RadarCaption(
                Modifier.align(Alignment.TopStart).padding(start = 16.dp, end = 68.dp, top = 10.dp),
                overview = null,
            )
        }
        if (!showTrip) Column(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().glass(RoundedCornerShape(25.dp), solid = true)
            .padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val label = when (phase) {
                TransitGuidance.Phase.WALK -> leg?.toName?.takeUnless { it.isBlank() || it == "END" }?.let { "Walk to $it" }
                    ?: "Walk to ${journey.destination.name}"
                TransitGuidance.Phase.BOARD -> "Board at ${leg?.fromName.orEmpty()}"
                TransitGuidance.Phase.RIDE -> if (journey.nearExit) "Get off at ${leg?.toName.orEmpty()}" else "On board"
                TransitGuidance.Phase.COMPLETE -> "You reached ${journey.destination.name}"
            }
            val rideColor = leg?.takeUnless { it.isWalk }?.let { Color(0xFF000000 or it.mapColor) }
            val rideInk = if (leg != null && !leg.isWalk) transitInk(leg) else primaryText
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(rideColor ?: interfaceGround).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (leg != null && !leg.isWalk) LineChip(leg)
                Text(label, color = rideInk, fontSize = KType.headline, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (phase != TransitGuidance.Phase.COMPLETE && (!journey.following || walking?.following == false))
                    IconButton(model::followTransit) { Icon(Icons.Filled.MyLocation, localizeLabel("Re-centre"), tint = rideInk) }
            }
            when (phase) {
                TransitGuidance.Phase.WALK -> {
                    if (journey.legIndex == 0) LeaveCountdownPill(refreshedTrip, model.transitLive, compact = true)
                    walking?.progress?.let {
                        Text("${Fmt.distance(it.remainingMeters)} · ${Fmt.duration(it.remainingSeconds)}", color = secondaryText)
                    }
                    if (walking == null && !journey.walkingError) Text(localizeLabel("Preparing walking guidance…"), color = secondaryText)
                    if (journey.walkingError) {
                        Text(localizeLabel("Walking directions unavailable. The transfer path is still on the map."), color = secondaryText)
                        TextButton(model::retryTransitWalk) { Text(localizeLabel("Retry walking directions")) }
                    }
                    TextButton(model::advanceTransitLeg) { Text(if (journey.legIndex == journey.trip.legs.lastIndex) "I'm at the destination" else "I'm at the stop") }
                }
                TransitGuidance.Phase.BOARD -> {
                    val live = journey.liveDeparture
                    val time = status?.board?.departure ?: live?.time ?: leg?.depart
                    val call = leg?.calls?.firstOrNull()
                    val platform = (status?.board?.platform ?: live?.platform ?: call?.platform)?.takeIf(String::isNotBlank)
                    val details = listOfNotNull(leg?.headsign?.let { "Toward $it" }, time?.let { Fmt.time(Date(it)) })
                    if (platform != null) {
                        val change = if (call?.platform != null && call.platform != platform) " · changed from ${call.platform}" else ""
                        Text(kt("Platform $platform$change", "Nástupiště $platform$change"), fontWeight = FontWeight.Bold, color = interfaceAccentText)
                    } else if (leg?.vehicle == TransitLeg.Vehicle.TRAIN) {
                        Text(localizeLabel("Platform not published"), color = secondaryText, fontSize = KType.caption)
                    }
                    if (leg != null) TransitStatus(leg, status, departureDelay = live?.delayMinutes)
                    if (details.isNotEmpty()) Text(details.joinToString(" · "), color = secondaryText)
                    if (time != null) {
                        val deltaSec = (time - now) / 1000L
                        if (deltaSec in 0..3600) {
                            val mins = kotlin.math.ceil(deltaSec / 60.0).toInt()
                            val bg = if (deltaSec <= 90) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
                            val fg = if (deltaSec <= 90) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                            Surface(color = bg, shape = CircleShape) {
                                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Schedule, null, tint = fg, modifier = Modifier.size(14.dp))
                                    Text(
                                        if (mins <= 1) kt("Departing now!", "Odjíždí teď!")
                                        else kt("Departs in $mins min", "Odjíždí za $mins min"),
                                        color = fg, fontSize = KType.caption, fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                    if (time != null && now > time + 120_000) {
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp),
                            onClick = { showSwitchTrip = true; model.fetchTransitAlternatives() },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.SwapHoriz, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                                Text(
                                    kt("This departure may have passed · Switch trip", "Tento spoj zřejmě ujel · Najít jiný spoj"),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontSize = KType.caption,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton({ showDepartures = true }) { Text(localizeLabel("Departures")) }
                        OutlinedButton(
                            onClick = model::skipMissedTransitRide,
                            enabled = !model.transitSkipping,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            if (model.transitSkipping) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Filled.FastForward, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(kt("Missed ride", "Ujel mi spoj"), fontSize = 12.5.sp)
                        }
                        Button(model::boardTransit, enabled = !journey.boarding) {
                            Text(if (journey.boarding) kt("Preparing ride…", "Připravuji jízdu…") else kt("I'm on board", "Jsem ve spoji"))
                        }
                    }
                }
                TransitGuidance.Phase.RIDE -> {
                    val positionAt = journey.lastAlongAt
                    val gps = positionAt != null && now - positionAt <= 20_000
                    val dark = LocalDark.current
                    if (journey.vehicleTrackedByGps) {
                        val okCol = if (dark) Vela.openDark else Vela.open
                        Surface(
                            shape = CircleShape,
                            color = okCol.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, okCol.copy(alpha = 0.34f)),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.GpsFixed, null, tint = okCol, modifier = Modifier.size(14.dp))
                                Text(
                                    kt("Vehicle tracked on your GPS", "Vozidlo sledováno na tvé GPS"),
                                    color = okCol, fontSize = KType.caption, fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    val next = if (gps) journey.nextStop else journey.scheduledNext(now, status)
                    next?.let {
                        val updated = status?.matchCall(it) ?: it
                        val time = (updated.arrival ?: updated.departure)?.let { event -> Fmt.time(Date(event)) }
                        val label = if (gps || updated.arrivalDelay != null || updated.departureDelay != null) "Next stop" else "Scheduled next stop"
                        Text(listOfNotNull(label, time).joinToString(" · "), fontSize = KType.caption, color = secondaryText)
                        Text(it.name, color = primaryText, fontSize = KType.headline, fontWeight = FontWeight.Bold)
                    }
                    val followingLeg = journey.trip.legs.drop(journey.legIndex + 1).firstOrNull { !it.isWalk }
                    if (followingLeg != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(localizeLabel("Transfer to"), color = secondaryText)
                        LineChip(followingLeg)
                        followingLeg.headsign?.let { Text(it, color = secondaryText, maxLines = 1) }
                    }
                    if (leg != null) TransitStatus(leg, status, arrival = true, next = next, departureDelay = journey.liveDeparture?.delayMinutes)
                    val exit = listOfNotNull(leg?.toName, (status?.exit?.arrival ?: leg?.arrive)?.let { Fmt.time(Date(it)) })
                    if (exit.isNotEmpty()) Text("Get off · ${exit.joinToString(" · ")}", color = secondaryText)
                    if (!gps) Text(localizeLabel("Waiting for a position along the route"), color = secondaryText, fontSize = KType.caption)
                    TextButton(model::advanceTransitLeg) { Text(localizeLabel("I'm off the vehicle")) }
                }
                TransitGuidance.Phase.COMPLETE -> {}
            }
            // Proactive Publiť-style ride watch banners (MISSED, WRONG_VEHICLE, PAST_EXIT, OFF_ROUTE_WALK).
            val rideAlert = journey.activeAlert
            if (phase != TransitGuidance.Phase.COMPLETE && rideAlert != TransitGuidance.RideAlert.NONE) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                when (rideAlert) {
                                    TransitGuidance.RideAlert.WRONG_VEHICLE -> Icons.Filled.DirectionsTransit
                                    TransitGuidance.RideAlert.PAST_EXIT -> Icons.Filled.WrongLocation
                                    TransitGuidance.RideAlert.OFF_ROUTE_WALK -> Icons.Filled.AltRoute
                                    else -> Icons.Filled.Schedule
                                },
                                null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                when (rideAlert) {
                                    TransitGuidance.RideAlert.MISSED -> kt("Missed this ride?", "Ujel ti tento spoj?")
                                    TransitGuidance.RideAlert.WRONG_VEHICLE -> kt("Wrong vehicle?", "Jedeš špatným spojem?")
                                    TransitGuidance.RideAlert.PAST_EXIT -> kt("Passed your exit stop?", "Přejel jsi výstupní zastávku?")
                                    TransitGuidance.RideAlert.OFF_ROUTE_WALK -> kt("Off walking path", "Mimo pěší trasu")
                                    TransitGuidance.RideAlert.NONE -> ""
                                },
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontWeight = FontWeight.Bold,
                                fontSize = KType.subheadline,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(journey::dismissAlert, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Close, kt("Dismiss", "Zavřít"), tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            when (rideAlert) {
                                TransitGuidance.RideAlert.MISSED, TransitGuidance.RideAlert.PAST_EXIT -> {
                                    Button(
                                        onClick = model::skipMissedTransitRide,
                                        enabled = !model.transitSkipping,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        if (model.transitSkipping) {
                                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(if (rideAlert == TransitGuidance.RideAlert.PAST_EXIT) kt("Route from here", "Navigovat odsud") else kt("Take next ride", "Vzít další"))
                                    }
                                }
                                TransitGuidance.RideAlert.WRONG_VEHICLE -> {
                                    Button(
                                        onClick = { showAboardPicker = true; model.loadAboardCandidates() },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(kt("Pick my vehicle", "Vybrat můj spoj"))
                                    }
                                    OutlinedButton(
                                        onClick = model::skipMissedTransitRide,
                                        enabled = !model.transitSkipping,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(kt("Take next", "Vzít další"))
                                    }
                                }
                                TransitGuidance.RideAlert.OFF_ROUTE_WALK -> {
                                    Button(
                                        onClick = { journey.dismissAlert(); model.retryTransitWalk() },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(kt("Recalculate walk", "Přepočítat chůzi"))
                                    }
                                }
                                TransitGuidance.RideAlert.NONE -> {}
                            }
                        }
                    }
                }
            }
            // Proactive "Catch an earlier connection" suggestion during walking phase.
            val faster = journey.fasterWay
            if (phase == TransitGuidance.Phase.WALK && faster != null) {
                val dark = LocalDark.current
                val okCol = if (dark) Vela.openDark else Vela.open
                Surface(
                    color = okCol.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, okCol.copy(alpha = 0.34f)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Bolt, null, tint = okCol, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                kt(
                                    "Catch an earlier ride · ${journey.fasterMinutesSaved} min faster",
                                    "Stihneš dřívější spoj · o ${journey.fasterMinutesSaved} min dříve",
                                ),
                                color = okCol, fontWeight = FontWeight.Bold, fontSize = KType.caption,
                            )
                            val lineNames = faster.rides.mapNotNull { it.line.takeIf(String::isNotBlank) }.joinToString(" → ")
                            if (lineNames.isNotEmpty()) {
                                Text(lineNames, color = primaryText, fontSize = KType.caption)
                            }
                        }
                        TextButton({ model.switchTransitTrip(faster) }) {
                            Text(kt("Switch", "Přepnout"), fontWeight = FontWeight.Bold)
                        }
                        IconButton(journey::dismissFasterWay, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Filled.Close, kt("Dismiss", "Zavřít"), tint = secondaryText, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
            if (phase != TransitGuidance.Phase.COMPLETE && transferAtRisk) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    onClick = { showSwitchTrip = true; model.fetchTransitAlternatives() },
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
                        Text(
                            kt("Transfer at risk due to delay · Switch trip", "Přestup je ohrožen zpožděním · Najít jiný spoj"),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontSize = KType.caption,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (phase != TransitGuidance.Phase.COMPLETE)
                TransitTransferNotes(refreshedTrip, model.transitLive, fromLeg = journey.legIndex)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (phase != TransitGuidance.Phase.COMPLETE) {
                    TextButton({ tripDetent = SheetDetent.FULL; showTrip = true }) { Text(localizeLabel("Trip")) }
                    if (entrances.isNotEmpty()) {
                        TextButton({ showAccess = true }) { Text(if (phase == TransitGuidance.Phase.RIDE) "Exits" else "Entrances") }
                    }
                    TextButton({ showSwitchTrip = true; model.fetchTransitAlternatives() }) { Text(kt("Switch trip", "Jiný spoj")) }
                    TextButton({ confirmEnd = true }) { Text(localizeLabel("End")) }
                } else Button(model::endNavigation) { Text(localizeLabel("Done")) }
            }
        }
        if (showTrip) Box(Modifier.align(Alignment.BottomCenter)) {
            BottomSheet(tripDetent, { tripDetent = it }, full, peekHeight = 76.dp, topClearance = 12.dp, allowPeek = false, opaque = true,
                header = {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(localizeLabel("Trip"), modifier = Modifier.weight(1f).padding(start = 6.dp),
                            color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.headline)
                        TextButton({
                            if (journey.overviewing) model.followTransit()
                            else {
                                tripDetent = SheetDetent.HALF
                                model.previewTransitJourney()
                            }
                        }) { Text(if (journey.overviewing) "Follow" else "Overview") }
                        IconButton({ tripDetent = if (tripDetent == SheetDetent.FULL) SheetDetent.HALF else SheetDetent.FULL }) {
                            Icon(if (tripDetent == SheetDetent.FULL) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                if (tripDetent == SheetDetent.FULL) "Half height" else "Expand trip")
                        }
                        IconButton({ showTrip = false; model.stopTransitOverview() }) { Icon(Icons.Filled.Close, "Close trip") }
                    }
                },
                content = {
                    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp)) {
                        if (walking != null) {
                            Text(localizeLabel("Walking directions"), color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.headline)
                            StepsList(walking.route, walking.progress?.nextIndex ?: 0)
                            HorizontalDivider()
                        }
                        TransitTimeBar(refreshedTrip, model.transitLive)
                        TransitSteps(refreshedTrip, activeLeg = journey.legIndex, live = model.transitLive, onStep = { leg, at ->
                            showTrip = false
                            model.previewTransitStep(leg, at)
                        })
                    }
                })
        }
    }
    if (showAccess && accessAt != null && entrances.isNotEmpty()) {
        StationAccessDialog(accessAt, entrances, { showAccess = false }) {
            showAccess = false
            model.showStationEntrance(it)
        }
    }
    if (showSwitchTrip) TripSheet(kt("Switch trip", "Jiný spoj"), kt("Close", "Zavřít"), { showSwitchTrip = false }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    kt("Connections from your current location", "Spoje z tvé aktuální polohy"),
                    color = secondaryText,
                    fontSize = KType.footnote,
                )
                TextButton(model::fetchTransitAlternatives, enabled = !model.transitAlternativesLoading) {
                    Text(kt("Refresh", "Obnovit"))
                }
            }
            if (model.transitAlternativesLoading && model.transitAlternatives == null) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(kt("Finding connections…", "Hledám spoje…"), color = secondaryText)
                }
            }
            model.transitAlternativesError?.let { err ->
                Text(err, color = Vela.closed, fontSize = KType.footnote)
            }
            for (alt in model.transitAlternatives.orEmpty()) {
                val rideLegs = alt.legs.filterNot { it.isWalk }
                Surface(
                    color = interfaceGround,
                    shape = RoundedCornerShape(18.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                    onClick = {
                        showSwitchTrip = false
                        model.switchTransitTrip(alt)
                    },
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val times = listOfNotNull(alt.depart?.let { Fmt.time(Date(it)) }, alt.arrive?.let { Fmt.time(Date(it)) })
                                .joinToString(" → ")
                            Text(
                                times.ifBlank { Fmt.duration(alt.durationSeconds.toDouble()) },
                                color = primaryText,
                                fontWeight = FontWeight.Bold,
                                fontSize = KType.headline,
                                modifier = Modifier.weight(1f),
                            )
                            Text(Fmt.duration(alt.durationSeconds.toDouble()), color = interfaceAccentText, fontWeight = FontWeight.SemiBold)
                        }
                        if (rideLegs.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (rl in rideLegs) LineChip(rl)
                            }
                        }
                        val firstBoard = rideLegs.firstOrNull()?.fromName
                        val transfers = (rideLegs.size - 1).coerceAtLeast(0)
                        val meta = buildList {
                            firstBoard?.takeIf(String::isNotBlank)?.let { add(kt("From $it", "Ze zastávky $it")) }
                            add(
                                when (transfers) {
                                    0 -> kt("Direct", "Přímý spoj")
                                    1 -> kt("1 transfer", "1 přestup")
                                    else -> kt("$transfers transfers", "$transfers přestupy")
                                },
                            )
                        }.joinToString(" · ")
                        Text(meta, color = secondaryText, fontSize = KType.caption)
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            OutlinedButton(
                onClick = { showSwitchTrip = false; showAboardPicker = true; model.loadAboardCandidates() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.DirectionsTransit, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(kt("I'm already on board", "Už jedu ve spoji"))
            }
            OutlinedButton(
                onClick = { showSwitchTrip = false; model.replanTransit() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(kt("Open full route planner", "Otevřít celý plánovač trasy"))
            }
        }
    }
    if (showAboardPicker) {
        AboardVehiclePickerSheet(model) { showAboardPicker = false }
    }
    if (showDepartures) TripSheet("Departures", "Done", { showDepartures = false }) {
        val call = leg?.calls?.firstOrNull()
        val at = call?.at ?: leg?.path?.firstOrNull()
        if (at != null) Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp)) {
            val stop = TransitMapStop.forCall(call?.stopId, leg?.fromName, at, leg?.mode)
            if (stop != null) DepartureBoard(stop)
        }
    }
    if (confirmEnd) AlertDialog(onDismissRequest = { confirmEnd = false },
        title = { Text(localizeLabel("End this trip?")) },
        confirmButton = { TextButton(model::endNavigation) { Text(localizeLabel("End trip")) } },
        dismissButton = { TextButton({ confirmEnd = false }) { Text(localizeLabel("Keep going")) } })
}

/**
 * Publiť-style "I'm already on board" ("Už jedu ve spoji") vehicle picker:
 * lists nearby transit vehicles (~400 m) and plans the rest of the journey straight from the moving vehicle.
 */
@Composable
internal fun AboardVehiclePickerSheet(model: AppModel, close: () -> Unit) {
    val dark = LocalDark.current
    TripSheet(kt("I'm already on board", "Už jedu ve spoji"), kt("Close", "Zavřít"), close) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    kt("Tap the vehicle you are riding (~400 m)", "Vyber spoj, ve kterém právě jedeš (~400 m)"),
                    color = secondaryText, fontSize = KType.footnote, modifier = Modifier.weight(1f),
                )
                TextButton(model::loadAboardCandidates, enabled = !model.aboardLoading && !model.aboardPlanning) {
                    Text(kt("Refresh", "Obnovit"))
                }
            }
            if (model.aboardLoading || model.aboardPlanning) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 22.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (model.aboardPlanning) kt("Planning from your vehicle…", "Plánuji z jedoucího spoje…")
                        else kt("Scanning nearby vehicles…", "Hledám spoje v okolí…"),
                        color = secondaryText,
                    )
                }
            }
            model.aboardError?.let { err ->
                Text(err, color = if (dark) Vela.closedDark else Vela.closed, fontSize = KType.footnote)
            }
            for (cand in model.aboardCandidates.orEmpty()) {
                val badgeBg = Color(TransitColors.symbolColorInt(cand.mode, cand.vehicle, dark))
                val badgeInk = Color(TransitColors.badgeTextColorInt(TransitColors.symbolColorInt(cand.mode, cand.vehicle, dark)))
                Surface(
                    color = interfaceSurface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.12f) else secondaryText.copy(alpha = 0.16f)),
                    onClick = {
                        if (!model.aboardPlanning) {
                            model.planFromAboardVehicle(cand, onDone = close)
                        }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(color = badgeBg, shape = RoundedCornerShape(10.dp)) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(vehicleIcon(cand.vehicle), null, Modifier.size(16.dp), tint = badgeInk)
                                Text(cand.line, color = badgeInk, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                cand.headsign?.takeIf(String::isNotBlank)?.let { kt("Towards $it", "Směr $it") }
                                    ?: cand.line,
                                color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline,
                                maxLines = 1,
                            )
                            val dist = Fmt.distance(cand.distanceMeters)
                            val src = if (cand.realTime) kt("Live GPS", "Živě GPS") else kt("Estimated", "Odhad")
                            val delayText = cand.delayMinutes?.takeIf { it != 0 }?.let { transitDelay(it) }
                            Text(
                                listOfNotNull(dist, src, delayText).joinToString(" · "),
                                color = secondaryText, fontSize = KType.caption,
                            )
                        }
                        Icon(Icons.Filled.ChevronRight, null, tint = secondaryText)
                    }
                }
            }
        }
    }
}

internal fun transitDelay(minutes: Int): String = when {
    minutes > 0 -> kt("$minutes min late", "Zpoždění $minutes min")
    minutes < 0 -> kt("${-minutes} min early", "Náskok ${-minutes} min")
    else -> kt("On time", "Jede včas")
}

@Composable
internal fun TransitStatus(
    leg: TransitLeg, live: TransitLive?, arrival: Boolean = false, next: TransitCall? = null, departureDelay: Int? = null,
) {
    val context = LocalContext.current
    val boardingDelay = live?.board?.departureDelay ?: departureDelay ?: leg.delayMinutes
    val nextStop = next?.let { live?.matchCall(it) ?: it }
    val nextDelay = nextStop?.let { it.arrivalDelay ?: it.departureDelay }
    val exitDelay = live?.exit?.arrivalDelay ?: leg.calls.lastOrNull()?.arrivalDelay
    val delay = if (arrival) nextDelay ?: exitDelay ?: boardingDelay else boardingDelay
    if (live?.cancelled == true || leg.cancelled) {
        Text(localizeLabel("Service cancelled or stop skipped"), color = Vela.closed, fontSize = KType.caption)
    } else {
        val prefix = when {
            !arrival || nextDelay != null || delay == null -> ""
            exitDelay != null -> kt("Exit stop · ", "Výstupní zastávka · ")
            else -> kt("Boarding update · ", "Nástupní zastávka · ")
        }
        val ink = when {
            delay == null -> secondaryText
            delay > 0 -> Vela.closed
            else -> interfaceAccentText
        }
        if (arrival && delay != null) {
            Surface(color = ink.copy(alpha = 0.12f), shape = RoundedCornerShape(8.dp)) {
                Text(prefix + transitDelay(delay), Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = ink)
            }
        } else Text(delay?.let(::transitDelay) ?: kt("Scheduled time", "Podle jízdního řádu"), fontSize = KType.caption, color = ink)
        if (live?.stale == true || leg.stale) {
            val label = kt("Last known update", "Poslední známá aktualizace")
            val at = live?.updatedAt?.let { Fmt.time(java.util.Date(it)) }
            Text(listOfNotNull(label, at).joinToString(" · "), fontSize = KType.caption, color = secondaryText)
        } else live?.position?.let {
            Text(if (live.gps) kt("Live vehicle position on map", "Živá poloha vozu na mapě")
                else kt("Estimated vehicle position on map", "Odhadovaná poloha vozu na mapě"),
                fontSize = KType.caption, color = secondaryText)
        }
        live?.occupancy?.let { Text(kt("Occupancy · $it", "Obsazenost · ${localizeLabel(it)}"), fontSize = KType.caption, color = secondaryText) }
    }
    for (notice in live?.notices ?: leg.notices) {
        val title = notice.title.ifBlank { kt("Service alert", "Omezení provozu") }
        var expanded by remember(notice) { mutableStateOf(false) }
        TextButton({ expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(title, modifier = Modifier.weight(1f, fill = false))
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
        }
        if (expanded) {
            if (notice.message.isNotBlank()) Text(notice.message, fontSize = KType.caption, color = primaryText)
            notice.url?.let { url -> TextButton({ context.open(url) }) { Text(localizeLabel("Operator notice")) } }
        }
    }

}


@Composable
internal fun TransitVehicleCard(info: TransitVehicleInfo, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val kind = when (info.vehicle) {
        TransitLeg.Vehicle.WALK, TransitLeg.Vehicle.OTHER -> kt("Transit vehicle", "Vozidlo veřejné dopravy")
        TransitLeg.Vehicle.BUS -> kt("Bus", "Autobus")
        TransitLeg.Vehicle.TROLLEYBUS -> kt("Trolleybus", "Trolejbus")
        TransitLeg.Vehicle.TRAM -> kt("Tram", "Tramvaj")
        TransitLeg.Vehicle.TRAIN -> kt("Train", "Vlak")
        TransitLeg.Vehicle.METRO -> kt("Metro", "Metro")
        TransitLeg.Vehicle.FERRY -> kt("Ferry", "Trajekt")
    }
    val dark = LocalDark.current
    val badgeBg = if (info.estimated) interfaceChip else (if (dark) Vela.openDark else Vela.open).copy(alpha = 0.16f)
    val badgeInk = if (info.estimated) secondaryText else (if (dark) Vela.openDark else Vela.open)
    TransitMapCard(
        title = listOf(kind, info.line).filter { it.isNotBlank() }.joinToString(" "),
        subtitle = if (info.estimated) kt("Timetable estimate", "Odhad dle jízdního řádu") else kt("Live GPS tracking", "Živá poloha GPS"),
        vehicle = info.vehicle,
        onClose = onClose,
        modifier = modifier,
    ) {
        Row(
            Modifier.padding(top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.clip(CircleShape).background(badgeBg).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(badgeInk))
                Text(
                    if (info.estimated) kt("Scheduled", "Podle řádu") else kt("Live", "Živě"),
                    color = badgeInk,
                    fontSize = KType.caption2,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (info.line.isNotBlank()) {
                Text(
                    kt("Line ${info.line}", "Linka ${info.line}"),
                    color = primaryText,
                    fontSize = KType.caption,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
internal fun TransitStopCard(model: AppModel, place: Place, modifier: Modifier = Modifier) {
    val vehicle = TransitMapStop.vehicle(place)
    TransitMapCard(
        title = place.name,
        subtitle = kt("Public transport stop", "Zastávka veřejné dopravy"),
        vehicle = vehicle,
        onClose = model::closeTransitStop,
        modifier = modifier,
    ) {
        Column(
            Modifier
                .padding(top = 6.dp)
                .heightIn(max = 265.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            DepartureBoard(place, maxRows = 4, heading = false, expandable = true,
                onDeparture = if (model.isGuiding) null else { departure -> model.previewDeparture(departure, returnTo = place) })
        }
        if (!model.isGuiding) {
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        model.closeTransitStop()
                        model.openDirections(place)
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Directions, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(kt("Directions", "Trasa sem"), fontSize = KType.caption, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        model.closeTransitStop()
                        model.select(place)
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Info, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(kt("Details", "Detail"), fontSize = KType.caption, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TransitMapCard(
    title: String,
    subtitle: String,
    vehicle: TransitLeg.Vehicle?,
    onClose: () -> Unit,
    modifier: Modifier,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(26.dp)
    val dark = LocalDark.current
    Surface(
        modifier = modifier.padding(14.dp).widthIn(max = 372.dp),
        shape = shape,
        color = interfaceSheet,
        shadowElevation = 10.dp,
        tonalElevation = 4.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = if (dark) 0.14f else 0.6f)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(interfaceHighlight),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        vehicle?.let(MapIcons::transitGlyph) ?: Icons.Filled.DirectionsTransit,
                        null,
                        tint = interfaceOnHighlight,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = KType.headline, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(subtitle, color = secondaryText, fontSize = KType.caption)
                }
                IconButton(onClose, Modifier.size(34.dp).clip(CircleShape).background(interfaceChip)) {
                    Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = primaryText, modifier = Modifier.size(18.dp))
                }
            }
            if (content != null) content()
        }
    }
}
