@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.ui.res.stringResource
import app.kite.R
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Route preview: the from/to card on top, routes on the map, the trip sheet below. */
@Composable
fun DirectionsOverlay(model: AppModel, showMapbox: Boolean) {
    val density = LocalDensity.current
    var cardHeight by remember { mutableStateOf(130.dp) }
    var expandedEndpointsHeight by remember { mutableStateOf(130.dp) }
    var routeChipsHeight by remember { mutableStateOf(0.dp) }
    var endpointsCollapsed by rememberSaveable { mutableStateOf(false) }
    var expandedOverFullSheet by rememberSaveable { mutableStateOf(false) }
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val d = model.directions
    val transit = d?.transit == true
    var tripId by rememberSaveable { mutableStateOf<String?>(null) }
    var section by rememberSaveable { mutableStateOf<Int?>(null) }
    var resultDetent by remember { mutableStateOf(SheetDetent.HALF) }
    // The connection whose journey is open. A refresh brings it back under a new id: the journey
    // stays on it, found again by what it is rather than by its id.
    var carried by remember { mutableStateOf<TransitTrip?>(null) }
    val picked = d?.pickedTrip
    val detail = picked?.takeIf { transit && it.id == tripId }
        ?: picked?.takeIf {
            transit && carried != null && tripId != null && d?.trips?.none { t -> t.id == tripId } == true &&
                sameTransitTrip(it, carried!!)
        }
    LaunchedEffect(detail?.id) {
        val open = detail
        if (open != null) {
            carried = open
            if (tripId != open.id) tripId = open.id
        } else {
            tripId = null
            section = null
            carried = null
        }
    }
    // A saved trip opened from Saved goes straight to its journey, with the route on the map.
    val openedId = model.openedPlan?.id
    LaunchedEffect(openedId, picked?.id) {
        val current = picked ?: return@LaunchedEffect
        if (model.openedPlan == null || tripId != null || section != null) return@LaunchedEffect
        carried = current
        resultDetent = SheetDetent.HALF
        tripId = current.id
        section = null
        model.detent = SheetDetent.FULL
    }
    // While a saved trip is open its journey is one page, whoever describes the trip now.
    val pages = rememberSaveableStateHolder()
    fun back() {
        if (section != null) {
            section = null
            model.showWholeTransitTrip()
            model.detent = SheetDetent.FULL
        } else {
            tripId?.let { pages.removeState(model.openedPlan?.id ?: it) }
            tripId = null
            carried = null
            model.detent = resultDetent
            // The list it comes back to shows the connection whose journey was open.
            model.resultsRevealTick++
        }
    }
    fun openSection(index: Int, leg: TransitLeg) {
        section = index
        model.previewTransitStep(leg, plannerLegIndex = index)
    }
    val fullRoadSheet = !transit && model.detent == SheetDetent.FULL
    LaunchedEffect(fullRoadSheet) {
        if (!fullRoadSheet) expandedOverFullSheet = false
    }
    val replaying = model.routeReplay != null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight
        val collapsedByPan = model.routePreviewCompact
        val compactEndpoints = endpointsCollapsed || collapsedByPan || (fullRoadSheet && !expandedOverFullSheet)
        // During a map gesture only the endpoint card changes. The lower sheet uses the user's last choice.
        val fullSheetHeader = if (expandedOverFullSheet) expandedEndpointsHeight else 48.dp
        val fullTransit = transit && model.detent == SheetDetent.FULL
        val clearance = if (transit) statusTop + 6.dp else statusTop + 22.dp + fullSheetHeader + routeChipsHeight
        val (roadPeek, roadHalf) = roadPlannerStops(full.value, model.routePreviewHeaderDp, clearance.value)
        if (!replaying) Box(Modifier.align(Alignment.BottomCenter)) {
            BottomSheet(model.detent, { detent ->
                if (detent != model.detent) {
                    val wasFull = model.detent == SheetDetent.FULL
                    expandedOverFullSheet = false
                    model.detent = detent
                    if (!transit) {
                        if (wasFull && detent != SheetDetent.FULL) model.frameRoute()
                        else model.nudgeCameraForSheetDetent(detent)
                    }
                }
            }, full, peekHeight = roadPeek.dp,
                topClearance = clearance,
                opaque = true, allowPeek = !transit,
                halfFraction = if (transit) 0.46f else roadHalf / full.value.coerceAtLeast(1f),
                detentAnimationMillis = if (transit) 190 else MAP_CARD_MOTION_MS,
                onHeaderHeight = if (transit) null else { measured -> model.routePreviewHeaderDp = measured.value },
                floatingAbove = if (model.detent != SheetDetent.FULL && model.wazeInfo != null) {
                    { SheetWazeOverlay(model, model.detent) }
                } else null,
                header = {
                    when {
                        detail == null -> TripHeader(model)
                        else -> TransitDetailHeader(model, model.latestTransit(detail) ?: detail, section, ::back)
                    }
                }, content = {
                    if (detail == null) pages.SaveableStateProvider("results") {
                        Column(Modifier.fillMaxSize()) {
                            if (model.openedPlanGone) SavedTripGoneBanner(model)
                            TripBody(model) { index, id ->
                                resultDetent = model.detent
                                model.selectTrip(index)
                                tripId = id
                                section = null
                                model.detent = SheetDetent.FULL
                            }
                        }
                    } else pages.SaveableStateProvider(model.openedPlan?.id ?: detail.id) {
                        TransitPlannerDetail(model, detail, section, ::openSection)
                    }
                })
        }
        if (showMapbox && !fullTransit) {
            MapboxAttribution(Modifier.align(Alignment.TopStart).statusBarsPadding()
                .padding(start = 16.dp, top = if (detail == null) cardHeight + 9.dp else 8.dp))
        }
        if (!replaying && d != null && !fullTransit && detail == null) {
            Box(Modifier.statusBarsPadding().padding(top = 6.dp).onSizeChanged { cardHeight = with(density) { it.height.toDp() } }) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    EndpointsCard(model, d, compactEndpoints,
                        onExpand = {
                            endpointsCollapsed = false
                            expandedOverFullSheet = fullRoadSheet
                            model.restoreRoutePreviewPanels()
                        },
                        onCollapse = {
                            if (fullRoadSheet) expandedOverFullSheet = false else endpointsCollapsed = true
                        },
                        onExpandedHeight = { expandedEndpointsHeight = with(density) { it.toDp() } })
                    Column(Modifier.onSizeChanged { routeChipsHeight = with(density) { it.height.toDp() } },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (transit && model.transitStepPreview?.tripId == d.pickedTrip?.id && model.transitStepPreview != null) {
                            AssistChip(model::showWholeTransitTrip, label = { Text(kt("Whole trip", "Celá trasa")) },
                                leadingIcon = { Icon(Icons.Filled.Route, null) },
                                colors = AssistChipDefaults.assistChipColors(containerColor = interfaceSurface))
                        }
                        model.plannedStep?.let { step ->
                            AssistChip(model::clearPlannedStep, label = {
                                Text(Banner.headline(step), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }, leadingIcon = { Icon(maneuverIcon(step.type), null) },
                                trailingIcon = { Icon(Icons.Filled.Close, kt("Show whole route", "Zobrazit celou trasu")) },
                                colors = AssistChipDefaults.assistChipColors(containerColor = interfaceSurface))
                        }
                        model.pathSectionHighlight?.takeIf { it.first == d.route?.id }?.second?.let { section ->
                            AssistChip(onClick = { model.pathSectionHighlight = null },
                                label = { Text("${Fmt.distance(section.from)} – ${Fmt.distance(section.to)}") },
                                leadingIcon = { Icon(Icons.Filled.Terrain, null, Modifier.size(17.dp), tint = Color(0xFFE56C16)) },
                                trailingIcon = { Icon(Icons.Filled.Close, kt("Clear section", "Zrušit úsek"), Modifier.size(16.dp)) },
                                colors = AssistChipDefaults.assistChipColors(containerColor = interfaceSurface))
                        }
                        val activeOuting = model.lastOutingPlan
                        if (activeOuting != null && model.outingDirectionsActive && AssistantSettings.session != null) {
                            Surface(
                                shape = CircleShape,
                                color = interfaceSheet,
                                border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f)),
                                shadowElevation = 5.dp,
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Row(
                                    Modifier.padding(start = 8.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Row(
                                        Modifier.clip(CircleShape).clickable { model.openOutingPlanner() }.padding(end = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        Box(
                                            Modifier.size(22.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(13.dp), tint = interfaceAccentText)
                                        }
                                        Text(
                                            kt("AI Trip · ${activeOuting.draft.title}", "AI výlet · ${activeOuting.draft.title}"),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 195.dp),
                                        )
                                    }
                                    Box(
                                        Modifier.size(24.dp).clip(CircleShape).background(interfaceSurface).tap { model.clearOutingPlan() },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Filled.Close, kt("Dismiss", "Zavřít"), Modifier.size(14.dp), tint = secondaryText)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Column(
                Modifier.statusBarsPadding().padding(top = 6.dp + cardHeight + 10.dp).padding(horizontal = 16.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (AppSettings.rainRadar && model.detent != SheetDetent.FULL && model.profileRoute == null) {
                    RadarCaption(Modifier, overview = model::showRadarOverview)
                }
                if (!compactEndpoints && !fullRoadSheet) AvoidRoadCard(model, d)
            }
        }
    }
    androidx.activity.compose.BackHandler {
        when {
            detail != null -> back()
            transit && model.detent == SheetDetent.FULL -> model.detent = SheetDetent.HALF
            else -> model.closeDirections(back = true)
        }
    }
}

/** The saved trip that was opened is not among the connections found: say so, and what is shown instead. */
@Composable
private fun SavedTripGoneBanner(model: AppModel) {
    val plan = model.openedPlan ?: return
    Surface(
        color = interfaceTonal,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.EventBusy, null, tint = interfaceOnTonal, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kt("This connection is no longer available", "Toto spojení už není k dispozici"),
                    fontWeight = FontWeight.Bold, color = interfaceOnTonal)
                Text(kt("“${plan.name}” may have left, or the timetable may have changed. Similar connections are listed below.",
                    "„${plan.name}“ už mohlo vyjet, nebo se mohl změnit jízdní řád. Podobná spojení jsou v seznamu níže."),
                    fontSize = KType.footnote, color = interfaceOnTonal.copy(alpha = 0.86f))
            }
        }
    }
}

@Composable
private fun EndpointsCard(
    model: AppModel, state: DirectionsState, compact: Boolean,
    onExpand: () -> Unit, onCollapse: () -> Unit, onExpandedHeight: (Int) -> Unit,
) {
    val points = state.orderedPlaces()
    val dark = LocalDark.current
    val isBlack = dark && interfaceSheet == Color.Black
    val subtleBtnBg = if (dark) Color.White.copy(alpha = if (isBlack) 0.10f else 0.08f) else interfaceGround
    var edit by remember { mutableStateOf(false) }
    AnimatedContent(compact, transitionSpec = {
        (fadeIn(tween(MAP_CARD_HEADER_MOTION_MS)) togetherWith fadeOut(tween(MAP_CARD_HEADER_MOTION_MS)))
            .using(SizeTransform(clip = true) { _, _ -> tween(MAP_CARD_MOTION_MS, easing = FastOutSlowInEasing) })
    }, label = "Route endpoints") { collapsed ->
        Surface(
            shape = if (collapsed) CircleShape else RoundedCornerShape(24.dp),
            // Opaque, like the search bar it sits for: the map never shows through it.
            color = interfaceSheet,
            border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = if (isBlack) 0.20f else 0.14f) else Color.Black.copy(alpha = 0.08f)),
            shadowElevation = 9.dp,
            tonalElevation = 0.dp,
            modifier = Modifier.padding(horizontal = 14.dp).fillMaxWidth(),
        ) {
            if (collapsed) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(subtleBtnBg).tap(model::closeDirections),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"), tint = primaryText, modifier = Modifier.size(20.dp))
                    }
                    Text(
                        "${if (state.missingOrigin) kt("Choose start", "Vyberte začátek") else points.first().waypointName()} → ${points.last().waypointName()}",
                        color = primaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).tap(onExpand),
                    )
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(subtleBtnBg).tap(onExpand),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.ExpandMore, kt("Expand route places", "Rozbalit start a cíl"), tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                    }
                }
            } else {
                Column(
                    Modifier
                        .onSizeChanged { onExpandedHeight(it.height) }
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(subtleBtnBg).tap(model::closeDirections),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"), tint = primaryText, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            if (state.reversed) Endpoint(Icons.Outlined.Circle, Vela.tealLight, points.first().waypointName())
                            else OriginRow(model, state)
                            if (points.size > 2) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { edit = true }
                                        .padding(start = 28.dp, top = 2.dp, bottom = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        kt("${points.size - 2} stops · ", "${points.size - 2} zast. · ") +
                                            points.drop(1).dropLast(1).joinToString(" → ") { it.waypointName() },
                                        color = interfaceAccentText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider(Modifier.padding(start = 28.dp), color = secondaryText.copy(alpha = 0.16f))
                            Box(Modifier.fillMaxWidth().tap { model.pickingDestination = true }) {
                                Endpoint(Icons.Filled.Place, Vela.closed, points.last().waypointName())
                            }
                        }
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(subtleBtnBg)
                                .border(0.8.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f), CircleShape)
                                .tap(model::reverseDirections),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.SwapVert,
                                kt("Swap start and destination", "Prohodit start a cíl"),
                                tint = interfaceAccentText,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(start = 46.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(CircleShape)
                                .background(subtleBtnBg)
                                .border(0.8.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f), CircleShape)
                                .tap { edit = true }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        ) {
                            Icon(Icons.Filled.Edit, kt("Edit route", "Upravit"), tint = primaryText, modifier = Modifier.size(16.dp))
                            Text(kt("Edit route", "Upravit"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                        }
                        if (!state.transit && state.stops.size < 8) {
                            Row(
                                Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(CircleShape)
                                    .background(subtleBtnBg)
                                    .border(0.8.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f), CircleShape)
                                    .tap { model.addingStop = true }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            ) {
                                Icon(Icons.Filled.Add, stringResource(R.string.add_stop_title), tint = primaryText, modifier = Modifier.size(16.dp))
                                Text(kt("Add stop", "Zastávka"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                            }
                        }
                        Box(
                            Modifier
                                .size(38.dp, 34.dp)
                                .clip(CircleShape)
                                .background(subtleBtnBg)
                                .border(0.8.dp, if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.06f), CircleShape)
                                .tap(onCollapse),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.ExpandLess, kt("Collapse route places", "Sbalit start a cíl"), tint = secondaryText, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }
    }
    if (edit) RouteEditor(model, state) { edit = false }
}

private fun Place?.waypointName() = this?.name ?: kt("Your location", "Moje poloha")

@Composable
private fun RouteEditor(model: AppModel, state: DirectionsState, close: () -> Unit) {
    val ctx = LocalContext.current
    val points = state.orderedPlaces()
    val draft = model.routePlan("")
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val canMove = !state.missingOrigin && (model.userLatLng != null || points.none { it == null })
    val dark = LocalDark.current
    val scroll = rememberScrollState()
    var dragged by remember { mutableStateOf<Int?>(null) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var startY by remember { mutableFloatStateOf(0f) }
    var startScroll by remember { mutableIntStateOf(0) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val rowHeight = 68.dp
    val density = LocalDensity.current
    val stepPixels = with(density) { rowHeight.roundToPx().toFloat() }
    val handleWidth = with(density) { 44.dp.toPx() }
    val edge = with(density) { 44.dp.toPx() }
    val displacement = fingerY - startY + scroll.value - startScroll
    val target = dragged?.let { (it + (displacement / stepPixels).roundToInt()).coerceIn(0, points.lastIndex) }
    val scrollDirection = when {
        dragged == null -> 0
        fingerY < edge && scroll.canScrollBackward -> -1
        fingerY > viewportHeight - edge && scroll.canScrollForward -> 1
        else -> 0
    }
    LaunchedEffect(scrollDirection) {
        if (scrollDirection != 0) while (true) {
            withFrameNanos { }
            scroll.scrollBy(scrollDirection * 9f)
        }
    }

    TripSheet("Edit route", "Done", close) {
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 6.dp)
            .onSizeChanged { viewportHeight = it.height }
            .pointerInput(points, canMove, stepPixels, handleWidth) {
                if (!canMove) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val index = ((down.position.y + scroll.value) / stepPixels).toInt()
                    if (down.isConsumed || down.position.x !in 0f..handleWidth || index !in points.indices) return@awaitEachGesture
                    down.consume()
                    startY = down.position.y
                    fingerY = startY
                    startScroll = scroll.value
                    dragged = index
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            fingerY = change.position.y
                            change.consume()
                            if (!change.pressed) {
                                val shift = fingerY - startY + scroll.value - startScroll
                                val drop = (index + (shift / stepPixels).roundToInt()).coerceIn(0, points.lastIndex)
                                if (drop != index) model.moveWaypoint(index, drop - index)
                                break
                            }
                        }
                    } finally {
                        dragged = null
                    }
                }
            }) {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                points.forEachIndexed { index, place ->
                    val dragIndex = dragged
                    val shift = when {
                        dragIndex == null || target == null -> 0f
                        index == dragIndex -> displacement.coerceIn(-index * stepPixels, (points.lastIndex - index) * stepPixels)
                        index > dragIndex && index <= target -> -stepPixels
                        index < dragIndex && index >= target -> stepPixels
                        else -> 0f
                    }
                    val moving = dragIndex == index
                    val offset by key(points) {
                        animateFloatAsState(shift, if (moving) snap() else tween(145), label = "waypoint order")
                    }
                    var actions by remember(index, place?.id) { mutableStateOf(false) }
                    val first = index == 0
                    val last = index == points.lastIndex
                    val editable = last || first && !state.reversed
                    val title = when {
                        first -> kt("Start", "Start")
                        last -> kt("Destination", "Cíl")
                        else -> kt("Stop $index", "Zastávka $index")
                    }
                    val editLabel = if (last) kt("Change destination", "Změnit cíl") else kt("Change start", "Změnit start")
                    fun editPoint() {
                        close()
                        if (last) model.pickingDestination = true else model.pickingOrigin = true
                    }
                    val shape = RoundedCornerShape(17.dp)
                    val accent = if (last) Vela.closed else interfaceAccentText
                    Row(Modifier.fillMaxWidth().height(rowHeight).zIndex(if (moving) 1f else 0f)
                        .graphicsLayer { translationY = if (moving) shift else offset }
                        .padding(vertical = 3.dp).clip(shape)
                        .background(if (moving) interfaceChip else interfaceSurface)
                        .border(1.dp, (if (moving) interfaceAccent else secondaryText).copy(alpha = if (moving) 0.7f else 0.2f), shape)
                        .padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(44.dp).fillMaxHeight().semantics {
                            contentDescription = kt("Drag to reorder", "Přetažením změnit pořadí")
                        }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.DragHandle, null, tint = secondaryText, modifier = Modifier.size(21.dp))
                        }
                        Box(Modifier.size(27.dp).background(interfaceGround, CircleShape), contentAlignment = Alignment.Center) {
                            if (first || last) Icon(if (last) Icons.Filled.Place else Icons.Filled.TripOrigin,
                                null, tint = accent, modifier = Modifier.size(18.dp))
                            else Text("$index", color = accent, fontSize = KType.caption, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f).padding(start = 9.dp).then(if (editable) Modifier.tap(::editPoint) else Modifier)
                            .padding(vertical = 4.dp)) {
                            Text(title, color = secondaryText, fontSize = KType.caption)
                            Text(when {
                                first && state.missingOrigin -> kt("Choose starting point", "Vybrat počáteční bod")
                                place == null -> kt("Your location", "Moje poloha")
                                else -> place.name
                            }, color = if (first && state.missingOrigin) interfaceAccentText else primaryText,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (editable) IconButton(::editPoint) { Icon(Icons.Filled.Edit, editLabel, tint = interfaceAccentText) }
                        Box {
                            IconButton({ actions = true }) {
                                Icon(Icons.Filled.MoreVert, kt("Waypoint actions", "Možnosti bodu"), tint = secondaryText)
                            }
                            DropdownMenu(actions, { actions = false }) {
                                if (canMove && !first) DropdownMenuItem({ Text(kt("Move up", "Posunout nahoru")) }, {
                                    actions = false; model.moveWaypoint(index, -1)
                                }, leadingIcon = { Icon(Icons.Filled.KeyboardArrowUp, null) })
                                if (canMove && !last) DropdownMenuItem({ Text(kt("Move down", "Posunout dolů")) }, {
                                    actions = false; model.moveWaypoint(index, 1)
                                }, leadingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) })
                                if (!first && !last) DropdownMenuItem({ Text(kt("Remove stop", "Odebrat zastávku")) }, {
                                    actions = false
                                    model.removeStop(index - 1)
                                }, leadingIcon = { Icon(Icons.Filled.Close, null) })
                                if (editable && !canMove) DropdownMenuItem({ Text(editLabel) }, { actions = false; editPoint() })
                            }
                        }
                    }
                }
                if (!state.transit && state.stops.size >= 2) FilledTonalButton(
                    { model.optimizeStopOrder() }, Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Icon(Icons.Filled.AutoFixHigh, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(kt("Optimize stop order", "Optimalizovat pořadí zastávek"))
                }
                if (!state.transit && state.stops.size < 8) FilledTonalButton(
                    { close(); model.addingStop = true }, Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Icon(Icons.Filled.AddLocationAlt, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_stop_title))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton({ if (state.missingOrigin) close(); model.reverseDirections() }) { Text(localizeLabel("Reverse")) }
                    TextButton({ name = draft?.name.orEmpty(); naming = true }, enabled = draft != null) { Text(localizeLabel("Save route")) }
                    TextButton({ draft?.let { ctx.share(it.shareText()) } }, enabled = draft != null) { Text(localizeLabel("Share route")) }
                    TextButton({
                        draft?.let { plan ->
                            val gpx = GpxKml.exportGpx(plan.name, state.orderedPlaces().filterNotNull(), state.route)
                            ctx.share(gpx)
                        }
                    }, enabled = draft != null) { Text(kt("Export GPX", "Exportovat GPX")) }
                }
            }
        }
    }
    if (naming) KiteTextDialog(
        title = localizeLabel("Save route"), initial = name, label = localizeLabel("Name"), confirmLabel = localizeLabel("Save"),
        onDismiss = { naming = false },
        onConfirm = { typed ->
            name = typed
            // The same route is never put in Saved twice, however often this is confirmed.
            model.routePlan(typed)?.let(model::savePlan)
            naming = false
            close()
        },
    )
}

