@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.kite.*
import app.kite.core.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private val LH_PHOTO_REGEX = Regex("^https://lh\\d+\\.")
private val PHOTO_SIZE_REGEX = Regex("=w\\d+-h\\d+")

@Composable
internal fun PlaceCardTitle(name: String, lines: Int, cardStyle: PlaceCardStyle = AppSettings.placeCardStyle) {
    val (size, lineH, weight) = when (cardStyle) {
        PlaceCardStyle.INK -> Triple(26.sp, 30.sp, FontWeight.Black)
        PlaceCardStyle.AIR -> Triple(24.sp, 30.sp, FontWeight.Medium)
        PlaceCardStyle.BOLD -> Triple(27.sp, 31.sp, FontWeight.Black)
        PlaceCardStyle.EDITORIAL -> Triple(26.sp, 30.sp, FontWeight.Bold)
        PlaceCardStyle.HORIZON -> Triple(24.sp, 28.sp, FontWeight.ExtraBold)
        PlaceCardStyle.MATERIAL3 -> Triple(23.sp, 27.sp, FontWeight.Bold)
        PlaceCardStyle.COMPACT, PlaceCardStyle.MINIMAL -> Triple(21.sp, 25.sp, FontWeight.Bold)
        PlaceCardStyle.FULL -> Triple(25.sp, 29.sp, FontWeight.ExtraBold)
    }
    val titleModifier = when (cardStyle) {
        PlaceCardStyle.INK -> Modifier.clip(RoundedCornerShape(9.dp)).background(interfaceAccent).padding(horizontal = 10.dp, vertical = 4.dp)
        PlaceCardStyle.AIR -> Modifier.padding(vertical = 6.dp)
        else -> Modifier
    }
    Text(name, titleModifier, fontSize = size, lineHeight = lineH, fontWeight = weight,
        color = when (cardStyle) {
            PlaceCardStyle.INK -> interfaceOnAccent
            PlaceCardStyle.AIR -> interfaceAccentText
            else -> primaryText
        }, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun PlaceActionBar(
    actionBarStyle: PlaceActionBarStyle,
    cardStyle: PlaceCardStyle,
    saved: Boolean,
    onDirections: () -> Unit,
    onGo: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    shareMenu: @Composable () -> Unit = {},
) {
    val isM3 = cardStyle == PlaceCardStyle.MATERIAL3
    val isHorizon = cardStyle == PlaceCardStyle.HORIZON
    val isEditorial = cardStyle == PlaceCardStyle.EDITORIAL
    val isBold = cardStyle == PlaceCardStyle.BOLD
    val isCompact = cardStyle == PlaceCardStyle.COMPACT || cardStyle == PlaceCardStyle.MINIMAL
    val pillShape = when {
        cardStyle == PlaceCardStyle.INK -> RoundedCornerShape(10.dp)
        cardStyle == PlaceCardStyle.AIR -> CircleShape
        isM3 -> RoundedCornerShape(18.dp)
        isHorizon -> RoundedCornerShape(14.dp)
        else -> CircleShape
    }
    val tileShape = RoundedCornerShape(if (isHorizon) 14.dp else 16.dp)
    val tonalBg = when {
        isM3 -> MaterialTheme.colorScheme.secondaryContainer
        isHorizon -> interfaceChip
        isEditorial -> interfaceSurface
        else -> interfaceGround
    }
    val tonalInk = if (isM3) MaterialTheme.colorScheme.onSecondaryContainer else interfaceAccentText
    when (actionBarStyle) {
        PlaceActionBarStyle.INK, PlaceActionBarStyle.AIR -> {
            val ink = actionBarStyle == PlaceActionBarStyle.INK
            val shape = if (ink) RoundedCornerShape(10.dp) else CircleShape
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(if (ink) 4.dp else 8.dp)) {
                @Composable
                fun RowScope.action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, primary: Boolean = false,
                                    menu: @Composable () -> Unit = {}, run: () -> Unit) {
                    Box(if (primary) Modifier.weight(1f) else Modifier.width(48.dp)) {
                        Surface(onClick = run, modifier = Modifier.fillMaxWidth().height(50.dp), shape = shape,
                            color = if (primary) interfaceAccent else if (ink) interfaceTonal else interfaceSheet,
                            contentColor = if (primary) interfaceOnAccent else interfaceAccentText,
                            border = if (primary || ink) null else androidx.compose.foundation.BorderStroke(1.dp, interfaceAccent.copy(alpha = .40f))) {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, if (primary) null else label, modifier = Modifier.size(22.dp))
                                if (primary) Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                            }
                        }
                        menu()
                    }
                }
                action(Icons.Filled.Directions, kt("Route", "Trasa"), true, run = onDirections)
                action(Icons.Filled.Navigation, kt("Go", "Jet"), run = onGo)
                action(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, kt("Save", "Uložit"), run = onSave)
                action(Icons.Filled.Share, kt("Share", "Sdílet"), menu = shareMenu, run = onShare)
            }
        }
        PlaceActionBarStyle.HERO_PILL -> {
            val h = if (isBold) 58.dp else if (isCompact) 48.dp else 54.dp
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.weight(1f).heightIn(min = h).clip(pillShape).background(interfaceAccent).clickable(onClick = onDirections),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Directions, null, tint = interfaceOnAccent, modifier = Modifier.size(if (isBold) 26.dp else 23.dp))
                    Text(localizeLabel("Directions"), fontSize = if (isCompact) 18.sp else 20.sp, fontWeight = FontWeight.ExtraBold, color = interfaceOnAccent, maxLines = 1)
                }
                Row(
                    Modifier.heightIn(min = h).glossCard(pillShape).clickable(onClick = onGo).padding(horizontal = 22.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Navigation, null, tint = tonalInk, modifier = Modifier.size(21.dp))
                    Text(localizeLabel("Go"), fontSize = if (isCompact) 18.sp else 20.sp, fontWeight = FontWeight.ExtraBold, color = tonalInk, maxLines = 1)
                }
            }
        }
        PlaceActionBarStyle.COMPACT_ROW -> {
            val h = 44.dp
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).height(h).clip(pillShape).background(interfaceAccent).clickable(onClick = onDirections).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Directions, null, tint = interfaceOnAccent, modifier = Modifier.size(20.dp))
                    Text(localizeLabel("Directions"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent, maxLines = 1)
                }
                Row(
                    Modifier.height(h).clip(pillShape).background(tonalBg).clickable(onClick = onGo).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Navigation, null, tint = tonalInk, modifier = Modifier.size(18.dp))
                    Text(localizeLabel("Go"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tonalInk, maxLines = 1)
                }
                Box(
                    Modifier.size(h).clip(pillShape).background(if (saved) interfaceAccent.copy(alpha = 0.16f) else tonalBg).clickable(onClick = onSave),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null, tint = if (saved) interfaceAccentText else secondaryText, modifier = Modifier.size(20.dp))
                }
                Box {
                    Box(Modifier.size(h).clip(pillShape).background(tonalBg).clickable(onClick = onShare), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Share, null, tint = tonalInk, modifier = Modifier.size(19.dp))
                    }
                    shareMenu()
                }
            }
        }
        PlaceActionBarStyle.M3_TONAL -> {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(1f).clip(tileShape).background(interfaceAccent).clickable(onClick = onDirections).padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Directions, null, tint = interfaceOnAccent, modifier = Modifier.size(22.dp))
                    Text(localizeLabel("Directions"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = interfaceOnAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(
                    Modifier.weight(1f).clip(tileShape).background(tonalBg).clickable(onClick = onGo).padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.Navigation, null, tint = tonalInk, modifier = Modifier.size(22.dp))
                    Text(localizeLabel("Go"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tonalInk, maxLines = 1)
                }
                val saveBg = if (saved) interfaceAccent.copy(alpha = 0.18f) else tonalBg
                val saveTint = if (saved) interfaceAccentText else tonalInk
                Column(
                    Modifier.weight(1f).clip(tileShape).background(saveBg).clickable(onClick = onSave).padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null, tint = saveTint, modifier = Modifier.size(22.dp))
                    Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = saveTint, maxLines = 1)
                }
                Box(Modifier.weight(1f)) {
                    Column(
                        Modifier.fillMaxWidth().clip(tileShape).background(tonalBg).clickable(onClick = onShare).padding(vertical = 10.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Filled.Share, null, tint = tonalInk, modifier = Modifier.size(22.dp))
                        Text(kt("Share", "Sdílet"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tonalInk, maxLines = 1)
                    }
                    shareMenu()
                }
            }
        }
        PlaceActionBarStyle.BOLD_TOP -> {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().height(54.dp).clip(pillShape).background(interfaceAccent).clickable(onClick = onDirections),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Directions, null, tint = interfaceOnAccent, modifier = Modifier.size(25.dp))
                    Text(localizeLabel("Directions"), fontSize = 19.sp, fontWeight = FontWeight.Black, color = interfaceOnAccent, maxLines = 1)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(1.25f).height(42.dp).clip(tileShape).background(tonalBg).clickable(onClick = onGo),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Navigation, null, tint = tonalInk, modifier = Modifier.size(18.dp))
                        Text(localizeLabel("Go"), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = tonalInk, maxLines = 1)
                    }
                    Row(
                        Modifier.weight(1f).height(42.dp).clip(tileShape)
                            .background(if (saved) interfaceAccent.copy(alpha = 0.16f) else tonalBg)
                            .clickable(onClick = onSave),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null, tint = if (saved) interfaceAccentText else tonalInk, modifier = Modifier.size(18.dp))
                        Text(if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (saved) interfaceAccentText else tonalInk, maxLines = 1)
                    }
                    Box(Modifier.weight(1f)) {
                        Row(
                            Modifier.fillMaxWidth().height(42.dp).clip(tileShape).background(tonalBg).clickable(onClick = onShare),
                            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Share, null, tint = tonalInk, modifier = Modifier.size(18.dp))
                            Text(kt("Share", "Sdílet"), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = tonalInk, maxLines = 1)
                        }
                        shareMenu()
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlacePeek(model: AppModel, place: Place) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { model.detent = SheetDetent.HALF }
            .padding(vertical = 7.dp)) {
            PlaceCardTitle(place.name, lines = 1)
            PlaceMetaLine(place, showStars = false, here = model.userLatLng)
        }
        if (place.id == model.settings.parking?.id) {
            CircleIconButton(Icons.Outlined.Cancel, description = kt("Clear parking spot", "Smazat parkování")) { model.clearParking() }
        }
        CircleIconButton(Icons.Filled.Directions, description = localizeLabel("Directions")) { model.openDirections(place) }
        CircleIconButton(Icons.Filled.Close, description = localizeLabel("Close place")) { model.closePlace(restoreViewport = false) }
    }
}

