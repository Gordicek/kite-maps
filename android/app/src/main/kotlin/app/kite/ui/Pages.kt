@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlin.math.roundToInt
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.R
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun hex(v: Long) = Color(0xFF000000 or v)

/** The Saved page of the dock: Home and Work as big tiles, then every saved place with its own Go. */
@Composable
fun SavedPage(model: AppModel) {
    val dark = LocalDark.current
    val s = AppSettings
    val ctx = LocalContext.current
    var folderId by remember { mutableStateOf<String?>(null) }
    val folder = s.placeFolders.firstOrNull { it.id == folderId }
    val places = remember(s.saved, s.placeFolders, folder) {
        val members = folder?.members?.toSet() ?: s.placeFolders.flatMap { it.members }.toSet()
        s.saved.filter { if (folder == null) it.id !in members else it.id in members }
    }
    var renaming by remember { mutableStateOf<Place?>(null) }
    var assigning by remember { mutableStateOf<Place?>(null) }
    var editingFolder by remember { mutableStateOf(false) }
    var removingFolder by remember { mutableStateOf(false) }
    var removePlan by remember { mutableStateOf<SavedPlan?>(null) }
    var pendingReminder by remember { mutableStateOf<SavedPlan?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) pendingReminder?.let { TransitReminders.toggleDeparture(ctx, it) }
        pendingReminder = null
    }
    var pendingExportGpx by remember { mutableStateOf<String?>(null) }
    val exportGpxLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val content = pendingExportGpx
        pendingExportGpx = null
        if (uri != null && content != null) {
            val ok = runCatching {
                ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
            }.isSuccess
            android.widget.Toast.makeText(
                ctx,
                if (ok) kt("GPX exported", "GPX exportováno") else kt("GPX export failed", "Export GPX se nezdařil"),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val importGpxTrackLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val xml = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        val ok = xml != null && model.openGpxTrack(xml)
        android.widget.Toast.makeText(
            ctx,
            if (ok) kt("GPX route loaded — ready to navigate", "GPX trasa načtena — připravena k navigaci")
            else kt("No track or route points found in GPX file", "V GPX souboru nebyla nalezena žádná trasa"),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
    val importGpxKmlLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val xml = runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        val imported = xml?.let(GpxKml::importPlaces).orEmpty()
        if (imported.isEmpty()) {
            android.widget.Toast.makeText(
                ctx,
                kt("No waypoints found in file", "V souboru nebyla nalezena žádná místa"),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            return@rememberLauncherForActivityResult
        }
        val rawTitle = runCatching {
            ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull().orEmpty().substringBeforeLast('.').trim()
        val title = rawTitle.ifBlank { kt("Imported places", "Importovaná místa") }
        val color = PlaceFolder.palette[s.placeFolders.size % PlaceFolder.palette.size]
        val existingIds = s.saved.mapTo(HashSet()) { it.id }
        val fresh = imported.filter { it.id !in existingIds }
        s.saved = fresh + s.saved
        val newFolder = PlaceFolder(name = title, members = imported.map { it.id }.toSet(), colorHex = color, showOnMap = true)
        s.placeFolders = s.placeFolders + newFolder
        folderId = newFolder.id
        android.widget.Toast.makeText(
            ctx,
            kt("Imported ${imported.size} places into $title", "Importováno ${imported.size} míst do složky $title"),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
    var newName by remember { mutableStateOf("") }
    var choosingPlaceIcon by remember { mutableStateOf<Place?>(null) }
    var searchText by rememberSaveable { mutableStateOf("") }
    var savedFilter by rememberSaveable { mutableIntStateOf(0) } // 0=All, 1=Places, 2=Lists, 3=Routes
    var addMenuOpen by remember { mutableStateOf(false) }
    val q = searchText.trim()
    val foldedQ = remember(q) { Place.fold(q) }
    val totalSavedCount = remember(s.saved, s.placeFolders, s.placeShortcuts, s.savedPlans, s.home, s.work) {
        s.saved.size + s.placeFolders.size + s.placeShortcuts.size + s.savedPlans.size +
            (if (s.home != null) 1 else 0) + (if (s.work != null) 1 else 0)
    }
    val showSavedSearchBar = totalSavedCount >= 6 || searchText.isNotEmpty()
    val folderNamesByPlace = remember(s.placeFolders) {
        HashMap<String, MutableList<String>>().apply {
            for (f in s.placeFolders) {
                for (mid in f.members) getOrPut(mid) { ArrayList() }.add(f.name)
            }
        }
    }
    fun matchesFolded(vararg fields: String?): Boolean {
        if (foldedQ.isEmpty()) return true
        val tokens = foldedQ.split(' ').filter { it.isNotEmpty() }
        val foldedFields = fields.mapNotNull { it?.takeIf(String::isNotBlank)?.let(Place::fold) }
        if (foldedFields.isEmpty()) return false
        val joined = foldedFields.joinToString(" ")
        return foldedFields.any { it.contains(foldedQ) } || (tokens.size > 1 && tokens.all(joined::contains))
    }
    val filteredShortcuts = remember(s.home, s.work, s.placeShortcuts, foldedQ) {
        if (foldedQ.isEmpty()) emptyList()
        else buildList<Pair<String, Place>> {
            s.home?.let { h ->
                if (matchesFolded(h.name, h.address, "home", "domu", "doma", "domov")) {
                    add(kt("Home", "Domů") to h)
                }
            }
            s.work?.let { w ->
                if (matchesFolded(w.name, w.address, "work", "prace", "praci", "kancelar", "office")) {
                    add(kt("Work", "Práce") to w)
                }
            }
            for (sc in s.placeShortcuts) {
                if (matchesFolded(sc.name, sc.address, sc.category, "shortcut", "zkratka")) {
                    add(kt("Shortcut", "Zkratka") to sc)
                }
            }
        }
    }
    val filteredFolders = remember(s.placeFolders, foldedQ) {
        if (foldedQ.isEmpty()) s.placeFolders else s.placeFolders.filter { matchesFolded(it.name) }
    }
    val filteredPlans = remember(s.savedPlans, foldedQ) {
        if (foldedQ.isEmpty()) s.savedPlans else s.savedPlans.filter { p ->
            matchesFolded(p.name) || p.points.any { matchesFolded(it.name, it.address) }
        }
    }
    val filteredPlaces = remember(places, s.saved, folder, folderNamesByPlace, foldedQ) {
        if (foldedQ.isEmpty()) {
            places
        } else {
            // When searching at top level, search ALL saved places (including those inside folders!) with diacritic folding.
            val searchPool = if (folder == null) s.saved else places
            searchPool.filter { p ->
                val folders = folderNamesByPlace[p.id].orEmpty()
                matchesFolded(p.name, p.address, p.category, *folders.toTypedArray())
            }
        }
    }
    val parkingMatches = remember(s.parking, foldedQ) {
        val car = s.parking ?: return@remember false
        foldedQ.isEmpty() || matchesFolded(car.name, car.address, "parking", "parkovani", "auto")
    }
    fun go(p: Place) { model.tab = AppTab.MAP; model.openDirections(p) }
    fun show(p: Place) { model.tab = AppTab.MAP; model.openSaved(p) }
    fun distance(p: Place) = model.userLatLng?.let { Fmt.distance(it.distanceTo(p.location)) }
    val expressive = isM3Expressive()
    val amoled = dark && interfaceSurface == Color.Black
    val savedAccordion = model.savedAccordion
    val scrollKey = folderId ?: "__root__"
    val initialScroll = model.savedScrollPositions[scrollKey] ?: (0 to 0)
    val listState = key(scrollKey) {
        rememberLazyListState(
            initialFirstVisibleItemIndex = initialScroll.first,
            initialFirstVisibleItemScrollOffset = initialScroll.second,
        )
    }
    DisposableEffect(scrollKey, listState) {
        onDispose {
            model.savedScrollPositions[scrollKey] =
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
    }

    CompositionLocalProvider(LocalM3AccordionController provides savedAccordion) {
    Box(Modifier.fillMaxSize().background(interfaceGround).m3AmbientGradient()) {
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 140.dp)) {
            item("saved-header") {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (folder != null) {
                        if (expressive) {
                            M3TopCircleButton(Icons.AutoMirrored.Filled.ArrowBack, "Back to Saved") { folderId = null }
                        } else {
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(interfaceSurface).tap { folderId = null },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Saved", tint = primaryText, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    Text(
                        folder?.name ?: stringResource(R.string.saved_title),
                        fontSize = KType.title,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (folder != null) {
                        if (expressive) {
                            if (places.isNotEmpty()) {
                                M3TopCircleButton(Icons.Filled.FileDownload, kt("Export GPX", "Exportovat GPX")) {
                                    pendingExportGpx = GpxKml.exportGpx(folder.name, places)
                                    val safe = folder.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "kite_places" }
                                    exportGpxLauncher.launch("$safe.gpx")
                                }
                            }
                            M3TopCircleButton(Icons.Filled.Edit, kt("Edit list", "Upravit složku")) { editingFolder = true }
                            M3TopCircleButton(Icons.Filled.Delete, localizeLabel("Delete list")) { removingFolder = true }
                        } else {
                            if (places.isNotEmpty()) {
                                IconButton({
                                    pendingExportGpx = GpxKml.exportGpx(folder.name, places)
                                    val safe = folder.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "kite_places" }
                                    exportGpxLauncher.launch("$safe.gpx")
                                }) { Icon(Icons.Filled.FileDownload, kt("Export GPX", "Exportovat GPX")) }
                            }
                            IconButton({ editingFolder = true }) { Icon(Icons.Filled.Edit, kt("Edit list", "Upravit složku")) }
                            IconButton({ removingFolder = true }) { Icon(Icons.Filled.Delete, localizeLabel("Delete list")) }
                        }
                    } else {
                        if (expressive) {
                            M3TopCircleButton(
                                icon = Icons.Filled.ColorLens,
                                contentDescription = kt("Colorful icons", "Barevné ikony"),
                                active = s.settingsIconColors == SettingsIconColors.COLORFUL,
                            ) {
                                s.settingsIconColors = if (s.settingsIconColors == SettingsIconColors.COLORFUL) {
                                    SettingsIconColors.AUTOMATIC
                                } else SettingsIconColors.COLORFUL
                            }
                            M3TopCircleButton(
                                icon = if (savedAccordion.anyExpanded) Icons.Filled.UnfoldLess else Icons.Filled.UnfoldMore,
                                contentDescription = if (savedAccordion.anyExpanded) kt("Collapse all", "Sbalit vše") else kt("Expand all", "Rozbalit vše"),
                            ) { savedAccordion.toggleAll() }
                        }
                        Box {
                            if (expressive) {
                                M3TopCircleButton(Icons.Filled.Add, kt("Add", "Přidat"), active = addMenuOpen) { addMenuOpen = true }
                            } else {
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(interfaceSurface)
                                        .tap { addMenuOpen = true },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Add, kt("Add", "Přidat"), tint = interfaceAccentText, modifier = Modifier.size(22.dp))
                                }
                            }
                            if (addMenuOpen && !expressive) {
                                DropdownMenu(addMenuOpen, { addMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text(kt("Add place", "Přidat místo")) },
                                        leadingIcon = { Icon(Icons.Filled.BookmarkAdd, null) },
                                        onClick = { addMenuOpen = false; model.picking = PickKind.SAVED },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(kt("Add shortcut", "Přidat zkratku")) },
                                        leadingIcon = { Icon(Icons.Filled.AddLocationAlt, null) },
                                        onClick = { addMenuOpen = false; model.picking = PickKind.SHORTCUT },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(localizeLabel("New list")) },
                                        leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                                        onClick = { addMenuOpen = false; editingFolder = true },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(kt("Import GPX route", "Import trasy GPX")) },
                                        leadingIcon = { Icon(Icons.Filled.Route, null) },
                                        onClick = { addMenuOpen = false; importGpxTrackLauncher.launch(arrayOf("*/*")) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(kt("Import places (GPX/KML)", "Importovat místa (GPX/KML)")) },
                                        leadingIcon = { Icon(Icons.Filled.FileUpload, null) },
                                        onClick = { addMenuOpen = false; importGpxKmlLauncher.launch(arrayOf("*/*")) },
                                    )
                                }
                            }
                        }
                        if (addMenuOpen && expressive) {
                            ModalBottomSheet(
                                onDismissRequest = { addMenuOpen = false },
                                containerColor = interfaceSheet,
                                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .navigationBarsPadding()
                                        .padding(horizontal = 20.dp)
                                        .padding(bottom = 22.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        kt("Add to Saved", "Přidat do uložených"),
                                        fontSize = KType.title3,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText,
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                    val addItems = listOf(
                                        Triple(kt("Add place", "Přidat místo"), Icons.Filled.BookmarkAdd to 0x2563EBL) { model.picking = PickKind.SAVED },
                                        Triple(kt("Add shortcut", "Přidat zkratku"), Icons.Filled.AddLocationAlt to 0x16A34AL) { model.picking = PickKind.SHORTCUT },
                                        Triple(localizeLabel("New list"), Icons.Filled.CreateNewFolder to 0x8B5CF6L) { editingFolder = true },
                                        Triple(kt("Import GPX route", "Import trasy GPX"), Icons.Filled.Route to 0x0F766EL) { importGpxTrackLauncher.launch(arrayOf("*/*")) },
                                        Triple(kt("Import places (GPX/KML)", "Importovat místa (GPX/KML)"), Icons.Filled.FileUpload to 0xD97706L) { importGpxKmlLauncher.launch(arrayOf("*/*")) },
                                    )
                                    addItems.forEach { (label, visual, action) ->
                                        val (ic, hex) = visual
                                        Surface(
                                            onClick = {
                                                addMenuOpen = false
                                                action()
                                            },
                                            shape = RoundedCornerShape(20.dp),
                                            color = interfaceSurface,
                                            border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                M3IconBadge(ic, hex, size = 38.dp, iconSize = 19.dp)
                                                Text(label, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText, modifier = Modifier.weight(1f))
                                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (folder == null) {
                if (showSavedSearchBar) {
                    item("saved-search") {
                        if (expressive) {
                            M3SearchPill(
                                value = searchText,
                                onValueChange = { searchText = it },
                                placeholder = kt("Search places, shortcuts, lists…", "Hledat místa, zkratky, seznamy…"),
                                modifier = Modifier.padding(bottom = 12.dp),
                            )
                        } else {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp)
                                    .clip(CircleShape)
                                    .background(interfaceSurface)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(Icons.Filled.Search, null, tint = secondaryText, modifier = Modifier.size(20.dp))
                                androidx.compose.foundation.text.BasicTextField(
                                    value = searchText,
                                    onValueChange = { searchText = it },
                                    singleLine = true,
                                    textStyle = androidx.compose.ui.text.TextStyle(color = primaryText, fontSize = KType.subheadline),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(interfaceAccent),
                                    modifier = Modifier.weight(1f),
                                    decorationBox = { inner ->
                                        if (searchText.isEmpty()) {
                                            Text(
                                                kt("Search places, shortcuts, lists…", "Hledat místa, zkratky, seznamy…"),
                                                color = secondaryText,
                                                fontSize = KType.subheadline,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        inner()
                                    },
                                )
                                if (searchText.isNotEmpty()) {
                                    Icon(
                                        Icons.Filled.Close,
                                        kt("Clear", "Vymazat"),
                                        tint = secondaryText,
                                        modifier = Modifier.padding(end = 6.dp).size(20.dp).tap { searchText = "" },
                                    )
                                }
                            }
                        }
                    }
                }
                if (foldedQ.isEmpty()) {
                    item("saved-shortcuts-bento") {
                        if (expressive) {
                            M3AccordionGroup(
                                key = "saved:shortcuts",
                                title = kt("Quick places", "Zkratky"),
                                icon = Icons.Filled.Bolt,
                                colorHex = 0x2563EB,
                                defaultExpanded = true,
                                containerlessContent = true,
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                SavedShortcutsBento(
                                    model = model,
                                    home = s.home,
                                    work = s.work,
                                    shortcuts = s.placeShortcuts,
                                    onGo = ::go,
                                    onShow = ::show,
                                    onDistance = ::distance,
                                    onReorder = { reordered -> s.placeShortcuts = reordered },
                                    onAddShortcut = { model.picking = PickKind.SHORTCUT },
                                )
                            }
                        } else {
                            SavedShortcutsBento(
                                model = model,
                                home = s.home,
                                work = s.work,
                                shortcuts = s.placeShortcuts,
                                onGo = ::go,
                                onShow = ::show,
                                onDistance = ::distance,
                                onReorder = { reordered -> s.placeShortcuts = reordered },
                                onAddShortcut = { model.picking = PickKind.SHORTCUT },
                            )
                        }
                    }
                } else if (filteredShortcuts.isNotEmpty()) {
                    item("saved-search-shortcuts-heading") {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(kt("Shortcuts", "Zkratky"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                            Text(filteredShortcuts.size.toString(), fontSize = KType.footnote, fontWeight = FontWeight.Medium, color = secondaryText)
                        }
                    }
                    item("saved-search-shortcuts-group") {
                        val scShape = RoundedCornerShape(if (expressive) 24.dp else 18.dp)
                        val scBorder = if (expressive) Modifier.border(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f), scShape) else Modifier
                        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(scShape).background(if (expressive && amoled) Color.Black else interfaceSurface).then(scBorder)) {
                            filteredShortcuts.forEachIndexed { idx, (label, place) ->
                                if (idx > 0) RowDivider()
                                val sub = listOfNotNull(label, distance(place), place.address).distinct().joinToString(" · ")
                                SavedRow(place, SavedGlyph.BOOKMARK, interfaceAccent, sub, null, ::show, ::go)
                            }
                        }
                    }
                }
                // Parking belongs to the current journey, outside the collection filters.
                s.parking?.takeIf { parkingMatches }?.let { car ->
                    item("saved-parking") {
                        val parkShape = RoundedCornerShape(if (expressive) 24.dp else 18.dp)
                        val parkBorder = if (expressive) Modifier.border(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f), parkShape) else Modifier
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(parkShape)
                                .background(if (expressive && amoled) Color.Black else interfaceSurface)
                                .then(parkBorder)
                                .padding(end = if (expressive) 8.dp else 0.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f)) {
                                SavedRow(car.copy(name = kt("Parked car", "Zaparkované auto")), SavedGlyph.PARKING,
                                    interfaceAccent, distance(car), null, ::show, ::go)
                            }
                            if (expressive) {
                                M3TopCircleButton(Icons.Filled.DeleteOutline, kt("Clear parking spot", "Smazat polohu auta")) {
                                    if (s.parking?.id == car.id) model.clearParking()
                                }
                            } else {
                                IconButton(onClick = { if (s.parking?.id == car.id) model.clearParking() }) {
                                    Icon(Icons.Filled.DeleteOutline, kt("Clear parking spot", "Smazat polohu auta"), tint = secondaryText)
                                }
                            }
                        }
                    }
                }
                if (foldedQ.isEmpty()) {
                    item("saved-filter-pills") {
                        val pills = listOf(
                            kt("All", "Vše"),
                            kt("Places", "Místa"),
                            kt("Lists", "Seznamy"),
                            kt("Routes", "Trasy"),
                        )
                        if (isM3Expressive()) {
                            M3SegmentedPill(
                                options = listOf(0, 1, 2, 3),
                                selected = savedFilter,
                                label = { pills[it] },
                                modifier = Modifier.padding(bottom = 14.dp),
                                onSelect = {
                                    savedFilter = it
                                    KiteDebugRecorder.record("M3", "saved_filter_switch", pills[it])
                                },
                            )
                        } else {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pills.forEachIndexed { idx, label ->
                                    val isSel = savedFilter == idx
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .clip(CircleShape)
                                            .background(if (isSel) interfaceAccent else interfaceSurface)
                                            .tap { savedFilter = idx }
                                            .padding(vertical = 9.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            label,
                                            fontSize = KType.footnote,
                                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isSel) interfaceOnAccent else secondaryText,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if ((foldedQ.isEmpty() && (savedFilter == 0 || savedFilter == 2)) || (foldedQ.isNotEmpty() && filteredFolders.isNotEmpty())) {
                    if (expressive) {
                        item("saved-lists-m3") {
                            M3AccordionGroup(
                                key = "saved:lists",
                                title = if (filteredFolders.isNotEmpty()) "${localizeLabel("Lists")} (${filteredFolders.size})" else localizeLabel("Lists"),
                                icon = Icons.Filled.Folder,
                                colorHex = 0x8B5CF6,
                                defaultExpanded = true,
                                forceExpanded = foldedQ.isNotEmpty() || savedFilter == 2,
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                if (filteredFolders.isNotEmpty()) {
                                    ReorderableFolderList(
                                        folders = filteredFolders,
                                        reorderEnabled = foldedQ.isEmpty(),
                                        onOpenFolder = { folderId = it },
                                        onToggleVisibility = { list ->
                                            s.placeFolders = s.placeFolders.map {
                                                if (it.id == list.id) it.copy(showOnMap = !it.showOnMap) else it
                                            }
                                        },
                                        onReorder = { reordered -> s.placeFolders = reordered },
                                    )
                                    RowDivider()
                                }
                                Row(
                                    Modifier.fillMaxWidth().tap { editingFolder = true }.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    M3IconBadge(Icons.Filled.CreateNewFolder, 0x8B5CF6, size = 36.dp, iconSize = 18.dp)
                                    Text(localizeLabel("New list"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                                }
                            }
                        }
                    } else {
                        item("saved-lists") {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(localizeLabel("Lists"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                                    if (filteredFolders.isNotEmpty()) {
                                        Text(
                                            filteredFolders.size.toString(),
                                            fontSize = KType.footnote,
                                            fontWeight = FontWeight.Medium,
                                            color = secondaryText,
                                        )
                                    }
                                    if (foldedQ.isEmpty() && filteredFolders.size > 1) {
                                        Text(
                                            kt("Hold & drag", "Podrž a přetáhni"),
                                            fontSize = KType.caption,
                                            color = secondaryText,
                                        )
                                    }
                                }
                                TextButton({ editingFolder = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                    Icon(Icons.Filled.Add, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(localizeLabel("New list"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                                }
                            }
                        }
                        if (filteredFolders.isNotEmpty()) {
                            item("folders-group") {
                                ReorderableFolderList(
                                    folders = filteredFolders,
                                    reorderEnabled = foldedQ.isEmpty(),
                                    onOpenFolder = { folderId = it },
                                    onToggleVisibility = { list ->
                                        s.placeFolders = s.placeFolders.map {
                                            if (it.id == list.id) it.copy(showOnMap = !it.showOnMap) else it
                                        }
                                    },
                                    onReorder = { reordered -> s.placeFolders = reordered },
                                )
                            }
                        }
                    }
                }
                if ((savedFilter == 0 || savedFilter == 3) && filteredPlans.isNotEmpty()) {
                    if (expressive) {
                        item("saved-routes-m3") {
                            M3AccordionGroup(
                                key = "saved:routes",
                                title = "${localizeLabel("Saved routes")} (${filteredPlans.size})",
                                icon = Icons.Filled.Route,
                                colorHex = 0x16A34A,
                                defaultExpanded = true,
                                forceExpanded = foldedQ.isNotEmpty() || savedFilter == 3,
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                filteredPlans.forEachIndexed { index, plan ->
                                    if (index > 0) RowDivider()
                                    var menuOpen by remember(plan.id) { mutableStateOf(false) }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f)) {
                                            SavedRouteGlossRow(plan, dark) {
                                                model.tab = AppTab.MAP
                                                model.openSavedPlan(plan)
                                            }
                                        }
                                        if (plan.transitDeparture?.let { it > System.currentTimeMillis() } == true) {
                                            val armed = plan.reminderAt?.let { it > System.currentTimeMillis() } == true
                                            IconButton(
                                                onClick = {
                                                    if (armed || TransitReminders.canNotify(ctx)) TransitReminders.toggleDeparture(ctx, plan)
                                                    else if (android.os.Build.VERSION.SDK_INT >= 33) {
                                                        pendingReminder = plan
                                                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                                    }
                                                },
                                            ) {
                                                Icon(
                                                    if (armed) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsNone,
                                                    if (armed) "Cancel departure reminder" else "Remind me five minutes before leaving",
                                                    tint = if (armed) interfaceAccentText else secondaryText,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                        Box {
                                            IconButton(onClick = { menuOpen = true }) {
                                                Icon(
                                                    Icons.Filled.MoreVert,
                                                    kt("Route options", "Možnosti trasy"),
                                                    tint = secondaryText,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                            DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                                                DropdownMenuItem(
                                                    text = { Text(kt("Export GPX", "Exportovat GPX")) },
                                                    leadingIcon = { Icon(Icons.Filled.FileDownload, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        pendingExportGpx = GpxKml.exportGpx(plan.name, plan.points)
                                                        val safe = plan.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "kite_route" }
                                                        exportGpxLauncher.launch("$safe.gpx")
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(kt("Share route", "Sdílet trasu")) },
                                                    leadingIcon = { Icon(Icons.Filled.Share, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        ctx.share(plan.shareText())
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(kt("Delete route", "Smazat trasu")) },
                                                    leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        removePlan = plan
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item("saved-routes") {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(localizeLabel("Saved routes"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                                Text(
                                    filteredPlans.size.toString(),
                                    fontSize = KType.footnote,
                                    fontWeight = FontWeight.Medium,
                                    color = secondaryText,
                                )
                            }
                        }
                        item("saved-routes-group") {
                            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(RoundedCornerShape(18.dp)).background(interfaceSurface)) {
                                filteredPlans.forEachIndexed { index, plan ->
                                    if (index > 0) HorizontalDivider(
                                        Modifier.padding(start = 64.dp),
                                        color = secondaryText.copy(alpha = 0.12f),
                                    )
                                    var menuOpen by remember(plan.id) { mutableStateOf(false) }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f)) {
                                            SavedRouteGlossRow(plan, dark) {
                                                model.tab = AppTab.MAP
                                                model.openSavedPlan(plan)
                                            }
                                        }
                                        if (plan.transitDeparture?.let { it > System.currentTimeMillis() } == true) {
                                            val armed = plan.reminderAt?.let { it > System.currentTimeMillis() } == true
                                            IconButton(
                                                onClick = {
                                                    if (armed || TransitReminders.canNotify(ctx)) TransitReminders.toggleDeparture(ctx, plan)
                                                    else if (android.os.Build.VERSION.SDK_INT >= 33) {
                                                        pendingReminder = plan
                                                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                                    }
                                                },
                                            ) {
                                                Icon(
                                                    if (armed) Icons.Filled.NotificationsActive else Icons.Filled.NotificationsNone,
                                                    if (armed) "Cancel departure reminder" else "Remind me five minutes before leaving",
                                                    tint = if (armed) interfaceAccentText else secondaryText,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                        Box {
                                            IconButton(onClick = { menuOpen = true }) {
                                                Icon(
                                                    Icons.Filled.MoreVert,
                                                    kt("Route options", "Možnosti trasy"),
                                                    tint = secondaryText,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                            DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                                                DropdownMenuItem(
                                                    text = { Text(kt("Export GPX", "Exportovat GPX")) },
                                                    leadingIcon = { Icon(Icons.Filled.FileDownload, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        pendingExportGpx = GpxKml.exportGpx(plan.name, plan.points)
                                                        val safe = plan.name.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "kite_route" }
                                                        exportGpxLauncher.launch("$safe.gpx")
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(kt("Share route", "Sdílet trasu")) },
                                                    leadingIcon = { Icon(Icons.Filled.Share, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        ctx.share(plan.shareText())
                                                    },
                                                )
                                                DropdownMenuItem(
                                                    text = { Text(kt("Delete route", "Smazat trasu")) },
                                                    leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                                    onClick = {
                                                        menuOpen = false
                                                        removePlan = plan
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (folder != null || foldedQ.isNotEmpty() || savedFilter == 0 || savedFilter == 1) {
                val noSearchHits = foldedQ.isNotEmpty() && filteredPlaces.isEmpty() && filteredFolders.isEmpty() && filteredShortcuts.isEmpty() && filteredPlans.isEmpty() && !parkingMatches
                if (filteredPlaces.isEmpty() && (foldedQ.isEmpty() || noSearchHits)) {
                    item("saved-empty") { Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (noSearchHits) Icons.Filled.SearchOff else Icons.Outlined.BookmarkBorder, null, tint = secondaryText, modifier = Modifier.size(44.dp))
                        Text(
                            when {
                                noSearchHits -> kt("No saved matches for \"$q\"", "Žádné výsledky pro \"$q\"")
                                folder == null -> kt("No saved places yet", "Zatím žádná uložená místa")
                                else -> kt("This list is empty", "Tento seznam je prázdný")
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            when {
                                noSearchHits -> kt("Try another name, shortcut or list title.", "Zkus jiný název, zkratku nebo složku.")
                                folder == null -> kt("Tap + Add place or Save any place on the map.", "Klepni na Přidat místo nebo ulož místo z mapy.")
                                else -> kt("Hold a saved place and choose Lists to add it here.", "Podrž uložené místo a přidej ho do seznamu.")
                            },
                            fontSize = KType.body,
                            color = secondaryText,
                            textAlign = TextAlign.Center,
                        )
                        if (folder == null && !noSearchHits) {
                            OutlinedButton(onClick = { model.picking = PickKind.SAVED }, shape = CircleShape) {
                                Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Add place", "Přidat místo"))
                            }
                        }
                    } }
                } else if (filteredPlaces.isNotEmpty()) {
                    if (expressive && folder == null) {
                        item("saved-places-m3") {
                            M3AccordionGroup(
                                key = "saved:places",
                                title = "${kt("Saved places", "Uložená místa")} (${filteredPlaces.size})",
                                icon = Icons.Filled.Bookmark,
                                colorHex = 0xF59E0B,
                                defaultExpanded = true,
                                forceExpanded = foldedQ.isNotEmpty() || savedFilter == 1,
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                filteredPlaces.forEachIndexed { i, p ->
                                    if (i > 0) RowDivider()
                                    val ownerFolder = s.placeFolders.firstOrNull { p.id in it.members }
                                    val itemColor = ownerFolder?.let { savedColor(it.colorHex) } ?: hex(0xF59E0B)
                                    val glyph = SavedGlyph.find(p.savedIcon) ?: SavedGlyph.find(ownerFolder?.icon) ?: SavedGlyph.BOOKMARK
                                    val subline = if (foldedQ.isNotEmpty() && ownerFolder != null) {
                                        listOfNotNull(ownerFolder.name, distance(p)).joinToString(" · ")
                                    } else {
                                        distance(p)
                                    }
                                    SavedRow(p, glyph, itemColor, subline, { action ->
                                        when (action) {
                                            0 -> { newName = p.name; renaming = p }
                                            1 -> s.removeSaved(p.id)
                                            2 -> assigning = p
                                            3 -> model.nameNewShortcut(p)
                                            4 -> choosingPlaceIcon = p
                                        }
                                    }, ::show, ::go)
                                }
                                RowDivider()
                                Row(
                                    Modifier.fillMaxWidth().tap { model.picking = PickKind.SAVED }.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    M3IconBadge(Icons.Filled.BookmarkAdd, 0xF59E0B, size = 36.dp, iconSize = 18.dp)
                                    Text(kt("Add place", "Přidat místo"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                                }
                            }
                        }
                    } else if (expressive && folder != null) {
                        item("saved-folder-places-m3") {
                            val cardShape = RoundedCornerShape(24.dp)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(cardShape)
                                    .background(if (amoled) Color.Black else interfaceSurface)
                                    .border(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f), cardShape),
                            ) {
                                filteredPlaces.forEachIndexed { i, p ->
                                    if (i > 0) RowDivider()
                                    val itemColor = savedColor(folder.colorHex)
                                    val glyph = SavedGlyph.find(p.savedIcon) ?: SavedGlyph.find(folder.icon) ?: SavedGlyph.BOOKMARK
                                    SavedRow(p, glyph, itemColor, distance(p), { action ->
                                        when (action) {
                                            0 -> { newName = p.name; renaming = p }
                                            1 -> s.toggleFolderMember(folder.id, p.id)
                                            2 -> assigning = p
                                            3 -> model.nameNewShortcut(p)
                                            4 -> choosingPlaceIcon = p
                                        }
                                    }, ::show, ::go)
                                }
                            }
                        }
                    } else {
                        if (folder == null) {
                            item("saved-places-heading") {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(kt("Saved places", "Uložená místa"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                                        Text(
                                            filteredPlaces.size.toString(),
                                            fontSize = KType.footnote,
                                            fontWeight = FontWeight.Medium,
                                            color = secondaryText,
                                        )
                                    }
                                    TextButton({ model.picking = PickKind.SAVED }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                        Icon(Icons.Filled.Add, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(kt("Add place", "Přidat místo"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                                    }
                                }
                            }
                        }
                        itemsIndexed(filteredPlaces, key = { _, place -> "place:${place.id}" }) { i, p ->
                            val top = if (i == 0) 18.dp else 0.dp
                            val bottom = if (i == filteredPlaces.lastIndex) 18.dp else 0.dp
                            val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
                            Column(Modifier.clip(shape).background(interfaceSurface)) {
                                if (i > 0) HorizontalDivider(Modifier.padding(start = 68.dp), color = secondaryText.copy(alpha = 0.10f))
                                val ownerFolder = folder ?: s.placeFolders.firstOrNull { p.id in it.members }
                                val itemColor = ownerFolder?.let { savedColor(it.colorHex) } ?: hex(0xF59E0B)
                                val glyph = SavedGlyph.find(p.savedIcon) ?: SavedGlyph.find(ownerFolder?.icon) ?: SavedGlyph.BOOKMARK
                                val subline = if (foldedQ.isNotEmpty() && folder == null && ownerFolder != null) {
                                    listOfNotNull(ownerFolder.name, distance(p)).joinToString(" · ")
                                } else {
                                    distance(p)
                                }
                                SavedRow(p, glyph, itemColor, subline, { action ->
                                    when (action) {
                                        0 -> { newName = p.name; renaming = p }
                                        1 -> if (folder == null) s.removeSaved(p.id) else s.toggleFolderMember(folder.id, p.id)
                                        2 -> assigning = p
                                        3 -> model.nameNewShortcut(p)
                                        4 -> choosingPlaceIcon = p
                                    }
                                }, ::show, ::go)
                            }
                        }
                    }
                    item("saved-help") {
                        Text(localizeLabel("Hold a place to manage it or add it to lists."), fontSize = KType.subheadline,
                            color = secondaryText, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 16.dp))
                    }
                }
            }
        }
    }
    }
    renaming?.let { p ->
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text(localizeLabel("Rename")) },
            text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(localizeLabel("Name")) }) },
            confirmButton = { TextButton({ s.renameSaved(p.id, newName); renaming = null }) { Text(localizeLabel("Save")) } },
            dismissButton = { TextButton({ renaming = null }) { Text(localizeLabel("Cancel")) } })
    }
    assigning?.takeUnless { editingFolder }?.let { place ->
        AlertDialog(onDismissRequest = { assigning = null }, title = { Text("Lists for ${place.name}") }, text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                s.placeFolders.forEach { list ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(place.id in list.members, { s.toggleFolderMember(list.id, place.id) })
                        Text(list.name, modifier = Modifier.weight(1f).tap { s.toggleFolderMember(list.id, place.id) })
                    }
                }
            }
        }, confirmButton = { TextButton({ assigning = null }) { Text(localizeLabel("Done")) } },
            dismissButton = { TextButton({
                editingFolder = true
            }) { Text(localizeLabel("New list")) } })
    }
    choosingPlaceIcon?.let { place ->
        val list = folder ?: s.placeFolders.firstOrNull { place.id in it.members }
        SavedPlaceIconEditor(place.name, place.savedIcon, SavedGlyph.find(list?.icon) ?: SavedGlyph.BOOKMARK,
            savedColor(list?.colorHex ?: PlaceFolder.palette.first()), close = { choosingPlaceIcon = null }) { icon ->
            s.changeSavedIcon(place.id, icon)
            choosingPlaceIcon = null
        }
    }
    if (editingFolder) {
        val assigned = assigning
        val existing = folder.takeIf { assigned == null }
        SavedListEditor(existing, place = assigned?.name, defaultColor = PlaceFolder.palette[s.placeFolders.size % PlaceFolder.palette.size],
            close = { editingFolder = false }) { edited ->
            s.placeFolders = if (existing == null) {
                s.placeFolders + edited.copy(members = setOfNotNull(assigned?.id))
            } else s.placeFolders.map { if (it.id == existing.id) edited else it }
            editingFolder = false
        }
    }
    if (removingFolder && folder != null) AlertDialog(
        onDismissRequest = { removingFolder = false },
        title = { Text("Delete ${folder.name}?") },
        text = { Text(localizeLabel("Its places will still be in Saved.")) },
        confirmButton = { TextButton({
            s.placeFolders = s.placeFolders.filter { it.id != folder.id }
            removingFolder = false
            folderId = null
        }) { Text(localizeLabel("Delete list")) } },
        dismissButton = { TextButton({ removingFolder = false }) { Text(localizeLabel("Cancel")) } })
    removePlan?.let { plan ->
        AlertDialog(onDismissRequest = { removePlan = null }, title = { Text("Delete ${plan.name}?") },
            confirmButton = { TextButton({
                TransitReminders.cancel(ctx, plan.id)
                s.savedPlans = s.savedPlans.filter { it.id != plan.id }
                removePlan = null
            }) {
                Text(localizeLabel("Delete route"))
            } }, dismissButton = { TextButton({ removePlan = null }) { Text(localizeLabel("Cancel")) } })
    }
    BackHandler { if (folderId != null) folderId = null else model.tab = AppTab.MAP }
}

@Composable
private fun RowScope.MineTile(model: AppModel, icon: ImageVector, color: Color, title: String, place: Place?, kind: PickKind,
                              go: (Place) -> Unit, distance: (Place) -> String?) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 108.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(interfaceSurface)
                .combinedClickable(
                    onClick = { if (place != null) go(place) else model.picking = kind },
                    onLongClick = { if (place != null) menu = true },
                )
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(if (place == null) color.copy(alpha = 0.16f) else color),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = if (place == null) color else Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    place?.let(distance) ?: (if (place == null) kt("Set", "Nastavit") else ""),
                    fontSize = KType.caption,
                    fontWeight = FontWeight.Normal,
                    color = secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(kt("Change ${title.lowercase()}", "Změnit $title")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { menu = false; model.picking = kind })
        }
    }
}

/** [edit]: rename, remove, manage lists, or add a shortcut. */
@Composable
private fun SavedRow(p: Place, icon: SavedGlyph, color: Color, distance: String?, edit: ((Int) -> Unit)?, show: (Place) -> Unit, go: (Place) -> Unit) {
    val dark = LocalDark.current
    val expressive = isM3Expressive()
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(start = 14.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Row(Modifier.weight(1f).combinedClickable(onClick = {
                if (expressive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                show(p)
            }, onLongClick = { if (edit != null) menu = true }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                val badgeBg = if (expressive) {
                    when (AppSettings.settingsIconColors) {
                        SettingsIconColors.COLORFUL -> color.copy(alpha = if (dark) 0.24f else 0.15f)
                        SettingsIconColors.MONOCHROME -> MaterialTheme.colorScheme.surfaceContainerHighest
                        else -> interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f)
                    }
                } else color
                val badgeTint = if (expressive) {
                    when (AppSettings.settingsIconColors) {
                        SettingsIconColors.COLORFUL -> if (dark) Color(
                            red = (color.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                            green = (color.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                            blue = (color.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                            alpha = 1f,
                        ) else color
                        SettingsIconColors.MONOCHROME -> primaryText
                        else -> interfaceAccentText
                    }
                } else Color.White
                Box(Modifier.size(38.dp).clip(CircleShape).background(badgeBg), contentAlignment = Alignment.Center) {
                    SavedIcon(icon, 19.dp, badgeTint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(p.name, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    (distance ?: p.address ?: p.category)?.let { Text(it, fontSize = 13.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (expressive) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f))
                        .border(0.85.dp, interfaceAccent.copy(alpha = 0.36f), CircleShape)
                        .tap {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            go(p)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Navigation, "Go to ${p.name}", tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                }
            } else {
                Box(Modifier.size(48.dp).clip(CircleShape).background(interfaceAccent).tap { go(p) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Navigation, "Go to ${p.name}", tint = interfaceOnAccent, modifier = Modifier.size(22.dp))
                }
            }
        }
        if (edit != null) DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(localizeLabel("Rename")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; edit(0) })
            DropdownMenuItem(text = { Text(kt("Choose icon", "Vybrat ikonu")) }, leadingIcon = { Icon(Icons.Filled.Place, null) },
                onClick = { menu = false; edit(4) })
            DropdownMenuItem(text = { Text(localizeLabel("Lists")) }, leadingIcon = { Icon(Icons.Filled.Folder, null) }, onClick = { menu = false; edit(2) })
            DropdownMenuItem(text = { Text(localizeLabel("Add shortcut")) }, leadingIcon = { Icon(Icons.Filled.AddLocationAlt, null) },
                onClick = { menu = false; edit(3) })
            DropdownMenuItem(text = { Text(localizeLabel("Remove")) }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; edit(1) })
        }
    }
}

// Settings

private data class SettingsPageMotion(val screen: SettingsScreen, val depth: Int)

internal fun pushSettingsScreen(
    current: SettingsScreen,
    trail: List<String>,
    destination: SettingsScreen,
): Pair<SettingsScreen, List<String>> {
    if (destination == current) return current to trail
    if (destination == SettingsScreen.MENU) return SettingsScreen.MENU to emptyList()
    if (current == SettingsScreen.MENU) return destination to listOf(SettingsScreen.MENU.name)
    val existingIndex = trail.indexOf(destination.name)
    if (existingIndex >= 0) return destination to trail.take(existingIndex)
    val base = trail.filter { it != current.name }.let {
        if (it.isEmpty() || it.first() != SettingsScreen.MENU.name) listOf(SettingsScreen.MENU.name) + it else it
    }
    return destination to (base + current.name)
}

internal fun popSettingsScreen(
    current: SettingsScreen,
    trail: List<String>,
): Pair<SettingsScreen, List<String>> {
    if (current == SettingsScreen.MENU) return SettingsScreen.MENU to emptyList()
    val cleaned = trail.dropLastWhile { it == current.name }
    val prev = cleaned.lastOrNull()?.let { name -> SettingsScreen.entries.firstOrNull { it.name == name } }
        ?: when (current) {
            SettingsScreen.DIAGNOSTICS -> SettingsScreen.ABOUT
            SettingsScreen.FONTS -> SettingsScreen.APPEARANCE
            else -> SettingsScreen.MENU
        }
    val nextTrail = if (prev == SettingsScreen.MENU) emptyList() else cleaned.dropLast(1)
    return prev to nextTrail
}

/** The Settings page of the dock: a short menu like Waze's, each row opening a page with its switches. */
@Composable
fun SettingsPage(model: AppModel) {
    LaunchedEffect(DemoScript.step) {
        when (DemoScript.step) {
            "wazesettings" -> model.settingsScreenName = SettingsScreen.TRAFFIC.name
            "diagnostics" -> model.settingsScreenName = SettingsScreen.DIAGNOSTICS.name
            "mapsettings" -> model.settingsScreenName = SettingsScreen.MAP.name
        }
    }
    val screen = SettingsScreen.entries.firstOrNull { it.name == model.settingsScreenName } ?: SettingsScreen.MENU
    val trail = model.settingsTrail
    val target = model.settingsTarget
    val (previous, _) = popSettingsScreen(screen, trail)
    val depth = if (trail.isNotEmpty()) trail.size else when (screen) {
        SettingsScreen.MENU -> 0
        SettingsScreen.DIAGNOSTICS -> 2
        else -> 1
    }
    val currentPage = SettingsPageMotion(screen, depth)
    val pageState = remember { SeekableTransitionState(currentPage) }
    val pageTransition = rememberTransition(pageState, label = "Settings navigation")
    val scope = rememberCoroutineScope()
    fun openControls(mode: MapControlMode) {
        model.preserveSettingsSubscreen = true
        model.controlsEditorMode = mode
    }
    fun open(destination: SettingsScreen, focus: String? = null) {
        if (destination == SettingsScreen.CONTROLS) {
            val navHint = focus?.contains("Navigation", ignoreCase = true) == true
            openControls(if (navHint) MapControlMode.NAV_DRIVE else MapControlMode.BROWSE)
            return
        }
        val liveScreen = SettingsScreen.entries.firstOrNull { it.name == model.settingsScreenName } ?: SettingsScreen.MENU
        val liveTrail = model.settingsTrail
        if (destination == liveScreen && focus == model.settingsTarget) return
        val (nextScreen, nextTrail) = pushSettingsScreen(liveScreen, liveTrail, destination)
        model.settingsTrail = nextTrail
        model.settingsTarget = focus
        model.settingsScreenName = nextScreen.name
    }
    fun back() {
        val liveScreen = SettingsScreen.entries.firstOrNull { it.name == model.settingsScreenName } ?: SettingsScreen.MENU
        val liveTrail = model.settingsTrail
        val (prevScreen, nextTrail) = popSettingsScreen(liveScreen, liveTrail)
        model.settingsScreenName = prevScreen.name
        model.settingsTrail = nextTrail
        model.settingsTarget = null
    }
    LaunchedEffect(Unit) {
        when {
            model.preserveSettingsSubscreen -> model.preserveSettingsSubscreen = false
            !model.offlineSettingsRequested && model.settingsTarget == null && DemoScript.step == null ->
                model.resetSettingsRoot()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (!model.preserveSettingsSubscreen && !model.offlineSelecting) {
                model.resetSettingsRoot()
            }
        }
    }
    LaunchedEffect(model.offlineSettingsRequested) {
        if (model.offlineSettingsRequested) {
            model.settingsTrail = listOf(SettingsScreen.MENU.name)
            model.settingsScreenName = SettingsScreen.OFFLINE.name
            model.settingsTarget = null
            model.offlineSettingsRequested = false
        }
    }
    LaunchedEffect(currentPage) { pageState.animateTo(currentPage) }
    var settlingBack by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    PredictiveBackHandler(enabled = screen != SettingsScreen.MENU) { events ->
        settlingBack?.cancel()
        val destination = SettingsPageMotion(previous, depth - 1)
        try {
            events.collect { event ->
                if (!AppSettings.reducedMotion) pageState.seekTo(event.progress.coerceIn(0f, 1f), destination)
            }
            back()
        } catch (_: CancellationException) {
            val fraction = pageState.fraction
            settlingBack = scope.launch {
                // Seek backwards on the same pair of pages. Reversing the target
                // would start a second enter/exit animation.
                if (fraction > 0f && !AppSettings.reducedMotion) {
                    val start = withFrameNanos { it }
                    var t = 0f
                    while (t < 1f) {
                        t = ((withFrameNanos { it } - start) / 145_000_000f).coerceIn(0f, 1f)
                        pageState.seekTo(fraction * (1f - t) * (1f - t), destination)
                    }
                }
                pageState.snapTo(currentPage)
            }
        }
    }
    BackHandler(enabled = screen == SettingsScreen.MENU) {
        model.resetSettingsRoot()
        model.reloadRoutes()
        model.tab = AppTab.MAP
    }

    val scrollMemory = rememberSaveableStateHolder()
    val reduced = AppSettings.reducedMotion
    val expressive = isM3Expressive()
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().background(interfaceGround).m3AmbientGradient()) {
        pageTransition.AnimatedContent(Modifier.fillMaxSize(), transitionSpec = {
            val direction = if (targetState.depth < initialState.depth) -1 else 1
            val easing = if (expressive) CubicBezierEasing(0.18f, 0.96f, 0.28f, 1f) else androidx.compose.animation.core.LinearEasing
            val slide = tween<IntOffset>(if (expressive) 180 else 240, easing = easing)
            if (reduced) EnterTransition.None togetherWith ExitTransition.None
            else (slideInHorizontally(slide) { direction * it } + fadeIn(tween(if (expressive) 140 else 180)) togetherWith
                slideOutHorizontally(slide) { -direction * it } + fadeOut(tween(if (expressive) 110 else 150))).using(null)
        }) { page ->
            val sc = page.screen
            val singleGroupScreen = sc in setOf(
                SettingsScreen.BACKUP,
                SettingsScreen.LANGUAGE,
                SettingsScreen.FONTS,
                SettingsScreen.PLACE_CARD_STUDIO,
                SettingsScreen.DIAGNOSTICS,
            )
            val expandGroups = AppSettings.expandSettingsGroups
            val accordionController = model.settingsAccordions.getOrPut("${sc.name}:$expandGroups") {
                M3AccordionController(initialExpandAll = singleGroupScreen || expandGroups, persist = true)
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .background(interfaceGround)
                    .m3AmbientGradient()
                    .statusBarsPadding(),
            ) {
                if (sc == SettingsScreen.MENU) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            stringResource(R.string.settings_title),
                            fontSize = KType.title,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            modifier = Modifier.weight(1f),
                        )
                        if (expressive) {
                            val colorfulOn = AppSettings.settingsIconColors == SettingsIconColors.COLORFUL
                            M3TopCircleButton(
                                icon = Icons.Filled.ColorLens,
                                contentDescription = kt("Toggle colorful icons", "Přepnout barevné ikonky"),
                                active = colorfulOn,
                            ) {
                                AppSettings.settingsIconColors =
                                    if (colorfulOn) SettingsIconColors.AUTOMATIC else SettingsIconColors.COLORFUL
                                KiteDebugRecorder.record("M3", "topbar_colorful_toggle", (!colorfulOn).toString())
                            }
                            if (AppSettings.showQuickDebug) M3TopCircleButton(
                                icon = Icons.Filled.BugReport,
                                contentDescription = kt("Quick debug capture", "Rychlé debug zachycení"),
                            ) {
                                scope.launch {
                                    val ok = quickCaptureAndShareDebug(ctx, model)
                                    if (!ok) {
                                        android.widget.Toast.makeText(
                                            ctx,
                                            kt("Could not build debug ZIP", "Nepodařilo se vytvořit debug ZIP"),
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp)) {
                        if (expressive) {
                            Box(Modifier.align(Alignment.CenterStart)) {
                                M3TopCircleButton(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back")) {
                                    if (sc.name == model.settingsScreenName) back()
                                }
                            }
                        } else {
                            Box(
                                Modifier
                                    .align(Alignment.CenterStart)
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(interfaceSurface)
                                    .tap {
                                        if (sc.name == model.settingsScreenName) {
                                            back()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, localizeLabel("Back"), tint = primaryText, modifier = Modifier.size(20.dp))
                            }
                        }
                        Text(sc.title, fontSize = KType.headline, fontWeight = FontWeight.Bold,
                            color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.Center).padding(horizontal = if (expressive) 92.dp else 54.dp))
                        if (expressive && sc != SettingsScreen.OFFLINE && sc != SettingsScreen.PRE_ROUTE_STUDIO) {
                            Row(
                                Modifier.align(Alignment.CenterEnd),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                M3TopCircleButton(
                                    icon = if (accordionController.anyExpanded) Icons.Filled.UnfoldLess else Icons.Filled.UnfoldMore,
                                    contentDescription = if (accordionController.anyExpanded) kt("Collapse all", "Sbalit vše") else kt("Expand all", "Rozbalit vše"),
                                ) { accordionController.toggleAll() }
                                if (AppSettings.showQuickDebug) M3TopCircleButton(
                                    icon = Icons.Filled.BugReport,
                                    contentDescription = kt("Quick debug capture", "Rychlé debug zachycení"),
                                ) {
                                    scope.launch { quickCaptureAndShareDebug(ctx, model) }
                                }
                            }
                        }
                    }
                }
                scrollMemory.SaveableStateProvider(sc.name) {
                    val pageScroll = rememberScrollState(initial = model.settingsScroll[sc.name] ?: 0)
                    DisposableEffect(sc.name, pageScroll) {
                        onDispose { model.settingsScroll[sc.name] = pageScroll.value }
                    }
                    if (sc == SettingsScreen.OFFLINE) OfflineMapsPage(model)
                    else if (sc == SettingsScreen.PRE_ROUTE_STUDIO) PreRouteCardStudioSettings()
                    else Column(Modifier.fillMaxSize().verticalScroll(pageScroll).padding(horizontal = 16.dp).padding(bottom = 128.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompositionLocalProvider(
                            LocalSettingTarget provides target.takeIf { sc == screen },
                            LocalM3AccordionController provides if (expressive) accordionController else null,
                        ) {
                            when (sc) {
                                SettingsScreen.MENU -> SettingsMenu(::open)
                                SettingsScreen.MAP -> {
                                    MapAppearanceSettings(
                                        openProvider = { open(SettingsScreen.PRIVACY, "Prefer Mapbox") },
                                        openControls = { openControls(MapControlMode.BROWSE) },
                                    )
                                    SettingsGroup(kt("Map content & layers", "Obsah mapy a vrstvy")) {
                                        ActionRow(
                                            kt("Map content & icons", "Obsah mapy a ikony"),
                                            Icons.Filled.Layers,
                                            0x526780,
                                            detail = kt("Google & OSM places, density, icon packs and layers", "Místa Google i OSM, hustota, sady ikon a vrstvy"),
                                        ) { open(SettingsScreen.CONTENT) }
                                    }
                                }
                                SettingsScreen.CONTROLS -> Unit
                                SettingsScreen.CONTENT -> MapContentSettings()
                                SettingsScreen.OFFLINE -> Unit
                                SettingsScreen.ROUTING -> RoutePlanningSettings(
                                    openProviders = { open(SettingsScreen.PRIVACY, "Route providers") },
                                    openPreRouteStudio = { open(SettingsScreen.PRE_ROUTE_STUDIO) },
                                )
                                SettingsScreen.NAVIGATION -> {
                                    if (AppSettings.simpleMode) {
                                        SimpleNavigationSettings()
                                    } else {
                                        SettingsGroup(kt("Route & travel modes", "Plánování tras a druhy dopravy")) {
                                            ActionRow(
                                                kt("Route planning & vehicle", "Plánování tras a vozidlo"),
                                                Icons.Filled.Route,
                                                0x117575,
                                                detail = kt("Vehicle, vignettes, tolls and pre-route studio", "Vozidlo, dálniční známky, mýto a studio karty před trasou"),
                                            ) { open(SettingsScreen.ROUTING) }
                                            HorizontalDivider(Modifier.padding(start = 52.dp), color = secondaryText.copy(alpha = 0.10f))
                                            ActionRow(
                                                kt("Walking & public transport", "Chůze a veřejná doprava"),
                                                Icons.Filled.DirectionsTransit,
                                                0x7251A1,
                                                detail = kt("Walking guidance, departures and transfers", "Pěší navigace, odjezdy a přestupy"),
                                            ) { open(SettingsScreen.TRANSIT) }
                                        }
                                        NavigationSettings(
                                            openGuidanceStyle = { open(SettingsScreen.GUIDANCE_STYLE) },
                                            openRoadAhead = { open(SettingsScreen.ROAD_AHEAD) },
                                            openCameras = { open(SettingsScreen.CAMERAS) },
                                            openControls = { openControls(MapControlMode.NAV_DRIVE) },
                                        )
                                    }
                                }
                                SettingsScreen.DRIVING -> DrivingSettings()
                                SettingsScreen.GUIDANCE_STYLE -> GuidanceStyleSettings()
                                SettingsScreen.TRANSIT -> TransitSettings()
                                SettingsScreen.TRAFFIC -> TrafficSettings(
                                    openCameras = { open(SettingsScreen.CAMERAS) },
                                    openRoadAhead = { open(SettingsScreen.ROAD_AHEAD) },
                                )
                                SettingsScreen.CAMERAS -> CamerasAndLiveSettings(
                                    openRoadAhead = { open(SettingsScreen.ROAD_AHEAD) },
                                )
                                SettingsScreen.ROAD_AHEAD -> RoadAheadPageSettings()
                                SettingsScreen.APPEARANCE -> {
                                    if (AppSettings.simpleMode) {
                                        SimpleAppearanceSettings(openFonts = { open(SettingsScreen.FONTS) })
                                    } else {
                                        AppearanceSettings(
                                            openGuidanceStyle = { open(SettingsScreen.GUIDANCE_STYLE) },
                                            openPlaceCardStudio = { open(SettingsScreen.PLACE_CARD_STUDIO) },
                                            openRoadAhead = { open(SettingsScreen.ROAD_AHEAD) },
                                            openControls = { openControls(MapControlMode.BROWSE) },
                                            openRouteCard = { open(SettingsScreen.PRE_ROUTE_STUDIO) },
                                            openFonts = { open(SettingsScreen.FONTS) },
                                        )
                                    }
                                }
                                SettingsScreen.FONTS -> FontSettingsPage()
                                SettingsScreen.PLACES -> PlacesSettings(
                                    model = model,
                                    openStudio = { open(SettingsScreen.PLACE_CARD_STUDIO) },
                                    openIntegrations = { open(SettingsScreen.INTEGRATIONS) },
                                )
                                SettingsScreen.PLACE_CARD_STUDIO -> PlaceCardStudioSettings()
                                SettingsScreen.PRE_ROUTE_STUDIO -> PreRouteCardStudioSettings()
                                SettingsScreen.INTEGRATIONS -> IntegrationsSettings()
                                SettingsScreen.ASSISTANT -> AssistantSettingsPage()
                                SettingsScreen.LANGUAGE -> {
                                    LanguageSettings()
                                    if (AppSettings.simpleMode) {
                                        val s = AppSettings
                                        SettingsGroup(kt("Voice", "Hlas")) {
                                            ToggleRow(
                                                kt("Voice guidance", "Hlasová navigace"),
                                                Icons.AutoMirrored.Filled.VolumeUp,
                                                0x16A34A,
                                                s.voice,
                                                detail = kt("Spoken turn-by-turn directions", "Hlasové pokyny během navigace"),
                                            ) { s.voice = it }
                                        }
                                    }
                                }
                                SettingsScreen.PRIVACY -> {
                                    MapboxSettings()
                                    RouteEngineSettings()
                                    PrivacySettings()
                                }
                                SettingsScreen.BACKUP -> BackupSettings(model)
                                SettingsScreen.ABOUT -> AboutSettings(
                                    openDiagnostics = if (AppSettings.simpleMode) null else ({ open(SettingsScreen.DIAGNOSTICS) }),
                                )
                                SettingsScreen.DIAGNOSTICS -> DiagnosticsSettings(model)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun m3GroupVisual(header: String): Pair<ImageVector, Long> {
    val h = Place.fold(header)
    return when {
        h.contains("studio") || h.contains("design") -> Icons.Filled.AutoAwesome to 0xEC4899
        h.contains("appear") || h.contains("vzhled") || h.contains("theme") || h.contains("motiv") || h.contains("style") || h.contains("styl") -> Icons.Filled.Palette to 0xEC4899
        h.contains("launcher") || h.contains("ploch") -> Icons.Filled.Apps to 0x8B5CF6
        h.contains("perform") || h.contains("vykon") || h.contains("fps") -> Icons.Filled.Speed to 0x2563EB
        h.contains("terrain") || h.contains("teren") || h.contains("3d") -> Icons.Filled.Terrain to 0x16A34A
        h.contains("satell") || h.contains("osm") -> Icons.Filled.SatelliteAlt to 0x0F766E
        h.contains("camera") || h.contains("kamer") || h.contains("perspekt") -> Icons.Filled.PhotoCamera to 0xDC2626
        h.contains("warn") || h.contains("upozorn") || h.contains("alert") || h.contains("vystrah") || h.contains("znack") -> Icons.Filled.WarningAmber to 0xD97706
        h.contains("road ahead") || h.contains("lista") || h.contains("pred vami") -> Icons.Filled.ViewStream to 0xAD362C
        h.contains("waze") -> Icons.Filled.NotificationsActive to 0x0EA5E9
        h.contains("traffic") || h.contains("doprav") || h.contains("weather") || h.contains("pocasi") -> Icons.Filled.Traffic to 0xDC2626
        h.contains("air") || h.contains("vzdu") -> Icons.Filled.Flight to 0x1D4ED8
        h.contains("voice") || h.contains("hlas") -> Icons.AutoMirrored.Filled.VolumeUp to 0x16A34A
        h.contains("park") -> Icons.Filled.LocalParking to 0x2563EB
        h.contains("fuel") || h.contains("benzin") || h.contains("stop") -> Icons.Filled.LocalGasStation to 0xEA580C
        h.contains("vehicle") || h.contains("vozidl") || h.contains("vignette") || h.contains("znamk") -> Icons.Filled.DirectionsCar to 0x0F766E
        h.contains("route") || h.contains("tras") || h.contains("plan") -> Icons.Filled.Route to 0x117575
        h.contains("transit") || h.contains("mhd") || h.contains("verej") -> Icons.Filled.DirectionsTransit to 0x7251A1
        h.contains("walk") || h.contains("chuz") || h.contains("pesi") -> Icons.AutoMirrored.Filled.DirectionsWalk to 0x126782
        h.contains("outdoor") || h.contains("turist") || h.contains("layer") || h.contains("vrstv") -> Icons.Filled.Layers to 0x16A34A
        h.contains("icon") || h.contains("ikon") -> Icons.Filled.ColorLens to 0x6D4EB0
        h.contains("search") || h.contains("vyhled") || h.contains("place") || h.contains("mist") -> Icons.Filled.Place to 0x2563EB
        h.contains("link") || h.contains("odkaz") || h.contains("launcher") -> Icons.Filled.Link to 0x2563EB
        h.contains("lang") || h.contains("jazyk") -> Icons.Filled.Translate to 0x0F766E
        h.contains("backup") || h.contains("zaloh") -> Icons.Filled.Backup to 0x7C3AED
        h.contains("privac") || h.contains("soukrom") -> Icons.Filled.Lock to 0x475569
        h.contains("provider") || h.contains("poskytov") || h.contains("map") -> Icons.Filled.Map to 0x2563EB
        h.contains("diag") || h.contains("record") || h.contains("zaznam") || h.contains("event") || h.contains("udalost") -> Icons.Filled.BugReport to 0x7C3AED
        h.contains("ai") || h.contains("assist") -> Icons.Filled.AutoAwesome to 0x9333EA
        else -> Icons.Filled.Tune to 0x526780
    }
}

/** A clean native grouped container of settings rows (or an Expressive collapsible accordion in Material 3 mode). */
@Composable
fun SettingsGroup(header: String? = null, footer: String? = null, searchAnchor: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val expressive = isM3Expressive()
    val controller = LocalM3AccordionController.current
    if (expressive && header != null && controller != null) {
        val localizedHeader = localizeLabel(header)
        val (icon, colorHex) = remember(header) { m3GroupVisual(header) }
        val hasTarget = LocalSettingTarget.current != null
        val defaultOpen = controller.expandAllTarget
        M3AccordionGroup(
            key = "grp:${searchAnchor ?: header}",
            title = localizedHeader,
            icon = icon,
            colorHex = colorHex,
            footer = footer?.let(::localizeLabel),
            defaultExpanded = defaultOpen,
            forceExpanded = hasTarget,
            modifier = if (searchAnchor != null) Modifier.settingsTarget(searchAnchor) else Modifier,
            content = content,
        )
        return
    }
    Column((if (searchAnchor != null) Modifier.settingsTarget(searchAnchor) else Modifier).padding(top = 12.dp)) {
        if (header != null) Text(
            localizeLabel(header),
            fontSize = KType.footnote,
            fontWeight = FontWeight.SemiBold,
            color = interfaceAccentText,
            modifier = Modifier.padding(start = 16.dp, bottom = 7.dp),
        )
        val shape = RoundedCornerShape(if (expressive) 24.dp else 18.dp)
        val dark = LocalDark.current
        val amoled = dark && interfaceSurface == Color.Black
        val containerFill = if (expressive && AppSettings.fullMaterialColors && !amoled) MaterialTheme.colorScheme.surfaceContainerLow else interfaceSurface
        val borderMod = if (expressive) Modifier.border(
            0.9.dp,
            if (amoled) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.55f),
            shape,
        ) else Modifier
        Column(Modifier.fillMaxWidth().clip(shape).background(containerFill).then(borderMod)) { content() }
        if (footer != null) Text(localizeLabel(footer), fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
    }
}

/** A settings row's name with a small coloured icon in front. */
@Composable
fun SettingLabel(title: String, icon: ImageVector?, color: Long, modifier: Modifier = Modifier, detail: String? = null) {
    val expressive = isM3Expressive()
    val cs = czechUi
    val localizedTitle = remember(title, cs) { localizeLabel(title) }
    val localizedDetail = remember(detail, cs) { detail?.let(::localizeLabel) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) {
            if (expressive) {
                val (bg, tint) = m3IconColors(color)
                Box(Modifier.size(36.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
                }
            } else {
                val fill = settingsIconPlate(color)
                Box(Modifier.size(32.dp).background(fill, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = guidanceInk(fill), modifier = Modifier.size(19.dp))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(localizedTitle, fontSize = KType.callout, fontWeight = FontWeight.Medium, color = primaryText)
            localizedDetail?.let { Text(it, color = secondaryText, fontSize = KType.footnote) }
        }
    }
}

@Composable
private fun ActionRow(title: String, icon: ImageVector, color: Long, detail: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).settingsTarget(title).tap(onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingLabel(title, icon, color, Modifier.weight(1f), detail)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun ToggleRow(title: String, icon: ImageVector?, color: Long, on: Boolean, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, detail: String? = null, set: (Boolean) -> Unit) {
    val expressive = isM3Expressive()
    Row(Modifier.fillMaxWidth().heightIn(min = if (expressive) 56.dp else 52.dp).settingsTarget(title).clickable(enabled = enabled) { set(!on) }.padding(horizontal = 14.dp, vertical = if (expressive) 8.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { leading(); Spacer(Modifier.width(10.dp)); Text(localizeLabel(title), fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f)) }
        else SettingLabel(title, icon, color, Modifier.weight(1f), detail)
        if (expressive) {
            M3ExpressiveSwitch(checked = on, enabled = enabled) { if (enabled) set(it) }
        } else {
            Switch(on, { if (enabled) set(it) }, enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = interfaceAccent, checkedThumbColor = interfaceOnAccent))
        }
    }
}

@Composable
fun <T> PickRow(title: String, icon: ImageVector?, color: Long, value: T, options: List<T>, label: (T) -> String, set: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val expressive = isM3Expressive()
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = if (expressive) 56.dp else 52.dp).settingsTarget(title).tap { open = true }.padding(horizontal = 14.dp, vertical = if (expressive) 8.dp else 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(title, icon, color, Modifier.weight(1f))
            if (expressive) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                ) {
                    Text(
                        localizeLabel(label(value)),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                    )
                }
            } else {
                Text(localizeLabel(label(value)), fontSize = KType.body, color = secondaryText)
                Icon(Icons.Filled.UnfoldMore, null, tint = secondaryText, modifier = Modifier.size(18.dp))
            }
        }
        if (expressive && open) {
            ModalBottomSheet(onDismissRequest = { open = false }, containerColor = interfaceSheet,
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(localizeLabel(title), fontSize = 23.sp, fontWeight = FontWeight.Bold,
                        color = primaryText, modifier = Modifier.padding(start = 8.dp, bottom = 14.dp))
                    options.forEachIndexed { index, option ->
                        val selected = option == value
                        val top = if (index == 0) 24.dp else 6.dp
                        val bottom = if (index == options.lastIndex) 24.dp else 6.dp
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
                            .background(if (selected) interfaceTonal else MaterialTheme.colorScheme.surfaceContainerHigh)
                            .selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { open = false; set(option) })
                            .heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(localizeLabel(label(option)), fontSize = 16.sp, modifier = Modifier.weight(1f),
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) interfaceAccentText else primaryText)
                            if (selected) Icon(Icons.Filled.Check, null, tint = interfaceAccentText)
                        }
                    }
                }
            }
        } else if (!expressive) DropdownMenu(open, { open = false }, Modifier.align(Alignment.CenterEnd)) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(localizeLabel(label(o))) }, trailingIcon = { if (o == value) Icon(Icons.Filled.Check, null) }, onClick = { set(o); open = false })
            }
        }
    }
}

@Composable
internal fun ResetSettingsButton(title: String, reset: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirming = true }, Modifier.padding(horizontal = 6.dp)) { Text(title) }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(title) },
        text = { Text(kt("This restores the defaults shown in this section.", "Tato nastavení se vrátí na výchozí hodnoty.")) },
        confirmButton = { Button({ reset(); confirming = false }) { Text(kt("Reset", "Obnovit")) } },
        dismissButton = { TextButton({ confirming = false }) { Text(localizeLabel("Cancel")) } },
    )
}

@Composable
internal fun RowDivider() {
    if (isM3Expressive()) {
        HorizontalDivider(
            Modifier.padding(start = 62.dp, end = 14.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        )
    } else {
        HorizontalDivider(Modifier.padding(start = 55.dp))
    }
}

@Composable
private fun CameraSettings() {
    val s = AppSettings
    SettingsGroup("Warnings") {
        ToggleRow("Say when a speed camera is ahead", Icons.Filled.RecordVoiceOver, 0xDC2626, s.cameraWarnings) { s.cameraWarnings = it }
        RowDivider()
        ToggleRow("Say when I'm over the speed limit", Icons.Filled.Speed, 0xEA580C, s.speedingAlert) { s.speedingAlert = it }
    }
    SettingsGroup("Show on the map and route", "Camera locations come from OpenStreetMap, and speed cameras from Waze's map too while Road alerts are on. General surveillance cameras are not necessarily plate readers and are shown only on the map. Some countries, like France and Germany, don't allow warnings of speed cameras, so check before you turn the voice on there.") {
        ToggleRow(kt("Show speed cameras during guidance", "Radary při navigaci"), Icons.Filled.Navigation, 0xDC2626,
            s.speedCameras) { s.speedCameras = it }
        RowDivider()
        ToggleRow(kt("Show plate cameras during guidance", "Kamery SPZ při navigaci"), Icons.Filled.Pin, 0x6B7280,
            s.plateCameras) { s.plateCameras = it }
        RowDivider()
        ToggleRow(kt("Speed cameras only while navigating", "Radary jen při navigaci"), Icons.Filled.Route, 0xDC2626,
            s.speedCamerasOnlyWhileNavigating) {
            s.speedCamerasOnlyWhileNavigating = it
            if (it) s.speedCameras = true
        }
        RowDivider()
        ToggleRow(kt("Speed cameras when browsing", "Radary při prohlížení mapy"), Icons.Filled.PhotoCamera, 0xDC2626,
            s.showBrowsingSpeedCameras, enabled = !s.speedCamerasOnlyWhileNavigating) { s.mapSpeedCameras = it }
        RowDivider()
        ToggleRow("Surveillance cameras", Icons.Filled.Videocam, 0x16A34A, s.surveillanceCameras) { s.surveillanceCameras = it }
        RowDivider()
        ToggleRow("License plate cameras", Icons.Filled.Pin, 0x6B7280, s.mapPlateCameras) { s.mapPlateCameras = it }
    }
}

/** Settings › Live cameras: the camera dots on the map, which kinds, and the row on a route. */
@Composable
private fun LiveCamSettings() {
    val s = AppSettings
    SettingsGroup(footer = "See the latest photo from traffic cameras and webcams: tap a camera on the map, or look at the ones on your route before you go. Never shown while you're driving.") {
        ToggleRow("Live cameras", Icons.Filled.Videocam, 0x0284C7, s.liveCams) { s.liveCams = it }
    }
    if (s.liveCams) {
        SettingsGroup("Show", if (WindyKey.present)
            "Road cameras: National Highways, Transport for London, Traffic Scotland, Traffic Wales and TrafficWatch NI, listed by OpenHighways. Webcams: Windy.com, worldwide."
        else "Road cameras: National Highways, Transport for London, Traffic Scotland, Traffic Wales and TrafficWatch NI, listed by OpenHighways. Scenic webcams aren't set up in this version of Kite yet.") {
            ToggleRow(kt("Live cameras on the map", "Živé kamery na mapě"), Icons.Filled.LiveTv, 0x0284C7,
                s.mapLiveCameras) { s.mapLiveCameras = it }
            RowDivider()
            ToggleRow("Road cameras (UK)", Icons.Filled.DirectionsCar, 0x0284C7, s.liveRoadCams) { s.liveRoadCams = it }
            RowDivider()
            ToggleRow("Scenic webcams", Icons.Filled.Landscape, 0x7C3AED, s.liveWebcams && WindyKey.present, enabled = WindyKey.present) { s.liveWebcams = it }
            RowDivider()
            ToggleRow("Cameras on your route", Icons.Filled.Directions, 0x0F766E, s.liveCamsOnRoute) { s.liveCamsOnRoute = it }
        }
        LiveCamStore.status?.let { st ->
            SettingsGroup {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(localizeLabel("Camera list"), fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
                    Text(st, fontSize = KType.body, color = secondaryText)
                }
            }
        }
    }
}

@Composable
internal fun MapSettingLink(
    title: String,
    icon: ImageVector,
    tint: Long,
    detail: String? = null,
    showChevron: Boolean = true,
    open: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .settingsTarget(title)
            .tap(open)
            .padding(horizontal = 14.dp, vertical = if (detail != null) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingLabel(title, icon, tint, Modifier.weight(1f), detail = detail)
        if (showChevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
    }
}

@Composable
private fun TransitSettings() {
    val context = LocalContext.current
    val settings = AppSettings
    var editWalkingAhead by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(
        header = kt("Transit data source", "Zdroj dat MHD"),
        footer = kt(
            "Smart combines Czech services from Oběhy.cz with additional connections from Transitous. Abroad it uses Transitous.",
            "V Česku chytrý režim doplní spoje z Oběhů o chybějící spojení z Transitous. V zahraničí používá Transitous.",
        ),
    ) {
        for (source in listOf(CzechTransitSource.BOTH, CzechTransitSource.OBEHY, CzechTransitSource.TRANSITOUS)) {
            val active = source == settings.czechTransitSource
            Row(Modifier.fillMaxWidth().tap { settings.czechTransitSource = source }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(if (source == CzechTransitSource.BOTH) Icons.Filled.AutoAwesome else Icons.Filled.DirectionsTransit,
                    null, Modifier.size(36.dp).clip(CircleShape).background(if (active) interfaceTonal else interfaceChip).padding(8.dp),
                    tint = if (active) interfaceAccentText else secondaryText)
                Column(Modifier.weight(1f)) {
                    Text(when (source) {
                        CzechTransitSource.BOTH -> kt("Smart", "Chytrý výběr")
                        CzechTransitSource.OBEHY -> "Oběhy.cz"
                        CzechTransitSource.TRANSITOUS -> "Transitous"
                    }, color = primaryText, fontWeight = FontWeight.SemiBold)
                    if (source == CzechTransitSource.BOTH) Text("Oběhy.cz + Transitous", fontSize = KType.caption, color = secondaryText)
                }
                RadioButton(active, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = interfaceAccent))
            }
        }
        RowDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                kt("Live refresh interval", "Interval obnovy živých poloh"),
                fontSize = 14.sp, fontWeight = FontWeight.Medium, color = primaryText,
            )
            Segmented(listOf(3, 5, 10, 20), settings.obehyRefreshSeconds, { "$it s" }) {
                settings.obehyRefreshSeconds = it
            }
        }
    }
    SettingsGroup(
        header = kt("Transit guidance", "Veřejná doprava"),
        footer = kt(
            "Alerts before your stop, nearby departure boards and automatic walking pace adaptation.",
            "Hlídač výstupní zastávky, rychlé odjezdy v okolí a automatické přizpůsobení tempa chůze.",
        ),
    ) {
        ToggleRow(
            kt("Nearby departures", "Odjezdy z okolí"),
            Icons.Filled.DirectionsTransit,
            0x6750A4,
            settings.nearbyDeparturesButton,
            detail = kt("Quick button on the map for nearby stops and lines.", "Rychlé tlačítko na mapě pro zastávky a linky v okolí."),
        ) { settings.nearbyDeparturesButton = it }
        RowDivider()
        ToggleRow(
            kt("Notify before my stop", "Hlídač výstupní zastávky"),
            Icons.Filled.NotificationsActive,
            0x126782,
            settings.transitExitAlerts,
            detail = kt("Reminds you shortly before you need to get off.", "Upozorní s předstihem před cílovou nebo přestupní zastávkou."),
        ) { settings.transitExitAlerts = it }
        RowDivider()
        ToggleRow(
            kt("Station photos", "Fotky zastávek"),
            Icons.Filled.PhotoCamera,
            0x2563EB,
            settings.stationPhotos,
            detail = kt("Show Wikimedia Commons photos of stops, platforms and entrances.", "Zobrazí fotky zastávek, nástupišť a podchodů z Wikimedia Commons."),
        ) { settings.stationPhotos = it }
        RowDivider()
        ToggleRow(
            kt("Learn my walking pace", "Učit se moje tempo chůze"),
            Icons.AutoMirrored.Filled.DirectionsWalk,
            0x0F766E,
            settings.learnTransitWalkingPace,
            detail = kt("Refines transfer feasibility from your real walking speed.", "Zpřesňuje výpočet přestupů podle vaší skutečné rychlosti chůze."),
        ) { settings.learnTransitWalkingPace = it }
        settings.learnedWalkingPace?.let { pace ->
            RowDivider()
            TextButton({ settings.transitWalkingPace = 0.0 }, Modifier.padding(horizontal = 10.dp)) {
                Text(kt("Reset walking pace", "Obnovit tempo chůze") + " (${String.format(AppSettings.language.locale, "%.1f", pace * 3.6)} km/h)")
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 31 && !TransitReminders.canScheduleExactly(context)) {
            RowDivider()
            TextButton({
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    android.net.Uri.parse("package:${context.packageName}")))
            }, Modifier.padding(horizontal = 10.dp)) { Text(localizeLabel("Allow on-time departure reminders")) }
        }
    }
    SettingsGroup(header = kt("Walking navigation", "Pěší navigace")) {
        MapSettingLink(
            kt("Walking side panel", "Boční panel při chůzi"),
            Icons.Filled.Tune,
            0x126782,
            detail = kt("Crossings, traffic lights and hazards while walking", "Přechody, semafory a hlášení během pěší chůze"),
        ) { editWalkingAhead = true }
    }
    if (editWalkingAhead) TripSheet(kt("Walking side panel", "Boční panel při chůzi"), kt("Done", "Hotovo"), { editWalkingAhead = false }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
            SettingsGroup(footer = kt("Also applies while walking to or between transit stops.", "Platí také při chůzi na zastávku nebo mezi přestupy.")) {
                ToggleRow(kt("Show side panel", "Zobrazit boční panel"), Icons.AutoMirrored.Filled.DirectionsWalk, 0x126782, settings.walkingAhead) { settings.walkingAhead = it }
                RowDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingLabel(kt("Panel side", "Strana panelu"), Icons.Filled.SwapHoriz, 0x126782)
                    SettingChoiceCards(
                        options = listOf(
                            ChoiceOption(false, kt("Left", "Vlevo"), Icons.AutoMirrored.Filled.KeyboardArrowLeft),
                            ChoiceOption(true, kt("Right", "Vpravo"), Icons.AutoMirrored.Filled.KeyboardArrowRight),
                        ),
                        selected = settings.walkingAheadRight,
                        onSelect = { settings.walkingAheadRight = it },
                    )
                }
                RowDivider()
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingLabel(kt("Look ahead", "Dohled dopředu"), Icons.Filled.RemoveRedEye, 0x126782)
                    SettingChoiceCards(
                        options = listOf(300, 600, 1000).map { range ->
                            ChoiceOption(range, Fmt.distance(range.toDouble()), Icons.Filled.RemoveRedEye)
                        },
                        selected = settings.walkingAheadRange,
                        onSelect = { settings.walkingAheadRange = it },
                    )
                }
            }
            SettingsGroup(header = kt("Events", "Události na trase")) {
                ToggleRow("Pedestrian crossings", Icons.AutoMirrored.Filled.DirectionsWalk, 0x126782, settings.walkingCrossings) { settings.walkingCrossings = it }
                RowDivider()
                ToggleRow("Traffic lights", Icons.Filled.Traffic, 0x1D4ED8, settings.walkingSignals) { settings.walkingSignals = it }
                RowDivider()
                ToggleRow("Stop signs", Icons.Filled.StopCircle, 0xB91C1C, settings.walkingStops) { settings.walkingStops = it }
                RowDivider()
                ToggleRow("Railway crossings", Icons.Filled.Train, 0x92400E, settings.walkingRail) { settings.walkingRail = it }
                RowDivider()
                ToggleRow("Waze reports", Icons.Filled.Warning, 0x0F766E, settings.walkingWaze) { settings.walkingWaze = it }
                RowDivider()
                ToggleRow("Speed cameras", Icons.Filled.PhotoCamera, 0x6D4EB0, settings.walkingCameras) { settings.walkingCameras = it }
            }
        }
    }
}

@Composable
private fun RouteEngineSettings() {
    val s = AppSettings
    val engines = RouteEngine.entries.filter { !s.noGoogle || it != RouteEngine.GOOGLE }
    var editingValhalla by remember { mutableStateOf(false) }
    var editingDatex by remember { mutableStateOf(false) }
    SettingsGroup(header = "Route providers", searchAnchor = "Route providers",
        footer = kt("Automatic driving tries a configured Mapbox first, then Google if enabled, then OpenStreetMap. Valhalla uses OpenStreetMap with turn-by-turn lanes and avoidance.",
            "Automatický výběr pro auto zkouší nastavený Mapbox, potom povolené Mapy Google a OpenStreetMap. Valhalla využívá OpenStreetMap s plnou navigací a objížděním.")) {
        PickRow("Driving", Icons.Filled.DirectionsCar, 0x0F766E, s.driveEngine, engines, { it.label }) { s.driveEngine = it }
        RowDivider()
        PickRow("Walking", Icons.AutoMirrored.Filled.DirectionsWalk, 0x0F766E, s.walkEngine, engines, { it.label }) { s.walkEngine = it }
        RowDivider()
        PickRow("Cycling", Icons.Filled.DirectionsBike, 0x0F766E, s.bikeEngine, engines, { it.label }) { s.bikeEngine = it }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).settingsTarget("Valhalla server URL").tap { editingValhalla = true }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingLabel(
                kt("Valhalla server URL", "URL serveru Valhalla"),
                Icons.Filled.Dns,
                0x0F766E,
                Modifier.weight(1f),
                detail = s.valhallaUrl.ifBlank { Valhalla.DEFAULT_BASE_URL },
            )
            Text(localizeLabel("Edit"), color = secondaryText)
        }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).settingsTarget("DATEX II feed URL").tap { editingDatex = true }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingLabel(
                kt("DATEX II traffic feed URL", "URL DATEX II dopravního feedu"),
                Icons.Filled.Traffic,
                0xAD362C,
                Modifier.weight(1f),
                detail = s.datexUrl.ifBlank { kt("Default (NDIC / DopravniInfo.cz)", "Výchozí (NDIC / DopravniInfo.cz)") },
            )
            Text(localizeLabel("Edit"), color = secondaryText)
        }
    }
    if (editingValhalla) {
        ValhallaUrlDialog(
            current = s.valhallaUrl,
            onSave = { s.valhallaUrl = it; editingValhalla = false },
            onDismiss = { editingValhalla = false },
        )
    }
    if (editingDatex) {
        DatexUrlDialog(
            current = s.datexUrl,
            onSave = { s.datexUrl = it; editingDatex = false },
            onDismiss = { editingDatex = false },
        )
    }
}

@Composable
private fun ValhallaUrlDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf(current) }
    val trimmed = url.trim().trimEnd('/')
    val valid = trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(kt("Valhalla server URL", "URL serveru Valhalla")) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(kt("Base URL", "Základní URL")) },
                placeholder = { Text(Valhalla.DEFAULT_BASE_URL) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = !valid,
                supportingText = {
                    Text(
                        kt(
                            "Leave blank for default (${Valhalla.DEFAULT_BASE_URL}).",
                            "Ponechte prázdné pro výchozí instanci (${Valhalla.DEFAULT_BASE_URL}).",
                        ),
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(trimmed) }, enabled = valid) { Text(localizeLabel("Save")) }
        },
        dismissButton = {
            Row {
                if (current.isNotBlank()) {
                    TextButton(onClick = { onSave("") }) { Text(kt("Reset", "Výchozí")) }
                }
                TextButton(onClick = onDismiss) { Text(localizeLabel("Cancel")) }
            }
        },
    )
}

@Composable
private fun DatexUrlDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf(current) }
    val trimmed = url.trim()
    val valid = trimmed.isEmpty() || trimmed.startsWith("http://") || trimmed.startsWith("https://")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(kt("DATEX II traffic feed URL", "URL DATEX II dopravního feedu")) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(kt("DATEX II XML / GeoJSON URL", "DATEX II XML / GeoJSON URL")) },
                placeholder = { Text(DatexTraffic.DEFAULT_URL) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = !valid,
                supportingText = {
                    Text(
                        kt(
                            "Leave blank for public Czech NDIC / DopravniInfo.cz feed.",
                            "Ponechte prázdné pro veřejný český feed NDIC / DopravniInfo.cz.",
                        ),
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(trimmed) }, enabled = valid) { Text(localizeLabel("Save")) }
        },
        dismissButton = {
            Row {
                if (current.isNotBlank()) {
                    TextButton(onClick = { onSave("") }) { Text(kt("Reset", "Výchozí")) }
                }
                TextButton(onClick = onDismiss) { Text(localizeLabel("Cancel")) }
            }
        },
    )
}

@Composable
private fun RoutePlanningSettings(openProviders: () -> Unit, openPreRouteStudio: () -> Unit = {}) {
    val s = AppSettings
    SettingsGroup(header = kt("Vehicle & Vignettes", "Vozidlo a dálniční známky")) {
        PickRow(
            kt("Vehicle profile", "Profil vozidla"),
            Icons.Filled.DirectionsCar,
            0x0F766E,
            s.vehicleProfile,
            VehicleProfile.entries,
            { kt(it.en, it.cs) },
        ) { s.vehicleProfile = it }
        RowDivider()
        ToggleRow(
            kt("Auto tolls by country vignette", "Automaticky podle dálniční známky"),
            Icons.Filled.Public,
            0x2563EB,
            s.autoCountryVignette,
            detail = kt(
                "Automatically avoid tolls in countries without your vignette (motorcycles free in CZ/SK).",
                "Automaticky se vyhne mýtu ve státech bez vaší známky (motorky v ČR/SR zdarma).",
            ),
        ) { s.autoCountryVignette = it }
        if (s.autoCountryVignette) {
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(kt("Owned vignettes / toll passes", "Platné dálniční známky / mýto"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                VignetteCountryPicker(
                    owned = s.ownedVignettes,
                    onToggle = { code ->
                        s.ownedVignettes = if (code in s.ownedVignettes) s.ownedVignettes - code else s.ownedVignettes + code
                    },
                    onAdd = { code -> s.ownedVignettes = s.ownedVignettes + code },
                )
            }
        }
    }
    SettingsGroup(header = kt("Route preferences", "Preference trasy")) {
        Column(Modifier.fillMaxWidth().settingsTarget("Default travel mode").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Default travel mode", "Výchozí způsob dopravy"), Icons.Filled.DirectionsCar, 0x2563EB)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(TravelMode.DRIVE, localizeLabel(TravelMode.DRIVE.label), Icons.Filled.DirectionsCar),
                    ChoiceOption(TravelMode.BIKE, localizeLabel(TravelMode.BIKE.label), Icons.Filled.DirectionsBike),
                    ChoiceOption(TravelMode.WALK, localizeLabel(TravelMode.WALK.label), Icons.AutoMirrored.Filled.DirectionsWalk),
                ),
                selected = s.defaultMode,
                onSelect = { s.defaultMode = it },
            )
        }
        RowDivider()
        ToggleRow("Avoid tolls", Icons.Filled.Toll, 0xF59E0B, s.avoidTolls,
            detail = kt("Skips toll roads and vignettes everywhere.", "Vyhne se všem placeným úsekům a mýtu.")) { s.avoidTolls = it }
        RowDivider()
        ToggleRow("Avoid highways", Icons.Filled.AddRoad, 0x1D4ED8, s.avoidHighways,
            detail = kt("Prefers regular roads over motorways.", "Upřednostní okresní silnice před dálnicemi.")) { s.avoidHighways = it }
        RowDivider()
        ToggleRow("My car meets clean air zone rules", Icons.Filled.Eco, 0x16A34A, s.cleanCar,
            detail = kt("Allows routes through low-emission city zones.", "Povolí průjezd nízkoemisními zónami ve městech.")) { s.cleanCar = it }
        RowDivider()
        ToggleRow(kt("Automatic smart entrance", "Automatický chytrý vjezd"), Icons.Filled.LocalParking, 0x2563EB, s.autoSmartEntrance,
            detail = kt(
                "Automatically search for customer parking or building entrances when planning routes (slower).",
                "Automaticky hledat vjezd na parkoviště nebo vchod do budovy při plánování trasy (pomalejší načítání).",
            )) { s.autoSmartEntrance = it }
    }
    SettingsGroup(header = kt("Pre-route card & preview", "Karta před trasou a náhled")) {
        MapSettingLink(
            kt("Pre-route card studio", "Studio karty před trasou"),
            Icons.Filled.ViewAgenda,
            0x16A34A,
            detail = kt("5 styles, live preview, metrics & card sections", "5 stylů, živý náhled, údaje a sekce karty"),
            open = openPreRouteStudio,
        )
        RowDivider()
        ToggleRow(kt("Offer a route without tolls", "Nabízet trasu bez mýta"), Icons.Filled.Toll, 0x0F766E,
            s.offerTollFreeRoute,
            detail = kt("Shows a toll-free alternative alongside paid routes.", "Zobrazí bezplatnou alternativu vedle zpoplatněné trasy.")) { s.offerTollFreeRoute = it }
        RowDivider()
        ToggleRow("Prepare profile when guidance starts", Icons.Filled.Terrain, 0x0F766E, s.preloadRouteProfile,
            detail = kt("Preloads elevation changes before turning.", "Předem stáhne výškový profil stoupání a klesání.")) { s.preloadRouteProfile = it }
    }
    SettingsGroup {
        MapSettingLink(
            kt("Route providers", "Poskytovatelé tras"),
            Icons.Filled.Storage,
            0x526780,
            detail = kt("Configure engine priority for car, bike and foot", "Výběr výpočetního enginu pro auto, kolo a pěšky"),
            open = openProviders,
        )
    }
}

@Composable
private fun M3AppearanceCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val shape = RoundedCornerShape(24.dp)
    val fill = if (amoled) Color.Black else MaterialTheme.colorScheme.surfaceContainerLow
    val border = if (amoled) Color.White.copy(alpha = 0.22f)
    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.40f else 0.52f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .border(0.9.dp, border, shape),
        content = content,
    )
}

@Composable
private fun M3AppearanceCardStack(openFonts: () -> Unit) {
    val s = AppSettings
    val dark = LocalDark.current
    val haptic = LocalHapticFeedback.current
    var pickingCustomAccent by remember { mutableStateOf(false) }

    val seedPresets = remember {
        listOf(
            "#3B82F6" to "Cobalt",
            "#22C55E" to "Emerald",
            "#F97316" to "Sunset",
            "#84CC16" to "Moss",
            "#EAB308" to "Amber",
            "#06B6D4" to "Ocean",
            "#EC4899" to "Rose",
            "#8B5CF6" to "Violet",
        )
    }

    if (pickingCustomAccent) {
        val currentHex = s.mapUiAccent?.takeIf { MapPalette.isColor(it) } ?: "#3B82F6"
        MapColorPicker(
            title = kt("Custom accent color", "Vlastní akcentní barva"),
            initial = currentHex,
            swatches = seedPresets.associate { (hex, name) -> name to hex },
            close = { pickingCustomAccent = false },
            reset = {
                s.mapUiAccent = null
                pickingCustomAccent = false
            },
            save = { hex ->
                s.mapUiAccent = hex
                s.fullMaterialColors = true
                pickingCustomAccent = false
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Theme mode segmented pill + Pure black toggle + Interface design switcher
        M3AppearanceCard(Modifier.settingsTarget(stringResource(R.string.app_theme))) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val effectiveTheme = when (s.theme) {
                    ThemeMode.LIGHT -> ThemeMode.LIGHT
                    ThemeMode.DARK, ThemeMode.BLACK -> ThemeMode.DARK
                    else -> ThemeMode.SYSTEM
                }
                M3SegmentedPill(
                    options = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK),
                    selected = effectiveTheme,
                    label = { mode ->
                        when (mode) {
                            ThemeMode.SYSTEM -> kt("System", "Systém")
                            ThemeMode.LIGHT -> kt("Light", "Světlý")
                            else -> kt("Dark", "Tmavý")
                        }
                    },
                    onSelect = { picked ->
                        s.theme = picked
                        KiteDebugRecorder.record("M3", "theme_mode", picked.name)
                    },
                )
                HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val next = !(s.amoledDark || s.theme == ThemeMode.BLACK)
                            s.amoledDark = next
                            if (!next && s.theme == ThemeMode.BLACK) s.theme = ThemeMode.DARK
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        kt("Use pure black dark theme", "Čistě černý tmavý motiv"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    M3ExpressiveSwitch(
                        checked = s.amoledDark || s.theme == ThemeMode.BLACK,
                        onCheckedChange = { next ->
                            s.amoledDark = next
                            if (!next && s.theme == ThemeMode.BLACK) s.theme = ThemeMode.DARK
                        },
                    )
                }
                HorizontalDivider(color = secondaryText.copy(alpha = 0.12f))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        kt("Interface style", "Styl rozhraní"),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondaryText,
                    )
                    Spacer(Modifier.weight(1f))
                    val classicActive = s.interfacePalette == InterfacePalette.KITE
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        listOf(
                            InterfacePalette.EXPRESSIVE to "Material 3",
                            InterfacePalette.KITE to "Kite Classic",
                        ).forEach { (style, label) ->
                            val selected = if (style == InterfacePalette.KITE) classicActive else !classicActive
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        s.setOverallAppearance(style)
                                    }
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else secondaryText,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Palette card: Variant chips + Dynamic/Seed tri-color circles + Preview · Material You
        M3AppearanceCard(Modifier.settingsTarget("Palette")) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    kt("Palette", "Paleta"),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryText,
                )

                // Palette style chips (Tonal spot, Neutral, Vibrant, Expressive, Monochrome)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    M3PaletteVariant.entries.forEach { variant ->
                        val selected = s.m3PaletteVariant == variant
                        val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer
                        else Color.Transparent
                        val borderCol = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    s.m3PaletteVariant = variant
                                    KiteDebugRecorder.record("M3", "palette_variant", variant.name)
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                variant.label,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else secondaryText,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Circular tri-color seed swatches + Dynamic wallpaper + Custom picker
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Dynamic wallpaper swatch
                    val dynamicSelected = s.mapUiAccent == null
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (dynamicSelected) 2.5.dp else 1.2.dp,
                                color = if (dynamicSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                shape = CircleShape,
                            )
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                s.mapUiAccent = null
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Palette,
                            contentDescription = kt("Dynamic wallpaper", "Dynamické barvy tapety"),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    // Curated tri-color seed circles
                    seedPresets.forEach { (hex, _) ->
                        val seedColor = remember(hex) { Color(android.graphics.Color.parseColor(hex)) }
                        val (topCol, leftCol, rightCol) = remember(hex, s.m3PaletteVariant, dark) {
                            previewSeedTriad(seedColor, s.m3PaletteVariant, dark)
                        }
                        val isSelected = s.mapUiAccent != null &&
                            s.mapUiAccent.equals(hex, ignoreCase = true)
                        Box(
                            Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.2.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    shape = CircleShape,
                                )
                                .padding(4.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    s.mapUiAccent = hex
                                    s.fullMaterialColors = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                drawArc(
                                    color = topCol,
                                    startAngle = 180f,
                                    sweepAngle = 180f,
                                    useCenter = true,
                                )
                                drawArc(
                                    color = leftCol,
                                    startAngle = 90f,
                                    sweepAngle = 90f,
                                    useCenter = true,
                                )
                                drawArc(
                                    color = rightCol,
                                    startAngle = 0f,
                                    sweepAngle = 90f,
                                    useCenter = true,
                                )
                            }
                            if (isSelected) {
                                Box(
                                    Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Filled.Check,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }

                    // + Custom swatch
                    val customOther = s.mapUiAccent != null &&
                        seedPresets.none { it.first.equals(s.mapUiAccent, ignoreCase = true) }
                    Box(
                        Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (customOther) 2.5.dp else 1.2.dp,
                                color = if (customOther) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                shape = CircleShape,
                            )
                            .padding(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                pickingCustomAccent = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = kt("Custom color", "Vlastní barva"),
                            tint = primaryText,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                // Preview · Material You
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        kt("Preview · Material You", "Náhled · Material You"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondaryText,
                    )
                    val cs = MaterialTheme.colorScheme
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(
                            Triple("primary", cs.primary, cs.onPrimary),
                            Triple("secondary", cs.secondary, cs.onSecondary),
                            Triple("tertiary", cs.tertiary, cs.onTertiary),
                        ).forEach { (label, bg, fg) ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(bg)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(label, fontSize = 11.5.sp, color = fg.copy(alpha = 0.82f), maxLines = 1)
                                Text("Aa", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = fg)
                            }
                        }
                    }

                    // 6-step surface ramp (lowest · surface · low · base · high · highest)
                    val rampShape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(rampShape)
                            .border(0.8.dp, cs.outlineVariant.copy(alpha = 0.45f), rampShape),
                    ) {
                        listOf(
                            "lowest" to cs.surfaceContainerLowest,
                            "surface" to cs.surface,
                            "low" to cs.surfaceContainerLow,
                            "base" to cs.surfaceContainer,
                            "high" to cs.surfaceContainerHigh,
                            "highest" to cs.surfaceContainerHighest,
                        ).forEach { (name, col) ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .background(col)
                                    .padding(vertical = 10.dp, horizontal = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    name,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface.copy(alpha = 0.84f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Surface shading slider card
        M3AppearanceCard(Modifier.settingsTarget("Surface shading")) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        kt("Surface shading", "Tónování ploch"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${s.surfaceShadingPercent}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = interfaceAccentText,
                    )
                }
                M3ExpressiveSlider(
                    value = s.surfaceShadingPercent.toFloat(),
                    valueRange = 0f..100f,
                    steps = 19,
                    onValueChange = { s.surfaceShadingPercent = it.roundToInt() },
                )
            }
        }

        // 4. UI scale slider card
        M3AppearanceCard(Modifier.settingsTarget("UI scale")) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        kt("UI scale", "Měřítko rozhraní"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${s.uiScalePercent}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = interfaceAccentText,
                    )
                }
                M3ExpressiveSlider(
                    value = s.uiScalePercent.toFloat(),
                    valueRange = 85f..115f,
                    steps = 5,
                    onValueChange = { s.uiScalePercent = it.roundToInt() },
                )
            }
        }

        // 5. Gradient background toggle card
        M3AppearanceCard(Modifier.settingsTarget("Gradient background")) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        s.gradientBackground = !s.gradientBackground
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        kt("Gradient background", "Jemný barevný přechod pozadí"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                    )
                    Text(
                        kt("Show a subtle accent gradient behind the app", "Zobrazí jemný akcentní přechod na pozadí aplikace"),
                        fontSize = 12.5.sp,
                        color = secondaryText,
                    )
                }
                M3ExpressiveSwitch(
                    checked = s.gradientBackground,
                    onCheckedChange = { s.gradientBackground = it },
                )
            }
        }

        // 6. Progressive blur toggle card
        M3AppearanceCard(Modifier.settingsTarget("Progressive blur")) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        s.progressiveBlur = !s.progressiveBlur
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    Icons.Filled.BlurOn,
                    contentDescription = null,
                    tint = primaryText,
                    modifier = Modifier.size(22.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        kt("Progressive blur", "Progresivní rozmazání"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                    )
                    Text(
                        kt("Frosted glass blur effect at places", "Jemný efekt mléčného skla u lišt a okrajů"),
                        fontSize = 12.5.sp,
                        color = secondaryText,
                    )
                }
                M3ExpressiveSwitch(
                    checked = s.progressiveBlur,
                    onCheckedChange = { s.progressiveBlur = it },
                )
            }
        }

        // 7. Font in use navigation card -> dedicated Fonts sub-page
        M3AppearanceCard(Modifier.settingsTarget("Font in use")) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        openFonts()
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "A",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontFamily = fontFamilyFor(s.appFont),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        kt("Font in use", "Použité písmo"),
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                    )
                    Text(
                        s.appFont.displayName,
                        fontSize = 12.5.sp,
                        color = secondaryText,
                    )
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = secondaryText,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Reset appearance button
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = { s.resetAppearance() }) {
                Text(
                    kt("Reset appearance", "Obnovit výchozí vzhled"),
                    fontSize = 13.5.sp,
                    color = interfaceAccentText,
                )
            }
        }
    }
}