/**
 * "Your location", or the place picked to start from instead: tap to pick one (GitHub #55),
 * ✕ to go back to where you are.
 */
@Composable
private fun OriginRow(model: AppModel, state: DirectionsState) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (state.start == null) Icons.Filled.MyLocation else Icons.Outlined.Circle, null,
            tint = if (state.reversed) Vela.closed else Vela.tealLight, modifier = Modifier.size(18.dp))
        Text(state.start?.name ?: if (state.missingOrigin) kt("Choose starting point", "Vyberte výchozí bod") else kt("Your location", "Moje poloha"),
            fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (state.missingOrigin) interfaceAccentText else primaryText, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).tap { model.pickingOrigin = true })
        if (state.start != null) {
            Icon(Icons.Filled.Close, "Start from your location", tint = secondaryText,
                modifier = Modifier.size(20.dp).clip(CircleShape).tap { model.setOrigin(null) })
        }
    }
}

/**
 * Tap the route to avoid a road (GitHub idea, 0.7.17): "Avoid Bassett Avenue?", then while it looks
 * for a way round, then "Avoiding Bassett Avenue" with Undo. Small, under the from/to box.
 */
@Composable
fun AvoidRoadCard(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    val ask = model.avoidAsk
    when {
        ask != null -> Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).glass(RoundedCornerShape(27.dp)).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Block, null, tint = Vela.closed, modifier = Modifier.size(22.dp))
            // Two lines rather than a cut-off name ("Avoid Russell Boule…").
            Text("Avoid ${ask.road ?: "this road"}?", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, lineHeight = 20.sp,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(localizeLabel("Cancel"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.tap { model.avoidAsk = null }.padding(6.dp))
            Box(Modifier.height(40.dp).clip(CircleShape).background(interfaceAccent).tap { model.avoidRoad() }.padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center) {
                Text(localizeLabel("Avoid"), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = interfaceOnAccent)
            }
        }
        model.avoidBusy -> Row(Modifier.height(46.dp).glass(CircleShape).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(localizeLabel("Finding a way round…"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
        }
        state.avoidNames.isNotEmpty() && state.mode == TravelMode.DRIVE && !state.transit -> Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Block, null, tint = Vela.closed, modifier = Modifier.size(18.dp))
            Text("Avoiding ${avoidNames(state.avoidNames)}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(localizeLabel("Undo"), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = interfaceAccentText, modifier = Modifier.tap { model.undoAvoid() })
        }
    }
}

fun avoidNames(list: List<String>): String {
    val seen = list.distinct()
    return if (seen.size <= 2) seen.joinToString(" and ") else "${seen[0]} and ${seen.size - 1} more"
}

@Composable
private fun Endpoint(icon: ImageVector, color: Color, text: String) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Text(text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun delayColor(r: Route, dark: Boolean): Color = when (r.delayLevel) {
    2 -> if (dark) Vela.closedDark else Vela.closed
    1 -> Color(0xFFE37400)
    else -> interfaceAccentText
}

/** Route cards show when there's a choice to make: up to four distinct routes, the picked one lit. */
fun routeCards(d: DirectionsState): List<Route> {
    if (d.transit || d.route == null || d.current.size < 2) return emptyList()
    val shown = d.current.take(4)
    val noTolls = d.current.firstOrNull { d.tollStatus[it.id] == false }
    return if (noTolls != null && noTolls !in shown) shown.take(3) + noTolls else shown
}

/** The place shuts before, or just as, this trip gets there. */
fun closingWarning(d: DirectionsState): ClosingCheck.Warning? {
    val r = d.route ?: return null
    if (d.transit || d.reversed) return null
    val c = Calendar.getInstance()
    return ClosingCheck.warning(d.destination.statusText, c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), r.durationSeconds)
}

/** Keep the route list below the peek and leave a separate anchor for the route overview. */
internal fun roadPlannerStops(height: Float, measuredHeader: Float, upperClearance: Float): Pair<Float, Float> {
    val full = (height - upperClearance).coerceAtLeast(0f)
    val room = minOf(54f, full * 0.18f, maxOf(12f, (full - measuredHeader) / 2))
    val peek = minOf(measuredHeader, full - room * 2)
    val half = minOf(full - room, maxOf(height * 0.46f, peek + room))
    return peek to half
}

private data class PreRouteTokens(
    val cardCorner: androidx.compose.ui.unit.Dp,
    val buttonCorner: androidx.compose.ui.unit.Dp,
    val buttonHeight: androidx.compose.ui.unit.Dp,
    val cardBorderAlpha: Float,
    val accentBorder: Boolean,
    val softSelection: Boolean,
    val dense: Boolean,
)

private fun preRouteTokens(style: DirectionsCardStyle = AppSettings.directionsCardStyle): PreRouteTokens = when (style) {
    DirectionsCardStyle.MATERIAL3 -> PreRouteTokens(24.dp, 28.dp, 54.dp, 0.22f, accentBorder = false, softSelection = true, dense = false)
    DirectionsCardStyle.INK -> PreRouteTokens(10.dp, 10.dp, 52.dp, 0.26f, accentBorder = true, softSelection = false, dense = false)
    DirectionsCardStyle.AIR -> PreRouteTokens(28.dp, 30.dp, 56.dp, 0.18f, accentBorder = true, softSelection = true, dense = false)
    DirectionsCardStyle.CLASSIC -> PreRouteTokens(22.dp, 28.dp, 58.dp, 0f, accentBorder = false, softSelection = false, dense = false)
    DirectionsCardStyle.CLEAN_VELA -> PreRouteTokens(26.dp, 28.dp, 50.dp, 0.14f, accentBorder = false, softSelection = true, dense = false)
    DirectionsCardStyle.COMPACT_BAR -> PreRouteTokens(16.dp, 16.dp, 44.dp, 0.12f, accentBorder = false, softSelection = true, dense = true)
    DirectionsCardStyle.SPLIT_DASHBOARD -> PreRouteTokens(14.dp, 14.dp, 50.dp, 0.18f, accentBorder = false, softSelection = false, dense = false)
    DirectionsCardStyle.IMMERSIVE_GLASS -> PreRouteTokens(24.dp, 24.dp, 54.dp, 0.30f, accentBorder = true, softSelection = true, dense = false)
}