@Composable
fun PlaceHeader(model: AppModel, place: Place, onClose: () -> Unit = { model.closePlace() }) {
    val ctx = LocalContext.current
    var share by remember(place.id) { mutableStateOf(false) }
    var chooseLists by remember(place.id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                Copyable(place.name) {
                    PlaceCardTitle(place.name, lines = 2)
                }
            }
            if (place.id == model.settings.parking?.id) {
                TextButton(onClick = { model.clearParking() }) {
                    Icon(Icons.Outlined.Cancel, null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(kt("Clear spot", "Smazat"), color = interfaceAccentText, fontWeight = FontWeight.Bold)
                }
            }
            CircleIconButton(Icons.Filled.Close, description = localizeLabel("Close place")) { onClose() }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.clickable(enabled = place.rating != null) {
                    model.showReviews = place.id
                    model.detent = SheetDetent.FULL
                }) { PlaceMetaLine(place, showStars = false, here = model.userLatLng) }
                StatusText(place)
                val headerIsFuel = remember(place.id, place.category, place.name, place.fuelStation) { FuelPrices.isStation(place) }
                var headerFuel by remember(place.id) { mutableStateOf(FuelPrices.cachedWebQuote(place.id) ?: model.searchFuelQuotes[place.id]) }
                LaunchedEffect(place.id, place.featureId, headerIsFuel) {
                    if (!headerIsFuel) return@LaunchedEffect
                    delay(140)
                    val fetched = withContext(Dispatchers.IO) {
                        runCatching { FuelPrices.quotes(listOf(place), forceRefresh = true)[place.id] }.getOrNull()
                    }
                    if (fetched != null) {
                        headerFuel = fetched
                        FuelPrices.putWebQuote(place.id, fetched)
                    }
                    val isStale = fetched == null || (System.currentTimeMillis() / 1000 - fetched.updatedSeconds) > 36 * 3600L
                    val cid = place.featureId?.let(GooglePlaceMedia::cid)
                    if (isStale && FuelPrices.cachedWebQuote("web:${place.id}") == null && !AppSettings.noGoogle && cid != null) {
                        val live = runCatching {
                            GoogleWebSession.fetchFuelPrices(ctx, "https://www.google.com/maps?cid=$cid")
                        }.getOrNull()
                        if (live != null) {
                            headerFuel = live
                            FuelPrices.putWebQuote(place.id, live)
                            FuelPrices.putWebQuote("web:${place.id}", live)
                        }
                    }
                }
                val headerFuelText = remember(place.fuelPrice, headerFuel, model.searchFuelQuotes[place.id]) {
                    val q = headerFuel ?: FuelPrices.cachedWebQuote(place.id) ?: model.searchFuelQuotes[place.id]
                    when {
                        q != null && q.labels.isNotEmpty() -> {
                            val date = if (q.updatedSeconds > 0L) {
                                runCatching {
                                    val zone = java.time.ZoneId.systemDefault()
                                    val d = java.time.Instant.ofEpochSecond(q.updatedSeconds).atZone(zone).toLocalDate()
                                    val today = java.time.LocalDate.now(zone)
                                    when (d) {
                                        today -> " (${kt("today", "dnes")})"
                                        today.minusDays(1) -> " (${kt("yesterday", "včera")})"
                                        else -> " (${d.dayOfMonth}.${d.monthValue}.)"
                                    }
                                }.getOrDefault("")
                            } else ""
                            q.labels.joinToString(" · ") + date
                        }
                        !place.fuelPrice.isNullOrBlank() -> place.fuelPrice
                        else -> null
                    }
                }
                if (AppSettings.placeShowFuelPrice && headerIsFuel && headerFuelText != null) {
                    Row(
                        Modifier
                            .padding(top = 3.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(interfaceAccent.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.LocalGasStation, null, tint = interfaceAccentText, modifier = Modifier.size(14.dp))
                        Text(headerFuelText, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val saved = AppSettings.isSaved(place)
            val actionBarStyle = AppSettings.placeActionBarStyle
            val cardStyle = AppSettings.placeCardStyle
            if (actionBarStyle == PlaceActionBarStyle.HERO_PILL) {
                CircleIconButton(if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                    description = if (saved) "Manage saved place" else "Save place") { chooseLists = true }
                Box {
                    CircleIconButton(Icons.Filled.Share, description = localizeLabel("Share place")) { share = true }
                    DropdownMenu(share, { share = false }) {
                        listOf("Open in Google Maps" to { ctx.open(place.shareUrl) },
                            "Kite link" to { ctx.share(QuickLaunch.shareLink(place)) },
                            "Share Google Maps link" to { ctx.share(place.shareUrl) },
                            "Share place name" to { ctx.share(place.name) },
                            "Share coordinates" to { ctx.share("${place.location.lat.plain()}, ${place.location.lng.plain()}") },
                        ).forEach { (label, action) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { share = false; action() })
                        }
                    }
                }
            }
        }
        PlaceActionBar(
            actionBarStyle = AppSettings.placeActionBarStyle,
            cardStyle = AppSettings.placeCardStyle,
            saved = AppSettings.isSaved(place),
            onDirections = { if (model.streetView != null) model.closeStreetView(); model.openDirections(place) },
            onGo = { if (model.streetView != null) model.closeStreetView(); model.openDirections(place, AppSettings.defaultMode, startNow = true) },
            onSave = { chooseLists = true },
            onShare = { share = true },
            shareMenu = {
                DropdownMenu(share, { share = false }) {
                    listOf("Open in Google Maps" to { ctx.open(place.shareUrl) },
                        "Kite link" to { ctx.share(QuickLaunch.shareLink(place)) },
                        "Share Google Maps link" to { ctx.share(place.shareUrl) },
                        "Share place name" to { ctx.share(place.name) },
                        "Share coordinates" to { ctx.share("${place.location.lat.plain()}, ${place.location.lng.plain()}") },
                    ).forEach { (label, action) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { share = false; action() })
                    }
                }
            },
        )
    }
    if (chooseLists) SavePlaceDialog(place, { chooseLists = false }) {
        chooseLists = false
        model.nameNewShortcut(place)
    }
}

@Composable
private fun SavePlaceDialog(place: Place, close: () -> Unit, shortcut: () -> Unit) {
    val settings = AppSettings
    val existing = settings.savedEntry(place)
    var selected by remember(place.id) {
        mutableStateOf(settings.placeFolders.filter { existing?.id in it.members }.map { it.id }.toSet())
    }
    var creating by remember { mutableStateOf(false) }
    var choosingIcon by remember { mutableStateOf(false) }
    var icon by remember(place.id) { mutableStateOf(existing?.savedIcon) }
    var pendingFolders by remember { mutableStateOf<List<PlaceFolder>>(emptyList()) }
    val folders = settings.placeFolders + pendingFolders
    val currentFolder = folders.firstOrNull { it.id in selected }
    val fallback = SavedGlyph.find(currentFolder?.icon) ?: SavedGlyph.BOOKMARK
    val swatch = savedColor(currentFolder?.colorHex ?: PlaceFolder.palette.first())
    if (creating) {
        SavedListEditor(null, place = place.name, defaultColor = PlaceFolder.palette[folders.size % PlaceFolder.palette.size],
            close = { creating = false }) { folder ->
            pendingFolders = pendingFolders + folder
            selected = selected + folder.id
            creating = false
        }
        return
    }
    if (choosingIcon) {
        SavedPlaceIconEditor(place.name, icon, fallback, swatch, close = { choosingIcon = false }) {
            icon = it
            choosingIcon = false
        }
        return
    }
    AlertDialog(
        onDismissRequest = close,
        containerColor = interfaceSheet,
        shape = MaterialTheme.shapes.extraLarge,
        title = { Text(if (existing == null) kt("Save place", "Uložit místo") else kt("Saved place", "Uložené místo")) },
        text = {
            Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium, color = primaryText)
                if (existing == null) Text(localizeLabel("Save to your collection and choose any lists."), color = secondaryText)
                FilledTonalButton(shortcut, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.AddLocationAlt, null)
                    Spacer(Modifier.width(8.dp))
                    Text(localizeLabel("Add shortcut"))
                }
                Surface(onClick = { choosingIcon = true }, color = interfaceSurface, shape = MaterialTheme.shapes.large) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SavedGlyphBadge(SavedGlyph.find(icon) ?: fallback, swatch)
                        Text(kt("Place icon", "Ikona místa"), Modifier.weight(1f), color = primaryText)
                        Icon(Icons.Filled.Edit, null, Modifier.size(18.dp), tint = interfaceAccentText)
                    }
                }
                for (folder in folders) {
                    val checked = folder.id in selected
                    Row(Modifier.fillMaxWidth().toggleable(checked, role = androidx.compose.ui.semantics.Role.Checkbox) {
                        selected = if (it) selected + folder.id else selected - folder.id
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 14.dp))
                        SavedGlyphBadge(SavedGlyph.find(folder.icon) ?: SavedGlyph.FOLDER, savedColor(folder.colorHex))
                        Text(folder.name, Modifier.padding(start = 8.dp), color = primaryText)
                    }
                }
                TextButton({ creating = true }) {
                    Icon(Icons.Filled.CreateNewFolder, null)
                    Spacer(Modifier.width(6.dp))
                    Text(localizeLabel("Add list"))
                }
            }
        },
        confirmButton = {
            TextButton({
                settings.placeFolders = settings.placeFolders + pendingFolders
                settings.savePlace(place, selected, icon)
                close()
            }) { Text(localizeLabel("Save")) }
        },
        dismissButton = {
            if (existing != null) TextButton({ settings.removeSaved(existing.id); close() }) { Text(localizeLabel("Remove saved place")) }
            else TextButton(close) { Text(localizeLabel("Cancel")) }
        },
    )
}

