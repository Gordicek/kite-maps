@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.FuelPrices
import app.kite.core.Geo
import app.kite.core.GoogleClient
import app.kite.core.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun resolveStopListScrollIndex(ids: List<String>, targetId: String?): Int =
    if (targetId == null) -1 else ids.indexOfFirst { it == targetId }

@Composable
internal fun StopResultsPanel(
    search: StopSearch, list: LazyListState, setOnlyOpen: (Boolean) -> Unit,
    setOnHighway: (Boolean) -> Unit = {}, setSameSide: (Boolean) -> Unit = {},
    detent: SheetDetent, setDetent: (SheetDetent) -> Unit, height: Dp,
    allowPeek: Boolean = false,
    overrideHeightPx: Float? = null,
    scrollToPlaceRequest: Pair<Int, String>? = null,
    floatingAbove: (@Composable () -> Unit)? = null,
    onExpandList: (() -> Unit)? = null,
    close: (() -> Unit)? = null, overview: () -> Unit, showOnMap: (StopCandidate) -> Unit,
) {
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }
    var fuelSort by rememberSaveable(search.id) { mutableStateOf("best") }
    val onlyOpen = search.onlyOpen
    val isFuelSearch = remember(search.query, search.results) {
        FuelPrices.isFuelRequest(search.query) || search.results.any { FuelPrices.isStation(it.place) }
    }
    val numbered = remember(search.results, onlyOpen, search.onHighwayOnly, search.sameSideOnly, fuelSort, search.fuelQuotes, search.detours) {
        val visibleIds = search.visibleResults.mapTo(HashSet()) { it.place.id }
        val base = search.results.withIndex().filter { it.value.place.id in visibleIds }
        when (if (isFuelSearch) fuelSort else "best") {
            "cheapest" -> base.sortedWith(
                compareBy<IndexedValue<StopCandidate>> {
                    FuelPrices.cheapestPrice(search.fuelQuotes[it.value.place.id], it.value.place.fuelPrice) ?: Double.MAX_VALUE
                }.thenBy { search.detours[it.value.place.id] ?: Double.MAX_VALUE }
            )
            "nearest" -> base.sortedWith(
                compareBy<IndexedValue<StopCandidate>> {
                    search.detours[it.value.place.id] ?: (it.value.offset / 12.0)
                }.thenBy { it.value.ahead ?: Double.MAX_VALUE }
            )
            else -> base
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val peekHeight = 76.dp + navBottom
    val isPeek = allowPeek && detent == SheetDetent.PEEK && overrideHeightPx == null
    var dragFraction by remember(search.id) { mutableFloatStateOf(if (isPeek) 0f else 1f) }
    val peekProgress by animateFloatAsState(
        targetValue = if (isPeek) 1f else 0f,
        animationSpec = tween(if (AppSettings.reducedMotion) 0 else MAP_CARD_MOTION_MS, easing = FastOutSlowInEasing),
        label = "stopResultsPeek",
    )
    val livePeekProgress = if (!allowPeek || overrideHeightPx != null) 0f else (peekProgress * (1f - dragFraction)).coerceIn(0f, 1f)
    val showList = !isPeek || dragFraction > 0.02f
    var handledScrollSeq by remember(search.id) { mutableIntStateOf(0) }
    LaunchedEffect(scrollToPlaceRequest, showList, numbered) {
        val req = scrollToPlaceRequest ?: return@LaunchedEffect
        if (!showList || req.first == handledScrollSeq) return@LaunchedEffect
        val idx = resolveStopListScrollIndex(numbered.map { it.value.place.id }, req.second)
        if (idx >= 0) {
            handledScrollSeq = req.first
            list.scrollToItem(idx)
        }
    }

    BottomSheet(
        detent = detent,
        onDetent = setDetent,
        containerHeight = height,
        peekHeight = peekHeight,
        topClearance = 0.dp,
        fullFraction = 1f,
        opaque = true,
        allowPeek = allowPeek,
        edgeToEdge = true,
        stablePeekContent = allowPeek,
        onDragFraction = if (allowPeek) ({ dragFraction = it }) else null,
        overrideHeightPx = overrideHeightPx,
        floatingAbove = floatingAbove,
        onDismiss = close,
        dismissOnDragFromExpanded = false,
        header = {
            val expressive = isM3Expressive()
            val dark = LocalDark.current
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            @Composable
            fun ExpandedHeader() {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (expressive) {
                            val (hdrBg, hdrTint) = m3IconColors(if (search.parking) 0x2563EB else if (isFuelSearch) 0xEA580C else 0x0F766E)
                            Box(Modifier.size(38.dp).background(hdrBg, CircleShape), contentAlignment = Alignment.Center) {
                                Icon(
                                    if (search.parking) Icons.Filled.LocalParking else if (isFuelSearch) Icons.Filled.LocalGasStation else Icons.Filled.Route,
                                    null,
                                    tint = hdrTint,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (search.parking) kt("Parking nearby", "Parkování poblíž") else kt("Stops along the route", "Zastávky po trase"),
                                fontSize = KType.headline, fontWeight = FontWeight.ExtraBold, color = primaryText,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val count = numbered.size
                            val limit = search.maxDetour?.let { " · ≤ +$it min" }.orEmpty()
                            Text(kt("$count results$limit", "Výsledků: $count$limit"), fontSize = KType.caption, color = secondaryText)
                        }
                        if (expressive) {
                            M3TopCircleButton(
                                icon = if (detent == SheetDetent.FULL) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                contentDescription = "Resize results",
                            ) { setDetent(if (detent == SheetDetent.FULL) SheetDetent.HALF else SheetDetent.FULL) }
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    overview()
                                },
                                shape = CircleShape,
                                color = interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f),
                                border = BorderStroke(0.85.dp, interfaceAccent.copy(alpha = 0.36f)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.Map, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                                    Text(localizeLabel("Map"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                                }
                            }
                        } else {
                            IconButton({ setDetent(if (detent == SheetDetent.FULL) SheetDetent.HALF else SheetDetent.FULL) }) {
                                Icon(if (detent == SheetDetent.FULL) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, "Resize results")
                            }
                            TextButton(overview) { Text(localizeLabel("Map")) }
                        }
                    }
                    FlowRow(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 5.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChipLabel("Open now", onlyOpen, menu = false) { setOnlyOpen(!onlyOpen) }
                        if (!search.parking) {
                            FilterChipLabel(kt("On highway", "Přímo na dálnici"), search.onHighwayOnly, menu = false) { setOnHighway(!search.onHighwayOnly) }
                            FilterChipLabel(kt("My side", "Moje strana"), search.sameSideOnly, menu = false) { setSameSide(!search.sameSideOnly) }
                        }
                        if (isFuelSearch) {
                            FilterChipLabel(kt("Best", "Nejlepší"), fuelSort == "best", menu = false) { fuelSort = "best" }
                            FilterChipLabel(kt("Cheapest", "Nejlevnější"), fuelSort == "cheapest", menu = false) { fuelSort = "cheapest" }
                            FilterChipLabel(kt("Smallest detour", "Nejmenší zajížďka"), fuelSort == "nearest", menu = false) { fuelSort = "nearest" }
                        }
                    }
                }
            }
            if (!allowPeek) {
                ExpandedHeader()
            } else {
                Box(Modifier.fillMaxWidth()) {
                    if (showList) {
                        Box(Modifier.graphicsLayer { alpha = (1f - livePeekProgress * 1.45f).coerceIn(0f, 1f) }) {
                            ExpandedHeader()
                        }
                    }
                    if (isPeek || livePeekProgress > 0.01f) {
                        Row(
                            Modifier
                                .align(Alignment.TopStart)
                                .fillMaxWidth()
                                .graphicsLayer { alpha = ((livePeekProgress - 0.2f) / 0.8f).coerceIn(0f, 1f) }
                                .padding(start = 16.dp, end = 14.dp, top = 2.dp, bottom = navBottom + 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    kt("${numbered.size} stops along route", "${numbered.size} míst po trase"),
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    kt("Tap a pin or pull up for list", "Klepni na štítek nebo vytáhni seznam"),
                                    fontSize = 11.5.sp,
                                    color = secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Surface(
                                onClick = {
                                    if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    overview()
                                },
                                shape = CircleShape,
                                color = interfaceSurface,
                                border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.18f)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.ZoomOutMap, null, Modifier.size(15.dp), tint = interfaceAccentText)
                                    Text(kt("All", "Vše"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = primaryText)
                                }
                            }
                            Surface(
                                onClick = {
                                    if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    (onExpandList ?: { setDetent(SheetDetent.FULL) })()
                                },
                                shape = CircleShape,
                                color = interfaceAccent,
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.FormatListBulleted, null, Modifier.size(15.dp), tint = interfaceOnAccent)
                                    Text(kt("List", "Seznam"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent)
                                }
                            }
                        }
                    }
                }
            }
        },
        content = {
            if (showList) LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = if (allowPeek) (1f - livePeekProgress * 1.45f).coerceIn(0f, 1f) else 1f
                    },
                state = list,
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = navBottom + 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (numbered.isEmpty()) item {
                    Text(if (onlyOpen) "No places with confirmed opening status right now." else "No results",
                        color = secondaryText, modifier = Modifier.padding(vertical = 12.dp))
                }
                items(numbered, key = { it.value.place.id }) { (index, candidate) ->
                    val expanded = candidate.place.id == expandedId
                    StopResultCard(search, candidate, index + 1, expanded,
                        toggle = { expandedId = if (expanded) null else candidate.place.id },
                        showOnMap = { showOnMap(candidate) })
                }
            }
        },
    )
}

