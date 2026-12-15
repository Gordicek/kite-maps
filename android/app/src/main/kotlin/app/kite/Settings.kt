package app.kite

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class MapStyleMode(val label: String) { SYSTEM("App"), LIGHT("Light"), DARK("Dark"), SUN("Sunrise & sunset") }
enum class MarkerTheme(val label: String, val resource: Int? = null, val assetPack: String? = null) {
    MINIMAL("Minimal Crisp"),
    VELA("Kite Pin"),
    M3_TONAL("Material 3 Tonal"),
    MODERN("Kite Modern"),
    // Legacy enum entries kept only for safe deserialization of older preferences.
    CLASSIC("Kite Classic"),
    OSM_CARTO("OpenStreetMap Carto", assetPack = "osm-carto"),
    LUCIDE("Lucide", assetPack = "lucide"),
    MATERIAL("Material Rounded", assetPack = "material"),
    PORCELAIN("Porcelain", R.drawable.icon_porcelain),
    NIGHT("Neon", R.drawable.icon_night),
    TRAIL("Trail", R.drawable.icon_trail);

    companion object {
        val selectable = listOf(MINIMAL, VELA, M3_TONAL, MODERN)
    }
}

enum class AppFont(val label: String, val labelCs: String, val sample: String) {
    ROUNDED("Nunito Rounded", "Nunito Rounded", "Praha · 12:45 · 2,4 km"),
    MODERN("Modern Medium", "Moderní Medium", "Praha · 12:45 · 2,4 km"),
    AIR("Air Light", "Vzdušné Light", "Praha · 12:45 · 2,4 km"),
    ROUNDED_BOLD("Nunito Bold", "Nunito Výrazné", "Praha · 12:45 · 2,4 km"),
    CONDENSED_BOLD("Cockpit Bold", "Kokpit Výrazné", "Praha · 12:45 · 2,4 km"),
    SYSTEM("System Sans", "Systémové písmo", "Praha · 12:45 · 2,4 km"),
    CLEAN("Clean Grotesk", "Čisté bezpatkové", "Praha · 12:45 · 2,4 km"),
    COMPACT("Compact Cockpit", "Kompaktní kokpit", "Praha · 12:45 · 2,4 km"),
    EDITORIAL("Editorial Serif", "Redakční patkové", "Praha · 12:45 · 2,4 km"),
    MONO("Instrument Mono", "Technické mono", "Praha · 12:45 · 2,4 km");

    val displayName: String get() = kt(label, labelCs)
}

enum class MapColorMode(val label: String) {
    KITE("Kite Standard"), EXPRESSIVE("Material 3 Expressive"), CUSTOM("Custom map palettes")
}

enum class RoadStripStyle(val label: String, val csLabel: String) {
    CLASSIC("Kite Pill", "Kite pilulka"),
    HORIZON("Horizon Rail", "Horizon lišta"),
    MATERIAL3("Material 3", "Material 3"),
    TIMELINE("Timeline", "Časová osa"),
    CONTRAST("Event Cards", "Karty událostí"),
    VELA("Vela", "Vela"),
    MINIMAL("Bare Line", "Čistá linka");

    val displayName: String get() = kt(label, csLabel)
}

enum class GuidanceCardStyle(val label: String, val csLabel: String) {
    CLASSIC("Material 3", "Material 3"),
    VELA("Vela Classic", "Vela Classic"),
    COMPACT("Compact", "Kompaktní"),
    BOLD("Bold", "Výrazná"),
    HORIZON("Horizon Split", "Horizon Split"),
    HORIZON_ROAD("Horizon Road", "Horizon Silnice"),
    INK("Ink", "Inkoust"),
    AIR("Air", "Vzdušný"),
    GLASS("Minimal Glass", "Minimal Glass");

    val displayName: String get() = kt(label, csLabel)
}

enum class TurnArrowStyle(val label: String, val csLabel: String) {
    STANDARD("Standard", "Standardní"),
    VELA_LARGE("Vela Large", "Vela velká"),
    VELA_HUGE("Vela Huge", "Vela obří"),
    M3_PILL("Material 3 Pill", "Material 3 pilulka"),
    MINIMAL("Bare icon", "Čistá šipka");

    val displayName: String get() = kt(label, csLabel)
}

enum class LaneArrowStyle(val label: String, val csLabel: String) {
    STANDARD("Kite Standard", "Kite Standard"),
    HORIZON("Horizon Pill", "Horizon Pill"),
    PERSPECTIVE("Horizon 3D", "Horizon 3D silnice"),
    M3_TONAL("Material 3 Tonal", "Material 3 Tonal"),
    HIGHWAY("Highway Sign", "Dálniční cedule"),
    MINIMAL("Minimal", "Minimalistický");

    val displayName: String get() = kt(label, csLabel)
}

enum class SatelliteSource(
    val label: String,
    val csLabel: String,
    val credit: String,
    val shortCredit: String,
    val infoUrl: String,
) {
    GOOGLE_HD(
        "Google Satellite HD",
        "Google Satelit HD",
        "Imagery © Google",
        "Imagery © Google",
        "https://maps.google.com",
    ),
    CUZK_CZ(
        "ČÚZK Ortofoto ČR (Ultra HD)",
        "ČÚZK Ortofoto ČR (Ultra HD)",
        "Ortofoto © ČÚZK · Google",
        "© ČÚZK / Google",
        "https://geoportal.cuzk.cz/",
    ),
    ESRI(
        "Esri World Imagery",
        "Esri World Imagery",
        "Imagery © Esri, Vantor, Earthstar Geographics",
        "Imagery © Esri",
        "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer",
    );

    val displayName: String get() = kt(label, csLabel)
}

enum class RoadStripPosition(val label: String) { BOTTOM("Bottom"), TOP("Top"), LEFT("Left"), RIGHT("Right") }

enum class PlaceCardStyle(val en: String, val cs: String) {
    FULL("Full", "Plná"),
    MATERIAL3("Material 3", "Material 3"),
    HORIZON("Horizon Glass", "Horizon Sklo"),
    EDITORIAL("Magazine", "Magazín"),
    BOLD("Bold", "Výrazná"),
    COMPACT("Compact", "Kompaktní"),
    INK("Ink", "Inkoust"),
    AIR("Air", "Vzdušný"),
    MINIMAL("Minimal", "Minimalistická"),
}

enum class PlaceActionBarStyle(val en: String, val cs: String) {
    HERO_PILL("Big Directions + Go", "Velká Trasa + Jet"),
    COMPACT_ROW("Compact row", "Kompaktní řádek"),
    M3_TONAL("Material 3 tiles", "Material 3 dlaždice"),
    INK("Ink", "Inkoust"),
    AIR("Air", "Vzdušný"),
    BOLD_TOP("Bold split bar", "Výrazná lišta"),
}

enum class MapPoiDensity(
    val en: String,
    val cs: String,
    val reviewedZoom: Double,
    val unreviewedZoom: Double,
    val dotMinZoom: Double,
    val dotMaxZoom: Double,
    val iconPadding: Double,
    val osmMinZoom: Double,
    val overlapZoom: Double,
) {
    LESS("Sparse", "Úsporná", 15.5, 17.0, 14.0, 24.0, 10.0, 16.0, 20.0),
    BALANCED("Balanced", "Vyvážená", 15.0, 16.5, 13.5, 24.0, 7.5, 15.5, 19.5),
    MORE("Smart", "Chytrá", 14.5, 16.0, 13.0, 24.0, 5.0, 15.0, 19.0);

    val displayName: String get() = kt(en, cs)
}

enum class PlacePhotoStyle(val en: String, val cs: String) {
    CAROUSEL("Carousel", "Karusel"),
    STRIP("Classic strip", "Klasický pás"),
    GRID("Grid", "Mřížka"),
    HIDDEN("Hidden", "Skryté"),
}

enum class RouteArrowStyle(val label: String, val sprite: String, val fill: String, val edge: String, val width: Double) {
    OUTLINED("Classic", "turn-head", "#FFFFFF", "#0F766E", 10.0),
    SOLID("Dart", "turn-solid", "#37E5CC", "#103843", 9.0),
    OPEN("Chevron", "turn-open", "#FFE6A5", "#2D2414", 6.5),
    NEON("Glow", "turn-neon", "#38BDF8", "#0B2545", 9.5),
    MINIMAL("Modern", "turn-ribbon", "#FFFFFF", "#1D4ED8", 8.5),
    MATERIAL3("Material 3", "turn-m3", "#EADDFF", "#4F378B", 10.5);

    private fun activeAccentHex(accentHex: String?): String =
        accentHex?.takeIf { it.startsWith("#") && it.length == 7 }
            ?: AppSettings.mapUiAccent?.takeIf { it.startsWith("#") && it.length == 7 }
            ?: "#0F9B8F"

    fun resolvedFill(accentHex: String? = null): String =
        if (this == MATERIAL3) mixMapColor(activeAccentHex(accentHex), "#FFFFFF", 0.72) else fill

    fun resolvedEdge(accentHex: String? = null): String =
        if (this == MATERIAL3) mixMapColor(activeAccentHex(accentHex), "#0A0A0C", 0.54) else edge

    fun resolvedCore(accentHex: String? = null): String =
        if (this == MATERIAL3) activeAccentHex(accentHex) else fill
}

enum class DriveMarker(val label: String, val sprite: String, val top: Int? = null, val tilted: Int? = null) {
    ARROW("Arrow", "puck"),
    MATERIAL3("Material 3", "puck-m3"),
    VAN("Van", "puck-van", R.drawable.drive_van, R.drawable.drive_van_tilt),
    SPORT_GT("Sport GT", "puck-gt"),
    SUV_EV("SUV", "puck-suv"),
}

enum class M3PaletteVariant(val en: String, val cs: String) {
    TONAL_SPOT("Tonal spot", "Tónová"),
    NEUTRAL("Neutral", "Neutrální"),
    VIBRANT("Vibrant", "Živá"),
    EXPRESSIVE("Expressive", "Výrazná"),
    MONOCHROME("Monochrome", "Monochromatická");

    val label: String get() = kt(en, cs)
}

enum class NavigationPlaceSource(val label: String) {
    BOTH("Both"), OPENSTREETMAP("OpenStreetMap"), GOOGLE("Google Maps")
}

enum class SearchSource(val en: String, val cs: String) {
    GOOGLE("Google", "Google"),
    BOTH("Both", "Obojí"),
    OSM("OpenStreetMap", "OpenStreetMap");

    val displayName: String get() = kt(en, cs)
}

enum class MapPlacesSource(val en: String, val cs: String) {
    BOTH("Smart (Google + OSM)", "Chytré (Google + OSM)"),
    GOOGLE("Google Maps", "Google Maps"),
    OPENSTREETMAP("OpenStreetMap", "OpenStreetMap"),
    OFF("Off", "Vypnuto");

    val label: String get() = kt(en, cs)
}

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark"), BLACK("Pure black"), SUN("Sunrise & sunset") }

enum class InterfacePalette(val label: Int) {
    EXPRESSIVE(R.string.palette_expressive);
    val displayName: String get() = "Kite · Material 3 Expressive"
    val subtitle: String get() = kt("Dynamic tonal surfaces", "Dynamické barevné plochy")

    companion object {
        // Old backups and preferences migrate without resetting custom panels.
        fun fromPreference(@Suppress("UNUSED_PARAMETER") value: String?) = EXPRESSIVE
    }
}
enum class SettingsIconColors(val label: String) {
    AUTOMATIC("Follow appearance"), COLORFUL("Colorful"), ACCENT("Control accent"), MONOCHROME("Monochrome")
}