@Composable
fun PlaceBody(model: AppModel, place: Place) {
    if (place.source == "transitous" && TransitMapStop.isStop(place)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 72.dp)) {
            DepartureBoard(place) { model.previewDeparture(it, returnTo = place) }
            IndoorPlaceActions(model, place, station = true)
        }
        return
    }
    var tab by remember(place.id) { mutableStateOf("Overview") }
    val allowsGoogle = !AppSettings.noGoogle
    var related by remember(place.id, allowsGoogle) { mutableStateOf<Place?>(null) }
    LaunchedEffect(place.id, allowsGoogle) {
        if (!allowsGoogle || place.featureId != null || place.source != "osm" ||
            place.name.equals(OpenMapStyle.title(null, place.category, null), ignoreCase = true)) return@LaunchedEffect
        delay(70L)
        val matches = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { GoogleClient.shared.search(place.name, place.location, 2_000.0, pages = 1) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        related = matches.filter {
            it.featureId != null && it.name.equals(place.name, ignoreCase = true) && it.location.distanceTo(place.location) <= 85
        }.minByOrNull { it.location.distanceTo(place.location) }
    }
    val mediaPlace = related ?: place
    val mediaId = mediaPlace.featureId.takeIf { allowsGoogle }
    val canReview = mediaId != null && (mediaPlace.reviewCount ?: 1) > 0
    val context = LocalContext.current
    var reviews by remember(mediaId) { mutableStateOf<List<PlaceReview>?>(null) }
    var reviewsFailed by remember(mediaId) { mutableStateOf(false) }
    var nextReviewPage by remember(mediaId) { mutableStateOf<String?>(null) }
    var fetchingMore by remember(mediaId) { mutableStateOf(false) }
    var moreFailed by remember(mediaId) { mutableStateOf(false) }
    var webReviewsLoaded by remember(mediaId) { mutableStateOf(false) }
    var histogram by remember(mediaId) { mutableStateOf(emptyList<Int>()) }
    var moreJob by remember(mediaId) { mutableStateOf<Job?>(null) }
    var extraPopularTimes by remember(mediaId) { mutableStateOf(emptyList<BusyDay>()) }
    var loadingPopularTimes by remember(mediaId) { mutableStateOf(false) }
    var checkedPopularTimes by remember(mediaId) { mutableStateOf(false) }
    val waitForPopularTimes = AppSettings.waitForPopularTimes
    val reviewScope = rememberCoroutineScope()
    var attempt by remember(mediaId) { mutableIntStateOf(0) }
    var gallery by remember(mediaId) { mutableStateOf<List<String>?>(null) }
    var driveSeconds by remember(place.id) { mutableStateOf<Double?>(null) }
    fun mergeReviews(incoming: List<PlaceReview>) {
        val merged = (reviews.orEmpty() + incoming).groupBy { Triple(it.author, it.stars, it.text) }.values.map { group ->
            group.first().copy(photos = group.flatMap { it.photos }.distinct(),
                avatar = group.firstNotNullOfOrNull { it.avatar }, likes = group.lastOrNull { it.likes != null }?.likes,
                publishedMs = group.firstNotNullOfOrNull { it.publishedMs })
        }.take(200)
        if (reviews != merged) reviews = merged
    }
    LaunchedEffect(mediaId, canReview, attempt) {
        if (mediaId == null || !canReview) return@LaunchedEffect
        reviewsFailed = false
        delay(150L)
        try {
            val page = GoogleClient.shared.reviewsPage(mediaId)
            mergeReviews(page.reviews)
            nextReviewPage = page.nextToken
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reviewsFailed = true
        }
    }
    val planningOrGuiding = model.directions != null || model.isGuiding
    LaunchedEffect(mediaId, mediaPlace.address, waitForPopularTimes, planningOrGuiding) {
        if (mediaId == null || mediaPlace.popularTimes.isNotEmpty() || planningOrGuiding) return@LaunchedEffect
        // Let the place sheet open smoothly before starting any background popular-times fetch.
        delay(maxOf(650L, model.placeFocusDelay()))
        loadingPopularTimes = true
        checkedPopularTimes = false
        try {
            val listing = GooglePlaceMedia.cid(mediaId)?.let { "https://www.google.com/maps?cid=$it" }.orEmpty()
            extraPopularTimes = GoogleClient.shared.popularTimes(mediaPlace, waitForPopularTimes) { url ->
                PlacePopularTimes.fetch(context, listing, url)
            }
            checkedPopularTimes = true
        } finally {
            loadingPopularTimes = false
        }
    }
    LaunchedEffect(mediaId) {
        if (mediaId == null) {
            gallery = emptyList()
            return@LaunchedEffect
        }
        delay(25)
        gallery = withContext(Dispatchers.IO) {
            try {
                GoogleClient.shared.photos(mediaId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val basePhotos = when {
        AppSettings.noGoogle -> place.photoUrls.filterNot(::isGooglePhoto)
        !gallery.isNullOrEmpty() -> place.photoUrls.filterNot(::isGooglePhoto) + gallery.orEmpty()
        else -> place.photoUrls + mediaPlace.photoUrls
    }
    val reviewPhotos = reviews.orEmpty().flatMap { it.photos }
    val photos = remember(basePhotos, reviewPhotos) {
        (basePhotos + reviewPhotos).distinctBy {
            it.substringBefore('?').replace(LH_PHOTO_REGEX, "https://lh3.").substringBefore('=')
        }
    }
    LaunchedEffect(place.id) {
        val from = model.userLatLng ?: return@LaunchedEffect
        val d = from.distanceTo(place.location)
        if (d <= 300 || d >= 300_000) return@LaunchedEffect
        delay(700)
        val s = model.settings
        val mode = s.defaultMode
        var r: List<Route>? = null
        if (!s.noGoogle) r = runCatching { GoogleClient.shared.directions(from, place.location, mode, s.avoidHighways, s.avoidTolls) }.getOrNull()
        if (r.isNullOrEmpty()) r = runCatching { OSRM.route(from, place.location, mode) }.getOrNull()
        driveSeconds = r?.minOfOrNull { it.durationSeconds }
    }
    val scroll = rememberScrollState()
    var tabsTop by remember(place.id) { mutableIntStateOf(0) }
    LaunchedEffect(tab) {
        withFrameNanos { }
        val destination = if (tab == "Overview") 0 else tabsTop
        if (AppSettings.reducedMotion) scroll.scrollTo(destination)
        else scroll.animateScrollTo(destination, androidx.compose.animation.core.tween(210))
        if (tab != "Reviews") moreJob?.cancel()
    }
    val cardStyle = AppSettings.placeCardStyle
    val photoStyle = AppSettings.placePhotoStyle
    val isMinimal = cardStyle == PlaceCardStyle.MINIMAL
    val isCompact = cardStyle == PlaceCardStyle.COMPACT
    val isBold = cardStyle == PlaceCardStyle.BOLD
    val isM3 = cardStyle == PlaceCardStyle.MATERIAL3
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(if (isMinimal || isCompact) 10.dp else if (isBold) 16.dp else 14.dp)) {
        if (!isMinimal && AppSettings.placeShowActions) {
            PlaceActions(model, place, driveSeconds)
        }
        val mediaTabs = if (isMinimal) listOf("Overview") else buildList {
            add("Overview")
            if (canReview) add("Reviews")
            if (mediaId != null || photos.isNotEmpty()) add("Photos")
            if (place.about.isNotEmpty()) add("About")
        }
        LaunchedEffect(model.showReviews, place.id, canReview) {
            if (model.showReviews == place.id && canReview) {
                tab = "Reviews"
                model.showReviews = null
            }
        }
        val selectedTab = tab.takeIf { it in mediaTabs } ?: "Overview"
        val showSv = model.streetView == null
        if (model.placeIndoorPlan?.first == place.id && model.detent == SheetDetent.FULL) {
            IconRow(Icons.Filled.Apartment, kt("Indoor floors", "Patra uvnitř")) { model.openIndoor(place) }
        }
        when (photoStyle) {
                PlacePhotoStyle.CAROUSEL -> PlacePhotoGallery(photos.take(10), place, model, height = if (isCompact) 158.dp else 196.dp, showStreetView = showSv)
                PlacePhotoStyle.STRIP -> PhotoStrip(photos.take(10), height = if (isCompact) 118.dp else 138.dp, opensViewer = true, streetView = place.takeIf { showSv }, model = model)
                PlacePhotoStyle.GRID -> PlacePhotoGrid(photos.take(6), place, model, showStreetView = showSv)
                PlacePhotoStyle.HIDDEN -> Unit
        }
        val wantsOutdoorPhotos = remember(place.id, photos.size) {
            AppSettings.stationPhotos && (photos.isEmpty() || OutdoorData.isOutdoorPlace(place))
        }
        var commonsPhotos by remember(place.id) { mutableStateOf<List<WikimediaCommons.Photo>>(emptyList()) }
        LaunchedEffect(place.id, wantsOutdoorPhotos) {
            if (wantsOutdoorPhotos) {
                commonsPhotos = optionalData("Wikimedia outdoor photos") {
                    WikimediaCommons.nearby(place.location, place.name, WikimediaCommons.Profile.OUTDOOR_PLACE, maxPhotos = 6)
                }.orEmpty()
            } else {
                commonsPhotos = emptyList()
            }
        }
        if (commonsPhotos.isNotEmpty() && photoStyle != PlacePhotoStyle.HIDDEN) {
            WikimediaPhotoStrip(
                photos = commonsPhotos,
                title = kt("Wikimedia Commons photos", "Fotky z Wikimedia Commons"),
            )
        }
        if (mediaTabs.size > 1) {
            val stretch = mediaTabs.size <= 3
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(CircleShape)
                    .background(interfaceSurface)
                    .onGloballyPositioned { tabsTop = it.positionInParent().y.toInt().coerceAtLeast(0) }
                    .then(if (stretch) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                    .padding(5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                mediaTabs.forEach { label ->
                    val active = selectedTab == label
                    val icon = when (label) {
                        "Reviews" -> Icons.Filled.Star
                        "Photos" -> Icons.Filled.PhotoLibrary
                        "About" -> Icons.Filled.Info
                        else -> Icons.Filled.Place
                    }
                    Row(
                        Modifier
                            .then(if (stretch) Modifier.weight(1f) else Modifier)
                            .heightIn(min = 42.dp)
                            .clip(CircleShape)
                            .background(if (active) interfaceAccent else Color.Transparent)
                            .clickable { tab = label }
                            .padding(horizontal = if (stretch) 10.dp else 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val ink = if (active) interfaceOnAccent else primaryText
                        Icon(icon, null, tint = if (active) interfaceOnAccent else secondaryText, modifier = Modifier.size(19.dp))
                        Text(
                            when (label) {
                                "Overview" -> kt("Overview", "Přehled")
                                "Photos" -> kt("Photos", "Fotky")
                                "Reviews" -> kt("Reviews", "Recenze")
                                else -> localizeLabel(label)
                            },
                            color = ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = KType.footnote,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
        when (selectedTab) {
            "Reviews" -> {
                if (AppSettings.placeShowGuide) {
                    PlaceAssistantCard(model, mediaPlace, reviews, nextReviewPage) { more, next ->
                        mergeReviews(more)
                        nextReviewPage = next
                    }
                }
                val count = reviews.orEmpty().size
                val canUseWeb = !webReviewsLoaded && count < 45 && count < (mediaPlace.reviewCount ?: Int.MAX_VALUE)
                val canLoadMore = mediaId != null && reviews != null && (nextReviewPage != null || canUseWeb)
                PlaceReviews(mediaPlace, reviews, histogram, reviewsFailed, fetchingMore,
                    retry = { attempt++ }, moreFailed = moreFailed, more = if (canLoadMore) {
                        {
                            if (mediaId != null && !fetchingMore) moreJob = reviewScope.launch {
                                fetchingMore = true
                                moreFailed = false
                                try {
                                    val before = reviews.orEmpty().size
                                    val token = nextReviewPage
                                    if (token != null) {
                                        val page = try {
                                            GoogleClient.shared.reviewsPage(mediaId, token)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            null
                                        }
                                        if (page != null) {
                                            mergeReviews(page.reviews)
                                            nextReviewPage = page.nextToken?.takeIf { it != token && reviews.orEmpty().size > before }
                                        }
                                    }
                                    if (reviews.orEmpty().size == before && canUseWeb) {
                                        fetchPublicReviews(context, mediaId) { page ->
                                            mergeReviews(page.reviews)
                                            if (page.histogram.isNotEmpty()) histogram = page.histogram
                                        }
                                        webReviewsLoaded = reviews.orEmpty().size > before
                                        if (webReviewsLoaded) nextReviewPage = null
                                    }
                                    moreFailed = reviews.orEmpty().size == before
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    moreFailed = true
                                } finally {
                                    fetchingMore = false
                                }
                            }
                        }
                    } else null)
            }
            "Photos" -> PlacePhotos(mediaPlace, photos, loading = mediaId != null && gallery == null)
            "About" -> PlaceAbout(place)
            else -> {
                val showReviews = !isMinimal && (canReview || allowsGoogle && !mediaPlace.featuredReview.isNullOrBlank())
                if (AppSettings.placeShowDetails) {
                    PlaceOverview(model, mediaPlace)
                }
                if (!isMinimal && allowsGoogle && AppSettings.placeShowPopularTimes) {
                    PopularTimesCard(mediaPlace.popularTimes.ifEmpty { extraPopularTimes })
                }
                if (!isMinimal) {
                    IndoorPlaceActions(model, place, station = TransitMapStop.isStop(place))
                    if (AppSettings.placeShowGuide) {
                        PlaceAssistantCard(model, mediaPlace, reviews, nextReviewPage) { more, next ->
                            mergeReviews(more)
                            nextReviewPage = next
                        }
                    }
                }
                if (showReviews && (reviews.orEmpty().isNotEmpty() || !mediaPlace.featuredReview.isNullOrBlank())) {
                    ReviewOverview(mediaPlace, reviews, canReview) { tab = "Reviews" }
                }
            }
        }
        val attribution = if (related != null) "Map data © OpenStreetMap contributors · Photos and reviews from Google Maps"
        else when (place.source) {
            "google" -> "Place details from Google Maps"
            "mapbox" -> "Map data © Mapbox and OpenStreetMap contributors"
            else -> "Map data © OpenStreetMap contributors"
        }
        Text(attribution, fontSize = KType.caption, color = secondaryText)
    }
}

@Composable
private fun ReviewOverview(place: Place, reviews: List<PlaceReview>?, canReview: Boolean, open: () -> Unit) {
    val samples = reviews.orEmpty().filter { !it.text.isNullOrBlank() }.take(3)
    Text(localizeLabel("Reviews"), fontWeight = FontWeight.Bold, color = primaryText, fontSize = KType.headline)
    if (samples.isEmpty()) place.featuredReview?.let { Text("“$it”", color = secondaryText) }
    samples.forEach { ReviewRow(it) }
    if (canReview) TextButton(open) { Text(localizeLabel("See more reviews")) }
}

@Composable
private fun PlaceReviews(
    place: Place, reviews: List<PlaceReview>?, histogram: List<Int>, failed: Boolean, loadingMore: Boolean,
    retry: () -> Unit, moreFailed: Boolean, more: (() -> Unit)?,
) {
    val ctx = LocalContext.current
    var sort by remember(place.id) { mutableIntStateOf(0) }
    val properties = reviews.orEmpty()
    val shown = when (sort) {
        1 -> properties.sortedByDescending { it.publishedMs ?: Long.MIN_VALUE }
        2 -> properties.sortedByDescending { it.likes ?: -1 }
        3 -> properties.sortedByDescending { it.stars ?: 0 }
        4 -> properties.sortedBy { it.stars ?: 6 }
        else -> properties
    }
    val sortLabels = listOf(kt("Most relevant", "Nejrelevantnější"), kt("Newest", "Nejnovější"),
        kt("Most liked", "Nejvíce reakcí"), kt("Highest rated", "Nejlepší hodnocení"), kt("Lowest rated", "Nejhorší hodnocení"))
    ReviewHistogram(place, properties, histogram)
    if (failed) {
        Text(localizeLabel("Reviews are temporarily unavailable."), color = secondaryText)
        TextButton(retry) { Text(localizeLabel("Try again")) }
    } else if (reviews == null) {
        CircularProgressIndicator(Modifier.size(26.dp))
    } else if (properties.isEmpty()) {
        Text(place.featuredReview ?: kt("No reviews returned for this place.", "Pro toto místo se recenze nenačetly."), color = secondaryText)
    }
    if (properties.isNotEmpty()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sortLabels.forEachIndexed { index, label ->
                val available = when (index) {
                    1 -> properties.any { it.publishedMs != null }
                    2 -> properties.any { it.likes != null }
                    else -> true
                }
                if (available) {
                    FilterChip(
                        selected = sort == index,
                        onClick = { sort = index },
                        label = { Text(label, maxLines = 1, fontSize = KType.caption, fontWeight = FontWeight.SemiBold) },
                        leadingIcon = if (sort == index) {
                            { Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }
                        } else null,
                        shape = CircleShape,
                    )
                }
            }
        }
    }
    shown.forEach { ReviewRow(it) }
    if (moreFailed) Text(kt("Couldn't load more reviews. Try again.", "Další recenze se nepodařilo načíst. Zkus to znovu."),
        color = secondaryText, fontSize = KType.caption)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (more != null) Button(more, enabled = !loadingMore) {
            if (loadingMore) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text(kt("More reviews", "Další recenze"))
        }
        TextButton({ ctx.open(place.shareUrl) }) { Text(localizeLabel("Open Google Maps")) }
    }
}

@Composable
private fun ReviewHistogram(place: Place, reviews: List<PlaceReview>, histogram: List<Int>) {
    val loaded = reviews.mapNotNull { it.stars?.takeIf { stars -> stars in 1..5 } }
    val complete = histogram.size == 5 && histogram.any { it > 0 }
    val counts = if (complete) histogram else (1..5).map { star -> loaded.count { it == star } }
    if (place.rating == null && counts.all { it == 0 }) return
    val max = (counts.maxOrNull() ?: 0).coerceAtLeast(1)
    val starColor = Color(if (LocalDark.current) 0xFFFFC55E else 0xFF985300)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(interfaceGround).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(kt("Ratings", "Hodnocení"), fontWeight = FontWeight.Bold, color = primaryText)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                place.rating?.let { Text(String.format(Locale.getDefault(), "%.1f", it), fontSize = 31.sp,
                    fontWeight = FontWeight.ExtraBold, color = primaryText) }
                Icon(Icons.Filled.Star, null, tint = starColor, modifier = Modifier.size(20.dp))
                place.reviewCount?.let { Text(Fmt.count(it), color = secondaryText, fontSize = KType.caption) }
            }
            if (max > 0 && counts.any { it > 0 }) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (star in 5 downTo 1) {
                    val count = counts[star - 1]
                    Row(Modifier.semantics { contentDescription = "$star ★ · ${Fmt.count(count)}" },
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$star", fontSize = KType.caption, color = secondaryText)
                        Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(starColor.copy(alpha = 0.15f))) {
                            Box(Modifier.fillMaxWidth(count.toFloat() / max).fillMaxHeight().background(starColor))
                        }
                    }
                }
            }
        }
        if (!complete && loaded.isNotEmpty()) Text(kt("Loaded reviews", "Načtené recenze") + " · ${loaded.size}",
            color = secondaryText, fontSize = KType.caption)
    }
}

@Composable
private fun PopularTimesCard(days: List<BusyDay>) {
    if (days.isEmpty()) return
    val today = java.time.LocalDate.now().dayOfWeek.value
    var day by remember(days) { mutableIntStateOf(days.firstOrNull { it.dayOfWeek == today }?.dayOfWeek ?: days.first().dayOfWeek) }
    var selectedHour by remember(day) { mutableStateOf<Int?>(null) }
    val hours = days.firstOrNull { it.dayOfWeek == day }?.hours.orEmpty().associate { it.hour to it.percent }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(interfaceGround).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(kt("Popular times", "Obvyklá návštěvnost"), fontWeight = FontWeight.Bold, color = primaryText)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            days.forEach { item ->
                val label = java.time.DayOfWeek.of(item.dayOfWeek).getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
                FilterChip(selected = item.dayOfWeek == day, onClick = { day = item.dayOfWeek }, label = { Text(label) })
            }
        }
        Row(Modifier.fillMaxWidth().height(64.dp), verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (hour in 0..23) {
                val value = hours[hour]
                Box(Modifier.weight(1f).fillMaxHeight().then(if (value == null) Modifier else
                    Modifier.semantics { contentDescription = "$hour:00 · $value%" }.clickable { selectedHour = hour }),
                    contentAlignment = Alignment.BottomCenter) {
                    if (value != null) Box(Modifier.fillMaxWidth().height((2 + value.coerceIn(0, 100) * 0.60f).dp)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(interfaceAccent.copy(alpha = if (selectedHour == hour) 1f else 0.65f)))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("0:00", "6:00", "12:00", "18:00", "24:00").forEach { Text(it, color = secondaryText, fontSize = KType.caption2) }
        }
        selectedHour?.let { Text("$it:00 · ${hours[it]} %", color = primaryText, fontSize = KType.caption) }
    }
}

@Composable
private fun ReviewRow(review: PlaceReview) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(interfaceGround).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(interfaceTonal), contentAlignment = Alignment.Center) {
                if (review.avatar != null) AsyncImage(review.avatar, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Text(review.author.firstOrNull()?.uppercase().orEmpty(), fontWeight = FontWeight.Bold, color = interfaceOnTonal)
            }
            Text(review.author, fontWeight = FontWeight.Bold, color = primaryText, fontSize = KType.subheadline, modifier = Modifier.weight(1f))
            review.likes?.let { likes ->
                Icon(Icons.Outlined.ThumbUp, kt("Likes", "Reakce"), tint = secondaryText, modifier = Modifier.size(16.dp))
                Text(Fmt.count(likes), fontSize = KType.caption, color = secondaryText)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            review.stars?.let { rating ->
                val stars = rating.coerceIn(0, 5)
                Row(Modifier.semantics { contentDescription = "$stars out of 5 stars" }) {
                    repeat(5) { index ->
                        val filled = index < stars
                        Icon(if (filled) Icons.Filled.Star else Icons.Outlined.StarBorder, null,
                            tint = if (filled) Color(if (LocalDark.current) 0xFFFFC55E else 0xFF985300) else secondaryText,
                            modifier = Modifier.size(17.dp))
                    }
                }
            }
            review.relativeTime?.let { Text(it, fontSize = KType.caption, color = secondaryText) }
        }
        review.text?.let { Text(it, color = primaryText) }
        if (review.photos.isNotEmpty()) PhotoStrip(review.photos, 96.dp, opensViewer = true)
    }
}

@Composable
private fun PlacePhotos(place: Place, photos: List<String>, loading: Boolean) {
    val ctx = LocalContext.current
    var viewing by remember(place.id) { mutableStateOf<Int?>(null) }
    if (loading) CircularProgressIndicator(Modifier.size(26.dp))
    photos.chunked(3).forEachIndexed { row, urls ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            urls.forEachIndexed { col, url ->
                AsyncImage(url, "Photo ${row * 3 + col + 1}", contentScale = ContentScale.Crop,
                    modifier = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                        .background(secondaryText.copy(alpha = 0.15f)).clickable { viewing = row * 3 + col })
            }
            repeat(3 - urls.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (photos.isEmpty() && !loading) Text(localizeLabel("No photos returned for this place."), color = secondaryText)
    if (place.featureId != null && !AppSettings.noGoogle) TextButton({ ctx.open(place.shareUrl) }) { Text(localizeLabel("More photos on Google Maps")) }
    viewing?.takeIf { it in photos.indices }?.let { PhotoViewer(photos, it) { viewing = null } }
}

@Composable
private fun PlaceActions(model: AppModel, place: Place, driveSeconds: Double?) {
    val ctx = LocalContext.current
    var more by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        driveSeconds?.let {
            val dist = model.userLatLng?.let { here -> Fmt.distance(here.distanceTo(place.location)) }
            Row(Modifier.height(44.dp).glossCard(CircleShape).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(Icons.Filled.DirectionsCar, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                Text(
                    if (dist != null) "${Fmt.duration(it)} · $dist" else "${Fmt.duration(it)} ${kt("drive", "jízdy")}",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                )
            }
        }
        if (AppSettings.placeShowFlyover && AppSettings.standardMap && AppSettings.activeMapboxToken != null && !AppSettings.satellite && model.streetView == null) {
            PillButton(kt("3D Flyover", "3D Flyover"), Icons.Filled.ViewInAr) { model.startFlyover(place) }
        }
        telUrl(place.phone)?.let { PillButton("Call", Icons.Filled.Phone) { ctx.open(it) } }
        webUrl(place.website)?.let { PillButton("Website", Icons.Filled.Language) { ctx.open(it) } }
        Box {
            Row(Modifier.height(40.dp).clip(CircleShape).background(interfaceGround).clickable { more = true }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.MoreHoriz, null, tint = interfaceAccentText, modifier = Modifier.size(18.dp))
                Text(localizeLabel("More"), fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold, color = interfaceAccentText)
            }
            DropdownMenu(more, { more = false }) {
                fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, f: () -> Unit) = @Composable {
                    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = { more = false; f() })
                }
                if (model.settings.home?.id == place.id) item("Remove home", Icons.Filled.Home) { model.setHome(null) }()
                else item("Set as home", Icons.Outlined.Home) { model.setHome(place) }()
                if (model.settings.work?.id == place.id) item("Remove work", Icons.Filled.Work) { model.setWork(null) }()
                else item("Set as work", Icons.Outlined.WorkOutline) { model.setWork(place) }()
                item("Add shortcut", Icons.Filled.AddLocationAlt) { model.nameNewShortcut(place) }()
                place.address?.let { a -> item("Copy address", Icons.Filled.ContentPaste) { ctx.copy("${place.name}, $a") }() }
                HorizontalDivider()
                Text(localizeLabel("Open in"), fontSize = KType.caption, color = secondaryText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                for (app in OtherApp.entries) item(app.label, Icons.Filled.Map) { ctx.open(app.url(place)) }()
            }
        }
    }
}

@Composable
private fun PlaceOverview(model: AppModel, place: Place) {
    val ctx = LocalContext.current
    var hoursOpen by remember(place.id) { mutableStateOf(false) }
    val isFuelStation = remember(place.id, place.category, place.name, place.fuelStation) {
        FuelPrices.isStation(place)
    }
    var liveFuel by remember(place.id) { mutableStateOf(FuelPrices.cachedWebQuote(place.id) ?: model.searchFuelQuotes[place.id]) }
    LaunchedEffect(place.id, isFuelStation) {
        if (!isFuelStation) return@LaunchedEffect
        val cached = FuelPrices.cachedWebQuote(place.id)
        if (cached != null) liveFuel = cached
        val fetched = withContext(Dispatchers.IO) { runCatching { FuelPrices.quotes(listOf(place), forceRefresh = true)[place.id] }.getOrNull() }
        if (fetched != null) {
            liveFuel = fetched
            FuelPrices.putWebQuote(place.id, fetched)
        }
    }
    val fuelText = remember(place.fuelPrice, liveFuel, model.searchFuelQuotes[place.id]) {
        val q = liveFuel ?: FuelPrices.cachedWebQuote(place.id) ?: model.searchFuelQuotes[place.id]
        when {
            q != null && q.labels.isNotEmpty() -> {
                val date = if (q.updatedSeconds > 0L) {
                    runCatching {
                        val zone = java.time.ZoneId.systemDefault()
                        val d = java.time.Instant.ofEpochSecond(q.updatedSeconds).atZone(zone).toLocalDate()
                        val today = java.time.LocalDate.now(zone)
                        when (d) {
                            today -> " (${kt("today", "dnes")})"
                            today.minusDays(1) -> " (${kt("yesterday", "včera")})"
                            else -> " (${d.dayOfMonth}.${d.monthValue}.)"
                        }
                    }.getOrDefault("")
                } else ""
                q.labels.joinToString(" · ") + date
            }
            !place.fuelPrice.isNullOrBlank() -> place.fuelPrice
            else -> null
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (isFuelStation && fuelText != null) {
            PlaceInfoCard(Icons.Filled.LocalGasStation, kt("Fuel prices", "Ceny paliv"), fuelText)
        }
        val priceSummary = remember(place.id, place.priceLevel, place.priceText) {
            val sym = place.priceSymbols
            val txt = place.priceText?.trim()?.takeIf { it.isNotEmpty() }
            when {
                sym != null && txt != null && txt.any(Char::isDigit) -> "$sym · $txt ${kt("per person", "na osobu")}"
                txt != null && txt.any(Char::isDigit) -> "$txt ${kt("per person", "na osobu")}"
                sym != null -> sym
                else -> txt
            }
        }
        if (priceSummary != null && !isFuelStation) {
            PlaceInfoCard(Icons.Filled.Payments, kt("Average spend", "Průměrná cena"), priceSummary)
        }
        place.editorialSummary?.let { s -> Copyable(s) { Text(s, color = primaryText) } }
        place.address?.let { PlaceInfoCard(Icons.Outlined.Place, "Address", it) }
        if (TransitMapStop.isStop(place)) DepartureBoard(place) { model.previewDeparture(it, returnTo = place) }
        if (place.hours.isNotEmpty()) OpeningHoursCard(place, hoursOpen) { hoursOpen = !hoursOpen }
        place.phone?.let { phone -> PlaceInfoCard(Icons.Outlined.Phone, "Phone", phone, telUrl(phone)?.let { url -> { ctx.open(url) } }) }
        place.website?.let { site ->
            PlaceInfoCard(Icons.Filled.Language, localizeLabel("Website"), site.removePrefix("https://").removePrefix("http://"),
                webUrl(site)?.let { url -> { ctx.open(url) } })
        }
    }
}

@Composable
internal fun PlaceInfoCard(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, open: (() -> Unit)? = null) {
    val accent = interfaceAccentText
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().glossCard(RoundedCornerShape(20.dp))) {
        Copyable(value, onClick = open ?: { context.copy(value) }) {
            Row(Modifier.fillMaxWidth().padding(13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(interfaceAccent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = accent, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = primaryText)
                    Text(value, fontSize = KType.footnote, color = secondaryText, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Icon(if (open == null) Icons.Filled.ContentCopy else Icons.Filled.OpenInNew,
                    if (open == null) "Copy $label" else "Open $label", tint = secondaryText, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun OpeningHoursCard(place: Place, expanded: Boolean, toggle: () -> Unit) {
    val accent = interfaceAccentText
    Box(Modifier.fillMaxWidth().glossCard(RoundedCornerShape(20.dp))) {
        Column(Modifier.fillMaxWidth()) {
            Copyable(place.hours.joinToString("\n"), onClick = toggle) {
                Row(Modifier.fillMaxWidth().padding(13.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(interfaceAccent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Schedule, null, tint = accent, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(localizeLabel("Opening hours"), fontWeight = FontWeight.SemiBold, color = primaryText)
                        StatusText(place)
                    }
                    Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        if (expanded) "Collapse hours" else "Expand hours", tint = secondaryText)
                }
            }
            if (expanded) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                for (hours in place.hours) {
                    val separator = hours.indexOf(": ")
                    val day = hours.substringBefore(": ").takeIf { separator > 0 && it.none(Char::isDigit) }
                    HorizontalDivider(color = secondaryText.copy(alpha = 0.16f))
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (day == null) Text(hours, fontSize = KType.subheadline, color = primaryText)
                        else {
                            Text(day, fontSize = KType.subheadline, fontWeight = FontWeight.Medium,
                                color = primaryText, modifier = Modifier.weight(1f))
                            Text(hours.substring(separator + 2), fontSize = KType.subheadline, color = secondaryText,
                                textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1.7f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceAbout(place: Place) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (section in place.about) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(section.title, fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText)
                for (item in section.items) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Check, null, tint = secondaryText, modifier = Modifier.size(14.dp))
                    Text(item, fontSize = KType.subheadline, color = primaryText)
                }
            }
        }
    }
}

@Composable
fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = secondaryText, modifier = Modifier.size(22.dp))
        Text(text, fontSize = KType.subheadline, color = primaryText, modifier = Modifier.weight(1f))
    }
}

/** Next departures at a stop from Transitous, refreshed every 30 seconds while it's open. */
@Composable
fun DepartureBoard(place: Place, maxRows: Int = 8, heading: Boolean = true, expandable: Boolean = false,
                   onDeparture: ((Transitous.Departure) -> Unit)? = null) {
    var board by remember(place.id) { mutableStateOf<Transitous.Board?>(null) }
    var loaded by remember(place.id) { mutableStateOf(false) }
    var expanded by remember(place.id) { mutableStateOf(false) }
    val preference = AppSettings.czechTransitSource
    LaunchedEffect(place.id, preference) {
        while (true) {
            val b = optionalData("Transit") { app.kite.core.TransitRouter.board(place, preference, null, false) }
            board = b
            loaded = true
            delay(30_000)
        }
    }
    val isFavoriteStop = AppSettings.favoriteStops.any { it.id == place.id || (it.name == place.name && it.location.distanceTo(place.location) < 80.0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (heading) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(localizeLabel("Departures"), fontSize = KType.headline, fontWeight = FontWeight.SemiBold, color = primaryText, modifier = Modifier.weight(1f))
                TextButton(
                    onClick = {
                        val current = AppSettings.favoriteStops
                        AppSettings.favoriteStops = if (isFavoriteStop) {
                            current.filterNot { it.id == place.id || (it.name == place.name && it.location.distanceTo(place.location) < 80.0) }
                        } else {
                            (current + place.copy(distanceMeters = null)).distinctBy { it.id }
                        }
                    },
                ) {
                    Icon(
                        if (isFavoriteStop) Icons.Filled.Star else Icons.Outlined.StarBorder,
                        null,
                        tint = if (isFavoriteStop) interfaceAccentText else secondaryText,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (isFavoriteStop) kt("Favorite stop", "Oblíbená zastávka") else kt("Pin stop", "Oblíbit zastávku"),
                        fontSize = KType.caption,
                    )
                }
            }
        }
        val b = board
        when {
            b != null && b.departures.isNotEmpty() -> {
                b.departures.take(if (expanded) 8 else maxRows).forEach { DepartureRow(it, onDeparture) }
                if (expandable && b.departures.size > maxRows) {
                    TextButton({ expanded = !expanded }, Modifier.align(Alignment.End)) {
                        Text(if (expanded) kt("Fewer departures", "Méně odjezdů") else kt("More departures", "Více odjezdů"))
                        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                    }
                }
                TransitSourceFooter(b.provider, b.fallbackReason != null)
            }
            loaded -> Text(if (b == null) kt("Departures for this stop are unavailable.", "Odjezdy pro tuto zastávku nejsou dostupné.")
                else kt("No upcoming departures at this stop.", "Z této zastávky teď žádný spoj neodjíždí."),
                fontSize = KType.subheadline, color = secondaryText)
            else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(localizeLabel("Loading departures…"), color = secondaryText)
            }
        }
    }
}

@Composable
internal fun DepartureRow(d: Transitous.Departure, onDeparture: ((Transitous.Departure) -> Unit)?,
                          showStop: Boolean = false, absoluteTime: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .then(if (onDeparture != null && (d.tripId != null || d.obehyTripId != null)) Modifier.tap { onDeparture(d) } else Modifier)
        .background(interfaceSurface).padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        LineChip(TransitLeg(isWalk = false, mode = d.mode, line = d.line, color = d.color, textColor = d.textColor))
        Column(Modifier.weight(1f)) {
            Text(d.headsign, fontSize = KType.subheadline, color = primaryText, maxLines = 2,
                overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            if (showStop) d.stopName?.let { Text(it, fontSize = KType.caption, color = secondaryText) }
            d.platform?.takeIf(String::isNotBlank)?.let {
                Text(kt("Platform $it", "Nástupiště $it"), fontSize = KType.caption, color = secondaryText)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (onDeparture != null && (d.tripId != null || d.obehyTripId != null)) {
                Icon(Icons.Filled.Map, "Show service on map", Modifier.size(16.dp), tint = interfaceAccentText)
            }
            Text(if (absoluteTime) Fmt.time(java.util.Date(d.time)) else countdown(d.time),
                fontSize = KType.subheadline, fontWeight = FontWeight.SemiBold,
                color = if (d.cancelled) Vela.closed else if (d.delayMinutes != null && !d.stale) interfaceAccentText else primaryText)
            if (d.cancelled || d.stale) Text(
                if (d.cancelled) kt("Cancelled", "Zrušeno") else transitRealtimeLabel(app.kite.core.TransitRealtimeKind.STALE),
                color = if (d.cancelled) Vela.closed else secondaryText, fontSize = KType.caption2)
            d.delayMinutes?.takeIf { it != 0 && !d.cancelled }?.let { late ->
                Text(transitDelay(late), fontSize = KType.caption2,
                    color = if (late > 0) Vela.closed else Vela.open)
            }
        }
    }
}

private fun countdown(t: Long): String {
    val mins = Math.round((t - System.currentTimeMillis()) / 60_000.0).toInt()
    if (mins <= 0) return kt("Now", "Teď")
    if (mins < 60) return "$mins min"
    return Fmt.time(java.util.Date(t))
}

private fun fastCardPhoto(u: String): String = u.replace(PHOTO_SIZE_REGEX, "=w720-h540")

/** Swipeable top gallery with Street View as the first slide, followed by unique place photos. */
@Composable
fun PlacePhotoGallery(all: List<String>, place: Place, model: AppModel, height: Dp = 196.dp, showStreetView: Boolean = true) {
    val ctx = LocalContext.current
    val urls = remember(all, AppSettings.noGoogle) {
        if (AppSettings.noGoogle) all.filterNot(::isGooglePhoto) else all
    }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var pano by remember(place.id, place.streetViewHint, showStreetView) {
        mutableStateOf(if (showStreetView) place.streetViewHint?.let { StreetView.Panorama(it.id, place.location, heading = it.yaw ?: 0.0) } else null)
    }
    var panoLoaded by remember(place.id, place.streetViewHint, showStreetView) { mutableStateOf(!showStreetView || place.streetViewHint != null) }
    fun panoHeading(p: StreetView.Panorama): Double = place.streetViewHint?.takeIf { it.id == p.id }?.yaw
        ?: if (p.location.distanceTo(place.location) > 2) Geo.bearing(p.location, place.location) else p.heading
    if (showStreetView && !AppSettings.noGoogle) {
        LaunchedEffect(place.id, place.location, place.streetViewHint) {
            delay(16)
            val hint = place.streetViewHint
            val resolved = withContext(Dispatchers.IO) {
                hint?.let { StreetView.byId(it.id) } ?: StreetView.find(place.location)
                    ?: hint?.let { StreetView.Panorama(it.id, place.location, heading = it.yaw ?: 0.0) }
            }
            if (resolved != null) pano = resolved
            panoLoaded = true
            if (resolved != null && DemoScript.step == "streetview") {
                model.openStreetView(StreetViewRequest(place.name, resolved, panoHeading(resolved)))
            }
        }
    }
    fun launchStreetView() {
        val p = pano
        if (p != null) {
            model.openStreetView(StreetViewRequest(place.name, p, panoHeading(p)))
        } else {
            val at = "${place.location.lat.plain()},${place.location.lng.plain()}"
            ctx.open("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=$at")
        }
    }

    val includeStreetView = showStreetView && !AppSettings.noGoogle && (!panoLoaded || pano != null || urls.isEmpty())
    val totalSlides = (if (includeStreetView) 1 else 0) + urls.size
    if (totalSlides == 0) return

    val pager = rememberPagerState(pageCount = { totalSlides })
    Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(22.dp)).background(interfaceSurface)) {
        HorizontalPager(state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { page ->
            if (includeStreetView && page == 0) {
                val p = pano
                Box(Modifier.fillMaxSize().background(interfaceTonal).clickable { launchStreetView() }, contentAlignment = Alignment.Center) {
                    if (p != null) {
                        val heading = panoHeading(p)
                        val thumbnail = remember(ctx, p.id, heading) {
                            ImageRequest.Builder(ctx).data(StreetView.thumbnailUrl(p, heading))
                                .size(720, 480).crossfade(120).apply {
                                    StreetView.imageHeaders.forEach { (name, value) -> addHeader(name, value) }
                                }.build()
                        }
                        AsyncImage(thumbnail, "Street View", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else if (!panoLoaded) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.60f))))
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = CircleShape,
                        modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Streetview, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text(
                                if (p != null || panoLoaded) "Street View" else kt("Loading Street View…", "Načítání Street View…"),
                                color = Color.White,
                                fontSize = KType.caption,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            } else {
                val photoIndex = if (includeStreetView) page - 1 else page
                val photoUrl = urls.getOrNull(photoIndex) ?: return@HorizontalPager
                val req = remember(ctx, photoUrl) {
                    ImageRequest.Builder(ctx).data(fastCardPhoto(photoUrl)).size(720, 480).crossfade(120).build()
                }
                Box(Modifier.fillMaxSize()) {
                    AsyncImage(
                        model = req,
                        contentDescription = "Photo ${photoIndex + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().clickable { viewing = photoIndex },
                    )
                    Box(
                        Modifier.fillMaxWidth().height(56.dp).align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f)))
                    )
                }
            }
        }
        if (totalSlides > 1) {
            Surface(
                color = Color.Black.copy(alpha = 0.54f),
                shape = CircleShape,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
            ) {
                Text(
                    "${pager.currentPage + 1} / $totalSlides",
                    color = Color.White,
                    fontSize = KType.caption2,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
            }
            Row(
                Modifier.align(Alignment.BottomEnd).padding(horizontal = 12.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val dots = totalSlides.coerceAtMost(8)
                repeat(dots) { idx ->
                    val active = pager.currentPage % dots == idx
                    Box(
                        Modifier.size(if (active) 7.dp else 5.dp).clip(CircleShape)
                            .background(if (active) Color.White else Color.White.copy(alpha = 0.45f))
                    )
                }
            }
        }
    }
    viewing?.let { start -> PhotoViewer(urls, start) { viewing = null } }
}

@Composable
fun PlacePhotoGrid(all: List<String>, place: Place, model: AppModel, showStreetView: Boolean = true) {
    val ctx = LocalContext.current
    val urls = remember(all, AppSettings.noGoogle) {
        if (AppSettings.noGoogle) all.filterNot(::isGooglePhoto) else all
    }
    var viewing by remember { mutableStateOf<Int?>(null) }
    val showSv = showStreetView && !AppSettings.noGoogle
    if (!showSv && urls.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(126.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showSv) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    StreetViewTile(model, place, 126.dp, fillWidth = true)
                }
            }
            val firstPhoto = urls.firstOrNull()
            if (firstPhoto != null) {
                val req = remember(ctx, firstPhoto) {
                    ImageRequest.Builder(ctx).data(fastCardPhoto(firstPhoto)).size(480, 360).crossfade(120).build()
                }
                AsyncImage(req, "Photo 1", contentScale = ContentScale.Crop,
                    modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                        .background(secondaryText.copy(alpha = 0.15f)).clickable { viewing = 0 })
            }
        }
        val extra = urls.drop(1).take(2)
        if (extra.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().height(92.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                extra.forEachIndexed { idx, u ->
                    val req = remember(ctx, u) {
                        ImageRequest.Builder(ctx).data(fastCardPhoto(u)).size(420, 280).crossfade(120).build()
                    }
                    AsyncImage(req, "Photo ${idx + 2}", contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp))
                            .background(secondaryText.copy(alpha = 0.15f)).clickable { viewing = idx + 1 })
                }
            }
        }
    }
    viewing?.let { start -> PhotoViewer(urls, start) { viewing = null } }
}

