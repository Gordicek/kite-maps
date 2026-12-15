@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import app.kite.core.Daylight
import app.kite.core.LatLng
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.core.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Kite's colors: a deep navy night look with one bright teal for "go".
 * Sized and colored for a phone in a car holder. The same values as the iPhone app.
 */
object Vela {
    val teal = Color(0xFF2B5B7A)
    val tealLight = Color(0xFF68AED6)
    val routeBlue = Color(0xFF2F7BFF)
    val open = Color(0xFF16A34A)
    val openDark = Color(0xFF4ADE80)
    val closed = Color(0xFFDC2626)
    val closedDark = Color(0xFFF87171)
    val star = Color(0xFFF9AB00)
    val camera = Color(0xFFFF8A00)
    val police = Color(0xFF2F7BFF)


    fun accent(dark: Boolean) = if (dark) Color(0xFF68AED6) else Color(0xFF2B5B7A)
    fun onAccent(dark: Boolean) = if (dark) Color(0xFF0A1926) else Color(0xFFFFFFFF)
    fun accentText(dark: Boolean) = if (dark) Color(0xFF7BC0E6) else Color(0xFF234D69)
    fun sheet(dark: Boolean) = if (dark) Color(0xFF111827) else Color(0xFFFFFFFF)
    fun surface(dark: Boolean) = if (dark) Color(0xFF182234) else Color(0xFFFFFFFF)
    fun ground(dark: Boolean) = if (dark) Color(0xFF0B111C) else Color(0xFFF2F4F7)
    fun chip(dark: Boolean) = if (dark) Color(0xFF223047) else Color(0xFFE7ECF3)
    /** A soft amber for "worth knowing" chips, like a longer route or a road charge. */
    fun warnFill(dark: Boolean) = if (dark) Color(0xFF3A2A10) else Color(0xFFFDEFD9)
    fun warnText(dark: Boolean) = if (dark) Color(0xFFFBBF24) else Color(0xFF9A4A08)
    fun tonal(dark: Boolean) = if (dark) Color(0xFF1A3549) else Color(0xFFDCEAF3)
    fun onTonal(dark: Boolean) = if (dark) Color(0xFFCDE6F6) else Color(0xFF183C54)
    fun muted(dark: Boolean) = if (dark) Color(0xFF9BA8BE) else Color(0xFF5D6A7D)
    fun primary(dark: Boolean) = if (dark) Color(0xFFF4F7FC) else Color(0xFF101828)
}

/** Whether the screen is in dark colors right now. */
data class MapChrome(val accent: Color?, val panel: Color?) {
    fun panel(dark: Boolean): Color {
        val fallback = Vela.surface(dark)
        return panel?.withContrast(Vela.muted(dark), fallback) ?: fallback
    }

    fun primary(dark: Boolean): Color =
        (accent ?: Vela.accentText(dark)).withContrast(panel(dark), Vela.primary(dark))

    fun icon(dark: Boolean, preferred: Color? = null): Color =
        (preferred ?: accent ?: Vela.primary(dark)).withContrast(panel(dark), Vela.primary(dark))
}

private fun Color.withContrast(background: Color, fallback: Color): Color {
    val base = background.luminance()
    for (step in 0..10) {
        val candidate = lerp(this, fallback, step / 10f)
        val light = candidate.luminance()
        if ((maxOf(base, light) + 0.05f) / (minOf(base, light) + 0.05f) >= 4.5f) return candidate
    }
    return fallback
}

internal data class PanelTones(val sheet: Color, val ground: Color, val surface: Color, val chip: Color)

/**
 * The accent colour the interface is tinted with. Monochrome means monochrome: a picked accent
 * colour would otherwise keep tinting every icon, pill and control that reads the accent,
 * whatever the palette variant says, until the app was restarted.
 */
internal fun pickedAccent(accentHex: String?, variant: M3PaletteVariant): Color? =
    accentHex?.takeIf { MapPalette.isColor(it) }?.let { hex ->
        // "#RRGGBB" or "#AARRGGBB", the forms the colour picker writes.
        val value = hex.removePrefix("#").toLong(16)
        if (hex.length == 7) Color(0xFF000000L or value) else Color(value)
    }.takeUnless { variant == M3PaletteVariant.MONOCHROME }

/**
 * How much of the accent a surface takes under the "Surface shading" setting: [percent] scaled by
 * the palette variant and by the surface's [weight]. A dark surface shows a tint only faintly, so
 * it takes half again as much of it; the caps keep every surface a surface.
 */
internal fun surfaceShading(percent: Int, variant: M3PaletteVariant, dark: Boolean, weight: Float): Float {
    val shade = (percent.coerceIn(0, 100) / 100f) * when (variant) {
        M3PaletteVariant.MONOCHROME -> 0f
        M3PaletteVariant.NEUTRAL -> 0.55f
        M3PaletteVariant.VIBRANT -> 1.15f
        M3PaletteVariant.EXPRESSIVE -> 1.10f
        M3PaletteVariant.TONAL_SPOT -> 1.0f
    }
    return (shade * weight * (if (dark) 1.5f else 1f)).coerceIn(0f, if (dark) 0.34f else 0.24f)
}

/**
 * The four surface levels of a chosen panel colour. [tint] and [shade] carry the "Surface shading"
 * setting into them the same way [surfaceShading] does for the default scheme, in dark mode as in
 * light mode: the lift towards ink comes first, the accent tint follows it, so a card in Saved and
 * a card in Settings at the same level share one colour.
 */
internal fun panelTones(
    base: Color, dark: Boolean, amoled: Boolean = false,
    tint: Color? = null, shade: (Float) -> Float = { 0f },
): PanelTones {
    // AMOLED black: true black sheet/ground/surface with a subtly lifted chip tone.
    if (dark && amoled) return PanelTones(Color.Black, Color.Black, Color.Black, Color(0xFF222222))
    // A chosen #000000 night panel: backgrounds and floating panels stay pure black while
    // nested cards (Settings, Saved) keep a lifted, elevated surface.
    if (dark && base == Color.Black) return PanelTones(Color.Black, Color.Black, Color(0xFF171717), Color(0xFF262626))
    // Preserve the selected main surface, then lift nested items in refined Material 3 tonal steps.
    val ink = if (dark) Color(0xFFE6ECF5) else Color.Black
    fun tone(lift: Float, weight: Float): Color {
        val lifted = Color(base.red + (ink.red - base.red) * lift,
            base.green + (ink.green - base.green) * lift, base.blue + (ink.blue - base.blue) * lift)
        val alpha = shade(weight)
        return if (tint == null || alpha <= 0f) lifted else lerp(lifted, tint, alpha)
    }
    // The weights are those of the default scheme's levels: ground, the card surface, the chip.
    return if (dark) PanelTones(base, tone(0.055f, 0.22f), tone(0.095f, 0.31f), tone(0.15f, 0.34f))
    else PanelTones(base, tone(0.045f, 0.22f), tone(0.075f, 0.31f), tone(0.115f, 0.34f))
}

