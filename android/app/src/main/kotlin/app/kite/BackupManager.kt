package app.kite

import app.kite.core.*

/**
 * Exports and restores user places, shortcuts, favorite transit stops, saved routes/plans,
 * vehicle vignette settings, and UI/map preferences as portable JSON.
 */
object BackupManager {
    private const val FORMAT_VERSION = 2

    data class RestoreSummary(
        val savedPlaces: Int,
        val shortcuts: Int,
        val favoriteStops: Int,
        val savedPlans: Int,
    )

    fun exportJson(s: AppSettings = AppSettings): String {
        val data = linkedMapOf<String, Any?>(
            "app" to "app.kite.driving",
            "version" to FORMAT_VERSION,
            "exportedAt" to System.currentTimeMillis(),
            "allSettings" to s.exportAllPreferences(),
            "home" to s.home?.let(PlaceCodec::toMap),
            "work" to s.work?.let(PlaceCodec::toMap),
            "parking" to s.parking?.let(PlaceCodec::toMap),
            "placeShortcuts" to s.placeShortcuts.map(PlaceCodec::toMap),
            "favoriteStops" to s.favoriteStops.map(PlaceCodec::toMap),
            "saved" to s.saved.map(PlaceCodec::toMap),
            "placeFolders" to s.placeFolders.map(PlaceFolder::toMap),
            "savedPlans" to s.savedPlans.map(SavedPlan::toMap),
            "defaultMode" to s.defaultMode.name,
            "vehicleProfile" to s.vehicleProfile.name,
            "ownedVignettes" to s.ownedVignettes.toList(),
            "autoCountryVignette" to s.autoCountryVignette,
            "avoidHighways" to s.avoidHighways,
            "avoidTolls" to s.avoidTolls,
            "markerTheme" to s.markerTheme.name,
            "navigationMarkerTheme" to (s.navigationMarkerTheme?.name ?: "FOLLOW"),
            "navigationEarlyPins" to s.navigationEarlyPins,
            "appFont" to s.appFont.name,
            "advancedLayersSheet" to s.advancedLayersSheet,
            "guidanceCardStyle" to s.guidanceCardStyle.name,
            "turnArrowStyle" to s.turnArrowStyle.name,
            "laneArrowStyle" to s.laneArrowStyle.name,
            "focusApproachLanes" to s.focusApproachLanes,
            "routeArrowStyle" to s.routeArrowStyle.name,
            "satelliteSource" to s.satelliteSource.name,
            "defaultSearchSource" to s.defaultSearchSource.name,
            "searchSource" to s.searchSource.name,
            "placeCardStyle" to s.placeCardStyle.name,
            "placeActionBarStyle" to s.placeActionBarStyle.name,
            "mapPoiDensity" to s.mapPoiDensity.name,
            "placePhotoStyle" to s.placePhotoStyle.name,
            "interfacePalette" to s.interfacePalette.name,
            "m3PaletteVariant" to s.m3PaletteVariant.name,
            "surfaceShadingPercent" to s.surfaceShadingPercent,
            "uiScalePercent" to s.uiScalePercent,
            "gradientBackground" to s.gradientBackground,
            "progressiveBlur" to s.progressiveBlur,
            "stationPhotos" to s.stationPhotos,
            "theme" to s.theme.name,
            "amoledDark" to s.amoledDark,
            "language" to s.language.tag,
            "transitExitAlerts" to s.transitExitAlerts,
        )
        return Json.write(data)
    }