@Composable
fun PhotoStrip(all: List<String>, height: Dp = 130.dp, opensViewer: Boolean = false, streetView: Place? = null, model: AppModel? = null) {
    val ctx = LocalContext.current
    // "Use Kite without Google": a place saved earlier still has Google's photo links; don't load them.
    val urls = remember(all, AppSettings.noGoogle) { if (AppSettings.noGoogle) all.filterNot(::isGooglePhoto) else all }
    var viewing by remember { mutableStateOf<Int?>(null) }
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (streetView != null && model != null) item { StreetViewTile(model, streetView, height) }
        items(urls.size) { i ->
            val req = remember(ctx, urls[i]) {
                ImageRequest.Builder(ctx).data(fastCardPhoto(urls[i])).size(540, 380).crossfade(120).build()
            }
            AsyncImage(req, "Photo ${i + 1}", contentScale = ContentScale.Crop,
                modifier = Modifier.size(height * 1.4f, height).clip(RoundedCornerShape(15.dp)).background(secondaryText.copy(alpha = 0.15f))
                    .then(if (opensViewer) Modifier.clickable { viewing = i } else Modifier))
        }
    }
    viewing?.let { start -> PhotoViewer(urls, start) { viewing = null } }
}

fun isGooglePhoto(u: String): Boolean {
    val host = runCatching { java.net.URI(u).host?.lowercase() }.getOrNull() ?: return false
    return "google" in host || "gstatic" in host || "ggpht" in host
}

