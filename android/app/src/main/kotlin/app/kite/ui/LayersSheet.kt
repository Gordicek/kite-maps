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
import androidx.compose.ui.graphics.lerp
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
        LayerCard(MapLayer.HORIZON_PEAKS, Icons.Filled.Landscape, kt("Horizon Peaks", "Vrcholy na obzoru"),
            available = s.horizonPeaksEnabled),
        LayerCard(MapLayer.CYCLING, Icons.Filled.PedalBike, kt("Cycling routes", "Cyklistické trasy")),
        LayerCard(MapLayer.TRANSIT, Icons.Filled.Tram, kt("Public transport", "Veřejná doprava")),
        LayerCard(MapLayer.FOOTPATHS, Icons.Filled.DirectionsWalk, kt("Footpaths", "Chodníky")),
        LayerCard(MapLayer.CYCLEWAYS, Icons.Filled.PedalBike, kt("Cycleways", "Cyklostezky")),
        LayerCard(MapLayer.STREET_VIEW, Icons.Filled.Streetview, kt("Street View lines", "Street View pokrytí"), available = !s.noGoogle),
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
    val badgeIcon = when (kind) {
        QuickPreviewKind.STREET_VIEW -> Icons.Filled.Streetview
        QuickPreviewKind.TRAFFIC -> Icons.Filled.Traffic
        QuickPreviewKind.TRANSIT -> Icons.Filled.DirectionsTransit
        QuickPreviewKind.HIKING -> Icons.Filled.Hiking
        QuickPreviewKind.CYCLING -> Icons.Filled.PedalBike
        QuickPreviewKind.BUILDINGS_3D -> Icons.Filled.ViewInAr
        QuickPreviewKind.RADAR -> Icons.Filled.WaterDrop
        QuickPreviewKind.ALERTS -> Icons.Filled.Speed
    }
    val badgeTint = when (kind) {
        QuickPreviewKind.STREET_VIEW -> Color(0xFF0284C7)
        QuickPreviewKind.TRAFFIC -> Color(0xFFDC2626)
        QuickPreviewKind.TRANSIT -> Color(0xFF2563EB)
        QuickPreviewKind.HIKING -> Color(0xFF15803D)
        QuickPreviewKind.CYCLING -> Color(0xFF0D9488)
        QuickPreviewKind.BUILDINGS_3D -> Color(0xFF475569)
        QuickPreviewKind.RADAR -> Color(0xFF0EA5E9)
        QuickPreviewKind.ALERTS -> Color(0xFFD97706)
    }
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val ground = if (dark) Color(0xFF1C2431) else Color(0xFFF3F6FA)
        val block = if (dark) Color(0xFF232E3E) else Color(0xFFE7EDF4)
        val park = if (dark) Color(0xFF1E362C) else Color(0xFFD2EED9)
        val water = if (dark) Color(0xFF1A344D) else Color(0xFFC5E3FA)
        val roadCasing = if (dark) Color(0xFF2B3749) else Color(0xFFD9E1EB)
        val roadCore = if (dark) Color(0xFF566478) else Color(0xFFFFFBF2)
        val green = Path().apply {
            moveTo(0f, 0f)
            lineTo(w * .52f, 0f)
            lineTo(w * .48f, h * .19f)
            lineTo(w * .27f, h * .45f)
            lineTo(0f, h * .6f)
            close()
        }
        val river = Path().apply {
                moveTo(w * 0.72f, -h * 0.05f)
                quadraticTo(w * 0.88f, h * 0.40f, w * 0.64f, h * 1.08f)
            }
            val mainRoad = Path().apply {
                moveTo(-w * 0.05f, h * 0.74f)
                quadraticTo(w * 0.45f, h * 0.58f, w * 1.05f, h * 0.24f)
            }
            val crossRoad = Path().apply {
                moveTo(w * 0.26f, -h * 0.05f)
                quadraticTo(w * 0.42f, h * 0.50f, w * 0.64f, h * 1.05f)
            }
        onDrawBehind {
            drawRect(ground)
            drawPath(green, park)
            drawRoundRect(block, Offset(w * 0.42f, h * 0.40f),
                androidx.compose.ui.geometry.Size(w * 0.58f, h * 0.62f), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
            drawPath(river, water, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round))
            drawLine(roadCasing, Offset(w * .04f, h * .44f), Offset(w * .94f, h * .91f), 1.4.dp.toPx())
            drawPath(mainRoad, roadCasing, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5.6.dp.toPx(), cap = StrokeCap.Round))
            drawPath(mainRoad, roadCore, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round))
            drawPath(crossRoad, roadCasing, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round))
            drawPath(crossRoad, roadCore, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))

            when (kind) {
                QuickPreviewKind.STREET_VIEW -> {
                    drawPath(mainRoad, Color(0xFF38BDF8).copy(alpha = 0.28f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(mainRoad, Color(0xFF0EA5E9), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(crossRoad, Color(0xFF0EA5E9), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round))
                }
                QuickPreviewKind.TRAFFIC -> {
                    drawLine(Color(0xFF22C55E), Offset(w * 0.02f, h * 0.71f), Offset(w * 0.36f, h * 0.59f), strokeWidth = 3.8.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color(0xFFF59E0B), Offset(w * 0.36f, h * 0.59f), Offset(w * 0.68f, h * 0.44f), strokeWidth = 3.8.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(Color(0xFFEF4444), Offset(w * 0.68f, h * 0.44f), Offset(w * 0.98f, h * 0.28f), strokeWidth = 3.8.dp.toPx(), cap = StrokeCap.Round)
                }
                QuickPreviewKind.TRANSIT -> {
                    drawPath(mainRoad, Color(0xFF2563EB), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(crossRoad, Color(0xFF16A34A), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round))
                    for (pt in listOf(Offset(w * 0.22f, h * 0.64f), Offset(w * 0.46f, h * 0.54f), Offset(w * 0.78f, h * 0.38f))) {
                        drawCircle(Color(0xFF2563EB), 3.6.dp.toPx(), pt)
                        drawCircle(Color.White, 2.0.dp.toPx(), pt)
                    }
                }
                QuickPreviewKind.HIKING -> {
                    drawRect(if (dark) Color(0xFF1A3126) else Color(0xFFD5EEDB))
                    val c1 = Path().apply { moveTo(0f, h * 0.34f); quadraticTo(w * 0.45f, h * 0.16f, w, h * 0.40f) }
                    val c2 = Path().apply { moveTo(0f, h * 0.64f); quadraticTo(w * 0.52f, h * 0.44f, w, h * 0.68f) }
                    val contour = if (dark) Color(0xFF2C5440) else Color(0xFFA7D9B4)
                    drawPath(c1, contour, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()))
                    drawPath(c2, contour, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx()))
                    val trail = Path().apply { moveTo(w * 0.08f, h * 0.84f); quadraticTo(w * 0.48f, h * 0.26f, w * 0.92f, h * 0.22f) }
                    drawPath(trail, Color(0xFFDC2626), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round))
                }
                QuickPreviewKind.CYCLING -> {
                    drawPath(mainRoad, Color(0xFF059669), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                    drawPath(crossRoad, Color(0xFF0EA5E9), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
                }
                QuickPreviewKind.BUILDINGS_3D -> {
                    val shadow = if (dark) Color(0x55000000) else Color(0x280F172A)
                    val wallL = if (dark) Color(0xFF3A4960) else Color(0xFFB5C4D6)
                    val wallR = if (dark) Color(0xFF2B374A) else Color(0xFF9FB2C7)
                    val roof = if (dark) Color(0xFF5A6E8A) else Color(0xFFE2EBF4)
                    // Isometric extruded building
                    val baseShadow = Path().apply {
                        moveTo(w * 0.30f, h * 0.72f); lineTo(w * 0.64f, h * 0.86f); lineTo(w * 0.84f, h * 0.70f); lineTo(w * 0.50f, h * 0.56f); close()
                    }
                    drawPath(baseShadow, shadow)
                    val leftFace = Path().apply {
                        moveTo(w * 0.26f, h * 0.66f); lineTo(w * 0.26f, h * 0.32f); lineTo(w * 0.52f, h * 0.42f); lineTo(w * 0.52f, h * 0.76f); close()
                    }
                    val rightFace = Path().apply {
                        moveTo(w * 0.52f, h * 0.76f); lineTo(w * 0.52f, h * 0.42f); lineTo(w * 0.76f, h * 0.28f); lineTo(w * 0.76f, h * 0.62f); close()
                    }
                    val topFace = Path().apply {
                        moveTo(w * 0.26f, h * 0.32f); lineTo(w * 0.50f, h * 0.18f); lineTo(w * 0.76f, h * 0.28f); lineTo(w * 0.52f, h * 0.42f); close()
                    }
                    drawPath(leftFace, wallL)
                    drawPath(rightFace, wallR)
                    drawPath(topFace, roof)
                }
                QuickPreviewKind.RADAR -> {
                    val brush = androidx.compose.ui.graphics.Brush.radialGradient(
                        0.0f to Color(0xCCEC4899),
                        0.28f to Color(0xCCF59E0B),
                        0.58f to Color(0xB822C55E),
                        0.85f to Color(0x8838BDF8),
                        1.0f to Color.Transparent,
                        center = Offset(w * 0.48f, h * 0.48f),
                        radius = w * 0.46f,
                    )
                    drawCircle(brush, radius = w * 0.46f, center = Offset(w * 0.48f, h * 0.48f))
                }
                QuickPreviewKind.ALERTS -> {
                    drawPath(mainRoad, Color(0xFF3B82F6).copy(alpha = 0.25f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }) {
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(5.dp)
                .size(24.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(badgeTint)
                .border(1.dp, Color.White.copy(alpha = .73f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(badgeIcon, null, tint = Color.White, modifier = Modifier.size(15.dp))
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
        if (simple) SimpleBasemapPreview(satellite, Modifier.fillMaxWidth().height(76.dp))
        else BasemapPreview(satellite, Modifier.fillMaxWidth().height(65.dp))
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
    val dark = LocalDark.current
    val land = if (satellite) Color(0xFF606345) else if (dark) Color(0xFF2C3947) else Color(0xFFF0E8DC)
    val town = if (satellite) Color(0xFF817666) else if (dark) Color(0xFF374453) else Color(0xFFE0D4C1)
    val woodland = if (satellite) Color(0xFF314838) else if (dark) Color(0xFF254842) else Color(0xFFB4CFAB)
    val sea = if (satellite) Color(0xFF244556) else if (dark) Color(0xFF27536E) else Color(0xFF9DCDD9)
    val street = if (satellite) Color(0xFFBBAB88) else if (dark) Color(0xFF87959D) else Color(0xFFFBF9F3)
    val highway = if (satellite) Color(0xFFE0CDA1) else if (dark) Color(0xFFDAB982) else Color(0xFFE6AD71)
    Box(modifier.drawWithCache {
        val w = size.width
        val h = size.height
        val bay = Path().apply {
            moveTo(0f, 0f)
            lineTo(.57f * w, 0f)
            cubicTo(.46f * w, .29f * h, .24f * w, .25f * h, .28f * w, .55f * h)
            cubicTo(.32f * w, .84f * h, .18f * w, .83f * h, .13f * w, h)
            lineTo(0f, h)
            close()
        }
        val forest = Path().apply {
            moveTo(.75f * w, 0f)
            lineTo(w, 0f)
            lineTo(w, .74f * h)
            cubicTo(.92f * w, .62f * h, .92f * w, .38f * h, .75f * w, .31f * h)
            close()
        }
        val arterial = Path().apply {
            moveTo(.26f * w, h)
            cubicTo(.56f * w, .82f * h, .57f * w, .58f * h, .69f * w, .36f * h)
            quadraticTo(.78f * w, .14f * h, w, .11f * h)
        }
        val streets = Path().apply {
            moveTo(.36f * w, .86f * h)
            lineTo(.36f * w, .57f * h)
            lineTo(.49f * w, .36f * h)
            lineTo(.72f * w, .5f * h)
            lineTo(w, .92f * h)
            moveTo(.47f * w, h)
            lineTo(.56f * w, .34f * h)
            lineTo(.72f * w, .12f * h)
            moveTo(.36f * w, .57f * h)
            lineTo(.58f * w, .73f * h)
            lineTo(.84f * w, .73f * h)
        }
        val major = androidx.compose.ui.graphics.drawscope.Stroke(5.dp.toPx(), cap = StrokeCap.Round)
        val minor = androidx.compose.ui.graphics.drawscope.Stroke(1.7.dp.toPx(), cap = StrokeCap.Round)
        onDrawBehind {
            drawRect(land)
            drawOval(town, Offset(w * .3f, h * .26f), androidx.compose.ui.geometry.Size(w * .51f, h * .85f))
            drawPath(forest, woodland)
            drawPath(bay, sea)
            drawPath(streets, street, style = minor)
            drawPath(arterial, highway, style = major)
        }
    })
}

@Composable
private fun BasemapPreview(satellite: Boolean, modifier: Modifier) {
    val dark = LocalDark.current
    val ground = when {
        satellite -> Color(0xFF2D4237)
        dark -> Color(0xFF202C3A)
        else -> Color(0xFFE6EBE5)
    }
    val field = when {
        satellite -> Color(0xFF667653)
        dark -> Color(0xFF2A443B)
        else -> Color(0xFFBFD8B7)
    }
    val water = if (satellite || dark) Color(0xFF2D5A69) else Color(0xFF9CCBDE)
    val road = when {
        satellite -> Color(0xFFADA590)
        dark -> Color(0xFF718093)
        else -> Color.White
    }
    Box(modifier.drawWithCache {
        fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
        fun area(vararg vertices: Pair<Float, Float>): Path = Path().apply {
            val (firstX, firstY) = vertices.first()
            moveTo(size.width * firstX, size.height * firstY)
            for (index in 1 until vertices.size) {
                val (x, y) = vertices[index]
                lineTo(size.width * x, size.height * y)
            }
            close()
        }
        val fieldPath = area(0f to 0f, .43f to 0f, .34f to .41f, .14f to .62f, 0f to .46f)
        val townPath = area(.69f to .48f, 1f to .36f, 1f to 1f, .52f to 1f)
        val river = area(.58f to 0f, .68f to 0f, .72f to .28f, .57f to .64f, .52f to 1f,
            .40f to 1f, .49f to .59f, .63f to .24f)
        onDrawBehind {
            drawRect(ground)
            drawPath(fieldPath, field)
            drawPath(townPath, lerp(field, ground, .26f))
            drawPath(river, water)
            drawLine(road.copy(alpha = .8f), point(0f, .78f), point(1f, .18f), 3.dp.toPx(), StrokeCap.Round)
            drawLine(road.copy(alpha = .65f), point(.23f, 0f), point(.51f, 1f), 1.5.dp.toPx())
            drawLine(road.copy(alpha = .65f), point(.86f, 0f), point(.72f, 1f), 1.5.dp.toPx())
            drawLine(road.copy(alpha = .55f), point(0f, .49f), point(.90f, .84f), 1.dp.toPx())
        }
    })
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
