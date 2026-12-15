@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.ui.res.stringResource
import app.kite.R
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.kite.*
import app.kite.core.*
import java.util.Locale
import kotlinx.coroutines.delay

private enum class BrowseSheetKind { MAP, RESULTS, PLACE }
private data class BrowseSheetFrame(val kind: BrowseSheetKind, val place: Place?, val detent: SheetDetent)

/** The map page: a big "Where to?" bar, Home and Work one tap away, and the results or place sheet. */
@Composable
fun BrowseOverlay(model: AppModel, showMapbox: Boolean) {
    val resultScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(model.browseListScrollRequest) {
        val targetId = model.browseListScrollRequest?.second ?: return@LaunchedEffect
        val idx = model.visibleResults.indexOfFirst { it.id == targetId }
        if (idx >= 0) resultScroll.animateScrollToItem(idx)
    }
    LaunchedEffect(model.results, model.sort, model.openNowOnly, model.rating4Only, model.priceFilter) {
        resultScroll.scrollToItem(0)
    }
    val dark = LocalDark.current
    val ctx = LocalContext.current
    val s = AppSettings
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var previousQuery by rememberSaveable { mutableStateOf("") }
    fun openSearch() {
        if (searchOpen) return
        model.placesMenuExpanded = false
        s.searchSource = if (s.noGoogle) SearchSource.OSM else s.defaultSearchSource
        previousQuery = model.query
        model.query = ""
        model.typed("")
        searchOpen = true
    }
    val assistant = AssistantSettings.session
    var voiceQuery by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(model.searchPrompt) {
        if (model.consumeSearchPrompt()) openSearch()
    }
    val showCategories = model.placesMenuExpanded
    val horizon = remember { HorizonSurvey() }
    var horizonOpen by rememberSaveable { mutableStateOf(false) }
    // Which sheet is open (a place, or the results of a search) is one question; whether the map
    // is free is another. A line or vehicle page is no sheet of this kind: counting it as one
    // opened an empty results sheet ("0 results") under it.
    val hasSheet = model.selected != null || model.results.isNotEmpty()
    val idle = !hasSheet && model.transitDetail == null
    SideEffect { model.browseSearchOpen = searchOpen }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight
        val placePeekHeight = minOf(118.dp, full * 0.32f)
        val reducedMotion = s.reducedMotion
        val controlsAlphaState = animateFloatAsState(
            targetValue = if (idle) 1f else 0f,
            animationSpec = tween(if (reducedMotion) 0 else 125, easing = FastOutSlowInEasing),
            label = "Map controls visibility",
        )
        val controlsVisible by remember { derivedStateOf { idle || controlsAlphaState.value > 0.01f } }
        val risk = model.areaRisk
        val showRisk = s.wazeOn && s.wazePolice && s.policeRisk && risk != null && PoliceRisk.level(risk) != PoliceRisk.Level.LOW
        val bottomClearance = 72.dp
        val topClearance = if (model.resumeOffer != null) 256.dp else 156.dp

        var showVehicleSheet by remember { mutableStateOf(false) }

        if (controlsVisible) {
            val effectiveLayout = if (s.parking != null && MapControlId.PARKING !in s.browseControlsLayout) {
                s.browseControlsLayout.withAdded(MapControlId.PARKING, MapControlMode.BROWSE)
            } else s.browseControlsLayout
            val visibleBrowseIds = buildSet {
                add(MapControlId.LAYERS)
                add(MapControlId.ZOOM_IN)
                add(MapControlId.ZOOM_OUT)
                add(MapControlId.MAP_LOOK)
                add(MapControlId.COMPASS)
                add(MapControlId.VEHICLE_PROFILE)
                add(MapControlId.FUEL_SEARCH)
                add(MapControlId.MEASURE)
                add(MapControlId.SPEED_CAMS)
                add(MapControlId.SATELLITE)
                add(MapControlId.NIGHT_MAP)
                if (!s.noGoogle) add(MapControlId.STREET_VIEW)
                add(MapControlId.TRANSIT)
                add(MapControlId.DEPARTURES)
                if (s.parkingButton || s.parking != null || MapControlId.PARKING in s.browseControlsLayout) add(MapControlId.PARKING)
                if (showRisk) add(MapControlId.POLICE_RISK)
                add(MapControlId.MY_LOCATION)
                if (assistant != null) add(MapControlId.ASK_AI_VOICE)
            }
            FloatingMapControlsLayer(
                layout = effectiveLayout,
                visibleIds = visibleBrowseIds,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = controlsAlphaState.value }
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = topClearance, bottom = bottomClearance, start = 16.dp, end = 16.dp),
                controlSize = 48.dp,
            ) { placed ->
                when (placed.id) {
                    MapControlId.ASK_AI_VOICE -> MapFab(
                        MapControlIcons.voiceAiIcon(model.voiceAssistantOpen),
                        size = 48.dp,
                        tint = if (model.voiceAssistantOpen) interfaceAccentText else null,
                        controlId = placed.id,
                        preserveIcon = true,
                        modifier = Modifier.semantics {
                            contentDescription = if (model.voiceAssistantOpen) kt("Close Voice AI", "Zavřít hlasovou AI") else MapControlId.ASK_AI_VOICE.label
                        },
                        onClick = { model.voiceAssistantOpen = !model.voiceAssistantOpen },
                    )
                    MapControlId.LAYERS -> MapFab(Icons.Outlined.Layers, size = 48.dp, controlId = placed.id) {
                        model.placesMenuExpanded = false
                        model.showLayers = true
                    }
                    MapControlId.TRANSIT -> MapFab(Icons.Filled.DirectionsBus, size = 48.dp,
                        tint = if (s.transitLines) interfaceAccentText else null, controlId = placed.id) {
                        LayerPreset.set(MapLayer.TRANSIT, !s.transitLines)
                    }
                    MapControlId.DEPARTURES -> MapFab(Icons.Filled.DirectionsTransit, size = 48.dp, controlId = placed.id) { model.openNearbyDepartures() }
                    MapControlId.PARKING -> MapFab(Icons.Filled.LocalParking, size = 48.dp, tint = if (s.parking != null) interfaceAccentText else null, controlId = placed.id) {
                        val p = s.parking
                        if (p != null) model.select(p) else model.saveParking()
                    }
                    MapControlId.MAP_LOOK -> MapLookButton(model.browseLook, 48.dp) { model.cycleBrowseLook(ctx) }
                    MapControlId.COMPASS -> CompassButton({ model.mapHeading }, model.currentCompass, size = 48.dp, onClick = model::toggleBrowseCompass)
                    MapControlId.POLICE_RISK -> if (risk != null) PoliceRiskButton(risk, opensLeft = !placed.isLeft)
                    MapControlId.ZOOM_IN -> MapFab(Icons.Filled.Add, size = 48.dp, controlId = placed.id,
                        modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom in") }) { model.zoomBrowse(1) }
                    MapControlId.ZOOM_OUT -> MapFab(Icons.Filled.Remove, size = 48.dp, controlId = placed.id,
                        modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom out") }) { model.zoomBrowse(-1) }
                    MapControlId.STREET_VIEW -> MapFab(
                        Icons.Filled.Streetview,
                        size = 48.dp,
                        tint = if (s.streetViewCoverage) interfaceAccentText else null,
                        controlId = placed.id,
                    ) {
                        s.streetViewCoverage = !s.streetViewCoverage
                    }
                    MapControlId.VEHICLE_PROFILE -> MapFab(
                        Icons.Filled.Toll,
                        size = 48.dp,
                        tint = if (s.vehicleProfile != VehicleProfile.CAR_VIGNETTE) interfaceAccentText else null,
                        controlId = placed.id,
                    ) { showVehicleSheet = true }
                    MapControlId.FUEL_SEARCH -> MapFab(Icons.Filled.LocalGasStation, size = 48.dp, controlId = placed.id) {
                        model.search(kt("gas stations", "čerpací stanice"), kt("Fuel", "Benzínky"))
                    }
                    MapControlId.MEASURE -> MapFab(
                        Icons.Filled.Straighten,
                        size = 48.dp,
                        tint = if (model.measurement != null) interfaceAccentText else null,
                        controlId = placed.id,
                    ) {
                        if (model.measurement != null) {
                            model.measurement = null
                        } else {
                            val center = model.map?.cameraPosition?.target?.kite() ?: model.userLatLng
                            if (center != null) {
                                model.measurement = center to LatLng(center.lat + 0.0022, center.lng)
                            }
                        }
                    }
                    MapControlId.SPEED_CAMS -> MapFab(
                        Icons.Filled.Speed,
                        size = 48.dp,
                        tint = if (s.mapSpeedCameras) interfaceAccentText else null,
                        controlId = placed.id,
                    ) { s.mapSpeedCameras = !s.mapSpeedCameras }
                    MapControlId.SATELLITE -> MapFab(
                        Icons.Filled.SatelliteAlt,
                        size = 48.dp,
                        tint = if (s.satellite) interfaceAccentText else null,
                        controlId = placed.id,
                    ) { s.satellite = !s.satellite }
                    MapControlId.NIGHT_MAP -> {
                        val isDarkNow = s.mapStyleMode == MapStyleMode.DARK || (s.mapStyleMode != MapStyleMode.LIGHT && dark)
                        MapFab(
                            MapControlIcons.nightMapIcon(isDarkNow),
                            size = 48.dp,
                            controlId = placed.id,
                            preserveIcon = true,
                        ) {
                            s.mapStyleMode = if (isDarkNow) MapStyleMode.LIGHT else MapStyleMode.DARK
                        }
                    }
                    MapControlId.MY_LOCATION -> LocateButton(model, enabled = idle)
                    else -> Unit
                }
            }
        }
        if (showVehicleSheet) {
            VehicleVignetteSheet(model) { showVehicleSheet = false }
        }
        AnimatedVisibility(
            visible = idle,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 132.dp),
            enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
            exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 2 },
        ) { WazeMapChips(model) }

        val place = model.selected
        val sheetKind = when {
            place != null -> BrowseSheetKind.PLACE
            hasSheet -> BrowseSheetKind.RESULTS
            else -> BrowseSheetKind.MAP
        }
        val expressive = isM3Expressive()
        AnimatedContent(
            targetState = BrowseSheetFrame(sheetKind, place, model.detent),
            contentKey = { it.kind },
            modifier = Modifier.align(Alignment.BottomCenter),
            contentAlignment = Alignment.BottomCenter,
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None).using(sizeTransform = null)
                else if (expressive) {
                    val changingSheets = initialState.kind != BrowseSheetKind.MAP && targetState.kind != BrowseSheetKind.MAP
                    val enter = slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.82f, stiffness = 480f)) {
                        if (changingSheets) it / 12 else it / 3
                    } + fadeIn(tween(150))
                    val exit = slideOutVertically(tween(130, easing = FastOutSlowInEasing)) {
                        if (changingSheets) it / 10 else it * 2 / 3
                    } + fadeOut(tween(110))
                    (enter togetherWith exit).using(sizeTransform = null)
                } else {
                    val changingSheets = initialState.kind != BrowseSheetKind.MAP && targetState.kind != BrowseSheetKind.MAP
                    val enter = slideInVertically(tween(155, easing = androidx.compose.animation.core.LinearOutSlowInEasing)) { if (changingSheets) it / 14 else it / 4 }
                    val exit = slideOutVertically(tween(120, easing = FastOutSlowInEasing)) { if (changingSheets) it / 10 else it * 2 / 3 }
                    ((enter + fadeIn(tween(150))) togetherWith (exit + fadeOut(tween(100)))).using(sizeTransform = null)
                }
            },
            label = "Map place sheet",
        ) { frame ->
            val active = frame.kind == sheetKind
            val interaction = if (active) Modifier else Modifier.clearAndSetSemantics { }
            Box(interaction) {
                val detent = if (active) model.detent else frame.detent
                when (frame.kind) {
                    BrowseSheetKind.PLACE -> {
                        val shown = checkNotNull(frame.place)
                        key(shown.id) {
                            val peekContent = detent == SheetDetent.PEEK
                            var dragFraction by remember { mutableFloatStateOf(if (peekContent) 0f else 1f) }
                            val revealing = !peekContent || dragFraction > 0.02f
                            var showBody by remember { mutableStateOf(revealing) }
                            LaunchedEffect(revealing) {
                                if (!revealing) {
                                    delay((MAP_CARD_MOTION_MS + 40L).coerceAtLeast(180L))
                                    showBody = false
                                } else {
                                    showBody = true
                                }
                            }
                            val peekProgress by animateFloatAsState(
                                targetValue = if (peekContent) 1f else 0f,
                                animationSpec = tween(if (reducedMotion) 0 else MAP_CARD_MOTION_MS, easing = FastOutSlowInEasing),
                                label = "placePeek",
                            )
                            val livePeekProgress = (peekProgress * (1f - dragFraction)).coerceIn(0f, 1f)
                            Box {
                                val extraTop = when (s.placeActionBarStyle) {
                                    PlaceActionBarStyle.INK, PlaceActionBarStyle.AIR -> 0f
                                    PlaceActionBarStyle.BOLD_TOP -> 40f
                                    PlaceActionBarStyle.M3_TONAL -> 18f
                                    PlaceActionBarStyle.COMPACT_ROW -> -12f
                                    PlaceActionBarStyle.HERO_PILL -> 0f
                                }
                                val targetCardDp = when {
                                    s.placePhotoStyle == PlacePhotoStyle.HIDDEN -> (if (s.placeCardStyle == PlaceCardStyle.MINIMAL) 265f else 315f) + extraTop
                                    s.placeCardStyle == PlaceCardStyle.MINIMAL -> 386f + extraTop
                                    s.placeCardStyle == PlaceCardStyle.COMPACT -> 392f + extraTop
                                    s.placeCardStyle == PlaceCardStyle.HORIZON -> 426f + extraTop
                                    s.placeCardStyle == PlaceCardStyle.EDITORIAL -> 448f + extraTop
                                    s.placeCardStyle == PlaceCardStyle.BOLD -> 454f + extraTop
                                    s.placePhotoStyle == PlacePhotoStyle.STRIP -> 386f + extraTop
                                    else -> 434f + extraTop
                                }
                                val placeHalf = (targetCardDp / full.value.coerceAtLeast(1f)).coerceIn(0.36f, 0.56f)
                                BottomSheet(detent, { if (active) { model.detent = it; model.nudgeCameraForSheetDetent(it) } }, full, placePeekHeight, opaque = true,
                                    halfFraction = placeHalf,
                                    dismissOnDragFromExpanded = false, detentAnimationMillis = MAP_CARD_MOTION_MS, stablePeekContent = true, acceptsInput = active,
                                    onDragFraction = { dragFraction = it },
                                    onDismiss = { if (active) model.closePlace() },
                                    floatingAbove = if (active && detent != SheetDetent.FULL &&
                                        (model.wazeInfo != null ||
                                            model.placeIndoorPlan?.first == shown.id ||
                                            (s.placeShowFlyover && s.standardMap && s.activeMapboxToken != null && !s.satellite && CityBoundaryLookup.isGeographicCandidate(shown)))) {
                                        {
                                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                SheetWazeOverlay(model, detent)
                                                val showIndoor = model.placeIndoorPlan?.first == shown.id
                                                val showFlyover = s.placeShowFlyover && s.standardMap && s.activeMapboxToken != null && !s.satellite && CityBoundaryLookup.isGeographicCandidate(shown)
                                                if (showIndoor || showFlyover) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        if (showIndoor) {
                                                            Row(
                                                                Modifier
                                                                    .clip(CircleShape)
                                                                    .glass(CircleShape, solid = true)
                                                                    .tap { model.openIndoor(shown) }
                                                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                            ) {
                                                                Icon(Icons.Filled.Apartment, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                                                Text(kt("Indoor floors", "Patra uvnitř"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                                                            }
                                                        }
                                                        if (showFlyover) {
                                                            Row(
                                                                Modifier
                                                                    .clip(CircleShape)
                                                                    .glass(CircleShape, solid = true)
                                                                    .tap { model.startFlyover(shown) }
                                                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                            ) {
                                                                Icon(Icons.Filled.ViewInAr, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                                                Text(kt("3D Flyover", "3D Flyover"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = primaryText)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else null,
                                    header = {
                                        Box(Modifier.fillMaxWidth()) {
                                            if (revealing || showBody) {
                                                Box(Modifier.graphicsLayer {
                                                    alpha = (1f - livePeekProgress * 1.4f).coerceIn(0f, 1f)
                                                }) {
                                                    PlaceHeader(model, shown)
                                                }
                                            }
                                            if (peekContent || livePeekProgress > 0.01f) {
                                                Box(Modifier.align(Alignment.TopStart).graphicsLayer {
                                                    alpha = ((livePeekProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)
                                                }) {
                                                    PlacePeek(model, shown)
                                                }
                                            }
                                        }
                                    }, content = {
                                        if (showBody || revealing) PlaceBody(model, shown)
                                    })
                            }
                        }
                    }
                    BrowseSheetKind.RESULTS -> {
                        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        val resultsPeekHeight = minOf(78.dp + navBottom, full * 0.24f)
                        val peekContent = detent == SheetDetent.PEEK
                        var dragFraction by remember { mutableFloatStateOf(if (peekContent) 0f else 1f) }
                        val revealing = !peekContent || dragFraction > 0.02f
                        var showBody by remember { mutableStateOf(revealing) }
                        LaunchedEffect(revealing) {
                            if (!revealing) {
                                delay((MAP_CARD_MOTION_MS + 40L).coerceAtLeast(180L))
                                showBody = false
                            } else {
                                showBody = true
                            }
                        }
                        val peekProgress by animateFloatAsState(
                            targetValue = if (peekContent) 1f else 0f,
                            animationSpec = tween(if (reducedMotion) 0 else MAP_CARD_MOTION_MS, easing = FastOutSlowInEasing),
                            label = "resultsPeek",
                        )
                        val livePeekProgress = (peekProgress * (1f - dragFraction)).coerceIn(0f, 1f)
                        BottomSheet(
                            detent = detent,
                            onDetent = {
                                if (active) {
                                    model.detent = it
                                    model.nudgeCameraForSheetDetent(it)
                                }
                            },
                            containerHeight = full,
                            peekHeight = resultsPeekHeight,
                            opaque = true,
                            allowPeek = true,
                            detentAnimationMillis = MAP_CARD_MOTION_MS,
                            stablePeekContent = true,
                            acceptsInput = active,
                            onDragFraction = { dragFraction = it },
                            floatingAbove = if (active && detent != SheetDetent.FULL && model.wazeInfo != null) {
                                { SheetWazeOverlay(model, detent) }
                            } else null,
                            onDismiss = null,
                            header = {
                                Box(Modifier.fillMaxWidth()) {
                                    if (revealing || showBody) {
                                        Box(Modifier.graphicsLayer {
                                            alpha = (1f - livePeekProgress * 1.4f).coerceIn(0f, 1f)
                                        }) {
                                            ResultsHeader(model)
                                        }
                                    }
                                    if (peekContent || livePeekProgress > 0.01f) {
                                        Box(Modifier.align(Alignment.TopStart).graphicsLayer {
                                            alpha = ((livePeekProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)
                                        }) {
                                            ResultsPeek(model)
                                        }
                                    }
                                }
                            },
                            content = {
                                if (showBody || revealing) {
                                    Box(Modifier.fillMaxSize().graphicsLayer {
                                        alpha = (1f - livePeekProgress * 1.4f).coerceIn(0f, 1f)
                                    }) {
                                        ResultsList(model, list = resultScroll)
                                    }
                                }
                            },
                        )
                    }
                    BrowseSheetKind.MAP -> Unit
                }
            }
        }

        // A soft fade from the top edge of the screen into the map, behind the search bar only.
        if (model.transitDetail == null && (!hasSheet || model.detent != SheetDetent.FULL)) {
            val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            M3ProgressiveBlurScrim(top = true, gentle = true,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(statusTop + 92.dp))
        }
        if (model.transitDetail == null && (!hasSheet || model.detent != SheetDetent.FULL)) Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SearchBar(model, onOpen = ::openSearch)
            val commuteBucket by remember {
                derivedStateOf {
                    (model.userLatLng ?: LocationService.mapStartPosition())?.let {
                        (it.lat * 200).toInt() to (it.lng * 200).toInt()
                    }
                }
            }
            LaunchedEffect(idle, s.quickCommuteChips, s.home?.id, s.work?.id, s.defaultMode, commuteBucket) {
                if (idle && s.quickCommuteChips) model.refreshCommuteEtas()
            }
            @Composable
            fun SearchPillChip(
                label: String,
                icon: androidx.compose.ui.graphics.vector.ImageVector,
                active: Boolean = false,
                trailing: androidx.compose.ui.graphics.vector.ImageVector? = null,
                onClick: () -> Unit,
            ) {
                val dark = LocalDark.current
                Surface(
                    onClick = onClick,
                    shape = CircleShape,
                    color = if (active) interfaceAccent else interfaceSheet,
                    border = BorderStroke(
                        1.dp,
                        when {
                            active -> interfaceAccent
                            dark -> Color.White.copy(alpha = 0.14f)
                            else -> Color.Black.copy(alpha = 0.08f)
                        },
                    ),
                    shadowElevation = 6.dp,
                    tonalElevation = 4.dp,
                ) {
                    Row(
                        Modifier.padding(start = 7.dp, end = if (trailing != null) 9.dp else 12.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(if (active) interfaceOnAccent.copy(alpha = 0.18f) else interfaceAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, null, Modifier.size(15.dp), tint = if (active) interfaceOnAccent else interfaceAccentText)
                        }
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) interfaceOnAccent else primaryText,
                            maxLines = 1,
                        )
                        if (trailing != null) {
                            Icon(trailing, null, Modifier.size(16.dp), tint = if (active) interfaceOnAccent else secondaryText)
                        }
                    }
                }
            }
            @Composable
            fun CommuteChips() {
                if (!s.quickCommuteChips) return
                s.home?.let { home ->
                    val eta = model.homeEtaSeconds?.let { " · ${Fmt.shortDuration(it)}" }.orEmpty()
                    SearchPillChip(kt("Home", "Domů") + eta, Icons.Filled.Home) { model.openDirections(home) }
                }
                s.work?.let { work ->
                    val eta = model.workEtaSeconds?.let { " · ${Fmt.shortDuration(it)}" }.orEmpty()
                    SearchPillChip(kt("Work", "Práce") + eta, Icons.Filled.Work) { model.openDirections(work) }
                }
                for (stop in s.favoriteStops) {
                    val stopIcon = when (app.kite.core.TransitMapStop.vehicle(stop)) {
                        app.kite.core.TransitLeg.Vehicle.TRAM -> Icons.Filled.Tram
                        app.kite.core.TransitLeg.Vehicle.TRAIN -> Icons.Filled.Train
                        app.kite.core.TransitLeg.Vehicle.METRO -> Icons.Filled.Subway
                        else -> Icons.Filled.DirectionsBus
                    }
                    SearchPillChip(stop.name, stopIcon) { model.openSaved(stop) }
                }
            }
            @Composable
            fun LiveTransitModeStrip() {
                val dark = LocalDark.current
                val activeModes = s.transitVisibleModes
                val allModes = app.kite.core.TransitModeFilter.entries.toSet()
                val allOn = activeModes.size == allModes.size
                @Composable
                fun ModeCircle(
                    icon: androidx.compose.ui.graphics.vector.ImageVector,
                    desc: String,
                    active: Boolean,
                    activeColor: Color = interfaceAccent,
                    activeInk: Color = interfaceOnAccent,
                    onDoubleClick: (() -> Unit)? = null,
                    onClick: () -> Unit,
                ) {
                    val bg = if (active) {
                        if (dark) activeColor.copy(alpha = 0.92f) else activeColor
                    } else {
                        if (dark && interfaceSheet == Color.Black) Color.Black else interfaceSheet
                    }
                    val fg = if (active) {
                        activeInk
                    } else {
                        if (dark) Color(0xFFCBD5E1) else primaryText.copy(alpha = 0.85f)
                    }
                    val borderCol = if (active) {
                        if (dark) Color.White.copy(alpha = 0.24f) else Color.Transparent
                    } else {
                        if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
                    }
                    Surface(
                        shape = CircleShape,
                        color = bg,
                        border = BorderStroke(1.dp, borderCol),
                        shadowElevation = 5.dp,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .combinedClickable(onClick = onClick, onDoubleClick = onDoubleClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, desc, tint = fg, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                ModeCircle(
                    icon = Icons.Filled.Sensors,
                    desc = if (s.liveTransitVehicles) kt("Hide live vehicles", "Skrýt živá vozidla")
                        else kt("Show live vehicles", "Zobrazit živá vozidla"),
                    active = s.liveTransitVehicles,
                    activeColor = interfaceAccent,
                ) {
                    app.kite.LayerPreset.set(app.kite.MapLayer.LIVE_VEHICLES, !s.liveTransitVehicles)
                }
                // Publiť-style icon-only circular mode bar: tap All to select all, tap again / double-tap to clear all.
                ModeCircle(
                    icon = Icons.Filled.GridView,
                    desc = kt("All transit modes", "Všechny druhy dopravy"),
                    active = allOn,
                    activeColor = interfaceAccent,
                    activeInk = interfaceOnAccent,
                    onDoubleClick = { s.transitVisibleModes = emptySet() },
                ) {
                    s.transitVisibleModes = if (allOn) emptySet() else allModes
                }
                val modeItems = listOf(
                    Triple(app.kite.core.TransitModeFilter.TRAIN, Icons.Filled.Train, kt("Train", "Vlak")),
                    Triple(app.kite.core.TransitModeFilter.METRO, Icons.Filled.Subway, kt("Metro", "Metro")),
                    Triple(app.kite.core.TransitModeFilter.TRAM, Icons.Filled.Tram, kt("Tram", "Tramvaj")),
                    Triple(app.kite.core.TransitModeFilter.BUS, Icons.Filled.DirectionsBus, kt("Bus", "Autobus")),
                    Triple(app.kite.core.TransitModeFilter.FERRY, Icons.Filled.DirectionsBoat, kt("Ferry", "Loď")),
                    Triple(app.kite.core.TransitModeFilter.CABLE, Icons.Filled.Terrain, kt("Cable", "Lanovka")),
                )
                for ((mode, icon, label) in modeItems) {
                    val group = if (mode == app.kite.core.TransitModeFilter.BUS) {
                        setOf(app.kite.core.TransitModeFilter.BUS, app.kite.core.TransitModeFilter.TROLLEYBUS)
                    } else setOf(mode)
                    val on = mode in activeModes
                    val modeColor = Color(
                        app.kite.core.TransitColors.symbolColorInt(
                            mode.name,
                            app.kite.core.TransitLeg.Vehicle.of(mode.name),
                            dark,
                        )
                    )
                    ModeCircle(
                        icon = icon,
                        desc = label,
                        active = on,
                        activeColor = modeColor,
                        activeInk = guidanceInk(modeColor),
                    ) {
                        s.transitVisibleModes = if (on) activeModes - group else activeModes + group
                    }
                }
            }
            var liveMapZoom by remember { mutableDoubleStateOf(model.visibleCamera?.invoke()?.zoom ?: 15.0) }
            LaunchedEffect(idle, s.liveTransitVehicles, s.transitLines) {
                if (idle && (s.liveTransitVehicles || s.transitLines)) {
                    while (true) {
                        liveMapZoom = model.visibleCamera?.invoke()?.zoom ?: liveMapZoom
                        kotlinx.coroutines.delay(350)
                    }
                }
            }
            val svBarActive = s.streetViewCoverage && idle && !s.noGoogle
            val transitBarActive = idle && (s.liveTransitVehicles || s.transitLines)
            if (transitBarActive) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp).horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    LiveTransitModeStrip()
                }
            } else if (idle && !svBarActive && s.categoryMenu) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        SearchPillChip(
                            label = localizeLabel("Places"),
                            icon = Icons.Filled.Category,
                            active = showCategories,
                            trailing = if (showCategories) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        ) { model.placesMenuExpanded = !showCategories }
                        CommuteChips()
                    }
                    if (showMapbox) MapboxAttribution(Modifier.align(Alignment.End))
                    AnimatedVisibility(
                        visible = showCategories,
                        enter = expandVertically(androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)) + fadeIn(tween(150)),
                        exit = shrinkVertically(tween(150)) + fadeOut(tween(110)),
                    ) {
                        Column(
                            Modifier
                                .padding(top = 8.dp)
                                .fillMaxWidth()
                                .widthIn(max = 360.dp)
                                .heightIn(max = 340.dp)
                                .shadow(10.dp, RoundedCornerShape(24.dp))
                                .glass(RoundedCornerShape(24.dp), solid = true)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    kt("Nearby places", "Místa v okolí"),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryText,
                                )
                                Box(
                                    Modifier.size(26.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.14f))
                                        .tap { model.placesMenuExpanded = false },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = secondaryText, modifier = Modifier.size(15.dp))
                                }
                            }
                            Column(
                                Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                for (pair in Category.all.chunked(2)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                        for (category in pair) {
                                            Row(
                                                Modifier
                                                    .weight(1f)
                                                    .glossCard(RoundedCornerShape(15.dp))
                                                    .tap {
                                                        model.placesMenuExpanded = false
                                                        model.search(category.query, localizeLabel(category.label))
                                                    }
                                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Box(
                                                    Modifier.size(28.dp).clip(RoundedCornerShape(9.dp))
                                                        .background(interfaceAccent.copy(alpha = 0.16f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(category.icon, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                                                }
                                                Text(
                                                    localizeLabel(category.label),
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = primaryText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (idle && !svBarActive) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    CommuteChips()
                    Category.all.forEach { category ->
                        SearchPillChip(localizeLabel(category.label), category.icon) {
                            model.search(category.query, localizeLabel(category.label))
                        }
                    }
                }
            }
            if ((svBarActive || transitBarActive) && (!showCategories || svBarActive) && !searchOpen) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (s.wazeOn && s.wazeOnMap) {
                        Surface(onClick = {
                            val muted = !model.alertsMuted
                            if (transitBarActive) model.muteTransitAlerts = muted
                            if (svBarActive) model.muteStreetAlerts = muted
                        }, shape = CircleShape,
                            color = interfaceSurface, shadowElevation = 3.dp) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.NotificationsOff, null, Modifier.size(15.dp), tint = interfaceAccentText)
                                Text(if (model.alertsMuted) kt("Show alerts", "Zobrazit hlášení") else kt("Hide alerts", "Skrýt hlášení"), Modifier.padding(start = 5.dp), color = primaryText,
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (svBarActive) {
                        Surface(
                            onClick = { s.streetViewCoverage = false },
                            shape = CircleShape,
                            color = interfaceAccent.copy(alpha = 0.95f),
                            shadowElevation = 5.dp,
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Filled.Streetview, null, tint = interfaceOnAccent, modifier = Modifier.size(15.dp))
                                Text(
                                    kt("Street View", "Street View"),
                                    color = interfaceOnAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Icon(Icons.Filled.Close, kt("Turn off", "Vypnout"), tint = interfaceOnAccent.copy(alpha = 0.9f), modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    if (transitBarActive && liveMapZoom < KiteMap.TRANSIT_STOPS_ZOOM) {
                        Surface(
                            shape = CircleShape,
                            color = interfaceSheet,
                            border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.22f)),
                            shadowElevation = 5.dp,
                        ) {
                            Text(
                                kt("Zoom in to see stops", "Přibližte mapu a uvidíte zastávky"),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText,
                            )
                        }
                    }
                    val iconsHidden = model.hideMapPois
                    Surface(
                        onClick = { model.toggleActiveLayerHideIcons() },
                        shape = CircleShape,
                        color = if (iconsHidden) interfaceAccent else interfaceSheet,
                        border = BorderStroke(1.dp, if (iconsHidden) Color.Transparent else secondaryText.copy(alpha = 0.22f)),
                        shadowElevation = 5.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                if (iconsHidden) Icons.Filled.VisibilityOff else Icons.Filled.Place,
                                null,
                                tint = if (iconsHidden) interfaceOnAccent else interfaceAccentText,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                if (iconsHidden) kt("Icons off", "Ikonky skryty") else kt("Hide icons", "Skrýt ikonky"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (iconsHidden) interfaceOnAccent else primaryText,
                            )
                        }
                    }
                }
            }
            if (showMapbox && model.transitDetail == null && (!idle || !s.categoryMenu || transitBarActive))
                MapboxAttribution(Modifier.align(Alignment.End).padding(end = 16.dp))
            AnimatedVisibility(
                visible = model.selected == null && model.canSearchHere && !model.searching,
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(170)) + scaleIn(tween(180), initialScale = 0.92f),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + scaleOut(tween(130), targetScale = 0.92f),
            ) {
                Button(onClick = model::searchHere) {
                    Icon(Icons.Filled.Search, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.search_here))
                }
            }
            AnimatedVisibility(
                visible = idle && s.rainRadar && !showCategories && !searchOpen,
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(170)) + expandVertically(tween(180)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(tween(140)),
            ) {
                RadarCaption(Modifier.padding(start = 16.dp, end = 68.dp), overview = model::showRadarOverview)
            }
            var showOutdoorPlanner by remember { mutableStateOf(false) }
            if (showOutdoorPlanner) {
                QuickOutdoorPlannerSheet(model = model, close = { showOutdoorPlanner = false })
            }
            AnimatedVisibility(
                visible = idle && (s.hikingTrails || s.bikeTrails) && !showCategories && !searchOpen,
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(170)) + expandVertically(tween(180)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(tween(140)),
            ) {
                val bikeOnly = s.bikeTrails && !s.hikingTrails
                Surface(
                    onClick = { showOutdoorPlanner = true },
                    shape = CircleShape,
                    color = interfaceSurface,
                    border = BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier.padding(start = 16.dp),
                ) {
                    Row(
                        Modifier.padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        M3IconBadge(
                            icon = if (bikeOnly) Icons.Filled.PedalBike else Icons.Filled.Hiking,
                            colorHex = if (bikeOnly) 0xD81B60 else 0x2E7D32,
                            size = 28.dp,
                            iconSize = 16.dp,
                        )
                        Text(
                            if (bikeOnly) kt("Plan bike ride", "Naplánovat výlet na kole")
                            else kt("Quick trail planner", "Plánovač výletu"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText,
                        )
                    }
                }
            }
            AnimatedContent(
                targetState = model.notice,
                transitionSpec = {
                    if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                    else (fadeIn(tween(170)) + slideInVertically(tween(180)) { -it / 3 }) togetherWith
                        (fadeOut(tween(120)) + slideOutVertically(tween(130)) { -it / 3 })
                },
                label = "notice banner",
            ) { n -> if (n != null) NoticeBanner(n) { model.notice = null } }
            StatusCards()
            // Kite closed in the middle of a drive: one big button to carry on.
            val trip = model.resumeOffer.takeIf { idle }
            AnimatedContent(
                targetState = trip,
                contentKey = { it != null },
                transitionSpec = {
                    if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                    else (fadeIn(tween(190)) + expandVertically(tween(200))) togetherWith
                        (fadeOut(tween(130)) + shrinkVertically(tween(150)))
                },
                label = "resume card",
            ) { savedTrip ->
                if (savedTrip != null) ResumeCard(savedTrip, onGo = { model.resumeTrip() }, onClose = { model.dismissResume() })
            }
        }
        if (s.horizonPeaksEnabled && s.horizonPeaksLayer && idle && !showCategories && !searchOpen && model.resumeOffer == null) {
            Surface(
                onClick = { horizonOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 14.dp, bottom = 104.dp),
                shape = CircleShape,
                color = interfaceSurface.copy(alpha = 0.95f),
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.45f)),
            ) {
                Row(
                    Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Landscape, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                    Text(kt("Peaks AR", "Vrcholy AR"), color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (DemoScript.step == "searchfocus") LaunchedEffect(Unit) { kotlinx.coroutines.delay(8000); openSearch() }
    androidx.activity.compose.BackHandler(enabled = !searchOpen && (hasSheet || showCategories)) {
        when {
            showCategories -> model.placesMenuExpanded = false
            model.selected != null && model.detent == SheetDetent.FULL -> model.detent = SheetDetent.HALF
            model.selected != null -> model.closePlace()
            else -> model.backFromSearch()
        }
    }
    if (searchOpen) {
        fun dismiss() {
            voiceQuery = null
            model.query = if (model.results.isNotEmpty()) previousQuery else ""
            model.typed("")
            searchOpen = false
        }
        Dialog(onDismissRequest = ::dismiss, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        )) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            val searchBackground = interfaceGround
            val dark = LocalDark.current
            DisposableEffect(window, searchBackground, dark) {
                window?.let {
                    it.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                    it.setWindowAnimations(R.style.Animation_KiteSearch)
                    it.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    it.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(searchBackground.toArgb()))
                    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(it, false)
                    androidx.core.view.ViewCompat.requestApplyInsets(it.decorView)
                    androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                onDispose { }
            }
            val keyboard = LocalSoftwareKeyboardController.current
            val finish = { keyboard?.hide(); searchOpen = false; voiceQuery = null }
            Column(Modifier.fillMaxSize().background(searchBackground).systemBarsPadding().imePadding().padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val session = AssistantSettings.session
                var aiMode by remember(session) { mutableStateOf(voiceQuery != null) }
                var aiSubmitNonce by remember(session) { mutableIntStateOf(if (voiceQuery != null) 1 else 0) }
                LaunchedEffect(voiceQuery) {
                    val vq = voiceQuery
                    if (vq != null && session != null) {
                        model.query = vq
                        aiMode = true
                        aiSubmitNonce++
                    }
                }
                androidx.activity.compose.BackHandler(enabled = aiMode) {
                    aiMode = false
                    voiceQuery = null
                }
                SearchBar(
                    model = model,
                    editing = true,
                    onOpen = {},
                    onBack = {
                        if (aiMode) {
                            aiMode = false
                            voiceQuery = null
                        } else {
                            keyboard?.hide()
                            dismiss()
                        }
                    },
                    finish = finish,
                    aiActive = aiMode && session != null,
                    onSubmitOverride = if (aiMode && session != null) ({
                        if (model.query.isNotBlank()) {
                            keyboard?.hide()
                            aiSubmitNonce++
                        }
                    }) else null,
                    onAssistant = if (session != null) ({
                        aiMode = !aiMode
                        if (!aiMode) voiceQuery = null
                    }) else null,
                )
                AnimatedVisibility(
                    visible = session != null && !aiMode && MapAssistant.suggest(model.query),
                    enter = fadeIn(tween(150)) + expandVertically(tween(170)),
                    exit = fadeOut(tween(110)) + shrinkVertically(tween(130)),
                ) {
                    Surface(
                        onClick = {
                            keyboard?.hide()
                            aiMode = true
                            aiSubmitNonce++
                        },
                        shape = CircleShape,
                        color = interfaceAccent.copy(alpha = 0.13f),
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.30f)),
                        modifier = Modifier.padding(horizontal = 14.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp), tint = interfaceAccentText)
                            Text(kt("Ask AI about this", "Zeptat se AI na tento dotaz"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                        }
                    }
                }
                AnimatedContent(
                    targetState = aiMode && session != null,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        if (AppSettings.reducedMotion) EnterTransition.None togetherWith ExitTransition.None
                        else (fadeIn(tween(190)) + slideInVertically(tween(210)) { it / 14 }) togetherWith
                            fadeOut(tween(120))
                    },
                    label = "search-ai-mode",
                ) { showingAi ->
                    if (showingAi && session != null) {
                        InlineSearchAiPanel(
                            model = model,
                            session = session,
                            query = model.query,
                            submitNonce = aiSubmitNonce,
                            onQueryChange = { q -> model.query = q },
                            onPlace = { place ->
                                voiceQuery = null
                                dismiss()
                                model.select(place)
                            },
                            onOpenOutingSheet = { prompt ->
                                voiceQuery = null
                                dismiss()
                                model.openOutingPlanner(prompt, autoSubmit = prompt.isNotBlank())
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        SuggestionsPanel(model, Modifier.fillMaxSize(), done = finish)
                    }
                }
            }
        }
    }
    if (horizonOpen && s.horizonPeaksEnabled && s.horizonPeaksLayer) HorizonView(model, horizon) { horizonOpen = false }
    LaunchedEffect(s.horizonPeaksEnabled, s.horizonPeaksLayer) {
        if (!s.horizonPeaksEnabled || !s.horizonPeaksLayer) horizonOpen = false
    }
}

/** "Centre on me", with sharing and parking on a long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocateButton(model: AppModel, enabled: Boolean = true) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box {
        val shape = mapControlButtonShape()
        Box(
            Modifier.size(48.dp).mapButtonSurface(shape).combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = interfaceAccent),
                enabled = enabled,
                onClick = { model.centerOnUser(ctx) },
                onLongClick = { menu = true },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MapControlIcons.iconFor(MapControlId.MY_LOCATION), "Centre on me", tint = mapControlIconTint(MapControlId.MY_LOCATION), modifier = Modifier.size(23.dp))
        }
        // A held finger on "Centre on me": what can be done with where I am, in the app's own sheet.
        if (menu) KiteMenuSheet(onDismiss = { menu = false }, title = localizeLabel("My location")) {
            model.userLatLng?.let { u ->
                item(Icons.Filled.Share, localizeLabel("Share my location")) {
                    ctx.share("https://maps.google.com/?q=${u.lat.plain()},${u.lng.plain()}")
                }
                item(Icons.Filled.ContentCopy, localizeLabel("Copy my coordinates")) {
                    ctx.copy(String.format(Locale.US, "%.6f, %.6f", u.lat, u.lng))
                }
            }
            item(Icons.Filled.LocalParking, localizeLabel("I parked here"), color = 0x2563EB) { model.saveParking() }
        }
    }
}

/** "Where to?": the one way into search, big enough to hit from a phone holder. */
@Composable
private fun SearchBar(
    model: AppModel, onOpen: () -> Unit, editing: Boolean = false,
    onBack: () -> Unit = model::backFromSearch, finish: () -> Unit = {},
    onAssistant: (() -> Unit)? = null,
    aiActive: Boolean = false,
    onSubmitOverride: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val requester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    if (editing) LaunchedEffect(Unit) {
        // Start the window transition before the keyboard starts its own animation.
        kotlinx.coroutines.delay(100)
        requester.requestFocus()
        keyboard?.show()
    }
    val voicePrompt = stringResource(R.string.where_to)
    val voice = rememberDictation({ finish(); model.search(it) }) {
        model.notice = kt("Voice input is unavailable on this phone.", "Hlasové zadávání není v tomto telefonu dostupné.")
    }
    val dark = LocalDark.current
    val expressive = isM3Expressive()
    val pillShape = RoundedCornerShape(28.dp)
    val barBorderColor by animateColorAsState(
        targetValue = when {
            editing -> interfaceAccent.copy(alpha = 0.65f)
            expressive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.50f else 0.60f)
            dark -> Color.White.copy(alpha = 0.14f)
            else -> Color.Black.copy(alpha = 0.08f)
        },
        animationSpec = tween(150),
        label = "searchBarBorder",
    )
    Surface(
        modifier = Modifier
            .padding(horizontal = 14.dp)
            .fillMaxWidth()
            .height(56.dp)
            .animateContentSize(androidx.compose.animation.core.spring(dampingRatio = 0.80f, stiffness = 500f)),
        shape = pillShape,
        // Opaque: the map must never show through the bar, and no tonal overlay may shift its shade.
        color = if (editing) interfaceSurface else interfaceSheet,
        border = androidx.compose.foundation.BorderStroke(
            width = if (editing) 1.4.dp else 1.dp,
            color = barBorderColor,
        ),
        shadowElevation = if (editing) 3.dp else 9.dp,
        tonalElevation = 0.dp,
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 8.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            if (editing || model.results.isNotEmpty() || model.selected != null) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape)
                        .background(if (expressive) interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f) else interfaceGround.copy(alpha = 0.65f))
                        .tap {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onBack()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        localizeLabel("Back"),
                        tint = if (expressive) interfaceAccentText else primaryText,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(if (expressive) interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f) else interfaceAccent.copy(alpha = 0.14f))
                        .tap {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onOpen()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Search,
                        voicePrompt,
                        tint = interfaceAccentText,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            if (editing) {
                BasicTextField(model.query, { q -> model.query = q; model.typed(q) },
                    Modifier.weight(1f).focusRequester(requester),
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Medium, color = primaryText, fontFamily = LocalAppFont.current),
                    cursorBrush = SolidColor(interfaceAccent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (onSubmitOverride != null) onSubmitOverride()
                        else if (model.query.isNotBlank()) { finish(); model.search() }
                    }),
                    decorationBox = { field ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (model.query.isEmpty()) Text(
                                if (aiActive) kt("Ask AI or describe a trip…", "Zeptej se AI nebo popiš výlet…") else voicePrompt,
                                fontSize = 18.sp, fontWeight = FontWeight.Medium, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            field()
                        }
                    })
            } else {
                Box(Modifier.weight(1f).fillMaxHeight().tap(onOpen), contentAlignment = Alignment.CenterStart) {
                    Text(model.query.ifEmpty { voicePrompt }, fontSize = 18.sp, fontWeight = FontWeight.Medium,
                        color = if (model.query.isEmpty()) secondaryText else primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (editing && model.query.isNotEmpty()) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(interfaceGround).tap {
                    model.query = ""
                    model.typed("")
                    if (model.results.isNotEmpty() || model.selected != null) model.clearSearch()
                }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, localizeLabel("Clear search"), tint = secondaryText, modifier = Modifier.size(18.dp))
                }
            }
            if (editing && onAssistant != null) AssistantChip(onAssistant, active = aiActive)
            if (!editing && AssistantSettings.session != null && model.query.isEmpty() && model.results.isEmpty() && model.selected == null) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(interfaceAccent.copy(alpha = 0.14f))
                        .tap { model.voiceAssistantOpen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.AutoAwesome, kt("Talk to Kite AI", "Mluvit s AI"), tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                }
            }
            when {
                editing && model.query.isNotBlank() -> Box(
                    Modifier.size(40.dp).clip(CircleShape).background(interfaceAccent).tap {
                        if (onSubmitOverride != null) onSubmitOverride()
                        else { finish(); model.search() }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (aiActive) Icons.Filled.AutoAwesome else Icons.Filled.Search, kt("Search for ${model.query}", "Hledat ${model.query}"), tint = interfaceOnAccent, modifier = Modifier.size(20.dp))
                }
                !editing && (model.query.isNotEmpty() || model.results.isNotEmpty() || model.selected != null) -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (model.searching) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.5.dp, color = interfaceAccentText)
                        }
                        Box(Modifier.size(38.dp).clip(CircleShape).background(interfaceSurface).tap { model.clearSearch() }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, localizeLabel("Clear search"), tint = primaryText, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                model.searching -> CircularProgressIndicator(Modifier.padding(10.dp).size(22.dp), strokeWidth = 2.8.dp, color = interfaceAccentText)
                else -> Box(
                    Modifier.size(40.dp).clip(CircleShape).background(interfaceSurface).tap { voice() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Mic, localizeLabel("Search by voice"), tint = primaryText, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/**
 * A row of the search history. A swipe only uncovers what can be done with the row and snaps
 * open; tapping the uncovered action is what does it. Swiping all the way does nothing.
 */
@Composable
private fun RecentSwipe(
    controller: RevealController, key: Any,
    onDelete: () -> Unit, onSave: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    RevealRow(
        controller, key = key,
        start = listOfNotNull(onSave?.let { save -> RevealAction(Icons.Filled.BookmarkAdd, localizeLabel("Save place")) { save() } }),
        end = listOf(RevealAction(Icons.Filled.Delete, localizeLabel("Remove from recents"), destructive = true, onDelete)),
        surface = if (isM3Expressive() && LocalDark.current && interfaceSurface == Color.Black) Color.Black else interfaceSurface,
        content = content,
    )
}

@Composable
fun SuggestionsPanel(model: AppModel, modifier: Modifier = Modifier, done: () -> Unit) {
    val ctx = LocalContext.current
    val s = AppSettings
    val clip = remember { ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    val scroll = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    // The history rows slide open; the list starting to scroll closes the one that is open.
    val recentReveal = rememberRevealController()
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.collect { scrolling ->
            if (scrolling) { keyboard?.hide(); recentReveal.close() }
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(interfaceGround)
            .verticalScroll(scroll)
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val expressive = isM3Expressive()
        val dark = LocalDark.current
        val amoled = dark && interfaceSurface == Color.Black
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (s.noGoogle) Text(localizeLabel("OpenStreetMap search"), color = primaryText, modifier = Modifier.padding(vertical = 8.dp))
            else {
                for (src in SearchSource.entries) {
                    val active = s.searchSource == src
                    Surface(
                        onClick = {
                            if (expressive && !active) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            model.setSearchSource(src)
                        },
                        shape = CircleShape,
                        color = when {
                            expressive && active -> interfaceAccent.copy(alpha = if (dark) 0.19f else 0.15f)
                            expressive -> if (amoled) Color.Black else interfaceSheet
                            active -> interfaceAccent
                            else -> interfaceSurface
                        },
                        border = androidx.compose.foundation.BorderStroke(
                            if (active) 1.dp else 0.85.dp,
                            when {
                                expressive && active -> interfaceAccent.copy(alpha = 0.40f)
                                expressive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
                                active -> interfaceAccent
                                else -> secondaryText.copy(alpha = 0.16f)
                            },
                        ),
                    ) {
                        Text(
                            src.displayName,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = when {
                                expressive && active -> interfaceAccentText
                                expressive -> secondaryText
                                active -> interfaceOnAccent
                                else -> primaryText
                            },
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            Surface(
                onClick = {
                    if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    val text = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (!text.isNullOrBlank()) {
                        done()
                        model.openLink(text)
                    } else android.widget.Toast.makeText(ctx, kt("No link in clipboard", "Ve schránce není odkaz"), android.widget.Toast.LENGTH_SHORT).show()
                },
                shape = CircleShape,
                color = if (expressive && amoled) Color.Black else if (expressive) interfaceSheet else interfaceSurface,
                border = androidx.compose.foundation.BorderStroke(
                    0.85.dp,
                    if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.16f),
                ),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Link, null, Modifier.size(15.dp), tint = interfaceAccentText)
                    Text(kt("Paste link", "Vložit odkaz"), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = primaryText)
                }
            }
        }
        val sug = model.suggestions
        val hasQuery = model.query.isNotBlank()
        androidx.compose.animation.AnimatedContent(
            targetState = when {
                model.query.isBlank() && (s.searchSource == SearchSource.OSM || s.noGoogle) -> 0
                hasQuery && (sug.places.isNotEmpty() || sug.queries.isNotEmpty()) -> 1
                hasQuery -> 2
                else -> 3
            },
            transitionSpec = {
                if (AppSettings.reducedMotion) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                else (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(170)) +
                    androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(190)) { it / 16 }) togetherWith
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(110))
            },
            label = "search-body",
        ) { mode ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasQuery) {
                    Surface(
                        color = interfaceAccent.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.25f)),
                        onClick = { done(); model.search() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(interfaceAccent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Search, null, Modifier.size(17.dp), tint = interfaceOnAccent)
                            }
                            Text(
                                kt("Search for “${model.query.trim()}”", "Hledat „${model.query.trim()}“"),
                                fontWeight = FontWeight.Bold,
                                color = interfaceAccentText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                when (mode) {
                    0 -> {
                        LaunchedEffect(Unit) {
                            val (center, span) = model.viewport
                            OpenPlaceSearch.warmFacilities(center, span)
                        }
                        val osmCategories = listOf(
                            Category(kt("Recycling", "Tříděný odpad"), Icons.Filled.Recycling, "Recycling"),
                            Category(kt("Shelter", "Přístřešky"), Icons.Filled.Home, "Shelter"),
                            Category(kt("Bike repair", "Servis kol"), Icons.Filled.Build, "Bicycle repair station"),
                            Category(kt("Drinking water", "Pitná voda"), Icons.Filled.WaterDrop, "Drinking water"),
                            Category(kt("Public toilets", "Veřejné WC"), Icons.Filled.Wc, "Public toilets"),
                            Category(kt("Parking", "Parkoviště"), Icons.Filled.LocalParking, "Parking"),
                            Category(kt("Bike parking", "Stojany na kola"), Icons.Filled.PedalBike, "Bicycle parking"),
                            Category(kt("Viewpoint", "Vyhlídka"), Icons.Filled.Landscape, "Viewpoint"),
                            Category(kt("Bench", "Lavička"), Icons.Filled.Weekend, "Bench"),
                        )
                        CategoryTileGrid(osmCategories, columns = 3, modifier = Modifier.padding(vertical = 4.dp)) { c ->
                            val area = model.searchViewport(fromMap = true)
                            done()
                            model.search(c.query, title = c.label, osmArea = area)
                        }
                    }
                    1 -> {
                        if (sug.places.isNotEmpty()) {
                            Surface(
                                color = if (expressive && amoled) Color.Black else interfaceSurface,
                                shape = RoundedCornerShape(if (expressive) 24.dp else 22.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    if (expressive) 0.85.dp else 1.dp,
                                    if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.10f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    sug.places.take(6).forEachIndexed { idx, p ->
                                        if (idx > 0) HorizontalDivider(Modifier.padding(start = if (expressive) 64.dp else 56.dp), color = secondaryText.copy(alpha = 0.12f))
                                        val (pIcon, pHex) = if (expressive) m3PlaceVisual(p.category ?: p.name) else (Icons.Filled.Place to 0x2563EBL)
                                        IconRow(pIcon, p.name, p.address, p.distanceMeters?.let { Fmt.distance(it) }, height = 56.dp, iconColorHex = pHex) {
                                            done(); model.openSuggestion(p)
                                        }
                                    }
                                }
                            }
                        }
                        if (sug.queries.isNotEmpty()) {
                            Surface(
                                color = if (expressive && amoled) Color.Black else interfaceSurface,
                                shape = RoundedCornerShape(if (expressive) 24.dp else 22.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    if (expressive) 0.85.dp else 1.dp,
                                    if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.10f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    sug.queries.take(5).forEachIndexed { idx, q ->
                                        if (idx > 0) HorizontalDivider(Modifier.padding(start = if (expressive) 64.dp else 56.dp), color = secondaryText.copy(alpha = 0.12f))
                                        IconRow(Icons.Filled.Search, q, iconColorHex = 0x2563EB) { done(); model.search(q) }
                                    }
                                }
                            }
                        }
                    }
                    2 -> {
                        // Typing with no local suggestions yet; primary search card above handles submission.
                    }
                    else -> {
                        Shortcuts(model, done)
                        if (s.recentPlaces.isNotEmpty() || s.recents.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(localizeLabel("Recent"), fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = secondaryText, modifier = Modifier.weight(1f))
                                Text(localizeLabel("Clear"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = interfaceAccentText,
                                    modifier = Modifier.clip(CircleShape).tap { s.recents = emptyList(); s.recentPlaces = emptyList() }.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                            Surface(
                                color = if (expressive && amoled) Color.Black else interfaceSurface,
                                shape = RoundedCornerShape(if (expressive) 24.dp else 22.dp),
                                border = androidx.compose.foundation.BorderStroke(
                                    if (expressive) 0.85.dp else 1.dp,
                                    if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f) else secondaryText.copy(alpha = 0.10f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column {
                                    val shown = s.recentPlaces.take(5)
                                    val recentQueries = s.recents.filter { q -> shown.none { it.name == q } }.take(6)
                                    shown.forEachIndexed { idx, p ->
                                        if (idx > 0) HorizontalDivider(Modifier.padding(start = if (expressive) 64.dp else 56.dp), color = secondaryText.copy(alpha = 0.12f))
                                        key(p.id) {
                                            var menu by remember(p.id) { mutableStateOf(false) }
                                            val remove = {
                                                s.recentPlaces = s.recentPlaces.filter { it.id != p.id }
                                                s.recents = s.recents.filterNot { it == p.name }
                                            }
                                            val save = { if (!s.isSaved(p)) s.savePlace(p, emptySet()) }
                                            val (rIcon, rHex) = if (expressive) m3PlaceVisual(p.category ?: p.name, Icons.Filled.Schedule, 0x6366F1L) else (Icons.Filled.Schedule to 0x6366F1L)
                                            RecentSwipe(recentReveal, key = p.id, onDelete = remove, onSave = save.takeUnless { s.isSaved(p) }) {
                                                IconRow(rIcon, p.name, p.address ?: p.category,
                                                    model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) },
                                                    onLongClick = { menu = true }, iconColorHex = rHex) { done(); model.openSuggestion(p) }
                                                if (menu) KiteActionSheet(
                                                    onDismiss = { menu = false },
                                                    title = p.name,
                                                    subtitle = p.address ?: p.category,
                                                    actions = listOfNotNull(
                                                        if (s.isSaved(p)) null else KiteAction(Icons.Filled.BookmarkAdd, localizeLabel("Save place"), 0x16A34A) { save() },
                                                        KiteAction(Icons.Filled.Delete, localizeLabel("Remove from recents"), destructive = true) { remove() },
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                    recentQueries.forEachIndexed { idx, q ->
                                        if (shown.isNotEmpty() || idx > 0) HorizontalDivider(Modifier.padding(start = if (expressive) 64.dp else 56.dp), color = secondaryText.copy(alpha = 0.12f))
                                        key(q) {
                                            var menu by remember(q) { mutableStateOf(false) }
                                            val remove = { s.recents = s.recents.filter { it != q } }
                                            RecentSwipe(recentReveal, key = q, onDelete = remove) {
                                                IconRow(Icons.Filled.Search, q, onLongClick = { menu = true }, iconColorHex = 0x6366F1) { done(); model.search(q) }
                                                if (menu) KiteActionSheet(
                                                    onDismiss = { menu = false },
                                                    title = q,
                                                    actions = listOf(KiteAction(Icons.Filled.Delete, localizeLabel("Remove from recents"), destructive = true) { remove() }),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Text(localizeLabel("Nearby"), fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = secondaryText,
                            modifier = Modifier.padding(horizontal = 6.dp).padding(top = 6.dp))
                        CategoryTileGrid(Category.all, columns = 3) { c ->
                            done()
                            model.search(c.query, title = c.label)
                        }
                        Spacer(Modifier.height(72.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun CategoryTileGrid(
    categories: List<Category>,
    columns: Int = 3,
    modifier: Modifier = Modifier,
    onSelect: (Category) -> Unit,
) {
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        categories.chunked(columns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { category ->
                    val catHex = remember(category.query) { m3PlaceVisual(category.query, category.icon).second }
                    Surface(
                        onClick = {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            onSelect(category)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = if (expressive) 82.dp else 76.dp),
                        shape = RoundedCornerShape(if (expressive) 22.dp else 16.dp),
                        color = if (expressive && amoled) Color.Black else interfaceSurface,
                        border = if (expressive) BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)) else null,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                        ) {
                            if (expressive) {
                                M3IconBadge(category.icon, catHex, size = 38.dp, iconSize = 19.dp)
                            } else {
                                Box(
                                    Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(category.icon, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                                }
                            }
                            Text(
                                localizeLabel(category.label),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(columns - rowItems.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
