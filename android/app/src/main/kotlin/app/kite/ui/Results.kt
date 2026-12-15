@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import coil.compose.AsyncImage

@Composable
fun ResultsPeek(model: AppModel) {
    val expressive = isM3Expressive()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val title = model.resultsTitle.replaceFirstChar { it.uppercase() }
    val countLabel = "${model.visibleResults.size} ${kt("results", "výsledků")}"
    val firstCategory = model.results.firstOrNull()?.category ?: model.resultsTitle
    val (catIcon, catHex) = remember(firstCategory, model.resultsTitle, model.results) {
        if (FuelPrices.isFuelRequest(model.resultsTitle) || model.results.any(FuelPrices::isStation)) {
            Icons.Filled.LocalGasStation to 0xEA580CL
        } else {
            m3PlaceVisual(firstCategory)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 2.dp, bottom = 10.dp + navBottom),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (expressive) {
            M3IconBadge(catIcon, catHex, size = 38.dp, iconSize = 19.dp)
        }
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    model.detent = SheetDetent.HALF
                    model.nudgeCameraForSheetDetent(SheetDetent.HALF)
                }
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                title,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                countLabel,
                fontSize = KType.caption,
                fontWeight = FontWeight.Medium,
                color = secondaryText,
                maxLines = 1,
            )
        }
        if (expressive) {
            M3TopCircleButton(Icons.Filled.KeyboardArrowUp, kt("Expand results", "Rozbalit výsledky")) {
                model.detent = SheetDetent.HALF
                model.nudgeCameraForSheetDetent(SheetDetent.HALF)
            }
            M3TopCircleButton(Icons.Filled.Close, kt("Close results", "Zavřít výsledky")) {
                model.clearSearch()
            }
        } else {
            CircleIconButton(Icons.Filled.KeyboardArrowUp, description = kt("Expand results", "Rozbalit výsledky")) {
                model.detent = SheetDetent.HALF
                model.nudgeCameraForSheetDetent(SheetDetent.HALF)
            }
            CircleIconButton(Icons.Filled.Close, description = kt("Close results", "Zavřít výsledky")) {
                model.clearSearch()
            }
        }
    }
}

@Composable
fun ResultsHeader(model: AppModel) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(model.resultsTitle.replaceFirstChar { it.uppercase() }, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
                    color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${model.visibleResults.size} ${kt("results", "výsledků")}", fontSize = KType.subheadline, color = secondaryText)
            }
            val expressive = isM3Expressive()
            if (expressive) {
                if (model.detent != SheetDetent.PEEK) {
                    M3TopCircleButton(Icons.Filled.Map, kt("All results on map", "Všechny výsledky na mapě"),
                        onClick = model::showBrowseResultsOnMap)
                }
                val expanded = model.detent == SheetDetent.FULL
                M3TopCircleButton(if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    if (expanded) "Show more map" else "Expand results") {
                    model.detent = if (expanded) SheetDetent.HALF else SheetDetent.FULL
                }
                M3TopCircleButton(Icons.Filled.Close, "Close results") { model.clearSearch() }
            } else {
                if (model.detent != SheetDetent.PEEK) {
                    CircleIconButton(Icons.Filled.Map, description = kt("All results on map", "Všechny výsledky na mapě"),
                        onClick = model::showBrowseResultsOnMap)
                }
                val expanded = model.detent == SheetDetent.FULL
                CircleIconButton(if (expanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    description = if (expanded) "Show more map" else "Expand results") {
                    model.detent = if (expanded) SheetDetent.HALF else SheetDetent.FULL
                }
                CircleIconButton(Icons.Filled.Close, description = "Close results") { model.clearSearch() }
            }
        }
        val hasPriceData = model.results.any { it.priceLevel != null || !it.priceText.isNullOrBlank() } || model.enrichingPrices
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChipLabel(kt("Open now", "Otevřeno"), model.openNowOnly, menu = false) { model.openNowOnly = !model.openNowOnly; model.mapTick++ }
            var openSort by remember { mutableStateOf(false) }
            Box {
                FilterChipLabel(
                    if (model.sort == SortMode.RELEVANCE) kt("Sort", "Seřadit") else model.sort.label,
                    model.sort != SortMode.RELEVANCE,
                    menu = true,
                ) { openSort = true }
                DropdownMenu(expanded = openSort, onDismissRequest = { openSort = false }) {
                    val sortChoices = SortMode.entries.filter { hasPriceData || (it != SortMode.PRICE_LOW && it != SortMode.PRICE_HIGH) }
                    sortChoices.forEach { m ->
                        DropdownMenuItem(text = { Text(m.label) }, onClick = { model.sort = m; model.mapTick++; openSort = false },
                            trailingIcon = { if (model.sort == m) Icon(Icons.Filled.Check, null) })
                    }
                }
            }
            if (hasPriceData) {
                var openPrice by remember { mutableStateOf(false) }
                val activeLevel = model.priceFilter
                Box {
                    FilterChipLabel(
                        activeLevel?.let { "$".repeat(it) } ?: kt("Price", "Cena"),
                        activeLevel != null,
                        menu = true,
                    ) { openPrice = true }
                    DropdownMenu(expanded = openPrice, onDismissRequest = { openPrice = false }) {
                        DropdownMenuItem(
                            text = { Text(kt("All prices", "Všechny ceny")) },
                            onClick = { model.priceFilter = null; model.mapTick++; openPrice = false },
                            trailingIcon = { if (activeLevel == null) Icon(Icons.Filled.Check, null) },
                        )
                        listOf(
                            1 to "$ · ${kt("Inexpensive", "Levná")}",
                            2 to "$$ · ${kt("Moderate", "Střední")}",
                            3 to "$$$ · ${kt("Pricey", "Dražší")}",
                            4 to "$$$$ · ${kt("Luxury", "Luxusní")}",
                        ).forEach { (lvl, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { model.priceFilter = lvl; model.mapTick++; openPrice = false },
                                trailingIcon = { if (activeLevel == lvl) Icon(Icons.Filled.Check, null) },
                            )
                        }
                    }
                }
            }
            FilterChipLabel(kt("Rating 4.0+", "Hodnocení 4,0+"), model.rating4Only, menu = false) { model.rating4Only = !model.rating4Only; model.mapTick++ }
        }
    }
}