enum class MapControlIconStyle(val en: String, val cs: String, val shortEn: String, val shortCs: String) {
    AUTO("Follow theme", "Podle vzhledu", "Theme", "Vzhled"),
    COLORFUL("Colorful", "Barevné", "Color", "Barvy"),
    ACCENT("Accent color", "Barva akcentu", "Accent", "Akcent"),
    INK("Ink", "Inkoust", "Ink", "Inkoust"),
    AIR("Air", "Vzdušný", "Air", "Vzdušný"),
    MONOCHROME("Monochrome", "Jednobarevné", "Mono", "Mono");

    val label: String get() = kt(en, cs)
    val shortLabel: String get() = kt(shortEn, shortCs)
}

/** Bespoke icon sets for the floating map-control buttons. */
enum class MapControlIconPack(val en: String, val cs: String, val shortEn: String, val shortCs: String) {
    CLASSIC("Classic", "Klasické", "Classic", "Klasik"),
    MODERN("Modern sleek", "Moderní", "Modern", "Moderní"),
    DUOTONE("Duotone", "Duotone", "Duotone", "Duotone");

    val label: String get() = kt(en, cs)
    val shortLabel: String get() = kt(shortEn, shortCs)
}
enum class UnitsMode(val label: String) {
    AUTO("Automatic"), METRIC("Kilometers"), IMPERIAL("Miles and feet"), YARDS("Miles and yards (UK)")
}
enum class MapFrameRate(val en: String, val cs: String) {
    AUTO("Display refresh rate", "Obnovovací frekvence displeje"),
    FPS_60("60 FPS (battery saver)", "60 FPS (úspora baterie)");

    val label: String get() = kt(en, cs)
}

enum class NavigationEntry(val en: String, val cs: String) {
    ANCHORED("Zoom at the arrow", "Přiblížení u šipky"),
    FLYOVER("Fly from current view", "Přelet z aktuálního pohledu"),
    IMMEDIATE("Jump to the arrow", "Přeskočit k šipce");

    val label: String get() = kt(en, cs)
}