    fun restoreJson(raw: String, s: AppSettings = AppSettings): RestoreSummary? {
        val root = runCatching { Json.parse(raw).asMap() }.getOrNull() ?: return null
        if (root["app"] != "app.kite.driving" && root["version"] == null) return null

        val allSettings = root["allSettings"]?.asMap()
        if (allSettings != null) {
            s.importAllPreferences(allSettings)
        }

        root["home"]?.asMap()?.let(PlaceCodec::fromMap)?.let { s.home = it }
        root["work"]?.asMap()?.let(PlaceCodec::fromMap)?.let { s.work = it }
        root["parking"]?.asMap()?.let(PlaceCodec::fromMap)?.let { s.parking = it }

        val shortcuts = root["placeShortcuts"].asMaps()?.mapNotNull(PlaceCodec::fromMap)
        if (shortcuts != null) s.placeShortcuts = shortcuts

        val favStops = root["favoriteStops"].asMaps()?.mapNotNull(PlaceCodec::fromMap)
        if (favStops != null) s.favoriteStops = favStops

        val savedPlaces = root["saved"].asMaps()?.mapNotNull(PlaceCodec::fromMap)
        if (savedPlaces != null) s.saved = savedPlaces

        val folders = root["placeFolders"].asMaps()?.mapNotNull(PlaceFolder::fromMap)
        if (folders != null) s.placeFolders = folders

        val plans = root["savedPlans"].asMaps()?.mapNotNull(SavedPlan::fromMap)
        if (plans != null) s.savedPlans = plans

        (root["defaultMode"] as? String)?.let { name -> TravelMode.entries.firstOrNull { it.name == name }?.let { s.defaultMode = it } }
        (root["vehicleProfile"] as? String)?.let { name -> VehicleProfile.entries.firstOrNull { it.name == name }?.let { s.vehicleProfile = it } }
        root["ownedVignettes"]?.asList()?.filterIsInstance<String>()?.let { s.ownedVignettes = it.toSet() }
        (root["autoCountryVignette"] as? Boolean)?.let { s.autoCountryVignette = it }
        (root["avoidHighways"] as? Boolean)?.let { s.avoidHighways = it }
        (root["avoidTolls"] as? Boolean)?.let { s.avoidTolls = it }
        (root["navigationMarkerTheme"] as? String)?.let { name ->
            s.navigationMarkerTheme = MarkerTheme.selectable.firstOrNull { it.name == name }
        }
        (root["navigationEarlyPins"] as? Boolean)?.let { s.navigationEarlyPins = it }
        (root["markerTheme"] as? String)?.let { name ->
            s.markerTheme = MarkerTheme.entries.firstOrNull { it.name == name && it in MarkerTheme.selectable } ?: MarkerTheme.MINIMAL
        }
        (root["appFont"] as? String)?.let { name ->
            AppFont.entries.firstOrNull { it.name == name }?.let { s.appFont = it }
        }
        (root["advancedLayersSheet"] as? Boolean)?.let { s.advancedLayersSheet = it }
        (root["guidanceCardStyle"] as? String)?.let { name ->
            GuidanceCardStyle.entries.firstOrNull { it.name == name }?.let { s.guidanceCardStyle = it }
        }
        (root["turnArrowStyle"] as? String)?.let { name ->
            TurnArrowStyle.entries.firstOrNull { it.name == name }?.let { s.turnArrowStyle = it }
        }
        (root["laneArrowStyle"] as? String)?.let { name ->
            LaneArrowStyle.entries.firstOrNull { it.name == name }?.let { s.laneArrowStyle = it }
        }
        (root["focusApproachLanes"] as? Boolean)?.let { s.focusApproachLanes = it }
        (root["routeArrowStyle"] as? String)?.let { name ->
            RouteArrowStyle.entries.firstOrNull { it.name == name }?.let { s.routeArrowStyle = it }
        }
        (root["satelliteSource"] as? String)?.let { name ->
            SatelliteSource.entries.firstOrNull { it.name == name }?.let { s.satelliteSource = it }
        }
        (root["defaultSearchSource"] as? String)?.let { name ->
            SearchSource.entries.firstOrNull { it.name == name }?.let { s.defaultSearchSource = it }
        }
        (root["searchSource"] as? String)?.let { name ->
            SearchSource.entries.firstOrNull { it.name == name }?.let {
                s.searchSource = it
                s.osmOnlySearch = (it == SearchSource.OSM)
            }
        }
        (root["placeCardStyle"] as? String)?.let { name ->
            PlaceCardStyle.entries.firstOrNull { it.name == name }?.let { s.placeCardStyle = it }
        }
        (root["placeActionBarStyle"] as? String)?.let { name ->
            PlaceActionBarStyle.entries.firstOrNull { it.name == name }?.let { s.placeActionBarStyle = it }
        }
        (root["mapPoiDensity"] as? String)?.let { name ->
            MapPoiDensity.entries.firstOrNull { it.name == name }?.let { s.mapPoiDensity = it }
        }
        (root["placePhotoStyle"] as? String)?.let { name ->
            PlacePhotoStyle.entries.firstOrNull { it.name == name }?.let { s.placePhotoStyle = it }
        }
        (root["interfacePalette"] as? String)?.let { name -> s.interfacePalette = InterfacePalette.fromPreference(name) }
        (root["m3PaletteVariant"] as? String)?.let { name ->
            M3PaletteVariant.entries.firstOrNull { it.name == name }?.let { s.m3PaletteVariant = it }
        }
        (root["surfaceShadingPercent"] as? Number)?.let { s.surfaceShadingPercent = it.toInt().coerceIn(0, 100) }
        (root["uiScalePercent"] as? Number)?.let { s.uiScalePercent = it.toInt().coerceIn(85, 115) }
        (root["gradientBackground"] as? Boolean)?.let { s.gradientBackground = it }
        (root["progressiveBlur"] as? Boolean)?.let { s.progressiveBlur = it }
        (root["stationPhotos"] as? Boolean)?.let { s.stationPhotos = it }
        ((root["theme"] ?: root["themeMode"]) as? String)?.let { name ->
            ThemeMode.entries.firstOrNull { it.name == name }?.let { s.theme = it }
        }
        (root["amoledDark"] as? Boolean)?.let { s.amoledDark = it }
        (root["language"] as? String)?.let { tag ->
            KiteLanguage.entries.firstOrNull { it.tag == tag }?.let { s.language = it }
        }
        (root["transitExitAlerts"] as? Boolean)?.let { s.transitExitAlerts = it }

        return RestoreSummary(
            savedPlaces = s.saved.size,
            shortcuts = s.placeShortcuts.size,
            favoriteStops = s.favoriteStops.size,
            savedPlans = s.savedPlans.size,
        )
    }
}