@Composable
private fun FontSettingsPage() {
    val s = AppSettings
    val haptic = LocalHapticFeedback.current
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            kt(
                "Pick the typeface used across maps, navigation cards and settings.",
                "Vyber písmo pro mapu, navigační karty i celé nastavení.",
            ),
            fontSize = 13.5.sp,
            color = secondaryText,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
        AppFont.entries.forEach { font ->
            val selected = s.appFont == font
            val family = remember(font) { fontFamilyFor(font) }
            val shape = RoundedCornerShape(22.dp)
            val fill = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
            else MaterialTheme.colorScheme.surfaceContainerLow
            val borderCol = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(fill)
                    .border(if (selected) 1.5.dp else 0.9.dp, borderCol, shape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        s.appFont = font
                        KiteDebugRecorder.record("M3", "font_select", font.name)
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Aa",
                        fontFamily = family,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else primaryText,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        font.displayName,
                        fontFamily = family,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else primaryText,
                    )
                    Text(
                        kt("Prague · 42 km · 14:25 · Turn right", "Praha · 42 km · 14:25 · Odbočte vpravo"),
                        fontFamily = family,
                        fontSize = 13.sp,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.80f) else secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (selected) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSettings(
    openGuidanceStyle: () -> Unit = {},
    openPlaceCardStudio: () -> Unit = {},
    openRoadAhead: () -> Unit = {},
    openControls: () -> Unit = {},
    openRouteCard: () -> Unit = {},
    openFonts: () -> Unit = {},
) {
    val s = AppSettings
    val context = LocalContext.current
    var showPipStudio by rememberSaveable { mutableStateOf(false) }
    if (showPipStudio) PipStudio { showPipStudio = false }
    if (isM3Expressive()) {
        M3AppearanceCardStack(openFonts = openFonts)
    } else {
        SettingsGroup(
            header = stringResource(R.string.appearance),
            footer = kt(
                "Choose dark mode, UI style, typography and colors. Custom accent colors apply across the entire app.",
                "Zvol si tmavý režim, styl rozhraní, písmo a barvy. Vlastní akcentní barva se projeví v celé aplikaci.",
            ),
        ) {
            Column(Modifier.fillMaxWidth().settingsTarget(stringResource(R.string.app_theme)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingLabel(stringResource(R.string.app_theme), Icons.Filled.Contrast, 0x334155)
                SettingChoiceCards(
                    options = listOf(
                        ChoiceOption(ThemeMode.SYSTEM, kt("System", "Podle systému"), Icons.Filled.SettingsBrightness),
                        ChoiceOption(ThemeMode.LIGHT, kt("Light", "Světlý"), Icons.Filled.LightMode),
                        ChoiceOption(ThemeMode.DARK, kt("Dark", "Tmavý"), Icons.Filled.DarkMode),
                        ChoiceOption(ThemeMode.BLACK, kt("Pure black", "Čistě černý"), Icons.Filled.Contrast),
                        ChoiceOption(ThemeMode.SUN, kt("Sun", "Slunce"), Icons.Filled.WbTwilight),
                    ),
                    selected = s.theme,
                    onSelect = { s.theme = it },
                )
            }
            RowDivider()
            ToggleRow("AMOLED black", Icons.Filled.DarkMode, 0x26313A, s.amoledDark,
                detail = kt("Pure black surfaces in dark mode.", "Čistě černé plochy v tmavém režimu.")) { s.amoledDark = it }
            RowDivider()
            MapSettingLink(
                kt("Font in use", "Použité písmo"),
                Icons.Filled.FontDownload,
                0x0F766E,
                detail = s.appFont.displayName,
                open = openFonts,
            )
            RowDivider()
            MapInterfaceColors()
            ResetSettingsButton(kt("Reset appearance", "Obnovit výchozí vzhled")) { s.resetAppearance() }
        }
    }
    SettingsGroup(
        header = kt("Settings", "Nastavení"),
        footer = kt(
            "Customize how Settings looks and behaves, including Simple vs Advanced mode.",
            "Uprav si vzhled a chování obrazovky Nastavení včetně jednoduchého a pokročilého režimu.",
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Settings mode", "Režim nastavení"), Icons.Filled.Tune, 0x2563EB)
            Segmented(
                options = listOf(true, false),
                value = s.simpleMode,
                label = { isSimple -> if (isSimple) kt("Simple", "Jednoduché") else kt("Advanced", "Pokročilé") },
            ) {
                s.simpleMode = it
                KiteDebugRecorder.record("M3", "settings_mode_switch", if (it) "simple" else "advanced")
            }
        }
        RowDivider()
        PickRow("Settings icon colors", Icons.Filled.ColorLens, 0x6D4EB0, s.settingsIconColors,
            SettingsIconColors.entries, { it.label }) { s.settingsIconColors = it }
        if (isM3Expressive()) {
            RowDivider()
            ToggleRow(kt("Expand settings groups", "Rozbalovat skupiny nastavení"),
                Icons.Filled.UnfoldMore, 0x2563EB, s.expandSettingsGroups,
                detail = kt("Remember individual groups when going back.", "Při návratu zůstanou otevřené jen skupiny, které sis vybral.")) {
                s.expandSettingsGroups = it
            }
        }
        RowDivider()
        ToggleRow(
            kt("Reduced motion", "Omezit animace"),
            Icons.Filled.Animation,
            0x6366F1,
            s.reducedMotion,
            detail = kt("Uses simpler, faster transitions across screens.", "Použije jednodušší a rychlejší přechody obrazovek."),
        ) { s.reducedMotion = it }
        RowDivider()
        ToggleRow(
            kt("Show Planning tab", "Zobrazit záložku Plánování"),
            Icons.Filled.Route,
            0x16A34A,
            s.showPlanningTab,
            detail = kt("Shows Planning in the bottom navigation bar.", "Zobrazí záložku Plánování ve spodní liště."),
        ) { s.showPlanningTab = it }
        RowDivider()
        PickRow(
            kt("Map button icon colors", "Barvy ikon na mapě"),
            Icons.Filled.Tune,
            0x2563EB,
            s.mapControlIconStyle,
            MapControlIconStyle.entries,
            { it.label },
        ) { s.mapControlIconStyle = it }
        RowDivider()
        PickRow(
            kt("Map button icon set", "Sada ikon na mapě"),
            Icons.Filled.AutoAwesomeMosaic,
            0x0EA5E9,
            s.mapControlIconPack,
            MapControlIconPack.entries,
            { it.label },
        ) { s.mapControlIconPack = it }
    }
    SettingsGroup(
        header = kt("Design studios", "Designová studia"),
        footer = kt("All visual editors and studios unified in one place.", "Všechna designová studia a editory vzhledu na jednom místě."),
    ) {
        MapSettingLink(kt("Guidance style studio", "Studio navigační karty"), Icons.Filled.Navigation, 0x2563EB,
            detail = kt("Turn card, arrows, lane strip & colors", "Styl navigační karty, šipek a pruhů"), open = openGuidanceStyle)
        RowDivider()
        MapSettingLink(kt("Place card studio", "Studio karty místa"), Icons.Filled.Place, 0x0F766E,
            detail = kt("Action bar, tabs & flyover button", "Tlačítka akcí, záložky a flyover"), open = openPlaceCardStudio)
        RowDivider()
        MapSettingLink(kt("Road ahead studio", "Studio lišty událostí"), Icons.Filled.Traffic, 0xD97706,
            detail = kt("Strip design, side placement & lookahead km", "Styl lišty událostí, pozice a dosah km"), open = openRoadAhead)
        RowDivider()
        MapSettingLink(kt("Picture-in-picture studio", "Studio obrazu v obraze (PiP)"), Icons.Filled.PictureInPictureAlt, 0x7C3AED,
            detail = kt("Mini window layout, speed sign & numbers", "Vzhled PiP okna, dopravní značka a čísla"), open = { showPipStudio = true })
        RowDivider()
        MapSettingLink(kt("Map controls editor", "Editor ovládacích prvků mapy"), Icons.Filled.Tune, 0x475569,
            detail = kt("Arrange floating buttons on the map", "Rozložení tlačítek na mapě"), open = openControls)
        RowDivider()
        MapSettingLink(kt("Pre-route card studio", "Studio karty před trasou"), Icons.Filled.ViewAgenda, 0x16A34A,
            detail = kt("5 styles, live preview, metrics & sections", "5 stylů, živý náhled, údaje a sekce"), open = openRouteCard)
    }
    var pendingNotice by remember { mutableStateOf(LauncherAppearance.hasPending) }
    SettingsGroup(
        header = stringResource(R.string.launcher),
        footer = kt(
            "Updates the app icon and label on your Android home screen automatically when you leave the app.",
            "Změna ikony a názvu na domovské obrazovce se použije automaticky při minimalizaci aplikace.",
        ),
    ) {
        ToggleRow(stringResource(R.string.launcher_night), Icons.Filled.DarkMode, 0x6D4EB0, s.launcherNightIcon) {
            LauncherAppearance.apply(context, it, s.launcherMapsName)
            pendingNotice = true
        }
        RowDivider()
        ToggleRow(stringResource(R.string.launcher_name_setting), Icons.Filled.Edit, 0x0F766E, s.launcherMapsName) {
            LauncherAppearance.apply(context, s.launcherNightIcon, it)
            pendingNotice = true
        }
        if (pendingNotice) {
            RowDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(interfaceAccent.copy(alpha = 0.12f))
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.CheckCircle, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                Text(
                    kt(
                        "Saved — icon and name will update automatically as soon as you minimize the app.",
                        "Uloženo — ikona a název se aktualizují automaticky, jakmile aplikaci minimalizujete.",
                    ),
                    color = primaryText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun LanguageSettings() {
    val s = AppSettings
    val context = LocalContext.current
    SettingsGroup(
        header = stringResource(R.string.language),
        footer = kt(
            "Changing language restarts the settings screen immediately. Automatic distance units follow your selected app or phone language.",
            "Změna jazyka se projeví okamžitě. Automatické jednotky se řídí zvoleným jazykem aplikace nebo telefonu.",
        ),
    ) {
        Column(Modifier.fillMaxWidth().settingsTarget("App language")) {
            PickRow(
                stringResource(R.string.language),
                Icons.Filled.Translate,
                0x0F766E,
                s.language,
                KiteLanguage.entries,
                { it.label },
            ) {
                s.language = it
                (context as? android.app.Activity)?.recreate()
            }
        }
        RowDivider()
        ToggleRow(
            kt("Voice search in Czech", "Hlasové vyhledávání v češtině"),
            Icons.Filled.Mic,
            0x0F766E,
            s.czechVoiceSearch,
            detail = kt("Uses Czech speech recognition even when the app is in English.", "Rozpoznává českou řeč i při anglickém rozhraní aplikace."),
        ) { s.czechVoiceSearch = it }
        RowDivider()
        PickRow(
            kt("Distance units", "Jednotky vzdálenosti"),
            Icons.Filled.Straighten,
            0x0891B2,
            s.units,
            UnitsMode.entries,
            { it.label },
        ) { s.units = it }
    }
}

private fun mapLookLabel(look: MapLook): String = when (look) {
    MapLook.TILTED -> kt("3D view", "3D pohled")
    MapLook.FLAT -> kt("2D view", "2D pohled")
    MapLook.NORTH -> kt("North up", "Sever nahoře")
}

@Composable
private fun MapAppearanceSettings(openProvider: () -> Unit, openControls: () -> Unit) {
    val s = AppSettings
    var editColors by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(header = kt("Camera perspective", "Perspektiva mapy")) {
        PickRow(kt("Default browsing view", "Výchozí pohled při prohlížení"), Icons.Filled.Map, 0x2874AA,
            s.defaultBrowseLook, MapLook.entries, ::mapLookLabel) { s.defaultBrowseLook = it }
        RowDivider()
        ToggleRow(kt("Tilt to 3D when opening a place", "Naklonit mapu při otevření místa"), Icons.Filled.ViewInAr,
            0x2874AA, s.tiltPlacePreview) { s.tiltPlacePreview = it }
    }
    SettingsGroup(
        header = kt("Map appearance", "Vzhled mapy"),
        footer = kt(
            "Day and night palettes apply to both Mapbox Standard and OpenFreeMap vectors.",
            "Denní a noční palety se používají pro vektorové mapy Mapbox Standard i OpenFreeMap.",
        ),
    ) {
        Column(Modifier.fillMaxWidth().settingsTarget("Map lighting").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Map lighting", "Osvětlení mapy"), Icons.Filled.Contrast, 0x334155)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(MapStyleMode.SYSTEM, kt("App", "Podle app"), Icons.Filled.SettingsBrightness),
                    ChoiceOption(MapStyleMode.LIGHT, kt("Light", "Denní"), Icons.Filled.LightMode),
                    ChoiceOption(MapStyleMode.DARK, kt("Dark", "Noční"), Icons.Filled.DarkMode),
                    ChoiceOption(MapStyleMode.SUN, kt("Sun", "Slunce"), Icons.Filled.WbTwilight),
                ),
                selected = s.mapStyleMode,
                onSelect = { s.mapStyleMode = it },
            )
        }
        RowDivider()
        PickRow(kt("Day map colors", "Barvy denní mapy"), Icons.Filled.LightMode, 0x6E467B, s.mapColorMode(false),
            MapColorMode.entries, { it.label }) { s.setMapColorMode(false, it) }
        RowDivider()
        PickRow(kt("Night map colors", "Barvy noční mapy"), Icons.Filled.DarkMode, 0x6E467B, s.mapColorMode(true),
            MapColorMode.entries, { it.label }) { s.setMapColorMode(true, it) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (dark in listOf(false, true)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    MapPaletteSwatches(mapPalette(dark), dark, Modifier.fillMaxWidth().height(22.dp))
                    Text(kt(if (dark) "Night" else "Day", if (dark) "Noční mapa" else "Denní mapa"),
                        fontSize = KType.caption, color = secondaryText)
                }
            }
        }
        RowDivider()
        MapSettingLink(kt("Map colors", "Vlastní barvy mapy"), Icons.Filled.ColorLens, 0x6E467B) { editColors = true }
        RowDivider()
        MapSettingLink(
            kt("Map controls layout", "Rozložení tlačítek na mapě"),
            Icons.Filled.DashboardCustomize,
            0x0F766E,
            detail = kt("Drag and arrange map buttons freely", "Přetáhni a poskládej ovládací prvky na mapě"),
            open = openControls,
        )
        RowDivider()
        ToggleRow(
            kt("Detailed layers sheet", "Podrobný panel vrstev"),
            Icons.Filled.Layers,
            0x0F766E,
            s.advancedLayersSheet,
            detail = kt("Use the full technical layers layout instead of the quick visual preview grid.",
                "Použít původní podrobný panel vrstev místo rychlého vizuálního přehledu."),
        ) { s.advancedLayersSheet = it }
    }
    if (editColors) MapColorsPage { editColors = false }
    MapRenderingSettings(openProvider)
}

@Composable
internal fun AppFontPicker() {
    val s = AppSettings
    Column(
        Modifier
            .fillMaxWidth()
            .settingsTarget("App font")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingLabel(kt("App font", "Písmo aplikace"), Icons.Filled.FontDownload, 0x0F766E)
        val fonts = AppFont.entries
        for (row in fonts.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (font in row) {
                    val picked = s.appFont == font
                    val family = remember(font) { fontFamilyFor(font) }
                    val border = if (picked) interfaceAccent else secondaryText.copy(alpha = 0.22f)
                    val bg = if (picked) interfaceAccent.copy(alpha = 0.14f) else interfaceGround.copy(alpha = 0.65f)
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(bg)
                            .border(if (picked) 2.dp else 1.dp, border, RoundedCornerShape(16.dp))
                            .tap { s.appFont = font }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Aa",
                                fontFamily = family,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (picked) interfaceAccentText else primaryText,
                                modifier = Modifier.weight(1f),
                            )
                            if (picked) {
                                Icon(Icons.Filled.CheckCircle, null, tint = interfaceAccent, modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            font.displayName,
                            fontFamily = family,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            font.sample,
                            fontFamily = family,
                            fontSize = 11.5.sp,
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MapIconDesignSettings() {
    val s = AppSettings
    val current = s.markerTheme.takeIf { it in MarkerTheme.selectable } ?: MarkerTheme.MINIMAL
    SettingsGroup(
        header = kt("Map icon packs", "Sady mapových ikonek"),
        footer = kt("Controls the visual style and scale of pins across the map.", "Určuje vzhled a velikost špendlíků napříč celou mapou."),
    ) {
        Column(Modifier.fillMaxWidth().settingsTarget("Icon pack").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Icon pack", "Sada ikonek"), Icons.Filled.Palette, 0x6E467B)
            SettingChoiceCards(
                options = MarkerTheme.selectable.map { theme ->
                    ChoiceOption(
                        theme,
                        when (theme) {
                            MarkerTheme.MINIMAL -> kt("Minimal Crisp (Default)", "Minimal Crisp (Výchozí)")
                            MarkerTheme.VELA -> kt("Kite Pin", "Kite špendlík")
                            MarkerTheme.M3_TONAL -> "Material 3 Tonal"
                            MarkerTheme.MODERN -> kt("Kite Modern", "Kite Modern")
                            else -> theme.label
                        },
                        when (theme) {
                            MarkerTheme.MINIMAL -> Icons.Filled.Circle
                            MarkerTheme.VELA -> Icons.Filled.Place
                            MarkerTheme.M3_TONAL -> Icons.Filled.Palette
                            MarkerTheme.MODERN -> Icons.Filled.AutoAwesome
                            else -> Icons.Filled.Circle
                        },
                    )
                },
                selected = current,
                onSelect = { s.markerTheme = it },
            )
        }
        DeferredSettingsPreview(96.dp, Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp).height(96.dp).clip(RoundedCornerShape(16.dp))) {
                RenderedMapPreview(mapPalette(LocalDark.current), LocalDark.current, Modifier.fillMaxSize())
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    MapPinPreview(MapIcons.Sample.GOOGLE, s.mapPoiScalePercent)
                    MapPinPreview(MapIcons.Sample.OSM, s.mapPoiScalePercent)
                    MapPinPreview(MapIcons.Sample.SEARCH, s.resultIconPercent)
                    MapPinPreview(MapIcons.Sample.WAZE, s.wazeMapPercent)
                }
            }
        }
    }
    SettingsGroup(
        header = kt("Map icon sizes", "Velikost ikonek na mapě"),
        footer = kt(
            "Map POI icons scale smoothly by place prominence; this slider adjusts the entire curve evenly.",
            "Ikonky míst se škálují plynule podle významu; tento posuvník jemně upraví celou křivku.",
        ),
    ) {
        PinSizeRow(
            kt("Map POI size", "Velikost POI na mapě"),
            s.mapPoiScalePercent,
            MapIcons.Sample.GOOGLE,
            minPercent = 85,
            maxPercent = 120,
            step = 5,
        ) { s.mapPoiScalePercent = it }
        RowDivider()
        PinSizeRow("Search results", s.resultIconPercent, MapIcons.Sample.SEARCH) { s.resultIconPercent = it }
        RowDivider()
        PinSizeRow("Waze icons on the map", s.wazeMapPercent, MapIcons.Sample.WAZE) { s.wazeMapPercent = it }
        RowDivider()
        PinSizeRow(kt("Map icons during navigation", "Ikony na mapě při navigaci"),
            s.navigationIconPercent, MapIcons.Sample.GOOGLE, maxPercent = 200) { s.navigationIconPercent = it }
    }
}

@Composable
private fun NavigationIconSettings() {
    val s = AppSettings
    SettingsGroup(kt("Arrow style", "Styl navigační šipky"), searchAnchor = "Arrow style") {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RouteArrowPreview(Modifier.fillMaxWidth())
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RouteArrowStyle.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { style ->
                            val selected = s.routeArrowStyle == style
                            val label = when (style) {
                                RouteArrowStyle.OUTLINED -> kt("Classic", "Klasická")
                                RouteArrowStyle.SOLID -> kt("Dart", "Šipka")
                                RouteArrowStyle.OPEN -> kt("Chevron", "Dvojitá")
                                RouteArrowStyle.NEON -> kt("Glow", "Neonová")
                                RouteArrowStyle.MINIMAL -> kt("Modern", "Moderní")
                                RouteArrowStyle.MATERIAL3 -> "Material 3"
                            }
                            val tileShape = RoundedCornerShape(12.dp)
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(tileShape)
                                    .background(if (selected) interfaceHighlight else interfaceGround)
                                    .border(if (selected) 1.5.dp else 1.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.14f), tileShape)
                                    .clickable { s.routeArrowStyle = style }
                                    .padding(vertical = 9.dp, horizontal = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    label,
                                    color = if (selected) interfaceAccentText else primaryText,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    SettingsGroup(header = kt("Position on the map", "Poloha na mapě")) {
        Column(Modifier.settingsTarget("Vehicle marker").padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Vehicle marker", "Ikona vozidla"), Icons.Filled.DirectionsCar, 0x0F766E)
            val dark = LocalDark.current
            val accentArgb = interfaceAccent.toArgb()
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DriveMarker.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (marker in row) {
                            val active = s.driveMarker == marker
                            val art = remember(marker, dark, accentArgb) {
                                MapIcons.drivePuck(marker, dark, tilted = true, accentArgb = accentArgb).asImageBitmap()
                            }
                            val shape = RoundedCornerShape(14.dp)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(shape)
                                    .background(if (active) interfaceHighlight else interfaceGround)
                                    .border(if (active) 1.5.dp else 1.dp, if (active) interfaceAccent else secondaryText.copy(alpha = 0.14f), shape)
                                    .selectable(active, role = Role.RadioButton) { s.driveMarker = marker }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Image(art, null, Modifier.size(46.dp))
                                Text(
                                    localizeLabel(marker.label),
                                    fontSize = KType.caption,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (active) interfaceAccentText else primaryText,
                                )
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuidanceStyleSettings() {
    val s = AppSettings
    NavigationIconSettings()
    GuidanceStylePreview()
    ResetSettingsButton(kt("Reset guidance style", "Obnovit vzhled pokynů")) {
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            s.guidanceCardStyle = GuidanceCardStyle.CLASSIC
            s.turnArrowStyle = TurnArrowStyle.STANDARD
            s.laneArrowStyle = LaneArrowStyle.STANDARD
            s.routeArrowStyle = RouteArrowStyle.OUTLINED
            s.driveMarker = DriveMarker.ARROW
        }
    }
}

@Composable
private fun RoadStripDesignSettings() {
    val s = AppSettings
    SettingsGroup(header = kt("Road ahead studio", "Studio lišty událostí"), searchAnchor = "Road ahead design") {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RoadAheadPreview(s.wazeStripPercent, showMapBackdrop = true)
            ToggleRow(kt("Place icons beside the line", "Zobrazovat ikony vedle čáry"), Icons.Filled.ViewStream, 0x0F766E,
                s.roadStripIconsBeside) { s.roadStripIconsBeside = it }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RoadStripStyle.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { style ->
                            val selected = s.roadStripStyle == style
                            val subtitle = when (style) {
                                RoadStripStyle.CLASSIC -> kt("Balanced pill rail", "Vyvážená pilulka")
                                RoadStripStyle.HORIZON -> kt("Dark frosted capsule", "Tmavá kapsle s jasnou lištou")
                                RoadStripStyle.MATERIAL3 -> kt("Tonal M3 circles & rounded icons", "Tónované kroužky a ikony M3")
                                RoadStripStyle.TIMELINE -> kt("Rail with distance ticks", "Časová osa se vzdálenostmi")
                                RoadStripStyle.CONTRAST -> kt("Separate event cards", "Samostatné karty událostí")
                                RoadStripStyle.VELA -> kt("Long line with flat icons", "Dlouhá linka s plochými ikonami")
                                RoadStripStyle.MINIMAL -> kt("Clean floating line", "Čistá linka bez rámečku")
                            }
                            val shape = RoundedCornerShape(14.dp)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(shape)
                                    .background(if (selected) interfaceHighlight else interfaceGround)
                                    .border(if (selected) 1.5.dp else 1.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.14f), shape)
                                    .clickable { s.roadStripStyle = style }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    RoadStripMiniPreview(style)
                                    if (selected) Icon(Icons.Filled.CheckCircle, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        style.displayName,
                                        color = if (selected) interfaceAccentText else primaryText,
                                        fontSize = KType.caption,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        subtitle,
                                        color = secondaryText,
                                        fontSize = 11.sp,
                                        lineHeight = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        RowDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Road ahead position", "Pozice lišty na displeji"), Icons.Filled.SwapVert, 0x0F766E)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(RoadStripPosition.BOTTOM, localizeLabel(RoadStripPosition.BOTTOM.label), Icons.Filled.VerticalAlignBottom),
                    ChoiceOption(RoadStripPosition.TOP, localizeLabel(RoadStripPosition.TOP.label), Icons.Filled.VerticalAlignTop),
                    ChoiceOption(RoadStripPosition.LEFT, localizeLabel(RoadStripPosition.LEFT.label), Icons.AutoMirrored.Filled.KeyboardArrowLeft),
                    ChoiceOption(RoadStripPosition.RIGHT, localizeLabel(RoadStripPosition.RIGHT.label), Icons.AutoMirrored.Filled.KeyboardArrowRight),
                ),
                selected = s.roadStripPosition,
                onSelect = { s.roadStripPosition = it },
            )
        }
        RowDivider()
        PinSizeRow("Waze icons on the route strip", s.wazeStripPercent, roadStrip = true) { s.wazeStripPercent = it }
    }
}

@Composable
private fun RoadStripMiniPreview(style: RoadStripStyle) {
    val accent = interfaceAccent
    val surface = interfaceSurface
    Box(Modifier.size(48.dp, 22.dp), contentAlignment = Alignment.Center) {
        when (style) {
            RoadStripStyle.HORIZON -> {
                Row(
                    Modifier.fillMaxSize().clip(CircleShape).background(Color(0xFF131D24)).border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape).padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                    Box(Modifier.weight(1f).height(3.dp).background(Color(0xFF38BDF8)))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFF59E0B)))
                }
            }
            RoadStripStyle.MATERIAL3 -> {
                Row(
                    Modifier.fillMaxSize().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(1.dp, accent.copy(alpha = 0.28f), CircleShape).padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(accent))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(accent.copy(alpha = 0.26f)).border(1.dp, accent.copy(alpha = 0.7f), CircleShape))
                    Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFF59E0B).copy(alpha = 0.28f)).border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.75f), CircleShape))
                }
            }
            RoadStripStyle.TIMELINE -> {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).height(2.5.dp).background(accent))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(surface).border(1.2.dp, accent, CircleShape))
                        Box(Modifier.weight(1f).height(2.5.dp).background(Color(0xFFF05240)))
                    }
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.width(14.dp).height(2.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.55f)))
                }
            }
            RoadStripStyle.CONTRAST -> {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(Color(0xFF1E88E5), Color(0xFFF59E0B), Color(0xFFEF4444)).forEach { c ->
                        Column(Modifier.weight(1f).height(18.dp).clip(RoundedCornerShape(4.dp)).background(surface).border(0.8.dp, c.copy(alpha = 0.6f), RoundedCornerShape(4.dp))) {
                            Box(Modifier.fillMaxWidth().height(2.5.dp).background(c))
                        }
                    }
                }
            }
            RoadStripStyle.VELA, RoadStripStyle.MINIMAL -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(accent))
                    Box(Modifier.weight(1f).height(2.dp).background(accent.copy(alpha = 0.7f)))
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF1E88E5)))
                }
            }
            RoadStripStyle.CLASSIC -> {
                Row(
                    Modifier.fillMaxSize().clip(CircleShape).background(surface).border(1.dp, secondaryText.copy(alpha = 0.25f), CircleShape).padding(horizontal = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(accent))
                    Box(Modifier.weight(1f).height(3.dp).background(accent))
                    Box(Modifier.size(8.dp).clip(CircleShape).background(surface).border(1.2.dp, Color(0xFF1E88E5), CircleShape))
                }
            }
        }
    }
}

