@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import kotlin.math.roundToInt

/** Whether the Android 17 / Material 3 Expressive visual system is currently active. */
@Composable
internal fun isM3Expressive(): Boolean = LocalInterfacePalette.current == InterfacePalette.EXPRESSIVE

/**
 * Coordinates Expand-All / Collapse-All state and persists user open/closed accordion choices across
 * Settings, Saved, and Layers. Uses derivedStateOf so toggling one group never invalidates the root header
 * unless anyExpanded actually flips.
 */
internal class M3AccordionController(
    initialExpandAll: Boolean = true,
    private val persist: Boolean = true,
) {
    var expandAllEpoch by mutableIntStateOf(0)
        private set
    var expandAllTarget by mutableStateOf(initialExpandAll)
        private set
    private val states = mutableStateMapOf<String, Boolean>()

    private fun readCollapsed(): Set<String> =
        if (!persist) emptySet() else runCatching { AppSettings.collapsedM3Groups }.getOrDefault(emptySet())

    private fun writeCollapsed(next: Set<String>) {
        if (!persist) return
        runCatching { AppSettings.collapsedM3Groups = next }
    }

    val hasGroups: Boolean get() = states.isNotEmpty()

    fun register(key: String, defaultExpanded: Boolean): Boolean {
        return states.getOrPut(key) {
            if (persist && defaultExpanded) key !in readCollapsed()
            else defaultExpanded
        }
    }

    fun isExpanded(key: String, defaultExpanded: Boolean): Boolean =
        states[key] ?: (if (persist && defaultExpanded) key !in readCollapsed() else defaultExpanded)

    fun setExpanded(key: String, expanded: Boolean) {
        states[key] = expanded
        if (persist) {
            val cur = readCollapsed()
            val updated = if (expanded) cur - key else cur + key
            if (updated != cur) writeCollapsed(updated)
        }
    }

    fun toggle(key: String, defaultExpanded: Boolean) {
        val next = !isExpanded(key, defaultExpanded)
        setExpanded(key, next)
        KiteDebugRecorder.record("M3", if (next) "accordion_expand" else "accordion_collapse", key)
    }

    val anyExpanded: Boolean by derivedStateOf { states.values.any { it } }

    fun toggleAll() {
        val next = !anyExpanded
        expandAllTarget = next
        expandAllEpoch++
        val keys = states.keys.toList()
        keys.forEach { states[it] = next }
        if (persist && keys.isNotEmpty()) {
            val cur = readCollapsed()
            val updated = if (next) cur - keys.toSet() else cur + keys
            if (updated != cur) writeCollapsed(updated)
        }
        KiteDebugRecorder.record("M3", if (next) "accordion_expand_all" else "accordion_collapse_all", "count=${states.size}")
    }
}

internal val LocalM3AccordionController = staticCompositionLocalOf<M3AccordionController?> { null }

/**
 * Resolves circular icon badge colors (container fill + icon tint) for Material 3 Expressive pills and rows.
 * Supports Colorful Icons (`SettingsIconColors.COLORFUL`), M3 Tonal (`AUTOMATIC`), Accent (`ACCENT`), and Monochrome.
 */
@Composable
internal fun m3IconColors(fallbackHex: Long): Pair<Color, Color> {
    val dark = LocalDark.current
    val scheme = MaterialTheme.colorScheme
    val mode = AppSettings.settingsIconColors
    return when (mode) {
        SettingsIconColors.COLORFUL -> {
            val base = Color(0xFF000000 or fallbackHex)
            val container = if (dark) base.copy(alpha = 0.24f) else base.copy(alpha = 0.15f)
            val tint = if (dark) Color(
                red = (base.red * 0.65f + 0.35f).coerceIn(0f, 1f),
                green = (base.green * 0.65f + 0.35f).coerceIn(0f, 1f),
                blue = (base.blue * 0.65f + 0.35f).coerceIn(0f, 1f),
                alpha = 1f,
            ) else base
            container to tint
        }
        SettingsIconColors.ACCENT -> {
            scheme.primaryContainer to scheme.onPrimaryContainer
        }
        SettingsIconColors.MONOCHROME -> {
            scheme.surfaceContainerHighest to scheme.onSurface
        }
        SettingsIconColors.AUTOMATIC -> {
            scheme.secondaryContainer to scheme.onSecondaryContainer
        }
    }
}