@Composable
private fun PlannerMenu(icon: ImageVector, label: String, items: @Composable ColumnScope.(() -> Unit) -> Unit) {
    val style = AppSettings.directionsCardStyle
    val tokens = preRouteTokens(style)
    var menu by remember { mutableStateOf(false) }
    val shape = when (style) {
        DirectionsCardStyle.INK -> RoundedCornerShape(10.dp)
        DirectionsCardStyle.SPLIT_DASHBOARD -> RoundedCornerShape(14.dp)
        DirectionsCardStyle.COMPACT_BAR -> RoundedCornerShape(12.dp)
        else -> CircleShape
    }
    val size = if (tokens.dense) 40.dp else 46.dp
    Box {
        Surface(
            onClick = { menu = true },
            shape = shape,
            color = when (style) {
                DirectionsCardStyle.IMMERSIVE_GLASS -> interfaceAccent.copy(alpha = 0.14f)
                DirectionsCardStyle.CLEAN_VELA -> interfaceSurface
                else -> interfaceChip
            },
            border = if (tokens.cardBorderAlpha > 0f) BorderStroke(
                1.dp,
                if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.34f) else secondaryText.copy(alpha = tokens.cardBorderAlpha),
            ) else null,
            modifier = Modifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, label, tint = interfaceAccentText, modifier = Modifier.size(if (tokens.dense) 19.dp else 21.dp))
            }
        }
        DropdownMenu(menu, { menu = false }, containerColor = interfaceSheet) { items { menu = false } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RouteOptionsButton(model: AppModel) {
    val s = AppSettings
    val expressive = isM3Expressive()
    if (!expressive) {
        PlannerMenu(Icons.Filled.Tune, kt("Route options", "Možnosti trasy")) {
            DropdownMenuItem(text = { Text(localizeLabel("Avoid tolls")) }, trailingIcon = { Checkbox(s.avoidTolls, null) },
                onClick = { s.avoidTolls = !s.avoidTolls; model.reloadRoutes() })
            DropdownMenuItem(text = { Text(kt(if (Fmt.yards) "Avoid motorways" else "Avoid highways", "Vyhnout se dálnicím")) },
                trailingIcon = { Checkbox(s.avoidHighways, null) },
                onClick = { s.avoidHighways = !s.avoidHighways; model.reloadRoutes() })
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    val activeCount = (if (s.avoidTolls) 1 else 0) + (if (s.avoidHighways) 1 else 0)
    Surface(
        onClick = { open = true },
        shape = CircleShape,
        color = if (activeCount > 0) MaterialTheme.colorScheme.primaryContainer else interfaceSurface,
        border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Tune,
                kt("Route options", "Možnosti trasy"),
                tint = if (activeCount > 0) MaterialTheme.colorScheme.onPrimaryContainer else primaryText,
                modifier = Modifier.size(19.dp),
            )
        }
    }
    if (open) {
        ModalBottomSheet(
            onDismissRequest = { open = false },
            containerColor = interfaceSheet,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(kt("Route options", "Možnosti trasy"), fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText)
                Surface(
                    onClick = { s.avoidTolls = !s.avoidTolls; model.reloadRoutes() },
                    shape = RoundedCornerShape(20.dp),
                    color = interfaceSurface,
                    border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        M3IconBadge(Icons.Filled.Toll, 0xD97706, size = 38.dp, iconSize = 19.dp)
                        Column(Modifier.weight(1f)) {
                            Text(localizeLabel("Avoid tolls"), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                            Text(kt("Skip toll roads and vignette sections", "Vyhne se placeným úsekům a mýtu"), fontSize = 12.sp, color = secondaryText)
                        }
                        M3ExpressiveSwitch(s.avoidTolls) { s.avoidTolls = it; model.reloadRoutes() }
                    }
                }
                Surface(
                    onClick = { s.avoidHighways = !s.avoidHighways; model.reloadRoutes() },
                    shape = RoundedCornerShape(20.dp),
                    color = interfaceSurface,
                    border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        M3IconBadge(Icons.Filled.DirectionsCar, 0x2563EB, size = 38.dp, iconSize = 19.dp)
                        Column(Modifier.weight(1f)) {
                            Text(kt(if (Fmt.yards) "Avoid motorways" else "Avoid highways", "Vyhnout se dálnicím"), fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                            Text(kt("Prefer regional and scenic roads", "Upřednostní okresní a klidnější silnice"), fontSize = 12.sp, color = secondaryText)
                        }
                        M3ExpressiveSwitch(s.avoidHighways) { s.avoidHighways = it; model.reloadRoutes() }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlannerEngineButton(model: AppModel, plan: DirectionsState) {
    val chosen = plan.engineOverride ?: AppSettings.routeEngine(plan.mode)
    val expressive = isM3Expressive()
    if (!expressive) {
        PlannerMenu(Icons.Filled.Route, kt("Routing engine", "Routovací engine")) { close ->
            for (engine in RouteEngine.entries) {
                val reason = when {
                    engine == RouteEngine.GOOGLE && AppSettings.noGoogle -> kt("Google is disabled", "Google je vypnutý")
                    engine == RouteEngine.MAPBOX && AppSettings.activeMapboxToken == null ->
                        kt("Mapbox token required", "Je potřeba token Mapboxu")
                    else -> null
                }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(if (engine == RouteEngine.AUTO) kt("Automatic", "Automaticky") else engine.label)
                            if (reason != null) Text(reason, fontSize = KType.caption, color = secondaryText)
                        }
                    },
                    trailingIcon = if (chosen == engine) ({ Icon(Icons.Filled.Check, null, tint = interfaceAccentText) }) else null,
                    enabled = reason == null,
                    onClick = { close(); model.selectPlannerEngine(engine) },
                )
            }
        }
        return
    }
    var open by remember { mutableStateOf(false) }
    Surface(
        onClick = { open = true },
        shape = CircleShape,
        color = if (plan.engineOverride != null) MaterialTheme.colorScheme.primaryContainer else interfaceSurface,
        border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Route,
                kt("Routing engine", "Routovací engine"),
                tint = if (plan.engineOverride != null) MaterialTheme.colorScheme.onPrimaryContainer else primaryText,
                modifier = Modifier.size(19.dp),
            )
        }
    }
    if (open) {
        ModalBottomSheet(
            onDismissRequest = { open = false },
            containerColor = interfaceSheet,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(kt("Routing engine", "Routovací engine"), fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText, modifier = Modifier.padding(bottom = 4.dp))
                for (engine in RouteEngine.entries) {
                    val reason = when {
                        engine == RouteEngine.GOOGLE && AppSettings.noGoogle -> kt("Google is disabled", "Google je vypnutý")
                        engine == RouteEngine.MAPBOX && AppSettings.activeMapboxToken == null ->
                            kt("Mapbox token required", "Je potřeba token Mapboxu")
                        else -> null
                    }
                    val selected = chosen == engine
                    Surface(
                        onClick = {
                            if (reason == null) {
                                open = false
                                model.selectPlannerEngine(engine)
                            }
                        },
                        enabled = reason == null,
                        shape = RoundedCornerShape(20.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f) else interfaceSurface,
                        border = BorderStroke(if (selected) 1.5.dp else 0.85.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            M3IconBadge(Icons.Filled.Route, if (selected) 0x2563EB else 0x526780, size = 36.dp, iconSize = 18.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (engine == RouteEngine.AUTO) kt("Automatic", "Automaticky") else engine.label,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else primaryText,
                                )
                                if (reason != null) {
                                    Text(reason, fontSize = KType.caption, color = secondaryText)
                                }
                            }
                            if (selected) {
                                Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoButton(model: AppModel, pending: Boolean = false) {
    val style = AppSettings.directionsCardStyle
    val tokens = preRouteTokens(style)
    val shape = RoundedCornerShape(tokens.buttonCorner)
    Button(
        onClick = model::startNavigation,
        modifier = Modifier.fillMaxWidth().heightIn(min = tokens.buttonHeight),
        enabled = !pending,
        shape = shape,
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (style == DirectionsCardStyle.CLEAN_VELA || style == DirectionsCardStyle.IMMERSIVE_GLASS) 4.dp else 0.dp,
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = interfaceAccent,
            contentColor = interfaceOnAccent,
            disabledContainerColor = interfaceChip,
            disabledContentColor = primaryText,
        ),
    ) {
        if (pending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = interfaceAccentText)
        else Icon(Icons.Filled.Navigation, null, modifier = Modifier.size(if (tokens.dense) 20.dp else 23.dp))
        Spacer(Modifier.width(9.dp))
        Text(
            if (pending) kt("Starting navigation…", "Spouštím navigaci…") else kt("Go", "Spustit"),
            fontSize = when (style) {
                DirectionsCardStyle.CLASSIC -> 22.sp
                DirectionsCardStyle.COMPACT_BAR -> 17.sp
                else -> 19.sp
            },
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun ClosingLine(d: DirectionsState) {
    val w = closingWarning(d) ?: return
    val dark = LocalDark.current
    val red = if (dark) Vela.closedDark else Vela.closed
    Row(Modifier.height(22.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Schedule, null, tint = red, modifier = Modifier.size(20.dp))
        Text(if (w.before) "Closes at ${w.closes}, before you arrive" else "Closes at ${w.closes}, just after you arrive",
            fontSize = 17.sp, fontWeight = FontWeight.Bold, color = red, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun routeSourceLabel(source: String): String? = when (source.lowercase()) {
    "mapbox" -> "Mapbox"
    "google" -> "Google Maps"
    "osm" -> "OSM"
    else -> null
}

/** One route to choose: the road it uses, how its traffic is, and its time, big. */
@Composable
private fun RouteCard(r: Route, on: Boolean, toll: Boolean? = null, comparison: Double? = null, showSource: Boolean = false, pick: () -> Unit) {
    val dark = LocalDark.current
    val style = AppSettings.directionsCardStyle
    val tokens = preRouteTokens(style)
    val soft = tokens.softSelection
    val fg = when {
        on && !soft -> interfaceOnAccent
        on && soft -> interfaceAccentText
        else -> primaryText
    }
    val tone by androidx.compose.animation.animateColorAsState(
        when {
            on && soft -> interfaceAccent.copy(alpha = if (style == DirectionsCardStyle.IMMERSIVE_GLASS) 0.22f else 0.13f)
            on -> interfaceAccent
            style == DirectionsCardStyle.CLEAN_VELA || style == DirectionsCardStyle.SPLIT_DASHBOARD -> interfaceSurface
            else -> interfaceChip
        },
        label = "route selection",
    )
    val border = when {
        on && soft -> BorderStroke(1.5.dp, interfaceAccent)
        tokens.cardBorderAlpha > 0f -> BorderStroke(
            1.dp,
            if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.28f) else secondaryText.copy(alpha = tokens.cardBorderAlpha),
        )
        else -> null
    }
    val provider = if (showSource) routeSourceLabel(r.source) else null
    Surface(
        onClick = pick,
        shape = RoundedCornerShape(tokens.cardCorner),
        color = tone,
        border = border,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (tokens.dense) 52.dp else 60.dp)
                .padding(horizontal = if (tokens.dense) 12.dp else 16.dp, vertical = if (tokens.dense) 7.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        r.summary?.let { kt("via $it", "přes $it") } ?: Fmt.distance(r.distanceMeters),
                        fontSize = if (tokens.dense) 16.sp else 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (on && soft) primaryText else fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (provider != null) {
                        Text(
                            provider,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (on && !soft) fg else interfaceAccentText,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (on && !soft) fg.copy(alpha = 0.16f) else interfaceAccent.copy(alpha = 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                if (r.mode == TravelMode.DRIVE && r.trafficSeconds != null) {
                    Text(
                        if (r.delayLevel == 0) kt("Traffic is light", "Provoz je plynulý")
                        else kt("${Fmt.duration(r.durationSeconds - r.typicalSeconds)} slower than usual", "+${Fmt.duration(r.durationSeconds - r.typicalSeconds)} zdržení"),
                        fontSize = if (tokens.dense) 13.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on && !soft) fg else delayColor(r, dark),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        if (r.summary == null) kt("Arrive ${Fmt.arrival(r.durationSeconds)}", "Příjezd v ${Fmt.arrival(r.durationSeconds)}")
                        else Fmt.distance(r.distanceMeters),
                        fontSize = if (tokens.dense) 13.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on && !soft) fg.copy(alpha = 0.85f) else secondaryText,
                        maxLines = 1,
                    )
                }
                if (toll != null) {
                    val difference = comparison?.takeIf { it >= 30.0 }?.let { " · +${Fmt.duration(it)}" }.orEmpty()
                    Text(
                        (if (toll) kt("Tolls", "S mýtem") else kt("No tolls", "Bez mýta")) + difference,
                        fontSize = KType.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on && !soft) fg else secondaryText,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    Fmt.duration(r.durationSeconds),
                    fontSize = if (tokens.dense) 20.sp else 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = fg,
                    maxLines = 1,
                    lineHeight = 25.sp,
                )
                Text(
                    kt("arrive ${Fmt.arrival(r.durationSeconds)}", "příjezd v ${Fmt.arrival(r.durationSeconds)}"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on && !soft) fg.copy(alpha = 0.82f) else secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CompactGoPill(model: AppModel, starting: Boolean) {
    Surface(
        onClick = { if (!starting) model.startNavigation() },
        shape = CircleShape,
        color = interfaceAccent,
        shadowElevation = 3.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (starting) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = interfaceOnAccent)
            } else {
                Icon(Icons.Filled.Navigation, null, Modifier.size(17.dp), tint = interfaceOnAccent)
            }
            Text(
                if (starting) kt("Starting…", "Spouštím…") else kt("Start", "Jet"),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = interfaceOnAccent,
            )
        }
    }
}

@Composable
private fun PreRouteMetricBox(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = interfaceSurface,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, fontSize = 11.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Trailing circular "X" that dismisses the smart entrance and replans to the raw destination pin. */
@Composable
private fun SmartEntranceDismissButton(model: AppModel) {
    val dark = LocalDark.current
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(interfaceAccent.copy(alpha = if (dark) 0.22f else 0.16f))
            .clickable { model.dismissSmartEntrance() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Close,
            kt("Navigate to original destination", "Navigovat normálně na cíl"),
            tint = primaryText,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun TripHeader(model: AppModel) {
    val d = model.directions ?: return
    val dark = LocalDark.current
    val ctx = LocalContext.current
    val cardStyle = AppSettings.directionsCardStyle
    val compact = AppSettings.directionsCompactHeader || cardStyle == DirectionsCardStyle.COMPACT_BAR
    val fullStart = AppSettings.directionsFullWidthStart && cardStyle != DirectionsCardStyle.COMPACT_BAR
    val canStart = !d.transit && !d.waitingForLocation && (d.route != null || d.startRequested)

    Column(
        Modifier
            .padding(horizontal = if (cardStyle == DirectionsCardStyle.CLEAN_VELA) 16.dp else 18.dp)
            .padding(bottom = if (compact) 6.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
    ) {
        if (canStart && fullStart && cardStyle == DirectionsCardStyle.CLASSIC) GoButton(model, d.startRequested)
        if (d.transit) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(localizeLabel("Public transport"), color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.headline)
                    val trip = d.pickedTrip
                    Text(if (trip == null) d.destination.name else listOfNotNull(Fmt.duration(trip.durationSeconds), trip.arrive?.let { Fmt.time(Date(it)) }).joinToString(" · "),
                        color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (d.pickedTrip != null) IconButton(model::showWholeTransitTrip) { Icon(Icons.Filled.Map, "Show trip on map", tint = interfaceAccentText) }
                if (model.detent == SheetDetent.FULL) IconButton({ model.detent = SheetDetent.HALF }) {
                    Icon(Icons.Filled.ExpandMore, "Half height")
                } else IconButton({ model.detent = SheetDetent.FULL }) {
                    Icon(Icons.Filled.ExpandLess, "Expand connections")
                }
            }
            ModeTabs(model, d)
            return
        }
        val r = d.route
        // Smart entrance: 5 clean states (searching, driving hit, walking hit, miss notice, opt-in offer).
        if (d.mode == TravelMode.DRIVE || d.mode == TravelMode.WALK) {
            when {
                d.smartEntranceSearching -> Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = interfaceAccent.copy(alpha = if (dark) 0.16f else 0.11f),
                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = interfaceAccentText)
                        Text(
                            kt("Finding smart entrance…", "Hledám chytrý vjezd…"),
                            fontSize = KType.caption,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        SmartEntranceDismissButton(model)
                    }
                }
                d.mode == TravelMode.DRIVE && d.drivingEntrance != null -> {
                    val entrance = d.drivingEntrance
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = interfaceAccent.copy(alpha = if (dark) 0.16f else 0.11f),
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.LocalParking, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                            Text(
                                kt("Smart entrance: ${entrance.reason ?: entrance.label}", "Chytrý vjezd: ${entrance.reason ?: entrance.label}"),
                                fontSize = KType.caption,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            SmartEntranceDismissButton(model)
                        }
                    }
                }
                d.mode == TravelMode.WALK && d.walkingEntrance != null -> Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = interfaceAccent.copy(alpha = if (dark) 0.16f else 0.11f),
                    border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.DoorFront, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                        Text(
                            kt("Smart entrance: building door", "Chytrý vstup: vchod do budovy"),
                            fontSize = KType.caption,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        SmartEntranceDismissButton(model)
                    }
                }
                d.smartEntranceNotFound -> Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f),
                    border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.08f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            kt("No better entrance found · standard route", "Lepší vjezd nenalezen · standardní trasa"),
                            fontSize = KType.caption,
                            fontWeight = FontWeight.SemiBold,
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.14f))
                                .clickable { model.clearSmartEntranceNotice() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Close, kt("Dismiss notice", "Skrýt upozornění"), tint = secondaryText, modifier = Modifier.size(15.dp))
                        }
                    }
                }
                AppSettings.directionsShowSmartParking && !d.reversed && r != null &&
                    d.destination.category?.equals("Address", ignoreCase = true) != true &&
                    (d.mode == TravelMode.DRIVE || (d.mode == TravelMode.WALK && d.destination.source in setOf("osm", "mapbox", "google"))) -> {
                    Surface(
                        onClick = model::activateSmartEntrance,
                        shape = CircleShape,
                        color = interfaceAccent.copy(alpha = if (dark) 0.15f else 0.10f),
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                if (d.mode == TravelMode.DRIVE) Icons.Filled.LocalParking else Icons.Filled.DoorFront,
                                null, tint = interfaceAccentText, modifier = Modifier.size(14.dp),
                            )
                            Text(
                                if (d.mode == TravelMode.DRIVE) kt("Find Smart Parking", "Najít chytrý vjezd")
                                else kt("Find building entrance", "Najít vchod"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = interfaceAccentText,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        fun routeClockText(route: Route): String = when {
            d.roadTimeMillis != null && d.roadArriveBy -> {
                val depMs = (d.roadTimeMillis - (route.durationSeconds * 1000).toLong()).coerceAtLeast(System.currentTimeMillis())
                kt("depart ${Fmt.time(Date(depMs))}", "odjezd v ${Fmt.time(Date(depMs))}")
            }
            d.roadTimeMillis != null -> {
                val arrMs = d.roadTimeMillis + (route.durationSeconds * 1000).toLong()
                kt("arrive ${Fmt.time(Date(arrMs))}", "příjezd v ${Fmt.time(Date(arrMs))}")
            }
            else -> kt("arrive ${Fmt.arrival(route.durationSeconds)}", "příjezd v ${Fmt.arrival(route.durationSeconds)}")
        }
        fun routeTrafficLabel(route: Route): String? = when {
            route.trafficSeconds == null -> null
            route.delayLevel == 0 -> kt("Light traffic", "Plynulý provoz")
            else -> "+${Fmt.duration((route.durationSeconds - route.typicalSeconds).coerceAtLeast(0.0))}"
        }

        if (r != null && cardStyle == DirectionsCardStyle.IMMERSIVE_GLASS) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = interfaceAccent.copy(alpha = if (dark) 0.18f else 0.12f),
                border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 10.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            Fmt.duration(r.durationSeconds),
                            fontSize = if (compact) 30.sp else 36.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = delayColor(r, dark),
                            maxLines = 1,
                        )
                        val meta = buildList {
                            add(Fmt.distance(r.distanceMeters))
                            if (AppSettings.directionsShowEtaClock) add(routeClockText(r))
                        }.joinToString(" · ")
                        Text(meta, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (AppSettings.directionsShowRouteSummary && !r.summary.isNullOrBlank()) {
                            Text(kt("via ${r.summary}", "přes ${r.summary}"), fontSize = 12.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (!fullStart && canStart) {
                        CompactGoPill(model, d.startRequested)
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            RouteOptionsButton(model)
                            PlannerEngineButton(model, d)
                        }
                    }
                }
            }
        } else if (r != null && cardStyle == DirectionsCardStyle.SPLIT_DASHBOARD) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PreRouteMetricBox(kt("Duration", "Čas"), Fmt.duration(r.durationSeconds), delayColor(r, dark), Modifier.weight(1f))
                PreRouteMetricBox(kt("Distance", "Vzdálenost"), Fmt.distance(r.distanceMeters), primaryText, Modifier.weight(1f))
                if (AppSettings.directionsShowEtaClock) {
                    val clockShort = when {
                        d.roadTimeMillis != null && d.roadArriveBy -> Fmt.time(Date((d.roadTimeMillis - (r.durationSeconds * 1000).toLong()).coerceAtLeast(System.currentTimeMillis())))
                        d.roadTimeMillis != null -> Fmt.time(Date(d.roadTimeMillis + (r.durationSeconds * 1000).toLong()))
                        else -> Fmt.arrival(r.durationSeconds)
                    }
                    PreRouteMetricBox(if (d.roadArriveBy) kt("Depart", "Odjezd") else kt("Arrival", "Příjezd"), clockShort, primaryText, Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (AppSettings.directionsShowTrafficPill) {
                        routeTrafficLabel(r)?.let { label ->
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = delayColor(r, dark),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(delayColor(r, dark).copy(alpha = 0.14f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                    if (AppSettings.directionsShowRouteSummary && !r.summary.isNullOrBlank()) {
                        Text(kt("via ${r.summary}", "přes ${r.summary}"), fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!fullStart && canStart) CompactGoPill(model, d.startRequested)
                else {
                    RouteOptionsButton(model)
                    PlannerEngineButton(model, d)
                }
            }
        } else if (r != null && cardStyle == DirectionsCardStyle.CLEAN_VELA) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            Fmt.duration(r.durationSeconds),
                            fontSize = if (compact) 30.sp else 36.sp,
                            fontWeight = FontWeight.Black,
                            color = primaryText,
                            maxLines = 1,
                            lineHeight = if (compact) 34.sp else 40.sp,
                        )
                        Text(
                            Fmt.distance(r.distanceMeters),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = secondaryText,
                            maxLines = 1,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (AppSettings.directionsShowEtaClock) {
                            Text(
                                routeClockText(r),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = interfaceAccentText,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(interfaceAccent.copy(alpha = 0.13f))
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                                maxLines = 1,
                            )
                        }
                        if (AppSettings.directionsShowTrafficPill) {
                            routeTrafficLabel(r)?.let { label ->
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = delayColor(r, dark),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(delayColor(r, dark).copy(alpha = 0.13f))
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                        if (AppSettings.directionsShowRouteSummary && !r.summary.isNullOrBlank()) {
                            Text(r.summary!!, fontSize = 12.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (!fullStart && canStart) CompactGoPill(model, d.startRequested)
                else Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    RouteOptionsButton(model)
                    PlannerEngineButton(model, d)
                }
            }
        } else if (r != null && cardStyle == DirectionsCardStyle.COMPACT_BAR) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(interfaceSurface)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(Fmt.duration(r.durationSeconds), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = delayColor(r, dark), maxLines = 1)
                        if (AppSettings.directionsShowTrafficPill && r.trafficSeconds != null && r.delayLevel > 0) {
                            Text(
                                "+${Fmt.duration((r.durationSeconds - r.typicalSeconds).coerceAtLeast(0.0))}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = delayColor(r, dark),
                                modifier = Modifier.clip(CircleShape).background(delayColor(r, dark).copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    val sub = buildList {
                        add(Fmt.distance(r.distanceMeters))
                        if (AppSettings.directionsShowEtaClock) add(routeClockText(r))
                        if (AppSettings.directionsShowRouteSummary && !r.summary.isNullOrBlank()) add(r.summary!!)
                    }.joinToString(" · ")
                    Text(sub, fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canStart) CompactGoPill(model, d.startRequested)
            }
        } else {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.weight(1f)) {
                    when {
                        d.missingOrigin -> Column {
                            Text(localizeLabel("Choose where to start"), color = primaryText, fontWeight = FontWeight.Bold)
                            TextButton({ model.pickingOrigin = true }) { Text(localizeLabel("Set starting point")) }
                        }
                        d.waitingForLocation -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(when {
                                model.location.denied -> AppModel.LOCATION_OFF_TEXT
                                model.location.systemOff -> "Turn on Location to start from where you are."
                                model.location.reducedAccuracy -> kt("Allow precise location to start navigation.", "Pro navigaci povol přesnou polohu.")
                                else -> kt("Waiting for your location…", "Čekám na aktuální polohu…")
                            }, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText)
                            if (model.location.denied || model.location.systemOff || model.location.reducedAccuracy)
                                TextButton({ LocationService.openSettings(ctx) }) { Text(localizeLabel("Location settings")) }
                            else if (d.startRequested) TextButton(model::startNavigation) {
                                Text(kt("Refresh position", "Zkusit načíst polohu znovu"))
                            }
                        }
                        r != null -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                Fmt.duration(r.durationSeconds),
                                fontSize = if (compact) 34.sp else 44.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = delayColor(r, dark),
                                maxLines = 1,
                                lineHeight = if (compact) 38.sp else 48.sp,
                            )
                            val timeText = buildList {
                                add(Fmt.distance(r.distanceMeters))
                                if (AppSettings.directionsShowEtaClock) add(routeClockText(r))
                            }.joinToString(" · ")
                            Text(timeText, fontSize = if (compact) 15.sp else 17.sp,
                                fontWeight = FontWeight.Medium, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (AppSettings.directionsShowTrafficPill || AppSettings.directionsShowRouteSummary) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (AppSettings.directionsShowRouteSummary && !r.summary.isNullOrBlank()) {
                                        Text(kt("via ${r.summary}", "přes ${r.summary}"), fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (AppSettings.directionsShowTrafficPill) {
                                        routeTrafficLabel(r)?.let { label ->
                                            Text(
                                                label,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = delayColor(r, dark),
                                                modifier = Modifier.clip(CircleShape).background(delayColor(r, dark).copy(alpha = 0.13f)).padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        d.mode in d.loading -> Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp, color = interfaceAccent)
                            Text(localizeLabel("Finding routes…"), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                        }
                        else -> Column(Modifier.heightIn(min = 52.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(d.errors[d.mode] ?: kt("No route found.", "Trasa nebyla nalezena."), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                            if (model.location.denied) PillButton(kt("Open Settings", "Otevřít nastavení"), Icons.Filled.MyLocation, filled = true) { LocationService.openSettings(ctx) }
                            else if (d.errors[d.mode] != null) PillButton(kt("Try again", "Zkusit znovu"), Icons.Filled.Refresh) { model.reloadRoutes() }
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (!d.transit) {
                    if (!fullStart && canStart) CompactGoPill(model, d.startRequested)
                    else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RouteOptionsButton(model)
                        PlannerEngineButton(model, d)
                    }
                }
            }
        }
        if (r != null && !d.transit && ((!fullStart && canStart) || cardStyle == DirectionsCardStyle.COMPACT_BAR) &&
            (cardStyle != DirectionsCardStyle.COMPACT_BAR || model.detent != SheetDetent.PEEK)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RouteOptionsButton(model)
                PlannerEngineButton(model, d)
            }
        }
        if (canStart && fullStart && cardStyle != DirectionsCardStyle.CLASSIC) {
            GoButton(model, d.startRequested)
        }
        if (AppSettings.directionsShowModeTabs && (cardStyle != DirectionsCardStyle.COMPACT_BAR || model.detent != SheetDetent.PEEK)) {
            ModeTabs(model, d)
        }
        if (!d.transit && d.mode == TravelMode.DRIVE && AppSettings.directionsShowTimePicker) {
            RoadTimeStrip(model, d)
        }
        if (!d.transit && d.mode == TravelMode.DRIVE && AppSettings.showVehicleProfileStrip) {
            VehicleProfileQuickStrip(model, d)
        }
    }
}

@Composable
private fun RoadTimeStrip(model: AppModel, d: DirectionsState) {
    val ctx = LocalContext.current
    val kind = if (d.roadTimeMillis == null) 0 else if (d.roadArriveBy) 2 else 1
    val whenAt = d.roadTimeMillis ?: System.currentTimeMillis()
    // The time is asked for in the M3 sheet, not in the system's old dialog.
    var pickingKind by remember { mutableStateOf<Int?>(null) }
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val options = listOf(
            0 to kt("Now", "Teď"),
            1 to kt("Depart", "Odjezd v"),
            2 to kt("Arrive", "Příjezd v"),
        )
        options.forEach { (i, label) ->
            val active = kind == i
            Surface(
                onClick = {
                    if (i == 0) model.setRoadTime(0, System.currentTimeMillis())
                    else pickingKind = i
                },
                shape = CircleShape,
                color = if (active) interfaceAccent.copy(alpha = 0.16f) else interfaceSurface,
                border = if (active) BorderStroke(1.dp, interfaceAccent) else null,
            ) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (i == 0) Icon(Icons.Filled.Schedule, null, Modifier.size(13.dp), tint = if (active) interfaceAccentText else secondaryText)
                    Text(
                        if (active && i > 0) "$label ${Fmt.time(Date(whenAt))}" else label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) interfaceAccentText else secondaryText,
                    )
                }
            }
        }
    }
    pickingKind?.let { chosen ->
        RoadTimeSheet(whenAt, onDismiss = { pickingKind = null }) { picked -> model.setRoadTime(chosen, picked) }
    }
}

/** The M3 sheet that asks for a time of day. A time already past today means the same time tomorrow. */
@Composable
private fun RoadTimeSheet(whenAt: Long, onDismiss: () -> Unit, onPicked: (Long) -> Unit) {
    val cal = Calendar.getInstance().apply { timeInMillis = whenAt }
    KiteTimeSheet(initialMinuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE), onDismiss = onDismiss) { hour, minute ->
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis < System.currentTimeMillis() - 60_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
        onPicked(cal.timeInMillis)
    }
}

@Composable
private fun VehicleProfileQuickStrip(model: AppModel, d: DirectionsState) {
    val s = AppSettings
    var showVignettes by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VehicleProfile.entries.forEach { profile ->
                val selected = s.vehicleProfile == profile
                val icon = when (profile) {
                    VehicleProfile.CAR_VIGNETTE -> Icons.Filled.DirectionsCar
                    VehicleProfile.CAR_NO_HIGHWAYS -> Icons.Filled.AltRoute
                    VehicleProfile.CAR_NO_TOLLS -> Icons.Filled.MoneyOff
                    VehicleProfile.VAN -> Icons.Filled.LocalShipping
                    VehicleProfile.MOTORCYCLE -> Icons.Filled.TwoWheeler
                }
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(if (selected) interfaceAccent else interfaceChip)
                        .tap { model.selectVehicleProfile(profile) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = if (selected) interfaceOnAccent else primaryText, modifier = Modifier.size(15.dp))
                    Text(
                        kt(profile.shortEn, profile.shortCs),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) interfaceOnAccent else primaryText,
                        maxLines = 1,
                    )
                }
            }
            val ownedFlags = s.ownedVignettes
                .mapNotNull { CountryTollCatalog.byCode(it) }
                .take(3)
                .joinToString("") { it.flag }
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(interfaceChip)
                    .tap { showVignettes = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Toll, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                Text(
                    if (ownedFlags.isNotEmpty()) "${kt("Vignettes", "Známky")} $ownedFlags" else kt("Vignettes", "Známky"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                )
            }
        }
        if (d.missingVignettes.isNotEmpty() && s.vehicleProfile != VehicleProfile.CAR_NO_HIGHWAYS && s.vehicleProfile != VehicleProfile.CAR_NO_TOLLS) {
            val list = d.missingVignettes.joinToString(", ") { "${it.flag} ${it.code}" }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF59E0B).copy(alpha = 0.16f))
                    .tap { showVignettes = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Toll, null, tint = Color(0xFFF59E0B), modifier = Modifier.size(16.dp))
                Text(
                    kt("No vignette for $list → avoiding tolls (tap to edit)", "Bez známky pro $list → vyhýbám se mýtu (upravit)"),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (showVignettes) {
        VehicleVignetteSheet(model) { showVignettes = false }
    }
}

@Composable
fun VignetteCountryPicker(
    owned: Set<String>,
    onToggle: (String) -> Unit,
    onAdd: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val reveal = remember { BringIntoViewRequester() }
    val focus = LocalFocusManager.current
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(searching, query) {
        if (searching) {
            kotlinx.coroutines.delay(240)
            reveal.bringIntoView()
        }
    }
    val featuredCodes = remember { CountryTollCatalog.featured.mapTo(HashSet()) { it.code } }
    val extraOwned = remember(owned) {
        owned.filter { it !in featuredCodes }.mapNotNull { CountryTollCatalog.byCode(it) }
    }
    val visibleChips = remember(extraOwned) { CountryTollCatalog.featured + extraOwned }
    val suggestions = remember(query, owned) {
        if (query.isBlank()) emptyList() else CountryTollCatalog.search(query, excludeCodes = owned).take(4)
    }

    Column(Modifier.bringIntoViewRequester(reveal), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!searching) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            visibleChips.forEach { country ->
                val isOwned = country.code in owned
                FilterChip(
                    selected = isOwned,
                    onClick = { onToggle(country.code) },
                    label = { Text("${country.flag} ${kt(country.en, country.cs)}", fontSize = 13.sp) },
                )
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(interfaceChip)
                .border(1.dp, if (searching) interfaceAccent else Color.Transparent, RoundedCornerShape(24.dp))
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        kt("Search countries", "Vyhledat stát"),
                        color = secondaryText,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = primaryText, fontSize = 14.sp),
                    cursorBrush = SolidColor(interfaceAccent),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { searching = it.isFocused },
                )
            }
            if (searching || query.isNotEmpty()) {
                Icon(
                    Icons.Filled.Close,
                    kt("Clear search", "Vymazat hledání"),
                    tint = secondaryText,
                    modifier = Modifier.size(22.dp).tap { query = ""; focus.clearFocus() },
                )
            }
        }
        if (query.isNotBlank()) {
            if (suggestions.isEmpty()) {
                Text(
                    kt("No matching country to add", "Žádný odpovídající stát k přidání"),
                    fontSize = 12.sp,
                    color = secondaryText,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(interfaceChip),
                ) {
                    suggestions.forEachIndexed { idx, entry ->
                        if (idx > 0) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = secondaryText.copy(alpha = 0.14f))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .tap {
                                    onAdd(entry.code)
                                    focus.clearFocus()
                                    query = ""
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(entry.flag, fontSize = 16.sp)
                            Text(
                                kt(entry.en, entry.cs),
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(entry.code, color = secondaryText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Filled.AddCircleOutline, kt("Add country", "Přidat stát"), tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VehicleVignetteSheet(model: AppModel, onDismiss: () -> Unit) {
    val s = AppSettings
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = interfaceSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(kt("Vehicle & country vignettes", "Vozidlo a dálniční známky"),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = primaryText)
                Text(kt("Driving profile", "Profil vozidla"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    VehicleProfile.entries.forEach { profile ->
                        FilterChip(
                            selected = s.vehicleProfile == profile,
                            onClick = { model.selectVehicleProfile(profile) },
                            label = { Text(kt(profile.en, profile.cs), fontSize = 13.sp) },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(kt("Auto tolls by country", "Automaticky podle států"), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = primaryText, modifier = Modifier.weight(1f))
                    Switch(checked = s.autoCountryVignette, onCheckedChange = {
                        s.autoCountryVignette = it
                        if (model.directions != null) model.reloadRoutes()
                    })
                }
                if (s.autoCountryVignette) {
                    Text(
                        kt("Tap countries where you have a vignette or want to allow tolls:", "Vyberte státy, kde máte známku nebo chcete jet po placených úsecích:"),
                        fontSize = 12.sp,
                        color = secondaryText,
                    )
                    VignetteCountryPicker(
                        owned = s.ownedVignettes,
                        onToggle = { code -> model.toggleVignette(code) },
                        onAdd = { code -> if (code !in s.ownedVignettes) model.toggleVignette(code) },
                    )
                }
            }
        Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 52.dp)) {
            Text(localizeLabel("Done"))
        }
    }
}

fun modeIcon(m: TravelMode): ImageVector = when (m) {
    TravelMode.DRIVE -> Icons.Filled.DirectionsCar
    TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
    TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
}

@Composable
fun ModeTabs(model: AppModel, state: DirectionsState) {
    if (AppSettings.directionsCardStyle == DirectionsCardStyle.MATERIAL3) {
        val selectedIndex = if (state.transit) 3 else TravelMode.entries.indexOf(state.mode).coerceAtLeast(0)
        val items = listOf(
            M3BlobItem(
                icon = modeIcon(TravelMode.DRIVE),
                label = state.routes[TravelMode.DRIVE]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) } ?: "–",
                loading = TravelMode.DRIVE in state.loading,
            ),
            M3BlobItem(
                icon = modeIcon(TravelMode.BIKE),
                label = state.routes[TravelMode.BIKE]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) } ?: "–",
                loading = TravelMode.BIKE in state.loading,
            ),
            M3BlobItem(
                icon = modeIcon(TravelMode.WALK),
                label = state.routes[TravelMode.WALK]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) } ?: "–",
                loading = TravelMode.WALK in state.loading,
            ),
            M3BlobItem(
                icon = Icons.Filled.Tram,
                label = (state.pickedTrip ?: state.trips?.firstOrNull())?.let { Fmt.shortDuration(it.durationSeconds) } ?: "–",
                loading = state.transit && state.trips == null && !state.waitingForLocation && !state.missingOrigin,
            ),
        )
        M3BlobModeBar(items = items, selectedIndex = selectedIndex, height = 48.dp) { idx ->
            when (idx) {
                0 -> model.setMode(TravelMode.DRIVE)
                1 -> model.setMode(TravelMode.BIKE)
                2 -> model.setMode(TravelMode.WALK)
                else -> model.showTransit()
            }
        }
        return
    }
    // Four equal tiles, always all in view, so the right one is easy to hit.
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TravelMode.entries.forEach { m ->
            ModeTile(modeIcon(m), !state.transit && m == state.mode, m in state.loading,
                state.routes[m]?.firstOrNull()?.let { Fmt.shortDuration(it.durationSeconds) }) { model.setMode(m) }
        }
        ModeTile(Icons.Filled.Tram, state.transit, state.transit && state.trips == null && !state.waitingForLocation && !state.missingOrigin,
            // The same trip the header shows (the picked one, else the first), so the two never disagree.
            (state.pickedTrip ?: state.trips?.firstOrNull())?.let { Fmt.shortDuration(it.durationSeconds) }) { model.showTransit() }
    }
}

@Composable
private fun RowScope.ModeTile(icon: ImageVector, on: Boolean, loading: Boolean, time: String?, onClick: () -> Unit) {
    val style = AppSettings.directionsCardStyle
    val tokens = preRouteTokens(style)
    val motion = tween<Color>(if (AppSettings.reducedMotion) 0 else 180, easing = FastOutSlowInEasing)
    when (style) {
        DirectionsCardStyle.MATERIAL3, DirectionsCardStyle.CLEAN_VELA, DirectionsCardStyle.COMPACT_BAR -> {
            val pillBg by androidx.compose.animation.animateColorAsState(
                if (on) interfaceAccent.copy(alpha = 0.16f) else interfaceSurface, motion, label = "modePillBg",
            )
            val fg by androidx.compose.animation.animateColorAsState(
                if (on) interfaceAccentText else primaryText.copy(alpha = 0.78f), motion, label = "modePillFg",
            )
            val borderCol by androidx.compose.animation.animateColorAsState(
                if (on) interfaceAccent else secondaryText.copy(alpha = 0.24f), motion, label = "modePillBorder",
            )
            Surface(
                onClick = onClick,
                shape = CircleShape,
                color = pillBg,
                border = BorderStroke(if (on) 1.3.dp else 1.dp, borderCol),
                modifier = Modifier.weight(1f).height(if (tokens.dense) 40.dp else 44.dp),
            ) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(if (tokens.dense) 16.dp else 18.dp))
                    if (loading) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = fg)
                    else Text(time ?: "–", fontSize = if (tokens.dense) 12.sp else 13.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
                }
            }
        }
        DirectionsCardStyle.SPLIT_DASHBOARD -> {
            val fg by androidx.compose.animation.animateColorAsState(if (on) interfaceOnAccent else primaryText, motion, label = "splitFg")
            val bg by androidx.compose.animation.animateColorAsState(if (on) interfaceAccent else interfaceSurface, motion, label = "splitBg")
            val bdr by androidx.compose.animation.animateColorAsState(if (on) interfaceAccent else secondaryText.copy(alpha = 0.18f), motion, label = "splitBdr")
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(14.dp),
                color = bg,
                border = BorderStroke(1.dp, bdr),
                modifier = Modifier.weight(1f).height(54.dp),
            ) {
                Column(
                    Modifier.fillMaxSize().padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
                    if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = fg)
                    else Text(time ?: "–", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
                }
            }
        }
        DirectionsCardStyle.INK, DirectionsCardStyle.AIR -> {
            val ink = style == DirectionsCardStyle.INK
            Surface(onClick = onClick, modifier = Modifier.weight(1f).height(56.dp),
                color = if (on && ink) interfaceAccent else if (on) interfaceTonal else interfaceSurface,
                contentColor = if (on && ink) interfaceOnAccent else if (on) interfaceAccentText else primaryText,
                shape = if (ink) RoundedCornerShape(10.dp) else CircleShape,
                border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) interfaceAccent else secondaryText.copy(alpha = .22f))) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(icon, null, modifier = Modifier.size(22.dp))
                    if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
                    else Text(time ?: "–", fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
                }
            }
        }
        DirectionsCardStyle.IMMERSIVE_GLASS -> {
            val fg by androidx.compose.animation.animateColorAsState(if (on) interfaceAccentText else primaryText, motion, label = "glassFg")
            val bg by androidx.compose.animation.animateColorAsState(if (on) interfaceAccent.copy(alpha = 0.22f) else interfaceSurface, motion, label = "glassBg")
            val bdr by androidx.compose.animation.animateColorAsState(if (on) interfaceAccent else interfaceAccent.copy(alpha = 0.22f), motion, label = "glassBdr")
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(18.dp),
                color = bg,
                border = BorderStroke(if (on) 1.5.dp else 1.dp, bdr),
                modifier = Modifier.weight(1f).height(54.dp),
            ) {
                Column(
                    Modifier.fillMaxSize().padding(vertical = 6.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(icon, null, tint = fg, modifier = Modifier.size(21.dp))
                    if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = fg)
                    else Text(time ?: "–", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = fg, maxLines = 1)
                }
            }
        }
        DirectionsCardStyle.CLASSIC -> {
            val fg = if (on) interfaceOnAccent else primaryText
            Column(
                Modifier.weight(1f).heightIn(min = 62.dp).clip(RoundedCornerShape(18.dp)).background(if (on) interfaceAccent else interfaceChip)
                    .tap(onClick),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Icon(icon, null, tint = fg, modifier = Modifier.size(24.dp))
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = fg)
                else Text(time ?: "–", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
            }
        }
    }
}