@Composable
internal fun StopResultCard(
    search: StopSearch, candidate: StopCandidate, number: Int?, expanded: Boolean, toggle: () -> Unit,
    showOnMap: (() -> Unit)? = null, footer: (@Composable () -> Unit)? = null,
) {
    val place = candidate.place
    val selected = place.id == search.selected?.place?.id
    val photoId = place.featureId.takeIf { !AppSettings.noGoogle && place.photoUrls.size < 4 }
    var gallery by remember(place.id, photoId) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(expanded, photoId) {
        if (!expanded || photoId == null || gallery != null) return@LaunchedEffect
        gallery = try {
            GoogleClient.shared.photos(photoId).take(4)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    val fuel = FuelPrices.isFuelRequest(search.query) && FuelPrices.isStation(place)
    val distance = when {
        search.parking -> "${Fmt.distance(candidate.offset)} from destination"
        else -> candidate.ahead?.let { kt("${Fmt.distance(it)} ahead", "${Fmt.distance(it)} před vámi") }
    }
    val detour = search.detours[place.id]?.let { seconds ->
        if (fuel) kt("Est. +${kotlin.math.ceil(seconds / 60).toInt()} min", "Odhad +${kotlin.math.ceil(seconds / 60).toInt()} min")
        else detourShort(seconds)
    }
    val ukQuote = search.fuelQuotes[place.id]
    val price = ukQuote?.labels?.firstOrNull() ?: place.fuelPrice.takeUnless { AppSettings.noGoogle }
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == androidx.compose.ui.graphics.Color.Black
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val cardShape = RoundedCornerShape(if (expressive) 24.dp else 18.dp)
    val cardColor = when {
        expressive && amoled -> androidx.compose.ui.graphics.Color.Black
        expressive -> interfaceSurface
        showOnMap == null -> interfaceSheet
        else -> interfaceGround
    }
    val cardBorder = when {
        selected -> BorderStroke(if (expressive) 1.25.dp else 1.dp, interfaceAccent.copy(alpha = if (expressive) 0.65f else 0.6f))
        expressive -> BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
        else -> null
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = if (expressive) 500f else Spring.StiffnessMediumLow)),
        shape = cardShape,
        color = cardColor,
        border = cardBorder,
    ) {
        Column {
            PlaceResultSummary(
                place, onOpen = {
                    if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    (showOnMap ?: toggle)()
                }, mapNumber = number, mapSelected = selected,
                openLabel = if (showOnMap != null) "Show on map" else if (expanded) "Collapse details" else "Expand details",
                supporting = {
                    if (distance != null || detour != null || price != null) {
                        FlowRow(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            distance?.let { StopMetric(Icons.Filled.Place, it) }
                            detour?.let { StopMetric(Icons.Outlined.Schedule, it) }
                            price?.let { StopMetric(Icons.Filled.LocalGasStation, it) }
                        }
                    }
                },
            ) {
                if (expressive) {
                    M3TopCircleButton(
                        icon = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse details for ${place.name}" else "Expand details for ${place.name}",
                        active = expanded,
                        onClick = toggle,
                    )
                } else {
                    FilledTonalIconButton(toggle, modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (expanded) interfaceAccent else interfaceSurface,
                            contentColor = if (expanded) interfaceOnAccent else interfaceAccentText,
                        ),
                    ) {
                        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            if (expanded) "Collapse details for ${place.name}" else "Expand details for ${place.name}")
                    }
                }
            }
            search.reasons[place.id]?.let { AssistantResultReason(it) }
            if (expanded) StopResultDetails(place, gallery.orEmpty(), photoId != null && gallery == null,
                price, ukQuote, showOnMap)
            footer?.invoke()
        }
    }
}