private val LocalPanelTones = androidx.compose.runtime.compositionLocalOf<PanelTones?> { null }
internal val LocalBaseDark = staticCompositionLocalOf { true }
internal val LocalMapBadgeColors = staticCompositionLocalOf { MapIcons.BadgeColors.FALLBACK }

val LocalMapChrome = staticCompositionLocalOf<MapChrome?> { null }
val LocalInterfacePalette = staticCompositionLocalOf { InterfacePalette.EXPRESSIVE }
private val LocalInterfaceScheme = staticCompositionLocalOf<ColorScheme?> { null }
internal val LocalSettingsPalette = staticCompositionLocalOf<ColorScheme?> { null }

val mapControlTint: Color @Composable get() {
    val chrome = LocalMapChrome.current
    return if (chrome?.accent != null) interfaceAccentText else primaryText
}
val interfaceSurface: Color @Composable get() =
    LocalPanelTones.current?.surface ?: LocalInterfaceScheme.current?.surfaceContainerHigh ?: Vela.surface(LocalDark.current)
val interfaceSheet: Color @Composable get() =
    LocalPanelTones.current?.sheet ?: LocalInterfaceScheme.current?.surfaceContainerLow ?: Vela.sheet(LocalDark.current)
val interfaceChip: Color @Composable get() =
    LocalPanelTones.current?.chip ?: LocalInterfaceScheme.current?.surfaceContainerHighest ?: Vela.chip(LocalDark.current)

val interfaceTonal: Color @Composable get() =
    LocalInterfaceScheme.current?.secondaryContainer ?: Vela.tonal(LocalDark.current)
val interfaceOnTonal: Color @Composable get() =
    LocalInterfaceScheme.current?.onSecondaryContainer ?: Vela.onTonal(LocalDark.current)

val interfaceHighlight: Color @Composable get() =
    LocalInterfaceScheme.current?.primaryContainer ?: lerp(interfaceSheet, interfaceAccent, 0.13f)
val interfaceOnHighlight: Color @Composable get() =
    LocalInterfaceScheme.current?.onPrimaryContainer ?: primaryText

val interfaceGround: Color @Composable get() =
    LocalPanelTones.current?.ground ?: LocalInterfaceScheme.current?.background ?: Vela.ground(LocalDark.current)
val interfaceAccent: Color @Composable get() =
    MaterialTheme.colorScheme.primary
val interfaceAccentText: Color @Composable get() {
    val chrome = LocalMapChrome.current
    val scheme = LocalInterfaceScheme.current
    val dark = LocalDark.current
    return when {
        chrome?.accent != null -> chrome.primary(dark).withContrast(interfaceSurface, primaryText)
        scheme != null -> scheme.primary.withContrast(interfaceSurface, primaryText)
        chrome != null -> chrome.primary(dark)
        else -> Vela.accentText(dark)
    }
}
val interfaceOnAccent: Color @Composable get() =
    MaterialTheme.colorScheme.onPrimary

val LocalDark = staticCompositionLocalOf { true }

/** The rounded type, like the iPhone's SF Rounded. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Rounded: FontFamily = FontFamily(
    listOf(400, 500, 600, 700, 800, 900).map { w ->
        Font(R.font.nunito, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    }
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private val RoundedBold: FontFamily = FontFamily(
    listOf(400 to 550, 500 to 650, 600 to 750, 700 to 850, 800 to 900, 900 to 900).map { (w, varW) ->
        Font(R.font.nunito, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(varW)))
    }
)

private val ModernMediumSans: FontFamily by lazy {
    runCatching {
        android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)?.let(::FontFamily)
    }.getOrNull() ?: FontFamily.SansSerif
}

private val AirLightSans: FontFamily by lazy {
    runCatching {
        android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)?.let(::FontFamily)
    }.getOrNull() ?: FontFamily.SansSerif
}

private val CompactSans: FontFamily by lazy {
    runCatching {
        android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL)?.let(::FontFamily)
    }.getOrNull() ?: FontFamily.SansSerif
}

private val CompactBoldSans: FontFamily by lazy {
    runCatching {
        android.graphics.Typeface.create("sans-serif-condensed-medium", android.graphics.Typeface.NORMAL)?.let(::FontFamily)
    }.getOrNull() ?: CompactSans
}

fun fontFamilyFor(font: AppFont): FontFamily = when (font) {
    AppFont.ROUNDED -> Rounded
    AppFont.MODERN -> ModernMediumSans
    AppFont.AIR -> AirLightSans
    AppFont.ROUNDED_BOLD -> RoundedBold
    AppFont.CONDENSED_BOLD -> CompactBoldSans
    AppFont.SYSTEM -> FontFamily.Default
    AppFont.CLEAN -> FontFamily.SansSerif
    AppFont.COMPACT -> CompactSans
    AppFont.EDITORIAL -> FontFamily.Serif
    AppFont.MONO -> FontFamily.Monospace
}

val LocalAppFont = staticCompositionLocalOf { Rounded }

/** Text sizes matching iOS's at the "xLarge" type size the iPhone app never goes below. */
object KType {
    val largeTitle = 36.sp
    val title = 30.sp
    val title2 = 24.sp
    val title3 = 22.sp
    val headline = 19.sp
    val body = 19.sp
    val callout = 18.sp
    val subheadline = 17.sp
    val footnote = 15.sp
    val caption = 14.sp
    val caption2 = 13.sp
}

private val LocalWallpaperPalettes = staticCompositionLocalOf<Pair<MapPalette, MapPalette>?> { null }

@Composable
internal fun wallpaperMapPalette(dark: Boolean): MapPalette? =
    LocalWallpaperPalettes.current?.let { if (dark) it.second else it.first }

@Composable
internal fun mapPalette(dark: Boolean): MapPalette =
    AppSettings.resolveMapPalette(dark, wallpaperMapPalette(dark))

internal fun ColorScheme.mapArtwork(dark: Boolean): MapPalette {
    fun hex(color: Color) = String.format(java.util.Locale.ROOT, "#%06X", color.toArgb() and 0xFFFFFF)
    val accent = hex(primary)
    if (!dark) {
        val classic = MapPalette.default(false)
        fun tint(field: MapColor, amount: Double) = mixMapColor(classic[field], accent, amount)
        val road = tint(MapColor.STREETS, 0.055)
        val highway = tint(MapColor.HIGHWAYS, 0.36)
        return MapPalette(listOf(tint(MapColor.LAND, 0.07), tint(MapColor.WATER, 0.06),
            tint(MapColor.PARKS, 0.10), tint(MapColor.BUILDINGS, 0.12), road, highway, accent))
    }
    // Rich calm night base tinted cleanly by Material You primary/secondary/tertiary without glare
    val land = mixMapColor("#1F2530", accent, 0.16)
    val water = mixMapColor("#153C5C", hex(secondary), 0.14)
    val parks = mixMapColor("#215237", hex(tertiary), 0.12)
    val buildings = mixMapColor("#333D4E", accent, 0.24)
    val road = mixMapColor("#435066", accent, 0.24)
    val highway = mixMapColor("#647694", accent, 0.44)
    return MapPalette(listOf(land, water, parks, buildings, road, highway, accent), horizon = false)
}