/**
 * Material 3 Expressive circular tonal action button (used in top bar: Back, Search, Colorful Icons, Expand/Collapse, Debug).
 */
@Composable
internal fun M3TopCircleButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = AppSettings.reducedMotion
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.90f else 1f,
        animationSpec = if (reduced) snap() else spring(dampingRatio = 0.72f, stiffness = 700f),
        label = "m3TopBtnScale",
    )
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val activeFill = interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f)
    val bg by animateColorAsState(
        targetValue = if (active) activeFill else if (amoled) Color.Black else interfaceSheet,
        animationSpec = if (reduced) snap() else tween(140),
        label = "m3TopBtnBg",
    )
    val fg by animateColorAsState(
        targetValue = if (active) interfaceAccentText else primaryText,
        animationSpec = if (reduced) snap() else tween(140),
        label = "m3TopBtnFg",
    )
    val border by animateColorAsState(
        targetValue = if (active) interfaceAccent.copy(alpha = 0.34f)
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f),
        animationSpec = if (reduced) snap() else tween(140),
        label = "m3TopBtnBorder",
    )
    Box(
        modifier = Modifier
            .size(40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, border, CircleShape)
            .clickable(interactionSource = interaction, indication = ripple(bounded = true)) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = fg, modifier = Modifier.size(19.dp))
    }
}

/**
 * Unified Settings-driven circular icon badge (obeys Colorful / Automatic / Accent / Monochrome).
 */