@Composable
internal fun NavigationPlaceCard(model: AppModel, place: Place, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(place.id) { mutableStateOf(true) }
    val nav = model.nav ?: return
    val allowsGoogle = !AppSettings.noGoogle
    var enriched by remember(place.id, allowsGoogle) { mutableStateOf<Place?>(null) }
    LaunchedEffect(place.id, allowsGoogle) {
        if (!allowsGoogle || place.featureId != null) return@LaunchedEffect
        val match = withContext(Dispatchers.IO) {
            try {
                GoogleClient.shared.search(place.name, place.location, 1_500.0, pages = 1)
                    .filter { it.featureId != null && it.location.distanceTo(place.location) <= 120.0 }
                    .minByOrNull { it.location.distanceTo(place.location) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        if (match != null) {
            enriched = place.copy(
                featureId = match.featureId,
                address = place.address?.takeIf(String::isNotBlank) ?: match.address,
                category = place.category?.takeIf(String::isNotBlank) ?: match.category,
                rating = place.rating ?: match.rating,
                reviewCount = place.reviewCount ?: match.reviewCount,
                phone = place.phone?.takeIf(String::isNotBlank) ?: match.phone,
                website = place.website?.takeIf(String::isNotBlank) ?: match.website,
                editorialSummary = place.editorialSummary?.takeIf(String::isNotBlank) ?: match.editorialSummary,
                hours = place.hours.ifEmpty { match.hours },
                photoUrls = place.photoUrls.ifEmpty { match.photoUrls },
                fuelPrice = place.fuelPrice ?: match.fuelPrice,
                priceLevel = place.priceLevel ?: match.priceLevel,
                priceText = place.priceText ?: match.priceText,
            )
        }
    }
    val displayPlace = enriched ?: place
    val matchingStop = nav.stops.firstOrNull { it.id == place.id || place.matchesNearby(it) }
    val isDestination = nav.destination.id == place.id || nav.destination.matchesNearby(place)
    val isRouteStopPreview = matchingStop != null || (isDestination && model.navStopPreview != null)
    val aheadMeters = remember(displayPlace.id, nav.route.id, nav.progress?.alongMeters, model.userLatLng) {
        val progress = nav.progress
        val poly = nav.route.polyline
        val along = if (progress != null && poly.size >= 2) {
            val proj = Geo.project(displayPlace.location, poly, Geo.cumulative(poly))
            (proj.along - progress.alongMeters).takeIf { it > 0.0 }
        } else null
        along ?: model.userLatLng?.distanceTo(displayPlace.location)
    }
    val candidate = remember(displayPlace, aheadMeters) { StopCandidate(displayPlace, aheadMeters, 0.0) }
    val search = remember(displayPlace) { StopSearch(displayPlace.name, wasFollowing = nav.following, loading = false) }
    androidx.activity.compose.BackHandler {
        if (isRouteStopPreview || model.navStopPreview != null) model.returnFromNavStopPreview()
        else model.showNavigationPlace(null)
    }
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
        StopResultCard(search, candidate, null, expanded, toggle = { expanded = !expanded }, footer = {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    matchingStop != null -> {
                        OutlinedButton(
                            onClick = {
                                if (!nav.rerouting && !nav.arrived) {
                                    if (nav.stops.firstOrNull()?.id == matchingStop.id) nav.removeNextStop()
                                    else nav.updateStops(nav.stops.filterNot { it.id == matchingStop.id })
                                    model.returnFromNavStopPreview()
                                }
                            },
                            enabled = !nav.rerouting && !nav.arrived,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            border = BorderStroke(1.dp, Vela.closed.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Vela.closed),
                        ) {
                            Icon(Icons.Filled.DeleteOutline, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(kt("Remove stop", "Odebrat zastávku"), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        Button(
                            onClick = model::returnFromNavStopPreview,
                            modifier = Modifier.weight(1f),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(kt("Back to navigation", "Zpět k navigaci"), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    isRouteStopPreview -> {
                        Button(
                            onClick = model::returnFromNavStopPreview,
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Back to navigation", "Zpět k navigaci"), fontWeight = FontWeight.Bold)
                        }
                    }
                    else -> {
                        TextButton({ model.showNavigationPlace(null) }) { Text(localizeLabel("Close")) }
                        Spacer(Modifier.weight(1f))
                        val canAdd = !nav.rerouting && nav.stops.size < 8 && nav.stops.none(place::matchesNearby) && !nav.destination.matchesNearby(place)
                        Button({ model.addNavigationPlace(place) }, enabled = canAdd) { Text(localizeLabel("Add as next stop")) }
                    }
                }
            }
        })
    }
}

@Composable
private fun StopMetric(icon: ImageVector, label: String) {
    val expressive = isM3Expressive()
    Surface(
        shape = CircleShape,
        color = if (expressive) interfaceSheet else interfaceSurface,
        border = if (expressive) BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)) else null,
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(13.dp), tint = interfaceAccentText)
            Text(localizeLabel(label), fontSize = KType.caption2, fontWeight = FontWeight.SemiBold, color = primaryText)
        }
    }
}

@Composable
private fun StopResultDetails(
    place: Place, morePhotos: List<String>, loadingPhotos: Boolean, price: String?, ukQuote: FuelPrices.Quote?,
    showOnMap: (() -> Unit)?,
) {
    var hoursOpen by rememberSaveable(place.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val photos = (place.photoUrls + morePhotos).filterNot { AppSettings.noGoogle && isGooglePhoto(it) }
        .distinctBy { it.substringBeforeLast("=w") }.take(4)
    val summary = place.editorialSummary?.takeIf(String::isNotBlank)
    val website = place.website?.takeIf(String::isNotBlank)?.removePrefix("https://")?.removePrefix("http://")
    val details = if (showOnMap == null) Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState()) else Modifier
    Column(details.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(color = secondaryText.copy(alpha = 0.15f))
        if (photos.isNotEmpty()) {
            PhotoStrip(photos, height = 100.dp, opensViewer = true)
            if (photos.any(::isGooglePhoto)) Text(localizeLabel("Photos from Google Maps"), fontSize = KType.caption2, color = secondaryText)
        } else if (loadingPhotos) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(localizeLabel("Loading photos…"), fontSize = KType.caption, color = secondaryText)
            }
        }
        summary?.let { Text(it, fontSize = KType.footnote, color = primaryText, maxLines = 4, overflow = TextOverflow.Ellipsis) }
        if (FuelPrices.isStation(place)) {
            val value = ukQuote?.labels?.joinToString(" · ") ?: price ?: kt("Price unavailable", "Cena nedostupná")
            val isUkQuote = ukQuote != null && ukQuote.labels.any { it.contains("p/l", ignoreCase = true) || it.contains("£") }
            val dateStr = ukQuote?.let {
                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it.updatedSeconds * 1000))
            }
            val source = when {
                isUkQuote -> "UK Fuel Finder · $dateStr"
                ukQuote != null -> kt("Live fuel prices · $dateStr", "Živé ceny paliv · $dateStr")
                price != null -> kt("Reported by Google Maps", "Z Google Maps")
                else -> null
            }
            PlaceInfoCard(Icons.Filled.LocalGasStation, "Fuel prices", listOfNotNull(value, source).joinToString("\n"))
            if (isUkQuote) Text("Contains public sector information licensed under the Open Government Licence v3.0.",
                fontSize = KType.caption2, color = secondaryText)
        }
        place.address?.let { PlaceInfoCard(Icons.Outlined.Place, "Address", it) }
        if (place.hours.isNotEmpty()) OpeningHoursCard(place, hoursOpen) { hoursOpen = !hoursOpen }
        place.phone?.let { phone -> PlaceInfoCard(Icons.Outlined.Phone, "Phone", phone, telUrl(phone)?.let { url -> { context.open(url) } }) }
        website?.let { PlaceInfoCard(Icons.Filled.Language, localizeLabel("Website"), it, webUrl(place.website)?.let { url -> { context.open(url) } }) }
        if (summary == null && photos.isEmpty() && place.address.isNullOrBlank() && place.hours.isEmpty() &&
            place.phone.isNullOrBlank() && website == null && !loadingPhotos && !FuelPrices.isStation(place)) {
            Text(localizeLabel("No additional details available"), fontSize = KType.caption, color = secondaryText)
        }
        if (showOnMap != null) OutlinedButton(onClick = showOnMap, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.Map, null, Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text(localizeLabel("Show on map"))
        }
    }
}