private fun fallbackExpressiveLight(): ColorScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    background = Color(0xFFFEF7FF),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FA),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0),
)

private fun fallbackExpressiveDark(): ColorScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    background = Color(0xFF141218),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
)

private fun colorFromHsv(hue: Float, sat: Float, value: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    return Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))))
}

internal fun previewSeedTriad(seed: Color, variant: M3PaletteVariant, dark: Boolean): Triple<Color, Color, Color> {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(seed.toArgb(), hsv)
    val h = hsv[0]
    val s = hsv[1].coerceAtLeast(0.18f)
    return when (variant) {
        M3PaletteVariant.TONAL_SPOT -> Triple(
            colorFromHsv(h, (s * 0.72f).coerceIn(0.32f, 0.78f), if (dark) 0.84f else 0.56f),
            colorFromHsv(h + 10f, (s * 0.34f).coerceIn(0.14f, 0.36f), if (dark) 0.78f else 0.48f),
            colorFromHsv(h + 52f, (s * 0.62f).coerceIn(0.28f, 0.72f), if (dark) 0.86f else 0.54f),
        )
        M3PaletteVariant.NEUTRAL -> Triple(
            colorFromHsv(h, (s * 0.28f).coerceIn(0.08f, 0.26f), if (dark) 0.82f else 0.46f),
            colorFromHsv(h + 8f, (s * 0.18f).coerceIn(0.06f, 0.18f), if (dark) 0.76f else 0.44f),
            colorFromHsv(h + 36f, (s * 0.24f).coerceIn(0.08f, 0.24f), if (dark) 0.80f else 0.48f),
        )
        M3PaletteVariant.VIBRANT -> Triple(
            colorFromHsv(h, s.coerceIn(0.70f, 0.96f), if (dark) 0.90f else 0.58f),
            colorFromHsv(h + 18f, (s * 0.68f).coerceIn(0.45f, 0.82f), if (dark) 0.84f else 0.50f),
            colorFromHsv(h + 68f, (s * 0.84f).coerceIn(0.55f, 0.92f), if (dark) 0.92f else 0.56f),
        )
        M3PaletteVariant.EXPRESSIVE -> Triple(
            colorFromHsv(h, (s * 0.82f).coerceIn(0.42f, 0.88f), if (dark) 0.86f else 0.56f),
            colorFromHsv(h - 24f, (s * 0.42f).coerceIn(0.18f, 0.44f), if (dark) 0.78f else 0.46f),
            colorFromHsv(h + 115f, (s * 0.86f).coerceIn(0.52f, 0.92f), if (dark) 0.94f else 0.62f),
        )
        M3PaletteVariant.MONOCHROME -> Triple(
            if (dark) Color(0xFFE4E4E7) else Color(0xFF27272A),
            if (dark) Color(0xFFA1A1AA) else Color(0xFF52525B),
            if (dark) Color(0xFFD4D4D8) else Color(0xFF3F3F46),
        )
    }
}

internal fun buildM3ExpressiveScheme(
    seed: Color?,
    systemScheme: ColorScheme,
    variant: M3PaletteVariant,
    surfaceShadingPercent: Int,
    dark: Boolean,
    amoled: Boolean,
): ColorScheme {
    val baseSeed = seed ?: systemScheme.primary
    val (pRaw, sRaw, tRaw) = previewSeedTriad(baseSeed, variant, dark)
    val shade = (surfaceShadingPercent.coerceIn(0, 100) / 100f) * when (variant) {
        M3PaletteVariant.MONOCHROME -> 0f
        M3PaletteVariant.NEUTRAL -> 0.55f
        M3PaletteVariant.VIBRANT -> 1.15f
        M3PaletteVariant.EXPRESSIVE -> 1.10f
        M3PaletteVariant.TONAL_SPOT -> 1.0f
    }
    val tintTarget = if (variant == M3PaletteVariant.MONOCHROME) (if (dark) Color(0xFF27272A) else Color(0xFFE4E4E7)) else pRaw
    fun shaded(neutral: Color, weight: Float): Color = lerp(neutral, tintTarget, surfaceShading(surfaceShadingPercent, variant, dark, weight))
    val lowest = if (amoled) Color.Black else shaded(if (dark) Color(0xFF0C0D10) else Color(0xFFFFFFFF), 0.16f)
    val ground = if (amoled) Color.Black else shaded(if (dark) Color(0xFF111317) else Color(0xFFF6F7F9), 0.22f)
    val low = if (amoled) Color(0xFF07080A) else shaded(if (dark) Color(0xFF16191F) else Color(0xFFF1F3F6), 0.25f)
    val base = if (amoled) Color(0xFF0B0C0F) else shaded(if (dark) Color(0xFF1B1F26) else Color(0xFFECEEF2), 0.28f)
    val high = if (amoled) Color(0xFF121418) else shaded(if (dark) Color(0xFF222730) else Color(0xFFE5E8EE), 0.31f)
    val highest = if (amoled) Color(0xFF1A1D22) else shaded(if (dark) Color(0xFF2B313C) else Color(0xFFDDE1E8), 0.34f)

    val onSurface = (if (dark) Color(0xFFF1F3F7) else Color(0xFF171A21)).withContrast(base, if (dark) Color.White else Color.Black)
    val onSurfaceVariant = (if (dark) lerp(Color(0xFFB3BAC6), tintTarget, (shade * 0.18f).coerceIn(0f, 0.18f))
    else lerp(Color(0xFF525A68), tintTarget, (shade * 0.18f).coerceIn(0f, 0.18f))).withContrast(base, if (dark) Color(0xFFD4DAE4) else Color(0xFF333B48))
    val outline = lerp(if (dark) Color(0xFF7B8392) else Color(0xFF747C8B), tintTarget, (shade * 0.22f).coerceIn(0f, 0.22f))
    val outlineVariant = lerp(if (dark) Color(0xFF3A414E) else Color(0xFFCAD0DC), tintTarget, (shade * 0.26f).coerceIn(0f, 0.26f))

    val primary = pRaw.withContrast(base, if (dark) Color.White else Color.Black)
    val onPrimary = if (primary.luminance() > 0.26f) Color(0xFF121316) else Color.White
    val primaryContainer = lerp(base, primary, if (dark) (if (amoled) 0.32f else 0.36f) else 0.20f)
    val onPrimaryContainer = (if (dark) lerp(primary, Color.White, 0.72f) else lerp(primary, Color.Black, 0.62f))
        .withContrast(primaryContainer, if (dark) Color.White else Color.Black)

    val secondary = sRaw.withContrast(base, if (dark) Color(0xFFE5E7EB) else Color(0xFF1F2937))
    val onSecondary = if (secondary.luminance() > 0.26f) Color(0xFF121316) else Color.White
    val secondaryContainer = lerp(base, secondary, if (dark) 0.28f else 0.18f)
    val onSecondaryContainer = (if (dark) lerp(secondary, Color.White, 0.74f) else lerp(secondary, Color.Black, 0.58f))
        .withContrast(secondaryContainer, if (dark) Color.White else Color.Black)

    val tertiary = tRaw.withContrast(base, if (dark) Color(0xFFFDE68A) else Color(0xFF3B2F0B))
    val onTertiary = if (tertiary.luminance() > 0.28f) Color(0xFF1B1606) else Color.White
    val tertiaryContainer = lerp(base, tertiary, if (dark) 0.28f else 0.22f)
    val onTertiaryContainer = (if (dark) lerp(tertiary, Color.White, 0.72f) else lerp(tertiary, Color.Black, 0.58f))
        .withContrast(tertiaryContainer, if (dark) Color.White else Color.Black)

    return systemScheme.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = ground,
        onBackground = onSurface,
        surface = ground,
        onSurface = onSurface,
        surfaceVariant = high,
        onSurfaceVariant = onSurfaceVariant,
        surfaceDim = lowest,
        surfaceBright = highest,
        surfaceContainerLowest = lowest,
        surfaceContainerLow = low,
        surfaceContainer = base,
        surfaceContainerHigh = high,
        surfaceContainerHighest = highest,
        outline = outline,
        outlineVariant = outlineVariant,
        inversePrimary = if (dark) lerp(primary, Color.Black, 0.34f) else lerp(primary, Color.White, 0.34f),
        surfaceTint = primary,
    )
}