private val categoryIcons = mapOf(
    OpenPlaceGroup.WATER to Icons.Filled.WaterDrop,
    OpenPlaceGroup.PARKING to Icons.Filled.LocalParking,
    OpenPlaceGroup.TOILETS to Icons.Filled.Wc,
    OpenPlaceGroup.BIKE to Icons.Filled.PedalBike,
    OpenPlaceGroup.OUTDOORS to Icons.Filled.Park,
    OpenPlaceGroup.FOOD to Icons.Filled.Restaurant,
    OpenPlaceGroup.SHOP to Icons.Filled.ShoppingBasket,
    OpenPlaceGroup.FUEL to Icons.Filled.LocalGasStation,
    OpenPlaceGroup.MEDICAL to Icons.Filled.MedicalServices,
    OpenPlaceGroup.TRANSIT to Icons.Filled.Tram,
    OpenPlaceGroup.MORE to Icons.Filled.Place,
)

@Composable
private fun MapRenderingSettings(openProvider: () -> Unit) {
    val s = AppSettings
    val mapboxActive = s.standardMap && s.activeMapboxToken != null
    SettingsGroup(header = kt("Map performance", "Výkon mapy")) {
        Column(Modifier.fillMaxWidth().settingsTarget("Map frame rate").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Map frame rate", "Snímková frekvence mapy"), Icons.Filled.AutoAwesomeMotion, 0x2563EB)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(MapFrameRate.AUTO, kt("Display max", "Max displeje"), Icons.Filled.Speed),
                    ChoiceOption(MapFrameRate.FPS_60, kt("60 FPS saver", "Úspora 60 FPS"), Icons.Filled.BatterySaver),
                ),
                selected = s.mapFrameRate,
                onSelect = { s.mapFrameRate = it },
            )
        }
        if (mapboxActive) {
            RowDivider()
            ToggleRow("Efficient rendering", Icons.Filled.Bolt, 0x2B5B7A, s.lighterMap,
                detail = kt("Keeps buildings and reduces scenery effects.", "Zachová budovy a omezí efekty okolí.")) { s.lighterMap = it }
        }
        RowDivider()
        ToggleRow(
            kt("Show FPS", "Zobrazit FPS"),
            Icons.Filled.Speed,
            0x2563EB,
            s.mapSmoothnessMeter,
            detail = kt("Diagnostic frame-rate badge in the map corner.", "Diagnostický ukazatel snímků v rohu mapy."),
        ) { s.mapSmoothnessMeter = it }
    }
    SettingsGroup(
        header = kt("Terrain and 3D", "Terén a 3D prvky"),
        footer = if (!mapboxActive) kt(
            "MapLibre engine active. Mapbox-only scenery effects (3D terrain, shadows, street lamps, 3D trees) are hidden.",
            "Aktivní engine MapLibre. Efekty dostupné jen v Mapboxu (3D terén, stíny, lampy, 3D stromy) jsou skryté.",
        ) else null,
    ) {
        ToggleRow("Mapbox Standard", Icons.Filled.ViewInAr, 0x2B5B7A, s.standardMap,
            detail = kt("Uses the configured Mapbox token.", "Používá nastavený token Mapboxu.")) { s.standardMap = it }
        if (mapboxActive) {
            RowDivider()
            ToggleRow(kt("3D terrain", "3D terén"), Icons.Filled.Terrain, 0x166534, s.terrain3D, enabled = !s.lighterMap,
                detail = kt("Adds elevation relief on Mapbox maps.", "Zobrazí výškový reliéf na mapách Mapbox.")) { s.terrain3D = it }
        }
        RowDivider()
        ToggleRow(kt("Hillshade", "Stínování svahů"), Icons.Filled.Landscape, 0x475569, s.terrain,
            detail = kt("Subtle shading of hills and valleys.", "Jemné stínování kopců a údolí.")) { s.terrain = it }
        if (mapboxActive) {
            RowDivider()
            ToggleRow(kt("Building shadows", "Stíny budov"), Icons.Filled.WbSunny, 0xB45309, s.buildingShadows, enabled = s.mapBuildings && !s.lighterMap,
                detail = kt("Realistic sun shadows cast by buildings.", "Realistické sluneční stíny vrhané budovami.")) { s.buildingShadows = it }
            RowDivider()
            ToggleRow(kt("Street lamps", "Pouliční lampy"), Icons.Filled.Lightbulb, 0xB45309, s.streetLamps, enabled = !s.lighterMap,
                detail = kt("Night lighting along main roads.", "Noční nasvícení podél hlavních silnic.")) { s.streetLamps = it }
            RowDivider()
            ToggleRow(kt("Trees", "Stromy"), Icons.Filled.Park, 0x166534, s.mapTrees, enabled = !s.lighterMap,
                detail = kt("3D vegetation in parks and avenues.", "3D zeleň v parcích a alejích.")) { s.mapTrees = it }
        }
        RowDivider()
        ToggleRow(kt("3D buildings", "3D budovy"), Icons.Filled.Apartment, 0x475569, s.mapBuildings,
            detail = kt("Extruded building footprints across cities.", "Prostorové modely budov ve městech.")) { s.mapBuildings = it }
    }
    SettingsGroup {
        MapSettingLink(
            kt("Map provider", "Poskytovatel mapy"),
            Icons.Filled.Storage,
            0x526780,
            detail = kt("Configure Mapbox token & engine", "Nastavení Mapbox tokenu a zdroje mapy"),
            open = openProvider,
        )
    }
    val ctx = LocalContext.current
    SettingsGroup(
        header = kt("Satellite & OpenStreetMap data", "Satelit a data OpenStreetMap"),
        footer = kt(
            "OpenFreeMap builds fresh weekly OpenStreetMap snapshots automatically. Refresh clears the local tile cache to download the newest map edits immediately.",
            "Podklad OpenFreeMap se automaticky aktualizuje každý týden. Tlačítkem vymažeš mezipaměť a ihned stáhneš nejnovější úpravy OSM.",
        ),
    ) {
        Column(Modifier.fillMaxWidth().settingsTarget("Satellite imagery").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Satellite imagery", "Zdroj satelitních snímků"), Icons.Filled.SatelliteAlt, 0x0F766E)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(SatelliteSource.GOOGLE_HD, kt("Google HD", "Google HD"), Icons.Filled.Public),
                    ChoiceOption(SatelliteSource.CUZK_CZ, kt("ČÚZK ČR", "ČÚZK ČR"), Icons.Filled.Hd),
                    ChoiceOption(SatelliteSource.ESRI, "Esri World", Icons.Filled.SatelliteAlt),
                ),
                selected = s.satelliteSource,
                onSelect = { s.satelliteSource = it },
            )
        }
        RowDivider()
        MapSettingLink(
            kt("Refresh OSM map data", "Aktualizovat OSM mapová data"),
            Icons.Filled.Refresh,
            0x2563EB,
            detail = kt("Clear cached vector tiles now", "Vymazat mezipaměť vektorových dlaždic"),
            showChevron = false,
        ) {
            OfflineMaps.clearOsmCache { ok ->
                android.widget.Toast.makeText(
                    ctx,
                    if (ok) kt("OSM tile cache refreshed — zoom/pan to load latest map", "Mezipaměť OSM obnovena — mapa načte nejnovější data")
                    else kt("Could not clear tile cache", "Nepodařilo se obnovit mezipaměť mapy"),
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
}

@Composable
private fun MapContentSettings() {
    SettingsGroup(kt("Outdoors", "Turistika"), searchAnchor = "Horizon Peaks") {
        ToggleRow(kt("Horizon Peaks", "Vrcholy na obzoru"),
            Icons.Filled.Landscape, 0x287D65, AppSettings.horizonPeaksEnabled,
            detail = kt("Available in detailed layers and the Hiking preset.", "Dostupné v podrobných vrstvách a předvolbě Turistika.")) {
            AppSettings.horizonPeaksEnabled = it
        }
    }
    val s = AppSettings
    var editOpenPlaces by rememberSaveable { mutableStateOf(false) }
    val placeOptions = buildList {
        if (!s.noGoogle) {
            add(ChoiceOption(MapPlacesSource.BOTH, kt("Both", "Obojí"), Icons.Filled.SelectAll))
            add(ChoiceOption(MapPlacesSource.GOOGLE, "Google", Icons.Filled.Place))
        }
        add(ChoiceOption(MapPlacesSource.OPENSTREETMAP, "OSM", Icons.Filled.Map))
        add(ChoiceOption(MapPlacesSource.OFF, kt("Off", "Vypnuto"), Icons.Filled.VisibilityOff))
    }
    SettingsGroup(
        header = kt("Places on the map", "Místa a ikony na mapě"),
        footer = kt(
            "Both combines Google Maps and OpenStreetMap places and hides duplicates. Balanced waits to show less important places until you zoom closer.",
            "Režim Obojí spojuje místa z Google Maps i OpenStreetMap a skrývá duplicity. Vyvážená hustota zobrazí méně důležitá místa až při větším přiblížení.",
        ),
    ) {
        Column(Modifier.fillMaxWidth().settingsTarget("Google Maps places").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Places source", "Zdroj míst na mapě"), Icons.Filled.Place, 0x2563EB)
            SettingChoiceCards(
                options = placeOptions,
                selected = if (s.noGoogle && s.mapPlacesSource in setOf(MapPlacesSource.BOTH, MapPlacesSource.GOOGLE)) MapPlacesSource.OPENSTREETMAP else s.mapPlacesSource,
                onSelect = { s.mapPlacesSource = it },
            )
        }
        RowDivider()
        Column(Modifier.fillMaxWidth().settingsTarget("Place density").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(
                kt("Place density & zoom level", "Hustota a přiblížení míst"),
                Icons.Filled.FilterCenterFocus,
                0x0F766E,
                detail = kt("Controls how early less important icons appear on the map", "Určuje, jak blízko se na mapě zobrazí méně důležitá místa"),
            )
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(MapPoiDensity.LESS, MapPoiDensity.LESS.displayName, Icons.Filled.FilterAlt),
                    ChoiceOption(MapPoiDensity.BALANCED, MapPoiDensity.BALANCED.displayName, Icons.Filled.FilterCenterFocus),
                    ChoiceOption(MapPoiDensity.MORE, MapPoiDensity.MORE.displayName, Icons.Filled.SelectAll),
                ),
                selected = s.mapPoiDensity,
                onSelect = { s.mapPoiDensity = it },
            )
        }
        RowDivider()
        MapSettingLink(
            kt("OpenStreetMap icon categories", "Kategorie OpenStreetMap ikonek"),
            Icons.Filled.Tune,
            0x0F766E,
            detail = kt("Choose which OSM POI groups appear on the map", "Vyber skupiny míst z OSM, které se zobrazí na mapě"),
        ) { editOpenPlaces = true }
    }
    SettingsGroup(header = kt("Map layers", "Mapové vrstvy")) {
        ToggleRow("Hiking routes", Icons.Filled.Hiking, 0x166534, s.hikingTrails,
            detail = kt("Marked tourist trails and KČT routes.", "Značené turistické trasy a stezky.")) { s.hikingTrails = it }
        RowDivider()
        ToggleRow("Cycling routes", Icons.Filled.PedalBike, 0x0F766E, s.bikeTrails,
            detail = kt("Signed cycle touring routes.", "Značené dálkové a regionální cyklotrasy.")) { s.bikeTrails = it }
        RowDivider()
        ToggleRow("Footpaths", Icons.AutoMirrored.Filled.DirectionsWalk, 0x0F766E, s.footpaths,
            detail = kt("Pedestrian paths, stairs and walkways.", "Pěší cesty, schody a stezky pro chodce.")) { s.footpaths = it }
        RowDivider()
        ToggleRow("Cycleways", Icons.Filled.PedalBike, 0x2563EB, s.cycleways,
            detail = kt("Dedicated cycle lanes and paths.", "Samostatné cyklostezky a cyklistické pruhy.")) { s.cycleways = it }
    }
    MapIconDesignSettings()
    if (editOpenPlaces) TripSheet(kt("OpenStreetMap icons", "Ikony OpenStreetMap"), kt("Done", "Hotovo"), { editOpenPlaces = false }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
            SettingsGroup(header = kt("Visible categories", "Zobrazené kategorie")) {
                OpenPlaceGroup.entries.forEachIndexed { idx, group ->
                    if (idx > 0) RowDivider()
                    ToggleRow(group.label, categoryIcons.getValue(group), 0x0F766E, group in s.openPlaceGroups) { show ->
                        s.openPlaceGroups = if (show) s.openPlaceGroups + group else s.openPlaceGroups - group
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationSettings(
    openGuidanceStyle: () -> Unit,
    openRoadAhead: () -> Unit,
    openCameras: () -> Unit,
    openControls: () -> Unit,
) {
    val s = AppSettings
    val ctx = LocalContext.current
    var editNavigationPlaces by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(header = kt("Voice and controls", "Hlas a ovládání")) {
        val voiceMode = when {
            !s.voice -> VoiceMode.OFF
            s.voiceAlertsOnly -> VoiceMode.ALERTS
            else -> VoiceMode.ALL
        }
        Column(
            Modifier.fillMaxWidth().settingsTarget("Voice guidance").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingLabel(kt("Voice & sound", "Hlas a hlášení"), Icons.AutoMirrored.Filled.VolumeUp, 0x0F766E)
            VoiceModeCards(
                selected = voiceMode,
                onSelect = { mode ->
                    s.voice = mode != VoiceMode.OFF
                    s.voiceAlertsOnly = mode == VoiceMode.ALERTS
                },
                compact = true,
            )
        }
        RowDivider()
        MapSettingLink(
            kt("Navigation controls layout", "Rozložení tlačítek v navigaci"),
            Icons.Filled.DashboardCustomize,
            0x0F766E,
            detail = kt("Customize button positions during navigation", "Uprav rozložení tlačítek při navigování"),
            open = openControls,
        )
    }
    DrivingCameraAndParkingGroups()
    var editPip by rememberSaveable { mutableStateOf(false) }
    if (editPip) PipStudio { editPip = false }
    SettingsGroup(header = kt("Navigation features & alerts", "Chytré funkce a upozornění")) {
        ToggleRow("Picture-in-picture", Icons.Filled.PictureInPictureAlt, 0x2563EB, s.navigationPictureInPicture,
            detail = kt("Keeps a small floating map window when switching apps.", "Ponechá malé okno mapy při přepnutí do jiné aplikace.")) {
            s.navigationPictureInPicture = it
        }
        if (s.navigationPictureInPicture) {
            RowDivider()
            MapSettingLink(kt("Picture-in-picture studio", "Studio obrazu v obraze"), Icons.Filled.Tune, 0x2563EB) { editPip = true }
        }
        RowDivider()
        ToggleRow("Hold anywhere to add a stop", Icons.Filled.AddLocationAlt, 0x0F766E, s.navigationHoldAnywhere,
            detail = kt("Long-press anywhere on the map during guidance to add a waypoint.", "Dlouhým podržením kdekoli na mapě přidáš mezizastávku.")) { s.navigationHoldAnywhere = it }
        RowDivider()
        ToggleRow(
            kt("Focus approach lanes before traffic lights", "Zvýraznit jízdní pruhy před křižovatkou"),
            Icons.Filled.AltRoute,
            0x0F766E,
            s.focusApproachLanes,
            detail = kt("Switches the main card to lane guidance before signalized junctions.", "Před světelnou křižovatkou dočasně zvýrazní doporučené jízdní pruhy."),
        ) { s.focusApproachLanes = it }
        RowDivider()
        MapSettingLink(
            kt("Guidance cards & arrows", "Vzhled pokynů a šipek"),
            Icons.Filled.Navigation,
            0x0F766E,
            detail = kt("Turn card layout, lane hints, route arrows and car icon", "Styl navigační karty, pruhů, šipky trasy a vozidla"),
            open = openGuidanceStyle,
        )
        RowDivider()
        MapSettingLink(
            kt("Places while navigating", "Místa během navigace"),
            Icons.Filled.Place,
            0x0F766E,
            detail = kt("POI groups, source & same-side fuel stations while driving", "Body zájmu, zdroj a benzínky na vaší straně během navigace"),
        ) { editNavigationPlaces = true }
        RowDivider()
        MapSettingLink(
            kt("Road ahead strip", "Lišta událostí před vámi"),
            Icons.Filled.ViewStream,
            0xAD362C,
            detail = kt("Traffic jams, crossings and warnings ahead on route", "Události, křižovatky a varování na liště před vámi"),
            open = openRoadAhead,
        )
        RowDivider()
        MapSettingLink(
            kt("Speed & live cameras", "Radary a kamery"),
            Icons.Filled.PhotoCamera,
            0xDC2626,
            detail = kt("Speed camera warnings and live roadside webcams", "Upozornění na radary a živé dopravní kamery"),
            open = openCameras,
        )
    }
    SettingsGroup(header = kt("In-drive stop & fuel search", "Vyhledávání benzínek a zastávek za jízdy")) {
        ToggleRow(
            kt("Fuel stations on my side only", "Benzínky jen na mojí straně cesty"),
            Icons.Filled.LocalGasStation,
            0x0F766E,
            s.navFuelSameSideOnly,
            detail = kt("Hides opposite-carriageway highway gas stations while navigating.", "Při navigaci skryje benzínky v protisměru dálnice."),
        ) { s.navFuelSameSideOnly = it }
        RowDivider()
        PickRow(
            kt("After searching stops", "Po vyhledání zastávek"),
            Icons.Filled.Map,
            0x2563EB,
            s.stopSearchStartView,
            StopSearchStartView.entries,
            { when (it) { StopSearchStartView.MAP_AHEAD -> kt("Map corridor ahead", "Přehled mapy před sebou"); StopSearchStartView.LIST_FIRST -> kt("Results list first", "Nejdřív seznam výsledků") } },
        ) { s.stopSearchStartView = it }
        RowDivider()
        Column(
            Modifier
                .fillMaxWidth()
                .settingsTarget("Stop badge style on map")
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingLabel(kt("Stop badge style on map", "Styl štítků zastávek na mapě"), Icons.Filled.Label, 0x7C3AED)
            StopBadgeStylePreviewPicker(
                selected = s.stopPinBadgeStyle,
                onSelect = { s.stopPinBadgeStyle = it },
            )
        }
    }
    ResetSettingsButton(kt("Reset navigation controls", "Obnovit ovládání navigace")) { s.resetNavigationControls() }
    if (editNavigationPlaces) TripSheet(kt("Places while navigating", "Místa během navigace"), kt("Done", "Hotovo"), { editNavigationPlaces = false }) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "nav-places-main") {
                SettingsGroup(footer = kt("Tap a place for its details. Touch and hold a place to add it as the next stop.", "Klepnutím zobrazíš detaily místa, podržením ho přidáš jako další zastávku.")) {
                    ToggleRow(kt("Show places while navigating", "Zobrazovat místa během navigace"), Icons.Filled.Place, 0x0F766E, s.navigationPlaces) { s.navigationPlaces = it }
                    RowDivider()
                    val choice = if (s.noGoogle) NavigationPlaceSource.OPENSTREETMAP else s.navigationPlaceSource
                    val sourceOptions = buildList {
                        if (!s.noGoogle) {
                            add(ChoiceOption(NavigationPlaceSource.BOTH, kt("Both", "Obojí"), Icons.Filled.SelectAll))
                            add(ChoiceOption(NavigationPlaceSource.GOOGLE, "Google", Icons.Filled.Place))
                        }
                        add(ChoiceOption(NavigationPlaceSource.OPENSTREETMAP, "OSM", Icons.Filled.Map))
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SettingLabel(kt("Icon source", "Zdroj míst"), Icons.Outlined.Map, 0x1D4ED8)
                        SettingChoiceCards(
                            options = sourceOptions,
                            selected = choice,
                            onSelect = { s.navigationPlaceSource = it },
                        )
                    }
                }
            }
            if (s.navigationPlaces) {
                item(key = "nav-places-groups") {
                    SettingsGroup(header = kt("Visible categories", "Zobrazené kategorie")) {
                        OpenPlaceGroup.entries.forEachIndexed { idx, group ->
                            if (idx > 0) RowDivider()
                            ToggleRow(group.label, categoryIcons.getValue(group), 0x0F766E, group in s.navigationPlaceGroups) { show ->
                                s.navigationPlaceGroups = if (show) s.navigationPlaceGroups + group else s.navigationPlaceGroups - group
                            }
                        }
                    }
                }
            }
            item(key = "nav-places-fuel-side") {
                SettingsGroup(header = kt("Fuel & highway filtering", "Filtrování benzínek na trase")) {
                    ToggleRow(
                        kt("Fuel stations on my side only", "Benzínky jen na mojí straně cesty"),
                        Icons.Filled.LocalGasStation,
                        0x0F766E,
                        s.navFuelSameSideOnly,
                        detail = kt("Hides opposite-carriageway highway gas stations while navigating.", "Při navigaci skryje benzínky v protisměru dálnice."),
                    ) { s.navFuelSameSideOnly = it }
                }
            }
        }
    }
}

@Composable
private fun StopBadgeStylePreviewPicker(
    selected: StopPinBadgeStyle,
    onSelect: (StopPinBadgeStyle) -> Unit,
) {
    val dark = LocalDark.current
    val items = listOf(
        Triple(StopPinBadgeStyle.CALLOUT_CARD, kt("Detail card", "Detailní karta"), kt("Name, price & +min", "Název, cena a +min")),
        Triple(StopPinBadgeStyle.COMPACT_PRICE, kt("Price pill", "Cenový štítek"), kt("Compact live price", "Kompaktní cena paliva")),
        Triple(StopPinBadgeStyle.CLASSIC_PIN, kt("Classic pin", "Klasický pin"), kt("Numbered teardrop", "Číslovaný špendlík")),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (style, title, desc) ->
            val active = selected == style
            Surface(
                onClick = { onSelect(style) },
                shape = RoundedCornerShape(18.dp),
                color = if (active) interfaceAccent.copy(alpha = 0.11f) else interfaceGround,
                border = androidx.compose.foundation.BorderStroke(
                    if (active) 2.dp else 1.dp,
                    if (active) interfaceAccent else secondaryText.copy(alpha = 0.18f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Mini map preview showing how this badge style looks on the road
                    Box(
                        Modifier
                            .width(126.dp)
                            .height(62.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (dark) Color(0xFF151E29) else Color(0xFFE7EFF7)),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
                            val w = size.width
                            val h = size.height
                            drawLine(
                                color = if (dark) Color(0xFF28374A) else Color.White,
                                start = androidx.compose.ui.geometry.Offset(0f, h * 0.78f),
                                end = androidx.compose.ui.geometry.Offset(w, h * 0.56f),
                                strokeWidth = 14f,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                            drawLine(
                                color = Color(0xFF3B82F6),
                                start = androidx.compose.ui.geometry.Offset(0f, h * 0.78f),
                                end = androidx.compose.ui.geometry.Offset(w, h * 0.56f),
                                strokeWidth = 7f,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                        }
                        when (style) {
                            StopPinBadgeStyle.CALLOUT_CARD -> {
                                Surface(
                                    shape = RoundedCornerShape(13.dp),
                                    color = if (dark) Color(0xFF1E293B) else Color.White,
                                    shadowElevation = 5.dp,
                                    border = androidx.compose.foundation.BorderStroke(1.2.dp, interfaceAccent.copy(alpha = 0.60f)),
                                    modifier = Modifier.padding(bottom = 8.dp),
                                ) {
                                    Row(
                                        Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Box(
                                            Modifier.size(20.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(11.dp), tint = interfaceAccentText)
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("Orlen", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (dark) Color.White else Color(0xFF0F172A), lineHeight = 10.sp)
                                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    "36.90",
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = interfaceAccentText,
                                                    lineHeight = 9.sp,
                                                    modifier = Modifier.clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)).padding(horizontal = 4.dp, vertical = 1.dp),
                                                )
                                                Text(
                                                    "+1m",
                                                    fontSize = 7.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = primaryText,
                                                    lineHeight = 9.sp,
                                                    modifier = Modifier.clip(CircleShape).background(secondaryText.copy(alpha = 0.14f)).padding(horizontal = 4.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            StopPinBadgeStyle.COMPACT_PRICE -> {
                                Surface(
                                    shape = CircleShape,
                                    color = if (dark) Color(0xFF1E293B) else Color.White,
                                    shadowElevation = 5.dp,
                                    border = androidx.compose.foundation.BorderStroke(1.4.dp, interfaceAccent.copy(alpha = 0.78f)),
                                    modifier = Modifier.padding(bottom = 8.dp),
                                ) {
                                    Row(
                                        Modifier.padding(start = 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Box(
                                            Modifier.size(18.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Filled.LocalGasStation, null, Modifier.size(10.dp), tint = interfaceAccentText)
                                        }
                                        Text("36.90", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = if (dark) Color.White else Color(0xFF0F172A))
                                    }
                                }
                            }
                            StopPinBadgeStyle.CLASSIC_PIN -> {
                                Box(
                                    Modifier
                                        .padding(bottom = 8.dp)
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF2563EB))
                                        .border(2.dp, Color.White, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("1", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                }
                            }
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(title, fontSize = KType.body, fontWeight = FontWeight.Bold, color = if (active) interfaceAccentText else primaryText)
                        Text(desc, fontSize = KType.caption, color = secondaryText)
                    }
                    Icon(
                        if (active) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                        null,
                        tint = if (active) interfaceAccentText else secondaryText.copy(alpha = 0.5f),
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DrivingCameraAndParkingGroups() {
    val s = AppSettings
    SettingsGroup(header = kt("Driving view & camera", "Jízdní kamera a zobrazení")) {
        PickRow(kt("Default navigation view", "Výchozí pohled při navigaci"), Icons.Filled.Navigation, 0x2874AA,
            s.defaultGuidanceLook, MapLook.entries, ::mapLookLabel) { s.defaultGuidanceLook = it }
        RowDivider()
        PickRow(kt("Navigation start animation", "Animace při spuštění navigace"), Icons.Filled.NearMe, 0x2874AA,
            s.navigationEntry, NavigationEntry.entries, { it.label }) { s.navigationEntry = it }
        RowDivider()
        ToggleRow("Driving view when I set off", Icons.Filled.DirectionsCar, 0x0F766E, s.autoDrive,
            detail = kt("Opens the driving view when you set off without a route.", "Otevře jízdní režim při rozjezdu bez trasy.")) { s.autoDrive = it }
        RowDivider()
        Column(Modifier.settingsTarget("Map zoom while driving").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingLabel("Map zoom while driving", Icons.Filled.ZoomIn, 0x0F766E)
            SettingChoiceCards(
                options = listOf(
                    ChoiceOption(MapZoom.CLOSEST, localizeLabel(MapZoom.CLOSEST.title), Icons.Filled.ZoomIn),
                    ChoiceOption(MapZoom.CLOSER, localizeLabel(MapZoom.CLOSER.title), Icons.Filled.CenterFocusStrong),
                    ChoiceOption(MapZoom.NORMAL, localizeLabel(MapZoom.NORMAL.title), Icons.Filled.Explore),
                    ChoiceOption(MapZoom.WIDER, localizeLabel(MapZoom.WIDER.title), Icons.Filled.ZoomOut),
                ),
                selected = s.mapZoom,
                onSelect = { s.mapZoom = it },
            )
            DeferredSettingsPreview(94.dp) {
                DrivingZoomPreview(s.mapZoom, Modifier.fillMaxWidth().height(94.dp))
            }
        }
        RowDivider()
        ToggleRow("Closer view at motorway exits", Icons.Filled.AltRoute, 0x0F766E, s.junctionCloseup,
            detail = kt("Zooms smoothly into complex forks and highway exits.", "Automaticky přiblíží složité sjezdy a dálniční křížení.")) { s.junctionCloseup = it }
        RowDivider()
        ToggleRow("Night mode in tunnels", Icons.Filled.DarkMode, 0x334155, s.tunnelNightMode,
            detail = kt("Dims map colors automatically inside tunnels.", "Uvnitř tunelů automaticky ztlumí mapu do tmavého režimu.")) { s.tunnelNightMode = it }
    }
    SettingsGroup(header = kt("Parking", "Parkování")) {
        ToggleRow("Parking button on the map", Icons.Filled.LocalParking, 0x2563EB, s.parkingButton,
            detail = kt("Quick shortcut to save or navigate to your parked car.", "Rychlé tlačítko pro uložení nebo nalezení zaparkovaného auta.")) { on ->
            s.parkingButton = on
            s.browseControlsLayout = if (on) s.browseControlsLayout.withAdded(MapControlId.PARKING, MapControlMode.BROWSE)
            else s.browseControlsLayout.withRemoved(MapControlId.PARKING)
        }
        RowDivider()
        ToggleRow("Parking near destination", Icons.Filled.LocalParking, 0x2563EB, s.arrivalParking,
            detail = kt("Suggests nearby parking spots as you arrive.", "Před cílem nabídne blízká parkoviště a parkovací domy.")) { s.arrivalParking = it }
    }
}

@Composable
private fun DrivingSettings() {
    DrivingCameraAndParkingGroups()
}

@Composable
private fun TrafficSettings(openCameras: () -> Unit, openRoadAhead: () -> Unit) {
    val s = AppSettings
    var editingDatex by remember { mutableStateOf(false) }
    val providerFooter = when (s.trafficProvider) {
        TrafficProvider.DEFAULT -> kt(
            "Uses Google / Mapbox live traffic tiles and route congestion.",
            "Používá výchozí živou dopravu Google / Mapbox na mapě i trase.",
        )
        TrafficProvider.DATEX_II -> kt(
            "Traffic and closures from a DATEX II feed. Leave the address blank to try the Czech feed. Availability depends on the provider.",
            "Kolony a uzavírky z dopravního datového zdroje. Bez vlastní adresy Kite zkusí český zdroj ŘSD. Dostupnost závisí na poskytovateli.",
        )
        TrafficProvider.WAZE_JAMS -> kt(
            "Draws full Waze jam polylines (levels 1–5) on the map and projects them onto your active route (works with OSRM & Valhalla too).",
            "Vykresluje plné úseky kolon z Waze (úrovně 1–5) na mapu i přímo na aktivní navigační trasu (funguje i s OSRM a Valhallou).",
        )
    }
    SettingsGroup(
        header = "Traffic and weather",
        footer = providerFooter,
    ) {
        PickRow(
            kt("Traffic jams provider", "Zdroj dopravních zácp"),
            Icons.Filled.Traffic,
            0xAD362C,
            s.trafficProvider,
            TrafficProvider.entries,
            {
                when (it) {
                    TrafficProvider.DEFAULT -> kt("Default (Google / Mapbox)", "Výchozí (Google / Mapbox)")
                    TrafficProvider.DATEX_II -> kt("Open Data / DATEX II", "Otevřená data / DATEX II")
                    TrafficProvider.WAZE_JAMS -> kt("Waze Live Jams", "Waze Live Jams (plné úseky)")
                }
            },
        ) { s.trafficProvider = it }
        if (s.trafficProvider == TrafficProvider.DATEX_II) {
            RowDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).settingsTarget("DATEX II feed URL").tap { editingDatex = true }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingLabel(
                    kt("Custom DATEX II feed URL", "Vlastní URL DATEX II feedu"),
                    Icons.Filled.Link,
                    0xAD362C,
                    Modifier.weight(1f),
                    detail = s.datexUrl.ifBlank { kt("Default (NDIC / DopravniInfo.cz)", "Výchozí (NDIC / DopravniInfo.cz)") },
                )
                Text(localizeLabel("Edit"), color = secondaryText)
            }
        }
        RowDivider()
        ToggleRow("Traffic on the map", Icons.Filled.Traffic, 0xAD362C, s.mapTraffic,
            detail = kt("Color-coded congestion layer on the map.", "Barevná vrstva aktuální hustoty dopravy na mapě.")) { s.mapTraffic = it }
        RowDivider()
        ToggleRow(kt("Live traffic on the route", "Aktuální provoz na trase"), Icons.Filled.Route, 0xAD362C,
            s.traffic,
            detail = kt("Highlights jams directly along your active route.", "Zvýrazňuje kolony a zdržení přímo na vybrané trase.")) { s.traffic = it }
        RowDivider()
        ToggleRow("Rain radar", Icons.Filled.WaterDrop, 0x2563EB, s.rainRadar,
            detail = kt("Live precipitation & CHMI forecast overlay.", "Živé srážky a předpověď ČHMÚ na mapě.")) { s.rainRadar = it }
    }
    if (editingDatex) {
        DatexUrlDialog(
            current = s.datexUrl,
            onSave = { s.datexUrl = it; editingDatex = false },
            onDismiss = { editingDatex = false },
        )
    }
    SettingsGroup(header = kt("Alerts & cameras", "Upozornění a kamery")) {
        MapSettingLink(kt("Speed & live cameras", "Radary a kamery"), Icons.Filled.Speed, 0xDC2626, open = openCameras)
        RowDivider()
        MapSettingLink(kt("Road ahead strip", "Lišta událostí před vámi"), Icons.Filled.ViewStream, 0x0F766E, open = openRoadAhead)
    }
    WazeSettings()
}

@Composable
private fun CamerasAndLiveSettings(openRoadAhead: () -> Unit = {}) {
    CameraSettings()
    LiveCamSettings()
    SettingsGroup(header = kt("Road ahead strip", "Lišta událostí před vámi")) {
        MapSettingLink(
            kt("Road ahead strip", "Lišta událostí před vámi"),
            Icons.Filled.ViewStream,
            0x0F766E,
            detail = kt("Lookahead distance, style & alerts ahead on your route", "Dosah dopředu, styl a upozornění na liště před vámi"),
            open = openRoadAhead,
        )
    }
}

@Composable
private fun RoadAheadPageSettings() {
    val s = AppSettings
    var editRoadReports by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(
        header = "Road ahead strip",
        footer = kt("Shows upcoming traffic jams, radars, crossings and Waze reports ahead of you.",
            "Zobrazuje nadcházející kolony, radary, přejezdy a hlášení Waze před vámi na trase."),
    ) {
        ToggleRow("Road ahead strip", Icons.Filled.Traffic, 0x0F766E, s.roadAheadStrip) { s.roadAheadStrip = it }
        if (s.roadAheadStrip) {
            RowDivider()
            Column(
                Modifier
                    .fillMaxWidth()
                    .settingsTarget("Lookahead distance")
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingLabel(kt("Lookahead distance", "Dosah lišty dopředu"), Icons.Filled.Straighten, 0x2563EB)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (s.drivingAheadCityKm <= 0) kt("City & local roads (Auto · 3 km)", "Město a okresky (Auto · 3 km)")
                        else kt("City & local roads (${s.drivingAheadCityKm} km)", "Město a okresky (${s.drivingAheadCityKm} km)"),
                        fontSize = KType.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = secondaryText,
                    )
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        listOf(0, 1, 2, 3, 5, 8, 10).forEach { km ->
                            val active = s.drivingAheadCityKm == km
                            Surface(
                                onClick = { s.drivingAheadCityKm = km },
                                shape = CircleShape,
                                color = if (active) interfaceAccent else interfaceGround,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (active) interfaceAccent else secondaryText.copy(alpha = 0.22f),
                                ),
                            ) {
                                Text(
                                    if (km == 0) kt("Auto", "Auto") else "$km km",
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) interfaceOnAccent else primaryText,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (s.drivingAheadHighwayKm <= 0) kt("Highway & motorway (Auto · 15 km)", "Dálnice a rychlostní silnice (Auto · 15 km)")
                        else kt("Highway & motorway (${s.drivingAheadHighwayKm} km)", "Dálnice a rychlostní silnice (${s.drivingAheadHighwayKm} km)"),
                        fontSize = KType.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = secondaryText,
                    )
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        listOf(0, 5, 10, 15, 20, 30, 50).forEach { km ->
                            val active = s.drivingAheadHighwayKm == km
                            Surface(
                                onClick = { s.drivingAheadHighwayKm = km },
                                shape = CircleShape,
                                color = if (active) interfaceAccent else interfaceGround,
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (active) interfaceAccent else secondaryText.copy(alpha = 0.22f),
                                ),
                            ) {
                                Text(
                                    if (km == 0) kt("Auto", "Auto") else "$km km",
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) interfaceOnAccent else primaryText,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
            }
            RowDivider()
            ToggleRow("Hide an empty road-ahead strip", Icons.Filled.VisibilityOff, 0x0F766E, s.hideQuietRoadAhead,
                detail = kt("Automatically hides the bar when the road ahead is clear.", "Automaticky skryje lištu, když před vámi nic není.")) { s.hideQuietRoadAhead = it }
        }
    }
    RoadStripDesignSettings()
    SettingsGroup(header = "Road ahead and map", searchAnchor = "Road ahead and map alerts", footer = "Choose which events appear on your route during navigation.") {
        ToggleRow("Traffic and jams", Icons.Filled.Traffic, 0xAD362C, s.aheadTraffic) { s.aheadTraffic = it }
        RowDivider()
        ToggleRow("Traffic lights", Icons.Filled.Traffic, 0x1D4ED8, s.aheadSignals) { s.aheadSignals = it }
        RowDivider()
        ToggleRow("Stop signs", Icons.Filled.StopCircle, 0xB91C1C, s.aheadStops) { s.aheadStops = it }
        RowDivider()
        ToggleRow(
            kt("Give way signs", "Značky Dej přednost"),
            Icons.Filled.ChangeHistory,
            0xDC2626,
            s.aheadGiveWay,
            detail = kt("Shows Give Way / Yield signs on the map and Road Ahead strip.", "Zobrazuje značky Dej přednost v jízdě na mapě i na liště před vámi."),
        ) { s.aheadGiveWay = it }
        RowDivider()
        ToggleRow("Railroad crossings", Icons.Filled.Train, 0x92400E, s.aheadRail) { s.aheadRail = it }
        RowDivider()
        ToggleRow("Pedestrian crossings", Icons.AutoMirrored.Filled.DirectionsWalk, 0x126782, s.aheadCrossings) { s.aheadCrossings = it }
        RowDivider()
        ToggleRow("Waze road reports", Icons.Filled.Warning, 0x0F766E, s.aheadWaze) { s.aheadWaze = it }
        RowDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { editRoadReports = true }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Waze report types", Icons.Filled.Tune, 0x0F766E, Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
        }
        RowDivider()
        ToggleRow("Cameras on the route", Icons.Filled.PhotoCamera, 0x6D4EB0, s.aheadCameras) { s.aheadCameras = it }
    }
    SettingsGroup(kt("Mapped warning signs", "Zmapované výstražné značky"),
        footer = kt("Shows signs available in OpenStreetMap for your direction of travel.",
            "Zobrazuje značky, které jsou v OpenStreetMap dostupné pro váš směr jízdy.")) {
        Overpass.ControlKind.entries.filter { it.warning }.forEachIndexed { index, kind ->
            if (index > 0) RowDivider()
            ToggleRow(warningSignLabel(kind), warningSignIcon(kind), 0xA95515, kind in s.roadWarningSigns) { on ->
                s.roadWarningSigns = if (on) s.roadWarningSigns + kind else s.roadWarningSigns - kind
            }
        }
    }
    if (editRoadReports) TripSheet(kt("Waze road reports", "Hlášení Waze na trase"), kt("Done", "Hotovo"), { editRoadReports = false }) {
        val items = listOf(WazeAlert.Kind.POLICE to "Police", WazeAlert.Kind.ACCIDENT to "Crashes",
            WazeAlert.Kind.HAZARD to "Stopped vehicles and hazards", WazeAlert.Kind.WEATHER to "Weather",
            WazeAlert.Kind.ROADWORKS to "Roadworks", WazeAlert.Kind.CLOSURE to "Closures", WazeAlert.Kind.JAM to "Traffic jams")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) {
            SettingsGroup(header = kt("Report types on the strip", "Typy hlášení na liště")) {
                val visible = items.filter { it.first in Waze.shares }
                visible.forEachIndexed { idx, (kind, label) ->
                    if (idx > 0) RowDivider()
                    ToggleRow(label, null, 0, kind in s.roadWazeKinds, leading = { WazeBadge(kind, 26.dp) }) { on ->
                        s.roadWazeKinds = if (on) s.roadWazeKinds + kind else s.roadWazeKinds - kind
                    }
                }
            }
        }
    }
}

@Composable
private fun PinSizeRow(
    title: String,
    percent: Int,
    sample: MapIcons.Sample? = null,
    roadStrip: Boolean = false,
    minPercent: Int = 60,
    maxPercent: Int = 160,
    step: Int = 10,
    save: (Int) -> Unit,
) {
    var value by remember(percent, minPercent, maxPercent) { mutableFloatStateOf(percent.coerceIn(minPercent, maxPercent).toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(localizeLabel(title), modifier = Modifier.weight(1f), color = primaryText)
            Surface(color = interfaceChip, shape = RoundedCornerShape(12.dp)) {
                Text("${value.toInt()}%", modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    color = interfaceAccentText, fontWeight = FontWeight.SemiBold, fontSize = KType.caption)
            }
            if (sample != null) {
                Spacer(Modifier.width(10.dp))
                val shape = RoundedCornerShape(13.dp)
                Box(Modifier.size(64.dp, 55.dp).clip(shape).background(interfaceGround), contentAlignment = Alignment.Center) {
                    MapPinPreview(sample, value.toInt())
                }
            }
        }
        val stepCount = ((maxPercent - minPercent) / step - 1).coerceAtLeast(0)
        Slider(value, { value = it }, valueRange = minPercent.toFloat()..maxPercent.toFloat(), steps = stepCount,
            onValueChangeFinished = { save(kotlin.math.round(value).toInt()) },
            colors = SliderDefaults.colors(thumbColor = interfaceAccentText, activeTrackColor = interfaceAccentText,
                inactiveTrackColor = interfaceChip, activeTickColor = interfaceOnAccent, inactiveTickColor = secondaryText.copy(alpha = 0.55f)),
            modifier = Modifier.semantics { contentDescription = title })
        if (roadStrip) {
            val position = AppSettings.roadStripPosition
            val alignment = when (position) {
                RoadStripPosition.TOP -> Alignment.TopCenter
                RoadStripPosition.BOTTOM -> Alignment.BottomCenter
                RoadStripPosition.LEFT -> Alignment.CenterStart
                RoadStripPosition.RIGHT -> Alignment.CenterEnd
            }
            val vertical = position == RoadStripPosition.LEFT || position == RoadStripPosition.RIGHT
            Box(Modifier.fillMaxWidth().height(if (vertical) 172.dp else 105.dp).clip(RoundedCornerShape(14.dp))) {
                RenderedMapPreview(mapPalette(LocalDark.current), LocalDark.current, Modifier.fillMaxSize())
                Box(Modifier.align(alignment).padding(6.dp)) { RoadAheadPreview(value.toInt()) }
            }
        }
    }
}

private val accentColors = linkedMapOf(
    "Black" to "#000000", "Teal" to "#0F9B8F", "Blue" to "#4289EF", "Indigo" to "#686FE8", "Purple" to "#9B63D5",
    "Rose" to "#CF527F", "Orange" to "#DC7841", "Gold" to "#C79522", "Green" to "#3A9A69",
)
private val lightPanelColors = linkedMapOf(
    "Snow" to "#FFFFFF", "Sky" to "#EDF5FF", "Mint" to "#E5F8F1", "Lavender" to "#F5EEFC",
    "Rose" to "#FFF0F4", "Sand" to "#FFF4E4", "Fog" to "#F1F4F7", "Ice" to "#E8F7FA",
)
private val darkPanelColors = linkedMapOf(
    "Black" to "#000000", "Carbon" to "#111318", "Midnight" to "#0F1522", "Slate" to "#151B24", "Pine" to "#101A17",
    "Amethyst" to "#191421", "Rosewood" to "#1E1418", "Warm stone" to "#1B1715", "Graphite" to "#1A1B1F",
)

@Composable
private fun FullMaterialColorsRow() {
    if (!isM3Expressive()) return
    RowDivider()
    ToggleRow(kt("Full Material 3 colors", "Plné barvy Material 3"), Icons.Filled.Palette,
        0x2B5B7A, AppSettings.fullMaterialColors,
        detail = kt("Tint cards and panels with the accent color.", "Obarvit karty a panely podle akcentu.")) {
        AppSettings.fullMaterialColors = it
    }
}

@Composable
internal fun MapInterfaceColors() {
    val s = AppSettings
    val dark = LocalDark.current
    val available = InterfacePalette.available
    val current = s.interfacePalette.takeIf { it in available } ?: InterfacePalette.KITE
    Column(Modifier.fillMaxWidth().settingsTarget("Overall appearance").padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingLabel(kt("Interface style", "Styl rozhraní"), Icons.Filled.Palette, 0x6D4EB0)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            available.forEach { palette ->
                val selected = current == palette
                val cardShape = RoundedCornerShape(18.dp)
                val (bgPreview, surfacePreview, accentPreview, dockPreview) = when (palette) {
                    InterfacePalette.KITE -> if (dark) listOf(Color(0xFF0B111C), Color(0xFF182234), Color(0xFF68AED6), Color(0xFF1A3549))
                    else listOf(Color(0xFFF2F4F7), Color(0xFFFFFFFF), Color(0xFF2B5B7A), Color(0xFFDCEAF3))
                    InterfacePalette.EXPRESSIVE -> if (dark) listOf(Color(0xFF141218), Color(0xFF2B2930), Color(0xFFD0BCFF), Color(0xFF4A4458))
                    else listOf(Color(0xFFFEF7FF), Color(0xFFF3EDF7), Color(0xFF6750A4), Color(0xFFE8DEF8))
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(if (selected) interfaceAccent.copy(alpha = 0.12f) else interfaceGround.copy(alpha = 0.72f))
                        .border(if (selected) 1.6.dp else 1.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.16f), cardShape)
                        .clickable { s.setOverallAppearance(palette) }
                        .padding(11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Mini live UI preview swatch
                    Column(
                        Modifier
                            .size(width = 62.dp, height = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgPreview)
                            .border(
                                width = 0.7.dp,
                                color = secondaryText.copy(alpha = 0.2f),
                                shape = RoundedCornerShape(12.dp),
                            )
                            .padding(5.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // Top mini card
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(18.dp)
                                .clip(RoundedCornerShape(if (palette == InterfacePalette.EXPRESSIVE) 9.dp else 6.dp))
                                .background(surfacePreview)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(accentPreview))
                            Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(accentPreview.copy(alpha = 0.35f)))
                        }
                        // Bottom mini dock
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(13.dp)
                                .clip(CircleShape)
                                .background(surfacePreview)
                                .padding(horizontal = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            Box(Modifier.size(width = 16.dp, height = 7.dp).clip(CircleShape).background(dockPreview))
                            Box(Modifier.size(5.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.4f)))
                            Box(Modifier.size(5.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.4f)))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(palette.displayName, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = primaryText)
                        Text(palette.subtitle, fontSize = 12.sp, color = secondaryText, lineHeight = 16.sp)
                    }
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (selected) interfaceAccent else Color.Transparent)
                            .border(1.5.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) Icon(Icons.Filled.Check, null, tint = interfaceOnAccent, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
    FullMaterialColorsRow()
    RowDivider()
    MapUiColorRow("Control accent", s.mapUiAccent, accentColors) { s.mapUiAccent = it }
    RowDivider()
    MapUiColorRow("Light interface panels", s.mapUiDayPanel, lightPanelColors) { s.mapUiDayPanel = it }
    RowDivider()
    MapUiColorRow("Dark interface panels", s.mapUiNightPanel, darkPanelColors) { s.mapUiNightPanel = it }
}

@Composable
private fun MapUiColorRow(label: String, current: String?, swatches: Map<String, String>, save: (String?) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).settingsTarget(label).tap { editing = true }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingLabel(label, Icons.Filled.Palette, 0x6D4EB0, Modifier.weight(1f))
        if (current == null) Text(localizeLabel("Default"), color = secondaryText)
        else Box(Modifier.size(24.dp).clip(CircleShape).background(swatchColor(current))
            .border(1.dp, secondaryText, CircleShape))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = secondaryText)
    }
    if (editing) MapColorPicker(label, current ?: swatches.values.first(), swatches, close = { editing = false },
        reset = { save(null); editing = false }, save = { save(it); editing = false })
}

private fun swatchColor(value: String) = Color(android.graphics.Color.parseColor(value))

@Composable
private fun MapPaletteSwatches(palette: MapPalette, dark: Boolean, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(9.dp))) {
        for (field in listOf(MapColor.LAND, MapColor.WATER, MapColor.PARKS, MapColor.STREETS, MapColor.ROUTE)) {
            val value = if (AppSettings.mapboxEnabled) palette.previewColor(field, dark) else palette.libreColor(field, dark)
            Box(Modifier.weight(1f).fillMaxHeight().background(swatchColor(value)))
        }
    }
}

@Composable
private fun MapColorsPage(close: () -> Unit) {
    val s = AppSettings
    val appDark = LocalDark.current
    var dark by remember { mutableStateOf(appDark) }
    var field by remember { mutableStateOf<MapColor?>(null) }
    val palette = mapPalette(dark)
    val presets = MapPalette.presets(dark, wallpaperMapPalette(dark))
    fun apply(value: MapPalette?) = s.setMapPalette(dark, value)
    TripSheet("Map colors", "Done", close) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Segmented(listOf(false, true), dark, { if (it) kt("Night", "Noc") else kt("Day", "Den") }) { dark = it }
            RenderedMapPreview(palette, dark, Modifier.fillMaxWidth()
                .semantics { contentDescription = kt("Selected map colors", "Náhled vybraných barev mapy") })
            val favorites = if (dark) s.savedNightPalettes else s.savedDayPalettes
            fun storePalettes(values: List<MapPalette>) {
                if (dark) s.savedNightPalettes = values else s.savedDayPalettes = values
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(kt("My palettes", "Moje palety"), Modifier.weight(1f), color = primaryText, fontWeight = FontWeight.Bold)
                TextButton(onClick = { storePalettes(listOf(palette) + favorites) }, enabled = palette !in favorites) {
                    Text(if (palette in favorites) kt("Saved", "Uloženo") else kt("Save palette", "Uložit paletu"))
                }
            }
            for (saved in favorites) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MapPaletteSwatches(saved, dark, Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                        .semantics { contentDescription = kt("Apply palette", "Použít paletu") + " " + saved.colors.joinToString() }
                        .tap { apply(saved) })
                    IconButton(onClick = { storePalettes(favorites - saved) }) {
                        Icon(Icons.Filled.DeleteOutline, kt("Remove palette", "Odebrat paletu"), tint = secondaryText)
                    }
                }
            }
            Text(kt("Palettes", "Palety"), color = secondaryText, fontWeight = FontWeight.SemiBold)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.selectableGroup()) {
                for (pair in presets.entries.chunked(2)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        for ((name, preset) in pair) {
                            val selected = palette == preset
                            val shape = RoundedCornerShape(20.dp)
                            Column(Modifier.weight(1f).clip(shape).background(interfaceGround)
                                .border(if (selected) 2.dp else 0.dp, if (selected) interfaceAccent else Color.Transparent, shape)
                                .selectable(selected, role = Role.RadioButton) {
                                    when {
                                        name == MapPalette.EXPRESSIVE_LABEL -> s.setMapColorMode(dark, MapColorMode.EXPRESSIVE)
                                        preset == MapPalette.default(dark) -> s.setMapColorMode(dark, MapColorMode.KITE)
                                        else -> apply(preset)
                                    }
                                }.padding(7.dp)) {
                                MapPaletteSwatches(preset, dark, Modifier.fillMaxWidth().height(29.dp))
                                Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(name, Modifier.weight(1f), color = primaryText,
                                        fontWeight = FontWeight.SemiBold, fontSize = KType.caption)
                                    if (selected) Icon(Icons.Filled.Check, null, modifier = Modifier.size(16.dp), tint = interfaceAccentText)
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            SettingsGroup(header = kt("Custom colors", "Vlastní barvy"), footer = kt("Day and night palettes apply to Mapbox Standard and OpenFreeMap. The route color also applies on satellite.", "Denní a noční palety platí pro Mapbox Standard a OpenFreeMap. Barva trasy platí i na satelitní mapě.")) {
                MapColor.entries.forEachIndexed { idx, color ->
                    if (idx > 0) RowDivider()
                    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).tap { field = color }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(localizeLabel(color.label), Modifier.weight(1f), color = primaryText)
                        Box(Modifier.size(25.dp).clip(CircleShape).background(swatchColor(palette[color]))
                            .border(1.dp, secondaryText, CircleShape))
                    }
                }
            }
            ResetSettingsButton(kt("Reset colors", "Obnovit výchozí barvy")) { apply(null) }
        }
    }
    field?.let { selected ->
        val swatches = presets.map { (name, preset) -> "$name palette" to preset[selected] }.toMap() +
            (if (dark) darkPanelColors else lightPanelColors) + accentColors
        MapColorPicker(localizeLabel(selected.label), palette[selected], swatches, close = { field = null }) {
            apply(palette.change(selected, it))
            field = null
        }
    }
}

@Composable
private fun MapboxSettings() {
    val s = AppSettings
    var editing by remember { mutableStateOf(false) }
    val configured = MapboxDirections.isPublicToken(s.mapboxPublicToken)
    SettingsGroup(header = "Map provider") {
        ToggleRow("Prefer Mapbox", Icons.Outlined.Map, 0x1D4ED8, s.mapboxEnabled,
            detail = kt("Mapbox receives the map area and route coordinates. OpenFreeMap is also available.",
                "Mapbox dostává oblast mapy a souřadnice trasy. K dispozici je i OpenFreeMap.")) { s.mapboxEnabled = it }
        RowDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).settingsTarget("Mapbox public token").tap { editing = true }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Mapbox public token", Icons.Filled.Key, 0x334155, Modifier.weight(1f))
            Text(localizeLabel(if (configured) "Edit" else "Add"), color = secondaryText)
        }
    }
    if (editing) {
        var token by remember { mutableStateOf(s.mapboxPublicToken) }
        val value = token.trim()
        val valid = MapboxDirections.isPublicToken(value)
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(localizeLabel("Mapbox public token")) },
            text = {
                OutlinedTextField(token, { token = it }, label = { Text(localizeLabel("Public access token")) },
                    placeholder = { Text("pk.…") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = value.isNotEmpty() && !valid,
                    supportingText = { Text(localizeLabel("Use a public token from your Mapbox account.")) })
            },
            confirmButton = {
                TextButton(onClick = {
                    s.mapboxPublicToken = value
                    s.mapboxEnabled = true
                    editing = false
                }, enabled = valid) { Text(localizeLabel("Save")) }
            },
            dismissButton = {
                if (configured) TextButton(onClick = { s.mapboxPublicToken = ""; editing = false }) { Text(localizeLabel("Remove")) }
                TextButton(onClick = { editing = false }) { Text(localizeLabel("Cancel")) }
            },
        )
    }
}

