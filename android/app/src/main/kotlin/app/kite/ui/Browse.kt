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
    val (listening, dictate) = rememberInlineDictation(
        onWords = { words ->
            if (AssistantSettings.session != null) {
                openSearch()
                voiceQuery = words
            }
        },
        onError = { model.notice = kt("Speech not recognised. Check microphone access or try again.",
            "Řeč se nepodařilo rozpoznat. Zkontrolujte přístup k mikrofonu nebo to zkuste znovu.") },
    )
    LaunchedEffect(model.searchPrompt) {
        if (model.consumeSearchPrompt()) openSearch()
    }
    val showCategories = model.placesMenuExpanded
    var nearbyDepartures by rememberSaveable { mutableStateOf(false) }
    val horizon = remember { HorizonSurvey() }
    var horizonOpen by rememberSaveable { mutableStateOf(false) }
    val hasSheet = model.selected != null || model.results.isNotEmpty()
    val idle = !hasSheet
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
        val bottomClearance = 86.dp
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
                    MapControlId.ASK_AI_VOICE -> MapFab(if (listening) Icons.Filled.Stop else Icons.Filled.Mic,
                        size = 48.dp, tint = if (listening) interfaceAccentText else null,
                        modifier = Modifier.semantics {
                            contentDescription = if (listening) kt("Stop listening", "Ukončit poslech") else MapControlId.ASK_AI_VOICE.label
                        }, onClick = dictate)
                    MapControlId.LAYERS -> MapFab(Icons.Outlined.Layers, size = 48.dp) {
                        model.placesMenuExpanded = false
                        model.showLayers = true
                    }
                    MapControlId.DEPARTURES -> MapFab(Icons.Filled.DirectionsTransit, size = 48.dp) { nearbyDepartures = true }
                    MapControlId.PARKING -> MapFab(Icons.Filled.LocalParking, size = 48.dp, tint = if (s.parking != null) interfaceAccentText else null) {
                        val p = s.parking
                        if (p != null) model.select(p) else model.saveParking()
                    }
                    MapControlId.MAP_LOOK -> MapLookButton(model.browseLook, 48.dp) { model.cycleBrowseLook(ctx) }
                    MapControlId.COMPASS -> CompassButton({ model.mapHeading }, model.currentCompass, size = 48.dp, onClick = model::toggleBrowseCompass)
                    MapControlId.POLICE_RISK -> if (risk != null) PoliceRiskButton(risk, opensLeft = !placed.isLeft)
                    MapControlId.ZOOM_IN -> MapFab(Icons.Filled.Add, size = 48.dp,
                        modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom in") }) { model.zoomBrowse(1) }
                    MapControlId.ZOOM_OUT -> MapFab(Icons.Filled.Remove, size = 48.dp,
                        modifier = Modifier.semantics { contentDescription = localizeLabel("Zoom out") }) { model.zoomBrowse(-1) }
                    MapControlId.STREET_VIEW -> MapFab(
                        Icons.Filled.Streetview,
                        size = 48.dp,
                        tint = if (s.streetViewCoverage) interfaceAccentText else null,
                    ) {
                        s.streetViewCoverage = !s.streetViewCoverage
                    }
                    MapControlId.VEHICLE_PROFILE -> MapFab(
                        Icons.Filled.Toll,
                        size = 48.dp,
                        tint = if (s.vehicleProfile != VehicleProfile.CAR_VIGNETTE) interfaceAccentText else null,
                    ) { showVehicleSheet = true }
                    MapControlId.FUEL_SEARCH -> MapFab(Icons.Filled.LocalGasStation, size = 48.dp) {
                        model.search(kt("gas stations", "čerpací stanice"), kt("Fuel", "Benzínky"))
                    }
                    MapControlId.MEASURE -> MapFab(
                        Icons.Filled.Straighten,
                        size = 48.dp,
                        tint = if (model.measurement != null) interfaceAccentText else null,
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
                    ) { s.mapSpeedCameras = !s.mapSpeedCameras }
                    MapControlId.SATELLITE -> MapFab(
                        Icons.Filled.SatelliteAlt,
                        size = 48.dp,
                        tint = if (s.satellite) interfaceAccentText else null,
                    ) { s.satellite = !s.satellite }
                    MapControlId.NIGHT_MAP -> {
                        val isDarkNow = s.mapStyleMode == MapStyleMode.DARK || (s.mapStyleMode != MapStyleMode.LIGHT && dark)
                        MapFab(
                            if (isDarkNow) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                            size = 48.dp,
                        ) {
                            s.mapStyleMode = if (isDarkNow) MapStyleMode.LIGHT else MapStyleMode.DARK
                        }
                    }
                    MapControlId.MY_LOCATION -> LocateButton(model, enabled = idle)
                    else -> Unit
                }
            }
        }
        if (s.streetViewCoverage && idle && !s.noGoogle) {
            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 122.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .background(interfaceAccent.copy(alpha = 0.95f))
                        .tap { s.streetViewCoverage = false }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Streetview, null, tint = interfaceOnAccent, modifier = Modifier.size(16.dp))
                    Text(
                        kt("Street View", "Street View"),
                        color = interfaceOnAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Icon(Icons.Filled.Close, kt("Turn off", "Vypnout"), tint = interfaceOnAccent.copy(alpha = 0.9f), modifier = Modifier.size(15.dp))
                }
                Row(
                    Modifier
                        .shadow(6.dp, CircleShape)
                        .clip(CircleShape)
                        .background(if (model.hideMapPois) interfaceAccent else interfaceSheet.copy(alpha = 0.95f))
                        .tap { model.hideMapPois = !model.hideMapPois }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        if (model.hideMapPois) Icons.Filled.VisibilityOff else Icons.Filled.Place,
                        null,
                        tint = if (model.hideMapPois) interfaceOnAccent else interfaceAccentText,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        if (model.hideMapPois) kt("Icons off", "Ikonky skryty") else kt("Hide icons", "Skrýt ikonky"),
                        color = if (model.hideMapPois) interfaceOnAccent else primaryText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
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
        AnimatedContent(
            targetState = BrowseSheetFrame(sheetKind, place, model.detent),
            contentKey = { it.kind },
            modifier = Modifier.align(Alignment.BottomCenter),
            contentAlignment = Alignment.BottomCenter,
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None).using(sizeTransform = null)
                else {
                    val changingSheets = initialState.kind != BrowseSheetKind.MAP && targetState.kind != BrowseSheetKind.MAP
                    val enter = slideInVertically(tween(185, easing = FastOutSlowInEasing)) { if (changingSheets) it / 10 else it * 2 / 3 }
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
                            var showBody by remember { mutableStateOf(!peekContent) }
                            LaunchedEffect(peekContent) {
                                if (peekContent) {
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
                            Box {
                                val extraTop = when (s.placeActionBarStyle) {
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
                                BottomSheet(detent, { if (active) model.detent = it }, full, placePeekHeight, opaque = true,
                                    halfFraction = placeHalf,
                                    dismissOnDragFromExpanded = false, detentAnimationMillis = MAP_CARD_MOTION_MS, stablePeekContent = true, acceptsInput = active, onDismiss = { if (active) model.closePlace() },
                                    floatingAbove = if (active && detent != SheetDetent.FULL &&
                                        (model.placeIndoorPlan?.first == shown.id ||
                                            (s.placeShowFlyover && s.standardMap && s.activeMapboxToken != null && !s.satellite && CityBoundaryLookup.isGeographicCandidate(shown)))) {
                                        {
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (model.placeIndoorPlan?.first == shown.id) {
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
                                                if (s.placeShowFlyover && s.standardMap && s.activeMapboxToken != null && !s.satellite && CityBoundaryLookup.isGeographicCandidate(shown)) {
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
                                    } else null,
                                    header = {
                                        Box(Modifier.fillMaxWidth()) {
                                            if (!peekContent || showBody) {
                                                Box(Modifier.graphicsLayer {
                                                    alpha = (1f - peekProgress * 1.4f).coerceIn(0f, 1f)
                                                }) {
                                                    PlaceHeader(model, shown)
                                                }
                                            }
                                            if (peekContent || peekProgress > 0.01f) {
                                                Box(Modifier.align(Alignment.TopStart).graphicsLayer {
                                                    alpha = ((peekProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)
                                                }) {
                                                    PlacePeek(model, shown)
                                                }
                                            }
                                        }
                                    }, content = {
                                        if (showBody) PlaceBody(model, shown)
                                    })
                            }
                        }
                    }
                    BrowseSheetKind.RESULTS -> BottomSheet(detent, { if (active) model.detent = it }, full, 230.dp,
                        onDismiss = { if (active) model.clearSearch() }, header = { ResultsHeader(model) }, content = { ResultsList(model, list = resultScroll) })
                    BrowseSheetKind.MAP -> Unit
                }
            }
        }

        if (!hasSheet || model.detent != SheetDetent.FULL) Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
            val commuteColors = AssistChipDefaults.assistChipColors(
                containerColor = interfaceSurface.copy(alpha = 0.96f),
                labelColor = primaryText,
                leadingIconContentColor = interfaceAccentText,
                trailingIconContentColor = secondaryText,
            )
            val placesColors = commuteColors
            @Composable
            fun CommuteChips() {
                if (!s.quickCommuteChips) return
                s.home?.let { home ->
                    val eta = model.homeEtaSeconds?.let { " · ${Fmt.shortDuration(it)}" }.orEmpty()
                    AssistChip(
                        onClick = { model.openDirections(home) },
                        label = { Text(kt("Home", "Domů") + eta, fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Filled.Home, null, Modifier.size(16.dp)) },
                        colors = commuteColors,
                    )
                }
                s.work?.let { work ->
                    val eta = model.workEtaSeconds?.let { " · ${Fmt.shortDuration(it)}" }.orEmpty()
                    AssistChip(
                        onClick = { model.openDirections(work) },
                        label = { Text(kt("Work", "Práce") + eta, fontWeight = FontWeight.SemiBold) },
                        leadingIcon = { Icon(Icons.Filled.Work, null, Modifier.size(16.dp)) },
                        colors = commuteColors,
                    )
                }
                for (stop in s.favoriteStops) {
                    val stopIcon = when (app.kite.core.TransitMapStop.vehicle(stop)) {
                        app.kite.core.TransitLeg.Vehicle.TRAM -> Icons.Filled.Tram
                        app.kite.core.TransitLeg.Vehicle.TRAIN -> Icons.Filled.Train
                        app.kite.core.TransitLeg.Vehicle.METRO -> Icons.Filled.Subway
                        else -> Icons.Filled.DirectionsBus
                    }
                    AssistChip(
                        onClick = { model.openSaved(stop) },
                        label = { Text(stop.name, fontWeight = FontWeight.SemiBold, maxLines = 1) },
                        leadingIcon = { Icon(stopIcon, null, Modifier.size(16.dp)) },
                        colors = commuteColors,
                    )
                }
            }
            if (idle && s.categoryMenu) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        AssistChip({ model.placesMenuExpanded = !showCategories }, { Text(localizeLabel("Places")) },
                            leadingIcon = { Icon(Icons.Filled.Category, null, Modifier.size(18.dp)) },
                            trailingIcon = { Icon(if (showCategories) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
                            colors = if (showCategories) AssistChipDefaults.assistChipColors(containerColor = interfaceAccent,
                                labelColor = interfaceOnAccent, leadingIconContentColor = interfaceOnAccent,
                                trailingIconContentColor = interfaceOnAccent) else placesColors)
                        CommuteChips()
                    }
                    AnimatedVisibility(
                        visible = s.rainRadar && !showCategories && !searchOpen,
                        enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(170)) + expandVertically(tween(180)),
                        exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(tween(140)),
                    ) {
                        RadarCaption(Modifier.padding(top = 6.dp, end = 52.dp), overview = model::showRadarOverview)
                    }
                    if (showMapbox) MapboxAttribution(Modifier.align(Alignment.End))
                    AnimatedVisibility(showCategories,
                        enter = androidx.compose.animation.expandVertically() + fadeIn(),
                        exit = androidx.compose.animation.shrinkVertically() + fadeOut()) {
                        Column(Modifier.widthIn(min = 190.dp).heightIn(max = 300.dp).clip(RoundedCornerShape(18.dp))
                            .background(interfaceSheet).verticalScroll(rememberScrollState()).padding(vertical = 5.dp)) {
                            for (category in Category.all) {
                                IconRow(category.icon, category.label) {
                                    model.placesMenuExpanded = false
                                    model.search(category.query, localizeLabel(category.label))
                                }
                            }
                        }
                    }
                }
            } else if (idle) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    CommuteChips()
                    Category.all.forEach { category ->
                        AssistChip({ model.search(category.query, localizeLabel(category.label)) }, { Text(localizeLabel(category.label)) },
                            leadingIcon = { Icon(category.icon, null, Modifier.size(16.dp)) },
                            colors = placesColors)
                    }
                }
            }
            if (showMapbox && (!idle || !s.categoryMenu))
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
            if (idle && !s.categoryMenu) AnimatedVisibility(
                visible = s.rainRadar && !showCategories && !searchOpen,
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(170)) + expandVertically(tween(180)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(tween(140)),
            ) {
                RadarCaption(Modifier.padding(start = 16.dp, end = 68.dp), overview = model::showRadarOverview)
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
                var ask by remember(session) { mutableStateOf(false) }
                var submitOnOpen by remember(session) { mutableStateOf(false) }
                if ((ask || voiceQuery != null) && session != null) {
                    val back = { ask = false; voiceQuery = null }
                    androidx.activity.compose.BackHandler(onBack = back)
                    key(voiceQuery) {
                        NearbyAssistant(model, session, voiceQuery ?: model.query, submitOnOpen || voiceQuery != null, onBack = back,
                            onPlace = { place -> voiceQuery = null; dismiss(); model.select(place) },
                            onOuting = { plan -> voiceQuery = null; dismiss(); model.openSavedPlan(plan) })
                    }
                } else {
                    SearchBar(model, editing = true, onOpen = {}, onBack = { keyboard?.hide(); dismiss() }, finish = finish,
                        onAssistant = if (session != null) ({ keyboard?.hide(); submitOnOpen = false; ask = true }) else null)
                    if (session != null && MapAssistant.suggest(model.query)) {
                        TextButton({ keyboard?.hide(); submitOnOpen = true; ask = true }, Modifier.padding(horizontal = 16.dp)) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Ask AI", "Zeptat se AI"))
                        }
                    }
                    SuggestionsPanel(model, Modifier.weight(1f), done = finish)
                }
            }
        }
    }
    if (nearbyDepartures) NearbyDepartures(model) { nearbyDepartures = false }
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
        Box(
            Modifier.size(48.dp).glass(CircleShape, solid = true).combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = interfaceAccent),
                enabled = enabled,
                onClick = { model.centerOnUser(ctx) },
                onLongClick = { menu = true },
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.MyLocation, "Centre on me", tint = mapControlTint, modifier = Modifier.size(23.dp))
        }
        DropdownMenu(menu, { menu = false }) {
            model.userLatLng?.let { u ->
                DropdownMenuItem(text = { Text(localizeLabel("Share my location")) }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                    onClick = { menu = false; ctx.share("https://maps.google.com/?q=${u.lat.plain()},${u.lng.plain()}") })
                DropdownMenuItem(text = { Text(localizeLabel("Copy my coordinates")) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    onClick = { menu = false; ctx.copy(String.format(Locale.US, "%.6f, %.6f", u.lat, u.lng)) })
            }
            DropdownMenuItem(text = { Text(localizeLabel("I parked here")) }, leadingIcon = { Icon(Icons.Filled.LocalParking, null) },
                onClick = { menu = false; model.saveParking() })
        }
    }
}