private fun ColorScheme.withCustomAccent(
    accent: Color,
    onAccent: Color,
    dark: Boolean,
    surface: Color,
    amoled: Boolean,
): ColorScheme {
    val containerBase = when {
        amoled -> Color(0xFF101010)
        dark && surface == Color.Black -> Color(0xFF141820)
        dark -> surface
        else -> Color.White
    }
    val primaryContainer = lerp(containerBase, accent, if (dark) (if (amoled) 0.28f else 0.34f) else 0.18f)
    val onPrimaryContainer = (if (dark) lerp(accent, Color.White, 0.72f) else lerp(accent, Color.Black, 0.60f))
        .withContrast(primaryContainer, if (dark) Color.White else Color.Black)
    val secondary = lerp(accent, if (dark) Color(0xFFDDE4F0) else Color(0xFF334155), 0.24f)
    val secondaryContainer = lerp(containerBase, accent, if (dark) (if (amoled) 0.22f else 0.25f) else 0.14f)
    val onSecondaryContainer = (if (dark) lerp(accent, Color.White, 0.78f) else lerp(accent, Color.Black, 0.56f))
        .withContrast(secondaryContainer, if (dark) Color.White else Color.Black)
    val tertiary = lerp(accent, if (dark) Color(0xFFCBD5E1) else Color(0xFF475569), 0.32f)
    val tertiaryContainer = lerp(containerBase, tertiary, if (dark) (if (amoled) 0.20f else 0.24f) else 0.14f)
    val onTertiaryContainer = (if (dark) lerp(tertiary, Color.White, 0.78f) else lerp(tertiary, Color.Black, 0.56f))
        .withContrast(tertiaryContainer, if (dark) Color.White else Color.Black)
    val inversePrimary = if (dark) lerp(accent, Color.Black, 0.32f) else lerp(accent, Color.White, 0.32f)
    return copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onAccent,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onAccent,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        inversePrimary = inversePrimary,
        surfaceTint = accent,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun KiteTheme(position: () -> LatLng?, forceDark: Boolean = false, animateTunnel: Boolean = false, content: @Composable () -> Unit) {
    var clock by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(AppSettings.theme) {
        while (AppSettings.theme == ThemeMode.SUN) {
            clock = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000)
        }
    }
    val sunBucket by androidx.compose.runtime.remember {
        androidx.compose.runtime.derivedStateOf {
            position()?.let { LatLng(kotlin.math.round(it.lat * 20.0) / 20.0, kotlin.math.round(it.lng * 20.0) / 20.0) }
        }
    }
    val baseDark = when (AppSettings.theme) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.BLACK -> true
        ThemeMode.SUN -> sunBucket?.let { Daylight.isDark(it, clock) } ?: isSystemInDarkTheme()
    }
    val dark = forceDark || baseDark
    val activePalette = AppSettings.interfacePalette
    fun parse(value: String?) = value?.let { Color(android.graphics.Color.parseColor(it)) }
    val parsedNightPanel = parse(AppSettings.mapUiNightPanel)
    // AMOLED black: the toggle or the "Pure black" theme turns every card black too. A chosen
    // black night panel is NOT amoled: panelTones keeps nested surfaces lifted for it.
    val amoled = dark && (AppSettings.amoledDark || AppSettings.theme == ThemeMode.BLACK)
    val panelOverride = when {
        amoled -> Color.Black
        dark -> parse(AppSettings.mapUiNightPanel)
        else -> parse(AppSettings.mapUiDayPanel)
    }
    val m3Variant = AppSettings.m3PaletteVariant
    val chrome = MapChrome(pickedAccent(AppSettings.mapUiAccent, m3Variant), panelOverride)
    val context = LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val uiNightMask = configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
    val systemSchemes = remember(context, uiNightMask) {
        if (android.os.Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(context) to dynamicDarkColorScheme(context)
        else fallbackExpressiveLight() to fallbackExpressiveDark()
    }
    val wallpaper = remember(systemSchemes) {
        if (android.os.Build.VERSION.SDK_INT >= 31) systemSchemes.first.mapArtwork(false) to systemSchemes.second.mapArtwork(true)
        else null
    }
    val m3Shading = AppSettings.surfaceShadingPercent
    val selected = if (activePalette == InterfacePalette.EXPRESSIVE) {
        val sys = if (dark) systemSchemes.second else systemSchemes.first
        remember(chrome.accent, sys, m3Variant, m3Shading, dark, amoled) {
            buildM3ExpressiveScheme(chrome.accent, sys, m3Variant, m3Shading, dark, amoled)
        }
    } else null
    val panel = chrome.panel(dark)
    // A chosen panel colour takes the same accent and the same shading as the default scheme.
    val tintTarget = if (m3Variant == M3PaletteVariant.MONOCHROME) (if (dark) Color(0xFF27272A) else Color(0xFFE4E4E7))
    else selected?.primary ?: chrome.accent
    val tones = remember(panel, chrome.panel, dark, amoled, activePalette, chrome.accent, m3Variant, m3Shading) {
        if (activePalette == InterfacePalette.EXPRESSIVE && amoled) null
        else chrome.panel?.let {
            panelTones(panel, dark, amoled, tintTarget) { weight -> surfaceShading(m3Shading, m3Variant, dark, weight) }
        }
    }
    val ground = tones?.ground ?: selected?.background ?: Vela.ground(dark)
    val accent = if (activePalette == InterfacePalette.EXPRESSIVE && selected != null) selected.primary
    else if (chrome.accent != null) chrome.primary(dark) else selected?.primary ?: Vela.accent(dark)
    val onAccent = when {
        activePalette == InterfacePalette.EXPRESSIVE && selected != null -> selected.onPrimary
        chrome.accent == null && selected != null -> selected.onPrimary
        chrome.accent == null -> Vela.onAccent(dark)
        accent.luminance() > 0.179f -> Color(0xFF0A1926)
        else -> Color.White
    }
    val rawScheme = selected ?: if (dark) darkColorScheme(
        primary = accent, onPrimary = onAccent, background = ground,
        surface = Vela.sheet(true), onSurface = Vela.primary(true), onBackground = Vela.primary(true),
        surfaceVariant = Vela.chip(true), onSurfaceVariant = Vela.muted(true),
        secondaryContainer = Vela.tonal(true), onSecondaryContainer = Vela.onTonal(true),
    ) else lightColorScheme(
        primary = accent, onPrimary = onAccent, background = ground,
        surface = panel, onSurface = Vela.primary(false), onBackground = Vela.primary(false),
        surfaceVariant = Vela.chip(false), onSurfaceVariant = Vela.muted(false),
        secondaryContainer = Vela.tonal(false), onSecondaryContainer = Vela.onTonal(false),
    )
    // When the user chooses a custom accent color in Classic mode, derive tonal accent roles cleanly.
    val baseScheme = if (chrome.accent != null && activePalette != InterfacePalette.EXPRESSIVE) {
        rawScheme.withCustomAccent(accent, onAccent, dark, tones?.surface ?: panel, amoled)
    } else rawScheme
    val scheme = if (tones == null) baseScheme else baseScheme.copy(
        surface = tones.sheet, surfaceDim = tones.sheet, surfaceBright = tones.surface,
        surfaceContainerLowest = tones.sheet, surfaceContainerLow = tones.ground,
        surfaceContainer = tones.ground, surfaceContainerHigh = tones.surface,
        surfaceContainerHighest = tones.chip, surfaceVariant = tones.chip,
        onSurface = baseScheme.onSurface.withContrast(tones.surface, Vela.primary(dark)),
        onBackground = baseScheme.onBackground.withContrast(tones.ground, Vela.primary(dark)),
        onSurfaceVariant = baseScheme.onSurfaceVariant.withContrast(tones.chip, Vela.primary(dark)),
        outlineVariant = lerp(tones.chip, Vela.primary(dark), 0.23f),
        surfaceTint = Color.Transparent,
        secondaryContainer = if (amoled && chrome.accent == null) tones.chip else baseScheme.secondaryContainer,
        onSecondaryContainer = if (amoled && chrome.accent == null) Color(0xFFF3F3F3) else baseScheme.onSecondaryContainer,
        primaryContainer = if (amoled && chrome.accent == null) tones.chip else baseScheme.primaryContainer,
        onPrimaryContainer = if (amoled && chrome.accent == null) Color(0xFFF3F3F3) else baseScheme.onPrimaryContainer,
    )
    val defaultTones = tones ?: PanelTones(
        selected?.surfaceContainerLow ?: Vela.sheet(dark), ground,
        selected?.surfaceContainerHigh ?: Vela.surface(dark), selected?.surfaceContainerHighest ?: Vela.chip(dark),
    )
    val animatedTones = if (animateTunnel && !baseDark && !AppSettings.reducedMotion) {
        val motion = androidx.compose.animation.core.tween<Color>(170)
        PanelTones(
            androidx.compose.animation.animateColorAsState(defaultTones.sheet, motion, label = "Tunnel sheet").value,
            androidx.compose.animation.animateColorAsState(defaultTones.ground, motion, label = "Tunnel ground").value,
            androidx.compose.animation.animateColorAsState(defaultTones.surface, motion, label = "Tunnel surface").value,
            androidx.compose.animation.animateColorAsState(defaultTones.chip, motion, label = "Tunnel chip").value,
        )
    } else tones
    val displayScheme = if (animatedTones != null && animatedTones != tones) scheme.copy(
        background = animatedTones.ground,
        surface = animatedTones.sheet,
        surfaceVariant = animatedTones.chip,
        surfaceContainerLow = animatedTones.sheet,
        surfaceContainerHigh = animatedTones.surface,
        surfaceContainerHighest = animatedTones.chip,
        onSurface = scheme.onSurface.withContrast(animatedTones.sheet, Vela.primary(dark)),
        onSurfaceVariant = scheme.onSurfaceVariant.withContrast(animatedTones.surface, Vela.primary(dark)),
    ) else scheme
    val mapBadges = remember(defaultTones.sheet, scheme.onSurface, accent, onAccent) {
        MapIcons.BadgeColors(defaultTones.sheet.toArgb(), scheme.onSurface.toArgb(), accent.toArgb(), onAccent.toArgb())
    }
    val activeFont = remember(AppSettings.appFont) { fontFamilyFor(AppSettings.appFont) }
    val type = remember(activeFont) {
        val base = Typography()
        Typography(
            displayLarge = base.displayLarge.copy(fontFamily = activeFont),
            displayMedium = base.displayMedium.copy(fontFamily = activeFont),
            displaySmall = base.displaySmall.copy(fontFamily = activeFont),
            headlineLarge = base.headlineLarge.copy(fontFamily = activeFont),
            headlineMedium = base.headlineMedium.copy(fontFamily = activeFont),
            headlineSmall = base.headlineSmall.copy(fontFamily = activeFont),
            titleLarge = base.titleLarge.copy(fontFamily = activeFont, fontSize = KType.title3),
            titleMedium = base.titleMedium.copy(fontFamily = activeFont, fontSize = KType.headline),
            titleSmall = base.titleSmall.copy(fontFamily = activeFont),
            bodyLarge = base.bodyLarge.copy(fontFamily = activeFont, fontSize = KType.body),
            bodyMedium = base.bodyMedium.copy(fontFamily = activeFont, fontSize = KType.subheadline),
            bodySmall = base.bodySmall.copy(fontFamily = activeFont, fontSize = KType.footnote),
            labelLarge = base.labelLarge.copy(fontFamily = activeFont, fontSize = KType.callout),
            labelMedium = base.labelMedium.copy(fontFamily = activeFont),
            labelSmall = base.labelSmall.copy(fontFamily = activeFont),
        )
    }
    val shapes = remember(activePalette) {
        if (activePalette == InterfacePalette.EXPRESSIVE) Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ) else Shapes()
    }
    val baseDensity = LocalDensity.current
    val uiScale = if (activePalette == InterfacePalette.EXPRESSIVE) AppSettings.uiScalePercent.coerceIn(85, 115) / 100f else 1f
    val scaledDensity = remember(baseDensity, uiScale) {
        if (uiScale == 1f) baseDensity else Density(density = baseDensity.density * uiScale, fontScale = baseDensity.fontScale)
    }
    CompositionLocalProvider(LocalDensity provides scaledDensity,
        LocalDark provides dark, LocalBaseDark provides baseDark, LocalMapBadgeColors provides mapBadges,
        LocalMapChrome provides chrome, LocalInterfacePalette provides activePalette,
        LocalInterfaceScheme provides displayScheme.takeIf { selected != null || animatedTones != null || chrome.accent != null },
        LocalPanelTones provides animatedTones, LocalAppFont provides activeFont,
        LocalWallpaperPalettes provides wallpaper, LocalSettingsPalette provides displayScheme.takeIf { selected != null }) {
        MaterialExpressiveTheme(colorScheme = displayScheme, shapes = shapes, typography = type, motionScheme = MotionScheme.expressive()) {
            CompositionLocalProvider(
                LocalContentColor provides displayScheme.onSurface,
                LocalTextStyle provides TextStyle(fontFamily = activeFont, fontSize = KType.body),
            ) {
                content()
            }
        }
    }
}

