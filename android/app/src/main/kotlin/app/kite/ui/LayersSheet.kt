@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.ui.res.stringResource
import app.kite.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.Waze
import app.kite.core.WazeAlert

private val persistentLayersAccordion = M3AccordionController(initialExpandAll = true, persist = true)

@Composable
fun LayersSheet(
    sections: androidx.compose.foundation.lazy.LazyListState,
    liveCount: Int? = null,
    acceptsInput: Boolean = true,
    panelModifier: Modifier = Modifier,
    close: () -> Unit,
) {
    val s = AppSettings
    val simpleMode = s.simpleMode
    var detent by remember { mutableStateOf(SheetDetent.HALF) }
    var activeTab by remember { mutableIntStateOf(0) }
    val effectiveTab = if (simpleMode) 0 else activeTab
    val selected = LayerPreset.current(MapLayer.visibleMask())
    var editing by remember { mutableStateOf<LayerPreset?>(null) }
    var saveMenu by remember { mutableStateOf(false) }
    val presets = listOf(
        Triple(LayerPreset.DRIVE, Icons.Filled.DirectionsCar, kt("Drive", "Jízda")),
        Triple(LayerPreset.CITY, Icons.Filled.LocationCity, kt("City", "Město")),
        Triple(LayerPreset.HIKE, Icons.Filled.Hiking, kt("Hiking", "Turistika")),
        Triple(LayerPreset.BIKE, Icons.Filled.PedalBike, kt("Cycling", "Cyklistika")),
        Triple(LayerPreset.WALK, Icons.Filled.DirectionsWalk, kt("On foot", "Pěšky")),
        Triple(LayerPreset.CUSTOM, Icons.Filled.Tune, kt("Custom", "Vlastní")),
    )
    val hasHeatmap = WazeAlert.Kind.POLICE in Waze.shares
    val scenery = s.standardMap && s.activeMapboxToken != null && !s.satellite && !s.lighterMap
    val traffic = listOf(
        LayerCard(MapLayer.TRAFFIC, Icons.Filled.Traffic, kt("Traffic", "Doprava")),
        LayerCard(MapLayer.REPORTS, Icons.Filled.WarningAmber, kt("Road reports", "Dopravní hlášení"), available = !s.noGoogle),
        LayerCard(MapLayer.SPEED_CAMERAS, Icons.Filled.Speed, kt("Speed cameras", "Radary"),
            available = !s.speedCamerasOnlyWhileNavigating),
        LayerCard(MapLayer.PLATE_CAMERAS, Icons.Filled.Pin, kt("Plate cameras", "Kamery SPZ")),
        LayerCard(MapLayer.SURVEILLANCE, Icons.Filled.Videocam, kt("Surveillance", "Dohledové kamery")),
        LayerCard(MapLayer.LIVE_CAMERAS, Icons.Filled.LiveTv, kt("Live cameras", "Živé kamery")),
    )
    val paths = listOf(
        LayerCard(MapLayer.HIKING, Icons.Filled.Hiking, kt("Hiking routes", "Turistické trasy")),
        LayerCard(MapLayer.CYCLING, Icons.Filled.PedalBike, kt("Cycling routes", "Cyklistické trasy")),
        LayerCard(MapLayer.FOOTPATHS, Icons.Filled.DirectionsWalk, kt("Footpaths", "Chodníky")),
        LayerCard(MapLayer.CYCLEWAYS, Icons.Filled.PedalBike, kt("Cycleways", "Cyklostezky")),
        LayerCard(MapLayer.HORIZON_PEAKS, Icons.Filled.Landscape, kt("Horizon Peaks", "Vrcholy na obzoru"),
            available = s.horizonPeaksEnabled),
        LayerCard(MapLayer.STREET_VIEW, Icons.Filled.Streetview, kt("Street View lines", "Street View pokrytí"), wide = true, available = !s.noGoogle),
    )
    val details = buildList {
        add(LayerCard(MapLayer.BUILDINGS, Icons.Filled.Apartment, kt("3D buildings", "3D budovy"), available = !s.satellite))
        if (scenery) add(LayerCard(MapLayer.TERRAIN_3D, Icons.Filled.Terrain, kt("3D terrain", "3D terén"), available = true))
        add(LayerCard(MapLayer.HILLSHADE, Icons.Filled.Landscape, kt("Hillshade", "Stínování terénu"), available = !s.satellite))
        if (scenery) {
            add(LayerCard(MapLayer.TREES, Icons.Filled.Park, kt("Trees", "Stromy"), available = true))
            add(LayerCard(MapLayer.LAMPS, Icons.Filled.Lightbulb, kt("Street lamps", "Pouliční lampy"), wide = true, available = true))
        }
    }
    val expressive = isM3Expressive()
    val layersAccordion = persistentLayersAccordion
    CompositionLocalProvider(LocalM3AccordionController provides layersAccordion) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        val clearTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 5.dp
        val panelHitArea = if (acceptsInput) Modifier.pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        } else Modifier
        Box(Modifier.align(Alignment.BottomCenter).then(panelModifier).then(panelHitArea)) {
            BottomSheet(detent, { detent = it }, height, topClearance = clearTop,
                opaque = true, allowPeek = false, halfFraction = 0.66f, edgeToEdge = true,
                onDismiss = close, dismissOnDragFromExpanded = true, detentAnimationMillis = 185,
                header = {
                    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val (hdrBg, hdrTint) = if (isM3Expressive()) m3IconColors(0x2563EB) else (interfaceAccent.copy(alpha = 0.16f) to interfaceAccentText)
                            Box(
                                Modifier.size(if (isM3Expressive()) 38.dp else 34.dp)
                                    .clip(if (isM3Expressive()) CircleShape else RoundedCornerShape(10.dp))
                                    .background(hdrBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Layers, null, tint = hdrTint, modifier = Modifier.size(20.dp))
                            }
                            Text(kt("Map & Layers", "Mapa a vrstvy"), Modifier.weight(1f),
                                fontSize = KType.title3, fontWeight = FontWeight.ExtraBold, color = primaryText)
                            if (!simpleMode) {
                                Box {
                                    val label = when {
                                        editing != null -> kt("Finish editing preset", "Dokončit úpravu předvolby")
                                        selected == LayerPreset.CUSTOM -> kt("Save layers to a preset", "Uložit vrstvy do předvolby")
                                        else -> kt("Edit this preset", "Upravit tuto předvolbu")
                                    }
                                    if (isM3Expressive()) {
                                        M3TopCircleButton(
                                            icon = if (editing != null) Icons.Filled.Check else Icons.Filled.Edit,
                                            contentDescription = label,
                                            active = editing != null,
                                        ) {
                                            when {
                                                editing != null -> editing = null
                                                selected == LayerPreset.CUSTOM -> saveMenu = true
                                                else -> editing = selected
                                            }
                                        }
                                    } else {
                                        Box(
                                            Modifier.size(34.dp).clip(CircleShape).glossCard(CircleShape)
                                                .tap {
                                                    when {
                                                        editing != null -> editing = null
                                                        selected == LayerPreset.CUSTOM -> saveMenu = true
                                                        else -> editing = selected
                                                    }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                if (editing != null) Icons.Filled.Check else Icons.Filled.Edit,
                                                label,
                                                tint = interfaceAccentText,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                    DropdownMenu(saveMenu, { saveMenu = false }) {
                                        for ((preset, icon, title) in presets) {
                                            if (preset == LayerPreset.CUSTOM) continue
                                            DropdownMenuItem({ Text(title) }, {
                                                val mask = MapLayer.visibleMask()
                                                s.customMapLayers = mask
                                                LayerPreset.save(preset, mask)
                                                editing = preset
                                                saveMenu = false
                                            }, leadingIcon = { Icon(icon, null) })
                                        }
                                    }
                                }
                            }
                            if (expressive) {
                                M3TopCircleButton(
                                    icon = if (layersAccordion.anyExpanded) Icons.Filled.UnfoldLess else Icons.Filled.UnfoldMore,
                                    contentDescription = if (layersAccordion.anyExpanded) kt("Collapse all", "Sbalit vše") else kt("Expand all", "Rozbalit vše"),
                                ) { layersAccordion.toggleAll() }
                                M3TopCircleButton(
                                    icon = Icons.Filled.Close,
                                    contentDescription = kt("Close layers", "Zavřít vrstvy"),
                                    onClick = close,
                                )
                            } else {
                                Box(
                                    Modifier.size(34.dp).clip(CircleShape).glossCard(CircleShape).tap(close),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Close, kt("Close layers", "Zavřít vrstvy"), tint = secondaryText, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        if (!simpleMode) {
                            val tabs = listOf(
                                kt("Layers", "Vrstvy"),
                                kt("3D & Icons", "3D a ikony"),
                                kt("Advanced", "Pokročilé"),
                            )
                            if (isM3Expressive()) {
                                M3SegmentedPill(
                                    options = listOf(0, 1, 2),
                                    selected = activeTab,
                                    label = { tabs[it] },
                                    onSelect = { activeTab = it },
                                )
                            } else {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .glossCard(CircleShape)
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    tabs.forEachIndexed { idx, label ->
                                        val isSel = activeTab == idx
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .clip(CircleShape)
                                                .background(if (isSel) interfaceAccent else Color.Transparent)
                                                .tap { activeTab = idx }
                                                .padding(vertical = 9.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                label,
                                                fontSize = 13.sp,
                                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                color = if (isSel) interfaceOnAccent else secondaryText,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                content = {
                    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = sections,
                        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        when (effectiveTab) {
                            0 -> {
                                item("type") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:style",
                                            title = kt("Map style", "Styl mapy"),
                                            icon = Icons.Filled.Map,
                                            colorHex = 0x2563EB,
                                            defaultExpanded = true,
                                        ) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    BasemapCard("Default", false, !s.satellite, Modifier.weight(1f), simple = true) { s.satellite = false }
                                                    BasemapCard("Satellite", true, s.satellite, Modifier.weight(1f), simple = true) { s.satellite = true }
                                                }
                                                if (s.satellite) {
                                                    FlowRow(
                                                        Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                                    ) {
                                                        for (src in SatelliteSource.entries) {
                                                            val chosen = s.satelliteSource == src
                                                            FilterChip(
                                                                selected = chosen,
                                                                onClick = { s.satelliteSource = src },
                                                                label = { Text(src.displayName, fontSize = 12.sp, maxLines = 1) },
                                                                colors = FilterChipDefaults.filterChipColors(
                                                                    selectedContainerColor = interfaceTonal,
                                                                    selectedLabelColor = interfaceAccentText,
                                                                    selectedLeadingIconColor = interfaceAccentText,
                                                                ),
                                                                border = FilterChipDefaults.filterChipBorder(
                                                                    enabled = true,
                                                                    selected = chosen,
                                                                    selectedBorderColor = interfaceAccent.copy(alpha = 0.8f),
                                                                    selectedBorderWidth = 1.2.dp,
                                                                ),
                                                            )
                                                        }
                                                    }
                                                }
                                                GlossPresetGrid(presets, selected, editing) { editing = null }
                                            }
                                        }
                                    } else {
                                        LayerSection(kt("Map style", "Styl mapy")) {
                                            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                BasemapCard("Default", false, !s.satellite, Modifier.weight(1f), simple = true) { s.satellite = false }
                                                BasemapCard("Satellite", true, s.satellite, Modifier.weight(1f), simple = true) { s.satellite = true }
                                            }
                                            if (s.satellite) {
                                                FlowRow(
                                                    Modifier.fillMaxWidth().padding(top = 6.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    for (src in SatelliteSource.entries) {
                                                        val chosen = s.satelliteSource == src
                                                        FilterChip(
                                                            selected = chosen,
                                                            onClick = { s.satelliteSource = src },
                                                            label = { Text(src.displayName, fontSize = 12.sp, maxLines = 1) },
                                                            colors = FilterChipDefaults.filterChipColors(
                                                                selectedContainerColor = interfaceTonal,
                                                                selectedLabelColor = interfaceAccentText,
                                                                selectedLeadingIconColor = interfaceAccentText,
                                                            ),
                                                            border = FilterChipDefaults.filterChipBorder(
                                                                enabled = true,
                                                                selected = chosen,
                                                                selectedBorderColor = interfaceAccent.copy(alpha = 0.8f),
                                                                selectedBorderWidth = 1.2.dp,
                                                            ),
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            GlossPresetGrid(presets, selected, editing) { editing = null }
                                        }
                                    }
                                }
                                item("lighting") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:lighting",
                                            title = kt("Map lighting", "Režim mapy"),
                                            icon = Icons.Filled.WbTwilight,
                                            colorHex = 0xD97706,
                                            defaultExpanded = true,
                                        ) {
                                            Box(Modifier.padding(12.dp)) {
                                                AppearanceOptions(s.mapStyleMode, MapStyleMode.entries, kt("App", "Aplikace")) { s.mapStyleMode = it }
                                            }
                                        }
                                    } else {
                                        LayerSection(kt("Map lighting", "Režim mapy")) {
                                            AppearanceOptions(s.mapStyleMode, MapStyleMode.entries, kt("App", "Aplikace")) { s.mapStyleMode = it }
                                        }
                                    }
                                }
                                item("gloss-layers-list") {
                                    val camsAvailable = !s.speedCamerasOnlyWhileNavigating
                                    val wazeAvailable = !s.noGoogle
                                    val alertsActive = (camsAvailable && MapLayer.SPEED_CAMERAS.shown) ||
                                        (wazeAvailable && s.wazeOn && MapLayer.REPORTS.shown)
                                    val alertsSub = buildString {
                                        append(kt("Incidents, closures, radars", "Nehody, uzavírky, radary"))
                                        if (liveCount != null && s.wazeOn && s.wazeOnMap) append(" · $liveCount")
                                    }
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                kt("Map layers", "Vrstvy mapy"),
                                                Modifier.weight(1f),
                                                fontSize = KType.subheadline,
                                                fontWeight = FontWeight.Bold,
                                                color = primaryText,
                                            )
                                            Row(
                                                Modifier
                                                    .glossCard(CircleShape)
                                                    .tap { s.layersGridView = !s.layersGridView }
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Icon(
                                                    if (s.layersGridView) Icons.Filled.ViewAgenda else Icons.Filled.GridView,
                                                    null,
                                                    tint = interfaceAccentText,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                                Text(
                                                    if (s.layersGridView) kt("List", "Seznam") else kt("Grid", "Mřížka"),
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = primaryText,
                                                )
                                            }
                                        }
                                        if (s.layersGridView) {
                                            val quickTiles = buildList {
                                                add(QuickLayerTile(QuickPreviewKind.TRAFFIC, kt("Traffic", "Doprava"),
                                                    MapLayer.TRAFFIC.shown, true) { LayerPreset.set(MapLayer.TRAFFIC, it, editing) })
                                                add(QuickLayerTile(QuickPreviewKind.TRANSIT, kt("Transit", "MHD"),
                                                    s.transitLines, true) { LayerPreset.set(MapLayer.TRANSIT, it, editing) })
                                                if (hasHeatmap) {
                                                    add(QuickLayerTile(QuickPreviewKind.POLICE_HEAT, kt("Police heat map", "Mapa policejních hlášení"),
                                                        s.wazeOn && s.wazeHeatmap, !s.noGoogle) { LayerPreset.set(MapLayer.POLICE_HEAT, it, editing) })
                                                }
                                                add(QuickLayerTile(QuickPreviewKind.BUILDINGS_3D, kt("3D map", "3D mapa"),
                                                    MapLayer.BUILDINGS.shown, !s.satellite) {
                                                    LayerPreset.set(MapLayer.BUILDINGS, it, editing)
                                                    if (scenery) LayerPreset.set(MapLayer.TREES, it, editing)
                                                })
                                                add(QuickLayerTile(QuickPreviewKind.RADAR, kt("Weather", "Počasí"),
                                                    s.rainRadar, true) { LayerPreset.set(MapLayer.RADAR, it, editing) })
                                                add(QuickLayerTile(QuickPreviewKind.ALERTS, kt("Alerts", "Výstrahy"),
                                                    alertsActive, camsAvailable || wazeAvailable) { on ->
                                                    if (camsAvailable) LayerPreset.set(MapLayer.SPEED_CAMERAS, on, editing)
                                                    if (wazeAvailable) {
                                                        if (on && !s.wazeOn) s.waze = true
                                                        LayerPreset.set(MapLayer.REPORTS, on, editing)
                                                    }
                                                })
                                                if (!s.noGoogle) {
                                                    add(QuickLayerTile(QuickPreviewKind.STREET_VIEW, kt("Street View", "Street View"),
                                                        s.streetViewCoverage, true) { LayerPreset.set(MapLayer.STREET_VIEW, it, editing) })
                                                }
                                                add(QuickLayerTile(QuickPreviewKind.HIKING, kt("Hiking", "Turistika"),
                                                    s.hikingTrails || s.footpaths, true) {
                                                    LayerPreset.set(MapLayer.HIKING, it, editing)
                                                    LayerPreset.set(MapLayer.FOOTPATHS, it, editing)
                                                })
                                                add(QuickLayerTile(QuickPreviewKind.CYCLING, kt("Cycling", "Kolo"),
                                                    s.bikeTrails || s.cycleways, true) {
                                                    LayerPreset.set(MapLayer.CYCLING, it, editing)
                                                    LayerPreset.set(MapLayer.CYCLEWAYS, it, editing)
                                                })
                                            }
                                            Column(
                                                Modifier.fillMaxWidth().glossCard(RoundedCornerShape(22.dp)).padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                for (row in quickTiles.chunked(3)) {
                                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        for (tile in row) VisualLayerTileCard(tile, Modifier.weight(1f))
                                                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                                                    }
                                                }
                                                AnimatedVisibility(
                                                    visible = s.transitLines,
                                                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                                ) { TransitLineFilterChips() }
                                                AnimatedVisibility(
                                                    visible = s.rainRadar,
                                                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                                ) { RadarControls(showToggle = false) }
                                            }
                                        } else {
                                            Column(
                                                Modifier.fillMaxWidth().glossCard(RoundedCornerShape(22.dp)).padding(vertical = 4.dp),
                                            ) {
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.TRAFFIC,
                                                    icon = Icons.Filled.Traffic,
                                                    title = kt("Traffic", "Doprava"),
                                                    subtitle = kt("Live flow & delays", "Provoz, zpoždění"),
                                                    checked = MapLayer.TRAFFIC.shown,
                                                    available = true,
                                                    onCheckedChange = { LayerPreset.set(MapLayer.TRAFFIC, it, editing) },
                                                )
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.TRANSIT,
                                                    icon = Icons.Filled.DirectionsTransit,
                                                    title = kt("Transit", "MHD"),
                                                    subtitle = kt("Lines and stops", "Linky a zastávky"),
                                                    checked = s.transitLines,
                                                    available = true,
                                                    onCheckedChange = { LayerPreset.set(MapLayer.TRANSIT, it, editing) },
                                                )
                                                AnimatedVisibility(
                                                    visible = s.transitLines,
                                                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                                ) {
                                                    Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                                                        TransitLineFilterChips()
                                                    }
                                                }
                                                if (hasHeatmap) {
                                                    HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                    GlossLayerSwitchRow(
                                                        layer = MapLayer.POLICE_HEAT,
                                                        icon = Icons.Filled.LocalFireDepartment,
                                                        title = kt("Police heat map", "Mapa policejních hlášení"),
                                                        subtitle = kt("Reported patrols", "Hlášené hlídky"),
                                                        checked = s.wazeOn && s.wazeHeatmap,
                                                        available = !s.noGoogle,
                                                        onCheckedChange = { LayerPreset.set(MapLayer.POLICE_HEAT, it, editing) },
                                                    )
                                                }
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.BUILDINGS,
                                                    icon = Icons.Filled.Apartment,
                                                    title = kt("3D buildings", "3D budovy"),
                                                    subtitle = kt("Extruded buildings & depth", "Budovy, výška, 3D"),
                                                    checked = MapLayer.BUILDINGS.shown,
                                                    available = !s.satellite,
                                                    onCheckedChange = {
                                                        LayerPreset.set(MapLayer.BUILDINGS, it, editing)
                                                        if (scenery) LayerPreset.set(MapLayer.TREES, it, editing)
                                                    },
                                                )
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.RADAR,
                                                    icon = Icons.Filled.WaterDrop,
                                                    title = kt("Weather", "Počasí"),
                                                    subtitle = kt("Rain radar & cloud cover", "Déšť, radar, oblačnost"),
                                                    checked = s.rainRadar,
                                                    available = true,
                                                    onCheckedChange = { LayerPreset.set(MapLayer.RADAR, it, editing) },
                                                )
                                                AnimatedVisibility(
                                                    visible = s.rainRadar,
                                                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                                ) {
                                                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                                                        RadarControls(showToggle = false)
                                                    }
                                                }
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.REPORTS,
                                                    icon = Icons.Filled.WarningAmber,
                                                    title = kt("Alerts", "Výstrahy"),
                                                    subtitle = alertsSub,
                                                    checked = alertsActive,
                                                    available = camsAvailable || wazeAvailable,
                                                    onCheckedChange = { on ->
                                                        if (camsAvailable) LayerPreset.set(MapLayer.SPEED_CAMERAS, on, editing)
                                                        if (wazeAvailable) {
                                                            if (on && !s.wazeOn) s.waze = true
                                                            LayerPreset.set(MapLayer.REPORTS, on, editing)
                                                        }
                                                    },
                                                )
                                                if (!s.noGoogle) {
                                                    HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                    GlossLayerSwitchRow(
                                                        layer = MapLayer.STREET_VIEW,
                                                        icon = Icons.Filled.Streetview,
                                                        title = kt("Street View", "Street View"),
                                                        subtitle = kt("Blue street coverage lines", "Pokrytí ulicemi"),
                                                        checked = s.streetViewCoverage,
                                                        available = true,
                                                        onCheckedChange = { LayerPreset.set(MapLayer.STREET_VIEW, it, editing) },
                                                    )
                                                }
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.HIKING,
                                                    icon = Icons.Filled.Hiking,
                                                    title = kt("Hiking", "Turistika"),
                                                    subtitle = kt("Marked trails and paths", "Značené trasy a pěšiny"),
                                                    checked = s.hikingTrails || s.footpaths,
                                                    available = true,
                                                    onCheckedChange = { on ->
                                                        LayerPreset.set(MapLayer.HIKING, on, editing)
                                                        LayerPreset.set(MapLayer.FOOTPATHS, on, editing)
                                                    },
                                                )
                                                HorizontalDivider(Modifier.padding(start = 74.dp), color = secondaryText.copy(alpha = 0.10f))
                                                GlossLayerSwitchRow(
                                                    layer = MapLayer.CYCLING,
                                                    icon = Icons.Filled.PedalBike,
                                                    title = kt("Cycling", "Kolo"),
                                                    subtitle = kt("Cycle routes and lanes", "Cyklotrasy a cyklostezky"),
                                                    checked = s.bikeTrails || s.cycleways,
                                                    available = true,
                                                    onCheckedChange = { on ->
                                                        LayerPreset.set(MapLayer.CYCLING, on, editing)
                                                        LayerPreset.set(MapLayer.CYCLEWAYS, on, editing)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                if (simpleMode) {
                                    item("simple-quick-options") {
                                        val poisOn = s.mapPlacesSource != MapPlacesSource.OFF
                                        LayerSection(kt("Icons & route extras", "Ikony a detaily mapy")) {
                                            Column(
                                                Modifier.fillMaxWidth().glossCard(RoundedCornerShape(20.dp)).padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                // 1. Icon density selector
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(
                                                        kt("Map icon density", "Hustota ikonek na mapě"),
                                                        color = primaryText,
                                                        fontSize = KType.footnote,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                    SettingChoiceCards(
                                                        MapPoiDensity.entries.map {
                                                            val icon = when (it) {
                                                                MapPoiDensity.LESS -> Icons.Filled.FilterAlt
                                                                MapPoiDensity.BALANCED -> Icons.Filled.FilterCenterFocus
                                                                MapPoiDensity.MORE -> Icons.Filled.SelectAll
                                                            }
                                                            ChoiceOption(it, it.displayName, icon)
                                                        },
                                                        s.mapPoiDensity,
                                                    ) { s.mapPoiDensity = it }
                                                }
                                                // 2 & 3. Places on map + Route weather everyday toggles
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    LayerToggle(
                                                        Modifier.weight(1f),
                                                        Icons.Filled.Place,
                                                        kt("Places on map", "Místa na mapě"),
                                                        poisOn,
                                                        true,
                                                    ) { on ->
                                                        val target = if (!on) MapPlacesSource.OFF
                                                        else if (s.noGoogle) MapPlacesSource.OPENSTREETMAP
                                                        else MapPlacesSource.BOTH
                                                        LayerPreset.set(MapLayer.GOOGLE_PLACES, target == MapPlacesSource.BOTH || target == MapPlacesSource.GOOGLE, null)
                                                        LayerPreset.set(MapLayer.OSM_PLACES, target == MapPlacesSource.BOTH || target == MapPlacesSource.OPENSTREETMAP, null)
                                                    }
                                                    LayerToggle(
                                                        Modifier.weight(1f),
                                                        Icons.Filled.Cloud,
                                                        stringResource(R.string.route_weather),
                                                        s.routeWeather,
                                                        true,
                                                    ) { s.routeWeather = it }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            1 -> {
                                item("3d-details") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:3d",
                                            title = kt("3D and terrain", "3D a terén"),
                                            icon = Icons.Filled.Terrain,
                                            colorHex = 0x16A34A,
                                            defaultExpanded = true,
                                        ) {
                                            M3LayerCardList(details, editing)
                                        }
                                    } else {
                                        LayerGrid(kt("3D and terrain", "3D a terén"), details, editing)
                                    }
                                }
                                item("places") {
                                    val placeModes = if (s.noGoogle) listOf(MapPlacesSource.OPENSTREETMAP, MapPlacesSource.OFF) else MapPlacesSource.entries
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:places",
                                            title = kt("Places on the map", "Místa na mapě"),
                                            icon = Icons.Filled.Place,
                                            colorHex = 0x2563EB,
                                            defaultExpanded = true,
                                        ) {
                                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                PlacesSourceOptions(s.mapPlacesSource, placeModes) { mode ->
                                                    val showGoogle = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.GOOGLE
                                                    val showOsm = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.OPENSTREETMAP
                                                    LayerPreset.set(MapLayer.GOOGLE_PLACES, showGoogle, editing)
                                                    LayerPreset.set(MapLayer.OSM_PLACES, showOsm, editing)
                                                }
                                                if (s.mapPlacesSource != MapPlacesSource.OFF) {
                                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Text(
                                                            kt("Place density & zoom threshold", "Hustota a přiblížení míst na mapě"),
                                                            color = secondaryText,
                                                            fontSize = KType.caption,
                                                            fontWeight = FontWeight.SemiBold,
                                                        )
                                                        SettingChoiceCards(
                                                            MapPoiDensity.entries.map {
                                                                val icon = when (it) {
                                                                    MapPoiDensity.LESS -> Icons.Filled.FilterAlt
                                                                    MapPoiDensity.BALANCED -> Icons.Filled.FilterCenterFocus
                                                                    MapPoiDensity.MORE -> Icons.Filled.SelectAll
                                                                }
                                                                ChoiceOption(it, it.displayName, icon)
                                                            },
                                                            s.mapPoiDensity,
                                                        ) { s.mapPoiDensity = it }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        LayerSection(kt("Places on the map", "Místa na mapě")) {
                                            PlacesSourceOptions(s.mapPlacesSource, placeModes) { mode ->
                                                val showGoogle = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.GOOGLE
                                                val showOsm = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.OPENSTREETMAP
                                                LayerPreset.set(MapLayer.GOOGLE_PLACES, showGoogle, editing)
                                                LayerPreset.set(MapLayer.OSM_PLACES, showOsm, editing)
                                            }
                                            if (s.mapPlacesSource != MapPlacesSource.OFF) {
                                                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    Text(
                                                        kt("Place density & zoom threshold", "Hustota a přiblížení míst na mapě"),
                                                        color = secondaryText,
                                                        fontSize = KType.caption,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                    SettingChoiceCards(
                                                        MapPoiDensity.entries.map {
                                                            val icon = when (it) {
                                                                MapPoiDensity.LESS -> Icons.Filled.FilterAlt
                                                                MapPoiDensity.BALANCED -> Icons.Filled.FilterCenterFocus
                                                                MapPoiDensity.MORE -> Icons.Filled.SelectAll
                                                            }
                                                            ChoiceOption(it, it.displayName, icon)
                                                        },
                                                        s.mapPoiDensity,
                                                    ) { s.mapPoiDensity = it }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                item("traffic") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:adv-traffic",
                                            title = kt("Traffic and cameras", "Doprava a kamery"),
                                            icon = Icons.Filled.Traffic,
                                            colorHex = 0xDC2626,
                                            footer = if (liveCount != null && s.wazeOn && (s.wazeOnMap || s.wazeHeatmap)) {
                                                kt("Waze reports · $liveCount", "Hlášení Waze · $liveCount")
                                            } else null,
                                            defaultExpanded = true,
                                        ) {
                                            M3LayerCardList(traffic, editing)
                                        }
                                    } else {
                                        LayerGrid(kt("Traffic and cameras", "Doprava a kamery"), traffic, editing) {
                                            if (liveCount != null && s.wazeOn && (s.wazeOnMap || s.wazeHeatmap)) {
                                                Text(kt("Waze reports · $liveCount", "Hlášení Waze · $liveCount"),
                                                    color = secondaryText, fontSize = KType.caption)
                                            }
                                        }
                                    }
                                }
                                item("paths") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:adv-paths",
                                            title = kt("Routes and paths", "Trasy a cesty"),
                                            icon = Icons.Filled.Hiking,
                                            colorHex = 0x16A34A,
                                            defaultExpanded = true,
                                        ) {
                                            M3LayerCardList(paths, editing)
                                        }
                                    } else {
                                        LayerGrid(kt("Routes and paths", "Trasy a cesty"), paths, editing)
                                    }
                                }
                                item("weather") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:adv-weather",
                                            title = kt("Weather", "Počasí"),
                                            icon = Icons.Filled.WaterDrop,
                                            colorHex = 0x0284C7,
                                            defaultExpanded = true,
                                        ) {
                                            M3LayerSwitchRow(
                                                icon = Icons.Filled.WaterDrop,
                                                colorHex = 0x0284C7,
                                                title = kt("Rain radar", "Srážkový radar"),
                                                checked = s.rainRadar,
                                                onCheckedChange = { LayerPreset.set(MapLayer.RADAR, it, editing) },
                                            )
                                            HorizontalDivider(Modifier.padding(start = 64.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f))
                                            M3LayerSwitchRow(
                                                icon = Icons.Filled.Cloud,
                                                colorHex = 0x6366F1,
                                                title = stringResource(R.string.route_weather),
                                                checked = s.routeWeather,
                                                onCheckedChange = { s.routeWeather = it },
                                            )
                                            AnimatedVisibility(
                                                visible = s.rainRadar,
                                                enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                            ) {
                                                Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                                    RadarControls(showToggle = false)
                                                }
                                            }
                                        }
                                    } else {
                                        LayerSection(kt("Weather", "Počasí"), (if (s.rainRadar) 1 else 0) + (if (s.routeWeather) 1 else 0), 2) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                                LayerToggle(Modifier.weight(1f), Icons.Filled.WaterDrop, kt("Rain radar", "Srážkový radar"),
                                                    s.rainRadar, true) { LayerPreset.set(MapLayer.RADAR, it, editing) }
                                                LayerToggle(Modifier.weight(1f), Icons.Filled.Cloud, stringResource(R.string.route_weather),
                                                    s.routeWeather, true) { s.routeWeather = it }
                                            }
                                            AnimatedVisibility(
                                                visible = s.rainRadar,
                                                enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                            ) { RadarControls(showToggle = false) }
                                        }
                                    }
                                }
                                item("interface") {
                                    if (expressive) {
                                        M3AccordionGroup(
                                            key = "layers:adv-appearance",
                                            title = kt("App appearance", "Vzhled rozhraní"),
                                            icon = Icons.Filled.Palette,
                                            colorHex = 0xEC4899,
                                            defaultExpanded = s.layersAppearanceExpanded,
                                        ) {
                                            Column {
                                                Box(Modifier.padding(12.dp)) {
                                                    AppearanceOptions(s.theme, ThemeMode.entries, kt("System", "Systém")) { s.theme = it }
                                                }
                                                MapInterfaceColors()
                                            }
                                        }
                                    } else {
                                        val arrowRotation by animateFloatAsState(if (s.layersAppearanceExpanded) 180f else 0f,
                                            tween(200, easing = FastOutSlowInEasing), label = "appearanceChevron")
                                        Column(Modifier.fillMaxWidth().glossCard(RoundedCornerShape(20.dp))) {
                                            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                                                .tap { s.layersAppearanceExpanded = !s.layersAppearanceExpanded }.padding(horizontal = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                                Icon(Icons.Filled.Palette, null, tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                                                Text(kt("App appearance", "Vzhled rozhraní"), Modifier.weight(1f), color = primaryText, fontWeight = FontWeight.Bold)
                                                Icon(Icons.Filled.ExpandMore, null, tint = secondaryText, modifier = Modifier.rotate(arrowRotation))
                                            }
                                            AnimatedVisibility(
                                                visible = s.layersAppearanceExpanded,
                                                enter = expandVertically(tween(210, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                                exit = shrinkVertically(tween(170, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                            ) {
                                                Column {
                                                    Box(Modifier.padding(horizontal = 8.dp)) {
                                                        AppearanceOptions(s.theme, ThemeMode.entries, kt("System", "Systém")) { s.theme = it }
                                                    }
                                                    MapInterfaceColors()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                })
        }
    }
    }
}

private fun layerColorHex(layer: MapLayer): Long = when (layer) {
    MapLayer.TRAFFIC, MapLayer.SPEED_CAMERAS -> 0xDC2626
    MapLayer.TRANSIT -> 0x7C3AED
    MapLayer.POLICE_HEAT, MapLayer.PLATE_CAMERAS, MapLayer.SURVEILLANCE, MapLayer.LIVE_CAMERAS -> 0x2563EB
    MapLayer.BUILDINGS, MapLayer.TERRAIN_3D -> 0x0F766E
    MapLayer.RADAR -> 0x0284C7
    MapLayer.REPORTS -> 0xD97706
    MapLayer.STREET_VIEW -> 0x0EA5E9
    MapLayer.HIKING, MapLayer.FOOTPATHS, MapLayer.HILLSHADE, MapLayer.TREES -> 0x16A34A
    MapLayer.CYCLING, MapLayer.CYCLEWAYS -> 0x059669
    MapLayer.HORIZON_PEAKS -> 0x6366F1
    MapLayer.LAMPS -> 0xEAB308
    else -> 0x2563EB
}

@Composable
private fun M3LayerSwitchRow(
    icon: ImageVector,
    colorHex: Long,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    available: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = available, role = Role.Switch) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onCheckedChange(it)
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        M3IconBadge(icon, colorHex, size = 38.dp, iconSize = 19.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (available) primaryText else secondaryText.copy(alpha = 0.55f),
                maxLines = 1,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 12.sp, color = secondaryText, maxLines = 1)
            }
        }
        M3ExpressiveSwitch(
            checked = checked && available,
            enabled = available,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun M3LayerCardList(layers: List<LayerCard>, editing: LayerPreset?) {
    layers.forEachIndexed { idx, entry ->
        if (idx > 0) {
            HorizontalDivider(
                Modifier.padding(start = 64.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
            )
        }
        M3LayerSwitchRow(
            icon = entry.icon,
            colorHex = layerColorHex(entry.layer),
            title = entry.title,
            checked = entry.active,
            available = entry.available,
            onCheckedChange = { entry.change(it, editing) },
        )
    }
}

@Composable
private fun TransitLineFilterChips() {
    val active = AppSettings.transitVisibleModes
    val allModes = app.kite.core.TransitModeFilter.entries.toSet()
    val allOn = active.size == allModes.size
    val items = listOf(
        Triple(app.kite.core.TransitModeFilter.TRAIN, Icons.Filled.Train, kt("Train", "Vlak")),
        Triple(app.kite.core.TransitModeFilter.METRO, Icons.Filled.Subway, kt("Metro", "Metro")),
        Triple(app.kite.core.TransitModeFilter.TRAM, Icons.Filled.Tram, kt("Tram", "Tramvaj")),
        Triple(app.kite.core.TransitModeFilter.BUS, Icons.Filled.DirectionsBus, kt("Bus", "Autobus")),
        Triple(app.kite.core.TransitModeFilter.FERRY, Icons.Filled.DirectionsBoat, kt("Ferry", "Loď")),
        Triple(app.kite.core.TransitModeFilter.CABLE, Icons.Filled.Terrain, kt("Cable", "Lanovka")),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            kt("Visible transit lines (tap All again to clear)", "Zobrazené linky MHD (2× Vše = skrýt vše)"),
            fontSize = KType.caption,
            fontWeight = FontWeight.SemiBold,
            color = secondaryText,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val chipColors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = interfaceTonal,
                selectedLabelColor = interfaceAccentText,
                selectedLeadingIconColor = interfaceAccentText,
            )
            FilterChip(
                selected = allOn,
                onClick = {
                    AppSettings.transitVisibleModes = if (allOn) emptySet() else allModes
                },
                leadingIcon = { Icon(Icons.Filled.GridView, null, Modifier.size(15.dp)) },
                label = { Text(kt("All", "Vše"), fontSize = 12.sp, maxLines = 1) },
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = allOn,
                    selectedBorderColor = interfaceAccent.copy(alpha = 0.8f),
                    selectedBorderWidth = 1.2.dp,
                ),
            )
            for ((mode, icon, label) in items) {
                val group = if (mode == app.kite.core.TransitModeFilter.BUS) {
                    setOf(app.kite.core.TransitModeFilter.BUS, app.kite.core.TransitModeFilter.TROLLEYBUS)
                } else setOf(mode)
                val on = mode in active
                FilterChip(
                    selected = on,
                    onClick = {
                        AppSettings.transitVisibleModes = if (on) active - group else active + group
                    },
                    leadingIcon = { Icon(icon, null, Modifier.size(15.dp)) },
                    label = { Text(label, fontSize = 12.sp, maxLines = 1) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = on,
                        selectedBorderColor = interfaceAccent.copy(alpha = 0.8f),
                        selectedBorderWidth = 1.2.dp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun GlossPresetGrid(
    entries: List<Triple<LayerPreset, ImageVector, String>>,
    selected: LayerPreset,
    editing: LayerPreset?,
    stopEditing: () -> Unit,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val expressive = isM3Expressive()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((preset, icon, title) in entries) {
                val isSel = selected == preset
                val shape = CircleShape
                Row(
                    Modifier
                        .glossCard(shape, accentBorder = isSel)
                        .tap {
                            if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            stopEditing()
                            LayerPreset.choose(preset)
                        }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(icon, null, tint = if (isSel) interfaceAccentText else secondaryText, modifier = Modifier.size(16.dp))
                    Text(
                        title,
                        fontSize = 13.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSel) interfaceAccentText else secondaryText,
                        maxLines = 1,
                    )
                }
            }
        }
        if (editing != null) {
            val name = entries.first { it.first == editing }.third
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    kt("Editing $name · saved automatically", "Úprava předvolby $name · ukládá se automaticky"),
                    modifier = Modifier.weight(1f),
                    color = secondaryText,
                    fontSize = KType.caption,
                )
                if (editing.name in AppSettings.savedLayerPresets) {
                    TextButton({ LayerPreset.reset(editing) }) { Text(kt("Reset", "Obnovit")) }
                }
            }
        }
    }
}

@Composable
private fun GlossLayerSwitchRow(
    layer: MapLayer,
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    available: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    if (isM3Expressive()) {
        M3LayerSwitchRow(
            icon = icon,
            colorHex = layerColorHex(layer),
            title = title,
            subtitle = subtitle,
            checked = checked,
            available = available,
            onCheckedChange = onCheckedChange,
        )
        return
    }
    val dark = LocalDark.current
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled = available, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(width = 50.dp, height = 40.dp)
                .clip(RoundedCornerShape(11.dp))
                .border(1.dp, if (checked && available) interfaceAccent.copy(alpha = 0.65f) else secondaryText.copy(alpha = 0.16f), RoundedCornerShape(11.dp)),
        ) {
            LayerThumbnail(layer, icon, dark, basemap = false, satellite = false, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (available) primaryText else secondaryText.copy(alpha = 0.55f),
                maxLines = 1,
            )
            Text(
                subtitle,
                fontSize = 12.sp,
                color = secondaryText,
                maxLines = 1,
            )
        }
        if (isM3Expressive()) {
            M3ExpressiveSwitch(
                checked = checked && available,
                enabled = available,
                onCheckedChange = onCheckedChange,
            )
        } else {
            Switch(
                checked = checked && available,
                onCheckedChange = null,
                enabled = available,
            )
        }
    }
}

