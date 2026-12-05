@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.unit.Dp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.kite.*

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
    val swatch = savedColor(color)
    val title = if (existing == null) kt("New list", "Nový seznam") else kt("Edit list", "Upravit seznam")
    AlertDialog(
        onDismissRequest = close,
        containerColor = interfaceSheet,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(title, color = primaryText, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SavedGlyphBadge(SavedGlyph.find(icon) ?: SavedGlyph.FOLDER, swatch)
                        Column {
                            Text(name.ifBlank { kt("Your list", "Váš seznam") }, color = primaryText,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(place ?: if (showOnMap) kt("Visible on the map", "Viditelný na mapě")
                                else kt("Shown only in Saved", "Jen v uložených"), color = secondaryText,
                                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text(kt("List name", "Název seznamu")) })
                OutlinedButton({ choosingIcon = true }, Modifier.fillMaxWidth()) {
                    Text(kt("Choose list icon", "Vybrat ikonu seznamu"))
                }
                Text(kt("Pin color", "Barva špendlíků"), color = primaryText, style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PlaceFolder.palette.forEachIndexed { index, hex ->
                        val label = listOf(kt("Green", "Zelená"), kt("Blue", "Modrá"), kt("Orange", "Oranžová"),
                            kt("Red", "Červená"), kt("Purple", "Fialová"), kt("Teal", "Tyrkysová"),
                            kt("Pink", "Růžová"), kt("Slate", "Břidlicová"))[index]
                        val selected = color.equals(hex, ignoreCase = true)
                        Box(Modifier.size(42.dp).selectable(selected, role = Role.RadioButton, onClick = { color = hex })
                            .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                            Surface(color = savedColor(hex), shape = CircleShape, modifier = Modifier.size(30.dp),
                                border = if (selected) BorderStroke(2.dp, primaryText) else null) {
                                if (selected) Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Map, null, Modifier.size(20.dp), tint = interfaceAccentText)
                    Text(kt("Show places on the map", "Zobrazovat místa na mapě"), Modifier.weight(1f), color = primaryText)
                    Switch(showOnMap, { showOnMap = it })
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                save((existing ?: PlaceFolder(name.trim())).copy(
                    name = name.trim(), colorHex = color,
                    icon = icon ?: SavedGlyph.FOLDER.name.takeIf { existing == null }, showOnMap = showOnMap))
            }) { Text(if (existing == null) kt("Create list", "Vytvořit seznam") else localizeLabel("Save")) }
        },
        dismissButton = { TextButton(close) { Text(localizeLabel("Cancel")) } },
    )
    if (choosingIcon) SavedGlyphPicker(icon ?: SavedGlyph.FOLDER.name, swatch, { choosingIcon = false }) {
        icon = it.name
        choosingIcon = false
    }
}

@Composable
internal fun SavedPlaceIconEditor(name: String, current: String?, fallback: SavedGlyph, color: Color,
                                  close: () -> Unit, save: (String?) -> Unit) {
    var icon by rememberSaveable(current) { mutableStateOf(current) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close, containerColor = interfaceSheet, shape = MaterialTheme.shapes.extraLarge,
        title = { Text(kt("Place icon", "Ikona místa"), color = primaryText, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SavedGlyphBadge(SavedGlyph.find(icon) ?: fallback, color)
                    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, color = primaryText,
                        style = MaterialTheme.typography.titleMedium)
                }
                FilterChip(icon == null, { icon = null }, { Text(kt("Use default icon", "Použít výchozí ikonu")) })
                OutlinedButton({ choosingIcon = true }, Modifier.fillMaxWidth()) {
                    Text(kt("Choose icon", "Vybrat ikonu"))
                }
            }
        },
        confirmButton = { Button({ save(icon) }) { Text(localizeLabel("Save")) } },
        dismissButton = { TextButton(close) { Text(localizeLabel("Cancel")) } },
    )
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