@Composable
fun FilterChipLabel(title: String, on: Boolean, menu: Boolean, onClick: () -> Unit) {
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val bg = when {
        expressive && on -> interfaceAccent.copy(alpha = if (dark) 0.19f else 0.15f)
        expressive -> if (amoled) Color.Black else interfaceSheet
        on -> interfaceAccent
        else -> interfaceGround
    }
    val borderColor = when {
        expressive && on -> interfaceAccent.copy(alpha = 0.40f)
        expressive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
        on -> Color.Transparent
        else -> secondaryText.copy(alpha = 0.28f)
    }
    val fg = when {
        expressive && on -> interfaceAccentText
        expressive -> secondaryText
        on -> interfaceOnAccent
        else -> primaryText
    }
    Row(
        Modifier.height(if (expressive) 40.dp else 44.dp).clip(CircleShape)
            .background(bg)
            .border(BorderStroke(if (expressive && on) 1.dp else 0.85.dp, borderColor), CircleShape)
            .tap {
                if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                onClick()
            }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (on && !menu) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = fg)
        Text(title, fontSize = if (expressive) 14.sp else KType.body, fontWeight = FontWeight.SemiBold, color = fg)
        if (menu) Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp), tint = fg)
    }
}

@Composable
fun ResultsList(model: AppModel, modifier: Modifier = Modifier,
                list: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState()) {
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = navBottom + 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (model.visibleResults.isEmpty() && model.results.isNotEmpty()) {
                item {
                    Text("Nothing here matches these filters. Turn one off to see more.", fontSize = KType.body, color = secondaryText,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 20.dp))
                }
            }
            items(model.visibleResults, key = { it.id }) { p ->
                ResultRow(model, p)
            }
        }
        // Screenshot run only: the list scrolled with the sheet full height, and a label saying which.
        if (DemoScript.step == "listscroll") {
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(6000); list.scrollToItem(4) }
            val atTop = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
            Text(if (atTop) "list at top" else "list scrolled", fontSize = KType.caption, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 80.dp).clip(CircleShape).background(Color.Red).padding(6.dp))
        }
    }
}

@Composable
fun ResultRow(model: AppModel, place: Place) {
    val expressive = isM3Expressive()
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val fuelPrice = remember(place.id, place.fuelPrice, model.searchFuelQuotes[place.id]) {
        if (!FuelPrices.isStation(place)) null
        else model.searchFuelQuotes[place.id]?.labels?.joinToString(" · ")
            ?: place.fuelPrice.takeUnless { AppSettings.noGoogle }
    }
    val shape = RoundedCornerShape(if (expressive) 24.dp else 18.dp)
    Surface(
        shape = shape,
        color = if (expressive && amoled) Color.Black else if (expressive) interfaceSurface else interfaceGround,
        border = if (expressive) BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        PlaceResultSummary(
            place,
            onOpen = {
                if (expressive) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                model.select(place)
            },
            here = model.userLatLng,
            supporting = {
                if (!fuelPrice.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(top = 3.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.LocalGasStation, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(14.dp))
                            Text(
                                fuelPrice,
                                fontSize = KType.caption,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
        ) {
            if (expressive) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f))
                        .border(0.85.dp, interfaceAccent.copy(alpha = 0.36f), CircleShape)
                        .tap {
                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            model.selected = place
                            model.openDirections(place)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Directions, "Directions to ${place.name}", tint = interfaceAccentText, modifier = Modifier.size(20.dp))
                }
            } else {
                FilledIconButton(
                    onClick = { model.selected = place; model.openDirections(place) },
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = interfaceAccent, contentColor = interfaceOnAccent),
                    modifier = Modifier.size(48.dp),
                ) { Icon(Icons.Filled.Directions, "Directions to ${place.name}") }
            }
        }
    }
}