private enum class QuickPreviewKind {
    STREET_VIEW, TRAFFIC, TRANSIT, POLICE_HEAT, HIKING, CYCLING, BUILDINGS_3D, RADAR, ALERTS
}

private data class QuickLayerTile(
    val kind: QuickPreviewKind,
    val label: String,
    val checked: Boolean,
    val available: Boolean,
    val onToggle: (Boolean) -> Unit,
)

@Composable
private fun VisualLayerTileCard(tile: QuickLayerTile, modifier: Modifier = Modifier) {
    val dark = LocalDark.current
    val active = tile.checked && tile.available
    val border = if (active) interfaceAccent else secondaryText.copy(alpha = 0.22f)
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .toggleable(tile.checked, enabled = tile.available, role = Role.Checkbox, onValueChange = tile.onToggle)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(360f / 220f)
                .clip(RoundedCornerShape(15.dp))
                .border(if (active) 2.5.dp else 1.dp, border, RoundedCornerShape(15.dp)),
        ) {
            VisualLayerPreview(tile.kind, dark, Modifier.fillMaxSize())
            if (active) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(interfaceAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Check, null, tint = interfaceOnAccent, modifier = Modifier.size(12.dp))
                }
            }
            if (!tile.available) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            }
        }
        Text(
            tile.label,
            fontSize = 11.5.sp,
            lineHeight = 13.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (!tile.available) secondaryText.copy(alpha = 0.5f) else if (active) interfaceAccentText else primaryText,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun VisualLayerPreview(kind: QuickPreviewKind, dark: Boolean, modifier: Modifier) {
    val (layer, icon) = when (kind) {
        QuickPreviewKind.STREET_VIEW -> MapLayer.STREET_VIEW to Icons.Filled.Streetview
        QuickPreviewKind.TRAFFIC -> MapLayer.TRAFFIC to Icons.Filled.Traffic
        QuickPreviewKind.TRANSIT -> MapLayer.TRANSIT to Icons.Filled.DirectionsTransit
        QuickPreviewKind.POLICE_HEAT -> MapLayer.POLICE_HEAT to Icons.Filled.LocalFireDepartment
        QuickPreviewKind.HIKING -> MapLayer.HIKING to Icons.Filled.Hiking
        QuickPreviewKind.CYCLING -> MapLayer.CYCLING to Icons.Filled.PedalBike
        QuickPreviewKind.BUILDINGS_3D -> MapLayer.BUILDINGS to Icons.Filled.Apartment
        QuickPreviewKind.RADAR -> MapLayer.RADAR to Icons.Filled.WaterDrop
        QuickPreviewKind.ALERTS -> MapLayer.REPORTS to Icons.Filled.WarningAmber
    }
    LayerThumbnail(layer, icon, dark, basemap = false, satellite = false, modifier = modifier)
}

@Composable
private fun LayerThumbnail(
    layer: MapLayer?, glyph: ImageVector?, dark: Boolean, basemap: Boolean, satellite: Boolean, modifier: Modifier,
) {
    @Suppress("UNUSED_VARIABLE")
    val unusedGlyph = glyph
    val resId = when {
        basemap && satellite -> if (dark) R.drawable.layer_preview_satellite_dark else R.drawable.layer_preview_satellite_light
        basemap -> if (dark) R.drawable.layer_preview_default_dark else R.drawable.layer_preview_default_light
        layer == MapLayer.TRAFFIC -> if (dark) R.drawable.layer_preview_traffic_dark else R.drawable.layer_preview_traffic_light
        layer == MapLayer.TRANSIT -> if (dark) R.drawable.layer_preview_transit_dark else R.drawable.layer_preview_transit_light
        layer == MapLayer.POLICE_HEAT -> if (dark) R.drawable.layer_preview_police_heat_dark else R.drawable.layer_preview_police_heat_light
        layer == MapLayer.BUILDINGS || layer == MapLayer.TERRAIN_3D || layer == MapLayer.TREES || layer == MapLayer.LAMPS ->
            if (dark) R.drawable.layer_preview_3d_map_dark else R.drawable.layer_preview_3d_map_light
        layer == MapLayer.RADAR -> if (dark) R.drawable.layer_preview_weather_dark else R.drawable.layer_preview_weather_light
        layer == MapLayer.REPORTS || layer == MapLayer.SPEED_CAMERAS ->
            if (dark) R.drawable.layer_preview_alerts_dark else R.drawable.layer_preview_alerts_light
        layer == MapLayer.STREET_VIEW -> if (dark) R.drawable.layer_preview_street_view_dark else R.drawable.layer_preview_street_view_light
        layer == MapLayer.HIKING || layer == MapLayer.FOOTPATHS || layer == MapLayer.HILLSHADE || layer == MapLayer.HORIZON_PEAKS ->
            if (dark) R.drawable.layer_preview_hiking_dark else R.drawable.layer_preview_hiking_light
        layer == MapLayer.CYCLING || layer == MapLayer.CYCLEWAYS ->
            if (dark) R.drawable.layer_preview_cycling_dark else R.drawable.layer_preview_cycling_light
        else -> if (dark) R.drawable.layer_preview_default_dark else R.drawable.layer_preview_default_light
    }
    Image(
        painter = painterResource(id = resId),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

private data class LayerCard(
    val layer: MapLayer, val icon: ImageVector, val title: String, val wide: Boolean = false, val available: Boolean = true,
) {
    val active: Boolean get() = available && layer.shown && when (layer) {
        MapLayer.REPORTS, MapLayer.POLICE_HEAT -> AppSettings.wazeOn
        MapLayer.LIVE_CAMERAS -> AppSettings.showsRoadCams || AppSettings.showsWebcams
        else -> true
    }

    fun change(show: Boolean, editing: LayerPreset?) {
        if (show && layer in listOf(MapLayer.REPORTS, MapLayer.POLICE_HEAT)) AppSettings.waze = true
        if (show && layer == MapLayer.LIVE_CAMERAS) {
            AppSettings.liveCams = true
            if (!AppSettings.showsRoadCams && !AppSettings.showsWebcams) AppSettings.liveRoadCams = true
        }
        LayerPreset.set(layer, show, editing)
    }
}

@Composable
private fun LayerPresets(
    entries: List<Triple<LayerPreset, ImageVector, String>>,
    selected: LayerPreset,
    editing: LayerPreset?,
    stopEditing: () -> Unit,
) {
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(entries.size) { index ->
            val (preset, icon, title) = entries[index]
            val chosen = selected == preset
            FilterChip(
                selected = chosen,
                onClick = {
                    stopEditing()
                    LayerPreset.choose(preset)
                },
                label = { Text(title) },
                leadingIcon = { Icon(icon, null, Modifier.size(17.dp)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = interfaceTonal,
                    selectedLabelColor = interfaceAccentText,
                    selectedLeadingIconColor = interfaceAccentText,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = chosen,
                    selectedBorderColor = interfaceAccent.copy(alpha = 0.8f),
                    selectedBorderWidth = 1.2.dp,
                ),
            )
        }
    }
    if (editing != null) {
        val name = entries.first { it.first == editing }.third
        Text(kt("Editing $name · saved automatically", "Úprava předvolby $name · ukládá se automaticky"),
            modifier = Modifier.padding(top = 6.dp), color = secondaryText, fontSize = KType.caption)
        if (editing.name in AppSettings.savedLayerPresets) {
            TextButton({ LayerPreset.reset(editing) }) { Text(kt("Restore original preset", "Obnovit původní předvolbu")) }
        }
    }
}

@Composable
private fun LayerGrid(title: String, layers: List<LayerCard>, editing: LayerPreset?, extra: @Composable ColumnScope.() -> Unit = {}) {
    LayerSection(title, layers.count(LayerCard::active), layers.size) {
        val rows = buildList<List<LayerCard>> {
            val pending = mutableListOf<LayerCard>()
            for (entry in layers) {
                if (entry.wide) {
                    if (pending.isNotEmpty()) { add(pending.toList()); pending.clear() }
                    add(listOf(entry))
                } else {
                    pending += entry
                    if (pending.size == 2) { add(pending.toList()); pending.clear() }
                }
            }
            if (pending.isNotEmpty()) add(pending.toList())
        }
        for (group in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (entry in group) {
                    LayerToggle(if (group.size == 1) Modifier.fillMaxWidth() else Modifier.weight(1f),
                        entry.icon, entry.title, entry.active, entry.available) { entry.change(it, editing) }
                }
            }
        }
        extra()
    }
}

@Composable
private fun LayerSection(title: String, active: Int? = null, count: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    val icon = when (title) {
        kt("Weather", "Počasí") -> Icons.Filled.Cloud
        kt("Traffic and cameras", "Doprava a kamery") -> Icons.Filled.Traffic
        kt("Routes and paths", "Trasy a cesty") -> Icons.Filled.Route
        kt("Places on the map", "Místa na mapě") -> Icons.Filled.Place
        else -> Icons.Filled.Layers
    }
    M3AccordionGroup(key = "layer:$title", title = title, icon = icon, colorHex = 0x2B5B7A,
        footer = if (active != null && count != null) "$active / $count" else null) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun BasemapCard(title: String, satellite: Boolean, selected: Boolean, modifier: Modifier,
                        simple: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.glossCard(shape, accentBorder = selected)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        SimpleBasemapPreview(satellite, Modifier.fillMaxWidth().height(if (simple) 78.dp else 66.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(localizeLabel(title), color = primaryText, fontSize = KType.subheadline,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            LayerCheck(selected)
        }
    }
}

@Composable
private fun SimpleBasemapPreview(satellite: Boolean, modifier: Modifier) {
    LayerThumbnail(null, null, LocalDark.current, basemap = true, satellite = satellite, modifier = modifier)
}

@Composable
internal fun PlacesSourceOptions(selected: MapPlacesSource, modes: List<MapPlacesSource>, choose: (MapPlacesSource) -> Unit) {
    SettingChoiceCards(
        modes.map { mode ->
            when (mode) {
                MapPlacesSource.BOTH -> ChoiceOption(mode, kt("Smart", "Chytré"), Icons.Filled.AutoAwesome)
                MapPlacesSource.GOOGLE -> ChoiceOption(mode, "Google", Icons.Filled.Place)
                MapPlacesSource.OPENSTREETMAP -> ChoiceOption(mode, "OSM", Icons.Filled.Map)
                MapPlacesSource.OFF -> ChoiceOption(mode, kt("Off", "Vypnuto"), Icons.Filled.VisibilityOff)
            }
        },
        selected,
        onSelect = choose,
    )
}

@Composable
internal fun <T> AppearanceOptions(selected: T, modes: List<T>, automaticLabel: String, choose: (T) -> Unit) {
    SettingChoiceCards(
        modes.mapIndexed { index, mode ->
            val (icon, label) = if (mode is ThemeMode) {
                when (mode) {
                    ThemeMode.SYSTEM -> Icons.Filled.SettingsBrightness to automaticLabel
                    ThemeMode.LIGHT -> Icons.Filled.LightMode to kt("Light", "Světlý")
                    ThemeMode.DARK -> Icons.Filled.DarkMode to kt("Dark", "Tmavý")
                    ThemeMode.BLACK -> Icons.Filled.Contrast to kt("Pure black", "Čistě černý")
                    ThemeMode.SUN -> Icons.Filled.WbTwilight to kt("Sunrise", "Slunce")
                }
            } else when (index) {
                1 -> Icons.Filled.LightMode to kt("Light", "Světlý")
                2 -> Icons.Filled.DarkMode to kt("Dark", "Tmavý")
                3 -> Icons.Filled.WbTwilight to kt("Sunrise", "Slunce")
                else -> Icons.Filled.SettingsBrightness to automaticLabel
            }
            ChoiceOption(mode, label, icon)
        },
        selected,
        onSelect = choose,
    )
}

@Composable
private fun LayerToggle(modifier: Modifier, icon: ImageVector, title: String, on: Boolean, available: Boolean, toggle: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    val activeInk = interfaceAccentText
    val background = if (on) interfaceAccent.copy(alpha = 0.12f).compositeOver(interfaceGround) else interfaceGround
    val borderColor = if (on) activeInk.copy(alpha = 0.72f) else secondaryText.copy(alpha = 0.23f)
    Row(modifier.heightIn(min = 48.dp).clip(shape).background(background).border(1.dp, borderColor, shape)
        .toggleable(on, enabled = available, role = Role.Switch, onValueChange = toggle).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (on) activeInk else secondaryText, modifier = Modifier.size(19.dp))
        Text(title, color = if (available) primaryText else secondaryText, fontSize = KType.caption,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f))
        LayerCheck(on)
    }
}

@Composable
private fun LayerCheck(on: Boolean) {
    val outline = if (on) Color.Transparent else secondaryText.copy(alpha = 0.38f)
    Box(Modifier.size(17.dp).clip(CircleShape).background(if (on) interfaceAccent else Color.Transparent)
        .border(1.dp, outline, CircleShape), contentAlignment = Alignment.Center) {
        if (on) Icon(Icons.Filled.Check, null, tint = interfaceOnAccent, modifier = Modifier.size(12.dp))
    }
}