internal data class ChoiceOption<T>(
    val value: T,
    val label: String,
    val icon: ImageVector,
)

@Composable
internal fun <T> SettingChoiceCards(
    options: List<ChoiceOption<T>>,
    selected: T,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = LocalHapticFeedback.current
    val rows = if (options.size <= 4) listOf(options) else options.chunked(3)
    val cardShape = RoundedCornerShape(if (expressive) 20.dp else 14.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowOptions ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowOptions.forEach { opt ->
                    val on = opt.value == selected
                    val bg by androidx.compose.animation.animateColorAsState(
                        when {
                            expressive && on -> interfaceAccent.copy(alpha = if (enabled) (if (dark) 0.18f else 0.14f) else 0.08f)
                            expressive -> if (amoled) Color.Black else interfaceSheet
                            on -> interfaceTonal.copy(alpha = if (enabled) 1f else 0.55f)
                            else -> interfaceGround
                        },
                        tween(160),
                        label = "choiceBg",
                    )
                    val stroke by androidx.compose.animation.animateColorAsState(
                        when {
                            expressive && on -> interfaceAccent.copy(alpha = if (enabled) 0.44f else 0.22f)
                            expressive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
                            on -> interfaceAccent.copy(alpha = if (enabled) 0.90f else 0.45f)
                            else -> secondaryText.copy(alpha = 0.22f)
                        },
                        tween(160),
                        label = "choiceBorder",
                    )
                    val ink by androidx.compose.animation.animateColorAsState(
                        when {
                            !enabled -> secondaryText.copy(alpha = 0.5f)
                            on -> interfaceAccentText
                            expressive -> secondaryText
                            else -> primaryText
                        },
                        tween(160),
                        label = "choiceInk",
                    )
                    Surface(
                        color = bg,
                        shape = cardShape,
                        border = BorderStroke(if (on) 1.15.dp else 0.85.dp, stroke),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 66.dp)
                            .clip(cardShape)
                            .let { m ->
                                if (enabled) m.tap {
                                    if (expressive && !on) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(opt.value)
                                } else m
                            }
                            .semantics { this.selected = on; contentDescription = opt.label },
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
                        ) {
                            Icon(opt.icon, null, tint = ink, modifier = Modifier.size(20.dp))
                            Text(
                                opt.label,
                                color = ink,
                                fontSize = 12.sp,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                lineHeight = 14.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Material 3 Expressive segmented pill bar. */
@Composable
fun <T> Segmented(options: List<T>, value: T, label: (T) -> String, set: (T) -> Unit) {
    if (isM3Expressive()) {
        M3SegmentedPill(options = options, selected = value, label = label, onSelect = set)
        return
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(CircleShape)
            .background(interfaceGround)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { o ->
            val on = o == value
            val bg by androidx.compose.animation.animateColorAsState(
                if (on) interfaceHighlight else Color.Transparent,
                tween(160),
                label = "segBg",
            )
            val ink by androidx.compose.animation.animateColorAsState(
                if (on) interfaceOnHighlight else secondaryText,
                tween(160),
                label = "segInk",
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(bg)
                    .tap { set(o) }
                    .semantics { selected = on; contentDescription = label(o) }
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(o),
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlacesSettings(
    model: AppModel,
    openStudio: () -> Unit,
    openIntegrations: () -> Unit,
) {
    val s = AppSettings
    SettingsGroup(
        header = kt("Search", "Vyhledávání"),
        footer = kt(
            "Sets the default source when opening search. You can still switch between Google, Both and OpenStreetMap on the search screen.",
            "Určuje výchozí zdroj při otevření vyhledávání. Přímo ve vyhledávání lze zdroj kdykoli přepnout.",
        ),
    ) {
        val sourceOptions = buildList {
            if (!s.noGoogle) {
                add(ChoiceOption(SearchSource.GOOGLE, SearchSource.GOOGLE.displayName, Icons.Filled.Public))
                add(ChoiceOption(SearchSource.BOTH, SearchSource.BOTH.displayName, Icons.Filled.SelectAll))
            }
            add(ChoiceOption(SearchSource.OSM, "OSM", Icons.Filled.Map))
        }
        val currentSource = if (s.noGoogle) SearchSource.OSM else s.defaultSearchSource
        Column(
            Modifier.fillMaxWidth().settingsTarget("Default search source").padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingLabel(kt("Default search source", "Výchozí zdroj vyhledávání"), Icons.Filled.Search, 0x2563EB)
            SettingChoiceCards(
                options = sourceOptions,
                selected = currentSource,
                onSelect = { picked ->
                    s.defaultSearchSource = picked
                    s.searchSource = picked
                },
            )
        }
        RowDivider()
        Column(Modifier.fillMaxWidth().settingsTarget("Home & Work chips")) {
            ToggleRow(
                kt("Home & Work chips with live ETA", "Rychlé čipy Domů a Práce s časem"),
                Icons.Filled.Home,
                0x0F766E,
                s.quickCommuteChips,
                detail = kt("Shows one-tap Home and Work travel times below the search bar.", "Zobrazí rychlý čas dojezdu Domů a do Práce pod vyhledáváním."),
            ) { s.quickCommuteChips = it }
        }
        RowDivider()
        ToggleRow(
            kt("Categories in one button", "Kategorie v jednom tlačítku"),
            Icons.Filled.Category,
            0x0F766E,
            s.categoryMenu,
            detail = kt("Combines quick search categories into a compact pill.", "Sloučí rychlé kategorie vyhledávání do jednoho tlačítka."),
        ) { s.categoryMenu = it }
        RowDivider()
        ToggleRow(
            kt("Wait for popular times", "Počkat na obvyklou návštěvnost"),
            Icons.Filled.Schedule,
            0x126782,
            s.waitForPopularTimes,
            enabled = !s.noGoogle,
            detail = kt("Retries the exact place if Google omits the visit chart.", "Pokud Google v první odpovědi vynechá graf návštěvnosti, zeptá se znovu."),
        ) { s.waitForPopularTimes = it }
    }
    SettingsGroup(
        header = kt("My places & shortcuts", "Moje místa a zkratky"),
        footer = kt(
            "Synced in launcher icon menu: ${QuickLaunch.syncedCount} shortcuts. Long-press the Kite icon to open them, or tap the pin icon to place one on your home screen.",
            "V menu ikony aplikace: ${QuickLaunch.syncedCount} zkratek. Dlouze podrž ikonu Kite na ploše pro jejich otevření, nebo klepni na špendlík pro připnutí přímo na plochu.",
        ),
    ) {
        val ctx = LocalContext.current
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { model.picking = PickKind.HOME }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Home", Icons.Filled.Home, 0x16A34A, Modifier.weight(1f))
            Text(s.home?.name ?: localizeLabel("Set"), color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
        }
        RowDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).tap { model.picking = PickKind.WORK }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingLabel("Work", Icons.Filled.Work, 0x9333EA, Modifier.weight(1f))
            Text(s.work?.name ?: localizeLabel("Set"), color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
        }
        for (place in s.placeShortcuts) {
            RowDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                SettingLabel(place.name, Icons.Filled.Place, 0x2563EB, Modifier.weight(1f))
                IconButton({
                    if (!runCatching { QuickLaunch.pin(ctx, place) }.getOrDefault(false)) {
                        android.widget.Toast.makeText(
                            ctx,
                            kt("This launcher does not support pinning shortcuts.", "Tento launcher nepodporuje připnutí zkratek na plochu."),
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) {
                    Icon(Icons.Filled.PushPin, kt("Pin to home screen", "Připnout na plochu"), tint = secondaryText, modifier = Modifier.size(19.dp))
                }
                TextButton({ model.shortcutDraft = place }) { Text(localizeLabel("Edit")) }
            }
        }
        RowDivider()
        MapSettingLink(kt("Add shortcut", "Přidat zkratku"), Icons.Filled.Add, 0x16A34A) { model.picking = PickKind.SHORTCUT }
    }
    SettingsGroup(header = kt("Place cards & links", "Vzhled karet a odkazy")) {
        MapSettingLink(
            kt("Place card studio", "Editor karty místa"),
            Icons.Filled.ViewAgenda,
            0x0F766E,
            detail = kt("Card style, top actions, photos grid and blocks", "Styl karty, horní tlačítka, rozložení fotek a bloky"),
            open = openStudio,
        )
        RowDivider()
        MapSettingLink(
            kt("Links & quick search", "Odkazy a systémové hledání"),
            Icons.Filled.Link,
            0x2563EB,
            detail = kt("Open Google Maps links and Quick Search Launcher", "Otevírat odkazy Google Map a Quick Search Launcher"),
            open = openIntegrations,
        )
    }
}

@Composable
private fun PlaceCardStudioSettings() {
    val s = AppSettings
    var studioTab by rememberSaveable { mutableIntStateOf(0) }
    SettingsGroup(
        header = kt("Place card studio", "Editor karty místa"),
        footer = kt(
            "Preview your place card live as you customize the card style, top action buttons, photo layout and visible blocks.",
            "Živý náhled karty místa – upravte si styl karty, horní tlačítka, zobrazení fotek i viditelné bloky.",
        ),
        searchAnchor = "Place card studio",
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaceCardStudioPreview()

            val tabs = listOf(
                Triple(0, kt("Card", "Karta"), Icons.Filled.ViewAgenda),
                Triple(1, kt("Buttons", "Tlačítka"), Icons.Filled.TouchApp),
                Triple(2, kt("Photos", "Fotky"), Icons.Filled.PhotoLibrary),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(interfaceGround)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEach { (idx, label, icon) ->
                    val active = studioTab == idx
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) interfaceSurface else Color.Transparent)
                            .then(if (active) Modifier.border(1.dp, interfaceAccent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)) else Modifier)
                            .clickable { studioTab = idx }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = if (active) interfaceAccentText else secondaryText, modifier = Modifier.size(16.dp))
                        Text(
                            label,
                            color = if (active) interfaceAccentText else secondaryText,
                            fontSize = KType.caption,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }

            when (studioTab) {
                0 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlaceCardStyle.entries.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { style ->
                                    val selected = s.placeCardStyle == style
                                    val subtitle = when (style) {
                                        PlaceCardStyle.FULL -> kt("Balanced classic card", "Vyvážená klasická karta")
                                        PlaceCardStyle.MATERIAL3 -> kt("Soft tonal M3 surfaces", "Tónované plochy Material 3")
                                        PlaceCardStyle.HORIZON -> kt("Frosted glass & sharp pills", "Průsvitné sklo a ostré prvky")
                                        PlaceCardStyle.EDITORIAL -> kt("Airy magazine layout", "Vzdušný magazínový styl")
                                        PlaceCardStyle.BOLD -> kt("Large high-contrast title", "Výrazný velký nadpis")
                                        PlaceCardStyle.COMPACT -> kt("Tighter vertical rhythm", "Úspornější rozložení")
                                        PlaceCardStyle.INK -> kt("Solid title band", "Zvýrazněný název")
                                        PlaceCardStyle.AIR -> kt("Open title and spacing", "Vzdušný nadpis a mezery")
                                        PlaceCardStyle.MINIMAL -> kt("Essentials only", "Jen to nejdůležitější")
                                    }
                                    PlaceStudioTile(
                                        title = kt(style.en, style.cs),
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = { s.placeCardStyle = style },
                                    ) { PlaceCardMiniPreview(style) }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                1 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlaceActionBarStyle.entries.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { barStyle ->
                                    val selected = s.placeActionBarStyle == barStyle
                                    val subtitle = when (barStyle) {
                                        PlaceActionBarStyle.HERO_PILL -> kt("Big primary + Go pill", "Velká Trasa + Jet")
                                        PlaceActionBarStyle.COMPACT_ROW -> kt("All 4 actions in one row", "Všechny 4 akce v řádku")
                                        PlaceActionBarStyle.M3_TONAL -> kt("4 tonal square tiles", "4 tónované dlaždice")
                                        PlaceActionBarStyle.INK -> kt("Squared controls", "Hranatá tlačítka")
                                        PlaceActionBarStyle.AIR -> kt("Outlined circles", "Kruhová tlačítka s obrysem")
                                        PlaceActionBarStyle.BOLD_TOP -> kt("Equal split action bar", "Dělená výrazná lišta")
                                    }
                                    PlaceStudioTile(
                                        title = kt(barStyle.en, barStyle.cs),
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = { s.placeActionBarStyle = barStyle },
                                    ) { PlaceActionMiniPreview(barStyle) }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlacePhotoStyle.entries.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { photoStyle ->
                                    val selected = s.placePhotoStyle == photoStyle
                                    val subtitle = when (photoStyle) {
                                        PlacePhotoStyle.CAROUSEL -> kt("Hero photo + peek", "Velká fotka + náhled")
                                        PlacePhotoStyle.STRIP -> kt("Three equal photos", "Tři stejné fotky v řadě")
                                        PlacePhotoStyle.GRID -> kt("2×2 photo gallery", "Galerie 2×2")
                                        PlacePhotoStyle.HIDDEN -> kt("Text-only clean card", "Bez fotografií")
                                    }
                                    PlaceStudioTile(
                                        title = kt(photoStyle.en, photoStyle.cs),
                                        subtitle = subtitle,
                                        selected = selected,
                                        modifier = Modifier.weight(1f),
                                        onClick = { s.placePhotoStyle = photoStyle },
                                    ) { PlacePhotoMiniPreview(photoStyle) }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        RowDivider()
        ToggleRow(
            kt("Quick actions row", "Řádek rychlých akcí"),
            Icons.Filled.TouchApp,
            0x0F766E,
            s.placeShowActions,
            enabled = s.placeCardStyle != PlaceCardStyle.MINIMAL,
            detail = kt("Call, Website, Save, Share and ETA actions.", "Volat, Web, Uložit, Sdílet a čas jízdy."),
        ) { s.placeShowActions = it }
        if (s.standardMap && s.activeMapboxToken != null) {
            RowDivider()
            ToggleRow(
                kt("3D Flyover button", "Tlačítko 3D Flyover"),
                Icons.Filled.ViewInAr,
                0x2B5B7A,
                s.placeShowFlyover,
                detail = kt("Show the 3D Flyover tour action on place cards.", "Zobrazit tlačítko 3D obletu na kartě místa."),
            ) { s.placeShowFlyover = it }
        }
        RowDivider()
        ToggleRow(
            kt("Fuel prices in header", "Ceny paliv v hlavičce"),
            Icons.Filled.LocalGasStation,
            0xEA580C,
            s.placeShowFuelPrice,
        ) { s.placeShowFuelPrice = it }
        RowDivider()
        ToggleRow(
            kt("Popular times chart", "Graf obvyklé návštěvnosti"),
            Icons.Filled.BarChart,
            0x126782,
            s.placeShowPopularTimes,
            enabled = !s.noGoogle && s.placeCardStyle != PlaceCardStyle.MINIMAL,
        ) { s.placeShowPopularTimes = it }
        RowDivider()
        ToggleRow(
            kt("Opening hours & contact details", "Otevírací doba a kontakty"),
            Icons.Filled.Info,
            0x475569,
            s.placeShowDetails,
        ) { s.placeShowDetails = it }
        RowDivider()
        ToggleRow(
            kt("Place guide", "Průvodce místem"),
            Icons.Filled.AutoAwesome,
            0x7C3AED,
            s.placeShowGuide,
            enabled = s.placeCardStyle != PlaceCardStyle.MINIMAL,
            detail = kt("Story, nearby info and AI assistant on place cards.", "Příběh, okolí a AI průvodce na kartě místa (lze vypnout i se zapnutou AI)."),
        ) { s.placeShowGuide = it }
    }
    ResetSettingsButton(kt("Reset card studio", "Obnovit výchozí")) {
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            s.placeCardStyle = PlaceCardStyle.FULL
            s.placeActionBarStyle = PlaceActionBarStyle.HERO_PILL
            s.placePhotoStyle = PlacePhotoStyle.CAROUSEL
            s.placeShowActions = true
            s.placeShowFlyover = true
            s.placeShowFuelPrice = true
            s.placeShowPopularTimes = true
            s.placeShowDetails = true
            s.placeShowGuide = true
        }
    }
}

@Composable
private fun PlaceStudioTile(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    thumbnail: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) interfaceHighlight else interfaceGround)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.14f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            thumbnail()
            if (selected) Icon(Icons.Filled.CheckCircle, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                color = if (selected) interfaceAccentText else primaryText,
                fontSize = KType.caption,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = secondaryText,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaceCardMiniPreview(style: PlaceCardStyle) {
    val accent = interfaceAccent
    val surface = interfaceSurface
    val shape = RoundedCornerShape(6.dp)
    when (style) {
        PlaceCardStyle.HORIZON -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(Color(0xFF132026)).border(1.dp, Color.White.copy(alpha = 0.28f), shape).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth(0.75f).height(4.dp).clip(CircleShape).background(Color.White))
            Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(3.dp)).background(accent.copy(alpha = 0.8f)))
        }
        PlaceCardStyle.EDITORIAL -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).border(1.dp, secondaryText.copy(alpha = 0.25f), shape).padding(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(3.dp)).background(accent.copy(alpha = 0.28f)))
            Box(Modifier.fillMaxWidth(0.8f).height(4.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.7f)))
            Box(Modifier.fillMaxWidth(0.5f).height(3.dp).clip(CircleShape).background(secondaryText.copy(alpha = 0.45f)))
        }
        PlaceCardStyle.MATERIAL3 -> Column(Modifier.size(44.dp, 26.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth(0.7f).height(4.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.65f)))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                Box(Modifier.size(12.dp, 8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.secondaryContainer))
            }
        }
        PlaceCardStyle.BOLD -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).border(1.2.dp, accent.copy(alpha = 0.65f), shape).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth(0.88f).height(6.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.85f)))
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(accent))
        }
        PlaceCardStyle.COMPACT -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).border(1.dp, secondaryText.copy(alpha = 0.25f), shape).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.fillMaxWidth(0.7f).height(3.5.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.65f)))
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(accent.copy(alpha = 0.75f)))
        }
        PlaceCardStyle.INK, PlaceCardStyle.AIR -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Box(Modifier.fillMaxWidth(.8f).height(if (style == PlaceCardStyle.INK) 9.dp else 4.dp).clip(shape).background(interfaceAccent))
            Box(Modifier.fillMaxWidth(.54f).height(3.dp).clip(shape).background(secondaryText.copy(alpha = .42f)))
        }
        PlaceCardStyle.MINIMAL -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).border(1.dp, secondaryText.copy(alpha = 0.2f), shape).padding(5.dp), verticalArrangement = Arrangement.Center) {
            Box(Modifier.fillMaxWidth(0.65f).height(4.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.65f)))
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth(0.9f).height(5.dp).clip(CircleShape).background(accent))
        }
        PlaceCardStyle.FULL -> Column(Modifier.size(44.dp, 26.dp).clip(shape).background(surface).border(1.dp, secondaryText.copy(alpha = 0.25f), shape).padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.fillMaxWidth(0.8f).height(4.5.dp).clip(CircleShape).background(primaryText.copy(alpha = 0.7f)))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1.3f).height(7.dp).clip(CircleShape).background(accent))
                Box(Modifier.weight(0.7f).height(7.dp).clip(CircleShape).background(interfaceChip))
            }
        }
    }
}