@Composable
internal fun M3IconBadge(
    icon: ImageVector,
    colorHex: Long,
    size: Dp = 38.dp,
    iconSize: Dp = 19.dp,
    modifier: Modifier = Modifier,
) {
    val (bg, tint) = m3IconColors(colorHex)
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * Resolves a semantic Material icon + color hex for any place category, search query, or transit/layer name.
 */
internal fun m3PlaceVisual(
    raw: String?,
    fallbackIcon: ImageVector = Icons.Filled.Place,
    fallbackHex: Long = 0x2563EB,
): Pair<ImageVector, Long> {
    val h = app.kite.core.Place.fold(raw.orEmpty())
    return when {
        h.contains("restaurant") || h.contains("restaurac") || h.contains("bistro") || h.contains("food") ||
            h.contains("jidel") || h.contains("pizza") || h.contains("burger") || h.contains("sushi") || h.contains("kebab") ->
            Icons.Filled.Restaurant to 0xEA580C
        h.contains("coffee") || h.contains("cafe") || h.contains("kavarn") || h.contains("bakery") || h.contains("pekarn") ->
            Icons.Filled.LocalCafe to 0xD97706
        h.contains("gas") || h.contains("petrol") || h.contains("fuel") || h.contains("benzin") || h.contains("cerpaci") ->
            Icons.Filled.LocalGasStation to 0xF97316
        h.contains("ev ") || h.contains("charging") || h.contains("nabij") ->
            Icons.Filled.EvStation to 0x10B981
        h.contains("supermarket") || h.contains("grocer") || h.contains("potravin") || h.contains("shop") ||
            h.contains("obchod") || h.contains("mall") ->
            Icons.Filled.ShoppingCart to 0x16A34A
        h.contains("pub") || h.contains("bar") || h.contains("pivovar") || h.contains("hospod") ->
            Icons.Filled.SportsBar to 0xEAB308
        h.contains("hotel") || h.contains("hostel") || h.contains("lodging") || h.contains("ubytov") ||
            h.contains("shelter") || h.contains("pristres") ->
            Icons.Filled.Hotel to 0x8B5CF6
        h.contains("parking") || h.contains("parkov") || h.contains("car park") ->
            Icons.Filled.LocalParking to 0x2563EB
        h.contains("park") ->
            Icons.Filled.Park to 0x16A34A
        h.contains("pharmac") || h.contains("chemist") || h.contains("lekarn") || h.contains("hospital") ||
            h.contains("nemocnic") || h.contains("doctor") ->
            Icons.Filled.LocalPharmacy to 0xDC2626
        h.contains("atm") || h.contains("cash") || h.contains("bank") ->
            Icons.Filled.LocalAtm to 0x0F766E
        h.contains("water") || h.contains("voda") ->
            Icons.Filled.WaterDrop to 0x0284C7
        h.contains("toilet") || h.contains("wc") ->
            Icons.Filled.Wc to 0x6366F1
        h.contains("bike") || h.contains("bicycl") || h.contains("kolo") || h.contains("cyklo") ->
            Icons.Filled.PedalBike to 0x16A34A
        h.contains("recycl") || h.contains("odpad") ->
            Icons.Filled.Recycling to 0x10B981
        h.contains("viewpoint") || h.contains("vyhlidk") || h.contains("peak") || h.contains("vrchol") ||
            h.contains("hik") || h.contains("turist") ->
            Icons.Filled.Landscape to 0x059669
        h.contains("train") || h.contains("rail") || h.contains("vlak") || h.contains("nadrazi") ->
            Icons.Filled.Train to 0xEA580C
        h.contains("metro") || h.contains("subway") ->
            Icons.Filled.Subway to 0x0D9488
        h.contains("tram") || h.contains("bus") || h.contains("transit") || h.contains("mhd") || h.contains("zastavk") ->
            Icons.Filled.DirectionsTransit to 0x7C3AED
        else -> fallbackIcon to fallbackHex
    }
}

/**
 * Material 3 Expressive sliding liquid-blob segmented pill bar (unified dock-pill palette in Dark & Light mode).
 */
@Composable
internal fun <T> M3SegmentedPill(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    if (options.isEmpty()) return
    val reduced = AppSettings.reducedMotion
    val haptic = LocalHapticFeedback.current
    val activeIdx = options.indexOf(selected).coerceAtLeast(0)
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val trackColor = if (amoled) Color.Black else interfaceSheet
    val indicatorColor = interfaceAccent.copy(alpha = if (dark) 0.19f else 0.15f)
    val indicatorBorder = interfaceAccent.copy(alpha = if (dark) 0.38f else 0.30f)
    val activeInk = interfaceAccentText
    val inactiveInk = secondaryText
    val border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.85.dp, border, CircleShape)
            .padding(4.dp),
    ) {
        val slotW = maxWidth / options.size
        val blobIdx by animateFloatAsState(
            targetValue = activeIdx.toFloat(),
            animationSpec = if (reduced) snap() else spring(dampingRatio = 0.66f, stiffness = 460f),
            label = "m3SegBlobIdx",
        )
        val flight = if (reduced) 0f else kotlin.math.sin(
            kotlin.math.min(kotlin.math.abs(blobIdx - activeIdx.toFloat()), 1f) * Math.PI,
        ).toFloat()
        val extraW = slotW * (0.28f * flight)
        val indicatorW = (slotW + extraW).coerceAtMost(maxWidth)
        val maxOffset = (maxWidth - indicatorW).coerceAtLeast(0.dp)
        val indicatorX = (slotW * blobIdx - extraW / 2f).coerceIn(0.dp, maxOffset)

        Box(
            Modifier
                .offset(x = indicatorX)
                .width(indicatorW)
                .fillMaxHeight()
                .graphicsLayer { scaleY = 1f - 0.07f * flight }
                .clip(CircleShape)
                .background(indicatorColor)
                .border(0.85.dp, indicatorBorder, CircleShape),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            options.forEach { opt ->
                val isSelected = opt == selected
                val ink by animateColorAsState(
                    targetValue = if (isSelected) activeInk else inactiveInk,
                    animationSpec = if (reduced) snap() else tween(140),
                    label = "m3SegText",
                )
                val itemScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.06f else 1f,
                    animationSpec = if (reduced) snap() else spring(dampingRatio = 0.50f, stiffness = 520f),
                    label = "m3SegPop",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(opt)
                            }
                        }
                        .semantics { this.selected = isSelected }
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label(opt),
                        color = ink,
                        fontSize = 13.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { scaleX = itemScale; scaleY = itemScale },
                    )
                }
            }
        }
    }
}

internal data class M3BlobItem(
    val icon: ImageVector,
    val label: String,
    val loading: Boolean = false,
)