/** Everything in Settings, kept between launches. Each value is Compose state, so screens redraw when it changes. */
object AppSettings {
    private val d: SharedPreferences by lazy {
        KiteApp.app.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).also {
            // Older versions allowed the live overlay to be switched on without its parent.
            if (it.getBoolean("liveTransitVehicles", false) && !it.getBoolean("transitLines", false)) {
                it.edit().putBoolean("transitLines", true).apply()
            }
            if (it.contains("pidAccessToken")) it.edit().remove("pidAccessToken").apply()
        }
    }

    private val allPrefs = mutableListOf<Pref<*>>()

    private class Pref<T>(val key: String, val read: (SharedPreferences) -> T, val write: (SharedPreferences.Editor, T) -> Unit) :
        ReadWriteProperty<Any?, T> {
        init { allPrefs += this }
        private var state: androidx.compose.runtime.MutableState<T>? = null
        private fun s() = state ?: mutableStateOf(read(d)).also { state = it }
        fun reload(p: SharedPreferences) { state?.value = read(p) }
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = s().value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            s().value = value
            d.edit().also { write(it, value) }.apply()
        }
    }

    private val backupExcludedKeys = setOf(
        "mapboxPublicToken", "lastMapPosition", "pidAccessToken",
        "home", "work", "parking", "placeShortcuts", "favoriteStops",
        "saved", "placeFolders", "savedPlans",
    )

    fun exportAllPreferences(): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        for ((k, v) in d.all) {
            if (k in backupExcludedKeys || v == null) continue
            when (v) {
                is Boolean -> out[k] = mapOf("t" to "b", "v" to v)
                is Int -> out[k] = mapOf("t" to "i", "v" to v)
                is Long -> out[k] = mapOf("t" to "l", "v" to v)
                is Float -> out[k] = mapOf("t" to "f", "v" to v.toDouble())
                is String -> out[k] = mapOf("t" to "s", "v" to v)
                is Set<*> -> out[k] = mapOf("t" to "set", "v" to v.filterIsInstance<String>())
            }
        }
        return out
    }

    fun importAllPreferences(raw: Map<String, Any?>, replace: Boolean = false) {
        val editor = d.edit()
        // A missing preference in a complete snapshot means the original default.
        if (replace) d.all.keys.filterNot { it in backupExcludedKeys || it in raw }.forEach { editor.remove(it) }
        for ((k, entry) in raw) {
            if (k in backupExcludedKeys) continue
            val m = requireNotNull(entry as? Map<*, *>)
            val v = requireNotNull(m["v"])
            when (m["t"]) {
                "b" -> editor.putBoolean(k, v as Boolean)
                "i" -> editor.putInt(k, (v as Number).toInt())
                "l" -> editor.putLong(k, (v as Number).toLong())
                "f" -> editor.putFloat(k, (v as Number).toFloat().also { require(it.isFinite()) })
                "s" -> editor.putString(k, v as String)
                "set" -> editor.putStringSet(k, (v as List<*>).map { it as String }.toSet())
                else -> require(!replace) { "Unsupported setting type" }
            }
        }
        check(editor.commit())
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            allPrefs.forEach { it.reload(d) }
            // Keep onboarding completed after restoring a backup.
            welcomed = true
            wazeAsked = true
            if (markerTheme !in MarkerTheme.selectable) markerTheme = MarkerTheme.MINIMAL
        }
    }

    private fun bool(key: String, def: () -> Boolean) =
        Pref(key, { if (it.contains(key)) it.getBoolean(key, false) else def() }, { e, v -> e.putBoolean(key, v) })
    private fun bool(key: String, def: Boolean = false) = bool(key) { def }
    private fun int(key: String, def: Int) = Pref(key, { it.getInt(key, def) }, { e, v -> e.putInt(key, v) })
    private fun place(key: String) = Pref(key, { p -> p.getString(key, null)?.let { PlaceCodec.decode(it) } },
        { e, v -> if (v == null) e.remove(key) else e.putString(key, PlaceCodec.encode(v)) })
    private fun places(key: String) = Pref(key, { p -> p.getString(key, null)?.let { PlaceCodec.decodeList(it) } ?: emptyList() },
        { e, v -> e.putString(key, PlaceCodec.encodeList(v)) })

    var theme: ThemeMode by Pref("theme", { p -> ThemeMode.entries.firstOrNull { it.name == p.getString("theme", null) } ?: ThemeMode.DARK },
        { e, v -> e.putString("theme", v.name) })
    var interfacePalette by Pref("interfacePalette",
        { p -> InterfacePalette.fromPreference(p.getString("interfacePalette", null)) },
        { e, v -> e.putString("interfacePalette", v.name) })
    var settingsIconColors by Pref("settingsIconColors", { p ->
        SettingsIconColors.entries.firstOrNull { it.name == p.getString("settingsIconColors", null) } ?: SettingsIconColors.AUTOMATIC
    }, { e, value -> e.putString("settingsIconColors", value.name) })
    var amoledDark by bool("amoledDark", false)
    var units: UnitsMode by Pref("units", { p -> UnitsMode.entries.firstOrNull { it.name == p.getString("units", null) } ?: UnitsMode.AUTO },
        { e, v -> e.putString("units", v.name) })
    var voice by bool("voice", true)
    /** The voice button's middle setting, "Alerts only": remembered with `voice`, so the next drive starts the same. */
    var voiceAlertsOnly by bool("voiceAlertsOnly")
    var mapboxEnabled by bool("mapboxEnabled", true)
    var mapStyleMode by Pref("mapStyleMode", { p ->
        MapStyleMode.entries.firstOrNull { it.name == p.getString("mapStyleMode", null) } ?: MapStyleMode.SYSTEM
    }, { e, v -> e.putString("mapStyleMode", v.name) })
    var roadStripPosition by Pref("roadStripPosition", { p ->
        RoadStripPosition.entries.firstOrNull { it.name == p.getString("roadStripPosition", null) } ?: RoadStripPosition.BOTTOM
    }, { e, v -> e.putString("roadStripPosition", v.name) })
    var driveMarker by Pref("driveMarker", { p ->
        val raw = p.getString("driveMarker", null)
        DriveMarker.entries.firstOrNull { it.name == raw }
            ?: if (raw == "ALFA_147" && interfacePalette == InterfacePalette.EXPRESSIVE) DriveMarker.MATERIAL3
            else if (interfacePalette == InterfacePalette.EXPRESSIVE && raw != null) DriveMarker.MATERIAL3
            else DriveMarker.ARROW
    }, { e, v -> e.putString("driveMarker", v.name) })
    var swapNavigationSides by bool("swapMapSides")
    var categoryMenu by bool("categoryMenu")
    var browseMapLook by Pref("browseMapLook", { p ->
        MapLook.entries.firstOrNull { it.name == p.getString("browseMapLook", null) } ?: MapLook.NORTH
    }, { e, v -> e.putString("browseMapLook", v.name) })
    var defaultBrowseLook by Pref("defaultBrowseLook",
        { p -> MapLook.entries.firstOrNull { it.name == p.getString("defaultBrowseLook", null) } ?: MapLook.NORTH },
        { e, v -> e.putString("defaultBrowseLook", v.name) })
    var defaultGuidanceLook by Pref("defaultGuidanceLook",
        { p -> MapLook.of(p.getString("defaultGuidanceLook", null)) },
        { e, v -> e.putString("defaultGuidanceLook", v.name) })
    var tiltPlacePreview by bool("tiltPlacePreview")
    var navigationEntry by Pref("navigationEntry", { p ->
        NavigationEntry.entries.firstOrNull { it.name == p.getString("navigationEntry", null) }
            ?: if (p.getBoolean("animateNavigationEntry", true)) NavigationEntry.ANCHORED else NavigationEntry.IMMEDIATE
    }, { e, v -> e.putString("navigationEntry", v.name) })
    var solidMapSearch by bool("solidMapSearch", true)
    var quickCommuteChips by bool("quickCommuteChips", true)
    var placeShowFlyover by bool("placeShowFlyover", true)
    internal var lastMapPosition by Pref("lastMapPosition",
        { p -> p.getString("lastMapPosition", null)?.let(::decodeMapPosition) },
        { e, at -> e.putString("lastMapPosition", at?.let { "${it.lat},${it.lng}" }) })
    var osmOnlySearch by bool("osmOnlySearch")
    var defaultSearchSource: SearchSource by Pref("defaultSearchSource",
        { p ->
            SearchSource.entries.firstOrNull { it.name == p.getString("defaultSearchSource", null) }
                ?: if (p.getBoolean("osmOnlySearch", false)) SearchSource.OSM else SearchSource.GOOGLE
        },
        { e, v -> e.putString("defaultSearchSource", v.name) })
    var searchSource: SearchSource by Pref("searchSource",
        { p ->
            SearchSource.entries.firstOrNull { it.name == p.getString("searchSource", null) }
                ?: if (p.getBoolean("osmOnlySearch", false)) SearchSource.OSM else defaultSearchSource
        },
        { e, v ->
            e.putString("searchSource", v.name)
            e.putBoolean("osmOnlySearch", v == SearchSource.OSM)
        })
    var markerTheme by Pref("markerTheme",
        { p ->
            val parsed = MarkerTheme.entries.firstOrNull { it.name == p.getString("markerTheme", null) }
            if (parsed != null && parsed in MarkerTheme.selectable) parsed else MarkerTheme.MINIMAL
        },
        { e, v -> e.putString("markerTheme", v.name) })
    var appFont by Pref("appFont",
        { p -> AppFont.entries.firstOrNull { it.name == p.getString("appFont", null) } ?: AppFont.ROUNDED },
        { e, v -> e.putString("appFont", v.name) })
    var advancedLayersSheet by bool("advancedLayersSheet", false)
    var layersGridView by bool("layersGridViewDefault", true)
    var showPlanningTab by bool("showPlanningTab", false)
    var debugCaptureEnabled by bool("debugCaptureEnabled", false)
    var expandSettingsGroups by bool("expandSettingsGroups", true)
    var showQuickDebug by bool("showQuickDebug", false)
    var matchGuidanceControls by bool("matchGuidanceControls", false)
    var debugHudOverlay by bool("debugHudOverlay", false)
    var mapControlIconStyle: MapControlIconStyle by Pref("mapControlIconStyle", { p ->
        MapControlIconStyle.entries.firstOrNull { it.name == p.getString("mapControlIconStyle", null) } ?: MapControlIconStyle.AUTO
    }, { e, v -> e.putString("mapControlIconStyle", v.name) })
    var mapControlIconPack: MapControlIconPack by Pref("mapControlIconPack", { p ->
        MapControlIconPack.entries.firstOrNull { it.name == p.getString("mapControlIconPack", null) } ?: MapControlIconPack.CLASSIC
    }, { e, v -> e.putString("mapControlIconPack", v.name) })
    var guidanceCardStyle by Pref("guidanceCardStyle",
        { p -> GuidanceCardStyle.entries.firstOrNull { it.name == p.getString("guidanceCardStyle", null) } ?: GuidanceCardStyle.CLASSIC },
        { e, style -> e.putString("guidanceCardStyle", style.name) })
    var turnArrowStyle by Pref("turnArrowStyle",
        { p -> TurnArrowStyle.entries.firstOrNull { it.name == p.getString("turnArrowStyle", null) } ?: TurnArrowStyle.STANDARD },
        { e, style -> e.putString("turnArrowStyle", style.name) })
    var laneArrowStyle by Pref("laneArrowStyle",
        { p -> LaneArrowStyle.entries.firstOrNull { it.name == p.getString("laneArrowStyle", null) } ?: LaneArrowStyle.HORIZON },
        { e, style -> e.putString("laneArrowStyle", style.name) })
    var focusApproachLanes by bool("focusApproachLanes", true)
    var satelliteSource by Pref("satelliteSource",
        { p -> SatelliteSource.entries.firstOrNull { it.name == p.getString("satelliteSource", null) } ?: SatelliteSource.GOOGLE_HD },
        { e, src -> e.putString("satelliteSource", src.name) })
    var roadStripIconsBeside by bool("roadStripIconsBeside")
    var pipCardStyle by Pref<GuidanceCardStyle?>("pipCardStyle",
        { p -> GuidanceCardStyle.entries.firstOrNull { it.name == p.getString("pipCardStyle", null) } },
        { e, style -> e.putString("pipCardStyle", style?.name) })
    var pipArrowStyle by Pref<TurnArrowStyle?>("pipArrowStyle",
        { p -> TurnArrowStyle.entries.firstOrNull { it.name == p.getString("pipArrowStyle", null) } },
        { e, style -> e.putString("pipArrowStyle", style?.name) })
    var pipCardAtBottom by bool("pipCardAtBottom")
    var pipLargeText by bool("pipLargeText")
    var pipShowRemaining by bool("pipShowRemaining")
    var pipShowSpeedLimit by bool("pipShowSpeedLimit")
    var pipMinimal by bool("pipMinimal")
    var pipTurnText by bool("pipTurnText", true)
    var pipShowEta by bool("pipShowEta", true)
    var pipShowLanes by bool("pipShowLanes", true)
    var pipShowSpeed by bool("pipShowSpeed")
    var navigationIconPercent by int("navigationIconPercent", 100)
    var roadStripStyle by Pref("roadStripStyle",
        { p -> RoadStripStyle.entries.firstOrNull { it.name == p.getString("roadStripStyle", null) } ?: RoadStripStyle.CLASSIC },
        { e, v -> e.putString("roadStripStyle", v.name) })
    var wazeMapPercent by int("wazeMapPercent", 100)
    var wazeStripPercent by int("wazeStripPercent", 100)
    var mapPoiScalePercent by int("mapPoiScalePercent", 100)
    var googleIconPercent by int("googleIconPercent", 100)
    var osmIconPercent by int("osmIconPercent", 100)
    var resultIconPercent by int("resultIconPercent", 100)
    private fun mapColor(key: String) = Pref<String?>(key,
        { it.getString(key, null)?.takeIf { value -> MapPalette.isColor(value) } },
        { e, value -> e.putString(key, value) })
    var savedSwatches by Pref<List<String>>("savedSwatches",
        { p -> p.getString("savedSwatches", null).orEmpty().split(',').filter(MapPalette::isColor).distinct() },
        { e, colors -> e.putString("savedSwatches", colors.joinToString(",")) })
    private fun paletteLibrary(key: String) = Pref<List<MapPalette>>(key,
        { p -> p.getString(key, null).orEmpty().split('|').mapNotNull(MapPalette::decode).distinct() },
        { e, palettes -> e.putString(key, palettes.joinToString("|") { it.encode() }) })
    var savedDayPalettes by paletteLibrary("savedDayPalettes")
    var savedNightPalettes by paletteLibrary("savedNightPalettes")
    var mapUiAccent by mapColor("mapUiAccent")
    var mapUiDayPanel by mapColor("mapUiDayPanel")
    var mapUiNightPanel by mapColor("mapUiNightPanel")
    var m3PaletteVariant by Pref("m3PaletteVariant",
        { p -> M3PaletteVariant.entries.firstOrNull { it.name == p.getString("m3PaletteVariant", null) } ?: M3PaletteVariant.TONAL_SPOT },
        { e, v -> e.putString("m3PaletteVariant", v.name) })
    var surfaceShadingPercent by int("surfaceShadingPercent", 24)
    var uiScalePercent by int("uiScalePercent", 100)
    var gradientBackground by bool("gradientBackground", true)
    var progressiveBlur by bool("progressiveBlur", true)
    var stationPhotos by bool("stationPhotos", true)
    var collapsedM3Groups by Pref<Set<String>>("collapsedM3Groups",
        { p -> p.getStringSet("collapsedM3Groups", emptySet())?.toSet().orEmpty() },
        { e, v -> e.putStringSet("collapsedM3Groups", v) })
    var standardMap by bool("standardMap", true)
    private fun palette(key: String) = Pref(key,
        { MapPalette.decode(it.getString(key, null)) },
        { e, value -> e.putString(key, value?.encode()) })
    private var dayPaletteOverride by palette("dayMapPalette")
    private var nightPaletteOverride by palette("nightMapPalette")
    private fun mapColorModePreference(key: String) = Pref(key,
        { p ->
            val name = p.getString(key, null) ?: p.getString("mapColorMode", null)
            MapColorMode.entries.firstOrNull { it.name == name } ?: MapColorMode.CUSTOM
        },
        { e, v -> e.putString(key, v.name) })
    private var dayMapColorMode by mapColorModePreference("dayMapColorMode")
    private var nightMapColorMode by mapColorModePreference("nightMapColorMode")

    fun mapColorMode(dark: Boolean) = if (dark) nightMapColorMode else dayMapColorMode

    fun setMapColorMode(dark: Boolean, mode: MapColorMode) {
        if (dark) nightMapColorMode = mode else dayMapColorMode = mode
    }

    fun resolveMapPalette(dark: Boolean, wallpaper: MapPalette?): MapPalette = when (mapColorMode(dark)) {
        MapColorMode.KITE -> MapPalette.default(dark)
        MapColorMode.EXPRESSIVE -> wallpaper ?: MapPalette.default(dark)
        MapColorMode.CUSTOM -> (if (dark) nightPaletteOverride else dayPaletteOverride)?.let {
            if (it.wasFixedExpressive()) wallpaper ?: MapPalette.default(dark) else it.updatedPreset()
        } ?: (if (interfacePalette == InterfacePalette.EXPRESSIVE) wallpaper else null) ?: MapPalette.default(dark)
    }

    fun setMapPalette(dark: Boolean, value: MapPalette?) {
        if (dark) nightPaletteOverride = value else dayPaletteOverride = value
        setMapColorMode(dark, if (value == null) MapColorMode.KITE else MapColorMode.CUSTOM)
    }
    fun setOverallAppearance(value: InterfacePalette) {
        if (interfacePalette != value) applyOverallAppearance(value)
    }

    private fun applyOverallAppearance(value: InterfacePalette) {
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            interfacePalette = value
            mapUiAccent = null
            mapUiDayPanel = null
            mapUiNightPanel = null
            dayPaletteOverride = null
            nightPaletteOverride = null
            val mode = if (value == InterfacePalette.EXPRESSIVE) MapColorMode.EXPRESSIVE else MapColorMode.KITE
            setMapColorMode(dark = false, mode)
            setMapColorMode(dark = true, mode)
            directionsCardStyle = if (value == InterfacePalette.EXPRESSIVE) DirectionsCardStyle.MATERIAL3 else DirectionsCardStyle.CLASSIC
        }
    }

    fun resetAppearance() {
        applyOverallAppearance(InterfacePalette.EXPRESSIVE)
        theme = ThemeMode.DARK
        amoledDark = false
        m3PaletteVariant = M3PaletteVariant.TONAL_SPOT
        surfaceShadingPercent = 24
        uiScalePercent = 100
        gradientBackground = true
        progressiveBlur = true
        appFont = AppFont.ROUNDED
        settingsIconColors = SettingsIconColors.AUTOMATIC
        mapControlIconPack = MapControlIconPack.CLASSIC
        mapControlIconStyle = MapControlIconStyle.AUTO
    }

    var browseControlsLayout: MapControlsLayout by Pref("browseControlsLayout",
        { p -> MapControlsLayout.decode(p.getString("browseControlsLayout", null), MapControlMode.BROWSE) ?: MapControlsLayout.defaultBrowse() },
        { e, v -> e.putString("browseControlsLayout", v.encode()) })
    private fun loadNavLayout(p: SharedPreferences, key: String, mode: MapControlMode): MapControlsLayout {
        val raw = p.getString(key, null)
        val swapped = p.getBoolean("swapMapSides", false)
        val decoded = MapControlsLayout.decode(raw, mode)
            ?: return MapControlsLayout.defaultNavigation(mode, swapped)
        val speedMigratedKey = "navSpeedometerMigrated_${mode.name}"
        if (MapControlId.SPEEDOMETER !in decoded && !p.getBoolean(speedMigratedKey, false)) {
            val speedX = if (swapped) 1f else 0f
            val updated = decoded.copy(items = decoded.items + PlacedMapControl(MapControlId.SPEEDOMETER, speedX, 0.96f))
            p.edit().putBoolean(speedMigratedKey, true).putString(key, updated.encode()).apply()
            return updated
        }
        if (!p.getBoolean(speedMigratedKey, false)) {
            p.edit().putBoolean(speedMigratedKey, true).apply()
        }
        return decoded
    }
    var navControlsLayout: MapControlsLayout by Pref("navControlsLayout",
        { p -> loadNavLayout(p, "navControlsLayout", MapControlMode.NAV_DRIVE) },
        { e, v -> e.putString("navControlsLayout", v.encode()) })
    var navBikeControlsLayout: MapControlsLayout by Pref("navBikeControlsLayout",
        { p -> loadNavLayout(p, "navBikeControlsLayout", MapControlMode.NAV_BIKE) },
        { e, v -> e.putString("navBikeControlsLayout", v.encode()) })
    var navWalkControlsLayout: MapControlsLayout by Pref("navWalkControlsLayout",
        { p -> loadNavLayout(p, "navWalkControlsLayout", MapControlMode.NAV_WALK) },
        { e, v -> e.putString("navWalkControlsLayout", v.encode()) })

    var bikeAheadStrip by bool("bikeAheadStrip", true)
    var bikeRoadStripPosition by Pref("bikeRoadStripPosition", { p ->
        RoadStripPosition.entries.firstOrNull { it.name == p.getString("bikeRoadStripPosition", null) } ?: RoadStripPosition.BOTTOM
    }, { e, v -> e.putString("bikeRoadStripPosition", v.name) })
    var walkRoadStripPosition by Pref("walkRoadStripPosition", { p ->
        RoadStripPosition.entries.firstOrNull { it.name == p.getString("walkRoadStripPosition", null) }
            ?: if (p.getBoolean("walkingAheadRight", false)) RoadStripPosition.RIGHT else RoadStripPosition.LEFT
    }, { e, v -> e.putString("walkRoadStripPosition", v.name) })
    var driveRoadAheadY by Pref("driveRoadAheadY", { it.getFloat("driveRoadAheadY", 0.5f) }, { e, v -> e.putFloat("driveRoadAheadY", v) })
    var bikeRoadAheadY by Pref("bikeRoadAheadY", { it.getFloat("bikeRoadAheadY", 0.5f) }, { e, v -> e.putFloat("bikeRoadAheadY", v) })
    var walkRoadAheadY by Pref("walkRoadAheadY", { it.getFloat("walkRoadAheadY", 0.5f) }, { e, v -> e.putFloat("walkRoadAheadY", v) })

    fun roadAheadSideY(mode: MapControlMode): Float = when (mode) {
        MapControlMode.NAV_DRIVE -> driveRoadAheadY
        MapControlMode.NAV_BIKE -> bikeRoadAheadY
        MapControlMode.NAV_WALK -> walkRoadAheadY
        MapControlMode.BROWSE -> 0.5f
    }.coerceIn(0f, 1f)

    fun setRoadAheadSideY(mode: MapControlMode, y: Float) {
        val c = y.coerceIn(0f, 1f)
        when (mode) {
            MapControlMode.NAV_DRIVE -> driveRoadAheadY = c
            MapControlMode.NAV_BIKE -> bikeRoadAheadY = c
            MapControlMode.NAV_WALK -> walkRoadAheadY = c
            MapControlMode.BROWSE -> Unit
        }
    }

    fun roadAheadEnabled(mode: MapControlMode): Boolean = when (mode) {
        MapControlMode.NAV_DRIVE -> roadAheadStrip
        MapControlMode.NAV_BIKE -> bikeAheadStrip
        MapControlMode.NAV_WALK -> walkingAhead
        MapControlMode.BROWSE -> false
    }

    fun setRoadAheadEnabled(mode: MapControlMode, enabled: Boolean) {
        when (mode) {
            MapControlMode.NAV_DRIVE -> roadAheadStrip = enabled
            MapControlMode.NAV_BIKE -> bikeAheadStrip = enabled
            MapControlMode.NAV_WALK -> walkingAhead = enabled
            MapControlMode.BROWSE -> Unit
        }
    }

    fun roadAheadPos(mode: MapControlMode): RoadStripPosition = when (mode) {
        MapControlMode.NAV_DRIVE -> roadStripPosition
        MapControlMode.NAV_BIKE -> bikeRoadStripPosition
        MapControlMode.NAV_WALK -> walkRoadStripPosition
        MapControlMode.BROWSE -> RoadStripPosition.BOTTOM
    }

    fun setRoadAheadPos(mode: MapControlMode, pos: RoadStripPosition) {
        when (mode) {
            MapControlMode.NAV_DRIVE -> roadStripPosition = pos
            MapControlMode.NAV_BIKE -> bikeRoadStripPosition = pos
            MapControlMode.NAV_WALK -> {
                walkRoadStripPosition = pos
                walkingAheadRight = pos == RoadStripPosition.RIGHT
            }
            MapControlMode.BROWSE -> Unit
        }
    }

    fun controlsLayout(mode: MapControlMode): MapControlsLayout = when (mode) {
        MapControlMode.BROWSE -> browseControlsLayout
        MapControlMode.NAV_DRIVE -> navControlsLayout
        MapControlMode.NAV_BIKE -> navBikeControlsLayout
        MapControlMode.NAV_WALK -> navWalkControlsLayout
    }

    fun setControlsLayout(mode: MapControlMode, layout: MapControlsLayout) {
        when (mode) {
            MapControlMode.BROWSE -> browseControlsLayout = layout
            MapControlMode.NAV_DRIVE -> navControlsLayout = layout
            MapControlMode.NAV_BIKE -> navBikeControlsLayout = layout
            MapControlMode.NAV_WALK -> navWalkControlsLayout = layout
        }
    }

    fun resetControlsLayout(mode: MapControlMode) {
        when (mode) {
            MapControlMode.BROWSE -> browseControlsLayout = MapControlsLayout.defaultBrowse()
            MapControlMode.NAV_DRIVE -> navControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_DRIVE, swapNavigationSides)
            MapControlMode.NAV_BIKE -> navBikeControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_BIKE, swapNavigationSides)
            MapControlMode.NAV_WALK -> navWalkControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_WALK, swapNavigationSides)
        }
    }

    fun resetNavigationControls() {
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            voice = true
            voiceAlertsOnly = false
            swapNavigationSides = false
            navControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_DRIVE, false)
            navBikeControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_BIKE, false)
            navWalkControlsLayout = MapControlsLayout.defaultNavigation(MapControlMode.NAV_WALK, false)
            navigationPictureInPicture = true
            portraitPip = true
            widePip = false
            navigationHoldAnywhere = false
            navigationPlaces = false
            guidanceCardStyle = GuidanceCardStyle.CLASSIC
            routeArrowStyle = RouteArrowStyle.OUTLINED
            driveMarker = DriveMarker.ARROW
        }
    }

    var walkingAhead by bool("walkingAhead", true)
    var walkingAheadRight by bool("walkingAheadRight")
    var walkingAheadRange by int("walkingAheadRange", 600)
    var walkingSignals by bool("walkingSignals", true)
    var walkingStops by bool("walkingStops")
    var walkingRail by bool("walkingRail", true)
    var walkingCrossings by bool("walkingCrossings")
    var walkingWaze by bool("walkingWaze")
    var walkingCameras by bool("walkingCameras")

    fun showsWalkingControl(kind: Overpass.ControlKind): Boolean = when (kind) {
        Overpass.ControlKind.SIGNAL -> walkingSignals
        Overpass.ControlKind.STOP -> walkingStops
        Overpass.ControlKind.RAIL -> walkingRail
        Overpass.ControlKind.CROSSING -> walkingCrossings
        else -> false
    }

    var layersAppearanceExpanded by bool("layersAppearanceExpanded")
    var mapTraffic by bool("mapTraffic") { traffic }
    var mapSpeedCameras by bool("mapSpeedCameras") { speedCameras }
    var speedCamerasOnlyWhileNavigating by bool("speedCamerasOnlyWhileNavigating", true)
    val showBrowsingSpeedCameras: Boolean get() = mapSpeedCameras && !speedCamerasOnlyWhileNavigating
    var mapPlateCameras by bool("mapPlateCameras") { plateCameras }
    var mapLiveCameras by bool("mapLiveCameras", true)
    var customMapLayers by int("customMapLayers", -1)
    var activeLayerPreset by int("activeLayerPreset", 0)
    internal var savedLayerPresets by Pref("savedLayerPresets", { p ->
        p.getString("savedLayerPresets", null).orEmpty().split(',').mapNotNull { entry ->
            val name = entry.substringBefore('=')
            val mask = entry.substringAfter('=', "").toIntOrNull()?.takeIf { it >= 0 }
            if (name.isBlank() || mask == null) null else name to mask
        }.toMap()
    }, { e, entries -> e.putString("savedLayerPresets", entries.entries.joinToString(",") { "${it.key}=${it.value}" }) })
    var routeArrowStyle by Pref("routeArrowStyle",
        { p -> RouteArrowStyle.entries.firstOrNull { it.name == p.getString("routeArrowStyle", null) } ?: RouteArrowStyle.OUTLINED },
        { e, value -> e.putString("routeArrowStyle", value.name) })

    var roadAheadStrip by bool("roadAheadStrip", true)
    var hideQuietRoadAhead by bool("hideQuietRoadAhead", false)
    var tunnelNightMode by bool("tunnelNightMode", true)
    var terrain3D by bool("terrain3D")
    var mapTrees by bool("mapTrees", true)
    var mapBuildings by bool("mapBuildings", true)
    var nearbyDeparturesButton by bool("nearbyDeparturesButton", true)
    var routeWeather by bool("routeWeather", true)
    var language by Pref("uiLanguage", { p ->
        KiteLanguage.entries.firstOrNull { it.tag == p.getString("uiLanguage", null) } ?: KiteLanguage.SYSTEM
    }, { e, value -> e.putString("uiLanguage", value.tag) })
    var czechVoiceSearch by bool("czechVoiceSearch")
    var launcherNightIcon by bool("launcherNightIcon")
    var launcherMapsName by bool("launcherMapsName")
    var buildingShadows by bool("buildingShadows", false)
    var streetLamps by bool("streetLamps", true)
    var googleMapPlaces by bool("googleMapPlaces", true)
    var openMapPlaces by bool("openMapPlaces", true)
    var mapPlacesSource: MapPlacesSource
        get() = when {
            !noGoogle && googleMapPlaces && openMapPlaces -> MapPlacesSource.BOTH
            !noGoogle && googleMapPlaces -> MapPlacesSource.GOOGLE
            openMapPlaces -> MapPlacesSource.OPENSTREETMAP
            else -> MapPlacesSource.OFF
        }
        set(value) {
            androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
                when (value) {
                    MapPlacesSource.BOTH -> { googleMapPlaces = true; openMapPlaces = true }
                    MapPlacesSource.GOOGLE -> { googleMapPlaces = true; openMapPlaces = false }
                    MapPlacesSource.OPENSTREETMAP -> { googleMapPlaces = false; openMapPlaces = true }
                    MapPlacesSource.OFF -> { googleMapPlaces = false; openMapPlaces = false }
                }
            }
        }
    var openPlaceGroups: Set<OpenPlaceGroup> by Pref("openPlaceGroups",
        { p -> p.getStringSet("openPlaceGroups", null)?.let { saved -> OpenPlaceGroup.entries.filter { it.name in saved }.toSet() }
            ?: OpenPlaceGroup.entries.toSet() },
        { e, v -> e.putStringSet("openPlaceGroups", v.map { it.name }.toSet()) })
    private fun routeEngine(key: String) = Pref(key,
        { p -> RouteEngine.entries.firstOrNull { it.name == p.getString(key, null) } ?: RouteEngine.AUTO },
        { e, value -> e.putString(key, value.name) })
    var driveEngine by routeEngine("driveEngine")
    var walkEngine by routeEngine("walkEngine")
    var bikeEngine by routeEngine("bikeEngine")
    var valhallaUrl: String by Pref("valhallaUrl",
        { p ->
            val v = p.getString("valhallaUrl", null).orEmpty().trim().ifBlank { Valhalla.DEFAULT_BASE_URL }
            Valhalla.baseUrl = v
            v
        },
        { e, v ->
            val clean = v.trim().ifBlank { Valhalla.DEFAULT_BASE_URL }
            Valhalla.baseUrl = clean
            e.putString("valhallaUrl", clean)
        })
    var trafficProvider: TrafficProvider by Pref("trafficProvider",
        { p -> TrafficProvider.entries.firstOrNull { it.name == p.getString("trafficProvider", null) } ?: TrafficProvider.DEFAULT },
        { e, v -> e.putString("trafficProvider", v.name) })

    /**
     * The jam feed in use. Waze belongs to Google, so "Use Kite without Google" turns Waze Live
     * Jams off as it does Waze's reports: nothing is asked of Waze, and routes keep the default.
     */
    val liveTrafficProvider: TrafficProvider
        get() = trafficProvider.takeUnless { it == TrafficProvider.WAZE_JAMS && noGoogle } ?: TrafficProvider.DEFAULT
    var datexUrl: String by Pref("datexUrl",
        { p ->
            val v = p.getString("datexUrl", null).orEmpty().trim()
            DatexTraffic.customUrl = v
            v
        },
        { e, v ->
            val clean = v.trim()
            DatexTraffic.customUrl = clean
            e.putString("datexUrl", clean)
        })
    fun routeEngine(mode: TravelMode): RouteEngine = when (mode) {
        TravelMode.DRIVE -> driveEngine
        TravelMode.WALK -> walkEngine
        TravelMode.BIKE -> bikeEngine
    }
    var navigationHoldAnywhere by bool("navigationHoldAnywhere")
    var portraitPip by bool("portraitPip", true)
    var widePip by bool("widePip", false)
    var driveNorthUp by bool("driveNorthUp")
    var browseNorthUp by bool("browseNorthUp", true)
    var preloadRouteProfile by bool("preloadRouteProfile", true)
    var navigationPlaces by bool("navigationPlaces")
    var navigationMarkerTheme by Pref("navigationMarkerTheme",
        { p -> MarkerTheme.selectable.firstOrNull { it.name == p.getString("navigationMarkerTheme", null) } },
        { e, v -> e.putString("navigationMarkerTheme", v?.name) })
    var navigationEarlyPins by bool("navigationEarlyPins", false)

    fun ambientTheme(guiding: Boolean) =
        if (guiding && navigationPlaces) navigationMarkerTheme ?: markerTheme else markerTheme

    fun earlierPins(guiding: Boolean) = guiding && navigationPlaces && navigationEarlyPins
    var navigationPlaceSource by Pref("navigationPlaceSource",
        { p -> NavigationPlaceSource.entries.firstOrNull { it.name == p.getString("navigationPlaceSource", null) }
            ?: NavigationPlaceSource.OPENSTREETMAP },
        { e, v -> e.putString("navigationPlaceSource", v.name) })
    var navigationPictureInPicture by bool("navigationPictureInPicture", true)
    var navigationPlaceGroups: Set<OpenPlaceGroup> by Pref("navigationPlaceGroups",
        { p -> p.getStringSet("navigationPlaceGroups", null)?.let { names -> OpenPlaceGroup.entries.filter { it.name in names }.toSet() }
            ?: setOf(OpenPlaceGroup.FUEL, OpenPlaceGroup.PARKING, OpenPlaceGroup.FOOD, OpenPlaceGroup.TOILETS) },
        { e, v -> e.putStringSet("navigationPlaceGroups", v.map { it.name }.toSet()) })
    var hikingTrails by bool("hikingTrails")
    var horizonPeaksLayer by bool("horizonPeaksLayer")
    var horizonPeaksEnabled by bool("horizonPeaksEnabled", true)
    var bikeTrails by bool("bikeTrails")

    private fun pathLayer(key: String, previousKey: String) = Pref(key, { prefs ->
        if (prefs.contains(key)) prefs.getBoolean(key, false) else {
            // Previous versions enabled the local paths together with the route overlay.
            prefs.getBoolean(previousKey, false).also { prefs.edit().putBoolean(key, it).apply() }
        }
    }, { editor, value -> editor.putBoolean(key, value) })

    var footpaths by pathLayer("footpaths", "hikingTrails")
    var cycleways by pathLayer("cycleways", "bikeTrails")
    var arrivalParking by bool("arrivalParking", true)
    var aheadSignals by bool("aheadSignals", true)
    var aheadStops by bool("aheadStops", true)
    var aheadGiveWay by bool("aheadGiveWay", true)
    var aheadRail by bool("aheadRail", true)
    var aheadCrossings by bool("aheadCrossings", true)
    var aheadWaze by bool("aheadWaze", true)
    var aheadCameras by bool("aheadCameras", true)
    var aheadTraffic by bool("aheadTraffic", true)

    var roadWarningSigns by Pref("roadWarningSigns",
        { p -> p.getStringSet("roadWarningSigns", Overpass.ControlKind.entries.filter { it.warning }.map { it.name }.toSet()).orEmpty()
            .mapNotNull { name -> Overpass.ControlKind.entries.firstOrNull { it.warning && it.name == name } }.toSet() },
        { e, v -> e.putStringSet("roadWarningSigns", v.map { it.name }.toSet()) })
    fun showsControl(kind: Overpass.ControlKind) = when (kind) {
        Overpass.ControlKind.SIGNAL -> aheadSignals
        Overpass.ControlKind.STOP -> aheadStops
        Overpass.ControlKind.GIVE_WAY -> aheadGiveWay
        Overpass.ControlKind.RAIL -> aheadRail
        Overpass.ControlKind.CROSSING -> aheadCrossings
        else -> kind in roadWarningSigns
    }
    var mapboxPublicToken by Pref("mapboxPublicToken", { it.getString("mapboxPublicToken", "").orEmpty() },
        { e, token -> e.putString("mapboxPublicToken", token) })
    val activeMapboxToken: String? get() = mapboxPublicToken.takeIf {
        mapboxEnabled && app.kite.core.MapboxDirections.isPublicToken(it)
    }
    var rainRadar by bool("rainRadar")
    var radarOpacity by Pref("radarOpacity", { it.getInt("radarOpacity", 68) },
        { e, percent -> e.putInt("radarOpacity", percent) })
    var lighterMap by bool("lighterMap")
    var mapFrameRate by Pref("mapFrameRate",
        { p -> MapFrameRate.entries.firstOrNull { it.name == p.getString("mapFrameRate", null) } ?: MapFrameRate.AUTO },
        { e, value -> e.putString("mapFrameRate", value.name) })
    var reducedMotion by bool("reducedMotion")
    var mapSmoothnessMeter by bool("mapSmoothnessMeter")
    var junctionCloseup by bool("junctionCloseup", true)
    var offerTollFreeRoute by bool("offerTollFreeRoute", true)
    var downloadMapOnDriveStart by bool("downloadMapOnDriveStart")
    var traffic by bool("traffic", true)
    var satellite by bool("satellite")
    /** Hill shading, and metro/rail lines in their colors. */
    var terrain by bool("terrain")
    var transitLines by bool("transitLines")
    var avoidTolls by bool("avoidTolls")
    var avoidHighways by bool("avoidHighways")
    /** Quick driving vehicle profile (car w/ vignette, no highways, toll-free, van, motorcycle). */
    var vehicleProfile: VehicleProfile by Pref("vehicleProfile",
        { p -> VehicleProfile.of(p.getString("vehicleProfile", null)) },
        { e, v -> e.putString("vehicleProfile", v.name) })
    /** Country ISO codes where the driver owns a motorway vignette/toll pass (default: Czechia). */
    var ownedVignettes: Set<String> by Pref("ownedVignettes",
        { p -> p.getStringSet("ownedVignettes", null)?.toSet() ?: setOf("CZ") },
        { e, v -> e.putStringSet("ownedVignettes", v) })
    /** Automatically avoid tolls when routing through a country without an owned vignette. */
    var autoCountryVignette by bool("autoCountryVignette", true)
    /** Show the quick vehicle profile & country vignette strip in the pre-navigation route preview card. */
    var showVehicleProfileStrip by bool("showVehicleProfileStrip", true)
    /** Place card layout density & photo gallery presentation. */
    var placeCardStyle: PlaceCardStyle by Pref("placeCardStyle",
        { p -> PlaceCardStyle.entries.firstOrNull { it.name == p.getString("placeCardStyle", null) } ?: PlaceCardStyle.FULL },
        { e, v -> e.putString("placeCardStyle", v.name) })
    var placeActionBarStyle: PlaceActionBarStyle by Pref("placeActionBarStyle",
        { p -> PlaceActionBarStyle.entries.firstOrNull { it.name == p.getString("placeActionBarStyle", null) } ?: PlaceActionBarStyle.HERO_PILL },
        { e, v -> e.putString("placeActionBarStyle", v.name) })
    var mapPoiDensity: MapPoiDensity by Pref("mapPoiDensity",
        { p -> MapPoiDensity.entries.firstOrNull { it.name == p.getString("mapPoiDensity", null) } ?: MapPoiDensity.BALANCED },
        { e, v -> e.putString("mapPoiDensity", v.name) })
    var placePhotoStyle: PlacePhotoStyle by Pref("placePhotoStyle",
        { p -> PlacePhotoStyle.entries.firstOrNull { it.name == p.getString("placePhotoStyle", null) } ?: PlacePhotoStyle.CAROUSEL },
        { e, v -> e.putString("placePhotoStyle", v.name) })
    var placeShowActions by bool("placeShowActions", true)
    var placeShowPopularTimes by bool("placeShowPopularTimes", true)
    var placeShowFuelPrice by bool("placeShowFuelPrice", true)
    var placeShowDetails by bool("placeShowDetails", true)
    var placeShowGuide by bool("placeShowGuide", true)
    /** Street View blue-line coverage overlay on the map. */
    var streetViewCoverage by bool("streetViewCoverage", false)
    /** Remembered POI icon suppression while Street View coverage or split Street View is active. */
    var streetViewHideIcons by bool("streetViewHideIcons", false)
    /** Remembered POI icon suppression while Public Transport / Live Vehicles layers are active. */
    var transitHideIcons by bool("transitHideIcons", false)
    /** "Use Kite without Google": search and routes from open data only. */
    var noGoogle by bool("noGoogle")
    var waitForPopularTimes by bool("waitForPopularTimes", true)
    var speedCameras by bool("speedCameras", true)
    var surveillanceCameras by bool("surveillanceCameras")
    var plateCameras by bool("plateCameras", true)
    /** Say "Speed camera ahead" while navigating. On for new users, except where it's against the law. */
    var cameraWarnings by bool("cameraWarnings") { !camerasRestricted }
    /** Say so when driving over the posted limit. Off by default, like Vela. */
    var speedingAlert by bool("speedingAlert")
    /** How close the driving map sits: Closer, Normal (as Kite always was) or Wider. */
    var mapZoom: MapZoom by Pref("mapZoom", { p -> MapZoom.of(p.getString("mapZoom", null)) }, { e, v -> e.putString("mapZoom", v.name) })
    /** The driving map's 3D, 2D or north-up choice from the map button, kept for the next drive. */
    var driveLook: MapLook by Pref("driveLook", { p -> MapLook.of(p.getString("driveLook", null)) }, { e, v -> e.putString("driveLook", v.name) })
    /** Live reports from Waze drivers. Off until the person says yes on the Waze screen. */
    var waze by bool("waze")
    var wazeAsked by bool("wazeAsked")
    var wazeKinds: Set<WazeAlert.Kind> by Pref("wazeKinds",
        { p -> p.getStringSet("wazeKinds", null)?.mapNotNull { k -> WazeAlert.Kind.entries.firstOrNull { it.key == k } }?.toSet()
            ?: setOf(WazeAlert.Kind.POLICE, WazeAlert.Kind.ACCIDENT, WazeAlert.Kind.HAZARD, WazeAlert.Kind.WEATHER) },
        { e, v -> e.putStringSet("wazeKinds", v.map { it.key }.toSet()) })
    var roadWazeKinds: Set<WazeAlert.Kind> by Pref("roadWazeKinds",
        { p -> p.getStringSet("roadWazeKinds", null)?.let { saved -> WazeAlert.Kind.entries.filter { it.key in saved }.toSet() }
            ?: Waze.shares },
        { e, v -> e.putStringSet("roadWazeKinds", v.map { it.key }.toSet()) })
    var wazeOnMap by bool("wazeOnMap", true)
    var wazeVoice by bool("wazeVoice", true)
    /** Reports older than this are ignored, in minutes; 0 keeps everything Waze still lists. */
    var wazeMaxAge by int("wazeMaxAge", 120)
    /** The police heat map: on from the start, browsing and driving (Matteo: "heat map always on"). */
    var wazeHeatmap by bool("wazeHeatmap", true)
    var policeRisk by bool("policeRisk", true)
    var policeAircraft by bool("policeAircraft")
    var parkingButton by bool("parkingButton", true)
    /** Switch to the driving view by itself when you set off with no route (and back once parked). */
    var autoDrive by bool("autoDrive", true)
    /** "My car meets the rules": clean air zones on a route aren't flagged. */
    var cleanCar by bool("cleanCar")
    /** The drive in progress, kept so it can be offered again if the app closes halfway. */
    var trip: SavedTrip? by Pref("trip", { p -> p.getString("trip", null)?.let { SavedTrip.decode(it) } },
        { e, v -> if (v == null) e.remove("trip") else e.putString("trip", v.encode()) })
    /** Live camera photos (GitHub #15): camera dots on the map, and the cameras along a route before you go. */
    var liveCams by bool("liveCams", true)
    /** UK road traffic cameras (National Highways, TfL, Traffic Scotland, Traffic Wales, TrafficWatch NI). */
    var liveRoadCams by bool("liveRoadCams", true)
    /** Windy's scenic webcams, worldwide. */
    var liveWebcams by bool("liveWebcams", true)
    /** The row of camera photos along the route, before pressing Go. */
    var liveCamsOnRoute by bool("liveCamsOnRoute", true)
    var home: Place? by place("home")
    var work: Place? by place("work")
    var placeShortcuts: List<Place> by places("placeShortcuts")
    var favoriteStops: List<Place> by places("favoriteStops")
    /** Where the car is parked, with when in `statusText`. */
    var parking: Place? by place("parking")
    var welcomed by bool("welcomed")
    /** Simple mode (recommended): applies optimal defaults and hides technical settings & layer tabs. */
    var simpleMode by bool("simpleMode", true)

    fun applySimpleModeDefaults() {
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            googleMapPlaces = !noGoogle
            openMapPlaces = true
            mapPoiDensity = MapPoiDensity.BALANCED
            czechTransitSource = CzechTransitSource.BOTH
            mapSmoothnessMeter = false
            lighterMap = false
            mapPoiScalePercent = 100
            resultIconPercent = 100
            wazeMapPercent = 100
        }
    }
    var defaultMode: TravelMode by Pref("defaultMode", { p -> TravelMode.entries.firstOrNull { it.raw == p.getInt("defaultMode", 0) } ?: TravelMode.DRIVE },
        { e, v -> e.putInt("defaultMode", v.raw) })
    var savedPlans: List<SavedPlan> by Pref("savedPlans",
        { p -> p.getString("savedPlans", null)?.let { Json.parse(it).asMaps()?.mapNotNull(SavedPlan::fromMap) }.orEmpty() },
        { e, value -> e.putString("savedPlans", Json.write(value.map(SavedPlan::toMap))) })
    var learnTransitWalkingPace by bool("learnTransitWalkingPace", true)
    var transitWalkingPace by Pref("transitWalkingPace",
        { p -> p.getFloat("transitWalkingPace", 0f).toDouble() },
        { e, v -> e.putFloat("transitWalkingPace", v.toFloat()) })
    val learnedWalkingPace: Double? get() =
        transitWalkingPace.takeIf { learnTransitWalkingPace && it in 0.65..2.2 }
    var czechTransitSource by Pref("czechTransitSource", { p ->
        CzechTransitSource.entries.firstOrNull { it.name == p.getString("czechTransitSource", null) }
            ?: CzechTransitSource.BOTH
    }, { e, value -> e.putString("czechTransitSource", value.name) })
    /** Live vehicle refresh interval in seconds for Oběhy.cz (3, 5, 10 default, 20). */
    var obehyRefreshSeconds by Pref("obehyRefreshSeconds", { p ->
        val raw = p.getInt("obehyRefreshSeconds", 10)
        if (raw in setOf(3, 5, 10, 20)) raw else 10
    }, { e, value -> e.putInt("obehyRefreshSeconds", value.coerceIn(3, 20)) })
    var liveTransitVehicles by bool("liveTransitVehicles")
    /** Visible public transport modes on the map & live vehicles filter (Publiť-style). */
    var transitVisibleModes: Set<TransitModeFilter> by Pref("transitVisibleModes",
        { p ->
            val raw = p.getString("transitVisibleModes", null)
            when (raw) {
                null -> TransitModeFilter.entries.toSet() - setOf(TransitModeFilter.BUS, TransitModeFilter.TROLLEYBUS)
                "", "NONE" -> emptySet()
                else -> raw.split(',').mapNotNull { name -> TransitModeFilter.entries.firstOrNull { it.name == name } }.toSet()
            }
        },
        { e, v -> e.putString("transitVisibleModes", if (v.isEmpty()) "NONE" else v.joinToString(",") { it.name }) })
    var transitExitAlerts by bool("transitExitAlerts", true)
    var placeFolders: List<PlaceFolder> by Pref("placeFolders",
        { p -> p.getString("placeFolders", null)?.let { Json.parse(it).asMaps()?.mapNotNull(PlaceFolder::fromMap) }.orEmpty() },
        { e, value -> e.putString("placeFolders", Json.write(value.map(PlaceFolder::toMap))) })

    fun removeSaved(id: String) {
        saved = saved.filter { it.id != id }
        placeFolders = placeFolders.map { it.copy(members = it.members - id) }
    }

    fun toggleFolderMember(folderId: String, placeId: String) {
        placeFolders = placeFolders.map { folder ->
            if (folder.id != folderId) folder else folder.copy(members =
                if (placeId in folder.members) folder.members - placeId else folder.members + placeId)
        }
    }

    var saved: List<Place> by places("saved")
    var recents: List<String> by Pref("recents", { p -> p.getString("recents", null)?.let { (Json.parse(it) as? List<*>)?.filterIsInstance<String>() } ?: emptyList() },
        { e, v -> e.putString("recents", Json.write(v)) })
    var recentStopSearches: List<String> by Pref("recentStopSearches", { p ->
        p.getString("recentStopSearches", null)?.let { Json.parse(it).asList()?.filterIsInstance<String>() }.orEmpty()
    }, { e, v -> e.putString("recentStopSearches", Json.write(v)) })
    /** Places you opened lately, newest first. */
    var recentPlaces: List<Place> by places("recentPlaces")
    /** Frequency + last-used timestamps for smart 0ms search suggestions (folded key -> count to lastUsedMs). */
    var recentUsage: Map<String, Pair<Int, Long>> by Pref("recentUsage", { p ->
        val raw = p.getString("recentUsage", null)?.let(Json::obj).orEmpty()
        raw.mapNotNull { (k, v) ->
            val m = v.asMap() ?: return@mapNotNull null
            val c = m["c"].int() ?: return@mapNotNull null
            val t = m["t"].long() ?: 0L
            k to (c to t)
        }.toMap()
    }, { e, v ->
        e.putString("recentUsage", Json.write(v.mapValues { mapOf("c" to it.value.first, "t" to it.value.second) }))
    })

    // --- 1.4.0 Navigation, Stop Search, PiP & Pre-Route Card Customization ---
    /** Driving Road Ahead lookahead in km: 0 = Auto (3 km city / 15 km highway), else 3 / 5 / 10 / 20 / 30 km. */
    var drivingAheadRangeKm: Int by Pref("drivingAheadRangeKm", { it.getInt("drivingAheadRangeKm", 0) }, { e, v -> e.putInt("drivingAheadRangeKm", v) })
    /** 0 = Auto (3 km), otherwise fixed city lookahead in km. */
    var drivingAheadCityKm: Int by Pref("drivingAheadCityKm", { p ->
        if (p.contains("drivingAheadCityKm")) p.getInt("drivingAheadCityKm", 0)
        else p.getInt("drivingAheadRangeKm", 0).takeIf { it > 0 }?.coerceIn(1, 10) ?: 0
    }, { e, v -> e.putInt("drivingAheadCityKm", v) })
    /** 0 = Auto (15 km), otherwise fixed highway lookahead in km. */
    var drivingAheadHighwayKm: Int by Pref("drivingAheadHighwayKm", { p ->
        if (p.contains("drivingAheadHighwayKm")) p.getInt("drivingAheadHighwayKm", 0)
        else p.getInt("drivingAheadRangeKm", 0).takeIf { it > 0 }?.coerceIn(5, 50) ?: 0
    }, { e, v -> e.putInt("drivingAheadHighwayKm", v) })

    fun effectiveDrivingAheadCityKm(cityKm: Int = drivingAheadCityKm): Int = if (cityKm <= 0) 3 else cityKm.coerceIn(1, 15)
    fun effectiveDrivingAheadHighwayKm(highwayKm: Int = drivingAheadHighwayKm): Int = if (highwayKm <= 0) 15 else highwayKm.coerceIn(5, 50)
    fun effectiveDrivingAheadFetchMeters(cityKm: Int = drivingAheadCityKm, highwayKm: Int = drivingAheadHighwayKm): Double =
        (maxOf(effectiveDrivingAheadCityKm(cityKm), effectiveDrivingAheadHighwayKm(highwayKm), 12).coerceAtMost(30) * 1_000).toDouble()
    /** Show only same-side-of-road gas stations during navigation (both ambient icons & on-route search). */
    /** Default presentation when searching stops while driving: MAP_AHEAD or LIST_FIRST. */
    var stopSearchStartView: StopSearchStartView by Pref("stopSearchStartView",
        { p -> StopSearchStartView.entries.firstOrNull { it.name == p.getString("stopSearchStartView", null) } ?: StopSearchStartView.MAP_AHEAD },
        { e, v -> e.putString("stopSearchStartView", v.name) })
    /** Map badge style for stops found along the route during navigation. */
    var stopPinBadgeStyle: StopPinBadgeStyle by Pref("stopPinBadgeStyle",
        { p -> StopPinBadgeStyle.entries.firstOrNull { it.name == p.getString("stopPinBadgeStyle", null) } ?: StopPinBadgeStyle.CALLOUT_CARD },
        { e, v -> e.putString("stopPinBadgeStyle", v.name) })
    /** Style of bottom telemetry numbers in Picture-in-Picture navigation. */
    var pipMetricsStyle: PipMetricsStyle by Pref("pipMetricsStyle",
        { p -> PipMetricsStyle.entries.firstOrNull { it.name == p.getString("pipMetricsStyle", null) } ?: PipMetricsStyle.SIGN_AND_SPEED },
        { e, v -> e.putString("pipMetricsStyle", v.name) })
    /** Pre-route Directions card overall density/layout. */
    var directionsCardStyle: DirectionsCardStyle by Pref("directionsCardStyle",
        { p ->
            DirectionsCardStyle.entries.firstOrNull { it.name == p.getString("directionsCardStyle", null) }
                ?: if (interfacePalette == InterfacePalette.EXPRESSIVE) DirectionsCardStyle.MATERIAL3 else DirectionsCardStyle.CLASSIC
        },
        { e, v -> e.putString("directionsCardStyle", v.name) })
    var directionsCompactHeader: Boolean by bool("directionsCompactHeader", false)
    var directionsShowModeTabs: Boolean by bool("directionsShowModeTabs", true)
    var directionsShowEtaClock: Boolean by bool("directionsShowEtaClock", true)
    var directionsShowTrafficPill: Boolean by bool("directionsShowTrafficPill", true)
    var directionsShowRouteSummary: Boolean by bool("directionsShowRouteSummary", true)
    var directionsFullWidthStart: Boolean by bool("directionsFullWidthStart", true)
    var directionsShowAlternatives: Boolean by bool("directionsShowAlternatives", true)
    var directionsStepsExpanded: Boolean by bool("directionsStepsExpanded", false)
    var directionsShowTimePicker: Boolean by bool("directionsShowTimePicker", true)
    var directionsShowArrivalInfo: Boolean by bool("directionsShowArrivalInfo", true)
    var directionsShowLiveCams: Boolean by bool("directionsShowLiveCams", true)
    var directionsShowRehearse: Boolean by bool("directionsShowRehearse", true)
    var directionsShowOfflineDownload: Boolean by bool("directionsShowOfflineDownload", true)
    var directionsShowSmartParking: Boolean by bool("directionsShowSmartParking", true)

    /** Voice AI TTS engine: Android System / Google Neural vs optional Cloud Neural (Gemini / OpenAI). */
    var aiVoiceEngine: AiVoiceEngine by Pref("aiVoiceEngine",
        { p -> AiVoiceEngine.entries.firstOrNull { it.name == p.getString("aiVoiceEngine", null) } ?: AiVoiceEngine.SYSTEM_NEURAL },
        { e, v -> e.putString("aiVoiceEngine", v.name) })
    /** Selected Android TTS voice ID for Czech Voice AI (empty = auto best neural/high-quality voice). */
    var aiSystemVoiceCs: String by Pref("aiSystemVoiceCs",
        { p -> p.getString("aiSystemVoiceCs", null).orEmpty() },
        { e, v -> e.putString("aiSystemVoiceCs", v) })
    /** Selected Android TTS voice ID for English Voice AI (empty = auto best neural/high-quality voice). */
    var aiSystemVoiceEn: String by Pref("aiSystemVoiceEn",
        { p -> p.getString("aiSystemVoiceEn", null).orEmpty() },
        { e, v -> e.putString("aiSystemVoiceEn", v) })
    /** Speech rate for Voice AI system TTS (0.80f..1.30f). */
    var aiVoiceRate: Float by Pref("aiVoiceRate",
        { p -> p.getFloat("aiVoiceRate", 1.0f).coerceIn(0.80f, 1.30f) },
        { e, v -> e.putFloat("aiVoiceRate", v.coerceIn(0.80f, 1.30f)) })
    /** Speech pitch for Voice AI system TTS (0.85f..1.15f). */
    var aiVoicePitch: Float by Pref("aiVoicePitch",
        { p -> p.getFloat("aiVoicePitch", 1.0f).coerceIn(0.85f, 1.15f) },
        { e, v -> e.putFloat("aiVoicePitch", v.coerceIn(0.85f, 1.15f)) })
    /** Selected Cloud Neural voice name (Gemini prebuilt voice or OpenAI voice). */
    var aiCloudVoiceName: String by Pref("aiCloudVoiceName",
        { p -> p.getString("aiCloudVoiceName", null).orEmpty().ifBlank { "Aoede" } },
        { e, v -> e.putString("aiCloudVoiceName", v) })
    /** Allow typing manual text messages inside the Voice AI overlay in addition to speaking. */
    var voiceAiTextInput: Boolean by bool("voiceAiTextInput", true)
    /** When the user sends a typed message in Voice AI, keep replies silent by default. */
    var voiceAiSilentTypedReplies: Boolean by bool("voiceAiSilentTypedReplies", true)

    /** Opt-in smart entrance lookup when planning routes (off by default so routes load fast & normal). */
    var autoSmartEntrance by bool("autoSmartEntrance", false)

    fun resetPreRouteCard() {
        directionsCardStyle = if (interfacePalette == InterfacePalette.EXPRESSIVE) DirectionsCardStyle.MATERIAL3 else DirectionsCardStyle.CLASSIC
        directionsCompactHeader = false
        directionsShowModeTabs = true
        directionsShowEtaClock = true
        directionsShowTrafficPill = true
        directionsShowRouteSummary = true
        directionsFullWidthStart = true
        directionsShowAlternatives = true
        directionsStepsExpanded = false
        directionsShowTimePicker = true
        directionsShowArrivalInfo = true
        directionsShowLiveCams = true
        directionsShowRehearse = true
        directionsShowOfflineDownload = true
        directionsShowSmartParking = true
        showVehicleProfileStrip = true
    }

    /** Countries where apps may not warn of speed cameras (France, Germany, Switzerland and a few more). */
    val camerasRestricted: Boolean get() = Locale.getDefault().country in setOf("FR", "DE", "CH", "CY", "SK", "TR")

    /** Waze belongs to Google, so "Use Kite without Google" turns it off too. */
    val wazeOn: Boolean get() = waze && !noGoogle
    /** Ask about Waze once: not to someone who chose no Google, since Waze is Google's. */
    val needsWazeChoice: Boolean get() = !wazeAsked && !noGoogle
    val wazePolice: Boolean get() = Waze.shares.contains(WazeAlert.Kind.POLICE)

    /** Live camera dots on the map: road cameras, and Windy's webcams when Kite has a key. */
    val showsRoadCams: Boolean get() = liveCams && liveRoadCams
    val showsWebcams: Boolean get() = liveCams && liveWebcams && WindyKey.present

    fun wants(k: WazeAlert.Kind) = wazeOn && wazeKinds.contains(k)

    /** Whether this report should show and warn: a wanted kind, and not too old. */
    private fun recent(a: WazeAlert) = wazeMaxAge == 0 || System.currentTimeMillis() - a.reportedAtMillis <= wazeMaxAge * 60_000L

    fun shows(a: WazeAlert): Boolean = wants(a.kind) && recent(a)

    fun showsInStrip(a: WazeAlert): Boolean = wazeOn && aheadWaze &&
        a.kind in roadWazeKinds && a.kind in Waze.shares && recent(a)

    fun showsOnRoad(a: WazeAlert): Boolean = wazeOnMap && showsInStrip(a)

    fun showsMapReport(a: WazeAlert, navigating: Boolean): Boolean =
        (if (navigating) showsOnRoad(a) else wazeOnMap && shows(a)) &&
            (!a.isSpeedCamera || if (navigating) speedCameras else showBrowsingSpeedCameras)

    fun savedEntry(p: Place) = saved.firstOrNull { it.matchesNearby(p) }

    fun isSaved(p: Place) = savedEntry(p) != null

    fun savePlace(p: Place, lists: Set<String>, icon: String? = savedEntry(p)?.savedIcon ?: p.savedIcon) {
        val existing = savedEntry(p)
        val id = existing?.id ?: p.id
        if (existing == null) saved = listOf(p.copy(savedIcon = icon)) + saved
        else if (existing.savedIcon != icon) changeSavedIcon(id, icon)
        placeFolders = placeFolders.map { folder ->
            folder.copy(members = if (folder.id in lists) folder.members + id else folder.members - id)
        }
    }

    fun toggleSaved(p: Place) {
        val existing = savedEntry(p)
        if (existing != null) removeSaved(existing.id) else savePlace(p, emptySet())
    }

    fun changeSavedIcon(id: String, icon: String?) {
        val key = SavedGlyph.find(icon)?.name
        saved = saved.map { if (it.id == id) it.copy(savedIcon = key) else it }
    }

    fun renameSaved(id: String, name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        saved = saved.map { if (it.id == id) it.copy(name = n) else it }
    }

    private fun recordUsage(raw: String) {
        val key = Place.fold(raw).trim()
        if (key.isEmpty()) return
        val now = System.currentTimeMillis()
        val prev = recentUsage[key]
        val updated = LinkedHashMap(recentUsage)
        updated[key] = ((prev?.first ?: 0) + 1) to now
        recentUsage = if (updated.size <= 60) updated else updated.entries
            .sortedByDescending { it.value.first * 3.0 + (it.value.second / 86_400_000.0) }
            .take(60).associate { it.key to it.value }
    }

    /** Personal places (Home, Work, Shortcuts, Parking, Saved + folder tags) matched with diacritic folding. */
    fun personalSearchMatches(query: String, user: LatLng?, limit: Int = 6): List<Place> {
        val folded = Place.fold(query).trim()
        if (folded.isEmpty()) return emptyList()
        val tokens = folded.split(' ').filter { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        fun scoreAgainst(primary: String, aliases: List<String>, bonus: Double): Double? {
            val allFields = (listOf(primary) + aliases).map { Place.fold(it).trim() }.filter { it.isNotEmpty() }
            if (allFields.isEmpty()) return null
            val combined = allFields.joinToString(" ")
            val matched = allFields.any { it.startsWith(folded) || it.contains(folded) } ||
                (tokens.size > 1 && tokens.all { t -> combined.contains(t) })
            if (!matched) return null
            val bestFieldScore = allFields.maxOf { f ->
                when {
                    f == folded -> 52.0
                    f.startsWith(folded) -> 32.0
                    f.split(' ', '-', ',', '/').any { it.startsWith(folded) } -> 18.0
                    f.contains(folded) -> 9.0
                    else -> 6.0
                }
            }
            val key = Place.fold(primary).trim()
            val u = recentUsage[key]
            val freq = (u?.first ?: 0).toDouble()
            val ageDays = if (u != null) ((now - u.second).coerceAtLeast(0L) / 86_400_000.0) else 30.0
            val recency = 5.0 / (1.0 + ageDays * 0.25)
            return bestFieldScore + bonus + freq * 3.0 + recency
        }

        val folderNamesByPlace = HashMap<String, MutableList<String>>()
        for (f in placeFolders) {
            for (memberId in f.members) {
                folderNamesByPlace.getOrPut(memberId) { ArrayList() }.add(f.name)
            }
        }

        data class Scored(val place: Place, val score: Double)
        val candidates = ArrayList<Scored>()

        home?.let { h ->
            val aliases = listOf("home", "domu", "doma", "domov", h.address.orEmpty())
            scoreAgainst(h.name, aliases, bonus = 20.0)?.let { sc ->
                candidates += Scored(
                    h.copy(category = h.category ?: kt("Home", "Domů")),
                    sc,
                )
            }
        }
        work?.let { w ->
            val aliases = listOf("work", "prace", "praci", "kancelar", "office", w.address.orEmpty())
            scoreAgainst(w.name, aliases, bonus = 20.0)?.let { sc ->
                candidates += Scored(
                    w.copy(category = w.category ?: kt("Work", "Práce")),
                    sc,
                )
            }
        }
        for (scPlace in placeShortcuts) {
            val aliases = listOf(scPlace.address.orEmpty(), scPlace.category.orEmpty(), "shortcut", "zkratka")
            scoreAgainst(scPlace.name, aliases, bonus = 24.0)?.let { sc ->
                candidates += Scored(
                    scPlace.copy(category = scPlace.category ?: kt("Shortcut", "Zkratka")),
                    sc,
                )
            }
        }
        parking?.let { pk ->
            val aliases = listOf("parking", "parkovani", "auto", "car", pk.address.orEmpty())
            scoreAgainst(pk.name, aliases, bonus = 10.0)?.let { sc ->
                candidates += Scored(pk, sc)
            }
        }
        for (p in saved) {
            val folders = folderNamesByPlace[p.id].orEmpty()
            val aliases = listOf(p.address.orEmpty(), p.category.orEmpty()) + folders
            scoreAgainst(p.name, aliases, bonus = 14.0)?.let { sc ->
                val cat = p.category ?: folders.firstOrNull() ?: kt("Saved", "Uloženo")
                candidates += Scored(p.copy(category = cat), sc)
            }
        }

        val out = ArrayList<Place>()
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (entry in candidates.sortedByDescending { it.score }) {
            val foldedName = Place.fold(entry.place.name)
            if (!seenIds.add(entry.place.id)) continue
            if (foldedName.isNotEmpty() && !seenNames.add(foldedName)) continue
            out += if (user != null) entry.place.copy(distanceMeters = user.distanceTo(entry.place.location)) else entry.place
            if (out.size >= limit) break
        }
        return out
    }

    /** Instant 0ms local history, shortcuts, home/work & saved-place matches ranked by prefix match, frequency, and recency. */
    fun localHistoryMatches(query: String, user: LatLng?): Pair<List<Place>, List<String>> {
        val folded = Place.fold(query).trim()
        if (folded.isEmpty()) return emptyList<Place>() to emptyList()
        val now = System.currentTimeMillis()
        fun usageScore(label: String): Double {
            val key = Place.fold(label).trim()
            val u = recentUsage[key]
            val freq = (u?.first ?: 1).toDouble()
            val ageDays = if (u != null) ((now - u.second).coerceAtLeast(0L) / 86_400_000.0) else 30.0
            val recency = 6.0 / (1.0 + ageDays * 0.25)
            val prefix = when {
                key == folded -> 40.0
                key.startsWith(folded) -> 24.0
                key.split(' ', '-', ',').any { it.startsWith(folded) } -> 14.0
                else -> 4.0
            }
            return prefix + freq * 4.5 + recency
        }
        val personal = personalSearchMatches(query, user, limit = 5)
        val seenIds = personal.mapTo(HashSet()) { it.id }
        val seenNames = personal.mapTo(HashSet()) { Place.fold(it.name) }
        val recentMatched = recentPlaces.filter { p ->
            p.id !in seenIds && Place.fold(p.name) !in seenNames && run {
                val fn = Place.fold(p.name)
                val fa = Place.fold(p.address.orEmpty())
                fn.startsWith(folded) || fn.contains(folded) || (folded.length >= 2 && fa.contains(folded))
            }
        }.sortedByDescending { p ->
            usageScore(p.name)
        }.take((6 - personal.size).coerceAtLeast(0)).map { p ->
            if (user != null) p.copy(distanceMeters = user.distanceTo(p.location)) else p
        }
        val matchedPlaces = (personal + recentMatched).take(6)
        val placeNames = matchedPlaces.mapTo(HashSet()) { Place.fold(it.name) }
        val matchedQueries = recents.filter { r ->
            val fr = Place.fold(r)
            fr !in placeNames && (fr.startsWith(folded) || (folded.length >= 2 && fr.contains(folded)))
        }.sortedByDescending(::usageScore).take(3)
        return matchedPlaces to matchedQueries
    }

    fun addRecentPlace(p: Place) {
        if (listOf("pin:", "link:", "parking", "tap:", "demo").any { p.id.startsWith(it) }) return
        recordUsage(p.name)
        val slim = p.copy(distanceMeters = null, photoUrls = p.photoUrls.take(1), about = emptyList(), featuredReview = null)
        recentPlaces = (listOf(slim) + recentPlaces.filter { it.id != p.id && it.name != p.name }).take(30)
    }

    fun addRecentStopSearch(q: String) {
        val query = q.trim()
        if (query.isBlank()) return
        recentStopSearches = (listOf(query) + recentStopSearches.filterNot { it.equals(query, ignoreCase = true) }).take(12)
        addRecent(query)
    }

    fun addRecent(q: String) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        recordUsage(clean)
        recents = (listOf(clean) + recents.filterNot { it.equals(clean, ignoreCase = true) }).take(25)
    }
}