@Composable
private fun TripBody(model: AppModel, openTransit: (Int, String) -> Unit) {
    val d = model.directions ?: return
    val dark = LocalDark.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
        .padding(horizontal = 16.dp).padding(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val r = d.route
        when {
            d.transit -> TransitBody(model, d, openTransit)
            r != null -> {
                val cardStyle = AppSettings.directionsCardStyle
                val tokens = preRouteTokens(cardStyle)
                val cleanVela = cardStyle == DirectionsCardStyle.CLEAN_VELA || cardStyle == DirectionsCardStyle.COMPACT_BAR
                val cardCorner = tokens.cardCorner
                val cardBorder = if (tokens.cardBorderAlpha > 0f) BorderStroke(
                    1.dp,
                    if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.28f) else secondaryText.copy(alpha = tokens.cardBorderAlpha),
                ) else null
                val cardBg = if (cardStyle == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.08f) else interfaceSurface
                val actionShape = RoundedCornerShape(tokens.buttonCorner)
                ClosingLine(d)
                if (AppSettings.directionsShowAlternatives) {
                    val cards = routeCards(d)
                    val mixedSources = d.current.map { it.source.lowercase() }.distinct().size > 1
                    cards.forEach { candidate ->
                        RouteCard(
                            candidate,
                            candidate.id == r.id,
                            d.tollStatus[candidate.id],
                            candidate.durationSeconds - d.current.first().durationSeconds,
                            showSource = mixedSources,
                        ) {
                            model.selectRoute(d.current.indexOf(candidate))
                        }
                    }
                }
                if (r.mode == TravelMode.DRIVE) {
                    Surface(color = cardBg, shape = RoundedCornerShape(cardCorner), border = cardBorder, modifier = Modifier.amoledBorder(RoundedCornerShape(cardCorner))) {
                        Column(Modifier.fillMaxWidth().padding(if (tokens.dense) 11.dp else if (cleanVela) 12.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(if (cleanVela) 6.dp else 8.dp)) {
                            val best = d.current.minOfOrNull { it.durationSeconds } ?: r.durationSeconds
                            val fast = r.durationSeconds <= best + 30
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Filled.AltRoute, null, tint = interfaceAccentText)
                                Column {
                                    Text(if (fast) kt("Fastest route", "Nejrychlejší trasa") else kt("Alternative route", "Alternativní trasa"),
                                        fontWeight = FontWeight.Bold, color = primaryText)
                                    if (AppSettings.directionsShowRouteSummary) {
                                        r.summary?.let { Text(it, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    }
                                }
                            }
                            if (AppSettings.directionsShowTrafficPill && r.trafficSeconds != null) Text(if (r.delayLevel == 0) kt("Traffic is light", "Provoz je plynulý")
                                else "+${Fmt.duration((r.durationSeconds - r.typicalSeconds).coerceAtLeast(0.0))} · " + kt("Traffic", "Provoz"),
                                color = delayColor(r, dark), fontWeight = FontWeight.SemiBold)
                            RouteTolls(r)
                            RouteCharges(r)
                            RouteWazeSummary(r, onShow = { model.showSpot(it.location) }, onFound = { model.routeReports = it })
                            if (!cleanVela) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Icon(Icons.Filled.TouchApp, null, tint = secondaryText, modifier = Modifier.size(17.dp))
                                    Text(localizeLabel("Tap a road on the route to avoid it"), fontSize = KType.caption, color = secondaryText)
                                }
                            }
                        }
                    }
                    if (AppSettings.directionsShowArrivalInfo) ArrivalRows(model, d)
                    if (AppSettings.directionsShowLiveCams) RouteLiveCams(model, r)
                }
                // More than three routes is rare; the ones past the cards stay reachable here.
                if (AppSettings.directionsShowAlternatives && d.current.size > 3) {
                    val displayed = routeCards(d)
                    Column {
                        d.current.forEachIndexed { i, alt ->
                            if (alt !in displayed && alt.id != r.id) {
                                Row(Modifier.fillMaxWidth().tap { model.selectRoute(i) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.AutoMirrored.Filled.CallSplit, null, tint = secondaryText, modifier = Modifier.width(22.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("${Fmt.duration(alt.durationSeconds)} · ${Fmt.distance(alt.distanceMeters)}", fontSize = KType.subheadline,
                                            fontWeight = FontWeight.Medium, color = primaryText)
                                        alt.summary?.let { Text(kt("via $it", "přes $it"), fontSize = KType.caption, color = secondaryText) }
                                    }
                                    val diff = alt.durationSeconds - r.durationSeconds
                                    // Under half a minute apart would round to "+1 min": call it the same.
                                    Text(if (abs(diff) < 30) kt("Same time", "Stejný čas") else if (diff > 0) "+${Fmt.duration(diff)}" else "−${Fmt.duration(-diff)}",
                                        fontSize = KType.caption, color = secondaryText)
                                }
                            }
                        }
                    }
                }
                if (!cleanVela || AppSettings.routeWeather) {
                    Surface(color = cardBg, shape = RoundedCornerShape(cardCorner), border = cardBorder, modifier = Modifier.amoledBorder(RoundedCornerShape(cardCorner))) {
                        Column {
                            if (AppSettings.routeWeather) {
                                RouteWeatherCard(r)
                                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                            }
                            IconRow(Icons.Filled.Terrain, kt("Elevation and surface", "Převýšení a povrch"),
                                trailing = kt("View", "Zobrazit")) { model.openProfile(r) }
                        }
                    }
                }
                ExpandableSteps(r, initiallyOpen = AppSettings.directionsStepsExpanded, onStep = model::previewPlannedStep)
                if (r.mode == TravelMode.DRIVE && AppSettings.directionsShowRehearse) {
                    Surface(
                        onClick = { model.replayRoute(r) },
                        shape = actionShape,
                        color = if (cardStyle == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.13f) else interfaceSurface,
                        border = BorderStroke(1.dp, if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.35f) else secondaryText.copy(alpha = 0.22f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (tokens.dense) 10.dp else 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                            Text(kt("Rehearse route", "Přehrát trasu nanečisto"), fontWeight = FontWeight.Bold, color = primaryText)
                        }
                    }
                }
                if (RouteOfflineStore.enabled && AppSettings.directionsShowOfflineDownload) {
                    val pack = RouteOfflineStore.packs[RouteOfflineStore.idFor(r)]
                    val downloadEnabled = Connectivity.online && RouteOfflineStore.progress == null && pack?.ready != true
                    Surface(
                        onClick = { if (downloadEnabled) RouteOfflineStore.propose(r, d.destination.name) },
                        shape = actionShape,
                        color = if (cardStyle == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.13f) else interfaceSurface,
                        border = BorderStroke(1.dp, if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.35f) else secondaryText.copy(alpha = 0.22f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (tokens.dense) 10.dp else 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Download, null, tint = if (downloadEnabled) interfaceAccentText else secondaryText, modifier = Modifier.size(19.dp))
                            Text(
                                if (pack?.ready == true) kt("Route map saved", "Mapa trasy stažena")
                                else kt("Download map along route", "Stáhnout mapu podél trasy"),
                                fontWeight = FontWeight.Bold,
                                color = if (downloadEnabled) primaryText else secondaryText,
                            )
                        }
                    }
                    val download = RouteOfflineStore.progress
                    if (download?.id == RouteOfflineStore.idFor(r)) {
                        val fraction = download.fraction
                        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (d.mode == TravelMode.WALK && d.walkingEntrance != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.DoorFront, null, tint = interfaceAccentText)
                        Text(kt("Route ends at the mapped entrance", "Trasa vede ke vstupu do budovy"), color = secondaryText, modifier = Modifier.weight(1f))
                        SmartEntranceDismissButton(model)
                    }
                }
                val plan = model.routePlan("")
                // Read from Saved itself, so the button agrees with the journey's button and with the Saved list.
                val saved = plan != null && AppSettings.savedPlans.any { it.samePlanAs(plan) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({
                        ctx.share(
                            formatShareEta(
                                destination = d.destination,
                                mode = d.mode,
                                remainingSeconds = r.durationSeconds,
                                remainingMeters = r.distanceMeters,
                                currentLocation = LocationService.last?.coord,
                                stops = d.stops,
                            )
                        )
                    }, Modifier.weight(1f), shape = actionShape, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Icon(Icons.Filled.ShareLocation, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(kt("Share ETA", "Sdílet ETA"), maxLines = 1)
                    }
                    FilledTonalButton({ plan?.let { ctx.share(it.shareText()) } },
                        Modifier.weight(1f), shape = actionShape, enabled = plan != null, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Icon(Icons.Filled.Share, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(kt("Route", "Trasa"), maxLines = 1)
                    }
                    FilledTonalButton({ plan?.let(model::saveRoadPlan) },
                        Modifier.weight(1f), shape = actionShape, enabled = plan != null && !saved, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Icon(if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"), maxLines = 1)
                    }
                }
            }
            d.mode in d.loading -> Row(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text(localizeLabel("Finding routes…"), color = secondaryText)
            }
            else -> Text(d.errors[d.mode] ?: kt("No route found.", "Trasa nebyla nalezena."), color = secondaryText, modifier = Modifier.padding(vertical = 20.dp))
        }
    }
}

/** Pay-later charges on this route (Dartford, the Mersey bridges, London's zone): there's no barrier to remind you. */
@Composable
fun RouteCharges(route: Route) {
    val dark = LocalDark.current
    val clean = AppSettings.cleanCar
    var charges by remember(route.id, clean) { mutableStateOf(RouteChargesDemo.charges) }
    LaunchedEffect(route.id, clean) {
        val found = withContext(Dispatchers.Default) { RoadCharges.on(route.polyline) + CleanAirZones.on(route.polyline, clean) }
        if (found.isNotEmpty() || RouteChargesDemo.charges.isEmpty()) charges = found
    }
    charges.forEach { c ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(interfaceChip).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (c.zone) Icons.Filled.Eco else Icons.Filled.CurrencyPound, null,
                tint = if (c.zone) Color(0xFF15803D) else Color(0xFFE37400), modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (c.zone) "Clean air zone on this route: ${c.name}" else "Charge on this route: ${c.name}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText)
                Text(c.note, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = secondaryText, lineHeight = 19.sp)
            }
        }
    }
}

