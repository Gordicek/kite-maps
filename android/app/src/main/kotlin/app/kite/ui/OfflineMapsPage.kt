package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.Box as GeoBox
import app.kite.core.LatLng
import kotlinx.coroutines.flow.collectLatest

private data class CatalogueRow(val region: OfflineRegions.Region, val depth: Int, val branch: Boolean)

@Composable
internal fun OfflineMapsPage(model: AppModel) {
    LaunchedEffect(Unit) { OfflineMaps.load() }
    var removing by remember { mutableStateOf<OfflineMaps.Area?>(null) }
    var selected by remember { mutableStateOf<OfflineRegions.Region?>(null) }
    var opened by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    val areas = OfflineMaps.areas.values.sortedWith(compareByDescending<OfflineMaps.Area> { it.active }.thenByDescending { it.id })
    val catalogue = OfflineRegions.catalogue
    val grouped = remember(catalogue) { catalogue.groupBy { it.parent } }
    val parts = remember(opened, query, catalogue) {
        if (query.isNotBlank()) catalogue.filter { it.parent != null && it.displayName.contains(query.trim(), true) }
            .map { CatalogueRow(it, 0, grouped[it.id].orEmpty().isNotEmpty()) }
        else buildList {
            fun addChildren(parent: String?, depth: Int) {
                for (region in grouped[parent].orEmpty()) {
                    add(CatalogueRow(region, depth, grouped[region.id].orEmpty().isNotEmpty()))
                    if (region.id in opened) addChildren(region.id, depth + 1)
                }
            }
            addChildren(null, 0)
        }
    }
    val busy = OfflineMaps.creating || areas.any { it.active }
    val total = areas.sumOf { it.bytes }
    val context = LocalContext.current
    fun size(bytes: Long) = android.text.format.Formatter.formatShortFileSize(context, bytes)

    val dark = LocalDark.current
    val expressive = isM3Expressive()
    var offlineTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Downloaded, 1 = Regions (M3 Expressive)
    val cardShape = RoundedCornerShape(if (expressive) 24.dp else 22.dp)
    val cardBorder = BorderStroke(
        1.dp,
        if (dark && AppSettings.amoledDark) MaterialTheme.colorScheme.outlineVariant
        else if (expressive) MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.55f)
        else if (dark) Color.White.copy(alpha = 0.10f)
        else secondaryText.copy(alpha = 0.14f),
    )
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 128.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (expressive) {
            item("m3-offline-tabs") {
                M3SegmentedPill(
                    options = listOf(0, 1),
                    selected = offlineTab,
                    label = { idx ->
                        if (idx == 0) kt("Downloaded (${areas.size})", "Stažené (${areas.size})")
                        else kt("Download regions", "Stáhnout regiony")
                    },
                    onSelect = {
                        offlineTab = it
                        KiteDebugRecorder.record("M3", "offline_tab_switch", if (it == 0) "downloaded" else "catalogue")
                    },
                )
            }
        }
        if (!expressive || offlineTab == 0) item("viewport") {
            Surface(color = interfaceSurface, shape = cardShape, border = cardBorder) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.OfflinePin, null, tint = interfaceAccentText, modifier = Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(kt("Take the map with you", "Mapa na cesty"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(
                                kt("Save streets and map labels to view without a connection.", "Uložte si ulice a popisky mapy pro zobrazení bez připojení."),
                                color = secondaryText,
                                fontSize = KType.footnote,
                            )
                        }
                        Surface(
                            color = interfaceGround,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.12f)),
                        ) {
                            Text(
                                "${areas.size} · ${size(total)}",
                                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                fontSize = KType.caption,
                                fontWeight = FontWeight.SemiBold,
                                color = secondaryText,
                            )
                        }
                    }
                    Button(
                        onClick = model::pickOfflineViewport,
                        enabled = !busy,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Icon(Icons.Filled.CropFree, null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(kt("Choose area on map", "Vybrat oblast na mapě"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if ((!expressive || offlineTab == 0) && (RouteOfflineStore.enabled || RouteOfflineStore.packs.isNotEmpty())) item("route-maps") {
            Surface(color = interfaceSurface, shape = cardShape, border = cardBorder) {
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        kt("Mapbox maps along routes", "Mapbox mapy podél tras"),
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                    )
                    if (RouteOfflineStore.enabled) {
                        ToggleRow(
                            kt("Download when a drive starts", "Stahovat při startu jízdy"),
                            Icons.Filled.Download,
                            0x315E91,
                            AppSettings.downloadMapOnDriveStart,
                            detail = kt("Automatic downloads use an unmetered connection.", "Automatické stahování používá neměřené připojení."),
                        ) { AppSettings.downloadMapOnDriveStart = it }
                    }
                    RouteOfflineStore.progress?.let { active ->
                        Text(active.name, fontWeight = FontWeight.SemiBold, color = primaryText, modifier = Modifier.padding(horizontal = 16.dp))
                        val fraction = active.fraction
                        val barMod = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(6.dp).clip(CircleShape)
                        if (fraction == null) LinearProgressIndicator(barMod)
                        else LinearProgressIndicator(progress = { fraction }, modifier = barMod)
                        TextButton(RouteOfflineStore::cancel, modifier = Modifier.padding(horizontal = 8.dp)) { Text(kt("Cancel download", "Zrušit stahování")) }
                    }
                    for (pack in RouteOfflineStore.packs.values.sortedBy { it.name }) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(pack.name + " · " + size(pack.bytes), Modifier.weight(1f), color = primaryText, fontSize = KType.subheadline)
                            IconButton({ RouteOfflineStore.remove(pack) }) {
                                Icon(Icons.Filled.DeleteOutline, kt("Remove", "Odebrat"), tint = secondaryText)
                            }
                        }
                    }
                    if (RouteOfflineStore.notice != null) {
                        Text(
                            kt("The map download could not be completed.", "Stažení mapy se nepodařilo dokončit."),
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
        if (!expressive || offlineTab == 0) item("storage") {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(kt("Downloaded maps", "Stažené mapy"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                Surface(color = interfaceSurface, shape = CircleShape, border = cardBorder) {
                    Text(
                        size(total),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = KType.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = secondaryText,
                    )
                }
            }
            if (areas.isEmpty() && !busy) {
                Text(
                    kt("No maps downloaded yet", "Zatím žádné stažené mapy"),
                    color = secondaryText,
                    fontSize = KType.footnote,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (!expressive || offlineTab == 0) OfflineMaps.pendingName?.let { name ->
            item("pending") {
                Surface(color = interfaceSurface, shape = cardShape, border = cardBorder) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(name, fontWeight = FontWeight.SemiBold, color = primaryText)
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                    }
                }
            }
        }
        if (!expressive || offlineTab == 0) items(areas, key = { "saved:${it.id}" }) { area ->
            val status = when {
                area.complete -> kt("Ready offline", "Dostupná offline")
                area.active && !Connectivity.online -> kt("Waiting for connection", "Čeká na připojení")
                area.active && area.error != null -> kt("Retrying", "Opakuji pokus")
                area.active -> kt("Downloading", "Stahuje se")
                else -> kt("Paused", "Pozastaveno")
            }
            val statusColor = when {
                area.complete -> if (dark) Vela.openDark else Vela.open
                area.active -> interfaceAccentText
                else -> secondaryText
            }
            Surface(color = interfaceSurface, shape = cardShape, border = cardBorder) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    val name = catalogue.firstOrNull { it.id == area.regionId }?.displayName ?: area.name
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(color = statusColor.copy(alpha = 0.14f), shape = CircleShape) {
                            Text(
                                status,
                                Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                color = statusColor,
                                fontSize = KType.caption2,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    val percent = area.progress?.let { " · ${(it * 100).toInt()} %" }.orEmpty()
                    Text("${size(area.bytes)}$percent", color = secondaryText, fontSize = KType.caption)
                    if (area.active) {
                        val barMod = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
                        if (area.progress != null) LinearProgressIndicator(progress = { area.progress }, modifier = barMod)
                        else LinearProgressIndicator(modifier = barMod)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (area.complete) {
                            FilledTonalButton(
                                onClick = {
                                    val c = area.bounds.center
                                    model.offlineFocus = LatLng(c.latitude, c.longitude) to minOf(13.0, area.maxZoom - 1.0)
                                    model.offlineMapShown = true
                                    model.resetSettingsRoot()
                                    model.tab = AppTab.MAP
                                },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Filled.Map, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Open map", "Otevřít mapu"))
                            }
                        } else if (area.active) {
                            FilledTonalButton(
                                onClick = { OfflineMaps.stop(area.id) },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Filled.Pause, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Pause", "Pozastavit"))
                            }
                        } else {
                            FilledTonalButton(
                                onClick = { OfflineMaps.resume(area.id) },
                                enabled = Connectivity.online && !busy,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Resume", "Pokračovat"))
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton({ removing = area }) {
                            Icon(Icons.Filled.DeleteOutline, kt("Remove", "Odebrat"), tint = secondaryText)
                        }
                    }
                }
            }
        }
        if (model.offlineMapShown) item("online") {
            FilledTonalButton(
                onClick = {
                    model.offlineMapShown = false
                    model.resetSettingsRoot()
                    model.tab = AppTab.MAP
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Public, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(kt("Return to the online map", "Přejít na online mapu"))
            }
        }
        OfflineMaps.message?.let { message -> item("message") { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (!expressive || offlineTab == 1) item("catalogue") {
            Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(kt("Countries and regions", "Státy a kraje"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = secondaryText) },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton({ query = "" }) {
                                Icon(Icons.Filled.Close, kt("Clear", "Vymazat"), tint = secondaryText)
                            }
                        }
                    } else null,
                    placeholder = { Text(kt("Find a country or region", "Najít stát nebo kraj")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
            }
        }
        if (!expressive || offlineTab == 1) items(parts, key = { "catalogue:${it.region.id}" }) { row ->
            val region = row.region
            val saved = areas.firstOrNull { it.regionId == region.id || it.regionId == null && it.name == region.name }
            val expanded = region.id in opened
            val choose = {
                if (row.branch && query.isBlank()) opened = ArrayList(if (expanded) opened - region.id else opened + region.id)
                else if (saved == null && region.parent != null) selected = region
            }
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(16.dp),
                border = cardBorder,
                modifier = Modifier.padding(start = (row.depth * 14).dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).tap { choose() }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(interfaceGround),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (expanded) Icons.Filled.ExpandLess else if (row.branch) Icons.Filled.ExpandMore else Icons.Filled.Map,
                            null,
                            tint = interfaceAccentText,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(region.displayName, color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        if (region.parent != null) {
                            Text(
                                if (saved?.complete == true) kt("Ready offline", "Dostupná offline")
                                else if (saved?.active == true) kt("Downloading", "Stahuje se")
                                else "≈ ${size(region.estimate)}",
                                color = if (saved?.complete == true) (if (dark) Vela.openDark else Vela.open) else secondaryText,
                                fontSize = KType.caption,
                            )
                        }
                    }
                    if (saved?.complete == true) {
                        Box(
                            Modifier.padding(end = 6.dp).size(32.dp).clip(CircleShape)
                                .background((if (dark) Vela.openDark else Vela.open).copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Check, null, tint = if (dark) Vela.openDark else Vela.open, modifier = Modifier.size(18.dp))
                        }
                    } else if (region.parent != null && saved == null) {
                        FilledTonalIconButton({ selected = region }, enabled = !busy) {
                            Icon(Icons.Filled.Download, kt("Download", "Stáhnout"), modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }
        if ((!expressive || offlineTab == 1) && parts.isEmpty()) item("no-match") { Text(kt("No regions found", "Žádné odpovídající oblasti"), color = secondaryText) }
    }
    selected?.let { region ->
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(region.displayName) },
            text = { Text(kt("Estimated download size", "Odhad velikosti stahování") + " · " + size(region.estimate) + "\n" +
                if (region.maxZoom >= 14) kt("Includes street-level map detail.", "Obsahuje podrobnou mapu ulic.")
                else kt("For street detail, choose a smaller region or area on the map.", "Pro podrobnou mapu ulic zvolte menší kraj nebo oblast na mapě.")) },
            confirmButton = {
                Button({ OfflineMaps.download(region); selected = null }, enabled = Connectivity.online && !busy) {
                    Text(kt("Download", "Stáhnout"))
                }
            },
            dismissButton = { TextButton({ selected = null }) { Text(kt("Cancel", "Zrušit")) } })
    }
    removing?.let { area ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text(area.name) },
            text = { Text(kt("Remove this downloaded map?", "Odebrat tuto staženou mapu?")) },
            confirmButton = { TextButton({ OfflineMaps.delete(area.id); removing = null }) { Text(kt("Remove", "Odebrat")) } },
            dismissButton = { TextButton({ removing = null }) { Text(kt("Cancel", "Zrušit")) } })
    }
}

@Composable
internal fun OfflineViewportPicker(model: AppModel, pointAt: (Float, Float) -> LatLng?) {
    fun close() {
        model.offlineSelecting = false
        model.offlineSettingsRequested = true
        model.tab = AppTab.SETTINGS
    }
    BackHandler { close() }
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val h = with(density) { maxHeight.toPx() }
        fun bounds(): GeoBox? {
            val corners = listOfNotNull(pointAt(w * .10f, h * .22f), pointAt(w * .90f, h * .22f),
                pointAt(w * .10f, h * .72f), pointAt(w * .90f, h * .72f))
            if (corners.size != 4) return null
            return GeoBox(corners.minOf { it.lat }, corners.minOf { it.lng }, corners.maxOf { it.lat }, corners.maxOf { it.lng })
        }
        var box by remember { mutableStateOf<GeoBox?>(null) }
        LaunchedEffect(w, h) { snapshotFlow { model.mapTick to model.viewport }.collectLatest { box = bounds() } }
        val accent = interfaceAccent
        Canvas(Modifier.matchParentSize()) {
            drawRect(accent, Offset(size.width * .10f, size.height * .22f), Size(size.width * .80f, size.height * .50f),
                style = Stroke(3.dp.toPx()))
        }
        Surface(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp), color = interfaceSheet) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(kt("Choose area on map", "Vybrat oblast na mapě"), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(::close) { Text(kt("Cancel", "Zrušit")) }
            }
        }
        Surface(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp), color = interfaceSheet) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val count = box?.let { OfflineRegions.tileCount(it, OfflineRegions.VIEWPORT_ZOOM) } ?: 0
                val estimated = if (count in 1..OfflineRegions.MAX_VIEWPORT_TILES) box?.let {
                    android.text.format.Formatter.formatShortFileSize(context, OfflineRegions.viewportEstimate(it))
                } else null
                Text(if (count > OfflineRegions.MAX_VIEWPORT_TILES) kt("Zoom in to download a smaller area.", "Přibližte mapu a vyberte menší oblast.")
                    else if (estimated == null) kt("Pan and zoom to frame the area.", "Posuňte a přibližte mapu do rámečku.")
                    else kt("Estimated size", "Odhad velikosti") + " · " + estimated, color = secondaryText)
                Button({
                    val area = bounds() ?: return@Button
                    if (OfflineRegions.tileCount(area, OfflineRegions.VIEWPORT_ZOOM) !in 1..OfflineRegions.MAX_VIEWPORT_TILES) return@Button
                    OfflineMaps.downloadViewport(kt("Selected area", "Vybraná oblast"), area)
                    close()
                }, enabled = estimated != null && Connectivity.online && !OfflineMaps.creating &&
                    OfflineMaps.areas.values.none { it.active }, modifier = Modifier.fillMaxWidth()) { Text(kt("Download map", "Stáhnout mapu")) }
            }
        }
    }
}