/** Primary and secondary text colors for the current look. */
val primaryText: Color @Composable get() = LocalInterfaceScheme.current?.onSurface ?: Vela.primary(LocalDark.current)
val secondaryText: Color @Composable get() = LocalInterfaceScheme.current?.onSurfaceVariant ?: Vela.muted(LocalDark.current)

object Fmt {
    // The UI can be English in a metric country. Never infer units from the app language.
    var detectedCountry by mutableStateOf("")
    private val country: String get() = detectedCountry.ifBlank { java.util.Locale.getDefault().country }
    private val autoImperial: Boolean get() = country in setOf("US", "GB", "LR", "MM", "UK")

    val metric: Boolean
        get() = when (AppSettings.units) {
            UnitsMode.METRIC -> true
            UnitsMode.IMPERIAL, UnitsMode.YARDS -> false
            UnitsMode.AUTO -> !autoImperial
        }

    /** Short distances in yards, the British way. */
    val yards: Boolean
        get() = when (AppSettings.units) {
            UnitsMode.YARDS -> true
            UnitsMode.AUTO -> country == "GB" || country == "UK"
            else -> false
        }

    private fun r(x: Double) = x.roundToInt()

    fun distance(m: Double): String {
        if (metric) {
            if (m < 950) return "${r(m / 10) * 10} m"
            return if (m < 9_950) String.format(AppSettings.language.locale, "%.1f km", m / 1000) else "${r(m / 1000)} km"
        }
        if (yards) {
            val yd = m * 1.09361
            if (yd < 500) return "${max(r(yd / 10) * 10, 10)} yd"
        } else {
            val ft = m * 3.28084
            if (ft < 1000) return "${max(r(ft / 50) * 50, 50)} ft"
        }
        val mi = m / 1609.344
        return if (mi < 9.95) String.format(Locale.US, "%.1f mi", mi) else "${r(mi)} mi"
    }