/**
 * With "Avoid tolls" on: a quiet "No tolls" when the route is clear, or a plain warning naming the toll
 * road when there was no way round it. Checked against the road map's own toll marks; nothing at all
 * when the map server doesn't answer.
 */
@Composable
fun RouteTolls(route: Route) {
    val avoid = AppSettings.avoidTolls
    var tolls by remember(route.id, avoid) { mutableStateOf(RouteTollsDemo.tolls) }
    LaunchedEffect(route.id, avoid) {
        if (RouteTollsDemo.tolls != null || !avoid || route.mode != TravelMode.DRIVE) return@LaunchedEffect
        tolls = withContext(Dispatchers.IO) { Valhalla.tolls(route.polyline) }
    }
    val t = tolls ?: return
    if (!avoid) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        if (t.isEmpty()) {
            Icon(Icons.Filled.CheckCircle, null, tint = Vela.open, modifier = Modifier.size(18.dp))
            Text(localizeLabel("No tolls on this route"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Vela.open)
        } else {
            Icon(Icons.Filled.Warning, null, tint = Color(0xFFE37400), modifier = Modifier.size(18.dp))
            Text("No toll-free way found. This route uses ${tollList(t)}.", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE37400))
        }
    }
}

/** "the M6 Toll", "the M6 Toll and the Dartford Crossing". */
fun tollList(names: List<String>): String {
    val n = names.take(3).map { if (it == "A toll road") "a toll road" else "the $it" }
    return if (n.size <= 1) n.firstOrNull() ?: "a toll road" else n.dropLast(1).joinToString(", ") + " and " + n.last()
}

object RouteTollsDemo { var tolls: List<String>? = null }

/** Made-up charges for the build's screenshots. */
object RouteChargesDemo { var charges: List<RoadCharge> = emptyList() }

/** The steps worth saying, each with the length of the quiet name changes after it added on. */
@Composable
fun ExpandableSteps(route: Route, from: Int = 0, initiallyOpen: Boolean = false, onStep: (Maneuver) -> Unit) {
    var opened by rememberSaveable(route.id) { mutableStateOf(initiallyOpen) }
    val style = AppSettings.directionsCardStyle
    val tokens = preRouteTokens(style)
    Surface(
        color = if (style == DirectionsCardStyle.IMMERSIVE_GLASS) interfaceAccent.copy(alpha = 0.08f) else interfaceSurface,
        shape = RoundedCornerShape(tokens.cardCorner),
        border = if (tokens.cardBorderAlpha > 0f) BorderStroke(
            1.dp,
            if (tokens.accentBorder) interfaceAccent.copy(alpha = 0.28f) else secondaryText.copy(alpha = tokens.cardBorderAlpha),
        ) else null,
    ) {
        Column(Modifier.animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow))) {
            IconRow(Icons.Filled.FormatListNumbered, localizeLabel("Steps"), trailing = if (opened) "−" else "+") { opened = !opened }
            if (opened) Box(Modifier.padding(horizontal = 12.dp)) { StepsList(route, from, onStep) }
        }
    }
}