@Composable
private fun PlaceActionMiniPreview(style: PlaceActionBarStyle) {
    val accent = interfaceAccent
    Box(Modifier.size(44.dp, 22.dp), contentAlignment = Alignment.Center) {
        when (style) {
            PlaceActionBarStyle.HERO_PILL -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1.4f).height(11.dp).clip(CircleShape).background(accent))
                Box(Modifier.weight(0.8f).height(11.dp).clip(CircleShape).background(interfaceChip))
            }
            PlaceActionBarStyle.COMPACT_ROW -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.weight(1f).height(10.dp).clip(CircleShape).background(accent))
                Box(Modifier.size(10.dp).clip(CircleShape).background(interfaceChip))
                Box(Modifier.size(10.dp).clip(CircleShape).background(interfaceChip))
            }
            PlaceActionBarStyle.M3_TONAL -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(accent))
                repeat(3) { Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(interfaceChip)) }
            }
            PlaceActionBarStyle.INK, PlaceActionBarStyle.AIR -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val shape = if (style == PlaceActionBarStyle.INK) RoundedCornerShape(2.dp) else CircleShape
                Box(Modifier.weight(1f).height(9.dp).clip(shape).background(accent))
                repeat(3) { Box(Modifier.size(8.dp).border(1.dp, accent, shape)) }
            }
            PlaceActionBarStyle.BOLD_TOP -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(5.dp)).background(accent))
                Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(5.dp)).background(interfaceChip))
            }
        }
    }
}