    /** Words for the voice: "400 feet", "1.2 miles". */
    fun spokenDistance(m: Double): String {
        if (czechUi) return distance(m).replace(" mi", " mil").replace(" yd", " yardů").replace(" ft", " stop")
        if (metric) {
            if (m < 950) return "${r(m / 50) * 50} meters"
            val km = m / 1000
            return if (km < 1.05) "1 kilometer" else String.format(Locale.US, "%.1f kilometers", km)
        }
        if (yards) {
            val yd = m * 1.09361
            if (yd < 500) return "${max(r(yd / 50) * 50, 50)} yards"
        } else {
            val ft = m * 3.28084
            if (ft < 1000) return "${max(r(ft / 100) * 100, 100)} feet"
        }
        val mi = m / 1609.344
        if (mi < 0.3) return if (yards) "a quarter of a mile" else "a quarter mile"
        if (mi < 0.6) return "half a mile"
        if (mi < 0.9) return "three quarters of a mile"
        return if (mi < 1.05) "1 mile" else String.format(Locale.US, "%.1f miles", mi)
    }

    /** A limit for the voice: "30 miles per hour" (to the posted 5), "50 kilometers per hour". */
    fun spokenSpeed(kmh: Double): String =
        if (metric) "${max(5, r(kmh / 5) * 5)} " + kt("kilometers per hour", "kilometrů v hodině")
        else "${postedMph(kmh)} " + kt("miles per hour", "mil v hodině")

    /**
     * A limit in mph as the sign shows it, to the nearest 5. Never 0: a road mapped "walk" (about
     * 7 km/h, a car park or a living street) would round down to a "0" sign; the lowest sign is 5.
     */
    fun postedMph(kmh: Double): Int = max(5, r(kmh / 1.609344 / 5) * 5)

    /** A speed in the user's units, without the unit. */
    fun speed(kmh: Double): Int = r(if (metric) kmh else kmh / 1.609344)

    val speedUnit: String get() = if (metric) "km/h" else "mph"

    fun duration(s: Double): String {
        val mins = max(1, r(s / 60))
        if (mins < 60) return "$mins min"
        val h = mins / 60; val m = mins % 60
        return if (m == 0) "$h h" else "$h h $m min"
    }

    fun shortDuration(s: Double): String {
        val mins = max(1, r(s / 60))
        if (mins < 60) return "$mins min"
        val h = mins / 60; val m = mins % 60
        return if (m == 0) "${h}h" else "${h}h ${m}m"
    }

    /** "4 min" on foot, from metres in a straight line (a little slower than walking pace for the corners). */
    fun walkMinutes(meters: Double): String = "${maxOf(1, Math.round(meters / 70).toInt())} min"

    @Volatile private var cached24Hour: Boolean? = null
    @Volatile private var cachedFormatterKey: String = ""
    @Volatile private var cachedTimeFormatter: java.time.format.DateTimeFormatter? = null
    @Volatile private var cachedCountLocale: java.util.Locale? = null
    @Volatile private var cachedCountFormat: java.text.NumberFormat? = null

    fun refreshTimeFormat() {
        cached24Hour = runCatching { android.text.format.DateFormat.is24HourFormat(KiteApp.app) }.getOrDefault(true)
    }

    fun arrival(s: Double): String = time(Date(System.currentTimeMillis() + (s * 1000).toLong()))

    fun time(d: Date): String {
        val is24 = cached24Hour ?: run {
            val detected = runCatching { android.text.format.DateFormat.is24HourFormat(KiteApp.app) }.getOrDefault(true)
            cached24Hour = detected
            detected
        }
        val locale = java.util.Locale.getDefault()
        val zone = java.time.ZoneId.systemDefault()
        val key = "$is24|${locale.toLanguageTag()}|${zone.id}"
        var fmt = cachedTimeFormatter
        if (fmt == null || cachedFormatterKey != key) {
            fmt = java.time.format.DateTimeFormatter.ofPattern(if (is24) "H:mm" else "h:mm a", locale).withZone(zone)
            cachedFormatterKey = key
            cachedTimeFormatter = fmt
        }
        return fmt.format(d.toInstant())
    }