enum class StopSearchStartView { MAP_AHEAD, LIST_FIRST }
enum class StopPinBadgeStyle { CALLOUT_CARD, COMPACT_PRICE, CLASSIC_PIN }
enum class PipMetricsStyle { COMPACT_TEXT, SIGN_AND_SPEED, HUD_PILLS }
enum class AiVoiceEngine { SYSTEM_NEURAL, CLOUD_NEURAL }
enum class DirectionsCardStyle(val en: String, val cs: String, val subtitleEn: String, val subtitleCs: String) {
    MATERIAL3("Material 3", "Material 3", "Liquid blob pill & Expressive M3 cards", "Tekutá pilulka a Material 3 karty"),
    CLASSIC("Classic", "Klasický", "Bold ETA & full detail cards", "Výrazný čas a detailní karty"),
    CLEAN_VELA("Vela Clean", "Vela Clean", "Airy floating pills & zero clutter", "Vzdušný minimalistický styl bez šumu"),
    COMPACT_BAR("Compact Express", "Kompaktní", "Single-row header, maximum map view", "Jednořádková hlavička, maximum mapy"),
    SPLIT_DASHBOARD("Dashboard", "Přehledový", "Structured metric tiles & live traffic", "Dlaždice údajů a stav provozu"),
    INK("Ink", "Inkoust", "Strong contrast and squared buttons", "Silný kontrast a hranatá tlačítka"),
    AIR("Air", "Vzdušný", "Soft outlines and open spacing", "Jemné obrysy a větší rozestupy"),
    IMMERSIVE_GLASS("Hero Glass", "Tónovaný Hero", "Tinted accent banner & modern pills", "Tónovaný akcentní panel a čipy");