@Composable
private fun PlacePhotoMiniPreview(style: PlacePhotoStyle) {
    val accent = interfaceAccent.copy(alpha = 0.45f)
    val bg = interfaceChip
    Box(Modifier.size(44.dp, 22.dp), contentAlignment = Alignment.Center) {
        when (style) {
            PlacePhotoStyle.CAROUSEL -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(Modifier.weight(1.8f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(accent))
                Box(Modifier.weight(0.8f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(bg))
            }
            PlacePhotoStyle.STRIP -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(3) { Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(if (it == 0) accent else bg)) }
            }
            PlacePhotoStyle.GRID -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(accent))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(bg))
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(bg))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(accent))
                }
            }
            PlacePhotoStyle.HIDDEN -> Icon(Icons.Filled.VisibilityOff, null, tint = secondaryText, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun PlaceCardStudioPreview() {
    val s = AppSettings
    val cardStyle = s.placeCardStyle
    val actionStyle = s.placeActionBarStyle
    val photoStyle = s.placePhotoStyle
    val isMinimal = cardStyle == PlaceCardStyle.MINIMAL
    val isCompact = cardStyle == PlaceCardStyle.COMPACT
    val isM3 = cardStyle == PlaceCardStyle.MATERIAL3
    val isHorizon = cardStyle == PlaceCardStyle.HORIZON
    val isEditorial = cardStyle == PlaceCardStyle.EDITORIAL
    val isBold = cardStyle == PlaceCardStyle.BOLD
    var demoSaved by remember { mutableStateOf(false) }
    val dark = LocalDark.current
    val sheetBg = when {
        s.amoledDark && dark -> Color(0xFF000000)
        isHorizon -> if (dark) Color(0xFF132026).copy(alpha = 0.94f) else interfaceSheet.copy(alpha = 0.94f)
        isM3 -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> interfaceSheet
    }
    val sheetShape = RoundedCornerShape(
        topStart = if (isHorizon) 20.dp else 24.dp,
        topEnd = if (isHorizon) 20.dp else 24.dp,
        bottomStart = 12.dp,
        bottomEnd = 12.dp,
    )
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f), RoundedCornerShape(18.dp)),
    ) {
        RenderedMapPreview(mapPalette(dark), dark, Modifier.matchParentSize())
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 18.dp, start = 8.dp, end = 8.dp)
                .clip(sheetShape)
                .background(sheetBg)
                .border(1.dp, if (dark) Color.White.copy(alpha = if (s.amoledDark) 0.18f else 0.10f) else Color.Black.copy(alpha = 0.07f), sheetShape)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (isMinimal || isCompact) 7.dp else if (isBold) 11.dp else 9.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(secondaryText.copy(alpha = 0.35f)),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    PlaceCardTitle("ORLEN & Café Olomouc", lines = if (isMinimal || isCompact) 1 else 2, cardStyle = cardStyle)
                }
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(interfaceGround),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, null, tint = secondaryText, modifier = Modifier.size(16.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        kt("4.8 ★ (312) · Fuel & Café · 450 m", "4,8 ★ (312) · Čerpací stanice · 450 m"),
                        fontSize = 12.sp,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        kt("Open · 24 hours", "Otevřeno · 0:00–24:00"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF16A34A),
                        maxLines = 1,
                    )
                    if (s.placeShowFuelPrice) {
                        Row(
                            Modifier
                                .padding(top = 2.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(interfaceAccent.copy(alpha = 0.14f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.LocalGasStation, null, tint = interfaceAccentText, modifier = Modifier.size(13.dp))
                            Text(
                                kt("N95 35.90 CZK (today)", "N95 35,90 Kč · Nafta 35,40 Kč (dnes)"),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = interfaceAccentText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (actionStyle == PlaceActionBarStyle.HERO_PILL) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(interfaceGround).clickable { demoSaved = !demoSaved },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (demoSaved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null, tint = interfaceAccentText, modifier = Modifier.size(17.dp))
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(interfaceGround),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Share, null, tint = interfaceAccentText, modifier = Modifier.size(17.dp))
                    }
                }
            }
            PlaceActionBar(
                actionBarStyle = actionStyle,
                cardStyle = cardStyle,
                saved = demoSaved,
                onDirections = {},
                onGo = {},
                onSave = { demoSaved = !demoSaved },
                onShare = {},
            )
            if (s.placeShowActions && !isMinimal) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        Icons.Filled.Call to kt("Call", "Volat"),
                        Icons.Filled.Public to kt("Website", "Web"),
                        Icons.Filled.DirectionsCar to "4 min",
                    ).forEach { (icon, label) ->
                        Surface(color = interfaceGround, shape = CircleShape) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, null, tint = interfaceAccentText, modifier = Modifier.size(14.dp))
                                Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                            }
                        }
                    }
                }
            }
            if (photoStyle != PlacePhotoStyle.HIDDEN) {
                val photoBgA = interfaceAccent.copy(alpha = 0.22f)
                val photoBgB = interfaceGround
                when (photoStyle) {
                    PlacePhotoStyle.CAROUSEL -> Row(Modifier.fillMaxWidth().height(if (isCompact) 74.dp else 92.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1.9f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(photoBgA), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.PhotoCamera, null, tint = interfaceAccentText.copy(alpha = 0.8f), modifier = Modifier.size(28.dp))
                            Surface(color = Color.Black.copy(alpha = 0.52f), shape = CircleShape, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                                Text("1 / 8", Modifier.padding(horizontal = 7.dp, vertical = 2.dp), fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        Box(Modifier.weight(0.9f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(photoBgB), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.LocalCafe, null, tint = secondaryText.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
                        }
                    }
                    PlacePhotoStyle.STRIP -> Row(Modifier.fillMaxWidth().height(if (isCompact) 58.dp else 68.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(Icons.Filled.PhotoCamera, Icons.Filled.LocalGasStation, Icons.Filled.LocalCafe).forEach { icon ->
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(photoBgB), contentAlignment = Alignment.Center) {
                                Icon(icon, null, tint = interfaceAccentText.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    PlacePhotoStyle.GRID -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(photoBgA), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.PhotoCamera, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                            }
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(photoBgB), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.LocalGasStation, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(photoBgB), contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.LocalCafe, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                            }
                            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(photoBgA), contentAlignment = Alignment.Center) {
                                Text("+5", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                            }
                        }
                    }
                    PlacePhotoStyle.HIDDEN -> Unit
                }
            }
            if (s.placeShowPopularTimes && !s.noGoogle && !isMinimal) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(interfaceGround).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(kt("Popular times", "Obvyklá návštěvnost"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = secondaryText)
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                        val bars = listOf(0.35f, 0.55f, 0.85f, 1f, 0.72f, 0.50f, 0.65f, 0.40f)
                        bars.forEachIndexed { idx, h ->
                            Box(
                                Modifier
                                    .width(7.dp)
                                    .height((22f * h).dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (idx == 3) interfaceAccent else interfaceAccent.copy(alpha = 0.35f)),
                            )
                        }
                    }
                }
            }
            if (s.placeShowDetails) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(interfaceGround).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Schedule, null, tint = interfaceAccentText, modifier = Modifier.size(14.dp))
                    Text("Olomoucká 128 · +420 585 123 456", fontSize = 11.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (s.placeShowGuide && !isMinimal) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(interfaceGround).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(14.dp))
                    Text(kt("Place guide · Story & AI overview", "Průvodce místem · Příběh a AI přehled"), fontSize = 11.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun IntegrationsSettings() {
    val ctx = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var linkStateTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) linkStateTick++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val domainStats = remember(linkStateTick) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            runCatching {
                val mgr = ctx.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
                val state = mgr?.getDomainVerificationUserState(ctx.packageName)
                if (state != null) {
                    val total = state.hostToStateMap.size
                    val enabled = state.hostToStateMap.values.count {
                        it == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_SELECTED ||
                            it == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_VERIFIED
                    }
                    Triple(state.isLinkHandlingAllowed, enabled, total)
                } else null
            }.getOrNull()
        } else null
    }
    val hasGoogleMaps = remember {
        runCatching { ctx.packageManager.getPackageInfo("com.google.android.apps.maps", 0) != null }.getOrDefault(false)
    }
    fun openDefaultLinkSettings(pkg: String) {
        val action = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS
        } else {
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        }
        val intent = android.content.Intent(action, android.net.Uri.parse("package:$pkg"))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }.onFailure {
            runCatching {
                ctx.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$pkg"),
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    SettingsGroup(
        header = kt("Open Google Maps links in Kite", "Otevírat odkazy Google Maps v Kite"),
        footer = kt(
            "Android 12+ requires approving external web links once in system settings. If Google Maps is installed, turn off \"Open supported links\" there too so links open straight in Kite.",
            "Android 12+ vyžaduje jednorázové povolení webových odkazů v systémovém nastavení. Pokud máš v telefonu Google Maps, vypni u nich „Otevírat podporované odkazy“, aby vše otevíral rovnou Kite.",
        ),
        searchAnchor = "Open Google Maps links",
    ) {
        if (domainStats != null) {
            val (allowed, enabled, total) = domainStats
            val active = allowed && enabled > 0
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    if (active) Icons.Filled.CheckCircle else Icons.Filled.Link,
                    null,
                    tint = if (active) Color(0xFF16A34A) else interfaceAccentText,
                    modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        if (active) kt("Active ($enabled/$total domains)", "Aktivní ($enabled/$total domén)")
                        else kt("Not enabled yet", "Zatím nepovoleno"),
                        color = primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = KType.subheadline,
                    )
                    Text(
                        kt("Tap below, then check maps.google.com, maps.app.goo.gl, google.com/maps…",
                            "Klepni níže a zaškrtni maps.google.com, maps.app.goo.gl, maps.google.cz…"),
                        color = secondaryText,
                        fontSize = KType.caption,
                    )
                }
            }
            RowDivider()
        }
        MapSettingLink(
            kt("Enable supported links for Kite", "Povolit podporované odkazy pro Kite"),
            Icons.Filled.OpenInNew,
            0x2563EB,
        ) { openDefaultLinkSettings(ctx.packageName) }
        if (hasGoogleMaps) {
            RowDivider()
            MapSettingLink(
                kt("Turn off default links in Google Maps", "Vypnout výchozí odkazy v Google Maps"),
                Icons.Filled.Settings,
                0x64748B,
            ) { openDefaultLinkSettings("com.google.android.apps.maps") }
        }
    }

    SettingsGroup(
        header = kt("Quick Search Launcher & Text Search", "Vyhledávání z launcheru (Quick Search)"),
        footer = kt(
            "Works in Kvaesitso, Sesame, Lawnchair, Niagara, Kiss or Pixel Search. You can also highlight any address in any app and pick \"Search in Kite\".",
            "Funguje v Kvaesitso, Sesame, Lawnchair, Niagara, Kiss i Pixel Search. V libovolné aplikaci také stačí označit adresu a zvolit „Hledat v Kite“.",
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kt("URL search template", "URL šablona vyhledávání"), color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
                Text("kite://search?q=%s", color = secondaryText, fontSize = KType.caption)
            }
            TextButton({
                ctx.copy("kite://search?q=%s")
                android.widget.Toast.makeText(ctx, kt("Copied", "Zkopírováno"), android.widget.Toast.LENGTH_SHORT).show()
            }) { Text(kt("Copy", "Kopírovat")) }
        }
        RowDivider()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(kt("Standard Android Search Intent", "Standardní Android Search Intent"), color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.subheadline)
                Text("android.intent.action.SEARCH · extra: query · app.kite.driving", color = secondaryText, fontSize = KType.caption)
            }
            TextButton({
                ctx.copy("geo:0,0?q=%s")
                android.widget.Toast.makeText(ctx, kt("Copied geo: template", "Zkopírována geo: šablona"), android.widget.Toast.LENGTH_SHORT).show()
            }) { Text("geo:") }
        }
    }
}