/**
 * Material 3 Expressive sliding liquid-blob mode bar with icon + label/loading (used in Material 3 Pre-Route ModeTabs).
 */
@Composable
internal fun M3BlobModeBar(
    items: List<M3BlobItem>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    height: Dp = 50.dp,
    onSelect: (Int) -> Unit,
) {
    if (items.isEmpty()) return
    val reduced = AppSettings.reducedMotion
    val haptic = LocalHapticFeedback.current
    val activeIdx = selectedIndex.coerceIn(0, items.lastIndex)
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    val trackColor = if (amoled) Color.Black else interfaceSheet
    val indicatorColor = interfaceAccent.copy(alpha = if (dark) 0.19f else 0.15f)
    val indicatorBorder = interfaceAccent.copy(alpha = if (dark) 0.38f else 0.30f)
    val activeInk = interfaceAccentText
    val inactiveInk = secondaryText
    val border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.85.dp, border, CircleShape)
            .padding(4.dp),
    ) {
        val slotW = maxWidth / items.size
        val blobIdx by animateFloatAsState(
            targetValue = activeIdx.toFloat(),
            animationSpec = if (reduced) snap() else spring(dampingRatio = 0.66f, stiffness = 460f),
            label = "m3BlobModeIdx",
        )
        val flight = if (reduced) 0f else kotlin.math.sin(
            kotlin.math.min(kotlin.math.abs(blobIdx - activeIdx.toFloat()), 1f) * Math.PI,
        ).toFloat()
        val extraW = slotW * (0.28f * flight)
        val indicatorW = (slotW + extraW).coerceAtMost(maxWidth)
        val maxOffset = (maxWidth - indicatorW).coerceAtLeast(0.dp)
        val indicatorX = (slotW * blobIdx - extraW / 2f).coerceIn(0.dp, maxOffset)

        Box(
            Modifier
                .offset(x = indicatorX)
                .width(indicatorW)
                .fillMaxHeight()
                .graphicsLayer { scaleY = 1f - 0.07f * flight }
                .clip(CircleShape)
                .background(indicatorColor)
                .border(0.85.dp, indicatorBorder, CircleShape),
        )
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == activeIdx
                val ink by animateColorAsState(
                    targetValue = if (isSelected) activeInk else inactiveInk,
                    animationSpec = if (reduced) snap() else tween(140),
                    label = "m3BlobModeInk",
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.12f else 1f,
                    animationSpec = if (reduced) snap() else spring(dampingRatio = 0.46f, stiffness = 520f),
                    label = "m3BlobModeIconPop",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .clickable {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        }
                        .semantics { this.selected = isSelected }
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        item.icon,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { scaleX = iconScale; scaleY = iconScale },
                    )
                    if (item.loading) {
                        CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = ink)
                    } else {
                        Text(
                            text = item.label,
                            color = ink,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Full-width Expressive Stadium Pill Category Card for Level-1 Settings Hub (matching Appearance / Defaults / Notifications pills).
 */
@Composable
internal fun M3CategoryPillCard(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    colorHex: Long,
    modifier: Modifier = Modifier,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val dark = LocalDark.current
    val reduced = AppSettings.reducedMotion
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.978f else 1f,
        animationSpec = if (reduced) snap() else spring(dampingRatio = 0.76f, stiffness = 620f),
        label = "m3PillScale",
    )
    val amoled = dark && interfaceSurface == Color.Black
    val container = interfaceSurface
    val border = if (amoled) Color.White.copy(alpha = 0.22f)
    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.36f else 0.45f)
    val (iconBg, iconTint) = m3IconColors(colorHex)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(28.dp))
            .background(container)
            .border(0.9.dp, border, RoundedCornerShape(28.dp))
            .clickable(interactionSource = interaction, indication = ripple(bounded = true)) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = iconTint, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!badge.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = CircleShape,
                    ) {
                        Text(
                            badge,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (amoled) 0.35f else 0.75f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                tint = secondaryText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * Signature Material 3 Expressive Collapsible Accordion Section:
 * - Collapsed: full-width stadium pill with circular icon badge and right chevron `>`
 * - Expanded: morphs smoothly into an open header with rotated downward chevron `⌄` and
 *   snappily reveals the rounded M3 card group below it!
 */
@Composable
internal fun M3AccordionGroup(
    key: String,
    title: String,
    icon: ImageVector,
    colorHex: Long,
    footer: String? = null,
    defaultExpanded: Boolean = true,
    forceExpanded: Boolean = false,
    containerlessContent: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val controller = LocalM3AccordionController.current
    val reduced = AppSettings.reducedMotion
    val haptic = LocalHapticFeedback.current
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black

    var localExpanded by androidx.compose.runtime.saveable.rememberSaveable(key) {
        mutableStateOf(controller?.register(key, defaultExpanded) ?: defaultExpanded)
    }
    LaunchedEffect(controller?.expandAllEpoch) {
        if (controller != null && controller.expandAllEpoch > 0) {
            localExpanded = controller.expandAllTarget
        }
    }
    val expanded = forceExpanded || (controller?.isExpanded(key, localExpanded) ?: localExpanded)

    val progress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(185, easing = sectionCurve),
        label = "Disclosure shape",
    )
    val chevronAngle = 90f * progress
    // Interpolate alpha only. Animating to transparent black flashes a grey
    // intermediate colour on light palettes.
    val headerBg = (if (amoled) Color.Black else interfaceSurface).copy(alpha = 1f - progress)
    val headerBorder = (if (amoled) Color.White else MaterialTheme.colorScheme.outlineVariant)
        .copy(alpha = (1f - progress) * (if (amoled) .22f else if (dark) .36f else .45f))
    val (iconBg, iconTint) = m3IconColors(colorHex)

    val shell = RoundedCornerShape((30f - 10f * progress).dp)
    Column(modifier = modifier.fillMaxWidth().padding(top = 6.dp)
        .clip(shell).background(headerBg).border(0.9.dp, headerBorder, shell)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .clickable(enabled = !forceExpanded, indication = null,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (controller != null) {
                        controller.toggle(key, defaultExpanded)
                        localExpanded = controller.isExpanded(key, defaultExpanded)
                    } else {
                        localExpanded = !localExpanded
                        KiteDebugRecorder.record("M3", if (localExpanded) "accordion_expand" else "accordion_collapse", key)
                    }
                }
                .padding(horizontal = (14f - 8f * progress).dp, vertical = (11f - 3f * progress).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!forceExpanded) Box(
                modifier = Modifier
                    .size((38f - 12f * progress).dp)
                    .clip(CircleShape)
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = iconTint, modifier = Modifier.size((20f - 2f * progress).dp))
            }
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!forceExpanded) Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = if (expanded) kt("Collapse", "Sbalit") else kt("Expand", "Rozbalit"),
                tint = secondaryText,
                modifier = Modifier.size(20.dp).rotate(chevronAngle),
            )
        }

        SectionReveal(expanded) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp)) {
                if (containerlessContent) {
                    Column(modifier = Modifier.fillMaxWidth(), content = content)
                } else {
                    val cardShape = RoundedCornerShape(24.dp)
                    val cardFill = if (amoled) Color.Black else interfaceSurface
                    val cardBorder = if (amoled) Color.White.copy(alpha = 0.22f)
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.55f)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(cardFill)
                            .border(0.9.dp, cardBorder, cardShape),
                        content = content,
                    )
                }
                if (!footer.isNullOrBlank()) {
                    Text(
                        text = footer,
                        fontSize = KType.caption,
                        lineHeight = 17.sp,
                        color = secondaryText,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 7.dp),
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive Switch with checkmark inside the checked thumb (matching the video).
 */
@Composable
internal fun M3ExpressiveSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Switch(
        checked = checked,
        enabled = enabled,
        onCheckedChange = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onCheckedChange(it)
        },
        thumbContent = if (checked) {
            {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize),
                )
            }
        } else null,
        colors = SwitchDefaults.colors(
            checkedTrackColor = MaterialTheme.colorScheme.primary,
            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
            checkedIconColor = MaterialTheme.colorScheme.primary,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            uncheckedThumbColor = MaterialTheme.colorScheme.outline,
            uncheckedBorderColor = MaterialTheme.colorScheme.outline,
        ),
    )
}