    val title: String get() = kt(en, cs)
    val subtitle: String get() = kt(subtitleEn, subtitleCs)
}

/** A drive in progress: where to, by way of where, and when it was last being driven. */
data class SavedTrip(val destination: Place, val stops: List<Place>, val mode: Int, val atMillis: Long) {
    fun encode() = Json.write(mapOf("destination" to PlaceCodec.toMap(destination), "stops" to stops.map { PlaceCodec.toMap(it) },
        "mode" to mode, "at" to atMillis))

    companion object {
        fun decode(s: String): SavedTrip? {
            val m = Json.obj(s) ?: return null
            val to = (m["destination"] as? Map<*, *>)?.let { d -> PlaceCodec.fromMap(d.entries.associate { it.key.toString() to it.value }) } ?: return null
            return SavedTrip(to, m["stops"].asMaps()?.mapNotNull { PlaceCodec.fromMap(it) } ?: emptyList(),
                m["mode"].int() ?: 0, m["at"].num()?.toLong() ?: 0)
        }
    }
}

/** Places to and from JSON for saving. */
object PlaceCodec {
    fun toMap(p: Place): Map<String, Any?> = linkedMapOf(
        "id" to p.id, "name" to p.name, "lat" to p.location.lat, "lng" to p.location.lng, "source" to p.source,
        "category" to p.category, "address" to p.address, "rating" to p.rating, "reviewCount" to p.reviewCount,
        "priceText" to p.priceText, "priceLevel" to p.priceLevel, "avgPricePerPerson" to p.avgPricePerPerson,
        "website" to p.website, "phone" to p.phone, "statusText" to p.statusText,
        "openNow" to p.openNow, "permanentlyClosed" to p.permanentlyClosed, "hours" to p.hours, "photoUrls" to p.photoUrls,
        "featuredReview" to p.featuredReview, "editorialSummary" to p.editorialSummary,
        "about" to p.about.map { mapOf("title" to it.title, "items" to it.items) },
        "featureId" to p.featureId, "placeId" to p.placeId, "distanceMeters" to p.distanceMeters,
        "transitModes" to p.transitModes.map { it.name }, "savedIcon" to p.savedIcon, "wikidataId" to p.wikidataId, "wikipediaTag" to p.wikipediaTag,
        "wikipediaPageId" to p.wikipediaPageId, "wikipediaLanguage" to p.wikipediaLanguage, "streetViewId" to p.streetViewHint?.id, "streetViewYaw" to p.streetViewHint?.yaw,
    ).filterValues { it != null }

