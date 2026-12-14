package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

@Composable
internal fun TransitStopSheet(
    model: AppModel,
    place: Place,
    height: Dp,
    aboveDock: Boolean,
    coverUnderlyingSheet: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val preference = AppSettings.czechTransitSource
    val zone = remember(place.location) {
        if (CzechGeography.isInCzechia(place.location)) ZoneId.of("Europe/Prague") else ZoneId.systemDefault()
    }
    val scope = rememberCoroutineScope()
    var minute by rememberSaveable(place.id) { mutableIntStateOf(0) }
    var direction by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    var lineFilter by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    var day by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    var arrivals by rememberSaveable(place.id) { mutableStateOf(false) }
    var tab by rememberSaveable(place.id) { mutableIntStateOf(0) }
    val platformsAtHub = remember(place.id) {
        TransitMapStop.hubs(listOf(place) + model.visibleStopPlatforms.filter { it.id != place.id &&
            it.location.distanceTo(place.location) <= 400 }).first()
    }
    var grouped by rememberSaveable(place.id) { mutableStateOf(platformsAtHub.size > 1 || place.id.startsWith("transit-station:")) }
    var byHour by rememberSaveable(place.id) { mutableStateOf(false) }
    var mode by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    var platformFilter by rememberSaveable(place.id) { mutableStateOf<String?>(null) }
    var limit by rememberSaveable(place.id) { mutableIntStateOf(8) }
    var retry by remember { mutableIntStateOf(0) }
    var answered by remember(place.id, day, minute, arrivals, preference, grouped, retry) { mutableStateOf(false) }
    var stale by remember(place.id, day, minute, arrivals, preference, grouped, retry) { mutableStateOf(false) }
    var board by remember(place.id, day, minute, arrivals, preference, grouped, retry) { mutableStateOf<Transitous.Board?>(null) }
    var stationPhotos by remember(place.id) { mutableStateOf<List<WikimediaCommons.Photo>>(emptyList()) }
    var stationExits by remember(place.id) { mutableStateOf<List<StationExits.ExitPoint>>(emptyList()) }

    LaunchedEffect(place.id, AppSettings.stationPhotos) {
        if (AppSettings.stationPhotos) {
            stationPhotos = optionalData("Wikimedia stop photos") {
                WikimediaCommons.nearby(place.location, place.name, WikimediaCommons.Profile.TRANSIT_STOP, maxPhotos = 6)
            }.orEmpty()
        } else {
            stationPhotos = emptyList()
        }
    }
    DisposableEffect(place.id) { onDispose { model.clearStationEntrance() } }
    LaunchedEffect(place.id) {
        stationExits = optionalData("OSM station exits") {
            StationExits.near(place.location, radiusMeters = 240)
        }.orEmpty()
    }

    val at = remember(day, minute, zone) { day?.let {
        LocalDate.parse(it).atTime(minute / 60, minute % 60).atZone(zone).toInstant().toEpochMilli()
    } }
    val queryToken = remember(place.id, at, arrivals, preference, grouped, retry) { Any() }
    val currentQuery by rememberUpdatedState(queryToken)
    var more by remember(queryToken) { mutableStateOf<List<Transitous.Departure>>(emptyList()) }
    var hasPaged by remember(queryToken) { mutableStateOf(false) }
    var nextCursor by remember(queryToken) { mutableStateOf<String?>(null) }
    var paging by remember(queryToken) { mutableStateOf(false) }
    var pagingFailed by remember(queryToken) { mutableStateOf(false) }
    val nativeId = place.id.takeIf { it.startsWith("transit:") || it.startsWith("transit-station:") }?.substringAfter(':')?.removePrefix("jdf_")
    var facilities by remember(place.id) { mutableStateOf<ObehyRecord?>(null) }
    var alternatePlatforms by remember(place.id) { mutableStateOf<List<Transitous.Stop>>(emptyList()) }
    LaunchedEffect(place.id, tab, preference) {
        if (tab != 2) return@LaunchedEffect
        if (nativeId != null && CzechGeography.isInCzechia(place.location)) {
            facilities = optionalData("Obehy stop place") { ObehyApi.Passenger.stop(nativeId.substringBefore(":est:")) }
        }
        val provider = TransitProviderId.entries.firstOrNull { it.wire == place.source &&
            it in setOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS) }
        val client = provider?.let(TransitRouter::motisFor) ?: TransitRouter.nearbyMotis(place.location, preference).first()
        val around = optionalData("Transit platforms") { client.stops(OutdoorData.bounds(place.location, 160.0)) }.orEmpty()
        if (nativeId != null) {
            val parent = nativeId.substringBefore(":est:")
            alternatePlatforms = around.filter { stop ->
                stop.id != place.id.substringAfter(':') && stop.parentId?.removePrefix("jdf_") == parent
            }
        }
    }

    LaunchedEffect(queryToken) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                val fresh = optionalData("Transit board") { TransitRouter.board(place, preference, at, arrivals, grouped) }
                stale = fresh == null && board != null
                if (fresh != null) {
                    if (board?.provider != null && board?.provider != fresh.provider) {
                        more = emptyList()
                        nextCursor = null
                        hasPaged = false
                    }
                    board = fresh
                }
                answered = true
                if (at != null) break
                delay(30_000)
            } while (true)
        }
    }

    // Resolve each missing mode at its own platform. Paging cursors stay with the
    // main board. A slow supplemental feed never blocks the first departures.
    val extraBoards = remember(queryToken) { mutableStateMapOf<String, List<Transitous.Departure>>() }
    LaunchedEffect(queryToken, board, answered) {
        if (!grouped || !answered) return@LaunchedEffect
        val served = board?.departures.orEmpty().map { it.vehicle }.toSet()
        extraBoards.keys.toList().forEach { id ->
            if (platformsAtHub.any { it.id == id && TransitMapStop.vehicle(it) in served }) extraBoards.remove(id)
        }
        platformsAtHub.filter { it.id != place.id && TransitMapStop.vehicle(it)?.let { v -> v !in served } == true }
            .distinctBy { TransitMapStop.vehicle(it) }.take(4).forEach { platform ->
                launch {
                    optionalData("Station connections") {
                        TransitRouter.board(platform, preference, at, arrivals, true)
                    }?.let { extraBoards[platform.id] = it.departures }
                }
            }
    }
    val rows = extraBoards.values.fold(board?.departures.orEmpty() + more, SmartTransit::departures)
        .distinctBy { listOf(it.tripId ?: it.obehyTripId ?: it.line, it.stopId, it.sequence, it.time) }
        .filter { day == null || Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate().toString() == day }
        .sortedBy { it.time }
    val shown = rows.filter { (mode == null || it.vehicle.name == mode) &&
        (platformFilter == null || it.platform == platformFilter) &&
        (lineFilter == null || it.line == lineFilter) && (direction == null || it.headsign == direction) }
    val cursor = if (hasPaged) nextCursor else board?.nextCursor
    fun pageMore() {
        val key = cursor ?: return
        val token = queryToken
        paging = true
        pagingFailed = false
        scope.launch {
            val page = optionalData("Transit board page") { TransitRouter.board(place, preference, at, arrivals, grouped, key) }
            if (token != currentQuery) return@launch
            paging = false
            if (page == null) pagingFailed = true else {
                more = more + page.departures
                nextCursor = page.nextCursor?.takeUnless { it == key }
                hasPaged = true
                limit += 12
            }
        }
    }
    val lines = shown.distinctBy { it.mode to it.line }.filter { it.line.isNotBlank() }
    val selectedDay = day?.let(LocalDate::parse)
    val favorite = AppSettings.favoriteStops.any { it.id == place.id && it.source == place.source }
    fun toggleFavorite() {
        val favorites = AppSettings.favoriteStops
        AppSettings.favoriteStops = if (favorite) favorites.filterNot { it.id == place.id && it.source == place.source }
        else favorites + place.copy(distanceMeters = null)
    }

    val peek = !coverUnderlyingSheet && model.transitStopDetent == SheetDetent.PEEK
    BottomSheet(
        if (coverUnderlyingSheet && model.transitStopDetent == SheetDetent.PEEK) SheetDetent.HALF else model.transitStopDetent,
        { model.transitStopDetent = it; model.nudgeCameraForSheetDetent(it) },
        height,
        peekHeight = minOf(height * 0.41f, 290.dp),
        allowPeek = !coverUnderlyingSheet,
        halfFraction = if (coverUnderlyingSheet) 0.64f else 0.52f,
        fullFraction = 0.94f,
        opaque = true,
        edgeToEdge = coverUnderlyingSheet,
        onDismiss = model::closeTransitStop,
        dismissOnDragFromExpanded = false,
        detentAnimationMillis = if (AppSettings.reducedMotion) 0 else MAP_CARD_MOTION_MS,
        header = {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Surface(color = interfaceHighlight, shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Filled.DirectionsTransit, null, Modifier.padding(10.dp), tint = interfaceOnHighlight)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(place.name, color = primaryText, fontSize = KType.title3, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(kt("Public transport stop", "Zastávka veřejné dopravy"), color = secondaryText, fontSize = KType.caption)
                    }
                    if (!peek) IconButton({
                        val lat = place.location.lat.plain()
                        val lng = place.location.lng.plain()
                        context.share(place.name + "\nhttps://www.openstreetmap.org/?mlat=$lat&mlon=$lng#map=18/$lat/$lng")
                    }) {
                        Icon(Icons.Filled.Share, kt("Share stop", "Sdílet zastávku"), tint = interfaceAccentText)
                    }
                    if (!peek) IconButton(::toggleFavorite) {
                        Icon(if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder, kt("Favorite", "Oblíbit"), tint = interfaceAccentText)
                    }
                    IconButton(model::closeTransitStop) { Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = primaryText) }
                }
                if (lines.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    lines.take(8).forEach { LineChip(it.asLineLeg()) }
                    if (lines.size > 8) Text("+${lines.size - 8}", color = secondaryText)
                }
                if (peek) {
                    Text(kt("Next departures", "Nejbližší odjezdy"), color = secondaryText, fontSize = KType.caption, fontWeight = FontWeight.SemiBold)
                } else {
                    Segmented(listOf(0, 1, 2), tab, {
                        when (it) {
                            0 -> kt("Departures", "Odjezdy")
                            1 -> kt("Lines", "Linky")
                            else -> kt("Info", "Informace")
                        }
                    }) { tab = it }
                }
            }
        },
    ) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (peek && (stationPhotos.isNotEmpty() || stationExits.isNotEmpty())) item("station-overview") {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(interfaceSurface)
                    .clickable { tab = 0; model.transitStopDetent = SheetDetent.HALF }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    stationPhotos.firstOrNull()?.let { photo ->
                        AsyncImage(model = photo.thumbUrl, contentDescription = photo.title,
                            modifier = Modifier.size(68.dp, 50.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(listOfNotNull(kt("Photos", "Fotky").takeIf { stationPhotos.isNotEmpty() },
                            kt("Entrances", "Vchody").takeIf { stationExits.isNotEmpty() }).joinToString(" · "), color = primaryText)
                        stationPhotos.firstOrNull()?.let { Text("${it.author} · ${it.license}", maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = secondaryText, fontSize = KType.caption) }
                    }
                    Icon(Icons.Filled.ExpandLess, null, tint = interfaceAccentText)
                }
            }
            if (!peek && tab == 0) item("station-modes") {
                    if (rows.distinctBy { it.vehicle }.size > 1 || mode != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(mode == null, { mode = null; lineFilter = null; platformFilter = null; direction = null }, { Text(kt("All lines", "Všechny linky")) })
                        rows.distinctBy { it.vehicle }.forEach { departure ->
                            FilterChip(mode == departure.vehicle.name, { mode = departure.vehicle.name; lineFilter = null; platformFilter = null; direction = null },
                                { Text(transitModeName(departure.vehicle)) })
                        }
                    }
            }
            if (!peek && stationExits.isNotEmpty()) item("station-entrances") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stationExits.forEach { exit ->
                        FilledTonalButton(onClick = { model.showStationEntrance(exit.location) }) {
                            Icon(if (exit.kind == StationExits.Kind.ELEVATOR) Icons.Filled.Elevator else Icons.Filled.MeetingRoom,
                                null, Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(exit.name.ifBlank { kt("Entrance", "Vchod") }, maxLines = 1)
                        }
                    }
                }
            }
            if (!peek && stationPhotos.isNotEmpty() && tab != 1) {
                item("station-photos") {
                    WikimediaPhotoStrip(
                        photos = stationPhotos,
                        title = kt("Station & entrances · Wikimedia", "Zastávka a vchody · Wikimedia"),
                    )
                }
            }
            if (!peek && tab == 0) item {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Segmented(listOf(false, true), arrivals, { if (it) kt("Arrivals", "Příjezdy") else kt("Departures", "Odjezdy") }) { arrivals = it }
                    val platforms = remember(rows) { rows.mapNotNull { it.platform?.takeIf(String::isNotBlank) }.distinct().sorted() }
                    if (platforms.size > 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(platformFilter == null, { platformFilter = null }, { Text(kt("All platforms", "Všechna nástupiště")) })
                            platforms.forEach { pf ->
                                FilterChip(
                                    selected = platformFilter == pf,
                                    onClick = { platformFilter = if (platformFilter == pf) null else pf },
                                    label = { Text(kt("Platform $pf", "Nástupiště $pf")) },
                                )
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            val date = selectedDay ?: LocalDate.now(zone)
                            android.app.DatePickerDialog(context, { _, y, m, d -> day = LocalDate.of(y, m + 1, d).toString() },
                                date.year, date.monthValue - 1, date.dayOfMonth).show()
                        }) { Text(selectedDay?.toString() ?: kt("Now", "Nyní")) }
                        if (selectedDay != null) {
                            OutlinedButton({
                                android.app.TimePickerDialog(context, { _, h, m -> minute = h * 60 + m },
                                    minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(context)).show()
                            }) { Text("%02d:%02d".format(minute / 60, minute % 60)) }
                            TextButton({ day = null; minute = 0 }) { Text(kt("Now", "Nyní")) }
                        }
                        FilterChip(grouped, { grouped = !grouped }, { Text(kt("Station area", "Celý uzel")) },
                            enabled = !place.id.startsWith("transit-station:"))
                        FilterChip(byHour, { byHour = !byHour }, { Text(kt("By hour", "Po hodinách")) })
                    }
                    val lineNames = rows.map { it.line }.filter { it.isNotBlank() }.distinct()
                    val directions = rows.filter { lineFilter == null || it.line == lineFilter }
                        .map { it.headsign }.filter { it.isNotBlank() }.distinct()
                    if (lineNames.isNotEmpty()) TransitBoardFilter(kt("Line", "Linka"), lineNames, lineFilter) {
                        lineFilter = it
                        direction = null
                    }
                    if (directions.isNotEmpty()) TransitBoardFilter(kt("Direction", "Směr"), directions, direction) { direction = it }
                }
            }
            when {
                peek || tab == 0 -> {
                    val visible = if (peek) rows.take(3) else shown.take(limit)
                    if (!answered || visible.isEmpty()) item {
                        Text(when {
                            !answered -> kt("Loading timetable…", "Načítám jízdní řád…")
                            board == null -> kt("The timetable is unavailable.", "Jízdní řád není dostupný.")
                            else -> kt("No times for this selection.", "Pro tento výběr nejsou žádné časy.")
                        }, color = secondaryText, modifier = Modifier.padding(vertical = 8.dp))
                        if (answered && board == null) TextButton({ retry++ }) { Text(kt("Retry", "Zkusit znovu")) }
                    }
                    if (!peek && byHour) {
                        visible.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).hour }.forEach { (hour, departures) ->
                            item { Text("%02d:00".format(hour), color = interfaceAccentText, fontWeight = FontWeight.Bold) }
                            items(departures) { row ->
                                DepartureRow(row, if (model.isGuiding) null else ({ model.previewDeparture(it, place) }), absoluteTime = true)
                            }
                        }
                    } else items(visible) { row ->
                        DepartureRow(row, if (model.isGuiding) null else ({ model.previewDeparture(it, place) }),
                            absoluteTime = selectedDay != null)
                    }
                    if (!peek && (shown.size > limit || cursor != null)) item {
                        TextButton({ if (shown.size > limit) limit += 12 else pageMore() }, enabled = !paging) {
                            Text(when {
                                paging -> kt("Loading…", "Načítám…")
                                pagingFailed -> kt("Retry", "Opakovat")
                                else -> kt("Show more", "Zobrazit další")
                            })
                        }
                    }
                }
                tab == 1 -> items(lines) { departure ->
                    val line = departure.routeId
                    Surface(onClick = { if (line != null) model.obehyScreen = ObehyScreen.Line(line, departure.line) },
                        enabled = line != null, shape = RoundedCornerShape(14.dp), color = interfaceSurface) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LineChip(departure.asLineLeg())
                            Text(departure.headsign, color = primaryText, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                else -> item {
                    Text(if (board?.isSharedBoard == true) kt("Station area", "Celý uzel")
                        else kt("Selected platform only", "Vybrané stanoviště"), color = primaryText)
                    facilities?.get("wheelchair_boarding")?.let { accessible ->
                        Text(if (accessible == true) kt("Step-free boarding", "Bezbariérový nástup")
                            else kt("Step-free boarding unavailable", "Bezbariérový nástup není dostupný"), color = secondaryText)
                    }
                    facilities?.get("facilities").asMaps().orEmpty().mapNotNull { item ->
                        val label = item["label"].asMap().orEmpty()
                        label[if (czechUi) "cs" else "en"] as? String
                    }.forEach { Text(it, color = secondaryText) }
                    alternatePlatforms.forEach { platform ->
                        TextButton({ model.showTransitStop(platform.asPlace()); model.transitStopDetent = SheetDetent.FULL }) {
                            Text(kt("Other platform", "Jiné stanoviště") + " · " + platform.name)
                        }
                    }
                    board?.departures?.flatMap { it.alertIds }?.distinct()?.forEach { id ->
                        TextButton({ model.obehyScreen = ObehyScreen.Alert(id) }) { Text(kt("Service alert", "Výluka")) }
                    }
                    board?.departures?.mapNotNull { it.platform }?.distinct()?.takeIf { it.isNotEmpty() }?.let {
                        Text(kt("Platforms", "Nástupiště") + " · " + it.joinToString(), color = secondaryText)
                    }
                    if (stationExits.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            kt("Entrances, underpasses & lifts", "Vchody, podchody a výtahy"),
                            color = primaryText,
                            fontWeight = FontWeight.Bold,
                            fontSize = KType.subheadline,
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            stationExits.forEach { exit ->
                                Surface(
                                    onClick = { model.showStationEntrance(exit.location) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = interfaceSurface,
                                    border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        val ic = when (exit.kind) {
                                            StationExits.Kind.ELEVATOR -> Icons.Filled.Elevator
                                            StationExits.Kind.UNDERPASS -> Icons.Filled.Subway
                                            else -> Icons.Filled.MeetingRoom
                                        }
                                        M3IconBadge(ic, if (exit.wheelchair) 0x16A34A else 0x2563EB, size = 34.dp, iconSize = 18.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(exit.name, color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            val subtitle = buildList {
                                                add("${exit.distanceMeters} m")
                                                if (exit.elevator) add(kt("Elevator", "Výtah"))
                                                if (exit.wheelchair) add(kt("Step-free", "Bezbariérový"))
                                            }.joinToString(" · ")
                                            Text(subtitle, color = secondaryText, fontSize = 12.sp)
                                        }
                                        Icon(Icons.Filled.MyLocation, kt("Show on map", "Ukázat na mapě"), tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            board?.let { current ->
                item {
                    if (stale) Text(kt("Last updated", "Poslední aktualizace") + " · " + Fmt.time(Date(current.generatedAt)),
                        color = secondaryText, fontSize = KType.caption)
                    TransitSourceFooter(current.provider, current.fallbackReason != null, current.departures.map { it.provider })
                }
            }
        }
        if (!model.isGuiding) Row(
            Modifier.fillMaxWidth().then(if (aboveDock) Modifier else Modifier.navigationBarsPadding())
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button({
                model.openDirections(place)
                model.setOrigin(place)
                model.showTransit()
                model.pickingDestination = true
            }, Modifier.weight(1f)) { Text(kt("Route from here", "Trasa odsud"), maxLines = 1) }
            OutlinedButton({
                if (peek) model.transitStopDetent = SheetDetent.FULL else model.openDirections(place)
            }, Modifier.weight(1f), border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f))) {
                Text(if (peek) kt("Timetable", "Jízdní řád") else kt("Route here", "Trasa sem"), maxLines = 1)
            }
        }
    }
}

@Composable
private fun TransitBoardFilter(label: String, options: List<String>, current: String?, select: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(current != null, { open = true }, { Text(current ?: label, maxLines = 1) })
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(kt("All", "Vše")) }, onClick = { select(null); open = false })
            options.forEach { choice ->
                DropdownMenuItem(text = { Text(choice) }, onClick = { select(choice); open = false })
            }
        }
    }
}