/**
 * Material 3 Expressive floating bottom dock matching the video:
 * Outer high-contrast dynamic primary stadium pill; active tab smoothly expands into a
 * contrasting inner stadium pill with icon + bold label, while inactive tabs stay crisp icon-only buttons!
 */
@Composable
internal fun M3ExpressiveDock(
    model: AppModel,
    tabs: List<Triple<AppTab, ImageVector, String>>,
    modifier: Modifier = Modifier,
) {
    val reduced = AppSettings.reducedMotion
    val dark = LocalDark.current
    val haptic = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val amoled = dark && interfaceSurface == Color.Black

    val blurOn = AppSettings.progressiveBlur && !amoled
    val groundColor = interfaceGround
    // Opaque whatever is behind it: the dock is a surface, not a veil over the map.
    val dockBg = if (amoled) Color.Black else interfaceSheet
    val activePillBg = interfaceAccent.copy(alpha = 0.14f)
    val activeInk = interfaceAccentText
    val inactiveInk = secondaryText
    val dockBorder = BorderStroke(0.75.dp, scheme.outlineVariant.copy(alpha = if (blurOn) 0.62f else 0.48f))

    Box(
        modifier
            .fillMaxWidth()
            .then(
                if (blurOn) Modifier.drawBehind {
                    // The ground colour rising from the bottom edge. It begins well above the pill
                    // and eases out, so the fade has no edge of its own and no band behind the dock.
                    val reach = 88.dp.toPx()
                    val height = size.height + reach
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.30f to groundColor.copy(alpha = 0.10f),
                            0.58f to groundColor.copy(alpha = 0.34f),
                            0.80f to groundColor.copy(alpha = 0.66f),
                            1f to groundColor.copy(alpha = 0.94f),
                            startY = 0f, endY = height,
                        ),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, -reach),
                        size = androidx.compose.ui.geometry.Size(size.width, height),
                    )
                } else Modifier,
            )
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = dockBg,
            border = dockBorder,
            shadowElevation = 12.dp,
            tonalElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .height(60.dp)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                    .animateContentSize(
                        animationSpec = if (reduced) snap() else spring(dampingRatio = 0.78f, stiffness = 560f),
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((tab, icon, title) in tabs) {
                    val on = model.tab == tab
                    val iconScale by animateFloatAsState(if (on) 1.08f else 1f,
                        animationSpec = if (reduced) snap() else spring(dampingRatio = 0.48f, stiffness = 510f),
                        label = "dockIconScale")
                    val itemBg by animateColorAsState(
                        targetValue = if (on) activePillBg else activePillBg.copy(alpha = 0f),
                        animationSpec = if (reduced) snap() else tween(160, easing = FastOutSlowInEasing),
                        label = "m3DockItemBg",
                    )
                    val itemInk by animateColorAsState(
                        targetValue = if (on) activeInk else inactiveInk,
                        animationSpec = if (reduced) snap() else tween(150, easing = FastOutSlowInEasing),
                        label = "m3DockItemInk",
                    )
                    Row(
                        modifier = Modifier
                            .height(48.dp)
                            .widthIn(min = 48.dp)
                            .clip(CircleShape)
                            .background(itemBg)
                            .animateContentSize(animationSpec = if (reduced) snap() else spring(dampingRatio = 0.68f, stiffness = 440f))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (tab != model.tab && model.tab == AppTab.SETTINGS) {
                                    model.reloadRoutes()
                                    model.preserveSettingsSubscreen = tab == AppTab.MAP && model.settingsScreenName !in listOf("MENU", "OFFLINE")
                                    if (!model.preserveSettingsSubscreen) model.resetSettingsRoot()
                                } else if (tab == AppTab.SETTINGS && !model.offlineSettingsRequested &&
                                    (model.tab == AppTab.SETTINGS || !model.preserveSettingsSubscreen)) {
                                    model.resetSettingsRoot()
                                }
                                model.placesMenuExpanded = false
                                model.browseSearchOpen = false
                                if (model.tab != tab) {
                                    KiteDebugRecorder.record("M3", "dock_tab_tap", "${model.tab.name} -> ${tab.name}")
                                }
                                model.tab = tab
                            }
                            .padding(horizontal = if (on) 16.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(icon, contentDescription = title, tint = itemInk, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
                        if (on) {
                            Text(
                                text = title,
                                color = itemInk,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}


/**
 * Unified Material 3 Expressive stadium search pill used identically in Settings, Saved, and Pickers.
 */
@Composable
internal fun M3SearchPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    // The app's own surface tokens: they follow the accent, the variant and a chosen panel colour
    // at once, where a scheme role read directly could lag behind them.
    val bg = if (amoled) Color.Black else interfaceSurface
    val border = if (amoled) Color.White.copy(alpha = 0.22f)
    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.55f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(bg)
            .border(0.9.dp, border, CircleShape)
            .padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        M3IconBadge(Icons.Filled.Search, 0x2563EB, size = 34.dp, iconSize = 18.dp)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = primaryText, fontSize = KType.subheadline, fontFamily = LocalAppFont.current),
            cursorBrush = SolidColor(interfaceAccentText),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        color = secondaryText,
                        fontSize = KType.subheadline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            },
        )
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, kt("Clear", "Vymazat"), tint = primaryText, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * Subtle ambient accent gradient behind full-screen M3 pages (Settings, Saved, Planning, Welcome).
 */
@Composable
internal fun Modifier.m3AmbientGradient(): Modifier {
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    if (!isM3Expressive() || !AppSettings.gradientBackground || amoled) return this
    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = if (dark) 0.13f else 0.08f)
    val tertiaryGlow = MaterialTheme.colorScheme.tertiary.copy(alpha = if (dark) 0.07f else 0.05f)
    return this.drawBehind {
        val h = size.height.coerceAtLeast(1f)
        drawRect(
            Brush.verticalGradient(
                0f to primaryGlow,
                0.28f to tertiaryGlow,
                0.62f to Color.Transparent,
                startY = 0f,
                endY = h,
            ),
        )
    }
}

/**
 * Progressive frosted scrim for floating M3 headers: the ground colour fading out in a long,
 * even curve, so scrolled content dissolves under the bar instead of meeting a line.
 * A gradient, not a blur of the content: it costs nothing on any device and is the fallback
 * where a real blur is not available; the controls on top stay sharp and opaque.
 */
@Composable
internal fun M3ProgressiveBlurScrim(top: Boolean, modifier: Modifier = Modifier, gentle: Boolean = false) {
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    if (!isM3Expressive() || !AppSettings.progressiveBlur || amoled) return
    val base = interfaceGround
    // How much of the ground colour the strip holds at its solid edge.
    val peak = if (gentle) 0.50f else 0.94f
    // One ease-out curve for both ends, mirrored for the bottom: many close stops, no corner.
    val curve = listOf(0f to 1f, 0.16f to 0.90f, 0.32f to 0.72f, 0.48f to 0.53f, 0.64f to 0.35f, 0.80f to 0.18f, 0.92f to 0.06f, 1f to 0f)
    val stops = curve.map { (at, amount) -> (if (top) at else 1f - at) to base.copy(alpha = peak * amount) }
        .sortedBy { it.first }.toTypedArray()
    Box(
        modifier.fillMaxWidth().drawBehind {
            drawRect(Brush.verticalGradient(startY = 0f, endY = size.height, colorStops = stops))
        },
    )
}

/**
 * Material 3 Expressive thick capsule slider with discrete tick dots and a crisp vertical pill handle
 * (matching Android 17 Surface shading / UI scale sliders).
 */
@Composable
internal fun M3ExpressiveSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val activeTickColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.48f)
    val inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val gapColor = interfaceSurface

    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val totalSegments = (steps + 1).coerceAtLeast(1)

    fun quantize(rawFraction: Float): Float {
        val clamped = rawFraction.coerceIn(0f, 1f)
        val stepped = (clamped * totalSegments).roundToInt() / totalSegments.toFloat()
        return valueRange.start + stepped * span
    }

    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val latestValue by rememberUpdatedState(value)
    val latestOnChange by rememberUpdatedState(onValueChange)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .pointerInput(valueRange, steps) {
                detectTapGestures { offset ->
                    val next = quantize(offset.x / size.width.toFloat().coerceAtLeast(1f))
                    if (next != latestValue) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnChange(next)
                    }
                }
            }
            .pointerInput(valueRange, steps) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val next = quantize(change.position.x / size.width.toFloat().coerceAtLeast(1f))
                    if (next != latestValue) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        latestOnChange(next)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val trackH = 16.dp.toPx()
            val trackTop = (size.height - trackH) / 2f
            val thumbW = 4.dp.toPx()
            val thumbH = 28.dp.toPx()
            val gap = 4.dp.toPx()
            val corner = CornerRadius(trackH / 2f, trackH / 2f)
            val thumbX = (fraction * (size.width - thumbW) + thumbW / 2f).coerceIn(thumbW / 2f, size.width - thumbW / 2f)

            val activeEnd = (thumbX - thumbW / 2f - gap).coerceAtLeast(0f)
            if (activeEnd > 2f) {
                drawRoundRect(
                    color = activeColor,
                    topLeft = Offset(0f, trackTop),
                    size = Size(activeEnd, trackH),
                    cornerRadius = corner,
                )
            }
            val inactiveStart = (thumbX + thumbW / 2f + gap).coerceAtMost(size.width)
            if (size.width - inactiveStart > 2f) {
                drawRoundRect(
                    color = inactiveColor,
                    topLeft = Offset(inactiveStart, trackTop),
                    size = Size(size.width - inactiveStart, trackH),
                    cornerRadius = corner,
                )
            }
            // Discrete tick dots along the capsule track
            val dotRadius = 2.dp.toPx()
            val inset = 8.dp.toPx()
            val usableW = (size.width - 2 * inset).coerceAtLeast(1f)
            val dotCount = totalSegments.coerceAtMost(20)
            for (i in 0..dotCount) {
                val f = i / dotCount.toFloat()
                val dx = inset + f * usableW
                if (kotlin.math.abs(dx - thumbX) < thumbW + gap + dotRadius) continue
                val isActive = dx < thumbX
                drawCircle(
                    color = if (isActive) activeTickColor else inactiveTickColor,
                    radius = dotRadius,
                    center = Offset(dx, size.height / 2f),
                )
            }
            // Crisp vertical pill thumb handle
            drawRoundRect(
                color = gapColor,
                topLeft = Offset(thumbX - thumbW / 2f - 2.dp.toPx(), (size.height - thumbH) / 2f - 1.dp.toPx()),
                size = Size(thumbW + 4.dp.toPx(), thumbH + 2.dp.toPx()),
                cornerRadius = CornerRadius(thumbW, thumbW),
            )
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(thumbX - thumbW / 2f, (size.height - thumbH) / 2f),
                size = Size(thumbW, thumbH),
                cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f),
            )
        }
    }
}