/** "Where to?": the one way into search, big enough to hit from a phone holder. */
@Composable
private fun SearchBar(
    model: AppModel, onOpen: () -> Unit, editing: Boolean = false,
    onBack: () -> Unit = model::backFromSearch, finish: () -> Unit = {},
    onAssistant: (() -> Unit)? = null,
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
    Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(54.dp).glass(CircleShape, solid = true).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (editing || model.results.isNotEmpty() || model.selected != null) {
            Box(Modifier.size(44.dp).clip(CircleShape).tap(onBack), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"), tint = primaryText, modifier = Modifier.size(26.dp))
            }
        } else {
            Icon(Icons.Filled.Search, voicePrompt, tint = secondaryText, modifier = Modifier.tap(onOpen).padding(start = 8.dp).size(24.dp))
        }
        if (editing) {
            BasicTextField(model.query, { q -> model.query = q; model.typed(q) },
                Modifier.weight(1f).focusRequester(requester),
                singleLine = true,
                textStyle = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.Medium, color = primaryText, fontFamily = LocalAppFont.current),
                cursorBrush = SolidColor(mapControlTint),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (model.query.isNotBlank()) { finish(); model.search() } }),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (model.query.isEmpty()) Text(voicePrompt, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = secondaryText)
                        field()
                    }
                })
        } else {
            Box(Modifier.weight(1f).fillMaxHeight().tap(onOpen), contentAlignment = Alignment.CenterStart) {
                Text(model.query.ifEmpty { voicePrompt }, fontSize = 19.sp, fontWeight = FontWeight.Medium,
                    color = if (model.query.isEmpty()) secondaryText else primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (editing && model.query.isNotEmpty()) {
            Box(Modifier.size(40.dp).clip(CircleShape).tap {
                model.query = ""
                model.typed("")
                if (model.results.isNotEmpty() || model.selected != null) model.clearSearch()
            }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, localizeLabel("Clear search"), tint = secondaryText, modifier = Modifier.size(20.dp))
            }
        }
        if (editing && onAssistant != null) AssistantChip(onAssistant)
        if (!editing && AssistantSettings.session != null && model.query.isEmpty() && model.results.isEmpty() && model.selected == null) {
            Box(Modifier.size(40.dp).clip(CircleShape).tap { model.voiceAssistantOpen = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.AutoAwesome, kt("Talk to Kite AI", "Mluvit s AI"), tint = interfaceAccentText, modifier = Modifier.size(20.dp))
            }
        }
        when {
            editing && model.query.isNotBlank() -> IconButton({ finish(); model.search() }) {
                Icon(Icons.Filled.Search, kt("Search for ${model.query}", "Hledat ${model.query}"), tint = mapControlTint)
            }
            !editing && (model.query.isNotEmpty() || model.results.isNotEmpty() || model.selected != null) -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (model.searching) {
                        CircularProgressIndicator(Modifier.padding(end = 4.dp).size(18.dp), strokeWidth = 2.5.dp, color = interfaceAccentText)
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).tap { model.clearSearch() }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, localizeLabel("Clear search"), tint = primaryText, modifier = Modifier.size(22.dp))
                    }
                }
            }
            model.searching -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 3.dp, color = interfaceAccentText)
            else -> Box(Modifier.size(48.dp).clip(CircleShape).tap { voice() }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Mic, localizeLabel("Search by voice"), tint = primaryText, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun RecentSwipe(onDelete: () -> Unit, onSave: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val delete by rememberUpdatedState(onDelete)
    val save by rememberUpdatedState(onSave)
    val swipe = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        when (value) {
            SwipeToDismissBoxValue.EndToStart -> { delete(); false }
            SwipeToDismissBoxValue.StartToEnd -> { save?.invoke(); false }
            SwipeToDismissBoxValue.Settled -> true
        }
    })
    SwipeToDismissBox(
        swipe, modifier = Modifier.clip(RoundedCornerShape(15.dp)),
        enableDismissFromStartToEnd = onSave != null,
        backgroundContent = {
            val deleting = swipe.dismissDirection == SwipeToDismissBoxValue.EndToStart
            val saving = onSave != null && swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            if (deleting || saving) {
                val scheme = MaterialTheme.colorScheme
                Box(Modifier.fillMaxSize().background(if (deleting) scheme.errorContainer else scheme.primaryContainer)
                    .padding(horizontal = 18.dp), contentAlignment = if (deleting) Alignment.CenterEnd else Alignment.CenterStart) {
                    Icon(if (deleting) Icons.Filled.Delete else Icons.Filled.BookmarkAdd,
                        if (deleting) "Remove from recents" else "Save place",
                        tint = if (deleting) scheme.onErrorContainer else scheme.onPrimaryContainer)
                }
            }
        },
        content = { Box(Modifier.fillMaxWidth().background(interfaceGround)) { content() } },
    )
}

