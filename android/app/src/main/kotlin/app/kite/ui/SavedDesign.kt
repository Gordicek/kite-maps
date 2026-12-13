@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.unit.Dp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.kite.*
import app.kite.core.Place

internal fun savedColor(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color(0xFF0F9D58))

@Composable
internal fun SavedIcon(glyph: SavedGlyph, size: Dp, color: Color) {
    val vector = glyph.vector
    if (vector != null) Icon(vector, null, Modifier.size(size), tint = color)
    else if (glyph.symbol != null) {
        val symbol = remember(glyph) { requireNotNull(glyph.symbol) }
        val ink = remember(color) {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.toArgb()
                typeface = SavedGlyph.typeface
                textAlign = android.graphics.Paint.Align.CENTER
            }
        }
        Canvas(Modifier.size(size)) {
            ink.textSize = this.size.minDimension
            drawContext.canvas.nativeCanvas.drawText(symbol, this.size.width / 2,
                (this.size.height - ink.ascent() - ink.descent()) / 2, ink)
        }
    }
}

@Composable
internal fun SavedGlyphBadge(glyph: SavedGlyph, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.size(42.dp), color = color.copy(alpha = 0.16f), shape = CircleShape) {
        Box(contentAlignment = Alignment.Center) {
            SavedIcon(glyph, 22.dp, color)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedListEditor(
    existing: PlaceFolder?, place: String? = null, defaultColor: String,
    close: () -> Unit, save: (PlaceFolder) -> Unit,
) {
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var color by rememberSaveable(existing?.id) { mutableStateOf(existing?.colorHex ?: defaultColor) }
    var icon by rememberSaveable(existing?.id) { mutableStateOf(existing?.icon) }
    var showOnMap by rememberSaveable(existing?.id) { mutableStateOf(existing?.showOnMap ?: true) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    var pickingCustomColor by rememberSaveable { mutableStateOf(false) }
    val swatch = savedColor(color)
    val title = if (existing == null) kt("New list", "Nový seznam") else kt("Edit list", "Upravit seznam")
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current

    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = sheetState,
        containerColor = interfaceSheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText)
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SavedGlyphBadge(SavedGlyph.find(icon) ?: SavedGlyph.FOLDER, swatch)
                    Column(Modifier.weight(1f)) {
                        Text(
                            name.ifBlank { kt("Your list", "Váš seznam") },
                            color = primaryText,
                            fontSize = KType.callout,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            place ?: if (showOnMap) kt("Visible on the map", "Viditelný na mapě")
                            else kt("Shown only in Saved", "Jen v uložených"),
                            color = secondaryText,
                            fontSize = KType.caption,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FilledTonalButton(
                        onClick = { choosingIcon = true },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(kt("Icon", "Ikona"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(80) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                label = { Text(kt("List name", "Název seznamu")) },
            )
            Text(kt("Pin color", "Barva špendlíků"), color = secondaryText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceFolder.palette.forEachIndexed { index, hex ->
                    val label = listOf(kt("Green", "Zelená"), kt("Blue", "Modrá"), kt("Orange", "Oranžová"),
                        kt("Red", "Červená"), kt("Purple", "Fialová"), kt("Teal", "Tyrkysová"),
                        kt("Pink", "Růžová"), kt("Slate", "Břidlicová"))[index]
                    val selected = color.equals(hex, ignoreCase = true)
                    Box(
                        Modifier
                            .size(40.dp)
                            .selectable(selected, role = Role.RadioButton, onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                color = hex
                            })
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = savedColor(hex),
                            shape = CircleShape,
                            modifier = Modifier.size(34.dp),
                            border = if (selected) BorderStroke(2.5.dp, primaryText) else null,
                        ) {
                            if (selected) Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = Color.White)
                            }
                        }
                    }
                }
                val isCustom = PlaceFolder.palette.none { it.equals(color, ignoreCase = true) }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            pickingCustomColor = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = if (isCustom) swatch else MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = CircleShape,
                        modifier = Modifier.size(34.dp),
                        border = BorderStroke(if (isCustom) 2.5.dp else 1.dp, if (isCustom) primaryText else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (isCustom) Icons.Filled.Edit else Icons.Filled.Add,
                                kt("Custom color", "Vlastní barva"),
                                Modifier.size(17.dp),
                                tint = if (isCustom) Color.White else primaryText,
                            )
                        }
                    }
                }
            }
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showOnMap = !showOnMap }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    M3IconBadge(Icons.Filled.Map, 0x2563EB, size = 34.dp, iconSize = 18.dp)
                    Text(kt("Show places on the map", "Zobrazovat místa na mapě"), Modifier.weight(1f), color = primaryText, fontWeight = FontWeight.Medium)
                    M3ExpressiveSwitch(showOnMap) { showOnMap = it }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = close,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Text(localizeLabel("Cancel"), fontWeight = FontWeight.SemiBold)
                }
                Button(
                    enabled = name.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.weight(1.4f).height(48.dp),
                    onClick = {
                        save((existing ?: PlaceFolder(name.trim())).copy(
                            name = name.trim(), colorHex = color,
                            icon = icon ?: SavedGlyph.FOLDER.name.takeIf { existing == null }, showOnMap = showOnMap))
                    },
                ) {
                    Text(if (existing == null) kt("Create list", "Vytvořit seznam") else localizeLabel("Save"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (choosingIcon) SavedGlyphPicker(icon ?: SavedGlyph.FOLDER.name, swatch, { choosingIcon = false }) {
        icon = it.name
        choosingIcon = false
    }
    if (pickingCustomColor) {
        MapColorPicker(
            title = kt("List pin color", "Barva špendlíků seznamu"),
            initial = color.takeIf(MapPalette::isColor) ?: defaultColor,
            swatches = PlaceFolder.palette.mapIndexed { i, h -> "Color ${i + 1}" to h }.toMap(),
            close = { pickingCustomColor = false },
            save = { hex ->
                color = hex
                pickingCustomColor = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedPlaceIconEditor(name: String, current: String?, fallback: SavedGlyph, color: Color,
                                  close: () -> Unit, save: (String?) -> Unit) {
    var icon by rememberSaveable(current) { mutableStateOf(current) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = sheetState,
        containerColor = interfaceSheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(kt("Place icon", "Ikona místa"), fontSize = KType.title3, fontWeight = FontWeight.Bold, color = primaryText)
            Surface(
                color = interfaceSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SavedGlyphBadge(SavedGlyph.find(icon) ?: fallback, color)
                    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, color = primaryText,
                        fontSize = KType.callout, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = icon == null,
                    onClick = { icon = null },
                    label = { Text(kt("Default icon", "Výchozí ikona")) },
                    shape = CircleShape,
                )
                FilledTonalButton(
                    onClick = { choosingIcon = true },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(kt("Choose icon", "Vybrat ikonu"), fontWeight = FontWeight.SemiBold)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(close, shape = CircleShape, modifier = Modifier.weight(1f).height(46.dp)) {
                    Text(localizeLabel("Cancel"))
                }
                Button({ save(icon) }, shape = CircleShape, modifier = Modifier.weight(1.3f).height(46.dp)) {
                    Text(localizeLabel("Save"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (choosingIcon) SavedGlyphPicker(icon, color, { choosingIcon = false }) {
        icon = it.name
        choosingIcon = false
    }
}

@Composable
private fun SavedGlyphPicker(selected: String?, color: Color, close: () -> Unit, onClick: (SavedGlyph) -> Unit) {
    TripSheet(kt("Choose icon", "Vybrat ikonu"), kt("Close", "Zavřít"), close) {
        var query by rememberSaveable { mutableStateOf("") }
        val catalog by produceState<List<SavedGlyph>?>(null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SavedGlyph.catalog }
        }
        val matches by produceState(emptyList<SavedGlyph>(), catalog, query) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val terms = app.kite.core.Place.fold(query.trim()).split(Regex("""\s+""")).filter(String::isNotBlank)
                if (terms.isEmpty()) catalog.orEmpty()
                else catalog.orEmpty().filter { glyph -> terms.all(glyph.searchText::contains) }
            }
        }
        OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth().padding(12.dp),
            singleLine = true, label = { Text(kt("Find an icon", "Vyhledat ikonu")) },
            leadingIcon = { Icon(Icons.Filled.Search, null) })
        when {
            catalog == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            matches.isEmpty() -> Text(kt("No matching icons", "Žádné odpovídající ikony"),
                Modifier.padding(12.dp), color = secondaryText)
            else -> key(query) {
                LazyVerticalGrid(columns = GridCells.Adaptive(49.dp), modifier = Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(matches, key = SavedGlyph::name) { glyph ->
                        val active = glyph.name == selected
                        Surface(
                            modifier = Modifier.size(46.dp).selectable(active, role = Role.RadioButton, onClick = { onClick(glyph) })
                                .semantics { contentDescription = glyph.title },
                            shape = MaterialTheme.shapes.medium,
                            color = if (active) color.copy(alpha = 0.21f) else interfaceSurface,
                            border = if (active) BorderStroke(1.5.dp, color) else null,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                SavedIcon(glyph, 24.dp, if (active) color else primaryText)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Computes balanced bento row sizes for custom shortcuts placed below the 2-column Home + Work row,
 * guaranteeing zero empty holes for any total count (2, 3, 4, 5, 6, 7, ...).
 */
internal fun shortcutBentoRowSizes(customCount: Int): List<Int> {
    if (customCount <= 0) return emptyList()
    if (customCount == 1) return listOf(1)
    if (customCount == 2) return listOf(2)
    if (customCount == 3) return listOf(3)
    if (customCount == 4) return listOf(2, 2)
    val rows = ArrayList<Int>()
    var rem = customCount
    while (rem > 0) {
        when {
            rem == 4 -> {
                rows += 2
                rows += 2
                rem = 0
            }
            rem == 2 -> {
                rows += 2
                rem = 0
            }
            rem == 1 -> {
                rows += 1
                rem = 0
            }
            else -> {
                rows += 3
                rem -= 3
            }
        }
    }
    return rows
}

private fun <T> List<T>.swapped(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    val copy = toMutableList()
    val item = copy.removeAt(from)
    copy.add(to, item)
    return copy
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SavedShortcutsBento(
    model: AppModel,
    home: Place?,
    work: Place?,
    shortcuts: List<Place>,
    onGo: (Place) -> Unit,
    onShow: (Place) -> Unit,
    onDistance: (Place) -> String?,
    onReorder: (List<Place>) -> Unit,
    onAddShortcut: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val ctx = LocalContext.current
    val s = model.settings
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black

    Column(Modifier.fillMaxWidth().padding(bottom = if (expressive) 0.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!expressive) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(kt("Quick places", "Zkratky"), fontSize = KType.headline, fontWeight = FontWeight.Bold, color = primaryText)
                    if (shortcuts.size > 1) {
                        Text(
                            kt("Hold & drag", "Podrž a přetáhni"),
                            fontSize = KType.caption,
                            color = secondaryText,
                        )
                    }
                }
                TextButton(onAddShortcut, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Icon(Icons.Filled.Add, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(kt("Shortcut", "Zkratka"), fontSize = KType.footnote, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BentoAnchorTile(
                icon = Icons.Filled.Home,
                color = Color(0xFF2B5B7A),
                colorHex = 0x2563EB,
                title = kt("Home", "Domů"),
                place = home,
                distance = home?.let(onDistance),
                onClick = { if (home != null) onGo(home) else model.picking = PickKind.HOME },
                onChange = { model.picking = PickKind.HOME },
                onShow = { home?.let(onShow) },
            )
            BentoAnchorTile(
                icon = Icons.Filled.Work,
                color = Color(0xFF6366F1),
                colorHex = 0x8B5CF6,
                title = kt("Work", "Práce"),
                place = work,
                distance = work?.let(onDistance),
                onClick = { if (work != null) onGo(work) else model.picking = PickKind.WORK },
                onChange = { model.picking = PickKind.WORK },
                onShow = { work?.let(onShow) },
            )
        }

        if (shortcuts.isNotEmpty()) {
            val rowSizes = remember(shortcuts.size) { shortcutBentoRowSizes(shortcuts.size) }
            val boundsMap = remember { mutableStateMapOf<String, Rect>() }
            var draggingId by remember { mutableStateOf<String?>(null) }
            var dragOffset by remember { mutableStateOf(Offset.Zero) }
            val latestShortcuts by rememberUpdatedState(shortcuts)
            val canDrag = shortcuts.size > 1

            LaunchedEffect(shortcuts.map { it.id }) {
                val ids = shortcuts.mapTo(HashSet()) { it.id }
                boundsMap.keys.toList().forEach { if (it !in ids) boundsMap.remove(it) }
                if (draggingId != null && draggingId !in ids) {
                    draggingId = null
                    dragOffset = Offset.Zero
                }
            }

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                var cursor = 0
                for (rowCount in rowSizes) {
                    val rowSlice = shortcuts.subList(cursor, (cursor + rowCount).coerceAtMost(shortcuts.size))
                    cursor += rowSlice.size
                    val rowHasDrag = rowSlice.any { it.id == draggingId }
                    Row(
                        Modifier.fillMaxWidth().zIndex(if (rowHasDrag) 10f else 0f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        for (sc in rowSlice) {
                            key(sc.id) {
                                val isDragging = draggingId == sc.id
                                var menuOpen by remember(sc.id) { mutableStateOf(false) }
                                val tileModifier = Modifier
                                    .weight(1f)
                                    .zIndex(if (isDragging) 12f else 0f)
                                    .onGloballyPositioned { coords ->
                                        if (!isDragging) {
                                            boundsMap[sc.id] = coords.boundsInRoot()
                                        }
                                    }
                                    .graphicsLayer {
                                        if (isDragging) {
                                            translationX = dragOffset.x
                                            translationY = dragOffset.y
                                            scaleX = 1.04f
                                            scaleY = 1.04f
                                            shadowElevation = 18f
                                        }
                                    }
                                    .pointerInput(sc.id, canDrag) {
                                        if (!canDrag) return@pointerInput
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                draggingId = sc.id
                                                dragOffset = Offset.Zero
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragEnd = {
                                                draggingId = null
                                                dragOffset = Offset.Zero
                                            },
                                            onDragCancel = {
                                                draggingId = null
                                                dragOffset = Offset.Zero
                                            },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                dragOffset += amount
                                                val myRect = boundsMap[sc.id] ?: return@detectDragGesturesAfterLongPress
                                                val center = myRect.center + dragOffset
                                                val target = boundsMap.entries.firstOrNull { (otherId, rect) ->
                                                    otherId != sc.id && rect.contains(center)
                                                }
                                                if (target != null) {
                                                    val current = latestShortcuts
                                                    val fromIdx = current.indexOfFirst { it.id == sc.id }
                                                    val toIdx = current.indexOfFirst { it.id == target.key }
                                                    if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                                        val delta = target.value.center - myRect.center
                                                        onReorder(current.swapped(fromIdx, toIdx))
                                                        boundsMap[sc.id] = target.value
                                                        boundsMap[target.key] = myRect
                                                        dragOffset -= delta
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            },
                                        )
                                    }

                                Box(tileModifier) {
                                    val border = when {
                                        isDragging -> BorderStroke(1.5.dp, interfaceAccent)
                                        expressive -> BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f))
                                        else -> null
                                    }
                                    val tileShape = RoundedCornerShape(if (expressive) 22.dp else 18.dp)
                                    val tileBg = if (expressive && amoled) Color.Black else interfaceSurface
                                    val (scIcon, scHex) = remember(sc.name, sc.category) { m3PlaceVisual(sc.category ?: sc.name, Icons.Filled.Place, 0x0F766E) }
                                    if (rowCount == 1) {
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(tileShape)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (expressive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onGo(sc)
                                                    },
                                                    onLongClick = if (!canDrag) ({ menuOpen = true }) else null,
                                                ),
                                            color = tileBg,
                                            shape = tileShape,
                                            border = border,
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                if (expressive) {
                                                    M3IconBadge(scIcon, scHex, size = 38.dp, iconSize = 19.dp)
                                                } else {
                                                    Box(
                                                        Modifier.size(40.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.16f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(Icons.Filled.Place, null, tint = interfaceAccentText, modifier = Modifier.size(21.dp))
                                                    }
                                                }
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(sc.name, fontSize = KType.callout, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        onDistance(sc) ?: sc.address ?: kt("Shortcut", "Zkratka"),
                                                        fontSize = KType.footnote,
                                                        color = secondaryText,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Box(
                                                    Modifier.size(38.dp).clip(CircleShape)
                                                        .background(if (expressive) interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f) else interfaceAccent)
                                                        .clickable {
                                                            if (expressive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            onGo(sc)
                                                        },
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(Icons.Filled.Navigation, kt("Go", "Jet"), tint = if (expressive) interfaceAccentText else interfaceOnAccent, modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                                                    Icon(Icons.Filled.MoreVert, kt("Options", "Možnosti"), tint = secondaryText, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    } else {
                                        val compact = rowCount >= 3
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = if (compact) 96.dp else 104.dp)
                                                .clip(tileShape)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (expressive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        onGo(sc)
                                                    },
                                                    onLongClick = if (!canDrag) ({ menuOpen = true }) else null,
                                                ),
                                            color = tileBg,
                                            shape = tileShape,
                                            border = border,
                                        ) {
                                            Column(
                                                Modifier.fillMaxWidth().padding(if (compact) 10.dp else 12.dp),
                                                verticalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.Top,
                                                ) {
                                                    if (expressive) {
                                                        M3IconBadge(scIcon, scHex, size = if (compact) 34.dp else 38.dp, iconSize = if (compact) 17.dp else 19.dp)
                                                    } else {
                                                        Box(
                                                            Modifier
                                                                .size(if (compact) 34.dp else 38.dp)
                                                                .clip(CircleShape)
                                                                .background(interfaceAccent.copy(alpha = 0.16f)),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Icon(
                                                                Icons.Filled.Place,
                                                                null,
                                                                tint = interfaceAccentText,
                                                                modifier = Modifier.size(if (compact) 18.dp else 20.dp),
                                                            )
                                                        }
                                                    }
                                                    Box(
                                                        Modifier
                                                            .size(28.dp)
                                                            .clip(CircleShape)
                                                            .clickable { menuOpen = true },
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            Icons.Filled.MoreVert,
                                                            kt("Options", "Možnosti"),
                                                            tint = secondaryText.copy(alpha = 0.72f),
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                }
                                                Spacer(Modifier.height(if (compact) 6.dp else 10.dp))
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        sc.name,
                                                        fontSize = if (compact) KType.footnote else KType.subheadline,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = primaryText,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        onDistance(sc) ?: kt("Shortcut", "Zkratka"),
                                                        fontSize = KType.caption,
                                                        color = secondaryText,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    DropdownMenu(menuOpen, { menuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text(kt("Show on map", "Zobrazit na mapě")) },
                                            leadingIcon = { Icon(Icons.Filled.Map, null) },
                                            onClick = { menuOpen = false; onShow(sc) },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(localizeLabel("Rename")) },
                                            leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                            onClick = { menuOpen = false; model.shortcutDraft = sc },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(kt("Add to home screen", "Přidat na plochu")) },
                                            leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                                            onClick = {
                                                menuOpen = false
                                                if (!runCatching { QuickLaunch.pin(ctx, sc) }.getOrDefault(false)) {
                                                    android.widget.Toast.makeText(
                                                        ctx,
                                                        kt("This launcher does not support pinning shortcuts.", "Tento launcher nepodporuje připínání zkratek."),
                                                        android.widget.Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(localizeLabel("Remove")) },
                                            leadingIcon = { Icon(Icons.Filled.Delete, null) },
                                            onClick = {
                                                menuOpen = false
                                                s.placeShortcuts = s.placeShortcuts.filterNot { it.id == sc.id }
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
        if (expressive) {
            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAddShortcut()
                },
                shape = CircleShape,
                color = interfaceAccent.copy(alpha = if (dark) 0.16f else 0.12f),
                border = BorderStroke(0.85.dp, interfaceAccent.copy(alpha = 0.34f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                    Text(kt("Add shortcut", "Přidat zkratku"), fontSize = KType.footnote, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.BentoAnchorTile(
    icon: ImageVector,
    color: Color,
    colorHex: Long = 0x2563EB,
    title: String,
    place: Place?,
    distance: String?,
    onClick: () -> Unit,
    onChange: () -> Unit,
    onShow: () -> Unit,
) {
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(if (expressive) 22.dp else 18.dp)
    Box(Modifier.weight(1f)) {
        Surface(
            color = if (expressive && amoled) Color.Black else interfaceSurface,
            shape = shape,
            border = if (expressive) BorderStroke(0.9.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.52f)) else null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 104.dp)
                .clip(shape)
                .combinedClickable(
                    onClick = {
                        if (expressive) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                    onLongClick = { if (place != null) menu = true },
                ),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    if (expressive) {
                        M3IconBadge(icon, colorHex, size = 38.dp, iconSize = 19.dp)
                    } else {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (place == null) color.copy(alpha = 0.16f) else color),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, null, tint = if (place == null) color else Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (place != null) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).clickable { menu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.MoreVert, kt("Options", "Možnosti"), tint = secondaryText.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        distance ?: place?.address ?: (if (place == null) kt("Set", "Nastavit") else ""),
                        fontSize = KType.caption,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(
                text = { Text(kt("Show on map", "Zobrazit na mapě")) },
                leadingIcon = { Icon(Icons.Filled.Map, null) },
                onClick = { menu = false; onShow() },
            )
            DropdownMenuItem(
                text = { Text(kt("Change ${title.lowercase()}", "Změnit $title")) },
                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = { menu = false; onChange() },
            )
        }
    }
}

/** Reorderable folders group with long-press + vertical drag and haptic feedback. */
@Composable
internal fun ReorderableFolderList(
    folders: List<PlaceFolder>,
    reorderEnabled: Boolean,
    onOpenFolder: (String) -> Unit,
    onToggleVisibility: (PlaceFolder) -> Unit,
    onReorder: (List<PlaceFolder>) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val canDrag = reorderEnabled && folders.size > 1
    val rowBounds = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableStateOf(0f) }
    val latestFolders by rememberUpdatedState(folders)

    LaunchedEffect(folders.map { it.id }) {
        val ids = folders.mapTo(HashSet()) { it.id }
        rowBounds.keys.toList().forEach { if (it !in ids) rowBounds.remove(it) }
        if (draggingId != null && draggingId !in ids) {
            draggingId = null
            dragY = 0f
        }
    }

    val expressive = isM3Expressive()
    val dark = LocalDark.current
    Column(
        if (expressive) Modifier.fillMaxWidth()
        else Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(interfaceSurface),
    ) {
        folders.forEachIndexed { index, list ->
            key(list.id) {
                val isDragging = draggingId == list.id
                if (index > 0 && !isDragging) {
                    HorizontalDivider(
                        Modifier.padding(start = 66.dp),
                        color = secondaryText.copy(alpha = 0.12f),
                    )
                }
                val swatch = savedColor(list.colorHex)
                val visLabel = if (list.showOnMap) kt("On map", "Na mapě") else kt("Hidden", "Skryto")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 10f else 0f)
                        .onGloballyPositioned { coords ->
                            if (!isDragging) {
                                val b = coords.boundsInParent()
                                rowBounds[list.id] = b.top to b.bottom
                            }
                        }
                        .graphicsLayer {
                            if (isDragging) {
                                translationY = dragY
                                scaleX = 1.02f
                                scaleY = 1.02f
                                shadowElevation = 14f
                            }
                        }
                        .background(if (isDragging) interfaceAccent.copy(alpha = 0.10f) else Color.Transparent)
                        .pointerInput(list.id, canDrag) {
                            if (!canDrag) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    draggingId = list.id
                                    dragY = 0f
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDragEnd = {
                                    draggingId = null
                                    dragY = 0f
                                },
                                onDragCancel = {
                                    draggingId = null
                                    dragY = 0f
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    dragY += amount.y
                                    val mySpan = rowBounds[list.id] ?: return@detectDragGesturesAfterLongPress
                                    val myCenterY = (mySpan.first + mySpan.second) / 2f + dragY
                                    val target = rowBounds.entries.firstOrNull { (otherId, span) ->
                                        otherId != list.id && myCenterY in span.first..span.second
                                    }
                                    if (target != null) {
                                        val current = latestFolders
                                        val fromIdx = current.indexOfFirst { it.id == list.id }
                                        val toIdx = current.indexOfFirst { it.id == target.key }
                                        if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                            val targetCenter = (target.value.first + target.value.second) / 2f
                                            val origCenter = (mySpan.first + mySpan.second) / 2f
                                            onReorder(current.swapped(fromIdx, toIdx))
                                            rowBounds[list.id] = target.value
                                            rowBounds[target.key] = mySpan
                                            dragY -= (targetCenter - origCenter)
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                },
                            )
                        }
                        .clickable(enabled = !isDragging) { onOpenFolder(list.id) }
                        .padding(start = if (canDrag) 8.dp else 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (canDrag) {
                        Icon(
                            Icons.Filled.DragIndicator,
                            kt("Drag to reorder", "Přetáhnout pro změnu pořadí"),
                            tint = if (isDragging) interfaceAccentText else secondaryText.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    val (folderBg, folderTint) = if (expressive && list.showOnMap) {
                        when (AppSettings.settingsIconColors) {
                            SettingsIconColors.COLORFUL -> swatch.copy(alpha = if (dark) 0.24f else 0.15f) to swatch
                            else -> m3IconColors(0x8B5CF6)
                        }
                    } else if (list.showOnMap) swatch.copy(alpha = 0.16f) to swatch
                    else interfaceGround to secondaryText
                    Box(
                        Modifier
                            .size(if (expressive) 38.dp else 40.dp)
                            .clip(CircleShape)
                            .background(folderBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        SavedIcon(
                            SavedGlyph.find(list.icon) ?: SavedGlyph.FOLDER,
                            19.dp,
                            folderTint,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            list.name,
                            fontSize = KType.callout,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            kt("${list.members.size} places · $visLabel", "${list.members.size} míst · $visLabel"),
                            fontSize = KType.footnote,
                            color = secondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onToggleVisibility(list) }) {
                        Icon(
                            if (list.showOnMap) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                            if (list.showOnMap) kt("Hide on map", "Skrýt na mapě") else kt("Show on map", "Zobrazit na mapě"),
                            tint = if (list.showOnMap) primaryText else secondaryText.copy(alpha = 0.48f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        null,
                        tint = secondaryText.copy(alpha = 0.55f),
                        modifier = Modifier.padding(end = 6.dp).size(20.dp),
                    )
                }
            }
        }
    }
}