    fun fromMap(m: Map<String, Any?>): Place? {
        val lat = m["lat"].num() ?: return null
        val lng = m["lng"].num() ?: return null
        return Place(
            id = m["id"].text() ?: return null, name = m["name"].text() ?: "", location = LatLng(lat, lng),
            source = m["source"].text() ?: "osm", category = m["category"].text(), address = m["address"].text(),
            rating = m["rating"].num(), reviewCount = m["reviewCount"].int(),
            priceText = m["priceText"].text(), priceLevel = m["priceLevel"].int(), avgPricePerPerson = m["avgPricePerPerson"].int(),
            website = m["website"].text(), phone = m["phone"].text(), statusText = m["statusText"].text(),
            openNow = m["openNow"] as? Boolean, permanentlyClosed = m["permanentlyClosed"] as? Boolean ?: false,
            hours = m["hours"].asList()?.filterIsInstance<String>() ?: emptyList(),
            photoUrls = m["photoUrls"].asList()?.filterIsInstance<String>() ?: emptyList(),
            featuredReview = m["featuredReview"].text(), editorialSummary = m["editorialSummary"].text(),
            about = m["about"].asMaps()?.map { AboutSection(it["title"].text() ?: "", it["items"].asList()?.filterIsInstance<String>() ?: emptyList()) } ?: emptyList(),
            featureId = m["featureId"].text(), placeId = m["placeId"].text(), distanceMeters = m["distanceMeters"].num(),
            transitModes = m["transitModes"].asList().orEmpty().mapNotNull { name ->
                TransitLeg.Vehicle.entries.firstOrNull { it.name == name }
            }.toSet(),
            savedIcon = SavedGlyph.find(m["savedIcon"].text())?.name,
            wikidataId = m["wikidataId"].text(), wikipediaTag = m["wikipediaTag"].text(),
            wikipediaPageId = m["wikipediaPageId"].long(), wikipediaLanguage = m["wikipediaLanguage"].text(),
            streetViewHint = m["streetViewId"].text()?.takeIf(StreetView::validId)?.let { StreetView.Hint(it, m["streetViewYaw"].num()) },
        )
    }

