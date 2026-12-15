@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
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

/** The three sizes of the stop card: a strip above the map, half the screen, and the whole detail. */
internal enum class StopCardSize { MINI, MEDIUM, EXPANDED }

internal fun stopCardSize(detent: SheetDetent, coversAnotherCard: Boolean): StopCardSize = when {
    detent == SheetDetent.FULL -> StopCardSize.EXPANDED
    detent == SheetDetent.HALF || coversAnotherCard -> StopCardSize.MEDIUM
    else -> StopCardSize.MINI
}

@Composable
internal fun TransitStopSheet(
    model: AppModel,
    place: Place,
    height: Dp,
    aboveDock: Boolean,
    coverUnderlyingSheet: Boolean = false,
    boardCache: MutableMap<String, Transitous.Board>? = null,
    pageKey: String = place.id,
) {
    val context = LocalContext.current
    val open: (String) -> Unit = { context.open(it) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val preference = AppSettings.czechTransitSource
    val zone = remember(place.location) {
        if (CzechGeography.isInCzechia(place.location)) ZoneId.of("Europe/Prague") else ZoneId.systemDefault()
    }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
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
    var limit by rememberSaveable(place.id) { mutableIntStateOf(14) }
    var retry by remember { mutableIntStateOf(0) }
    var showFilters by rememberSaveable(place.id) { mutableStateOf(false) }
    var picker by remember { mutableStateOf<String?>(null) }
    var answered by remember(place.id, day, minute, arrivals, preference, grouped, retry) { mutableStateOf(false) }
    var stale by remember(place.id, day, minute, arrivals, preference, grouped, retry) { mutableStateOf(false) }
    val boardKey = "$pageKey|$day|$minute|$arrivals|$preference|$grouped"
    var board by remember(boardKey, retry) { mutableStateOf(boardCache?.get(boardKey)) }
    var stationPhotos by remember(place.id) { mutableStateOf<List<WikimediaCommons.Photo>>(emptyList()) }
    var stationExits by remember(place.id) { mutableStateOf<List<StationExits.ExitPoint>>(emptyList()) }

    LaunchedEffect(place.id, AppSettings.stationPhotos) {
        if (AppSettings.stationPhotos) {
            stationPhotos = optionalData("Wikimedia stop photos") {
                WikimediaCommons.nearby(place.location, place.name, WikimediaCommons.Profile.TRANSIT_STOP, maxPhotos = 12)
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
    // The INFO tab loads its extras on its own, so opening a stop never waits for them.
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
                    boardCache?.keys?.removeAll { it.startsWith("$pageKey|") }
                    boardCache?.put(boardKey, fresh)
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
    val extras = extraBoards.values.toList()
    val rows = remember(board, more, extras, day, zone) { extras.fold(board?.departures.orEmpty() + more, SmartTransit::departures)
        .distinctBy { listOf(it.tripId ?: it.obehyTripId ?: it.line, it.stopId, it.sequence, it.time) }
        .filter { day == null || Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate().toString() == day }
        .sortedBy { it.time } }
    val shown = remember(rows, mode, platformFilter, lineFilter, direction) { rows.filter { (mode == null || it.vehicle.name == mode) &&
        (platformFilter == null || it.platform == platformFilter) &&
        (lineFilter == null || it.line == lineFilter) && (direction == null || it.headsign == direction) } }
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
                limit += 14
            }
        }
    }
    fun resetFilters() {
        mode = null; lineFilter = null; platformFilter = null; direction = null
        day = null; minute = 0; arrivals = false; byHour = false
    }
    val activeFilters = listOfNotNull(
        day, minute.takeIf { it != 0 && day != null }, arrivals.takeIf { it }, byHour.takeIf { it },
        mode, platformFilter, lineFilter, direction,
    ).size
    val lines = remember(shown) { StopLineGrouping.group(shown) }
    val lineLegs = remember(lines) { lines.map { it.first.asLineLeg() } }
    val stopVehicles = remember(rows) { rows.map { it.vehicle }.distinct().sortedBy { StopLineGrouping.rank(it) } }
    val selectedDay = day?.let(LocalDate::parse)
    val favorite = AppSettings.favoriteStops.any { it.id == place.id && it.source == place.source }
    fun toggleFavorite() {
        val favorites = AppSettings.favoriteStops
        AppSettings.favoriteStops = if (favorite) favorites.filterNot { it.id == place.id && it.source == place.source }
        else favorites + place.copy(distanceMeters = null)
    }

    // All countdowns read one shared minute clock, so the rows change together and nothing ticks per row.
    val minuteTick by produceState(System.currentTimeMillis() / 20_000L) {
        while (true) {
            delay(20_000L)
            value = System.currentTimeMillis() / 20_000L
        }
    }
    val nowMs = remember(minuteTick) { System.currentTimeMillis() }
    fun clock(time: Long) = Fmt.time(Date(time))

    val boardScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    if (model.stationEntrance != null) {
        Surface(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
            color = interfaceSheet, shape = RoundedCornerShape(28.dp), shadowElevation = 4.dp) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                M3TopCircleButton(Icons.Filled.ArrowBack, kt("Back to stop", "Zpět na zastávku")) { model.backFromTransitStop() }
                Column(Modifier.weight(1f)) {
                    Text(model.entranceLabel.ifBlank { kt("Station entrance", "Vchod do stanice") },
                        color = primaryText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(place.name, color = secondaryText, fontSize = 14.sp)
                }
                Icon(Icons.Filled.Place, null, tint = interfaceAccentText)
            }
        }
        return
    }
    val requested = model.transitStopDetent
    val size = stopCardSize(requested, coverUnderlyingSheet)
    val isMini = size == StopCardSize.MINI
    val isExpanded = size == StopCardSize.EXPANDED
    var dragFraction by remember(place.id) { mutableFloatStateOf(if (isMini) 0f else 1f) }
    val livePeekProgress = if (coverUnderlyingSheet) 0f else (1f - dragFraction).coerceIn(0f, 1f)
    val showDetail = coverUnderlyingSheet || dragFraction > 0.015f
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val cardColor = if (amoled) Color.Black else interfaceSurface
    val cardBorder = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
    val reduced = AppSettings.reducedMotion

    BottomSheet(
        if (size == StopCardSize.MEDIUM && requested == SheetDetent.PEEK) SheetDetent.HALF else requested,
        { model.transitStopDetent = it; model.nudgeCameraForSheetDetent(it) },
        height,
        peekHeight = 68.dp + navBottom,
        allowPeek = !coverUnderlyingSheet,
        halfFraction = 0.54f,
        fullFraction = 0.94f,
        opaque = true,
        edgeToEdge = coverUnderlyingSheet,
        onDismiss = model::closeTransitStop,
        dismissOnDragFromExpanded = false,
        stablePeekContent = true,
        onDragFraction = { dragFraction = it },
        detentAnimationMillis = if (reduced) 0 else 190,
        header = {
            Box(Modifier.fillMaxWidth()) {
                if (showDetail) {
                    StopDetailHeader(
                        Modifier.graphicsLayer { alpha = (1f - livePeekProgress * 1.45f).coerceIn(0f, 1f) },
                        place, lineLegs, stopVehicles, favorite, isExpanded, tab, coverUnderlyingSheet,
                        onTab = { tab = it }, onFavorite = ::toggleFavorite, onClose = model::closeTransitStop,
                        onExpand = { if (!isExpanded) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); model.transitStopDetent = SheetDetent.FULL } },
                    )
                }
                if (isMini || livePeekProgress > 0.01f) {
                    StopMiniHeader(
                        Modifier.align(Alignment.TopStart).graphicsLayer { alpha = ((livePeekProgress - 0.2f) / 0.8f).coerceIn(0f, 1f) }
                            .padding(bottom = navBottom),
                        place, stopVehicles, shown.firstOrNull(), answered,
                        onExpand = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); model.transitStopDetent = SheetDetent.HALF },
                        onClose = model::closeTransitStop,
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (!isExpanded) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    if (stationPhotos.isNotEmpty() && size == StopCardSize.MEDIUM) StopPhotoPreview(stationPhotos, Modifier.padding(top = 4.dp, bottom = 10.dp))
                    DepartureBoard(shown.take(6), nowMs, ::clock, cardColor, cardBorder, model.isGuiding, model, place)
                    board?.let { current ->
                        StopFooter(stale, current, Modifier.padding(top = 8.dp))
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    state = boardScroll,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (tab) {
                        0 -> departuresTab(shown, nowMs, ::clock, cardColor, cardBorder, byHour, zone, limit, cursor, paging, pagingFailed,
                            stationPhotos, stopVehicles, mode, activeFilters, model, place, { mode = if (mode == it) null else it }, { showFilters = true }, { limit += 14 }, ::pageMore)
                        1 -> linesTab(lines, nowMs, ::clock, cardColor, cardBorder, stationPhotos, activeFilters, { showFilters = true }, model)
                        else -> infoTab(place, stationPhotos, stationExits, facilities, alternatePlatforms, board, cardColor, model, open)
                    }
                    board?.let { current -> item("footer") { StopFooter(stale, current, Modifier.padding(top = 4.dp)) } }
                }
            }
            // The two things everyone does from a stop.
            if (!model.isGuiding) Row(
                Modifier.fillMaxWidth().then(if (aboveDock || coverUnderlyingSheet) Modifier else Modifier.navigationBarsPadding())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (coverUnderlyingSheet) navBottom + 10.dp else 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton({
                    model.openDirections(place)
                    model.setOrigin(place)
                    model.showTransit()
                    model.pickingDestination = true
                }, Modifier.weight(1f).heightIn(min = 48.dp), shape = CircleShape) {
                    Icon(Icons.Filled.NearMe, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(kt("Route from here", "Trasa odsud"), maxLines = 1, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton({ model.openDirections(place) }, Modifier.weight(1f).heightIn(min = 48.dp), shape = CircleShape,
                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f))) {
                    Icon(Icons.Filled.Place, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(kt("Route here", "Trasa sem"), maxLines = 1, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showFilters) {
        var lastOptions by remember(place.id) { mutableStateOf(rows) }
        LaunchedEffect(rows, board) { if (board != null) lastOptions = rows }
        val options = if (board == null) lastOptions else rows
        StopFiltersSheet(
            place, arrivals, day, minute, zone, grouped, byHour, mode, platformFilter, lineFilter, direction,
            options, remember(options) { options.distinctBy { it.line }.map { it.asLineLeg() } },
            onDismiss = { showFilters = false },
            onArrivals = { arrivals = it }, onGrouped = { grouped = it }, onByHour = { byHour = it },
            onMode = { mode = it; lineFilter = null; platformFilter = null; direction = null },
            onPlatform = { platformFilter = it }, onLine = { lineFilter = it; direction = null }, onDirection = { direction = it },
            onNow = { day = null; minute = 0 }, onPickDate = { picker = "date" }, onPickTime = { picker = "time" }, onReset = ::resetFilters,
        )
    }
    when (picker) {
        "date" -> KiteDateSheet(selectedDay ?: LocalDate.now(zone), onDismiss = { picker = null }) { picked ->
            day = picked.toString(); picker = null
        }
        "time" -> KiteTimeSheet(minute, onDismiss = { picker = null }) { h, m ->
            minute = h * 60 + m; picker = null
        }
    }
}

/* ───────────── Header ───────────── */

/** MINI: the name, what runs here and the next departure, in one strip above the map. */
@Composable
private fun StopMiniHeader(
    modifier: Modifier,
    place: Place,
    vehicles: List<TransitLeg.Vehicle>,
    next: Transitous.Departure?,
    answered: Boolean,
    onExpand: () -> Unit,
    onClose: () -> Unit,
) {
    val vehicle = vehicles.firstOrNull() ?: TransitMapStop.vehicle(place) ?: TransitLeg.Vehicle.OTHER
    Row(
        modifier.fillMaxWidth().clickable(onClick = onExpand).padding(start = 16.dp, end = 8.dp, top = 0.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        M3IconBadge(vehicleIcon(vehicle), TransitColors.symbolColorInt(null, vehicle, LocalDark.current).toLong() and 0xFFFFFF, size = 38.dp, iconSize = 19.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(place.name, color = primaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (next != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TransitLineBadge(next.asLineLeg(), compact = true)
                    val now = System.currentTimeMillis()
                    val countdown = departureCountdown(next.time, now)
                    val when_ = countdown.label(kt("Now", "Teď"), { kt("$it min", "$it min") }, Fmt.time(Date(next.time)))
                    Text(
                        listOf(when_, next.headsign).joinToString(" · "),
                        color = if (countdown.isClock || next.cancelled) secondaryText else interfaceAccentText,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    when {
                        !answered -> kt("Loading departures…", "Načítám odjezdy…")
                        vehicles.isEmpty() -> kt("Public transport stop", "Zastávka veřejné dopravy")
                        else -> vehicles.joinToString(" · ") { transitModeName(it) }
                    },
                    color = secondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.size(36.dp).clip(CircleShape).background(interfaceSurface).tap(onClose), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = primaryText, modifier = Modifier.size(18.dp))
        }
    }
}

/** MEDIUM and EXPANDED: the name with its actions, the line badges, and at full height the tabs. */
@Composable
private fun StopDetailHeader(
    modifier: Modifier,
    place: Place,
    lineLegs: List<TransitLeg>,
    vehicles: List<TransitLeg.Vehicle>,
    favorite: Boolean,
    expanded: Boolean,
    tab: Int,
    child: Boolean,
    onTab: (Int) -> Unit,
    onFavorite: () -> Unit,
    onClose: () -> Unit,
    onExpand: () -> Unit,
) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().then(if (expanded) Modifier else Modifier.clickable(onClick = onExpand))) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 0.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(place.name, color = primaryText, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val modes = vehicles.takeIf(List<TransitLeg.Vehicle>::isNotEmpty)?.joinToString(" · ") { transitModeName(it) }
                    ?: place.address?.takeIf(String::isNotBlank)
                if (modes != null) Text(modes, color = secondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            M3TopCircleButton(Icons.Filled.Share, kt("Share stop", "Sdílet zastávku")) {
                val lat = place.location.lat.plain()
                val lng = place.location.lng.plain()
                context.share(place.name + "\nhttps://www.openstreetmap.org/?mlat=$lat&mlon=$lng#map=18/$lat/$lng")
            }
            M3TopCircleButton(if (favorite) Icons.Filled.Star else Icons.Outlined.StarBorder, kt("Favorite", "Oblíbit"), active = favorite, onClick = onFavorite)
            if (child) TextButton(onClick = onClose) { Text(kt("Done", "Hotovo")) }
            else M3TopCircleButton(Icons.Filled.Close, kt("Close", "Zavřít"), onClick = onClose)
        }
        if (lineLegs.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                lineLegs.take(14).forEach { TransitLineBadge(it, compact = true) }
                if (lineLegs.size > 14) Text("+${lineLegs.size - 14}", color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterVertically))
            }
        }
        SectionReveal(expanded) { StopTabs(tab, onTab) }
        if (!expanded) {
            Icon(Icons.Filled.KeyboardArrowUp, null, tint = secondaryText.copy(alpha = 0.5f), modifier = Modifier.align(Alignment.CenterHorizontally).size(20.dp))
        }
    }
}

/**
 * DEPARTURES | LINES | INFO as three pills of one row: the same width each, a gap between them
 * that reads as a gap, the picked one filled. (One bar with a sliding blob read as three words
 * with nothing between them.)
 */
@Composable
private fun StopTabs(tab: Int, onTab: (Int) -> Unit) {
    val haptic = LocalHapticFeedback.current
    val labels = remember { listOf(kt("Departures", "Odjezdy"), kt("Lines", "Linky"), kt("Info", "Informace")) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val on = index == tab
            Box(
                Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(if (on) interfaceHighlight else interfaceChip)
                    .then(if (on) Modifier.border(1.dp, interfaceAccent.copy(alpha = 0.45f), CircleShape) else Modifier)
                    .tap {
                        if (!on) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTab(index)
                        }
                    }
                    .semantics { selected = on; contentDescription = label }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, color = if (on) interfaceOnHighlight else secondaryText, fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/* ───────────── Departures ───────────── */

/** One board inside a single card, separated by hairlines the way Publiť groups its rows. */
@Composable
private fun DepartureBoard(
    rows: List<Transitous.Departure>,
    nowMs: Long,
    clock: (Long) -> String,
    cardColor: Color,
    cardBorder: BorderStroke,
    guiding: Boolean,
    model: AppModel,
    place: Place,
    title: String? = null,
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cardColor).border(cardBorder, RoundedCornerShape(24.dp))) {
        if (title != null) Text(title, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), color = interfaceAccentText,
            fontSize = 13.sp, fontWeight = FontWeight.Bold)
        if (rows.isEmpty()) {
            Text(kt("No times for this selection.", "Pro tento výběr nejsou žádné časy."), color = secondaryText,
                modifier = Modifier.padding(16.dp))
        }
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp), color = secondaryText.copy(alpha = 0.10f))
            StopDepartureRow(row, nowMs, clock, guiding, onClick = if (guiding) null else ({ model.previewDeparture(row, place) }))
        }
    }
}