    fun count(n: Int): String {
        val locale = java.util.Locale.getDefault()
        val nf = if (cachedCountLocale == locale && cachedCountFormat != null) cachedCountFormat!!
        else java.text.NumberFormat.getIntegerInstance(locale).also {
            cachedCountLocale = locale
            cachedCountFormat = it
        }
        return synchronized(nf) { nf.format(n) }
    }
}

@Composable
fun statusColor(p: Place): Color {
    val dark = LocalDark.current
    if (p.permanentlyClosed) return if (dark) Vela.closedDark else Vela.closed
    return when (p.openNow) {
        true -> if (dark) Vela.openDark else Vela.open
        false -> if (dark) Vela.closedDark else Vela.closed
        null -> secondaryText
    }
}

/** "Open" in green, then "· Closes 9:30 PM" in gray, the way Vela splits Google's status. */
@Composable
fun StatusText(place: Place, fontSize: androidx.compose.ui.unit.TextUnit = KType.subheadline) {
    val c = statusColor(place)
    val gray = secondaryText
    if (place.permanentlyClosed) {
        Text("Permanently closed", color = c, fontSize = fontSize)
    } else place.statusText?.let { s ->
        val parts = s.split(" · ")
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = c)) { append(parts[0]) }
            if (parts.size > 1) withStyle(SpanStyle(color = gray)) { append(" · " + parts.drop(1).joinToString(" · ")) }
        }, fontSize = fontSize)
    }
}

@Composable
fun Stars(rating: Double, size: Dp = 13.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        for (i in 0 until 5) {
            val fill = rating - i
            Icon(
                when { fill >= 0.75 -> Icons.Filled.Star; fill >= 0.25 -> Icons.AutoMirrored.Filled.StarHalf; else -> Icons.Outlined.StarOutline },
                null, tint = Vela.star, modifier = Modifier.size(size),
            )
        }
    }
}

/** "4.7 ★★★★★ (1,341) · 0.2 mi · Sushi restaurant · $10–20" */
@Composable
fun PlaceMetaLine(place: Place, showStars: Boolean = true, here: LatLng? = null, showDistance: Boolean = true, showRating: Boolean = true, showPrice: Boolean = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showRating) {
            place.rating?.let { r ->
                Text(String.format(Locale.US, "%.1f", r), color = primaryText, fontSize = KType.subheadline, fontWeight = FontWeight.Bold)
                if (showStars) Stars(r) else Icon(Icons.Filled.Star, null, tint = Vela.star, modifier = Modifier.size(13.dp))
                place.reviewCount?.let { Text("(${Fmt.count(it)})", color = secondaryText, fontSize = KType.subheadline) }
            }
        }
        val meters = if (showDistance) here?.distanceTo(place.location) ?: place.distanceMeters else null
        val pricePart = if (showPrice) {
            val sym = place.priceSymbols
            val txt = place.priceText?.trim()?.takeIf { it.isNotEmpty() }
            when {
                sym != null && txt != null && txt.any(Char::isDigit) -> "$sym · $txt"
                txt != null && txt.any(Char::isDigit) -> txt
                sym != null -> sym
                else -> txt
            }
        } else null
        val rest = listOfNotNull(meters?.let { Fmt.distance(it) }, place.category, pricePart)
        if (rest.isNotEmpty()) {
            Text((if (showRating && place.rating != null) "· " else "") + rest.joinToString(" · "), color = secondaryText,
                fontSize = KType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Arrow for a maneuver. */
fun maneuverIcon(t: ManeuverType): ImageVector = when (t) {
    ManeuverType.DEPART, ManeuverType.STRAIGHT, ManeuverType.UNKNOWN -> Icons.Filled.ArrowUpward
    ManeuverType.ARRIVE -> Icons.Filled.Place
    ManeuverType.TURN_LEFT -> Icons.Filled.TurnLeft
    ManeuverType.TURN_RIGHT -> Icons.Filled.TurnRight
    ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.RAMP_LEFT, ManeuverType.FORK_LEFT -> Icons.Filled.TurnSlightLeft
    ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.RAMP_RIGHT, ManeuverType.FORK_RIGHT -> Icons.Filled.TurnSlightRight
    ManeuverType.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
    ManeuverType.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
    ManeuverType.UTURN -> Icons.Filled.UTurnLeft
    ManeuverType.MERGE -> Icons.Filled.Merge
    ManeuverType.ROUNDABOUT -> Icons.Filled.RoundaboutLeft
}

/** Subtle crisp border so pure-black AMOLED cards stand out cleanly against pure-black ground. */
@Composable
fun Modifier.amoledBorder(shape: Shape): Modifier =
    if (LocalDark.current && interfaceSurface == Color.Black) {
        this.border(1.dp, Color.White.copy(alpha = 0.22f), shape)
    } else this

/**
 * The surface of everything that floats over the map: map controls, chips, small bars. One
 * opaque colour for all of them, the search bar's and the dock's, with a hairline border; in the
 * pure black look a black surface with its border, so it stands out from the black ground.
 */
@Composable
fun Modifier.glass(shape: Shape, @Suppress("UNUSED_PARAMETER") solid: Boolean = false): Modifier {
    val dark = LocalDark.current
    val palette = LocalInterfacePalette.current
    val isAmoled = dark && (AppSettings.amoledDark || AppSettings.theme == ThemeMode.BLACK)
    val isBlackSheet = dark && (isAmoled || (solid && interfaceSheet == Color.Black))
    return when (palette) {
        InterfacePalette.EXPRESSIVE -> {
            if (isBlackSheet) {
                this
                    .clip(shape)
                    .background(Color.Black)
                    .border(1.dp, Color.White.copy(alpha = 0.22f), shape)
            } else {
                // A floating panel (map controls, chips) is the same surface as the search bar and
                // the dock, opaque: never a shade of its own, and the map never shows through.
                val m3Border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.42f else 0.55f)
                this
                    .clip(shape)
                    .background(interfaceSheet)
                    .border(0.75.dp, m3Border, shape)
            }
        }

    }
}

/** Adaptive Material 3 card surface. */
@Composable
fun Modifier.glossCard(shape: Shape, accentBorder: Boolean = false): Modifier {
    val dark = LocalDark.current
    val palette = LocalInterfacePalette.current
    val amoled = dark && interfaceSurface == Color.Black
    return when (palette) {
        InterfacePalette.EXPRESSIVE -> {
            val m3Fill = when {
                accentBorder -> interfaceAccent.copy(alpha = if (dark) 0.18f else 0.14f)
                amoled -> Color.Black
                else -> interfaceSurface
            }
            val m3Border = when {
                accentBorder -> interfaceAccent.copy(alpha = if (dark) 0.42f else 0.36f)
                amoled -> Color.White.copy(alpha = 0.22f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
            }
            this
                .clip(shape)
                .background(m3Fill)
                .border(if (accentBorder) 1.1.dp else 0.85.dp, m3Border, shape)
        }

    }
}

internal val LocalGuidanceControls = staticCompositionLocalOf { false }

/** Per-button icon color supporting AUTO / COLORFUL / ACCENT / MONOCHROME styles. */
@Composable
fun mapControlIconTint(id: MapControlId?, explicitTint: Color? = null): Color {
    if (LocalGuidanceControls.current) {
        return explicitTint?.withContrast(app.kite.ui.tripPanel(), app.kite.ui.tripInk()) ?: app.kite.ui.tripInk()
    }
    if (explicitTint != null) return explicitTint.withContrast(interfaceSurface, primaryText)
    return when (AppSettings.mapControlIconStyle) {
        MapControlIconStyle.INK -> primaryText
        MapControlIconStyle.AIR -> interfaceAccentText
        MapControlIconStyle.AUTO -> mapControlTint
        MapControlIconStyle.ACCENT -> interfaceAccentText
        MapControlIconStyle.MONOCHROME -> primaryText
        MapControlIconStyle.COLORFUL -> {
            val raw = when (id) {
                MapControlId.LAYERS -> Color(0xFF3B82F6)
                MapControlId.MY_LOCATION -> Color(0xFF0EA5E9)
                MapControlId.FUEL_SEARCH -> Color(0xFFF59E0B)
                MapControlId.SPEED_CAMS -> Color(0xFFEF4444)
                MapControlId.ASK_AI_VOICE -> Color(0xFFA855F7)
                MapControlId.SATELLITE -> Color(0xFF10B981)
                MapControlId.NIGHT_MAP -> Color(0xFF6366F1)
                MapControlId.COMPASS -> Color(0xFFF97316)
                MapControlId.ADD_STOP -> Color(0xFF06B6D4)
                MapControlId.VOICE -> Color(0xFF38BDF8)
                MapControlId.ROUTE_OVERVIEW -> Color(0xFF22C55E)
                MapControlId.STREET_VIEW -> Color(0xFF0284C7)
                MapControlId.TRANSIT -> Color(0xFF16877A)
                MapControlId.DEPARTURES -> Color(0xFF8B5CF6)
                MapControlId.PARKING -> Color(0xFF2563EB)
                MapControlId.VEHICLE_PROFILE -> Color(0xFF14B8A6)
                MapControlId.MEASURE -> Color(0xFFEC4899)
                MapControlId.SHARE_ETA -> Color(0xFF10B981)
                MapControlId.PAUSE_NAV -> Color(0xFFF59E0B)
                else -> interfaceAccentText
            }
            raw.withContrast(interfaceSurface, primaryText)
        }
    }
}

/** Button shape for floating map controls: circles in Classic, soft rounded squares for the modern packs. */
@Composable
fun mapControlButtonShape(pack: MapControlIconPack = AppSettings.mapControlIconPack): Shape =
    when (AppSettings.mapControlIconStyle) {
        MapControlIconStyle.INK -> androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
        MapControlIconStyle.AIR -> CircleShape
        else -> if (pack == MapControlIconPack.CLASSIC) CircleShape else androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    }

@Composable
fun Modifier.mapButtonSurface(shape: Shape): Modifier = if (LocalGuidanceControls.current) {
    clip(shape).background(app.kite.ui.tripPanel()).border(1.dp, app.kite.ui.tripInk().copy(alpha = .18f), shape)
} else when (AppSettings.mapControlIconStyle) {
    MapControlIconStyle.INK -> clip(shape).background(interfaceTonal).border(1.dp, primaryText.copy(alpha = .30f), shape)
    MapControlIconStyle.AIR -> clip(shape).background(interfaceSurface).border(1.dp, interfaceAccent.copy(alpha = .42f), shape)
    else -> glass(shape, solid = true)
}

/** Round buttons floating on the map (layers, location, compass). */
@Composable
fun MapFab(
    icon: ImageVector,
    tint: Color? = null,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    controlId: MapControlId? = null,
    preserveIcon: Boolean = false,
    onClick: () -> Unit,
) {
    val ink = mapControlIconTint(controlId, tint)
    val shape = mapControlButtonShape()
    val resolvedIcon = if (!preserveIcon && controlId != null && AppSettings.mapControlIconPack != MapControlIconPack.CLASSIC) {
        MapControlIcons.iconFor(controlId)
    } else icon
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val expressive = LocalInterfacePalette.current == InterfacePalette.EXPRESSIVE && !AppSettings.reducedMotion
    val pressScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && expressive) 0.90f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.65f, stiffness = 700f),
        label = "mapFabPress",
    )
    Box(
        modifier.size(size)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .mapButtonSurface(shape).clickable(
            interactionSource = interactionSource,
            indication = ripple(bounded = true, color = interfaceAccent),
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(resolvedIcon, null, tint = ink, modifier = Modifier.size(size * 0.46f))
    }
}