@Composable
fun SuggestionsPanel(model: AppModel, modifier: Modifier = Modifier, done: () -> Unit) {
    val ctx = LocalContext.current
    val s = AppSettings
    val clip = remember { ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }
    val scroll = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.collect { scrolling ->
            if (scrolling) keyboard?.hide()
        }
    }
    Column(modifier.fillMaxWidth().background(interfaceGround)
        .verticalScroll(scroll).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.noGoogle) Text(localizeLabel("OpenStreetMap search"), color = primaryText, modifier = Modifier.padding(vertical = 10.dp))
            else {
                for (src in SearchSource.entries) {
                    FilterChip(
                        selected = s.searchSource == src,
                        onClick = { model.setSearchSource(src) },
                        label = { Text(src.displayName, maxLines = 1) },
                    )
                }
            }
            AssistChip(
                onClick = {
                    val text = clip.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                    if (!text.isNullOrBlank()) {
                        done()
                        model.openLink(text)
                    } else android.widget.Toast.makeText(ctx, kt("No link in clipboard", "Ve schránce není odkaz"), android.widget.Toast.LENGTH_SHORT).show()
                },
                label = { Text(kt("Paste link", "Vložit odkaz")) },
                leadingIcon = { Icon(Icons.Filled.Link, null, Modifier.size(18.dp)) },
            )
        }
        val sug = model.suggestions
        if (model.query.isNotBlank()) {
            IconRow(Icons.Filled.Search, "Search for “${model.query.trim()}”") { done(); model.search() }
        }
        if (model.query.isEmpty() && (s.osmOnlySearch || s.noGoogle)) {
            val osmCategories = listOf(
                Category(kt("Drinking water", "Pitná voda"), Icons.Filled.WaterDrop, "Drinking water"),
                Category(kt("Public toilets", "Veřejné WC"), Icons.Filled.Wc, "Public toilets"),
                Category(kt("Parking", "Parkoviště"), Icons.Filled.LocalParking, "Parking"),
                Category(kt("Bike parking", "Stojany na kola"), Icons.Filled.PedalBike, "Bicycle parking"),
                Category(kt("Viewpoint", "Vyhlídka"), Icons.Filled.Landscape, "Viewpoint"),
                Category(kt("Bench", "Lavička"), Icons.Filled.Weekend, "Bench"),
            )
            CategoryTileGrid(osmCategories, columns = 3, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) { c ->
                done()
                model.search(c.query, title = c.label)
            }
        } else if (model.query.isNotEmpty() && !(sug.places.isEmpty() && sug.queries.isEmpty())) {
            sug.places.take(6).forEach { p ->
                IconRow(Icons.Filled.Place, p.name, p.address, p.distanceMeters?.let { Fmt.distance(it) }, height = 54.dp) { done(); model.openSuggestion(p) }
            }
            sug.queries.take(5).forEach { q -> IconRow(Icons.Filled.Search, q) { done(); model.search(q) } }
        } else {
            Shortcuts(model, done)
            if (s.recentPlaces.isNotEmpty() || s.recents.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 4.dp)) {
                    Text(localizeLabel("Recent"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText, modifier = Modifier.weight(1f))
                    Text(localizeLabel("Clear"), fontSize = KType.subheadline, color = interfaceAccentText, modifier = Modifier.tap { s.recents = emptyList(); s.recentPlaces = emptyList() })
                }
                val shown = s.recentPlaces.take(5)
                shown.forEach { p -> key(p.id) {
                    var menu by remember(p.id) { mutableStateOf(false) }
                    val remove = {
                        s.recentPlaces = s.recentPlaces.filter { it.id != p.id }
                        s.recents = s.recents.filterNot { it == p.name }
                    }
                    val save = { if (!s.isSaved(p)) s.savePlace(p, emptySet()) }
                    RecentSwipe(remove, onSave = save.takeUnless { s.isSaved(p) }) {
                        Box {
                            IconRow(Icons.Filled.Schedule, p.name, p.address ?: p.category,
                                model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) },
                                onLongClick = { menu = true }) { done(); model.openSuggestion(p) }
                            DropdownMenu(menu, { menu = false }) {
                                if (!s.isSaved(p)) DropdownMenuItem(text = { Text(localizeLabel("Save place")) },
                                    leadingIcon = { Icon(Icons.Filled.BookmarkAdd, null) }, onClick = { menu = false; save() })
                                DropdownMenuItem(text = { Text(localizeLabel("Remove from recents")) }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                    onClick = { menu = false; remove() })
                            }
                        }
                    }
                } }
                s.recents.filter { q -> shown.none { it.name == q } }.take(6).forEach { q -> key(q) {
                    var menu by remember(q) { mutableStateOf(false) }
                    val remove = { s.recents = s.recents.filter { it != q } }
                    RecentSwipe(remove) {
                        Box {
                            IconRow(Icons.Filled.Search, q, onLongClick = { menu = true }) { done(); model.search(q) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(localizeLabel("Remove from recents")) }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                    onClick = { menu = false; remove() })
                            }
                        }
                    }
                } }
            }
            // Recents first, like every maps app: most searches are for somewhere you've been.
            Text(localizeLabel("Nearby"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = secondaryText,
                modifier = Modifier.padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 8.dp))
            CategoryTileGrid(Category.all, columns = 3, modifier = Modifier.padding(horizontal = 6.dp)) { c ->
                done()
                model.search(c.query, title = c.label)
            }
            Spacer(Modifier.height(72.dp))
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        categories.chunked(columns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { category ->
                    Surface(
                        onClick = { onSelect(category) },
                        modifier = Modifier.weight(1f).heightIn(min = 76.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = interfaceSurface,
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                        ) {
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(category.icon, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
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
