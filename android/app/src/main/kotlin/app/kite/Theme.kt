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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
    val teal = Color(0xFF0F766E)
    val tealLight = Color(0xFF2DD4BF)
    val routeBlue = Color(0xFF2F7BFF)
    val open = Color(0xFF16A34A)
    val openDark = Color(0xFF4ADE80)
    val closed = Color(0xFFDC2626)
    val closedDark = Color(0xFFF87171)
    val star = Color(0xFFF9AB00)
    val camera = Color(0xFFFF8A00)
    val police = Color(0xFF2F7BFF)

    fun accent(dark: Boolean) = if (dark) Color(0xFF64BEFF) else Color(0xFF14B8A6)
    fun onAccent(@Suppress("UNUSED_PARAMETER") dark: Boolean) = Color(0xFF04241F)
    fun accentText(dark: Boolean) = if (dark) Color(0xFF64BEFF) else teal
    fun sheet(dark: Boolean) = if (dark) Color(0xFF14161B) else Color.White
    fun surface(dark: Boolean) = if (dark) Color(0xFF1D2027) else Color.White
    fun ground(dark: Boolean) = if (dark) Color(0xFF0C0E12) else Color(0xFFF3F6FA)
    fun chip(dark: Boolean) = if (dark) Color(0xFF282C35) else Color(0xFFEAEEF5)
    /** A soft amber for "worth knowing" chips, like a longer route or a road charge. */
    fun warnFill(dark: Boolean) = if (dark) Color(0xFF3A2A10) else Color(0xFFFDEFD9)
    fun warnText(dark: Boolean) = if (dark) Color(0xFFFBBF24) else Color(0xFF9A4A08)
    fun tonal(dark: Boolean) = if (dark) Color(0xFF12403C) else Color(0xFFCCFBF1)
    fun onTonal(dark: Boolean) = if (dark) Color(0xFF99F6E4) else Color(0xFF134E4A)
    fun muted(dark: Boolean) = if (dark) Color(0xFFC8D0DE) else Color(0xFF64748B)
    fun primary(dark: Boolean) = if (dark) Color(0xFFFAFBFD) else Color(0xFF0F172A)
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

internal fun panelTones(base: Color, dark: Boolean, amoled: Boolean = false): PanelTones {
    if (dark && amoled) return PanelTones(Color.Black, Color.Black, Color.Black, Color(0xFF222222))
    if (dark && base == Color.Black) return PanelTones(Color.Black, Color.Black, Color(0xFF171717), Color(0xFF262626))
    // Preserve the selected main surface, then lift nested items in refined Material 3 tonal steps.
    val ink = if (dark) Color(0xFFE6ECF5) else Color.Black
    fun tone(amount: Float) = Color(base.red + (ink.red - base.red) * amount,
        base.green + (ink.green - base.green) * amount, base.blue + (ink.blue - base.blue) * amount)
    return if (dark) PanelTones(base, tone(0.055f), tone(0.095f), tone(0.15f))
    else PanelTones(base, tone(0.045f), tone(0.075f), tone(0.115f))
}

private val LocalPanelTones = androidx.compose.runtime.compositionLocalOf<PanelTones?> { null }
internal val LocalBaseDark = staticCompositionLocalOf { true }
internal val LocalMapBadgeColors = staticCompositionLocalOf { MapIcons.BadgeColors.FALLBACK }

val LocalMapChrome = staticCompositionLocalOf<MapChrome?> { null }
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

private val CompactSans: FontFamily by lazy {
    runCatching {
        android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL)?.let(::FontFamily)
    }.getOrNull() ?: FontFamily.SansSerif
}