@Composable
fun StepsList(route: Route, from: Int = 0, onStep: ((Maneuver) -> Unit)? = null) {
    val shown = remember(route.id, route.maneuvers, from) {
        if (route.mode == TravelMode.WALK) return@remember route.walkingSteps(from)
        val out = mutableListOf<Maneuver>()
        for (m in route.maneuvers.drop(from.coerceIn(0, route.maneuvers.size))) {
            if (m.silent && out.isNotEmpty()) out[out.size - 1] = out.last().copy(distanceMeters = out.last().distanceMeters + m.distanceMeters)
            else if (!m.silent) out += m
        }
        out
    }
    Column {
        shown.forEach { m ->
            val action = if (onStep == null) Modifier else Modifier.clickable(
                onClickLabel = localizeLabel("Show on map"), role = Role.Button, onClick = { onStep(m) })
            Row(Modifier.fillMaxWidth().then(action).padding(vertical = 9.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(maneuverIcon(m.type), null, tint = primaryText, modifier = Modifier.size(30.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(Banner.headline(m), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = primaryText)
                    if (m.lanes.isNotEmpty()) {
                        LaneStrip(m.lanes, m.type, null, tileSize = 26.dp, background = interfaceGround)
                    }
                    m.laneHint?.let { Text(it, fontSize = KType.subheadline, color = secondaryText) }
                    if (m.distanceMeters > 0) Text(Fmt.distance(m.distanceMeters), fontSize = KType.subheadline, color = secondaryText)
                }
            }
            HorizontalDivider(Modifier.padding(start = 44.dp))
        }
    }
}

private fun clock(t: Long) = Fmt.time(Date(t))

/** The Transit tab: compact unified controls (time · options · sort + quick modes), then trip cards. */
@Composable
private fun TransitBody(model: AppModel, state: DirectionsState, openTrip: (Int, String) -> Unit) {
    val ctx = LocalContext.current
    val dark = LocalDark.current
    val kind = if (state.transitTime == null) 0 else if (state.arriveBy) 2 else 1
    val whenAt = state.transitTime ?: System.currentTimeMillis()
    var timeMenuOpen by remember { mutableStateOf(false) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var aboardOpen by rememberSaveable { mutableStateOf(false) }
    var order by rememberSaveable { mutableIntStateOf(0) }
    var sortOpen by remember { mutableStateOf(false) }
    val orders = listOf(kt("Fastest", "Nejrychlejší"), kt("Arrival", "Příjezd"),
        kt("Transfers", "Přestupy"), kt("Walking", "Chůze"))
    val customized = state.transitOptions != TransitOptions()
    val pillBorder = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.12f) else secondaryText.copy(alpha = 0.16f))

    // The day and then the time are asked for in the M3 sheets, not in the system's old dialogs.
    var pickingTime by remember { mutableStateOf<Int?>(null) }
    fun openTimePicker(targetKind: Int) { pickingTime = targetKind }
    pickingTime?.let { targetKind ->
        KiteDateTimePicker(request = DateTimeRequest(whenAt) { picked -> model.setTransitTime(targetKind, picked) }, onDismiss = { pickingTime = null })
    }

    // Unified compact Row 1: Time selector · Connection options · Sort
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                val timeLabel = when (kind) {
                    1 -> kt("Depart ${clock(whenAt)}", "Odjezd ${clock(whenAt)}")
                    2 -> kt("Arrive ${clock(whenAt)}", "Příjezd ${clock(whenAt)}")
                    else -> kt("Leave now", "Odjezd teď")
                }
                Surface(
                    onClick = { timeMenuOpen = true },
                    shape = CircleShape,
                    color = if (kind != 0) interfaceAccent.copy(alpha = 0.15f) else interfaceSurface,
                    border = if (kind != 0) BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.35f)) else pillBorder,
                ) {
                    Row(
                        Modifier.height(34.dp).padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Filled.Schedule, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                        Text(timeLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (kind != 0) interfaceAccentText else primaryText, maxLines = 1)
                        Icon(Icons.Filled.ArrowDropDown, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                    }
                }
                DropdownMenu(timeMenuOpen, { timeMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(kt("Leave now", "Odjezd teď")) },
                        onClick = { timeMenuOpen = false; model.setTransitTime(0, System.currentTimeMillis()) },
                    )
                    DropdownMenuItem(
                        text = { Text(kt("Depart at…", "Odjezd v…")) },
                        onClick = { timeMenuOpen = false; openTimePicker(1) },
                    )
                    DropdownMenuItem(
                        text = { Text(kt("Arrive by…", "Příjezd do…")) },
                        onClick = { timeMenuOpen = false; openTimePicker(2) },
                    )
                }
            }
            Surface(
                onClick = { optionsOpen = true },
                shape = CircleShape,
                color = if (customized) interfaceAccent.copy(alpha = 0.15f) else interfaceSurface,
                border = if (customized) BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.38f)) else pillBorder,
            ) {
                Row(
                    Modifier.height(34.dp).padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.Tune, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                    Text(
                        kt("Options", "Možnosti"),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (customized) interfaceAccentText else primaryText,
                        maxLines = 1,
                    )
                }
            }
            Surface(
                onClick = { aboardOpen = true; model.loadAboardCandidates() },
                shape = CircleShape,
                color = interfaceSurface,
                border = pillBorder,
            ) {
                Row(
                    Modifier.height(34.dp).padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(Icons.Filled.DirectionsTransit, null, tint = interfaceAccentText, modifier = Modifier.size(15.dp))
                    Text(
                        kt("On board", "Už jedu ve spoji"),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = primaryText,
                        maxLines = 1,
                    )
                }
            }
            if (!state.trips.isNullOrEmpty()) {
                Box {
                    Surface(
                        onClick = { sortOpen = true },
                        shape = CircleShape,
                        color = interfaceSurface,
                        border = pillBorder,
                    ) {
                        Row(
                            Modifier.height(34.dp).padding(horizontal = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Filled.SwapVert, null, tint = secondaryText, modifier = Modifier.size(15.dp))
                            Text(orders[order], fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                        }
                    }
                    DropdownMenu(sortOpen, { sortOpen = false }) {
                        orders.forEachIndexed { index, label ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { order = index; sortOpen = false })
                        }
                    }
                }
            }
        }
        // Compact Row 2: Slim mode filter pills
        val allModes = TransitModeFilter.entries.toSet()
        val quick = listOf(
            kt("All", "Vše") to allModes,
            kt("Train", "Vlak") to setOf(TransitModeFilter.TRAIN),
            kt("City transit", "MHD") to setOf(TransitModeFilter.BUS, TransitModeFilter.TROLLEYBUS, TransitModeFilter.TRAM, TransitModeFilter.METRO),
            kt("Tram & rail", "Tram+vlak") to setOf(TransitModeFilter.TRAM, TransitModeFilter.TRAIN),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for ((label, modes) in quick) {
                val sel = state.transitOptions.modes == modes
                Surface(
                    onClick = { model.setTransitOptions(state.transitOptions.copy(modes = modes)) },
                    shape = CircleShape,
                    color = if (sel) interfaceAccent else interfaceSurface,
                    border = if (sel) null else pillBorder,
                ) {
                    Text(
                        label,
                        Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) interfaceOnAccent else secondaryText,
                        maxLines = 1,
                    )
                }
            }
            val directOn = state.transitOptions.direct || state.transitOptions.maxTransfers == 0
            Surface(
                onClick = {
                    model.setTransitOptions(state.transitOptions.copy(direct = !directOn,
                        maxTransfers = state.transitOptions.maxTransfers?.takeUnless { directOn && it == 0 }))
                },
                shape = CircleShape,
                color = if (directOn) interfaceAccent else interfaceSurface,
                border = if (directOn) null else pillBorder,
            ) {
                Text(
                    kt("Direct", "Bez přestupu"),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    fontSize = 12.sp,
                    fontWeight = if (directOn) FontWeight.Bold else FontWeight.Medium,
                    color = if (directOn) interfaceOnAccent else secondaryText,
                    maxLines = 1,
                )
            }
        }
    }
    if (optionsOpen) {
        TransitPlannerOptionsSheet(state.transitOptions, close = { optionsOpen = false }) { updated ->
            optionsOpen = false
            if (updated != state.transitOptions) model.setTransitOptions(updated)
        }
    }
    if (aboardOpen) {
        AboardVehiclePickerSheet(model) { aboardOpen = false }
    }
    if (state.missingOrigin) return
    state.recommendedWalk?.let { walk ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(interfaceHighlight)
            .tap(model::showRecommendedWalk).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = interfaceOnHighlight)
            Column(Modifier.weight(1f)) {
                Text(localizeLabel("Fastest on foot"), fontWeight = FontWeight.Bold, color = interfaceOnHighlight)
                Text("${Fmt.duration(walk.durationSeconds)} · ${Fmt.distance(walk.distanceMeters)}", color = interfaceOnHighlight)
            }
            Icon(Icons.Filled.ArrowForward, "Show walking route", tint = interfaceOnHighlight)
        }
    }
    val trips = state.trips
    if (trips != null && (state.transitEarlier != null || state.transitLater != null)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .clickable(enabled = !state.transitPaging && state.transitEarlier != null) { model.moveTransitPage(earlier = true) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val ink = if (!state.transitPaging && state.transitEarlier != null) interfaceAccentText else secondaryText.copy(alpha = 0.4f)
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(14.dp), tint = ink)
                Text(kt("Earlier", "Dřívější"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = ink)
            }
            Row(
                Modifier
                    .clip(CircleShape)
                    .clickable(enabled = !state.transitPaging && state.transitLater != null) { model.moveTransitPage(earlier = false) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val ink = if (!state.transitPaging && state.transitLater != null) interfaceAccentText else secondaryText.copy(alpha = 0.4f)
                Text(kt("Later", "Pozdější"), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = ink)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(14.dp), tint = ink)
            }
        }
        if (state.transitPaging) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(CircleShape))
        }
    }
    when {
        !trips.isNullOrEmpty() -> {
            // Single shared 15-second ticker for all trip cards (zero per-row coroutines).
            var sharedNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) {
                while (true) {
                    sharedNow = System.currentTimeMillis()
                    kotlinx.coroutines.delay(15_000L)
                }
            }
            val sorted = remember(trips, order) {
                val rows = trips.withIndex().toList()
                when (order) {
                    1 -> rows.sortedBy { it.value.arrive ?: Long.MAX_VALUE }
                    2 -> rows.sortedWith(compareBy({ it.value.transfers }, { it.value.durationSeconds }))
                    3 -> rows.sortedWith(compareBy({ it.value.walkSeconds }, { it.value.durationSeconds }))
                    else -> rows.sortedWith { a, b -> fastestTransitOrder.compare(a.value, b.value) }
                }
            }
            val fastest = trips.minWithOrNull(fastestTransitOrder)?.id
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for ((index, trip) in sorted) {
                    key(trip.id) {
                        val picked = trip.id == state.pickedTrip?.id
                        val show = remember(trip.id) { BringIntoViewRequester() }
                        if (picked) {
                            // Back from its journey, the list scrolls to the connection that was open.
                            val tick = model.resultsRevealTick
                            LaunchedEffect(tick) { if (tick > 0) show.bringIntoView() }
                        }
                        TripRow(
                            if (picked) model.latestTransit(trip) ?: trip else trip,
                            picked,
                            if (picked) model.transitLive else emptyMap(),
                            sharedNow,
                            trip.id == fastest,
                            // Read during composition: saving the trip in its journey marks the row at once.
                            saved = model.isTripSaved(trip),
                            modifier = Modifier.bringIntoViewRequester(show),
                        ) { openTrip(index, trip.id) }
                    }
                }
            }
            TransitSourceFooter(TransitProviderId.entries.firstOrNull { it.wire == state.transitSource }
                ?: trips.first().provider, state.transitFallback, trips.map { it.provider })
            state.transitPageError?.let { Text(it, color = secondaryText, fontSize = KType.caption) }
        }
        trips == null -> Row(Modifier.padding(vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text(localizeLabel("Finding transit…"), color = secondaryText)
        }
        else -> Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.tripsError ?: "No transit trips found.", color = secondaryText)
            val (from, to) = state.endpoints(model.userLatLng)
            if (!AppSettings.noGoogle && from != null && to != null && state.stops.isEmpty()) {
                OutlinedButton({
                    fun coords(p: LatLng) = urlEnc("${p.lat.plain()},${p.lng.plain()}")
                    ctx.open("https://www.google.com/maps/dir/?api=1&origin=${coords(from)}&destination=${coords(to)}&travelmode=transit")
                }) { Text(localizeLabel("Check transit in Google Maps")) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripRow(
    trip: TransitTrip, picked: Boolean, liveUpdates: Map<String, TransitLive>, sharedNow: Long, fastest: Boolean,
    saved: Boolean = false, modifier: Modifier = Modifier, open: () -> Unit,
) {
    val departure = trip.depart
    val otherDayLabel = remember(departure) {
        if (departure == null) null else {
            val today = java.time.LocalDate.now()
            val departureDate = java.time.Instant.ofEpochMilli(departure).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            if (departureDate != today) java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(Date(departure)) else null
        }
    }
    val dark = LocalDark.current
    val live = liveUpdates[trip.rides.firstOrNull()?.tripId]
    val shape = remember { RoundedCornerShape(18.dp) }
    val borderColor = if (picked) interfaceAccent else if (dark) Color.White.copy(alpha = 0.13f) else secondaryText.copy(alpha = 0.18f)
    val cardBg = if (picked) {
        androidx.compose.ui.graphics.lerp(interfaceSurface, interfaceAccent, if (dark) 0.09f else 0.05f)
    } else interfaceSurface
    val pillBorder = BorderStroke(
        1.dp,
        if (dark) Color.White.copy(alpha = 0.13f) else secondaryText.copy(alpha = 0.16f),
    )
    Column(modifier.fillMaxWidth().clip(shape).background(cardBg)
        .border(if (picked) 1.5.dp else 1.dp, borderColor, shape)
        .tap(open).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val a = trip.depart; val b = trip.arrive
                if (a != null && b != null) Text(
                    "${clock(a)} → ${clock(b)}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
                if (otherDayLabel != null) {
                    Text(otherDayLabel, fontSize = KType.caption, color = secondaryText)
                }
            }
            Surface(
                shape = CircleShape,
                color = if (picked) interfaceAccent.copy(alpha = if (dark) 0.24f else 0.15f) else interfaceChip,
                border = if (picked) BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.35f)) else pillBorder,
            ) {
                Text(
                    Fmt.duration(trip.durationSeconds),
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (picked) interfaceAccentText else primaryText,
                )
            }
            IconButton(open) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, kt("Trip details", "Detail spojení"), tint = primaryText)
            }
        }
        TransitTimeBar(trip, liveUpdates)
        // Compact pill row: live countdown, fastest, transfers, walking, platform.
        val transfers = when (trip.transfers) {
            0 -> kt("Direct", "Přímé")
            1 -> kt("1 transfer", "1 přestup")
            in 2..4 -> kt("${trip.transfers} transfers", "${trip.transfers} přestupy")
            else -> kt("${trip.transfers} transfers", "${trip.transfers} přestupů")
        }
        val firstRide = trip.rides.firstOrNull()
        val firstPlatform = (live?.board?.platform ?: firstRide?.calls?.firstOrNull()?.platform)?.takeIf(String::isNotBlank)
        FlowRow(
            Modifier.padding(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LeaveCountdownPill(trip, liveUpdates, compact = true, nowOverride = sharedNow)
            // The same mark here, in the journey and in Saved: this connection is saved.
            if (saved) Surface(shape = CircleShape, color = interfaceAccent.copy(alpha = if (dark) 0.20f else 0.12f)) {
                Row(Modifier.padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Bookmark, null, Modifier.size(12.dp), tint = interfaceAccentText)
                    Text(kt("Saved", "Uloženo"), color = interfaceAccentText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (fastest) Surface(shape = CircleShape, color = interfaceHighlight) {
                Text(kt("Fastest", "Nejrychlejší"), Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    color = interfaceOnHighlight, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
            Surface(shape = CircleShape, color = interfaceChip, border = pillBorder) {
                Text(transfers, Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    color = primaryText, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
            Surface(shape = CircleShape, color = interfaceChip, border = pillBorder) {
                Text("${Fmt.duration(trip.walkSeconds)} " + kt("walk", "pěšky"),
                    Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    color = secondaryText, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
            if (firstPlatform != null) {
                Surface(shape = CircleShape, color = interfaceAccent.copy(alpha = if (dark) 0.20f else 0.12f)) {
                    Text(kt("Platform $firstPlatform", "Nást. $firstPlatform"),
                        Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        color = interfaceAccentText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // The labels wrap independently of the timeline so even a short connecting leg keeps its name.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            trip.legs.forEachIndexed { i, leg ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (i > 0) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                    if (leg.isWalk) Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                        if (leg.durationSeconds >= 60) Text("${Math.round(leg.durationSeconds / 60)}", fontSize = KType.caption2, color = secondaryText)
                    } else LineChip(leg)
                }
            }
        }
        TransitTransferNotes(trip, liveUpdates)
        HorizontalDivider(
            Modifier.padding(end = 8.dp),
            color = if (dark) Color.White.copy(alpha = 0.08f) else secondaryText.copy(alpha = 0.12f),
        )
        Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            (live?.board?.departure ?: firstRide?.depart)?.let { Text("${clock(it)} · ${firstRide?.fromName.orEmpty()}", fontSize = KType.caption, color = secondaryText, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
            val delay = live?.board?.departureDelay ?: firstRide?.delayMinutes
            when {
                live?.cancelled == true -> Text(localizeLabel("Disrupted"), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = if (dark) Vela.closedDark else Vela.closed)
                delay != null -> Text(transitDelay(delay), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = if (delay > 0) (if (dark) Vela.closedDark else Vela.closed) else (if (dark) Vela.openDark else Vela.open))
            }
        }
    }
}

@Composable
fun TransitSteps(trip: TransitTrip, activeLeg: Int? = null, live: Map<String, TransitLive> = emptyMap(),
                 onStep: ((TransitLeg, LatLng?) -> Unit)? = null) {
    val dark = LocalDark.current
    fun times(t: Long?, text: String) = t?.let { "${clock(it)}  $text" } ?: text
    Column(Modifier.padding(top = 6.dp)) {
        trip.legs.forEachIndexed { index, leg ->
            val accent = Color(0xFF000000 or leg.mapColor)
            val transfer = index > 0 && !leg.isWalk && trip.legs.take(index).any { !it.isWalk }
            var expanded by rememberSaveable(trip.id, index) { mutableStateOf(false) }
            val action = if (onStep == null) Modifier else Modifier.clickable(
                onClickLabel = localizeLabel("Show on map"), role = Role.Button, onClick = { onStep(leg, null) })
            val legShape = RoundedCornerShape(16.dp)
            val legBorder = if (index == activeLeg) interfaceAccent
            else if (dark) Color.White.copy(alpha = 0.11f) else secondaryText.copy(alpha = 0.15f)
            Row(Modifier.fillMaxWidth().then(action).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.width(28.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Canvas(Modifier.fillMaxSize()) {
                        val x = size.width / 2
                        drawLine(accent.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(x, 12.dp.toPx()),
                            androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 3.dp.toPx(),
                            pathEffect = if (leg.isWalk) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f, 6f)) else null)
                    }
                    Box(Modifier.padding(top = 9.dp).size(27.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
                        Icon(vehicleIcon(leg.vehicle), null, Modifier.size(15.dp), tint = transitInk(leg))
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(bottom = 10.dp)
                        .clip(legShape)
                        .background(interfaceSurface)
                        .border(if (index == activeLeg) 1.5.dp else 1.dp, legBorder, legShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (index == activeLeg) Text(localizeLabel("Current leg"), fontSize = KType.caption, color = interfaceAccentText)
                    if (leg.isWalk) {
                        val to = leg.toName.takeUnless { it.isBlank() || it == "END" } ?: "the destination"
                        Text(kt("Walk to $to", "Pěšky na $to"), fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = primaryText)
                        Text("${Fmt.duration(leg.durationSeconds)} · ${Fmt.distance(leg.distanceMeters)}",
                            fontSize = KType.caption, color = secondaryText)
                    } else {
                        if (transfer) Text(localizeLabel("Transfer"), fontSize = KType.caption, color = interfaceAccentText, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            LineChip(leg)
                            leg.headsign?.let { Text(kt("Toward $it", "Směr $it"), fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f)) }
                        }
                        val status = live[leg.tripId]
                        TransitStatus(leg, status)
                        val platform = (status?.board?.platform ?: leg.calls.firstOrNull()?.platform)
                            ?.takeIf(String::isNotBlank)?.let { " · Platform $it" }.orEmpty()
                        Text(times(status?.board?.departure ?: leg.depart, "Board at ${leg.fromName}") + platform, fontSize = KType.subheadline, color = primaryText)
                        val intermediate = leg.calls.drop(1).dropLast(1)
                        if (intermediate.isNotEmpty()) {
                            TextButton({ expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text(kt("${intermediate.size} intermediate stops", "Mezilehlé zastávky · ${intermediate.size}"))
                                Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                            }
                            if (expanded) intermediate.forEach { call ->
                                val updated = status?.matchCall(call) ?: call
                                val delay = (updated.arrivalDelay ?: updated.departureDelay)?.let(::transitDelay)
                                val name = if (updated.cancelled) call.name + " · Stop skipped"
                                    else listOfNotNull(call.name, delay).joinToString(" · ")
                                Text(times(updated.arrival ?: updated.departure, name), fontSize = KType.caption, color = secondaryText,
                                    modifier = if (onStep == null) Modifier else Modifier.tap { onStep(leg, call.at) })
                            }
                        } else Text(Fmt.duration(leg.durationSeconds), fontSize = KType.caption, color = secondaryText)
                        val exitPlatform = (status?.exit?.platform ?: leg.calls.lastOrNull()?.platform)
                            ?.takeIf(String::isNotBlank)?.let { " · Platform $it" }.orEmpty()
                        Text(times(status?.exit?.arrival ?: leg.arrive, "Get off at ${leg.toName}") + exitPlatform,
                            fontSize = KType.subheadline, color = primaryText)
                    }
                }
            }
        }
    }
}

/** A full-screen page with a title bar and Cancel, used for the pickers. */
@Composable
fun PickerPage(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    FullScreenDialog(close) {
        val dark = LocalDark.current
        Column(Modifier.fillMaxSize().background(interfaceGround).systemBarsPadding().imePadding()) {
            Box(Modifier.fillMaxWidth().height(56.dp).background(interfaceSheet)) {
                Text(localizeLabel("Cancel"), fontSize = KType.body, color = interfaceAccentText, modifier = Modifier.align(Alignment.CenterStart)
                    .padding(start = 8.dp).clip(RoundedCornerShape(8.dp)).tap(close).padding(horizontal = 10.dp, vertical = 8.dp))
                Text(title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, modifier = Modifier.align(Alignment.Center))
            }
            content()
        }
    }
}

/** The search box at the top of a picker. */
@Composable
fun PickerSearchField(
    query: String, onQuery: (String) -> Unit, prompt: String, autoFocus: Boolean = true,
    onFocused: () -> Unit = {}, onSearch: () -> Unit,
) {
    val dark = LocalDark.current
    var voiceUnavailable by remember { mutableStateOf(false) }
    val dictate = rememberDictation({ voiceUnavailable = false; onQuery(it) }, { voiceUnavailable = true })
    val requester = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
            delay(100)
            keyboard?.show()
        }
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp))
        .background(interfaceSurface).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(localizeLabel(prompt), fontSize = KType.body, color = secondaryText)
            BasicTextField(query, onQuery, Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged { if (it.isFocused) onFocused() }, singleLine = true,
                textStyle = TextStyle(fontSize = KType.body, color = primaryText, fontFamily = LocalAppFont.current), cursorBrush = SolidColor(interfaceAccent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }))
        }
        if (query.isNotEmpty()) Icon(Icons.Filled.Cancel, localizeLabel("Clear"), tint = secondaryText, modifier = Modifier.size(20.dp).tap { onQuery("") })
        IconButton(dictate, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Mic, kt("Dictate search", "Diktovat hledání"), tint = interfaceAccentText)
        }
    }
    if (voiceUnavailable) Text(kt("Voice input is unavailable on this phone.", "Hlasové zadávání není v tomto telefonu dostupné."),
        color = secondaryText, modifier = Modifier.padding(horizontal = 18.dp))
}

/** A section title in a picker list. */
@Composable
fun SectionTitle(text: String) {
    Text(localizeLabel(text), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText,
        modifier = Modifier.padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 4.dp))
}

/**
 * At the other end (GitHub #63): a big place's main entrance, to drive to the door instead of the
 * middle of the building, and the car parks near it. Two slim rows, only when there's something to say.
 */
@Composable
fun ArrivalRows(model: AppModel, state: DirectionsState) {
    val dark = LocalDark.current
    val place = state.original ?: state.destination
    var door by remember(place.id) { mutableStateOf<LatLng?>(null) }
    var parks by remember(place.id) { mutableStateOf<List<CarPark>>(emptyList()) }
    var showParks by remember { mutableStateOf(false) }
    LaunchedEffect(place.id) {
        val found = async(Dispatchers.IO) { ArrivalHelp.parking(place.location) }
        if (ArrivalHelp.isBigPlace(place.category)) door = withContext(Dispatchers.IO) { ArrivalHelp.mainEntrance(place.location) }
        parks = found.await() ?: emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val note = state.endNote
        if (note != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(if (note == "Main entrance") Icons.Filled.DoorFront else Icons.Filled.LocalParking, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                Text(if (note == "Main entrance") "Going to the main entrance" else "Parking at $note", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(localizeLabel("Undo"), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = interfaceAccentText, modifier = Modifier.tap { model.endAt(null, null) })
            }
        } else {
            door?.let { dr ->
                Row(Modifier.fillMaxWidth().tap { model.endAt(dr, "Main entrance") }, verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.DoorFront, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                    Text(localizeLabel("Drive to the main entrance"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                    Text("${Fmt.distance(dr.distanceTo(place.location))} from the pin", fontSize = 14.sp, color = secondaryText)
                }
            }
            if (parks.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(interfaceSurface).tap { showParks = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.LocalParking, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                    Text(kt("Nearby parking", "Parkování v okolí") + " · ${parks.size}", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    if (showParks) {
        ModalBottomSheet(onDismissRequest = { showParks = false }, containerColor = interfaceSheet, dragHandle = null) {
            Column(Modifier.padding(20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(kt("Parking near ${place.name}", "Parkování u místa ${place.name}"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = primaryText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    CircleIconButton(Icons.Filled.Close) { showParks = false }
                }
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(parks, key = { it.id }) { c ->
                        Row(Modifier.fillMaxWidth().tap { showParks = false; model.endAt(c.location, c.name ?: "a car park") },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Filled.LocalParking, null, tint = interfaceAccentText, modifier = Modifier.size(28.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.name ?: "Car park", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(c.kind, c.spaces?.let { "$it spaces" }, c.fee?.let { if (it) "Paid" else "Free" }).joinToString(" · "),
                                    fontSize = KType.caption, color = secondaryText)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${Fmt.walkMinutes(c.meters)} walk", fontSize = KType.subheadline, fontWeight = FontWeight.Medium, color = primaryText)
                                Text(localizeLabel("Park here"), fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Vela.routeBlue)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Search for a new route endpoint without clearing the current itinerary. */
@Composable
fun EndpointPicker(model: AppModel, destination: Boolean = false) {
    var query by rememberSaveable(destination) { mutableStateOf("") }
    var submitted by rememberSaveable(destination) { mutableStateOf<String?>(null) }
    var withinOsm by rememberSaveable(destination) { mutableStateOf(AppSettings.osmOnlySearch) }
    val osm = AppSettings.noGoogle || withinOsm
    var suggestions by remember { mutableStateOf(SuggestParser.Result()) }
    var searching by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val s = AppSettings
    val myPlaces = remember(s.home, s.work, s.placeShortcuts, s.parking, s.saved) {
        (listOfNotNull(s.home, s.work) + s.placeShortcuts + listOfNotNull(s.parking) + s.saved).distinctBy { it.id }
    }
    val recent = remember(myPlaces, s.recentPlaces) {
        val savedIds = myPlaces.mapTo(HashSet()) { it.id }
        s.recentPlaces.filterNot { it.id in savedIds }.distinctBy { it.id }.take(6)
    }
    var jumpSection by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (scrolling) keyboard?.hide()
        }
    }
    LaunchedEffect(jumpSection, query.isBlank()) {
        if (jumpSection != null && query.isBlank()) {
            val targetIndex = when (jumpSection) {
                "recent" -> 1
                "my" -> 1 + if (recent.isEmpty()) 0 else 1 + recent.size
                "nearby" -> 1 + (if (recent.isEmpty()) 0 else 1 + recent.size) + myPlaces.size
                else -> 0
            }
            list.animateScrollToItem(targetIndex.coerceAtLeast(0))
            jumpSection = null
        }
    }
    val title = if (destination) "Change destination" else "Change start"
    val (center, span) = model.directions?.takeIf { it.missingOrigin }?.destination?.location?.let { it to 50_000.0 } ?: model.viewport
    fun close() {
        if (destination) model.pickingDestination = false else model.pickingOrigin = false
    }
    fun pick(place: Place) {
        close()
        if (destination) model.setDestination(place) else model.setOrigin(place)
    }
    fun search(text: String = query) {
        val trimmed = text.trim()
        if (trimmed.isNotBlank()) { query = text; submitted = trimmed }
    }
    LaunchedEffect(query, submitted, osm) {
        val text = query.trim()
        suggestions = SuggestParser.Result()
        searching = false
        if (text.length < 2) return@LaunchedEffect
        val full = submitted == text
        if (!full) delay(250)
        searching = true
        try {
            val linked = if (full && MapLinks.looksLikeLink(text)) MapLinks.resolve(text) else null
            suggestions = when {
                linked is MapLinks.Target.Spot -> SuggestParser.Result(places = listOf(
                    Place("pin:${linked.at.lat},${linked.at.lng}", linked.name ?: "Dropped pin", linked.at, "pin")))
                full && osm -> SuggestParser.Result(places = OpenPlaceSearch.search(text, center, span))
                full -> SuggestParser.Result(places = PlaceSearch.search(text, center, span, true).places)
                osm -> OpenPlaceSearch.suggestions(text, center)
                else -> {
                    val google = runCatching { GoogleClient.shared.suggest(text, center, span ?: 20_000.0) }
                        .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else SuggestParser.Result() }
                    val near = PlaceSearch.nearFirst(google.places, center)
                    val matches = if (PlaceSearch.needsNearbyFallback(near, center)) {
                        val open = runCatching { Photon.search(text, center, 8) }
                            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }
                        PlaceSearch.withNearbyFallback(near, open, center)
                    } else near
                    google.copy(places = matches)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            suggestions = SuggestParser.Result()
        } finally {
            searching = false
        }
    }

    PickerPage(title, ::close) {
        PickerSearchField(query, { query = it; submitted = null }, "Search places or addresses", autoFocus = false, onSearch = { search() })
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (myPlaces.isNotEmpty()) {
                FilterChip(
                    selected = false,
                    onClick = {
                        keyboard?.hide()
                        query = ""
                        submitted = null
                        jumpSection = "my"
                    },
                    label = { Text(kt("My places", "Moje místa"), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Bookmarks, null, Modifier.size(17.dp)) },
                )
            }
            FilterChip(
                selected = false,
                onClick = {
                    keyboard?.hide()
                    query = ""
                    submitted = null
                    jumpSection = "nearby"
                },
                label = { Text(kt("Nearby", "V okolí"), maxLines = 1) },
                leadingIcon = { Icon(Icons.Filled.Explore, null, Modifier.size(17.dp)) },
            )
            if (recent.isNotEmpty()) {
                FilterChip(
                    selected = false,
                    onClick = {
                        keyboard?.hide()
                        query = ""
                        submitted = null
                        jumpSection = "recent"
                    },
                    label = { Text(kt("Recent", "Nedávná"), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.History, null, Modifier.size(17.dp)) },
                )
            }
            if (!AppSettings.noGoogle) {
                FilterChip(
                    selected = osm,
                    onClick = { withinOsm = !withinOsm },
                    label = { Text(if (osm) "OpenStreetMap" else kt("All sources", "Všechny zdroje"), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.TravelExplore, null, Modifier.size(17.dp)) },
                )
            }
        }
        val places = if (query.isBlank()) recent + myPlaces else suggestions.places.distinctBy { it.id }.take(25)
        val idleSearch = query.isBlank()
        val recentCount = if (idleSearch) recent.size else 0
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "endpoint-actions") {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(20.dp),
                    color = interfaceSurface,
                    border = if (LocalDark.current && AppSettings.amoledDark) androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)) else null,
                ) {
                    Column {
                        if (!destination || model.userLatLng != null) {
                            IconRow(Icons.Filled.MyLocation, kt("Your location", "Moje poloha")) {
                                if (destination) model.userLatLng?.let { pick(Place("here", kt("Your location", "Moje poloha"), it, "pin")) }
                                else { close(); model.setOrigin(null) }
                            }
                            RowDivider()
                        }
                        IconRow(Icons.Filled.AddLocationAlt, kt("Pick on map", "Vybrat na mapě")) {
                            model.beginEndpointPin(destination)
                        }
                    }
                }
            }
            if (query.isNotBlank() && submitted != query.trim()) item {
                IconRow(Icons.Filled.Search, "Search for “${query.trim()}”") { search() }
            }
            if (searching && !idleSearch) item { Text(localizeLabel("Searching…"), Modifier.padding(16.dp), color = secondaryText) }
            if (recentCount != 0) item("recent-heading") { SectionTitle(kt("Recent places", "Nedávná místa")) }
            itemsIndexed(places, key = { _, place -> "endpoint:${place.id}" }) { index, place ->
                Column {
                    if (idleSearch && index == recentCount) SectionTitle(kt("My places", "Moje místa"))
                Box(Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(18.dp)).background(interfaceSurface)) {
                    PlaceResultSummary(place, onOpen = { pick(place) }, here = model.userLatLng, openLabel = "Use this place") {
                        FilledTonalIconButton({ pick(place) }) { Icon(Icons.Filled.Check, "Use ${place.name}") }
                    }
                }
                }
            }
            if (query.isBlank()) {
                item { SectionTitle("Nearby places") }
                item {
                    CategoryTileGrid(Category.all.distinctBy { it.query }, columns = 3, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { c ->
                        search(c.query)
                    }
                }
            } else {
                items(suggestions.queries.distinct()) { next -> IconRow(Icons.Filled.Search, next) { search(next) } }
                if (submitted != null && !searching && places.isEmpty()) item {
                    Text(localizeLabel("No matching places"), Modifier.padding(16.dp), color = secondaryText)
                }
            }
        }
    }
}

/** Search for a stop, then choose a result on the map. */
@Composable
fun StopPicker(model: AppModel) {
    var query by rememberSaveable { mutableStateOf(model.stopSearch?.query.orEmpty()) }
    val close = {
        model.stopDraft?.takeIf { !it.loading && it.query == query.trim() }?.let {
            AppSettings.addRecentStopSearch(it.query)
        }
        model.clearStopDraft()
        model.addingStop = false
    }
    DisposableEffect(Unit) { onDispose { model.clearStopDraft() } }
    LaunchedEffect(query) {
        model.clearStopDraft()
        if (query.trim().length >= 2) {
            delay(475)
            model.searchStops(query, named = OutdoorData.kind(query) == null, draft = true)
        }
    }
    fun search() { model.searchStops(query, named = OutdoorData.kind(query) == null) }
    var detent by rememberSaveable { mutableStateOf(SheetDetent.FULL) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val imeOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    fun hideKeyboard() {
        keyboard?.hide()
        focus.clearFocus()
    }
    val list = rememberLazyListState()
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (scrolling) hideKeyboard()
        }
    }
    fun resize(value: SheetDetent) {
        if (value != SheetDetent.FULL) hideKeyboard()
        detent = value
    }
    androidx.activity.compose.BackHandler {
        when {
            imeOpen -> hideKeyboard()
            else -> close()
        }
    }
    // Keep the panel's anchors independent of the animated IME insets.
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val height = maxHeight
        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomSheet(detent, ::resize, height, opaque = true, allowPeek = false,
                halfFraction = 0.62f, fullFraction = 1f, edgeToEdge = true,
                onDismiss = { hideKeyboard(); close() }, dismissOnDragFromExpanded = false,
                header = {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ hideKeyboard(); close() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"))
                        }
                        Text(stringResource(R.string.add_stop_title), Modifier.weight(1f), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                        IconButton({ resize(if (detent == SheetDetent.FULL) SheetDetent.HALF else SheetDetent.FULL) }) {
                            Icon(if (detent == SheetDetent.FULL) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, "Resize search panel")
                        }
                    }
                    PickerSearchField(query, { query = it }, "Search by name or address", autoFocus = true, onFocused = { resize(SheetDetent.FULL) }, onSearch = ::search)
                }, content = {
                    LazyColumn(Modifier.fillMaxSize().imePadding().navigationBarsPadding(), state = list,
                        contentPadding = PaddingValues(bottom = 16.dp)) {
                        if (query.trim().isNotEmpty()) {
                            val current = model.stopDraft?.takeIf { it.query == query.trim() }
                            if (current?.loading == true) item {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text(localizeLabel("Searching along your route…"), color = secondaryText)
                                }
                            }
                            if (current != null && !current.loading && current.results.isEmpty()) item {
                                Text(localizeLabel("No nearby results along this route"), Modifier.padding(16.dp), color = secondaryText)
                            }
                            items(current?.results.orEmpty(), key = { it.place.id }) { candidate ->
                                val place = candidate.place
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    .clip(RoundedCornerShape(17.dp)).background(interfaceSurface)) {
                                    val open: () -> Unit = { model.acceptStop(candidate) }
                                    PlaceResultSummary(place, onOpen = open, here = model.userLatLng,
                                        openLabel = kt("Add ${place.name}", "Přidat ${place.name}")) {
                                        FilledTonalIconButton(open) {
                                            Icon(Icons.Filled.Add, "Add ${place.name}")
                                        }
                                    }
                                }
                            }
                            if (query.trim().length >= 2) item {
                                IconRow(Icons.Filled.Map, "Show results on map") { search() }
                            }
                            return@LazyColumn
                        }
                        item { IconRow(Icons.Filled.AddLocationAlt, "Choose a point on the map") { model.beginStopPin() } }
                        item { SectionTitle("Along the route") }
                        val categories = Category.all.filter { it.icon in listOf(Icons.Filled.LocalGasStation,
                            Icons.Filled.LocalCafe, Icons.Filled.Restaurant, Icons.Filled.ShoppingCart,
                            Icons.Filled.LocalParking, Icons.Filled.LocalPharmacy) } +
                            listOf(
                                Category("EV charging", Icons.Filled.EvStation, "ev charging station"),
                                Category(kt("Rest areas", "Odpočívadla"), Icons.Filled.Park, "rest area"),
                                Category(if (Fmt.yards) "Toilets" else "Restrooms", Icons.Filled.Wc,
                                    if (Fmt.yards) "public toilets" else "public restroom"),
                            )
                        item {
                            CategoryTileGrid(categories.distinctBy { it.label }, columns = 3, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { c ->
                                model.searchStops(c.query)
                            }
                        }
                        val stopQueries = AppSettings.recentStopSearches.take(5)
                        val generalQueries = (AppSettings.recents + AppSettings.recentPlaces.map { it.name })
                            .distinctBy { Place.fold(it) }.filterNot { query ->
                            AppSettings.recentStopSearches.any { it.equals(query, ignoreCase = true) }
                        }.take(5)
                        if (stopQueries.isNotEmpty()) item { SectionTitle(kt("Recent stop searches", "Nedávná hledání zastávek")) }
                        items(stopQueries) { recent -> IconRow(Icons.Filled.History, recent) { query = recent } }
                        if (generalQueries.isNotEmpty()) item { SectionTitle(kt("Recent map searches", "Nedávná hledání na mapě")) }
                        items(generalQueries) { recent -> IconRow(Icons.Filled.History, recent) { query = recent } }
                        val s = AppSettings
                        val mine = (listOfNotNull(s.home?.let { it to Icons.Filled.Home }, s.work?.let { it to Icons.Filled.Work }) +
                            (s.placeShortcuts + s.saved.take(12)).map { it to Icons.Filled.Bookmark }).distinctBy { it.first.id }
                        if (mine.isNotEmpty()) {
                            item { SectionTitle("Your places") }
                            items(mine) { (p, icon) ->
                                IconRow(icon, p.name, p.address) { model.acceptStop(StopCandidate(p, null, 0.0)) }
                            }
                        }
                    }
                })
        }
    }
}

private enum class StopPanel { MAP, HALF, FULL }

@Composable
internal fun BackToNavigationPill(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) +
            androidx.compose.animation.scaleIn(
                androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
                initialScale = 0.88f,
            ) +
            androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow),
            ) { it / 2 },
        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(130)) +
            androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(130), targetScale = 0.90f),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = interfaceSheet.copy(alpha = 0.97f),
            border = BorderStroke(1.2.dp, interfaceAccent.copy(alpha = 0.45f)),
            shadowElevation = 8.dp,
            tonalElevation = 4.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(interfaceAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Navigation, null, Modifier.size(14.dp), tint = interfaceOnAccent)
                }
                Text(
                    kt("Back to navigation", "Zpět k navigaci"),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
            }
        }
    }
}