    fun encode(p: Place) = Json.write(toMap(p))
    fun decode(s: String) = Json.obj(s)?.let { fromMap(it) }
    fun encodeList(l: List<Place>) = Json.write(l.map { toMap(it) })
    fun decodeList(s: String) = Json.parse(s).asMaps()?.mapNotNull { fromMap(it) } ?: emptyList()
}

internal data class MapPinSizes(val google: Double, val osm: Double, val search: Double) {
    companion object {
        fun read(navigating: Boolean = false): MapPinSizes {
            val scale = if (navigating) AppSettings.navigationIconPercent.coerceIn(60, 200) / 100.0 else 1.0
            val poiScale = AppSettings.mapPoiScalePercent.coerceIn(85, 120) / 100.0 * scale
            return MapPinSizes(
                poiScale,
                poiScale,
                AppSettings.resultIconPercent.coerceIn(60, 160) / 100.0 * scale,
            )
        }
    }
}

internal fun decodeMapPosition(encoded: String): app.kite.core.LatLng? {
    val coords = encoded.split(',', limit = 2)
    val lat = coords.firstOrNull()?.toDoubleOrNull() ?: return null
    val lng = coords.getOrNull(1)?.toDoubleOrNull() ?: return null
    return app.kite.core.LatLng(lat, lng).takeIf { it.isWebMercatorCoordinate() }
}