/** Pill buttons for primary and secondary actions in sheets. */
@Composable
fun PillButton(title: String, icon: ImageVector, filled: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val dark = LocalDark.current
    val expressive = LocalInterfacePalette.current == InterfacePalette.EXPRESSIVE
    val reduced = AppSettings.reducedMotion
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && expressive && !reduced) 0.95f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.68f, stiffness = 680f),
        label = "pillBtnPress",
    )
    val fill = if (filled) interfaceAccent
    else LocalInterfaceScheme.current?.secondaryContainer ?: Vela.tonal(dark)
    val c = if (filled) interfaceOnAccent
    else LocalInterfaceScheme.current?.onSecondaryContainer ?: Vela.onTonal(dark)
    Row(
        modifier.height(52.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(CircleShape).background(fill)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = if (filled) interfaceOnAccent else interfaceAccent),
                onClick = onClick,
            ).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = c, modifier = Modifier.size(20.dp))
        Text(title, color = c, fontWeight = FontWeight.Bold, fontSize = KType.body, maxLines = 1)
    }
}

@Composable
fun CircleIconButton(icon: ImageVector, modifier: Modifier = Modifier, description: String? = null, onClick: () -> Unit) {
    val chrome = LocalMapChrome.current
    val expressive = LocalInterfacePalette.current == InterfacePalette.EXPRESSIVE
    val reduced = AppSettings.reducedMotion
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && expressive && !reduced) 0.90f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.68f, stiffness = 700f),
        label = "circleBtnPress",
    )
    val bg = when {
        chrome?.accent != null && expressive -> MaterialTheme.colorScheme.secondaryContainer
        chrome?.panel != null -> interfaceChip
        else -> LocalInterfaceScheme.current?.surfaceContainerHighest ?: Vela.chip(LocalDark.current)
    }
    val tint = if (chrome?.accent != null) MaterialTheme.colorScheme.onSecondaryContainer else primaryText
    Box(
        modifier.size(44.dp)
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .clip(CircleShape)
            .background(bg)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = interfaceAccent),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}