private fun Transitous.Departure.asLineLeg() = TransitLeg(false, mode, line, color, textColor)

internal fun transitModeName(vehicle: TransitLeg.Vehicle): String = when (vehicle) {
    TransitLeg.Vehicle.BUS -> kt("Bus", "Autobus")
    TransitLeg.Vehicle.TROLLEYBUS -> kt("Trolleybus", "Trolejbus")
    TransitLeg.Vehicle.TRAIN -> kt("Train", "Vlak")
    TransitLeg.Vehicle.TRAM -> kt("Tram", "Tramvaj")
    TransitLeg.Vehicle.METRO -> kt("Metro", "Metro")
    TransitLeg.Vehicle.FERRY -> kt("Ferry", "Přívoz")
    TransitLeg.Vehicle.WALK -> kt("Walk", "Chůze")
    TransitLeg.Vehicle.OTHER -> kt("Other", "Ostatní")
}

/**
 * Reusable Publit-style Wikimedia Commons photo carousel with fullscreen preview & mandatory license attribution.
 * Used on both Transit stops (entrances, platforms, underpasses) and Outdoor landmarks (peaks, shelters, towers).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WikimediaPhotoStrip(
    photos: List<WikimediaCommons.Photo>,
    title: String,
    modifier: Modifier = Modifier,
) {
    if (photos.isEmpty()) return
    val context = LocalContext.current
    var expanded by remember { mutableStateOf<WikimediaCommons.Photo?>(null) }

    Column(modifier.fillMaxWidth().padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = secondaryText,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            photos.forEach { photo ->
                Box(
                    Modifier
                        .size(width = 168.dp, height = 112.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { expanded = photo },
                ) {
                    AsyncImage(
                        model = photo.thumbUrl,
                        contentDescription = photo.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.56f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            photo.title,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    expanded?.let { photo ->
        ModalBottomSheet(
            onDismissRequest = { expanded = null },
            containerColor = interfaceSheet,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsyncImage(
                    model = photo.fullUrl,
                    contentDescription = photo.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 200.dp, max = 320.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                Text(photo.title, fontSize = KType.callout, fontWeight = FontWeight.Bold, color = primaryText)
                Text(
                    "${photo.author} · ${photo.license}",
                    fontSize = KType.caption,
                    color = secondaryText,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { expanded = null },
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    ) { Text(kt("Close", "Zavřít")) }
                    Button(
                        onClick = { context.open(photo.pageUrl) },
                        shape = CircleShape,
                        modifier = Modifier.weight(1.3f),
                    ) { Text(kt("Wikimedia Commons", "Wikimedia Commons")) }
                }
            }
        }
    }
}
