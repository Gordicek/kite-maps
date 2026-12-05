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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.Waze
import app.kite.core.WazeAlert

@Composable
fun LayersSheet(
    sections: androidx.compose.foundation.lazy.LazyListState,
    liveCount: Int? = null,
    acceptsInput: Boolean = true,
    panelModifier: Modifier = Modifier,
    close: () -> Unit,
) {
    val s = AppSettings
    var detent by remember { mutableStateOf(SheetDetent.HALF) }
    val selected = LayerPreset.current(MapLayer.visibleMask())
    var editing by remember { mutableStateOf<LayerPreset?>(null) }
    var saveMenu by remember { mutableStateOf(false) }
    val presets = listOf(
        Triple(LayerPreset.DRIVE, Icons.Filled.DirectionsCar, kt("Drive", "Auto")),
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
    ) + if (hasHeatmap) listOf(LayerCard(MapLayer.POLICE_HEAT, Icons.Filled.LocalFireDepartment,
        kt("Police heat map", "Mapa policejních hlášení"), wide = true, available = !s.noGoogle)) else emptyList()
    val paths = listOf(
        LayerCard(MapLayer.HIKING, Icons.Filled.Hiking, kt("Hiking routes", "Turistické trasy")),
        LayerCard(MapLayer.CYCLING, Icons.Filled.PedalBike, kt("Cycling routes", "Cyklistické trasy")),
        LayerCard(MapLayer.FOOTPATHS, Icons.Filled.DirectionsWalk, kt("Footpaths", "Chodníky")),
        LayerCard(MapLayer.CYCLEWAYS, Icons.Filled.PedalBike, kt("Cycleways", "Cyklostezky")),
        LayerCard(MapLayer.TRANSIT, Icons.Filled.Tram, kt("Public transport", "Veřejná doprava")),
        LayerCard(MapLayer.HORIZON_PEAKS, Icons.Filled.Landscape, kt("Horizon Peaks", "Vrcholy na obzoru"),
            available = s.horizonPeaksEnabled),
        LayerCard(MapLayer.STREET_VIEW, Icons.Filled.Streetview, kt("Street View lines", "Street View pokrytí"), wide = true, available = !s.noGoogle),
    )
    val details = listOf(
        LayerCard(MapLayer.BUILDINGS, Icons.Filled.Apartment, kt("3D buildings", "3D budovy"), available = !s.satellite),
        LayerCard(MapLayer.TERRAIN_3D, Icons.Filled.Terrain, kt("3D terrain", "3D terén"), available = scenery),
        LayerCard(MapLayer.HILLSHADE, Icons.Filled.Landscape, kt("Hillshade", "Stínování terénu"), available = !s.satellite),
        LayerCard(MapLayer.TREES, Icons.Filled.Park, kt("Trees", "Stromy"), available = scenery),
        LayerCard(MapLayer.LAMPS, Icons.Filled.Lightbulb, kt("Street lamps", "Pouliční lampy"), wide = true, available = scenery),
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        val clearTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 5.dp
        val panelHitArea = if (acceptsInput) Modifier.pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        } else Modifier
        Box(Modifier.align(Alignment.BottomCenter).then(panelModifier).then(panelHitArea)) {
            BottomSheet(detent, { detent = it }, height, topClearance = clearTop,
                opaque = true, allowPeek = false, halfFraction = 0.60f, edgeToEdge = true,
                onDismiss = close, dismissOnDragFromExpanded = true, detentAnimationMillis = 185,
                header = {
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(kt("Map & layers", "Mapa a vrstvy"), Modifier.weight(1f),
                            fontSize = KType.title3, fontWeight = FontWeight.ExtraBold, color = primaryText)
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(interfaceChip)
                                .tap { s.advancedLayersSheet = !s.advancedLayersSheet }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                if (s.advancedLayersSheet) Icons.Filled.GridView else Icons.Filled.Tune,
                                null,
                                tint = interfaceAccentText,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                if (s.advancedLayersSheet) kt("Simple", "Jednoduchý") else kt("Detailed", "Podrobný"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                            )
                        }
                        if (s.advancedLayersSheet) {
                            Box {
                                val label = when {
                                    editing != null -> kt("Finish editing preset", "Dokončit úpravu předvolby")
                                    selected == LayerPreset.CUSTOM -> kt("Save layers to a preset", "Uložit vrstvy do předvolby")
                                    else -> kt("Edit this preset", "Upravit tuto předvolbu")
                                }
                                IconButton({
                                    when {
                                        editing != null -> editing = null
                                        selected == LayerPreset.CUSTOM -> saveMenu = true
                                        else -> editing = selected
                                    }
                                }) { Icon(if (editing != null) Icons.Filled.Check else Icons.Filled.Edit, label, tint = interfaceAccentText) }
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
                        IconButton(close) { Icon(Icons.Filled.Close, kt("Close layers", "Zavřít vrstvy"), tint = secondaryText) }
                    }
                },
                content = {
                    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = sections,
                        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(15.dp)) {
                        item("type") {
                            LayerSection(kt("Map type", "Typ mapy")) {
                                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BasemapCard("Default", false, !s.satellite, Modifier.weight(1f), simple = !s.advancedLayersSheet) { s.satellite = false }
                                    BasemapCard("Satellite", true, s.satellite, Modifier.weight(1f), simple = !s.advancedLayersSheet) { s.satellite = true }
                                }
                                if (s.satellite) {
                                    FlowRow(
                                        Modifier.fillMaxWidth().padding(top = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        for (src in SatelliteSource.entries) {
                                            FilterChip(
                                                selected = s.satelliteSource == src,
                                                onClick = { s.satelliteSource = src },
                                                label = { Text(src.displayName, fontSize = 12.sp, maxLines = 1) },
                                            )
                                        }
                                    }
                                }
                                LayerPresets(presets, selected, editing) { editing = null }
                            }
                        }
                        if (!s.advancedLayersSheet) {
                            item("quick-details") {
                                val quickTiles = buildList {
                                    if (!s.noGoogle) {
                                        add(QuickLayerTile(QuickPreviewKind.STREET_VIEW, kt("Street View", "Street View"),
                                            s.streetViewCoverage, true) { LayerPreset.set(MapLayer.STREET_VIEW, it, null) })
                                    }
                                    add(QuickLayerTile(QuickPreviewKind.TRAFFIC, kt("Traffic", "Doprava"),
                                        MapLayer.TRAFFIC.shown, true) { LayerPreset.set(MapLayer.TRAFFIC, it, null) })
                                    add(QuickLayerTile(QuickPreviewKind.TRANSIT, kt("Transit", "MHD"),
                                        s.transitLines, true) { LayerPreset.set(MapLayer.TRANSIT, it, null) })
                                    add(QuickLayerTile(QuickPreviewKind.HIKING, kt("Hiking", "Turistika"),
                                        s.hikingTrails, true) { LayerPreset.set(MapLayer.HIKING, it, null) })
                                    add(QuickLayerTile(QuickPreviewKind.CYCLING, kt("Cycling", "Kolo"),
                                        s.bikeTrails || s.cycleways, true) {
                                        LayerPreset.set(MapLayer.CYCLING, it, null)
                                        LayerPreset.set(MapLayer.CYCLEWAYS, it, null)
                                    })
                                    add(QuickLayerTile(QuickPreviewKind.BUILDINGS_3D, kt("3D map", "3D mapa"),
                                        MapLayer.BUILDINGS.shown, !s.satellite) {
                                        LayerPreset.set(MapLayer.BUILDINGS, it, null)
                                        if (scenery) LayerPreset.set(MapLayer.TREES, it, null)
                                    })
                                    add(QuickLayerTile(QuickPreviewKind.RADAR, kt("Rain radar", "Srážky"),
                                        s.rainRadar, true) { LayerPreset.set(MapLayer.RADAR, it, null) })
                                    val camsAvailable = !s.speedCamerasOnlyWhileNavigating
                                    val wazeAvailable = !s.noGoogle
                                    val alertsActive = (camsAvailable && MapLayer.SPEED_CAMERAS.shown) ||
                                        (wazeAvailable && s.wazeOn && MapLayer.REPORTS.shown)
                                    add(QuickLayerTile(QuickPreviewKind.ALERTS, kt("Alerts & Radars", "Radary a hlášení"),
                                        alertsActive, camsAvailable || wazeAvailable) { on ->
                                        if (camsAvailable) LayerPreset.set(MapLayer.SPEED_CAMERAS, on, null)
                                        if (wazeAvailable) {
                                            if (on && !s.wazeOn) s.waze = true
                                            LayerPreset.set(MapLayer.REPORTS, on, null)
                                        }
                                    })
                                }
                                LayerSection(kt("Map details", "Detaily mapy")) {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        for (row in quickTiles.chunked(4)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                for (tile in row) {
                                                    VisualLayerTileCard(tile, Modifier.weight(1f))
                                                }
                                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                        }
                                    }
                                    AnimatedVisibility(
                                        visible = s.rainRadar,
                                        enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
                                        exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(130)),
                                    ) { RadarControls(showToggle = false) }
                                }
                            }
                            item("lighting") {
                                LayerSection(kt("Map lighting", "Režim mapy")) {
                                    AppearanceOptions(s.mapStyleMode, MapStyleMode.entries, kt("App", "Aplikace")) { s.mapStyleMode = it }
                                }
                            }
                            item("places") {
                                val placeModes = if (s.noGoogle) listOf(MapPlacesSource.OPENSTREETMAP, MapPlacesSource.OFF) else MapPlacesSource.entries
                                LayerSection(kt("Places on the map", "Místa na mapě")) {
                                    PlacesSourceOptions(s.mapPlacesSource, placeModes) { mode ->
                                        val showGoogle = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.GOOGLE
                                        val showOsm = mode == MapPlacesSource.BOTH || mode == MapPlacesSource.OPENSTREETMAP
                                        LayerPreset.set(MapLayer.GOOGLE_PLACES, showGoogle, null)
                                        LayerPreset.set(MapLayer.OSM_PLACES, showOsm, null)
                                    }
                                }
                            }
                            item("more-layers") {
                                FilledTonalButton(
                                    onClick = { s.advancedLayersSheet = true },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.Filled.Tune, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(kt("More layers & 3D details", "Podrobné vrstvy a 3D detaily"), fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else {
                        item("lighting") {
                            LayerSection(kt("Map lighting", "Režim mapy")) {
                                AppearanceOptions(s.mapStyleMode, MapStyleMode.entries, kt("App", "Aplikace")) { s.mapStyleMode = it }
                            }
                        }
                        item("traffic") {
                            LayerGrid(kt("Traffic and cameras", "Doprava a kamery"), traffic, editing) {
                                if (liveCount != null && s.wazeOn && (s.wazeOnMap || s.wazeHeatmap)) {
                                    Text(kt("Waze reports · $liveCount", "Hlášení Waze · $liveCount"),
                                        color = secondaryText, fontSize = KType.caption)
                                }
                            }
                        }
                        item("paths") { LayerGrid(kt("Routes and paths", "Trasy a cesty"), paths, editing) }
                        item("weather") {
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
                        item("3d") { LayerGrid(kt("3D and map detail", "3D a detaily mapy"), details, editing) }
                        item("places") {
                            val placeModes = if (s.noGoogle) listOf(MapPlacesSource.OPENSTREETMAP, MapPlacesSource.OFF) else MapPlacesSource.entries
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
                        item("interface") {
                            val arrowRotation by animateFloatAsState(if (s.layersAppearanceExpanded) 180f else 0f,
                                tween(200, easing = FastOutSlowInEasing), label = "appearanceChevron")
                            Surface(shape = RoundedCornerShape(18.dp), color = interfaceSurface) {
                                Column {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                                        .tap { s.layersAppearanceExpanded = !s.layersAppearanceExpanded }.padding(horizontal = 12.dp),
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
                })
        }
    }
}

private enum class QuickPreviewKind {
    STREET_VIEW, TRAFFIC, TRANSIT, HIKING, CYCLING, BUILDINGS_3D, RADAR, ALERTS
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
                .height(62.dp)
                .clip(RoundedCornerShape(15.dp))
                .border(if (active) 2.5.dp else 1.dp, border, RoundedCornerShape(15.dp)),
        ) {
            VisualLayerPreviewCanvas(tile.kind, dark, Modifier.fillMaxSize())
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
private fun VisualLayerPreviewCanvas(kind: QuickPreviewKind, dark: Boolean, modifier: Modifier) {
    val (layer, icon) = when (kind) {
        QuickPreviewKind.STREET_VIEW -> MapLayer.STREET_VIEW to Icons.Filled.Streetview
        QuickPreviewKind.TRAFFIC -> MapLayer.TRAFFIC to Icons.Filled.Traffic
        QuickPreviewKind.TRANSIT -> MapLayer.TRANSIT to Icons.Filled.DirectionsTransit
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
    val ink = when (layer) {
        MapLayer.TRAFFIC -> Color(0xFF2E9B6F)
        MapLayer.REPORTS, MapLayer.POLICE_HEAT -> Color(0xFFD97706)
        MapLayer.TRANSIT -> Color(0xFF6855AE)
        MapLayer.HIKING -> Color(0xFFD14343)
        MapLayer.TREES, MapLayer.OSM_PLACES -> Color(0xFF277157)
        MapLayer.CYCLING, MapLayer.CYCLEWAYS -> Color(0xFF15803D)
        MapLayer.STREET_VIEW -> Color(0xFF0284C7)
        MapLayer.RADAR, null -> Color(0xFF365B96)
        MapLayer.HILLSHADE, MapLayer.TERRAIN_3D, MapLayer.HORIZON_PEAKS -> Color(0xFF52715B)
        MapLayer.LAMPS -> Color(0xFF866525)
        else -> Color(0xFF485D81)
    }
    val landscape = layer in setOf(MapLayer.HIKING, MapLayer.HORIZON_PEAKS, MapLayer.TERRAIN_3D, MapLayer.HILLSHADE, MapLayer.TREES)
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        fun p(x: Float, y: Float) = Offset(w * x, h * y)
        fun path(points: List<Offset>, closed: Boolean = false) = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (point in points.drop(1)) lineTo(point.x, point.y)
            if (closed) close()
        }
        fun stroke(width: Float, dash: Boolean = false) = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (width.dp).toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
            pathEffect = if (dash) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
        )
        val land = if (satellite) Color(0xFF24342D) else if (dark) Color(0xFF242D38) else Color(0xFFEDEAE2)
        val water = if (satellite) Color(0xFF1B3A4B) else if (dark) Color(0xFF2B4B5E) else Color(0xFF99CDD8)
        val park = if (satellite) Color(0xFF1F4232) else if (dark) Color(0xFF2E4B3E) else Color(0xFFAFCCB2)
        val street = if (satellite) Color(0xFF7D857B) else if (dark) Color(0xFF7D8996) else Color(0xFFFFFCF6)
        val casing = if (satellite) Color(0xFF1A2520) else if (dark) Color(0xFF3A4656) else Color(0xFFC7CBCB)
        val river = Path().apply {
            moveTo(w * .25f, -.06f * h)
            cubicTo(w * .67f, h * .30f, w * .05f, h * .58f, w * .34f, h * 1.10f)
        }
        val arterial = Path().apply {
            moveTo(-.08f * w, h * .78f)
            cubicTo(w * .37f, h * .58f, w * .51f, h * .51f, w * 1.05f, h * .27f)
        }
        val cross = path(listOf(p(.63f, -.07f), p(.57f, .43f), p(.82f, .98f)))
        val blocks = listOf(
            path(listOf(p(.44f, 0f), p(.82f, 0f), p(.49f, .34f), p(.51f, .18f)), closed = true),
            path(listOf(p(0f, .66f), p(.23f, .61f), p(.18f, .92f), p(0f, 1f)), closed = true),
            path(listOf(p(.7f, .51f), p(1f, .43f), p(1f, .85f), p(.85f, .82f)), closed = true),
        )
        val ridges = (0..5).map { i ->
            Path().apply {
                val y = i * h * .16f
                moveTo(-.04f * w, y + h * .47f)
                cubicTo(w * .12f, y - h * .15f, w * .43f, y - h * .40f, w * .61f, y + h * .05f)
                quadraticTo(w * .81f, y + h * .35f, w * 1.05f, y + h * .19f)
            }
        }
        val footpath = path(listOf(p(.20f, .92f), p(.46f, .70f), p(.44f, .38f), p(.78f, .10f)))
        val radarBrush = androidx.compose.ui.graphics.Brush.radialGradient(
            .15f to Color(0xEAD2638B), .36f to Color(0xDCECB755), .59f to Color(0xBE53B99B),
            .77f to Color(0x8B509BD3), 1f to Color.Transparent, center = p(.61f, .41f), radius = w * .57f,
        )
        val roof = path(listOf(p(.42f, .36f), p(.65f, .24f), p(.87f, .34f), p(.63f, .47f)), closed = true)
        val leftWall = path(listOf(p(.42f, .36f), p(.63f, .47f), p(.63f, .78f), p(.42f, .67f)), closed = true)
        val rightWall = path(listOf(p(.63f, .47f), p(.87f, .34f), p(.87f, .65f), p(.63f, .78f)), closed = true)
        val cubeShadow = path(listOf(p(.63f, .78f), p(.87f, .65f), p(.98f, .72f), p(.74f, .85f)), closed = true)
        onDrawBehind {
            drawRect(if (landscape) park else land)
            if (landscape) {
                for ((i, line) in ridges.withIndex()) {
                    if (layer == MapLayer.TERRAIN_3D || layer == MapLayer.HILLSHADE) {
                        drawPath(line, if (dark) Color(0xFF263F3C) else Color(0xFF86AA91), style = stroke(6f))
                    }
                    drawPath(line, if (dark) Color(0xFF597264) else Color(0xFFD8E6CB), style = stroke(if (i % 3 == 0) 1.5f else .8f))
                }
            } else {
                for (block in blocks) drawPath(block, park)
                for (i in 0..3) drawLine(casing, p(.38f + i * .12f, .01f), p(.53f + i * .14f, .98f), strokeWidth = 1.dp.toPx())
                drawPath(river, water, style = stroke(if (basemap && !satellite) 10f else 8f))
                drawPath(cross, casing, style = stroke(if (basemap) 6.5f else 6f))
                drawPath(cross, street, style = stroke(if (basemap) 4.2f else 4f))
                if (layer != MapLayer.BUILDINGS) {
                    drawPath(arterial, casing, style = stroke(if (basemap) 8.5f else 7.5f))
                    drawPath(arterial, street, style = stroke(if (basemap) 5.8f else 5f))
                }
                if (satellite) {
                    drawPath(arterial, Color(0xFFA8B09E), style = stroke(0.9f, dash = true))
                    drawPath(cross, Color(0xFF9AA391), style = stroke(0.9f, dash = true))
                }
            }
            when (layer) {
                MapLayer.TRAFFIC -> {
                    drawPath(arterial, Color(0xFF38A780), style = stroke(3.8f))
                    drawLine(Color(0xFFF0B24A), p(.29f, .61f), p(.56f, .50f), 3.8.dp.toPx(), StrokeCap.Round)
                    drawLine(Color(0xFFCF5148), p(.56f, .50f), p(.89f, .35f), 3.8.dp.toPx(), StrokeCap.Round)
                }
                MapLayer.TRANSIT -> {
                    drawPath(cross, ink, style = stroke(3.6f))
                    drawPath(arterial, Color(0xFF2688A7), style = stroke(3f))
                    for (at in listOf(p(.21f, .65f), p(.61f, .47f), p(.81f, .94f))) {
                        drawCircle(ink, 3.6.dp.toPx(), at)
                        drawCircle(Color.White, 2.0.dp.toPx(), at)
                    }
                }
                MapLayer.HIKING -> {
                    drawPath(footpath, Color.White.copy(alpha = 0.7f), style = stroke(4.6f, true))
                    drawPath(footpath, Color(0xFFD14343), style = stroke(2.8f, true))
                }
                MapLayer.FOOTPATHS -> drawPath(footpath, Color(0xFF277157), style = stroke(2.8f, true))
                MapLayer.CYCLING, MapLayer.CYCLEWAYS -> {
                    drawPath(arterial, Color(0xFF15803D), style = stroke(3.2f, true))
                    drawPath(cross, Color(0xFF22C55E), style = stroke(2.6f, true))
                }
                MapLayer.STREET_VIEW -> {
                    drawPath(cross, Color(0xFF0EA5E9), style = stroke(3.2f))
                    drawPath(arterial, Color(0xFF0284C7), style = stroke(3.4f))
                    drawCircle(Color(0xFF38BDF8).copy(alpha = 0.35f), 6.dp.toPx(), p(.60f, .47f))
                    drawCircle(Color.White, 2.4.dp.toPx(), p(.60f, .47f))
                }
                MapLayer.BUILDINGS -> {
                    drawPath(cubeShadow, Color.Black.copy(alpha = if (dark) 0.38f else 0.16f))
                    drawPath(leftWall, if (dark) Color(0xFF475569) else Color(0xFF8A96AA))
                    drawPath(rightWall, if (dark) Color(0xFF334155) else Color(0xFF627189))
                    drawPath(roof, if (dark) Color(0xFF94A3B8) else Color(0xFFCEDEE9))
                }
                MapLayer.REPORTS -> {
                    for ((at, dotCol) in listOf(p(.35f, .54f) to Color(0xFFF59E0B), p(.66f, .40f) to Color(0xFFEF4444), p(.78f, .72f) to Color(0xFF3B82F6))) {
                        drawCircle(Color.White, 5.2.dp.toPx(), at)
                        drawCircle(dotCol, 3.8.dp.toPx(), at)
                    }
                }
                MapLayer.RADAR, MapLayer.POLICE_HEAT -> drawRect(radarBrush)
                MapLayer.TREES -> for (at in listOf(p(.5f, .28f), p(.68f, .20f), p(.77f, .34f), p(.32f, .40f))) {
                    drawCircle(Color(0xFF4F8D67), 6.dp.toPx(), at)
                    drawCircle(Color(0xFF92BD8A), 4.dp.toPx(), at - p(.02f, .03f))
                }
                else -> Unit
            }
        }
    }) {
        // Place clean circular micro-badge at BottomStart so it NEVER collides with the active checkmark at TopEnd!
        if (glyph != null) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(ink)
                    .border(1.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(glyph, null, Modifier.size(13.dp), tint = Color.White)
            }
        }
    }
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
            FilterChip(selected == preset, {
                stopEditing()
                LayerPreset.choose(preset)
            }, { Text(title) },
                leadingIcon = { Icon(icon, null, Modifier.size(17.dp)) })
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
        for (group in layers.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (entry in group) {
                    LayerToggle(if (entry.wide || group.size == 1) Modifier.fillMaxWidth() else Modifier.weight(1f),
                        entry.icon, entry.title, entry.active, entry.available) { entry.change(it, editing) }
                }
            }
        }
        extra()
    }
}

@Composable
private fun LayerSection(title: String, active: Int? = null, count: Int? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = primaryText)
            if (active != null && count != null) Text("$active/$count", color = secondaryText, fontSize = KType.caption)
        }
        content()
    }
}

@Composable
private fun BasemapCard(title: String, satellite: Boolean, selected: Boolean, modifier: Modifier,
                        simple: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    val color = if (selected) interfaceAccent else secondaryText.copy(alpha = 0.18f)
    Column(modifier.clip(shape).background(interfaceGround).border(if (selected) 1.5.dp else 1.dp, color, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        SimpleBasemapPreview(satellite, Modifier.fillMaxWidth().height(if (simple) 76.dp else 65.dp))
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
                MapPlacesSource.BOTH -> ChoiceOption(mode, kt("Both", "Obě"), Icons.Filled.Layers)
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
            val (icon, label) = when (index) {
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