/** Badge and direction first, the countdown large on the right; platform, time and delay small underneath. */
@Composable
internal fun StopDepartureRow(
    row: Transitous.Departure,
    nowMs: Long,
    clock: (Long) -> String,
    guiding: Boolean,
    showStop: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val haptic = LocalHapticFeedback.current
    val dark = LocalDark.current
    val live = row.realtimeKind == TransitRealtimeKind.ESTIMATED || row.realtimeKind == TransitRealtimeKind.LIVE_GPS
    val late = !row.cancelled && !row.stale && (row.delayMinutes ?: 0) > 0
    val strike = if (row.cancelled) TextDecoration.LineThrough else null
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null && (row.tripId != null || row.obehyTripId != null)) Modifier.tap { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() } else Modifier)
            .padding(start = 14.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TransitLineBadge(row.asLineLeg())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.headsign, color = if (row.cancelled) secondaryText else primaryText, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, textDecoration = strike)
            if (showStop) row.stopName?.let { Text(it, fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val detail = departureDetails(row, nowMs, clock)
            if (detail.isNotBlank()) Text(detail, color = secondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (row.cancelled) Text(kt("Cancelled", "Zrušeno"), color = Vela.closed, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            else if (!row.stale && row.delayMinutes?.let { it != 0 } == true) {
                // Late in amber, early in green: said once, on its own line.
                val delay = row.delayMinutes ?: 0
                val ink = if (delay > 0) (if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)) else Vela.open
                Text(listOfNotNull(transitDelay(delay), row.alertIds.takeIf { it.isNotEmpty() }?.let { kt("%d alerts", "výluky: %d").format(it.size) }).joinToString(" · "),
                    color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Live or timetable as a small symbol in front of the figure, not a word on every row.
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(if (live) Icons.Filled.SettingsInputAntenna else Icons.Outlined.CalendarToday, null,
                Modifier.size(14.dp).padding(bottom = 0.dp), tint = if (live) Vela.open else secondaryText.copy(alpha = 0.7f))
            if (row.cancelled) {
                Text(Fmt.time(Date(row.time)), color = Vela.closed, fontSize = 18.sp, fontWeight = FontWeight.Bold, textDecoration = strike)
            } else {
                val countdown = departureCountdown(row.time, nowMs)
                val ink = if (late) (if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)) else primaryText
                if (countdown.isClock) {
                    Text(clock(row.time), color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                } else if (countdown.isNow) {
                    Text(kt("now", "teď"), color = ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                } else {
                    Text("${countdown.minutes}", color = ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    Text(kt("min", "min"), Modifier.padding(bottom = 3.dp), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

private fun LazyListScope.departuresTab(
    shown: List<Transitous.Departure>,
    nowMs: Long,
    clock: (Long) -> String,
    cardColor: Color,
    cardBorder: BorderStroke,
    byHour: Boolean,
    zone: ZoneId,
    limit: Int,
    cursor: String?,
    paging: Boolean,
    pagingFailed: Boolean,
    photos: List<WikimediaCommons.Photo>,
    vehicles: List<TransitLeg.Vehicle>,
    mode: String?,
    activeFilters: Int,
    model: AppModel,
    place: Place,
    onMode: (String?) -> Unit,
    onFilters: () -> Unit,
    onMore: () -> Unit,
    onPage: () -> Unit,
) {
    if (vehicles.size > 1 || activeFilters > 0) item("board-controls") {
        ModeFilterRow(vehicles, mode, activeFilters, onMode, onFilters)
    }
    if (photos.isNotEmpty()) item("board-photos") { StopPhotoPreview(photos, Modifier.padding(bottom = 2.dp)) }
    val visible = shown.take(limit)
    if (!byHour) {
        item("board") { DepartureBoard(visible, nowMs, clock, cardColor, cardBorder, model.isGuiding, model, place) }
    } else {
        visible.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).hour }.forEach { (hour, departures) ->
            item("hour-$hour") { Text("%02d:00".format(hour), Modifier.padding(start = 8.dp, top = 4.dp), color = interfaceAccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            item("board-$hour") { DepartureBoard(departures, nowMs, clock, cardColor, cardBorder, model.isGuiding, model, place) }
        }
    }
    if (shown.size > limit || cursor != null) item("board-more") {
        val more: () -> Unit = onMore.takeIf { shown.size > limit } ?: onPage
        TextButton(more, enabled = !paging) {
            Text(when {
                paging -> kt("Loading…", "Načítám…")
                pagingFailed -> kt("Retry", "Opakovat")
                else -> kt("Show more", "Zobrazit další")
            })
        }
    }
}

/** The modes that run here as chips, and one button holding every other filter. */
@Composable
private fun ModeFilterRow(vehicles: List<TransitLeg.Vehicle>, mode: String?, activeFilters: Int, onMode: (String?) -> Unit, onFilters: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(mode == null, { onMode(null) }, { Text(kt("All", "Vše")) })
            vehicles.forEach { v -> FilterChip(mode == v.name, { onMode(if (mode == v.name) null else v.name) }, { Text(transitModeName(v)) }) }
        }
        BadgedBox(activeFilters > 0, activeFilters) {
            M3TopCircleButton(Icons.Filled.Tune, kt("Filters", "Filtry"), active = activeFilters > 0, onClick = onFilters)
        }
    }
}

@Composable
private fun BadgedBox(show: Boolean, count: Int, content: @Composable () -> Unit) {
    Box {
        content()
        androidx.compose.animation.AnimatedVisibility(show, Modifier.align(Alignment.TopEnd)) {
            Surface(shape = CircleShape, color = interfaceAccent, border = BorderStroke(1.5.dp, interfaceSheet)) {
                Text("$count", Modifier.padding(horizontal = 5.dp).defaultMinSize(minWidth = 16.dp, minHeight = 16.dp),
                    color = interfaceOnAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/* ───────────── Lines ───────────── */

private fun LazyListScope.linesTab(
    lines: List<StopLineGrouping.Line>,
    nowMs: Long,
    clock: (Long) -> String,
    cardColor: Color,
    cardBorder: BorderStroke,
    photos: List<WikimediaCommons.Photo>,
    activeFilters: Int,
    onFilters: () -> Unit,
    model: AppModel,
) {
    if (photos.isNotEmpty()) item("lines-photos") { StopPhotoPreview(photos, Modifier.padding(bottom = 2.dp)) }
    if (activeFilters > 0) item("lines-filter") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            M3TopCircleButton(Icons.Filled.Tune, kt("Filters", "Filtry"), active = true, onClick = onFilters)
        }
    }
    if (lines.isEmpty()) item("lines-empty") {
        Text(kt("No lines for this selection.", "Pro tento výběr nejsou žádné linky."), color = secondaryText, modifier = Modifier.padding(16.dp))
    }
    lines.groupBy { it.vehicle }.toSortedMap(compareBy { StopLineGrouping.rank(it) }).forEach { (vehicle, ofMode) ->
        item("mode-${vehicle.name}") {
            Row(Modifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(vehicleIcon(vehicle), null, Modifier.size(16.dp), tint = interfaceAccentText)
                Text(transitModeTitle(vehicle), color = interfaceAccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("${ofMode.size}", color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        item("mode-card-${vehicle.name}") {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cardColor).border(cardBorder, RoundedCornerShape(24.dp))) {
                ofMode.forEachIndexed { index, line ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = secondaryText.copy(alpha = 0.10f))
                    StopLineRow(line, nowMs, clock, model)
                }
            }
        }
    }
}

/** A line once: its badge, and below it each direction with the next departures. */
@Composable
private fun StopLineRow(line: StopLineGrouping.Line, nowMs: Long, clock: (Long) -> String, model: AppModel) {
    val first = line.first
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().tap {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        model.openTransitLine(first)
    }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TransitLineBadge(first.asLineLeg())
            line.directions.firstOrNull()?.next?.let { Text(clock(it.time), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
        }
        line.directions.take(3).forEach { dir ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(13.dp).padding(top = 0.dp), tint = secondaryText)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(dir.headsign?.ifBlank { kt("Direction unavailable", "Směr není znám") } ?: kt("Direction unavailable", "Směr není znám"), color = primaryText, fontSize = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    dir.next?.let { next ->
                        val bits = listOfNotNull(next.platform?.takeIf(String::isNotBlank)?.let { kt("Platform $it", "nást. $it") })
                        if (bits.isNotEmpty()) Text(bits.joinToString(" · "), color = secondaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(StopLineGrouping.times(dir.departures, nowMs, clock, kt("now", "teď"), { kt("$it min", "$it min") }),
                    color = secondaryText, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
            }
        }
    }
}

/* ───────────── Info ───────────── */

private fun LazyListScope.infoTab(
    place: Place,
    photos: List<WikimediaCommons.Photo>,
    exits: List<StationExits.ExitPoint>,
    facilities: ObehyRecord?,
    alternatePlatforms: List<Transitous.Stop>,
    board: Transitous.Board?,
    cardColor: Color,
    model: AppModel,
    open: (String) -> Unit,
) {
    if (photos.isNotEmpty()) item("info-photos") { StopPhotoGallery(photos) }
    if (exits.isNotEmpty()) {
        item("info-exits") {
            KiteDisclosure(kt("Entrances, underpasses & lifts", "Vchody, podchody a výtahy"), Icons.Filled.MeetingRoom, initiallyOpen = true) {
                exits.forEachIndexed { index, exit ->
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = secondaryText.copy(alpha = 0.10f))
                    StopExitRow(exit, model)
                }
            }
        }
    }
    val wheelchair = facilities?.get("wheelchair_boarding")
    val features = facilities?.get("facilities").asMaps().orEmpty().mapNotNull { item ->
        (item["label"].asMap()?.get(if (czechUi) "cs" else "en") as? String)?.takeIf(String::isNotBlank)
    }
    val platforms = board?.departures?.mapNotNull { it.platform }?.distinct()?.takeIf { it.isNotEmpty() }
    val alerts = board?.departures?.flatMap { it.alertIds }?.distinct().orEmpty()
    if (wheelchair != null || features.isNotEmpty() || platforms != null || alternatePlatforms.isNotEmpty()) {
        item("info-access") {
            KiteDisclosure(kt("Accessibility & equipment", "Bezbariérovost a vybavení"), Icons.Filled.Accessible, initiallyOpen = true) {
                wheelchair?.let {
                    StopInfoLine(if (it == true) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        if (it == true) kt("Step-free boarding", "Bezbariérový nástup") else kt("Step-free boarding unavailable", "Bezbariérový nástup není dostupný"),
                        good = it == true)
                }
                features.forEach { StopInfoLine(Icons.Filled.Info, it) }
                platforms?.let { StopInfoLine(Icons.Filled.TripOrigin, kt("Platforms", "Nástupiště") + " · " + it.joinToString()) }
                alternatePlatforms.forEach { platform ->
                    Row(Modifier.fillMaxWidth().tap { model.showTransitStop(platform.asPlace()); model.transitStopDetent = SheetDetent.FULL }
                        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.SwapCalls, null, Modifier.size(18.dp), tint = interfaceAccentText)
                        Text(kt("Other platform", "Jiné stanoviště") + " · " + platform.name, Modifier.weight(1f), color = interfaceAccentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
    item("info-about") {
        KiteDisclosure(kt("About this stop", "O této zastávce"), Icons.Filled.Info, initiallyOpen = true) {
            StopInfoLine(Icons.Filled.ShareLocation, "%.5f, %.5f".format(java.util.Locale.US, place.location.lat, place.location.lng))
            StopInfoLine(Icons.Filled.OpenInNew, place.shareUrl, onClick = { open(place.shareUrl) })
            val modes = (board?.departures.orEmpty().map { it.vehicle }.distinct().sortedBy { StopLineGrouping.rank(it) })
            if (modes.isNotEmpty()) StopInfoLine(vehicleIcon(modes.first()), modes.joinToString(" · ") { transitModeName(it) })
            alerts.forEach { id ->
                Row(Modifier.fillMaxWidth().tap { model.obehyScreen = ObehyScreen.Alert(id) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.WarningAmber, null, Modifier.size(18.dp), tint = Vela.warnText(LocalDark.current))
                    Text(kt("Service alert", "Výluka"), Modifier.weight(1f), color = primaryText, fontSize = 14.sp)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    item("info-source") {
        KiteDisclosure(kt("Data source", "Původ dat"), Icons.Filled.Source, initiallyOpen = false) {
            board?.let { TransitSourceFooter(it.provider, it.fallbackReason != null, it.departures.map { provider -> provider.provider }) }
            if (photos.isNotEmpty()) Text(kt("Photos from Wikimedia Commons", "Fotografie z Wikimedia Commons"), color = secondaryText, fontSize = 13.sp)
        }
    }
}

@Composable
private fun StopSectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = interfaceAccentText)
        Text(title, color = interfaceAccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StopInfoLine(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, good: Boolean? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(onClick) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(18.dp), tint = when (good) { true -> Vela.open; false -> Vela.closed; null -> interfaceAccentText })
        Text(text, Modifier.weight(1f), color = primaryText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun StopExitRow(exit: StationExits.ExitPoint, model: AppModel) {
    val dark = LocalDark.current
    val ic = when (exit.kind) {
        StationExits.Kind.ELEVATOR -> Icons.Filled.Elevator
        StationExits.Kind.UNDERPASS -> Icons.Filled.Subway
        else -> Icons.Filled.MeetingRoom
    }
    Row(Modifier.fillMaxWidth().tap { model.showStationEntrance(exit.location, exit.name) }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        M3IconBadge(ic, if (exit.wheelchair) 0x16A34A else 0x2563EB, size = 34.dp, iconSize = 18.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(exit.name, color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subtitle = buildList {
                add("${exit.distanceMeters} m")
                if (exit.elevator) add(kt("Elevator", "Výtah"))
                if (exit.wheelchair) add(kt("Step-free", "Bezbariérový"))
            }.joinToString(" · ")
            Text(subtitle, color = secondaryText, fontSize = 13.sp)
        }
        Icon(Icons.Filled.MyLocation, kt("Show on map", "Ukázat na mapě"), tint = interfaceAccentText, modifier = Modifier.size(18.dp))
    }
}

/* ───────────── Photos ───────────── */

/** The first photos of the stop as a calm strip in the open card; tapping one opens the gallery. */
@Composable
private fun StopPhotoPreview(photos: List<WikimediaCommons.Photo>, modifier: Modifier = Modifier) {
    var gallery by remember { mutableStateOf(false) }
    val width = 196.dp
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        photos.take(6).forEach { photo ->
            Box(Modifier.size(width, 112.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .tap { gallery = true }) {
                AsyncImage(photo.thumbUrl, photo.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.46f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Text(photo.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    if (gallery) StopPhotoGallerySheet(photos, 0) { gallery = false }
}

/** Four photos with their author and licence, the rest behind "Show more"; the licence text opens the file page on Commons. */
@Composable
internal fun StopPhotoGallery(photos: List<WikimediaCommons.Photo>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var gallery by remember { mutableStateOf(false) }
    var start by remember { mutableIntStateOf(0) }
    var all by rememberSaveable { mutableStateOf(false) }
    val shown = if (all || photos.size <= PHOTO_PREVIEW) photos else photos.take(PHOTO_PREVIEW)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(kt("Photos", "Fotografie"), Modifier.weight(1f).padding(start = 8.dp), color = interfaceAccentText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("${photos.size}", color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        shown.chunked(2).forEachIndexed { rowIndex, pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { i, photo ->
                    val index = rowIndex * 2 + i
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).tap { start = index; gallery = true }) {
                        AsyncImage(photo.thumbUrl, photo.title, Modifier.fillMaxWidth().height(132.dp), contentScale = ContentScale.Crop)
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(photo.title, color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${photo.author} · ${photo.license}", color = secondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (photos.size > PHOTO_PREVIEW) {
            TextButton(
                { all = !all }, Modifier.fillMaxWidth(), shape = CircleShape,
                border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f)),
            ) {
                Text(
                    if (all) kt("Show less", "Zobrazit méně") else kt("Show more", "Zobrazit více") + " · ${photos.size - PHOTO_PREVIEW}",
                    color = interfaceAccentText, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Text(kt("Free licences only · Wikimedia Commons", "Pouze volné licence · Wikimedia Commons"), color = secondaryText, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
    }
    if (gallery) StopPhotoGallerySheet(photos, start) { gallery = false }
}

/** How many photos the INFO page shows before "Show more". */
private const val PHOTO_PREVIEW = 4

@Composable
private fun StopPhotoGallerySheet(photos: List<WikimediaCommons.Photo>, start: Int, close: () -> Unit) {
    if (photos.isEmpty()) return
    val context = LocalContext.current
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = start.coerceIn(0, photos.lastIndex.coerceAtLeast(0))) { photos.size }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = interfaceSheet, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().height(320.dp)) {
                androidx.compose.foundation.pager.HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), pageSpacing = 10.dp) { page ->
                    AsyncImage(photos[page].fullUrl, photos[page].title, Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentScale = ContentScale.Fit)
                }
            }
            val photo = photos[pager.currentPage.coerceIn(0, photos.lastIndex)]
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(photo.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = primaryText)
                Text("${photo.author} · ${photo.license}", fontSize = 13.sp, color = secondaryText)
                Text("${pager.currentPage + 1} / ${photos.size}", fontSize = 12.sp, color = secondaryText)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = close, shape = CircleShape, modifier = Modifier.weight(1f)) { Text(kt("Close", "Zavřít")) }
                Button(onClick = { context.open(photo.pageUrl) }, shape = CircleShape, modifier = Modifier.weight(1.3f)) { Text("Wikimedia Commons") }
            }
        }
    }
}

/* ───────────── Filters ───────────── */

/** Everything that narrows the board, in one place: one button opens it, nothing else clutters the card. */
@Composable
private fun StopFiltersSheet(
    place: Place,
    arrivals: Boolean,
    day: String?,
    minute: Int,
    zone: ZoneId,
    grouped: Boolean,
    byHour: Boolean,
    mode: String?,
    platformFilter: String?,
    lineFilter: String?,
    direction: String?,
    rows: List<Transitous.Departure>,
    lineLegs: List<TransitLeg>,
    onDismiss: () -> Unit,
    onArrivals: (Boolean) -> Unit,
    onGrouped: (Boolean) -> Unit,
    onByHour: (Boolean) -> Unit,
    onMode: (String?) -> Unit,
    onPlatform: (String?) -> Unit,
    onLine: (String?) -> Unit,
    onDirection: (String?) -> Unit,
    onNow: () -> Unit,
    onPickDate: () -> Unit,
    onPickTime: () -> Unit,
    onReset: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = interfaceSheet, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(kt("Filters", "Filtry"), Modifier.weight(1f).padding(start = 2.dp), color = primaryText, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                M3TopCircleButton(Icons.Filled.RestartAlt, kt("Reset filters", "Obnovit filtry"), onClick = onReset)
            }
            Segmented(listOf(false, true), arrivals, { if (it) kt("Arrivals", "Příjezdy") else kt("Departures", "Odjezdy") }) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onArrivals(it)
            }
            // When: now, or a day and a time of the day.
            Text(kt("Time", "Čas"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(day == null, onNow, { Text(kt("Now", "Nyní")) })
                FilterChip(day != null, onPickDate, { Text(day?.let { runCatching { LocalDate.parse(it) }.getOrNull()?.toString() } ?: kt("Day", "Den")) })
                if (day != null) FilterChip(minute != 0, onPickTime, { Text("%02d:%02d".format(minute / 60, minute % 60)) })
            }
            val platforms = rows.mapNotNull { it.platform?.takeIf(String::isNotBlank) }.distinct().sorted()
            if (platforms.size > 1) {
                Text(kt("Platform", "Nástupiště"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(platformFilter == null, { onPlatform(null) }, { Text(kt("All platforms", "Všechny")) })
                    platforms.forEach { pf -> FilterChip(platformFilter == pf, { onPlatform(if (platformFilter == pf) null else pf) }, { Text(pf) }) }
                }
            }
            val lineNames = lineLegs.map { it.line }.filter(String::isNotBlank).distinct()
            val directions = rows.filter { lineFilter == null || it.line == lineFilter }.map { it.headsign }
                .filter(String::isNotBlank).distinct()
            if (lineNames.isNotEmpty()) {
                Text(kt("Line", "Linka"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(lineFilter == null, { onLine(null) }, { Text(kt("All lines", "Všechny linky")) })
                    lineLegs.distinctBy { it.line }.forEach { leg ->
                        FilterChip(lineFilter == leg.line, { onLine(if (lineFilter == leg.line) null else leg.line) },
                            { Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                TransitLineBadge(leg, compact = true)
                            } })
                    }
                }
            }
            if (directions.size > 1) {
                Text(kt("Direction", "Směr"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(direction == null, { onDirection(null) }, { Text(kt("All directions", "Všechny směry")) })
                    directions.forEach { d -> FilterChip(direction == d, { onDirection(if (direction == d) null else d) }, { Text(d, maxLines = 1) }) }
                }
            }
            val modes = rows.map { it.vehicle }.distinct().sortedBy { StopLineGrouping.rank(it) }
            if (modes.size > 1) {
                Text(kt("Mode", "Druh dopravy"), color = secondaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(mode == null, { onMode(null) }, { Text(kt("All", "Vše")) })
                    modes.forEach { v -> FilterChip(mode == v.name, { onMode(if (mode == v.name) null else v.name) }, { Text(transitModeName(v)) }) }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterSwitchRow(kt("Station area", "Celý uzel"), kt("All platforms of the station", "Všechna stanoviště uzlu"), grouped,
                    enabled = !place.id.startsWith("transit-station:")) { onGrouped(it) }
                FilterSwitchRow(kt("By hour", "Po hodinách"), kt("Group the departures under each hour", "Seskupit odjezdy podle hodin"), byHour) { onByHour(it) }
            }
            Button(onDismiss, Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = CircleShape) { Text(kt("Show departures", "Zobrazit odjezdy"), fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun FilterSwitchRow(title: String, detail: String, on: Boolean, enabled: Boolean = true, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(interfaceSurface)
        .then(if (enabled) Modifier.tap { set(!on) } else Modifier)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) primaryText else secondaryText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = secondaryText, fontSize = 12.sp)
        }
        Switch(on, onCheckedChange = { set(it) }, enabled = enabled)
    }
}

/* ───────────── Shared M3 date and time pickers ───────────── */

/** Material 3 date picker in a bottom sheet, in the app's own colours. */
@Composable
internal fun KiteDateSheet(initial: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    val millis = remember(initial) { initial.atStartOfDay(java.time.ZoneId.of("UTC")).toInstant().toEpochMilli() }
    val state = rememberDatePickerState(initialSelectedDateMillis = millis)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = interfaceSheet, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            DatePicker(state, modifier = Modifier.padding(horizontal = 8.dp), showModeToggle = true,
                title = { Text(kt("Select day", "Vyber den"), Modifier.padding(start = 20.dp, top = 12.dp), color = primaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold) })
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onDismiss, Modifier.weight(1f), shape = CircleShape) { Text(kt("Cancel", "Zrušit")) }
                Button({
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate()) } ?: onPick(initial)
                }, Modifier.weight(1f), shape = CircleShape) { Text(kt("OK", "OK"), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Material 3 time picker in a bottom sheet, in the app's own colours. */
@Composable
internal fun KiteTimeSheet(initialMinuteOfDay: Int, onDismiss: () -> Unit, onPick: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(initialHour = (initialMinuteOfDay / 60).coerceIn(0, 23), initialMinute = (initialMinuteOfDay % 60).coerceIn(0, 59),
        is24Hour = android.text.format.DateFormat.is24HourFormat(context))
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = interfaceSheet, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            TimePicker(state, modifier = Modifier.padding(horizontal = 8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onDismiss, Modifier.weight(1f), shape = CircleShape) { Text(kt("Cancel", "Zrušit")) }
                Button({ onPick(state.hour, state.minute) }, Modifier.weight(1f), shape = CircleShape) { Text(kt("OK", "OK"), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/* ───────────── Small shared pieces ───────────── */

@Composable
private fun StopFooter(stale: Boolean, board: Transitous.Board, modifier: Modifier = Modifier) {
    Column(modifier) {
        if (stale) Text(kt("Last updated", "Poslední aktualizace") + " · " + Fmt.time(Date(board.generatedAt)),
            color = secondaryText, fontSize = 13.sp)
        TransitSourceFooter(board.provider, board.fallbackReason != null, board.departures.map { it.provider })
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

/** A transit line's badge in its own colours: the vehicle's icon and the line number, as Publiť draws it. */
@Composable
internal fun TransitLineBadge(leg: TransitLeg, modifier: Modifier = Modifier, compact: Boolean = false) {
    val dark = LocalDark.current
    val bg = Color(0xFF000000 or leg.mapColor)
    val fg = transitInk(leg)
    val luminance = androidx.core.graphics.ColorUtils.calculateLuminance(bg.toArgb())
    val blends = dark && luminance < 0.045 || !dark && luminance > 0.80
    Row(
        modifier.clip(RoundedCornerShape(10.dp)).background(bg)
            .then(if (blends) Modifier.border(1.dp, primaryText.copy(alpha = 0.45f), RoundedCornerShape(10.dp)) else Modifier)
            .padding(horizontal = if (compact) 7.dp else 9.dp, vertical = if (compact) 4.dp else 5.dp)
            .defaultMinSize(minWidth = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(vehicleIcon(leg.vehicle), kt("Line", "Linka"), tint = fg, modifier = Modifier.size(if (compact) 13.dp else 15.dp))
        Text(leg.line.ifEmpty { transitModeName(leg.vehicle) }, color = fg, fontSize = if (compact) 14.sp else 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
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
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = interfaceSheet,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 22.dp),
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
