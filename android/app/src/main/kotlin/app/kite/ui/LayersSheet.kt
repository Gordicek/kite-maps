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
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(kt("Map & layers", "Mapa a vrstvy"), Modifier.weight(1f),
                            fontSize = KType.title3, fontWeight = FontWeight.ExtraBold, color = primaryText)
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
                                    BasemapCard("Default", false, !s.satellite, Modifier.weight(1f)) { s.satellite = false }
                                    BasemapCard("Satellite", true, s.satellite, Modifier.weight(1f)) { s.satellite = true }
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
                                        Segmented(MapPoiDensity.entries, s.mapPoiDensity, { it.displayName }) { s.mapPoiDensity = it }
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
                })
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
private fun BasemapCard(title: String, satellite: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(17.dp)
    val color = if (selected) interfaceAccent else secondaryText.copy(alpha = 0.18f)
    Column(modifier.clip(shape).background(interfaceGround).border(if (selected) 1.5.dp else 1.dp, color, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick)) {
        BasemapPreview(satellite, Modifier.fillMaxWidth().height(65.dp))
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(localizeLabel(title), color = primaryText, fontSize = KType.subheadline,
                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            LayerCheck(selected)
        }
    }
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
private fun PlacesSourceOptions(selected: MapPlacesSource, modes: List<MapPlacesSource>, choose: (MapPlacesSource) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(interfaceGround).selectableGroup().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        modes.forEach { mode ->
            val (icon, label) = when (mode) {
                MapPlacesSource.BOTH -> Icons.Filled.Layers to kt("Both", "Obě")
                MapPlacesSource.GOOGLE -> Icons.Filled.Place to "Google"
                MapPlacesSource.OPENSTREETMAP -> Icons.Filled.Map to "OSM"
                MapPlacesSource.OFF -> Icons.Filled.VisibilityOff to kt("Off", "Vypnuto")
            }
            val on = mode == selected
            val tint = if (on) interfaceAccentText else secondaryText
            Column(Modifier.weight(1f).heightIn(min = 54.dp).clip(RoundedCornerShape(12.dp))
                .background(if (on) interfaceSurface else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { choose(mode) }.padding(vertical = 7.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
                Text(label, fontSize = KType.caption, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) primaryText else secondaryText, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

@Composable
private fun <T> AppearanceOptions(selected: T, modes: List<T>, automaticLabel: String, choose: (T) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(interfaceGround).selectableGroup().padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        modes.forEachIndexed { index, mode ->
            val (icon, label) = when (index) {
                1 -> Icons.Filled.LightMode to kt("Light", "Světlý")
                2 -> Icons.Filled.DarkMode to kt("Dark", "Tmavý")
                3 -> Icons.Filled.WbTwilight to kt("Sunrise", "Slunce")
                else -> Icons.Filled.SettingsBrightness to automaticLabel
            }
            val on = mode == selected
            val tint = if (on) interfaceAccentText else secondaryText
            Column(Modifier.weight(1f).heightIn(min = 54.dp).clip(RoundedCornerShape(12.dp))
                .background(if (on) interfaceSurface else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { choose(mode) }.padding(vertical = 7.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(icon, if (index == 3) kt("Sunrise and sunset", "Podle východu a západu slunce") else null, tint = tint, modifier = Modifier.size(19.dp))
                Text(label, fontSize = KType.caption, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) primaryText else secondaryText, textAlign = TextAlign.Center)
            }
        }
    }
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