/**
 * Defers heavy canvas/bitmap Settings previews by 1 animation frame so Settings sub-screen push transitions
 * start cleanly at 120 FPS with zero dropped frames.
 */
@Composable
internal fun DeferredSettingsPreview(
    height: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var ready by remember { mutableStateOf(AppSettings.reducedMotion) }
    LaunchedEffect(Unit) {
        if (!ready) {
            withFrameNanos { }
            ready = true
        }
    }
    if (ready) {
        content()
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)),
        )
    }
}

@Composable
internal fun Modifier.studioPanel(): Modifier {
    val shape = RoundedCornerShape(24.dp)
    return clip(shape).background(interfaceSurface)
        .border(1.dp, secondaryText.copy(alpha = 0.12f), shape)
}

@Composable
internal fun Modifier.studioChoice(selected: Boolean, onSelect: () -> Unit): Modifier {
    val shape = RoundedCornerShape(18.dp)
    val fill by animateColorAsState(if (selected) interfaceAccent.copy(alpha = 0.14f) else interfaceGround,
        label = "studio-fill")
    val edge by animateColorAsState(if (selected) interfaceAccent else secondaryText.copy(alpha = 0.16f),
        label = "studio-edge")
    return clip(shape).background(fill).border(if (selected) 1.5.dp else 1.dp, edge, shape)
        .clickable(onClick = onSelect)
}