fun fontFamilyFor(font: AppFont): FontFamily = when (font) {
    AppFont.ROUNDED -> Rounded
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

private fun refineExpressiveDark(raw: ColorScheme): ColorScheme {
    val accent = raw.primary
    val ground = lerp(Color(0xFF0D1016), accent, 0.045f)
    val sheet = lerp(Color(0xFF151A22), accent, 0.055f)
    val surface = lerp(Color(0xFF1E2430), accent, 0.065f)
    val chip = lerp(Color(0xFF283040), accent, 0.08f)
    val primary = lerp(accent, Color.White, if (accent.luminance() < 0.35f) 0.25f else 0f)
    val onPrimary = if (primary.luminance() > 0.28f) Color(0xFF08141E) else Color.White
    val secondaryContainer = lerp(surface, primary, 0.22f)
    val onSecondaryContainer = lerp(primary, Color.White, 0.80f)
    val primaryContainer = lerp(surface, primary, 0.28f)
    val onPrimaryContainer = Color(0xFFF5F8FF)
    return raw.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = Color(0xFFF0F4FA),
        background = ground,
        onBackground = Color(0xFFFAFBFD),
        surface = sheet,
        onSurface = Color(0xFFFAFBFD),
        surfaceDim = ground,
        surfaceBright = surface,
        surfaceContainerLowest = sheet,
        surfaceContainerLow = ground,
        surfaceContainer = ground,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = chip,
        surfaceVariant = chip,
        onSurfaceVariant = Color(0xFFC8D0DE),
        outline = Color(0xFF5D6B82),
        outlineVariant = Color(0xFF333E50),
        surfaceTint = Color.Transparent,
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
        ThemeMode.SUN -> sunBucket?.let { Daylight.isDark(it, clock) } ?: isSystemInDarkTheme()
    }
    val dark = forceDark || baseDark
    fun parse(value: String?) = value?.let { Color(android.graphics.Color.parseColor(it)) }
    val amoled = dark && AppSettings.amoledDark
    val panelOverride = if (amoled) Color.Black else parse(if (dark) AppSettings.mapUiNightPanel else AppSettings.mapUiDayPanel)
    val chrome = MapChrome(parse(AppSettings.mapUiAccent), panelOverride)
    val context = LocalContext.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val systemSchemes = remember(context, configuration) {
        if (android.os.Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(context) to refineExpressiveDark(dynamicDarkColorScheme(context))
        else null
    }
    val wallpaper = remember(systemSchemes) { systemSchemes?.let { it.first.mapArtwork(false) to it.second.mapArtwork(true) } }
    val selected = if (AppSettings.interfacePalette == InterfacePalette.EXPRESSIVE)
        systemSchemes?.let { if (dark) it.second else it.first } else null
    val panel = chrome.panel(dark)
    val tones = remember(panel, chrome.panel, dark, amoled) { chrome.panel?.let { panelTones(panel, dark, amoled) } }
    val ground = tones?.ground ?: selected?.background ?: Vela.ground(dark)
    val accent = if (chrome.accent != null) chrome.primary(dark) else selected?.primary ?: Vela.accentText(dark)
    val onAccent = if (chrome.accent == null && selected != null) selected.onPrimary
        else if (accent.luminance() > 0.179f) Color(0xFF071525) else Color.White
    val baseScheme = selected?.copy(primary = accent, onPrimary = onAccent, background = ground) ?: if (dark) darkColorScheme(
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
        secondaryContainer = if (amoled) tones.chip else baseScheme.secondaryContainer,
        onSecondaryContainer = if (amoled) Color(0xFFF3F3F3) else baseScheme.onSecondaryContainer,
        primaryContainer = if (amoled) tones.chip else baseScheme.primaryContainer,
        onPrimaryContainer = if (amoled) Color(0xFFF3F3F3) else baseScheme.onPrimaryContainer,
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
    val mapBadges = MapIcons.BadgeColors(defaultTones.sheet.toArgb(), scheme.onSurface.toArgb(), accent.toArgb(), onAccent.toArgb())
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
    CompositionLocalProvider(LocalDark provides dark, LocalBaseDark provides baseDark, LocalMapBadgeColors provides mapBadges,
        LocalMapChrome provides chrome, LocalInterfaceScheme provides displayScheme.takeIf { selected != null || animatedTones != null },
        LocalPanelTones provides animatedTones, LocalAppFont provides activeFont,
        LocalWallpaperPalettes provides wallpaper, LocalSettingsPalette provides selected) {
        MaterialExpressiveTheme(colorScheme = displayScheme, typography = type, motionScheme = MotionScheme.expressive()) {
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
    private val country: String get() = AppSettings.language.locale.country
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
 * See-through look for everything floating over the map (the light look): the surface color with the
 * map showing faintly through it and a thin bright edge. No shadow: one would show through the glass.
 */
@Composable
fun Modifier.glass(shape: Shape, solid: Boolean = false): Modifier {
    val dark = LocalDark.current
    val amoled = dark && interfaceSurface == Color.Black
    // Solid floating cards (Start/Destination bar, dock, FABs) share interfaceSheet with BottomSheets so dark mode matches seamlessly.
    val bg = if (solid) interfaceSheet else interfaceSurface
    return this
        .clip(shape)
        .background(bg.copy(alpha = if (solid || amoled) 1f else if (dark) 0.96f else 0.91f))
        .border(if (amoled) 1.dp else 0.75.dp, Color.White.copy(alpha = if (amoled) 0.24f else if (dark) 0.16f else 0.6f), shape)
}

/** Round buttons floating on the map (layers, location, compass). */
@Composable
fun MapFab(icon: ImageVector, tint: Color? = null, size: Dp = 48.dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ink = tint?.withContrast(interfaceSurface, primaryText) ?: mapControlTint
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Box(
        modifier.size(size).glass(CircleShape, solid = true).clickable(
            interactionSource = interactionSource,
            indication = ripple(bounded = true, color = interfaceAccent),
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(size * 0.46f))
    }
}

/** Pill buttons for primary and secondary actions in sheets. */
@Composable
fun PillButton(title: String, icon: ImageVector, filled: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val dark = LocalDark.current
    val chrome = LocalMapChrome.current
    val customized = chrome?.accent != null || chrome?.panel != null
    val fill = when {
        filled -> interfaceAccent
        customized -> interfaceGround
        else -> LocalInterfaceScheme.current?.secondaryContainer ?: Vela.tonal(dark)
    }
    Row(
        modifier.height(52.dp).clip(CircleShape).background(fill)
            .clickable(onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        val c = when {
            filled -> interfaceOnAccent
            customized -> interfaceAccentText
            else -> LocalInterfaceScheme.current?.onSecondaryContainer ?: Vela.onTonal(dark)
        }
        Icon(icon, null, tint = c, modifier = Modifier.size(20.dp))
        Text(title, color = c, fontWeight = FontWeight.Bold, fontSize = KType.body, maxLines = 1)
    }
}

@Composable
fun CircleIconButton(icon: ImageVector, modifier: Modifier = Modifier, description: String? = null, onClick: () -> Unit) {
    val chrome = LocalMapChrome.current
    val customized = chrome?.accent != null || chrome?.panel != null
    Box(modifier.size(44.dp).clip(CircleShape)
        .background(if (customized) interfaceGround else LocalInterfaceScheme.current?.surfaceContainerHighest ?: Vela.chip(LocalDark.current)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = if (customized) interfaceAccentText else primaryText, modifier = Modifier.size(20.dp))
    }
}