internal fun interpolatedStopCardHeightPx(
    currentHeightPx: Int,
    neighborHeightPx: Int?,
    offsetFraction: Float,
): Float {
    if (currentHeightPx <= 0) return 0f
    val f = kotlin.math.abs(offsetFraction).coerceIn(0f, 1f)
    if (f <= 0.001f || neighborHeightPx == null || neighborHeightPx <= 0) return currentHeightPx.toFloat()
    return currentHeightPx + (neighborHeightPx - currentHeightPx) * f
}

/**
 * Only spring the BackToNavigationPill height when jumping programmatically between pages of different heights:
 * initial measurement, interactive swipes, and same-page StopResultCard expand/collapse (already animated by
 * animateContentSize) should snap 1:1 so there is zero fly-up from 0dp and zero double-spring lag.
 */
internal fun shouldSpringStopPillHeight(
    previousHeightPx: Float,
    previousPage: Int,
    currentPage: Int,
    isScrollInProgress: Boolean,
): Boolean = previousHeightPx > 0f && !isScrollInProgress && previousPage != currentPage

@Composable
private fun CompactNavStopHeader(
    nav: Navigator?,
    search: StopSearch,
    onEditSearch: () -> Unit,
    onReturnToNav: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isFuel = remember(search.query, search.results) {
        FuelPrices.isFuelRequest(search.query) || search.results.any { FuelPrices.isStation(it.place) }
    }
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = 500f)),
        shape = RoundedCornerShape(24.dp),
        color = if (expressive && amoled) Color.Black else interfaceSheet.copy(alpha = if (expressive) 0.98f else 0.96f),
        border = BorderStroke(
            if (expressive) 0.85.dp else 1.dp,
            if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.16f),
        ),
        shadowElevation = 8.dp,
        tonalElevation = if (expressive) 0.dp else 4.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (nav != null) {
                val progress = nav.progress
                val next = nav.nextManeuver
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(interfaceAccent.copy(alpha = if (expressive) (if (dark) 0.15f else 0.10f) else 0.12f))
                        .clickable {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onReturnToNav()
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val (navBg, navTint) = if (expressive) m3IconColors(0x2563EB) else (interfaceAccent to interfaceOnAccent)
                    Box(
                        Modifier
                            .size(if (expressive) 38.dp else 32.dp)
                            .clip(if (expressive) CircleShape else RoundedCornerShape(10.dp))
                            .background(navBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            next?.let { maneuverIcon(it.type) } ?: Icons.Filled.Navigation,
                            null,
                            tint = navTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        val headline = next?.let(Banner::headline) ?: nav.destination.name
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            progress?.distanceToNext?.takeIf { it > 0 }?.let { dist ->
                                Text(
                                    Fmt.distance(dist),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = interfaceAccentText,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                headline,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (!nav.following || progress?.remainingSeconds != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(interfaceSheet.copy(alpha = 0.88f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            if (!nav.following) {
                                Icon(
                                    Icons.Filled.MyLocation,
                                    kt("Return to navigation", "Zpět k navigaci"),
                                    tint = interfaceAccentText,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                            progress?.remainingSeconds?.let { rem ->
                                Text(
                                    Fmt.duration(rem),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = interfaceAccentText,
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val (sIconBg, sIconTint) = if (expressive) {
                    m3IconColors(if (search.parking) 0x2563EB else if (isFuel) 0xEA580C else 0x0F766E)
                } else (interfaceSurface to interfaceAccentText)
                Box(
                    Modifier
                        .size(if (expressive) 38.dp else 30.dp)
                        .clip(CircleShape)
                        .background(sIconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        when {
                            search.parking -> Icons.Filled.LocalParking
                            isFuel -> Icons.Filled.LocalGasStation
                            else -> Icons.Filled.Search
                        },
                        null,
                        tint = sIconTint,
                        modifier = Modifier.size(if (expressive) 19.dp else 16.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (search.parking) kt("Parking near destination", "Parkování u cíle")
                        else search.query.replaceFirstChar { it.titlecase() },
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!search.loading && search.visibleResults.isNotEmpty()) {
                        Text(
                            kt("${search.visibleResults.size} along route", "${search.visibleResults.size} po trase"),
                            fontSize = 11.5.sp,
                            color = secondaryText,
                            maxLines = 1,
                        )
                    }
                }
                if (!search.parking) {
                    Surface(
                        onClick = {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onEditSearch()
                        },
                        shape = CircleShape,
                        color = if (expressive) interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f) else interfaceSurface,
                        border = if (expressive) BorderStroke(0.85.dp, interfaceAccent.copy(alpha = 0.34f)) else null,
                    ) {
                        Text(
                            localizeLabel("Search"),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = interfaceAccentText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
                if (expressive) {
                    M3TopCircleButton(
                        icon = Icons.Filled.Close,
                        contentDescription = kt("Close stop search", "Zavřít hledání"),
                        onClick = onClose,
                    )
                } else {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(interfaceSurface)
                            .tap(onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, kt("Close stop search", "Zavřít hledání"), tint = primaryText, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun StopMapOverlay(model: AppModel, showMapbox: Boolean) {
    val search = model.stopSearch ?: return
    val assistant = AssistantSettings.session
    LaunchedEffect(assistant, search.id) {
        if (search.assisted && assistant?.id != search.assistantSessionId) model.closeStopSearch()
    }
    val startPanel = if (model.nav != null && !search.parking && AppSettings.stopSearchStartView == StopSearchStartView.MAP_AHEAD) StopPanel.MAP else StopPanel.HALF
    var panel by rememberSaveable(search.id) { mutableStateOf(startPanel) }
    var returnPanel by rememberSaveable(search.id) { mutableStateOf(StopPanel.HALF) }
    val list = key(search.id) { rememberLazyListState() }
    var scrollReqSeq by remember(search.id) { mutableIntStateOf(0) }
    var scrollToPlaceRequest by remember(search.id) { mutableStateOf<Pair<Int, String>?>(null) }
    var cardDragUpPx by remember(search.id) { mutableFloatStateOf(0f) }
    var cardDraggingToList by remember(search.id) { mutableStateOf(false) }
    var cardDragBaseHeightPx by remember(search.id) { mutableFloatStateOf(0f) }
    fun expandList(focusPlaceId: String? = null) {
        val targetId = focusPlaceId ?: search.selected?.place?.id
        if (targetId != null) scrollToPlaceRequest = (++scrollReqSeq) to targetId
        if (panel == StopPanel.FULL) return
        returnPanel = panel
        panel = StopPanel.FULL
    }
    LaunchedEffect(search.selected?.place?.id) {
        if (search.selected != null) panel = StopPanel.MAP
        cardDraggingToList = false
        cardDragUpPx = 0f
    }
    LaunchedEffect(panel) {
        if (panel != StopPanel.MAP) {
            cardDraggingToList = false
            cardDragUpPx = 0f
        }
    }
    LaunchedEffect(model.stopPanelRequest) {
        val req = model.stopPanelRequest?.second ?: return@LaunchedEffect
        when (req) {
            "FULL" -> {
                if (panel != StopPanel.FULL) returnPanel = panel
                panel = StopPanel.FULL
            }
            "HALF" -> panel = StopPanel.HALF
            "MAP" -> panel = StopPanel.MAP
        }
    }
    LaunchedEffect(model.stopListScrollRequest) {
        val targetId = model.stopListScrollRequest?.second ?: return@LaunchedEffect
        scrollToPlaceRequest = (++scrollReqSeq) to targetId
        val idx = search.visibleResults.indexOfFirst { it.place.id == targetId }
        if (idx >= 0) list.animateScrollToItem(idx)
    }
    androidx.activity.compose.BackHandler {
        when (panel) {
            StopPanel.FULL -> panel = returnPanel
            StopPanel.HALF -> panel = StopPanel.MAP
            StopPanel.MAP -> model.closeStopSearch()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val height = maxHeight
        val density = androidx.compose.ui.platform.LocalDensity.current
        val fullHeightPx = with(density) { height.toPx() }.coerceAtLeast(1f)
        val selected = search.selected
        val hasResults = !search.loading && search.results.isNotEmpty()
        val cardLiftActive = hasResults && selected != null && panel == StopPanel.MAP && cardDraggingToList && cardDragUpPx > 0f
        val fallbackCardHeightPx = with(density) { 180.dp.toPx() }
        val cardLiftHeightPx = ((if (cardDragBaseHeightPx > 0f) cardDragBaseHeightPx else fallbackCardHeightPx) + cardDragUpPx)
            .coerceIn(fallbackCardHeightPx * 0.6f, fullHeightPx)
        val liftFadeSpanPx = with(density) { 36.dp.toPx() }.coerceAtLeast(1f)
        val liftRevealProgress = if (cardLiftActive) (cardDragUpPx / liftFadeSpanPx).coerceIn(0f, 1f) else 0f
        val hideTopChrome = panel == StopPanel.FULL || (cardLiftActive && cardLiftHeightPx >= fullHeightPx * 0.78f)
        // Hide top chrome smoothly when results sheet expands all the way to FULL
        androidx.compose.animation.AnimatedVisibility(
            visible = !hideTopChrome,
            modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 6.dp),
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(210)) { -it / 2 },
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)) +
                androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(160)) { -it / 2 },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactNavStopHeader(
                    nav = model.nav,
                    search = search,
                    onEditSearch = { model.addingStop = true },
                    onReturnToNav = model::returnFromStopPreview,
                    onClose = { model.closeStopSearch() },
                )
                if (showMapbox) MapboxAttribution(Modifier.padding(start = 4.dp))
            }
        }
        if (hasResults && selected != null && panel == StopPanel.MAP) {
            val ordered = remember(search.results, search.onlyOpen, search.onHighwayOnly, search.sameSideOnly) { search.visibleResults }
            val selectedIndex = ordered.indexOfFirst { it.place.id == selected.place.id }.coerceAtLeast(0)
            val pager = rememberPagerState(initialPage = selectedIndex) { ordered.size }
            val currentSelection by rememberUpdatedState(search.selected?.place?.id)
            val latestOrdered by rememberUpdatedState(ordered)
            var expandedCardId by rememberSaveable(search.id) { mutableStateOf<String?>(null) }
            val cardHeights = remember(search.id) { mutableStateMapOf<String, Int>() }
            val pagerHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            val pagerExpressive = isM3Expressive()
            LaunchedEffect(pager, ordered, pagerExpressive) {
                snapshotFlow { pager.settledPage }.drop(1).collect { page ->
                    if (pagerExpressive) pagerHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    ordered.getOrNull(page)?.let { candidate ->
                        if (candidate.place.id != expandedCardId) expandedCardId = null
                        if (candidate.place.id != currentSelection) model.showStopPin(candidate)
                    }
                }
            }
            LaunchedEffect(pager, selectedIndex) {
                // A pin tap changes pages, but a pager drag must not restart its own animation.
                if (!pager.isScrollInProgress && pager.currentPage != selectedIndex) pager.scrollToPage(selectedIndex)
            }
            val currentHeightPx = ordered.getOrNull(pager.currentPage)?.place?.id?.let { cardHeights[it] } ?: 0
            val offsetFraction = pager.currentPageOffsetFraction
            val neighborIndex = when {
                offsetFraction > 0.001f -> pager.currentPage + 1
                offsetFraction < -0.001f -> pager.currentPage - 1
                else -> pager.currentPage
            }
            val neighborHeightPx = ordered.getOrNull(neighborIndex)?.place?.id?.let { cardHeights[it] }
            val targetCardHeightPx = interpolatedStopCardHeightPx(currentHeightPx, neighborHeightPx, offsetFraction)
            val pillHeightAnim = remember(search.id) { androidx.compose.animation.core.Animatable(0f) }
            var lastTrackedPage by remember(search.id) { mutableIntStateOf(pager.currentPage) }
            LaunchedEffect(targetCardHeightPx, pager.currentPage, pager.isScrollInProgress) {
                if (targetCardHeightPx <= 0f) return@LaunchedEffect
                val shouldSpring = shouldSpringStopPillHeight(
                    previousHeightPx = pillHeightAnim.value,
                    previousPage = lastTrackedPage,
                    currentPage = pager.currentPage,
                    isScrollInProgress = pager.isScrollInProgress,
                )
                lastTrackedPage = pager.currentPage
                if (shouldSpring) {
                    pillHeightAnim.animateTo(
                        targetValue = targetCardHeightPx,
                        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 560f),
                    )
                } else {
                    pillHeightAnim.snapTo(targetCardHeightPx)
                }
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .pointerInput(search.id, fullHeightPx) {
                        var rawDragY = 0f
                        val tracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = {
                                rawDragY = 0f
                                tracker.resetTracking()
                            },
                            onDragCancel = {
                                cardDraggingToList = false
                                cardDragUpPx = 0f
                            },
                            onDragEnd = {
                                val currentId = latestOrdered.getOrNull(pager.currentPage)?.place?.id ?: currentSelection
                                if (cardDraggingToList) {
                                    val velocityY = tracker.calculateVelocity().y
                                    val baseH = cardDragBaseHeightPx.takeIf { it > 0f } ?: 180.dp.toPx()
                                    val currentSheetH = (baseH + cardDragUpPx).coerceIn(baseH, fullHeightPx)
                                    val projected = currentSheetH - velocityY * 0.18f
                                    val openThreshold = 48.dp.toPx()
                                    val flingOpen = -380.dp.toPx()
                                    if (cardDragUpPx >= openThreshold || velocityY <= flingOpen) {
                                        if (currentId != null) scrollToPlaceRequest = (++scrollReqSeq) to currentId
                                        val halfPx = fullHeightPx * 0.46f
                                        val toFull = projected >= (halfPx + fullHeightPx) * 0.48f || velocityY <= -900.dp.toPx()
                                        returnPanel = StopPanel.MAP
                                        cardDraggingToList = false
                                        cardDragUpPx = 0f
                                        panel = if (toFull) StopPanel.FULL else StopPanel.HALF
                                    } else {
                                        cardDraggingToList = false
                                        cardDragUpPx = 0f
                                    }
                                } else if (rawDragY > 28.dp.toPx()) {
                                    expandedCardId = null
                                }
                            },
                        ) { change, delta ->
                            rawDragY += delta
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (rawDragY < 0f) {
                                change.consume()
                                val currentId = latestOrdered.getOrNull(pager.currentPage)?.place?.id ?: currentSelection
                                if (!cardDraggingToList) {
                                    cardDraggingToList = true
                                    val measured = currentId?.let { cardHeights[it]?.toFloat() } ?: 180.dp.toPx()
                                    cardDragBaseHeightPx = measured + 12.dp.toPx()
                                    if (currentId != null) scrollToPlaceRequest = (++scrollReqSeq) to currentId
                                }
                                cardDragUpPx = (-rawDragY).coerceIn(0f, fullHeightPx)
                            } else if (cardDraggingToList) {
                                change.consume()
                                cardDragUpPx = (-rawDragY).coerceAtLeast(0f)
                            }
                        }
                    }
                    .graphicsLayer {
                        if (cardLiftActive) {
                            translationY = -cardDragUpPx * 0.35f
                            alpha = (1f - liftRevealProgress).coerceIn(0f, 1f)
                        }
                    },
                contentPadding = PaddingValues(horizontal = if (ordered.size > 1) 20.dp else 12.dp),
                pageSpacing = 8.dp,
                verticalAlignment = Alignment.Bottom,
                key = { ordered[it].place.id },
            ) { page ->
                val candidate = ordered[page]
                val isExpanded = expandedCardId == candidate.place.id && pager.currentPage == page
                val expressiveCard = isM3Expressive()
                val pageOffset = kotlin.math.abs((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                Box(
                    Modifier
                        .padding(bottom = 12.dp)
                        .graphicsLayer {
                            if (expressiveCard && !AppSettings.reducedMotion) {
                                val s = 1f - 0.035f * pageOffset
                                scaleX = s; scaleY = s
                                alpha = 1f - 0.14f * pageOffset
                            }
                        }
                        .onSizeChanged { cardHeights[candidate.place.id] = it.height },
                ) {
                    val dark = LocalDark.current
                    val amoled = dark && interfaceSurface == Color.Black
                    val pillBg = if (expressiveCard && amoled) Color.Black else if (expressiveCard) interfaceSheet else interfaceSurface
                    val pillBdr = if (expressiveCard) BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)) else null
                    StopResultCard(search, candidate, search.results.indexOf(candidate) + 1, isExpanded,
                        toggle = { expandedCardId = if (isExpanded) null else candidate.place.id }, footer = {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 2.dp, bottom = 11.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = {
                                        if (expressiveCard) pagerHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        expandList(focusPlaceId = candidate.place.id)
                                    },
                                    shape = CircleShape,
                                    color = pillBg,
                                    border = pillBdr,
                                    modifier = Modifier.height(40.dp),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(Icons.Filled.ViewList, null, tint = interfaceAccentText, modifier = Modifier.size(17.dp))
                                        Text(kt("List", "Seznam"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1)
                                    }
                                }
                                Surface(
                                    onClick = {
                                        if (expressiveCard) pagerHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                        model.showStopOverview()
                                    },
                                    shape = CircleShape,
                                    color = pillBg,
                                    border = pillBdr,
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Map, kt("All results on map", "Všechny výsledky na mapě"), tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (ordered.size > 1) {
                                    Surface(
                                        shape = CircleShape,
                                        color = pillBg,
                                        border = pillBdr,
                                    ) {
                                        Text("${page + 1}/${ordered.size}", color = secondaryText, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                Row(
                                    Modifier
                                        .height(40.dp)
                                        .clip(CircleShape)
                                        .background(if (expressiveCard) interfaceAccent.copy(alpha = if (dark) 0.22f else 0.16f) else interfaceAccent)
                                        .then(if (expressiveCard) Modifier.border(1.dp, interfaceAccent.copy(alpha = 0.45f), CircleShape) else Modifier)
                                        .tap {
                                            if (expressiveCard) pagerHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                            model.acceptStop(candidate)
                                        }
                                        .padding(horizontal = 15.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    val addInk = if (expressiveCard) interfaceAccentText else interfaceOnAccent
                                    Icon(
                                        if (search.parking) Icons.Filled.Navigation else Icons.Filled.Add,
                                        null,
                                        tint = addInk,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Text(
                                        if (search.parking) kt("Drive here", "Jet sem") else kt("Add stop", "Přidat"),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = addInk,
                                        maxLines = 1,
                                    )
                                }
                            }
                        })
                }
            }
            BackToNavigationPill(
                visible = !cardLiftActive && model.nav?.following == false && pillHeightAnim.value > 0f,
                onClick = model::returnFromStopPreview,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = with(density) { pillHeightAnim.value.coerceAtLeast(0f).toDp() } + 10.dp),
            )
        }
        val showStopSheet = hasResults && (selected == null || panel != StopPanel.MAP || cardLiftActive)
        if (showStopSheet) {
            val sheetAllowPeek = selected == null
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        if (cardLiftActive) alpha = liftRevealProgress
                    },
            ) {
                StopResultsPanel(
                    search = search,
                    list = list,
                    setOnlyOpen = model::filterOpenStops,
                    setOnHighway = model::filterHighwayStops,
                    setSameSide = model::filterSameSideStops,
                    detent = when (panel) {
                        StopPanel.FULL -> SheetDetent.FULL
                        StopPanel.HALF -> SheetDetent.HALF
                        StopPanel.MAP -> if (sheetAllowPeek) SheetDetent.PEEK else SheetDetent.HALF
                    },
                    setDetent = { next ->
                        panel = when (next) {
                            SheetDetent.FULL -> {
                                if (panel != StopPanel.FULL) returnPanel = panel
                                StopPanel.FULL
                            }
                            SheetDetent.HALF -> StopPanel.HALF
                            SheetDetent.PEEK -> StopPanel.MAP
                        }
                    },
                    height = height,
                    allowPeek = sheetAllowPeek,
                    overrideHeightPx = if (cardLiftActive) cardLiftHeightPx else null,
                    scrollToPlaceRequest = scrollToPlaceRequest,
                    floatingAbove = if (model.nav != null) {
                        {
                            Box(Modifier.fillMaxWidth().padding(end = 6.dp), contentAlignment = Alignment.CenterEnd) {
                                BackToNavigationPill(
                                    visible = !hideTopChrome && model.nav?.following == false && (panel == StopPanel.HALF || (sheetAllowPeek && panel == StopPanel.MAP)),
                                    onClick = model::returnFromStopPreview,
                                )
                            }
                        }
                    } else null,
                    onExpandList = { expandList() },
                    close = if (sheetAllowPeek) null else ({ panel = StopPanel.MAP }),
                    overview = {
                        panel = StopPanel.MAP
                        model.showStopOverview()
                    },
                ) { candidate ->
                    model.showStopPin(candidate)
                    panel = StopPanel.MAP
                }
            }
        }
        if (!hasResults) Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)),
            horizontalAlignment = Alignment.End,
        ) {
            BackToNavigationPill(
                visible = !search.loading && model.nav?.following == false,
                onClick = model::returnFromStopPreview,
                modifier = Modifier.padding(end = 18.dp, bottom = 8.dp),
            )
            val expressiveBar = isM3Expressive()
            val barDark = LocalDark.current
            val barAmoled = barDark && interfaceSurface == Color.Black
            Surface(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(if (expressiveBar) 26.dp else 24.dp),
                color = if (expressiveBar && barAmoled) Color.Black else interfaceSheet.copy(alpha = 0.98f),
                border = BorderStroke(
                    if (expressiveBar) 0.85.dp else 1.dp,
                    if (expressiveBar) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.14f),
                ),
                shadowElevation = 8.dp,
                tonalElevation = if (expressiveBar) 0.dp else 4.dp,
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)) {
                    when {
                        search.loading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.4.dp, color = interfaceAccent)
                            Text(
                                if (search.parking) kt("Searching near destination…", "Hledám u cíle…")
                                else kt("Looking along your route…", "Hledám po trase…"),
                                fontWeight = FontWeight.Medium,
                                color = primaryText,
                            )
                        }
                        else -> Text(when {
                            search.parking -> kt("No parking found nearby.", "Poblíž se nenašlo žádné parkoviště.")
                            search.assistantFailed -> kt("AI search failed. Try again or use normal search.", "AI hledání selhalo. Zkuste to znovu nebo použijte běžné hledání.")
                            search.detoursUnavailable -> kt("The router could not verify detour times.", "Směrovač nedokázal ověřit časy zajížděk.")
                            search.maxDetour != null -> kt("No verified stops within +${search.maxDetour} min.", "Žádné ověřené zastávky do +${search.maxDetour} min.")
                            else -> kt("No stops found along the route.", "Po trase se nenašly žádné zastávky.")
                        }, color = primaryText, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun StopPinOverlay(model: AppModel, showMapbox: Boolean, center: () -> LatLng?) {
    MapPinOverlay("Add this stop", showMapbox, { model.finishStopPin() }) { center()?.let { model.finishStopPin(it) } }
}

@Composable
fun EndpointPinOverlay(model: AppModel, showMapbox: Boolean, center: () -> LatLng?) {
    val label = if (model.placingEndpoint == true) "Set destination" else "Set start"
    MapPinOverlay(label, showMapbox, { model.finishEndpointPin() }) { center()?.let(model::finishEndpointPin) }
}

@Composable
private fun MapPinOverlay(label: String, showMapbox: Boolean, cancel: () -> Unit, confirm: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = cancel)
    Box(Modifier.fillMaxSize()) {
        Icon(Icons.Filled.AddLocationAlt, kt("Pin position", "Poloha špendlíku"), tint = interfaceAccentText,
            modifier = Modifier.align(Alignment.Center).offset(y = (-15).dp).size(38.dp))
        if (showMapbox) MapboxAttribution(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 16.dp, top = 88.dp))
        Row(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).glass(RoundedCornerShape(24.dp), solid = true)
            .padding(start = 14.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(interfaceHighlight), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MyLocation, null, tint = interfaceOnHighlight, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(label, fontWeight = FontWeight.Bold, color = primaryText)
                Text(localizeLabel("Move the map to place the pin"), color = secondaryText, fontSize = KType.caption)
            }
            CircleIconButton(Icons.Filled.Close, description = localizeLabel("Cancel"), onClick = cancel)
        }
        Button(confirm, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(18.dp).heightIn(min = 52.dp)) {
            Icon(Icons.Filled.Check, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(label)
        }
    }
}

@Composable
fun DistanceMeasure(model: AppModel, modifier: Modifier = Modifier) {
    val (a, b) = model.measurement ?: return
    val meters = a.distanceTo(b)
    val walkMinutes = kotlin.math.round(meters / (4800.0 / 60.0)).toInt().coerceAtLeast(1)
    val subtitle = buildString {
        append(kt("Straight-line", "Vzdušnou čarou"))
        if (meters in 50.0..25_000.0) {
            append(" · ")
            append(kt("~$walkMinutes min walk", "~$walkMinutes min pěšky"))
        }
    }
    val accent = interfaceAccent
    Surface(
        modifier = modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        color = interfaceSheet,
        shape = RoundedCornerShape(24.dp),
        shadowElevation = 10.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, secondaryText.copy(alpha = 0.18f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Straighten, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    Fmt.distance(meters),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                    maxLines = 1,
                )
                Text(
                    subtitle,
                    fontSize = KType.caption,
                    color = secondaryText,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(interfaceGround)
                    .clickable { model.measurement = null },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, kt("Clear measurement", "Zavřít měření"), tint = secondaryText, modifier = Modifier.size(18.dp))
            }
        }
    }
}