/** Google photo links carry their size ("=w408-h306-k-no"): ask for a bigger one. */
fun largePhoto(u: String): String = u.replace(PHOTO_SIZE_REGEX, "=w1600-h1200")

/** Photos full screen, swiped through. */
@Composable
fun PhotoViewer(urls: List<String>, start: Int, close: () -> Unit) {
    FullScreenDialog(close) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val pager = rememberPagerState(start) { urls.size }
            var zoom by remember { mutableFloatStateOf(1f) }
            var translation by remember { mutableStateOf(Offset.Zero) }
            LaunchedEffect(pager.settledPage) {
                zoom = 1f
                translation = Offset.Zero
            }
            val backgroundPhoto = urls.getOrNull(pager.currentPage)
            if (backgroundPhoto != null) {
                val context = LocalContext.current
                val backdrop = remember(context, backgroundPhoto) {
                    ImageRequest.Builder(context).data(backgroundPhoto).size(192).crossfade(220).build()
                }
                AsyncImage(backdrop, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.12f; scaleY = 1.12f }.blur(32.dp))
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.30f)))
            }
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = zoom <= 1f) { i ->
                AsyncImage(largePhoto(urls[i]), null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().pointerInput(i) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                val centroid = event.calculateCentroid()
                                if (centroid.isSpecified && event.changes.any { it.pressed } &&
                                    (event.changes.count { it.pressed } >= 2 || zoom > 1f)) {
                                    val next = (zoom * event.calculateZoom()).coerceIn(1f, 5f)
                                    val pivot = centroid - Offset(size.width / 2f, size.height / 2f)
                                    val position = translation * (next / zoom) + pivot * (1f - next / zoom) + event.calculatePan()
                                    val x = size.width * (next - 1f) / 2f
                                    val y = size.height * (next - 1f) / 2f
                                    translation = Offset(position.x.coerceIn(-x, x), position.y.coerceIn(-y, y))
                                    zoom = next
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }.pointerInput(i) {
                        detectTapGestures(onDoubleTap = {
                            zoom = if (zoom > 1f) 1f else 2.5f
                            translation = Offset.Zero
                        })
                    }.graphicsLayer {
                        if (i == pager.settledPage) {
                            scaleX = zoom; scaleY = zoom
                            translationX = translation.x; translationY = translation.y
                        }
                    })
            }
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp).size(40.dp).clip(CircleShape)
                .background(Color.White.copy(alpha = 0.2f)).clickable(onClick = close), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, localizeLabel("Close"), tint = Color.White)
            }
        }
    }
}