@Composable
internal fun PlaceResultSummary(
    place: Place,
    onOpen: () -> Unit,
    here: LatLng? = null,
    mapNumber: Int? = null,
    mapSelected: Boolean = false,
    openLabel: String? = null,
    supporting: @Composable ColumnScope.() -> Unit = {},
    action: @Composable () -> Unit,
) {
    val expressive = isM3Expressive()
    val photo = place.photoUrls.firstOrNull { !AppSettings.noGoogle || !isGooglePhoto(it) }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = openLabel, onClick = onOpen)
        .padding(12.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
        if (photo != null) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(if (expressive) 16.dp else 12.dp)).background(interfaceSurface), contentAlignment = Alignment.Center) {
                AsyncImage(photo, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                if (mapNumber != null) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomStart).padding(3.dp),
                        shape = CircleShape,
                        color = interfaceAccent,
                        contentColor = interfaceOnAccent,
                    ) {
                        Box(Modifier.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center) {
                            Text(mapNumber.toString(), fontSize = KType.caption, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        } else if (expressive) {
            val (catIcon, catHex) = remember(place.category, place.name) { m3PlaceVisual(place.category ?: place.name) }
            Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                M3IconBadge(catIcon, catHex, size = 44.dp, iconSize = 21.dp)
                if (mapNumber != null) {
                    Surface(
                        modifier = Modifier.align(Alignment.BottomEnd),
                        shape = CircleShape,
                        color = if (mapSelected) interfaceAccent else interfaceSheet,
                        contentColor = if (mapSelected) interfaceOnAccent else interfaceAccentText,
                        border = BorderStroke(1.dp, if (mapSelected) interfaceAccent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    ) {
                        Box(Modifier.defaultMinSize(minWidth = 20.dp, minHeight = 20.dp).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
                            Text(mapNumber.toString(), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        } else if (mapNumber != null) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(interfaceSurface), contentAlignment = Alignment.Center) {
                Surface(
                    shape = CircleShape,
                    color = if (mapSelected) interfaceAccent else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (mapSelected) interfaceOnAccent else MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Box(Modifier.defaultMinSize(minWidth = 32.dp, minHeight = 32.dp).padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center) {
                        Text(mapNumber.toString(), fontSize = KType.caption, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(place.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = primaryText,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (place.rating != null || place.priceLevel != null || !place.priceText.isNullOrBlank()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    place.rating?.let { rating ->
                        Surface(
                            color = Vela.star.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Star, null, tint = Vela.star, modifier = Modifier.size(14.dp))
                                Text(
                                    String.format(java.util.Locale.US, "%.1f", rating),
                                    fontSize = KType.caption,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = primaryText,
                                )
                            }
                        }
                        place.reviewCount?.let { count ->
                            Text(
                                "${Fmt.count(count)} ${kt("reviews", "hodnocení")}",
                                fontSize = KType.caption,
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText.copy(alpha = 0.85f),
                                maxLines = 1,
                            )
                        }
                    }
                    val symbols = place.priceSymbols
                    val rawPrice = place.priceText?.trim()?.takeIf { it.isNotEmpty() }
                    val priceLabel = when {
                        symbols != null && rawPrice != null && rawPrice.any(Char::isDigit) -> "$symbols · $rawPrice"
                        rawPrice != null && rawPrice.any(Char::isDigit) -> rawPrice
                        symbols != null -> symbols
                        rawPrice != null -> rawPrice
                        else -> null
                    }
                    if (priceLabel != null) {
                        val dark = LocalDark.current
                        val ink = if (dark) Vela.openDark else Vela.open
                        Surface(
                            color = ink.copy(alpha = 0.15f),
                            shape = RoundedCornerShape(7.dp),
                        ) {
                            Text(
                                priceLabel,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                fontSize = KType.caption,
                                fontWeight = FontWeight.Bold,
                                color = ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            PlaceMetaLine(place, showStars = false, here = here, showDistance = mapNumber == null, showRating = false, showPrice = false)
            place.address?.let {
                Text(it, fontSize = KType.footnote, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StatusText(place, fontSize = KType.footnote)
            supporting()
        }
        action()
    }
}