@Composable
private fun BackupSettings(@Suppress("UNUSED_PARAMETER") model: AppModel) {
    val ctx = LocalContext.current
    val exportBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            val payload = BackupManager.exportJson()
            ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(payload) }
            true
        }.getOrDefault(false)
        android.widget.Toast.makeText(
            ctx,
            if (ok) kt("Backup exported", "Záloha uložena") else kt("Backup export failed", "Uložení zálohy se nezdařilo"),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }
    val restoreBackupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val summary = runCatching {
            val raw = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return@runCatching null
            BackupManager.restoreJson(raw)?.also {
                QuickLaunch.sync(ctx.applicationContext, AppSettings.placeShortcuts, AppSettings.home, AppSettings.work, AppSettings.parking)
            }
        }.getOrNull()
        android.widget.Toast.makeText(
            ctx,
            if (summary != null) {
                kt(
                    "Restored ${summary.savedPlaces} places, ${summary.shortcuts} shortcuts, ${summary.savedPlans} plans",
                    "Obnoveno: ${summary.savedPlaces} míst, ${summary.shortcuts} zkratek, ${summary.savedPlans} tras",
                )
            } else kt("Invalid backup file", "Neplatný soubor se zálohou"),
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
    SettingsGroup(
        header = kt("Backup & restore", "Záloha a obnovení dat"),
        footer = kt(
            "Saves your Home/Work, custom shortcuts, favorite stops, saved places, itineraries, vehicle vignettes, and map layout settings into one portable file.",
            "Uloží Domů/Práci, vlastní zkratky, oblíbené zastávky, uložená místa, trasy, dálniční známky i nastavení vzhledu mapy do jednoho souboru.",
        ),
        searchAnchor = "Backup & restore",
    ) {
        MapSettingLink(
            kt("Export backup (.json)", "Exportovat zálohu (.json)"),
            Icons.Filled.FileDownload,
            0x0F766E,
            detail = kt("Create a portable backup file of all saved places and preferences", "Vytvořit přenosný soubor zálohy všech míst a nastavení"),
            showChevron = false,
        ) {
            val date = java.time.LocalDate.now().toString()
            exportBackupLauncher.launch("kite-driving-backup-$date.json")
        }
        RowDivider()
        MapSettingLink(
            kt("Restore from backup", "Obnovit ze zálohy"),
            Icons.Filled.Restore,
            0x2563EB,
            detail = kt("Import a previously saved .json backup file", "Nahrát dříve uložený záložní soubor .json"),
            showChevron = false,
        ) {
            restoreBackupLauncher.launch(arrayOf("application/json", "*/*"))
        }
    }
}