/** The first tile of a place's photos: Google Street View looking at the place. */
@Composable
fun StreetViewTile(model: AppModel, place: Place, height: Dp, fillWidth: Boolean = false) {
    val ctx = LocalContext.current
    if (AppSettings.noGoogle) return
    var pano by remember(place.id, place.streetViewHint) {
        mutableStateOf(place.streetViewHint?.let { StreetView.Panorama(it.id, place.location, heading = it.yaw ?: 0.0) })
    }
    var loaded by remember(place.id, place.streetViewHint) { mutableStateOf(place.streetViewHint != null) }
    fun heading(p: StreetView.Panorama): Double = place.streetViewHint?.takeIf { it.id == p.id }?.yaw
        ?: if (p.location.distanceTo(place.location) > 2) Geo.bearing(p.location, place.location) else p.heading
    LaunchedEffect(place.id, place.location, place.streetViewHint) {
        delay(20)
        val hint = place.streetViewHint
        val resolved = withContext(Dispatchers.IO) {
            hint?.let { StreetView.byId(it.id) } ?: StreetView.find(place.location)
                ?: hint?.let { StreetView.Panorama(it.id, place.location, heading = it.yaw ?: 0.0) }
        }
        if (resolved != null) pano = resolved
        loaded = true
        if (resolved != null && DemoScript.step == "streetview") {
            model.openStreetView(StreetViewRequest(place.name, resolved, heading(resolved)))
        }
    }
    val sizeMod = if (fillWidth) Modifier.fillMaxSize() else Modifier.size(height * 1.4f, height)
    val p = pano
    if (p != null) {
        val heading = heading(p)
        Box(sizeMod.clip(RoundedCornerShape(14.dp))
            .clickable { model.openStreetView(StreetViewRequest(place.name, p, heading)) }) {
            val thumbnail = remember(ctx, p.id, heading) {
                ImageRequest.Builder(ctx).data(StreetView.thumbnailUrl(p, heading)).size(540, 380).crossfade(120).apply {
                    StreetView.imageHeaders.forEach { (name, value) -> addHeader(name, value) }
                }.build()
            }
            AsyncImage(thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(secondaryText.copy(alpha = 0.15f)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
            Row(Modifier.align(Alignment.BottomStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Streetview, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text("Street View", fontSize = KType.caption, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    } else {
        Box(sizeMod.clip(RoundedCornerShape(14.dp)).background(interfaceTonal)
            .clickable {
                val at = "${place.location.lat.plain()},${place.location.lng.plain()}"
                ctx.open("https://www.google.com/maps/@?api=1&map_action=pano&viewpoint=$at")
            }, contentAlignment = Alignment.Center) {
            Text(if (loaded) kt("Open Street View", "Otevřít Street View") else kt("Loading…", "Načítání…"), color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = KType.caption)
        }
    }
}

internal fun transitInk(leg: TransitLeg): Color {
    val background = Color(0xFF000000 or leg.mapColor).luminance()
    leg.textColor?.let {
        val ink = Color(0xFF000000 or it)
        val luminance = ink.luminance()
        val contrast = (maxOf(background, luminance) + 0.05f) / (minOf(background, luminance) + 0.05f)
        if (contrast >= 4.5f) return ink
    }
    return if (background > 0.179f) Color.Black else Color.White
}

/** A transit line's badge in its own colors. */
@Composable
fun LineChip(leg: TransitLeg) {
    val bg = Color(0xFF000000 or leg.mapColor)
    val fg = transitInk(leg)
    Row(Modifier.heightIn(min = 26.dp).clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(vehicleIcon(leg.vehicle), null, tint = fg, modifier = Modifier.size(12.dp))
        Text(leg.line.ifEmpty { leg.mode.lowercase().replaceFirstChar { it.uppercase() } }, fontSize = KType.caption, fontWeight = FontWeight.Bold, color = fg, maxLines = 1)
    }
}

fun vehicleIcon(v: TransitLeg.Vehicle) = when (v) {
    TransitLeg.Vehicle.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    TransitLeg.Vehicle.BUS -> Icons.Filled.DirectionsBus
    TransitLeg.Vehicle.TROLLEYBUS -> Icons.Filled.DirectionsBus
    TransitLeg.Vehicle.METRO -> Icons.Filled.Subway
    TransitLeg.Vehicle.TRAM -> Icons.Filled.Tram
    TransitLeg.Vehicle.TRAIN -> Icons.Filled.Train
    TransitLeg.Vehicle.FERRY -> Icons.Filled.DirectionsBoat
    TransitLeg.Vehicle.OTHER -> Icons.Filled.DirectionsTransit
}

/**
 * A place's Google reviews inside Kite (GitHub #70): stars, who, when and what they said, the ones
 * Google Maps shows first. When Google won't list them, a button opens them on Google.
 */
@Composable
fun ReviewsList(place: Place) {
    val ctx = LocalContext.current
    val dark = LocalDark.current
    // Google's list of reviews stopped answering apps (checked 2026-11-21): the one review Google
    // sends with the place, and the full list on Google's own page.
    val reviews: List<GoogleReview>? = null
    val failed = true
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        place.rating?.let { rating ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(String.format(Locale.US, "%.1f", rating), fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = primaryText)
                Column {
                    Text(starsText(rating), fontSize = 18.sp, color = Color(0xFFF59E0B))
                    place.reviewCount?.let { Text("%,d reviews on Google".format(it), fontSize = KType.subheadline, color = secondaryText) }
                }
            }
        }
        val list = reviews
        if (list != null) {
            list.forEach { r ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AccountCircle, null, tint = secondaryText, modifier = Modifier.size(30.dp))
                        Column {
                            Text(r.author, fontSize = KType.subheadline, fontWeight = FontWeight.Bold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(r.rating?.let { starsText(it.toDouble()) }, r.whenText).joinToString("  "), fontSize = KType.caption, color = secondaryText)
                        }
                    }
                    Text(r.text, fontSize = KType.subheadline, color = primaryText)
                }
                HorizontalDivider()
            }
        } else if (!failed) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(localizeLabel("Loading reviews…"), color = secondaryText)
            }
        }
        if ((failed || list?.isEmpty() == true) && place.featuredReview != null) {
            Text("“${place.featuredReview}”", fontSize = KType.subheadline, color = primaryText)
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(interfaceTonal)
            .clickable { ctx.open(GoogleReviews.webUrl(place)) }, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.RateReview, null, tint = interfaceOnTonal, modifier = Modifier.size(20.dp))
            Text(if (list?.isNotEmpty() == true) "More reviews on Google" else "Read the reviews on Google", fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, color = interfaceOnTonal)
        }
    }
}

private fun starsText(rating: Double): String = (0 until 5).joinToString("") { if (rating - it >= 0.5) "★" else "☆" }