@Composable
private fun PrivacySettings() {
    val s = AppSettings
    SettingsGroup(header = kt("Privacy", "Soukromí")) {
        ToggleRow("Use Kite without Google", Icons.Filled.Lock, 0x475569, s.noGoogle,
            detail = kt("Uses open data for search and place info. Mapbox can still provide maps and routes.",
                "Pro hledání a údaje o místech používá otevřená data. Mapbox může dál poskytovat mapy a trasy.")) { s.noGoogle = it }
    }
}

@Composable
private fun SimpleAppearanceSettings(openFonts: () -> Unit = {}) {
    val s = AppSettings
    if (isM3Expressive()) {
        M3AppearanceCardStack(openFonts = openFonts)
        SettingsGroup(header = kt("Map lighting", "Režim mapy")) {
            Column(Modifier.fillMaxWidth().padding(14.dp).settingsTarget("Map lighting"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingChoiceCards(
                    options = listOf(
                        ChoiceOption(MapStyleMode.SYSTEM, kt("Follow app", "Podle aplikace"), Icons.Filled.SettingsBrightness),
                        ChoiceOption(MapStyleMode.LIGHT, kt("Day", "Denní"), Icons.Filled.LightMode),
                        ChoiceOption(MapStyleMode.DARK, kt("Night", "Noční"), Icons.Filled.DarkMode),
                        ChoiceOption(MapStyleMode.SUN, kt("Sun", "Slunce"), Icons.Filled.WbTwilight),
                    ),
                    selected = s.mapStyleMode,
                    onSelect = { s.mapStyleMode = it },
                )
            }
        }
    } else {
        SettingsGroup(header = kt("App theme", "Barevný režim aplikace")) {
            Column(Modifier.fillMaxWidth().padding(14.dp).settingsTarget("App theme"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingChoiceCards(
                    options = listOf(
                        ChoiceOption(ThemeMode.SYSTEM, kt("System", "Systém"), Icons.Filled.SettingsBrightness),
                        ChoiceOption(ThemeMode.LIGHT, kt("Light", "Světlý"), Icons.Filled.LightMode),
                        ChoiceOption(ThemeMode.DARK, kt("Dark", "Tmavý"), Icons.Filled.DarkMode),
                        ChoiceOption(ThemeMode.BLACK, kt("Pure black", "Čistě černý"), Icons.Filled.Contrast),
                    ),
                    selected = s.theme,
                    onSelect = { s.theme = it },
                )
            }
            RowDivider()
            ToggleRow("AMOLED black", Icons.Filled.DarkMode, 0x26313A, s.amoledDark) { s.amoledDark = it }
            RowDivider()
            Column(Modifier.fillMaxWidth().padding(14.dp).settingsTarget("Map lighting"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(kt("Map lighting", "Režim mapy"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText)
                SettingChoiceCards(
                    options = listOf(
                        ChoiceOption(MapStyleMode.SYSTEM, kt("Follow app", "Podle aplikace"), Icons.Filled.SettingsBrightness),
                        ChoiceOption(MapStyleMode.LIGHT, kt("Day", "Denní"), Icons.Filled.LightMode),
                        ChoiceOption(MapStyleMode.DARK, kt("Night", "Noční"), Icons.Filled.DarkMode),
                        ChoiceOption(MapStyleMode.SUN, kt("Sun", "Slunce"), Icons.Filled.WbTwilight),
                    ),
                    selected = s.mapStyleMode,
                    onSelect = { s.mapStyleMode = it },
                )
            }
        }
        SettingsGroup(header = kt("Style & typography", "Styl a písmo")) {
            PickRow(
                kt("Overall appearance", "Celkový vzhled"),
                Icons.Filled.Palette,
                0x2B5B7A,
                s.interfacePalette,
                InterfacePalette.available,
                { it.displayName },
            ) { s.setOverallAppearance(it) }
            RowDivider()
            MapSettingLink(
                kt("Font in use", "Použité písmo"),
                Icons.Filled.TextFields,
                0x2B5B7A,
                detail = s.appFont.displayName,
                open = openFonts,
            )
        }
    }
    SettingsGroup(header = kt("Settings", "Nastavení")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingLabel(kt("Settings mode", "Režim nastavení"), Icons.Filled.Tune, 0x2563EB)
            Segmented(
                options = listOf(true, false),
                value = s.simpleMode,
                label = { isSimple -> if (isSimple) kt("Simple", "Jednoduché") else kt("Advanced", "Pokročilé") },
            ) {
                s.simpleMode = it
                KiteDebugRecorder.record("M3", "settings_mode_switch", if (it) "simple" else "advanced")
            }
        }
        RowDivider()
        PickRow("Settings icon colors", Icons.Filled.ColorLens, 0x6D4EB0, s.settingsIconColors,
            SettingsIconColors.entries, { it.label }) { s.settingsIconColors = it }
    }
}

@Composable
private fun SimpleNavigationSettings() {
    val s = AppSettings
    SettingsGroup(header = kt("Voice & alerts", "Hlas a upozornění")) {
        ToggleRow(
            kt("Voice guidance", "Hlasová navigace"),
            Icons.AutoMirrored.Filled.VolumeUp,
            0x16A34A,
            s.voice,
            detail = kt("Spoken turn-by-turn directions", "Hlasové pokyny při jízdě i chůzi"),
        ) { s.voice = it }
        RowDivider()
        ToggleRow(
            kt("Say when I'm over the speed limit", "Upozornění na překročení rychlosti"),
            Icons.Filled.Speed,
            0xDC2626,
            s.speedingAlert,
        ) { s.speedingAlert = it }
        RowDivider()
        ToggleRow(
            kt("Speed cameras during guidance", "Radary při navigaci"),
            Icons.Filled.WarningAmber,
            0xD97706,
            s.speedCameras,
        ) { s.speedCameras = it }
        RowDivider()
        ToggleRow(
            kt("Notify before my transit stop", "Hlídač výstupní zastávky MHD"),
            Icons.Filled.DirectionsTransit,
            0x7251A1,
            s.transitExitAlerts,
        ) { s.transitExitAlerts = it }
    }
    SettingsGroup(header = kt("Route preferences", "Preference trasy")) {
        ToggleRow(kt("Avoid tolls", "Vyhnout se mýtu"), Icons.Filled.Toll, 0x0284C7, s.avoidTolls) { s.avoidTolls = it }
        RowDivider()
        ToggleRow(kt("Avoid highways", "Vyhnout se dálnicím"), Icons.Filled.AltRoute, 0x0284C7, s.avoidHighways) { s.avoidHighways = it }
        RowDivider()
        ToggleRow(
            kt("Offer a route without tolls", "Nabízet trasu bez mýta"),
            Icons.Filled.Route,
            0x117575,
            s.offerTollFreeRoute,
        ) { s.offerTollFreeRoute = it }
        RowDivider()
        ToggleRow(
            kt("Weather along the route", "Počasí na trase"),
            Icons.Filled.Cloud,
            0x0EA5E9,
            s.routeWeather,
        ) { s.routeWeather = it }
    }
    SettingsGroup(header = kt("Driving convenience", "Pohodlí při jízdě")) {
        ToggleRow(
            kt("Driving view when I set off", "Jízdní zobrazení po rozjezdu"),
            Icons.Filled.DirectionsCar,
            0x16A34A,
            s.autoDrive,
        ) { s.autoDrive = it }
        RowDivider()
        ToggleRow(
            kt("Parking near destination", "Parkování u cíle"),
            Icons.Filled.LocalParking,
            0x2563EB,
            s.arrivalParking,
        ) { s.arrivalParking = it }
        RowDivider()
        ToggleRow(
            kt("Night mode in tunnels", "Noční režim v tunelech"),
            Icons.Filled.DarkMode,
            0x475569,
            s.tunnelNightMode,
        ) { s.tunnelNightMode = it }
    }
}

@Composable
private fun AboutSettings(openDiagnostics: (() -> Unit)?) {
    val context = LocalContext.current
    var showChanges by rememberSaveable { mutableStateOf(false) }
    var showCredits by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(kt("Kite Driving", "Kite Driving")) {
        Row(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(localizeLabel("Version"), fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
            Text(BuildConfig.VERSION_NAME, color = secondaryText)
        }
        HorizontalDivider()
        ProjectStory()
        RowDivider()
        MapSettingLink(kt("Kite Driving on GitHub", "Kite Driving na GitHubu"), Icons.Filled.Code, 0x475569) {
            context.open(ANDROID_RELEASES)
        }
    }
    SettingsGroup(kt("Project", "Projekt")) {
        MapSettingLink(kt("Changes from Kite", "Změny oproti Kite"), Icons.Filled.List, 0x0F766E) { showChanges = true }
        RowDivider()
        MapSettingLink("Credits and data sources", Icons.Filled.Favorite, 0xAA3863) { showCredits = true }
        RowDivider()
        MapSettingLink(kt("Source code license · GPL-3.0", "Licence zdrojového kódu · GPL-3.0"), Icons.Filled.Info, 0x475569) {
            context.open("$ANDROID_PROJECT/blob/main/LICENSE")
        }
    }
    if (openDiagnostics != null) {
        SettingsGroup(footer = "Makes a small file to send with a bug report.") {
            MapSettingLink("Share diagnostics", Icons.Filled.BugReport, 0x64748B, open = openDiagnostics)
        }
    }
    if (showChanges) ForkChanges { showChanges = false }
    if (showCredits) ProjectCredits { showCredits = false }
}

private fun wazeStatusSummary(status: Waze.Status): String {
    if (!czechUi) return status.summary
    if (status.types.isEmpty()) return "Žádná hlášení"
    return status.types.entries.sortedByDescending { it.value }.joinToString(" · ") { (type, count) ->
        val kind = when (type) {
            "POLICE", "POLICEMAN" -> WazeAlert.Kind.POLICE
            "ACCIDENT" -> WazeAlert.Kind.ACCIDENT
            "HAZARD", "WEATHERHAZARD" -> WazeAlert.Kind.HAZARD
            "ROAD_CLOSED" -> WazeAlert.Kind.CLOSURE
            "JAM" -> WazeAlert.Kind.JAM
            "CONSTRUCTION" -> WazeAlert.Kind.ROADWORKS
            else -> null
        }
        "$count ${kind?.let { wazeLabel(it, count) } ?: "ostatní"}"
    }
}

@Composable
internal fun WazeConnectionStatus() {
    fun statusText(status: Waze.Status?, closures: Boolean): Pair<String, Color> {
        val label = if (closures) kt("Closures", "Uzavírky") else kt("Driver reports", "Hlášení řidičů")
        if (status == null) return "$label · " + kt("Checked at city zoom", "Kontrola po přiblížení na město") to Color.Gray
        val minutes = ((System.currentTimeMillis() - status.atMillis) / 60_000).toInt()
        val time = if (minutes < 1) kt("just now", "právě teď") else kt("$minutes min ago", "před $minutes min")
        val (message, color) = when (status.code) {
            200 -> (if (closures) kt("Reports: ${status.count}", "Počet hlášení: ${status.count}") else wazeStatusSummary(status)) to hex(0x188038)
            0 -> kt("No connection", "Bez připojení") to hex(0xF59E0B)
            401, 403 -> kt("Waze declined the request", "Waze požadavek odmítl") to Color.Red
            440 -> kt("Reconnecting to Waze", "Obnovuje se připojení k Waze") to hex(0xF59E0B)
            -1 -> kt("Unreadable response from Waze", "Odpověď Waze se nepodařilo přečíst") to Color.Red
            else -> kt("Waze error ${status.code}", "Chyba Waze ${status.code}") to hex(0xF59E0B)
        }
        return "$label · $message · $time" to color
    }
    val connection = statusText(Waze.lastStatus, closures = true)
    val live = statusText(WazeLive.lastStatus, closures = false)

    SettingsGroup(kt("Waze connection", "Připojení k Waze"), footer = Waze.lastStatus?.takeIf { it.code != 200 }?.let { kt("Details", "Podrobnosti") + " · " + WazeWeb.note }) {
        for ((text, color) in listOf(connection, live)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Text(text, fontSize = KType.subheadline, color = primaryText)
            }
        }
        Waze.lastStatus?.takeIf { it.code == 200 }?.let { st ->
            RowDivider()
            // What Waze actually sent, so it's easy to see if a kind has gone missing.
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(localizeLabel("Closures, last answer"), fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f))
                Text(wazeStatusSummary(st), fontSize = KType.subheadline, color = secondaryText)
            }
        }
    }
}

/** Settings › Road alerts: which live Waze reports to show and warn about, the police heat map and police aircraft. */
@Composable
private fun WazeSettings() {
    val s = AppSettings
    var remembered by remember { mutableIntStateOf(WazeHistory.all.size) }
    var confirmClear by remember { mutableStateOf(false) }
    val kinds = listOf(
        WazeAlert.Kind.POLICE to "Police and mobile speed traps", WazeAlert.Kind.ACCIDENT to "Crashes",
        WazeAlert.Kind.HAZARD to "Hazards (stopped cars, objects, potholes)", WazeAlert.Kind.WEATHER to "Weather (fog, ice, flooding)",
        WazeAlert.Kind.ROADWORKS to "Roadworks", WazeAlert.Kind.CLOSURE to "Road closures", WazeAlert.Kind.JAM to "Traffic jams reported by drivers",
    )
    val ages = listOf(30 to "30 minutes", 60 to "1 hour", 120 to "2 hours", 240 to "4 hours", 0 to "Keep them all")
    fun whenText(at: Long): String {
        val minutes = ((System.currentTimeMillis() - at) / 60_000).toInt()
        return if (minutes < 1) kt("just now", "právě teď") else kt("$minutes min ago", "před $minutes min")
    }
    SettingsGroup(footer = if (s.noGoogle) "Off while \"Use Kite without Google\" is on, since Waze belongs to Google."
        else "Kite asks Waze for drivers' reports the way the Waze app does, for the map on screen and along your route, with an anonymous account Waze makes for it (no name, email or phone). Closures also come from the Waze live map. Waze sees roughly where you are, anonymously. It doesn't allow other apps to do this, so it may stop working one day.") {
        ToggleRow("Use Waze reports", Icons.Filled.NotificationsActive, 0x0F766E, s.waze, enabled = !s.noGoogle) { s.waze = it }
    }
    if (s.wazeOn) {
        WazeConnectionStatus()
        SettingsGroup("Show and warn about") {
            // Only what Waze still shares: no switches that can't do anything.
            kinds.filter { it.first in Waze.shares }.forEachIndexed { i, (k, label) ->
                if (i > 0) RowDivider()
                ToggleRow(label, null, 0, k in s.wazeKinds, leading = { WazeBadge(k, 26.dp) }) { on ->
                    s.wazeKinds = if (on) s.wazeKinds + k else s.wazeKinds - k
                }
            }
        }
        SettingsGroup("Alerts", "While navigating, a card pops up for reports on your route, only ones made by drivers going your way.") {
            ToggleRow("Show reports on the map", Icons.Filled.Map, 0x2563EB, s.wazeOnMap) { s.wazeOnMap = it }
            RowDivider()
            ToggleRow("Chime and say them while navigating", Icons.AutoMirrored.Filled.VolumeUp, 0x0F766E, s.wazeVoice) { s.wazeVoice = it }
            RowDivider()
            PickRow("Ignore reports older than", Icons.Filled.Schedule, 0x475569, s.wazeMaxAge, ages.map { it.first }, { v -> ages.first { it.first == v }.second }) { s.wazeMaxAge = it }
        }
        if (WazeAlert.Kind.POLICE in Waze.shares) {
            SettingsGroup(footer = "Heat map: density of recent police reports remembered by Kite on the Mapbox map. The classic map uses Highway Radar tiles. Risk score: low, medium or high for the road ahead (counting reports made at this time of day most), from the Waze reports Kite remembers on this phone, for 90 days and never anywhere else.") {
                ToggleRow("Police heat map", Icons.Filled.LocalPolice, 0x1D4ED8, s.wazeHeatmap) { s.wazeHeatmap = it }
                RowDivider()
                ToggleRow("Police risk score while driving", Icons.Filled.Security, 0x1D4ED8, s.policeRisk) { s.policeRisk = it }
                RowDivider()
                Row(Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                    Text(localizeLabel("Police reports remembered"), fontSize = KType.body, color = primaryText, modifier = Modifier.weight(1f))
                    Text("$remembered", color = secondaryText)
                }
                if (remembered > 0) {
                    RowDivider()
                    Text(localizeLabel("Forget them all"), fontSize = KType.body, color = Vela.closed, modifier = Modifier.fillMaxWidth().tap { confirmClear = true }.padding(14.dp))
                }
            }
        }
    }
    SettingsGroup(
        header = kt("Air surveillance", "Vzdušný dohled"),
        footer = kt(
            "While navigating, warns when a police aircraft is within about 10 km, from open flight tracking (adsb.lol), not Waze.",
            "Během navigace upozorní na policejní letadla a vrtulníky v okruhu zhruba 10 km podle otevřených letových dat (adsb.lol), nezávisle na Waze.",
        ),
    ) {
        ToggleRow("Police planes and helicopters", Icons.Filled.Flight, 0x1D4ED8, s.policeAircraft) { s.policeAircraft = it }
    }
    if (confirmClear) {
        AlertDialog(onDismissRequest = { confirmClear = false },
            text = {
                Text(kt(
                    "Forget the $remembered police reports Kite remembered? The risk score starts again from nothing.",
                    "Zapomenout všech $remembered zapamatovaných policejních hlášení? Odhad rizika začne znovu od nuly.",
                ))
            },
            confirmButton = { TextButton({ WazeHistory.clear(); remembered = 0; confirmClear = false }) { Text(localizeLabel("Forget them"), color = Vela.closed) } },
            dismissButton = { TextButton({ confirmClear = false }) { Text(localizeLabel("Cancel")) } })
    }
}

// Choosing home or work

/** Choosing home or work: type an address or postcode, or use where you are now. */
@Composable
fun PlacePicker(model: AppModel, kind: PickKind) {
    val s = AppSettings
    val ctx = LocalContext.current
    val title = when (kind) {
        PickKind.HOME -> kt("Home", "Domů")
        PickKind.WORK -> kt("Work", "Práce")
        PickKind.SHORTCUT -> kt("Shortcut", "Zkratka")
        PickKind.SAVED -> kt("Saved place", "Uložené místo")
    }
    val current = when (kind) {
        PickKind.HOME -> s.home
        PickKind.WORK -> s.work
        PickKind.SHORTCUT, PickKind.SAVED -> null
    }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<Job?>(null) }
    fun close() { model.picking = null }
    fun pick(p: Place) {
        close()
        when (kind) {
            PickKind.HOME -> model.setHome(p)
            PickKind.WORK -> model.setWork(p)
            PickKind.SHORTCUT -> model.nameNewShortcut(p)
            PickKind.SAVED -> {
                s.savePlace(p, emptySet())
                android.widget.Toast.makeText(
                    ctx,
                    kt("Saved ${p.name}", "Uloženo: ${p.name}"),
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** As you type: quick suggestions. On Search: a full search, postcodes included. */
    fun lookUp(text: String, full: Boolean) {
        task?.cancel()
        val q = text.trim()
        if (q.length < 2) { found = emptyList(); searching = false; return }
        searching = true
        val center = model.userLatLng ?: model.viewport.first
        val useGoogle = !s.noGoogle
        task = scope.launch {
            if (!full) delay(300)
            val places = withContext(Dispatchers.IO) {
                if (full) PlaceSearch.search(q, center, 50_000.0, useGoogle).places
                else {
                    var out = listOfNotNull(runCatching { Postcodes.lookup(q) }.getOrNull())
                    if (out.isEmpty() && useGoogle) out = runCatching { GoogleClient.shared.suggest(q, center, 50_000.0).places }.getOrDefault(emptyList())
                    if (out.isEmpty()) out = runCatching { Photon.search(q, center, 10) }.getOrDefault(emptyList())
                    out
                }
            }
            found = places.take(20)
            searching = false
        }
    }

    @Composable
    fun row(p: Place) {
        Row(Modifier.fillMaxWidth().tap { pick(p) }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Filled.Place, null, tint = Vela.closed, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 2)
                p.address?.takeIf { it != p.name }?.let { Text(it, fontSize = 15.sp, color = secondaryText, maxLines = 2) }
            }
            model.userLatLng?.let { Text(Fmt.distance(it.distanceTo(p.location)), fontSize = 15.sp, color = secondaryText) }
        }
    }

    PickerPage(
        when (kind) {
            PickKind.SHORTCUT -> kt("Choose a shortcut location", "Vybrat místo pro zkratku")
            PickKind.SAVED -> kt("Add a saved place", "Přidat uložené místo")
            PickKind.HOME -> kt("Set home", "Nastavit Domů")
            PickKind.WORK -> kt("Set work", "Nastavit Práce")
        },
        ::close,
    ) {
        PickerSearchField(query, { query = it; lookUp(it, false) }, "Address or postcode") { lookUp(query, true) }
        LazyColumn(Modifier.fillMaxSize()) {
            if (query.isBlank()) {
                item {
                    val can = model.userLatLng != null && !locating
                    Row(Modifier.fillMaxWidth().tap {
                        val me = model.userLatLng ?: return@tap
                        if (locating) return@tap
                        locating = true
                        scope.launch {
                            val near = withContext(Dispatchers.IO) { runCatching { Photon.reverse(me) }.getOrNull() }
                            val p = Place(id = "${kind.name.lowercase()}:${me.lat},${me.lng}", name = near?.name ?: title, location = me, source = "osm", address = near?.address)
                            locating = false
                            pick(p)
                        }
                    }.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(Vela.routeBlue.copy(alpha = if (can) 1f else 0.4f)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.MyLocation, null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Text(localizeLabel("Use where I am now"), fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = primaryText.copy(alpha = if (can) 1f else 0.4f), modifier = Modifier.weight(1f))
                        if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                    Text(if (model.location.denied) "Location is off for Kite, so type the address instead." else "Or type the address or postcode above.",
                        fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(horizontal = 18.dp))
                }
                if (current != null) {
                    item { SectionTitle("Now set to") }
                    item { row(current) }
                    item {
                        Row(Modifier.fillMaxWidth().tap { if (kind == PickKind.HOME) model.setHome(null) else model.setWork(null); close() }
                            .padding(horizontal = 18.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.Delete, null, tint = Vela.closed)
                            Text("Remove ${title.lowercase()}", color = Vela.closed)
                        }
                    }
                }
            } else if (found.isNotEmpty()) {
                items(found, key = { it.id }) { row(it) }
            } else if (searching) {
                item {
                    Row(Modifier.padding(18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Text(localizeLabel("Searching…"), color = secondaryText)
                    }
                }
            } else item {
                Text(Connectivity.explain("Nothing found yet. Keep typing, or try the postcode."), color = secondaryText, modifier = Modifier.padding(18.dp))
            }
        }
    }
}
