package app.kite

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.util.Rational
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.kite.ui.*
import app.kite.core.CzechGeography
import app.kite.core.CzechTransitSource
import app.kite.core.ObehyApi
import app.kite.core.ObehyVehicle
import app.kite.core.ObehyVehicleGrid
import app.kite.core.OutdoorData
import app.kite.core.TransitLive
import app.kite.core.TransitProviderId
import app.kite.core.TransitRouter
import app.kite.core.Transitous
import app.kite.core.TransitousClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    var inPip by mutableStateOf(false)
        private set
    private var pipAvailable = false
    private var pipPortrait = false
    private val compass by lazy { PhoneCompass(this, model::headingChanged) }

    private fun pipParams(enterAutomatically: Boolean): PictureInPictureParams {
        val params = PictureInPictureParams.Builder().setAspectRatio(if (pipPortrait) Rational(10, 16) else Rational(16, 10))
        val bounds = Rect()
        if (window.decorView.getGlobalVisibleRect(bounds) && !bounds.isEmpty) params.setSourceRectHint(bounds)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setAutoEnterEnabled(enterAutomatically).setSeamlessResizeEnabled(false)
        }
        return params.build()
    }

    fun offerPip(eligible: Boolean, portrait: Boolean) {
        val available = eligible && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        if (pipAvailable == available && pipPortrait == portrait) return
        pipAvailable = available
        pipPortrait = portrait
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { setPictureInPictureParams(pipParams(available)) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipAvailable && !isInPictureInPictureMode) {
            runCatching { enterPictureInPictureMode(pipParams(false)) }
        }
    }

    override fun onPictureInPictureModeChanged(active: Boolean, configuration: Configuration) {
        super.onPictureInPictureModeChanged(active, configuration)
        inPip = active
        DriveService.surface(visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED), pip = active)
        if (active && model.nav != null) {
            model.addingStop = false
            model.closeStopSearch(restore = false)
            if (model.placingStop) model.finishStopPin(restorePicker = false)
        }
        if (active && model.mapNavigator?.following == false) model.recenterNav()
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(KiteLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KiteDebugRecorder.installCrashHandler(this)
        KiteDebugRecorder.record("APP", "activity_create", "v${BuildConfig.VERSION_NAME}")
        enableEdgeToEdge()
        app.kite.core.PlaceContentLanguage.czech = czechUi
        Connectivity.start(applicationContext)
        LocationService.refreshPermission()
        WazeWeb.install(this)
        handle(intent)
        setContent {
            val drive = model.nav?.let { it.route.mode == app.kite.core.TravelMode.DRIVE && !it.arrived } == true
            val animateTunnel = AppSettings.tunnelNightMode && drive
            val tunnel = animateTunnel && model.nav?.inTunnel == true
            KiteTheme(position = { model.userLatLng ?: model.viewport.first }, forceDark = tunnel, animateTunnel = animateTunnel) {
                Box(Modifier.fillMaxSize()) {
                    KiteScreen(model, this@MainActivity, tunnelNight = tunnel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        KiteDebugRecorder.attachWindow(window)
        DriveService.surface(visible = true, pip = isInPictureInPictureMode)
    }

    internal fun setCompassActive(active: Boolean) {
        if (active) compass.start() else compass.stop()
    }

    private var backgroundNav: Navigator? = null

    override fun onResume() {
        super.onResume()
        if (backgroundNav != null && backgroundNav === model.nav && !isInPictureInPictureMode) model.recenterNav()
        backgroundNav = null
        Fmt.refreshTimeFormat()
        LocationService.visible = true
        LocationService.refreshPermission()
        if (model.compassSensorActive) compass.start()
    }

    /** Out of sight and not driving: GPS off to save the battery (back on at onResume). */
    override fun onStop() {
        backgroundNav = model.nav
        super.onStop()
        KiteDebugRecorder.detachWindow()
        DriveService.surface(visible = false, pip = isInPictureInPictureMode)
        LocationService.visible = false
        LocationService.stop()
        compass.stop()
        if (!isChangingConfigurations) {
            LauncherAppearance.applyPendingIfNeeded(applicationContext)
        }
    }

    override fun onDestroy() {
        WazeWeb.uninstall(this)
        super.onDestroy()
    }

    /** Links shared from other apps, map links opened in Kite, and the Home, Work and Car shortcuts. */
    private fun handle(i: Intent?) {
        i ?: return
        when (i.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { model.openLink(it) }
            Intent.ACTION_VIEW -> {
                val uri = i.data
                val isGpx = uri != null && (
                    uri.scheme in setOf("content", "file") ||
                        i.dataString?.endsWith(".gpx", ignoreCase = true) == true ||
                        i.type?.contains("gpx", ignoreCase = true) == true
                    )
                if (isGpx && uri != null) {
                    model.openGpxUri(this, uri)
                } else {
                    i.dataString?.let { model.openLink(it) }
                }
            }
            Intent.ACTION_SEARCH -> {
                val q = i.getStringExtra(android.app.SearchManager.QUERY)?.trim()?.take(300)
                if (!q.isNullOrBlank()) {
                    if (app.kite.core.MapLinks.looksLikeLink(q)) model.openLink(q)
                    else model.openKiteLink(app.kite.core.KiteLinks.Target.Search(q))
                }
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val q = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()?.take(300)
                if (!q.isNullOrBlank()) {
                    if (app.kite.core.MapLinks.looksLikeLink(q)) model.openLink(q)
                    else model.openKiteLink(app.kite.core.KiteLinks.Target.Search(q))
                }
            }
            "app.kite.HOME" -> model.perform(LaunchKind.HOME)
            "app.kite.WORK" -> model.perform(LaunchKind.WORK)
            "app.kite.CAR" -> model.perform(LaunchKind.CAR)
            TransitReminders.OPEN_PLAN -> {
                if (!model.isGuiding) AppSettings.savedPlans.firstOrNull {
                    it.id == i.getStringExtra(TransitReminders.PLAN)
                }?.let(model::openSavedPlan)
            }
        }
        // The screenshot scripts, for the build's emulator only: on a real phone another app could
        // otherwise start Kite in a demo that mutes the voice.
        if (onEmulator) i.getStringExtra("demo")?.let { DemoScript.start(model, it) }
    }

    private val onEmulator: Boolean
        get() = android.os.Build.HARDWARE in setOf("ranchu", "goldfish") || android.os.Build.PRODUCT.startsWith("sdk_")

    /** The screen stays on while driving, like every sat nav. */
    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        /** One model for the app's life, so turning the phone or switching apps keeps everything as it was. */
        val model by lazy { AppModel() }
    }
}

@Composable
fun KiteScreen(model: AppModel, activity: MainActivity, tunnelNight: Boolean) {
    val ctx = activity
    val s = AppSettings
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val inPip = activity.inPip
    LaunchedEffect(s.placeShortcuts, s.home, s.work, s.parking, s.launcherNightIcon, s.launcherMapsName) {
        val places = s.placeShortcuts
        val home = s.home
        val work = s.work
        val parking = s.parking
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { QuickLaunch.sync(activity.applicationContext, places, home, work, parking) }
        }
    }
    val kiteMap = remember { KiteMap(model, ctx.applicationContext).also { DemoScript.kite = it } }
    val dark = LocalDark.current
    LaunchedEffect(activity, dark) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
    }
    val badges = LocalMapBadgeColors.current
    val scenery = remember(kiteMap) { MapboxScenery(model, kiteMap).also { kiteMap.scenery = it } }
    val activeAccent = interfaceAccent
    val activeAccentHex = remember(activeAccent) {
        String.format(java.util.Locale.ROOT, "#%06X",
            ((activeAccent.red * 255f).toInt().coerceIn(0, 255) shl 16) or
                ((activeAccent.green * 255f).toInt().coerceIn(0, 255) shl 8) or
                (activeAccent.blue * 255f).toInt().coerceIn(0, 255))
    }
    LaunchedEffect(activeAccentHex, scenery.ready) {
        kiteMap.refreshTurnArrowAccent(activeAccentHex)
        scenery.refreshTurnArrowAccent(activeAccentHex)
    }
    LaunchedEffect(badges) {
        kiteMap.setBadgeColors(badges)
        scenery.setStreetChrome(badges)
    }
    LaunchedEffect(s.rainRadar) {
        if (s.rainRadar) {
            RadarState.forecastRequested = true
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { RadarState.update() }
        } else {
            RadarState.playing = false
            RadarState.displayed = null
        }
    }
    LaunchedEffect(s.rainRadar, RadarState.forecastRequested) {
        if (s.rainRadar && RadarState.forecastRequested) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { RadarState.updateForecast() }
        }
    }
    LaunchedEffect(s.rainRadar, RadarState.playing, RadarState.frames.size) {
        if (s.rainRadar && RadarState.playing) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { RadarState.play() }
        }
    }
    LaunchedEffect(s.rainRadar, s.radarOpacity, RadarState.current, scenery.ready) {
        scenery.refreshRadar()
        kiteMap.refreshRadar()
    }


    LaunchedEffect(kiteMap) {
        snapshotFlow { LocationService.last to LocationService.mapStartPosition() }.collect { (fix, _) ->
            if (fix != null) kiteMap.pushFix(fix) else kiteMap.refreshStartupPosition()
        }
    }
    LaunchedEffect(s.defaultBrowseLook) { model.applyBrowseDefault(s.defaultBrowseLook) }
    val driving = model.nav?.route?.mode == app.kite.core.TravelMode.DRIVE || model.cruise != null
    LaunchedEffect(Unit) {
        if (Connectivity.online) delay(900)
        OfflineMaps.load()
    }
    LaunchedEffect(s.standardMap, s.activeMapboxToken) { RouteOfflineStore.load() }
    val hasOpenOfflineMaps = !Connectivity.online && OfflineMaps.areas.values.any { it.complete }
    val currentRoute = model.mapNavigator?.route ?: model.directions?.route
    val activeOfflineId = remember(currentRoute?.id) { currentRoute?.let(RouteOfflineStore::idFor) }
    val hasMapboxOffline = !Connectivity.online && RouteOfflineStore.enabled && if (activeOfflineId != null) {
        RouteOfflineStore.packs[activeOfflineId]?.ready == true
    } else {
        !hasOpenOfflineMaps && RouteOfflineStore.packs.values.any { it.ready }
    }
    val offlineBasemap = model.offlineMapShown || hasOpenOfflineMaps && !hasMapboxOffline
    val mapboxToken = s.activeMapboxToken.takeUnless { offlineBasemap }
    val satellite = s.satellite && !offlineBasemap && !hasMapboxOffline
    LaunchedEffect(model.offlineFocus) {
        val (at, zoom) = model.offlineFocus ?: return@LaunchedEffect
        delay(120)
        model.map?.let { map ->
            MapCam.animate(map, org.maplibre.android.camera.CameraPosition.Builder().target(at.ml()).zoom(zoom).build(), ms = 220)
        }
        model.offlineFocus = null
    }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.mapStyleMode) {
        while (s.mapStyleMode == MapStyleMode.SUN) {
            clock = System.currentTimeMillis()
            kotlinx.coroutines.delay(60_000)
        }
    }
    val sunCoord by remember {
        derivedStateOf {
            LocationService.last?.coord?.let {
                app.kite.core.LatLng((it.lat * 20.0).toInt() / 20.0, (it.lng * 20.0).toInt() / 20.0)
            }
        }
    }
    val baseMapDark = when (s.mapStyleMode) {
        MapStyleMode.SYSTEM -> LocalBaseDark.current
        MapStyleMode.LIGHT -> false
        MapStyleMode.DARK -> true
        MapStyleMode.SUN -> app.kite.core.Daylight.isDark(sunCoord ?: model.viewport.first, clock)
    }
    val tunnelMap = tunnelNight && !baseMapDark
    val mapDark = baseMapDark || tunnelMap
    val standardToken = mapboxToken.takeIf { s.standardMap && s.welcomed }
    var styleRetries by remember(standardToken, satellite) { mutableIntStateOf(0) }
    LaunchedEffect(standardToken, satellite) { scenery.allowRetry() }
    LaunchedEffect(standardToken, scenery.ready, scenery.failed, Connectivity.online) {
        if (scenery.ready) styleRetries = 0
        if (standardToken != null && scenery.failed && Connectivity.online) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val wait = listOf(1800L, 5000L, 15000L, 45_000L)[styleRetries.coerceAtMost(3)]
                delay(wait)
                if (scenery.failed && Connectivity.online) {
                    styleRetries = (styleRetries + 1).coerceAtMost(3)
                    scenery.allowRetry()
                }
            }
        }
    }
    val usableStandardToken = standardToken.takeUnless { scenery.failed }
    val standardReady = usableStandardToken != null && scenery.ready
    val showingMapbox = standardReady || kiteMap.showingMapbox
    val detailed = !s.lighterMap
    val chosenMapPalette = mapPalette(mapDark)
    // The Horizon LUT changes the imported style. A short tunnel uses a runtime-compatible night palette.
    val effectiveMapPalette = if (tunnelMap && chosenMapPalette.horizon) MapPalette.tunnelNight
        .change(MapColor.ROUTE, chosenMapPalette[MapColor.ROUTE]) else chosenMapPalette
    val outdoorShade = (s.hikingTrails || s.bikeTrails) && detailed && !satellite && model.indoorView == null
    val look = MapboxScenery.Look(mapDark, satellite, detailed && s.terrain3D && model.indoorView == null, s.terrain || outdoorShade,
        detailed && s.buildingShadows, detailed && s.streetLamps, s.mapTraffic && !driving && s.liveTrafficProvider == app.kite.core.TrafficProvider.DEFAULT,
        effectiveMapPalette, driving, indoor = model.indoorView != null, trees = detailed && s.mapTrees,
        // Ground geometry can be occluded by an extrusion even in the top style slot.
        buildings = s.mapBuildings && !(s.transitLines || s.liveTransitVehicles || model.transitFocused),
        locale = s.language.locale, guiding = model.isGuiding || driving, tunnel = tunnelMap,
        satelliteSource = s.satelliteSource)
    LaunchedEffect(look) { scenery.setLook(look) }
    val awaitingRecoveredMap = styleRetries > 0 && !standardReady
    val classicToken = mapboxToken.takeIf { s.standardMap && (usableStandardToken == null || awaitingRecoveredMap) }
    val classicSatellite = satellite && (usableStandardToken == null || awaitingRecoveredMap)
    val classicStandby = usableStandardToken != null && !awaitingRecoveredMap
    LaunchedEffect(model.compassSensorActive) { activity.setCompassActive(model.compassSensorActive) }
    LaunchedEffect(mapDark, baseMapDark, classicSatellite, s.satelliteSource, classicToken, classicStandby, look.palette) {
        kiteMap.applyBasemap(mapDark, classicSatellite, classicToken, look.palette, basemapDark = baseMapDark, standby = classicStandby, satelliteSource = s.satelliteSource)
    }
    LaunchedEffect(s.markerTheme, s.ambientTheme(model.isGuiding)) { kiteMap.refreshMarkerTheme(); scenery.refreshMarkerTheme() }
    LaunchedEffect(s.mapPoiScalePercent, s.googleIconPercent, s.osmIconPercent, s.resultIconPercent, s.wazeMapPercent, s.navigationIconPercent, model.isGuiding) {
        kiteMap.refreshPinSizes()
        scenery.refreshPinSizes()
    }
    LaunchedEffect(s.mapPoiDensity, s.earlierPins(model.isGuiding)) {
        kiteMap.refreshPoiDensity()
        kiteMap.refreshGooglePlaces()
    }
    LaunchedEffect(model.transitFocused, s.googleMapPlaces, s.openMapPlaces, s.openPlaceGroups, s.navigationPlaces, s.navigationPlaceSource, s.navigationPlaceGroups, model.stopSearch?.sameSideOnly, s.hikingTrails, s.bikeTrails, s.footpaths, s.cycleways, s.transitLines, s.liveTransitVehicles, s.transitVisibleModes, s.czechTransitSource, s.streetViewCoverage, s.streetViewHideIcons, s.transitHideIcons, model.streetView != null, model.hideMapPois, s.noGoogle, model.tab, model.mapNavigator != null, model.transitGuidance != null, model.directions != null, model.cruise != null, model.searching, model.results.isEmpty()) {
        if (model.tab != AppTab.MAP) return@LaunchedEffect
        kiteMap.refreshGooglePlaces()
        scenery.applyOutdoorLayers()
        scenery.showTransit(!model.transitFocused && (s.transitLines || s.liveTransitVehicles) && model.nav == null && model.transitGuidance == null)
        kiteMap.refreshPosition()
    }

    val journey = model.transitGuidance
    val transitTrip = journey?.trip ?: model.directions?.takeIf { it.transit }?.pickedTrip ?: model.departurePreview
    LaunchedEffect(model.departurePreview?.id) {
        val ride = model.departurePreview?.rides?.firstOrNull() ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val fix = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    optionalData("Transit") { Transitous.timetablePosition(ride, System.currentTimeMillis()) }
                }
                if (fix != model.departureEstimate) {
                    model.departureEstimate = fix
                    model.mapTick++
                }
                delay(5_000)
            }
        }
    }
    LaunchedEffect(s.liveTransitVehicles, s.czechTransitSource, s.obehyRefreshSeconds, model.tab, model.isGuiding, inPip) {
        model.liveTransitVehicles = emptyList()
        if (!s.liveTransitVehicles || model.tab != AppTab.MAP || model.isGuiding || inPip) return@LaunchedEffect
        val cache = mutableMapOf<String, Pair<Long, List<ObehyVehicle>>>()
        val split = mutableSetOf<String>()
        val baseIntervalMs = s.obehyRefreshSeconds.coerceIn(3, 20) * 1000L
        var effectiveIntervalMs = baseIntervalMs
        var cleanRounds = 0
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val (center, _) = model.viewport
                val zoom = model.visibleCamera?.invoke()?.zoom ?: model.map?.cameraPosition?.zoom ?: 0.0
                val area = OutdoorData.bounds(center, if (zoom >= 13) 4_000.0 else 12_000.0)
                val now = System.currentTimeMillis()
                val source = s.czechTransitSource
                val preferObehy = TransitRouter.prefersObehy(source)
                val inCz = CzechGeography.boxIntersectsCzechia(area)
                if (zoom >= 10.0) {
                    var vehicles: List<ObehyVehicle> = emptyList()
                    // In Czechia Oběhy.cz is the primary source for vehicles too. Transitous is only
                    // asked when Oběhy cannot answer right now, so the two feeds are never downloaded together.
                    val obehyPrimary = preferObehy && inCz
                    suspend fun transitousVehicles() = optionalData("Transitous vehicles") { TransitousClient.mapLiveVehicles(area, zoom.toInt()) }
                    var extra = if (!obehyPrimary) async(Dispatchers.IO) { transitousVehicles() } else null
                    if (obehyPrimary) {
                        val cooldown = ObehyApi.rateLimitRemainingMs(now)
                        if (cooldown > 0L) {
                            vehicles = model.liveTransitVehicles.filter { now - it.reportedAt < 300_000 &&
                                it.source?.startsWith("transitous-") != true }
                            // Silently respect HTTP 429 Retry-After without showing any error banners.
                            effectiveIntervalMs = maxOf(effectiveIntervalMs * 2L, cooldown.coerceAtMost(60_000L)).coerceAtMost(60_000L)
                            cleanRounds = 0
                        } else {
                            val cells = ObehyVehicleGrid.cellsFor(area) { it in split }.take(12)
                            val due = cells.filter { now - (cache[it.key]?.first ?: 0L) >= effectiveIntervalMs }
                            for (batch in due.chunked(4)) {
                                if (ObehyApi.isRateLimited()) break
                                coroutineScope {
                                    batch.map { cell -> async(Dispatchers.IO) {
                                        val rows = optionalData("Obehy vehicles") { ObehyApi.liveVehicles(cell.key) }
                                        cell to rows
                                    } }.awaitAll()
                                }.forEach { (cell, rows) ->
                                    if (rows != null) {
                                        cache[cell.key] = now to rows
                                        if (rows.size >= ObehyVehicleGrid.VEHICLES_LIMIT && cell.quarters > 1) split += cell.key
                                    }
                                }
                            }
                            val afterCooldown = ObehyApi.rateLimitRemainingMs()
                            if (afterCooldown > 0L) {
                                effectiveIntervalMs = maxOf(effectiveIntervalMs * 2L, afterCooldown.coerceAtMost(60_000L)).coerceAtMost(60_000L)
                                cleanRounds = 0
                            } else {
                                cleanRounds++
                                if (cleanRounds >= 2 && effectiveIntervalMs > baseIntervalMs) {
                                    effectiveIntervalMs = (effectiveIntervalMs / 2L).coerceAtLeast(baseIntervalMs)
                                    cleanRounds = 0
                                }
                            }
                            val current = model.viewport.first
                            if (current.distanceTo(center) < 9_000) {
                                val cached = cells.map { cache[it.key]?.second.orEmpty() }
                                vehicles = withContext(Dispatchers.Default) {
                                    ObehyVehicleGrid.mergeVehicles(cached.flatten())
                                    .asSequence().filter { it.position != null && now - it.reportedAt < 5 * 60_000 }
                                    .filter { it.position?.let { at -> at.lat in area.s..area.n && at.lng in area.w..area.e } == true }
                                    .map { it to it.position!!.distanceTo(current) }.sortedBy { it.second }
                                    .take(if (zoom < 12.5) 100 else 250).map { it.first }.toList()
                                }
                            }
                            cache.entries.removeAll { now - it.value.first > 5 * 60_000 }
                        }
                        if (vehicles.isEmpty() && (ObehyApi.isRateLimited() || ObehyApi.rateLimitRemainingMs(now) > 0L)) {
                            extra = async(Dispatchers.IO) { transitousVehicles() }
                        }
                    }
                    if (vehicles.isNotEmpty() && model.liveTransitVehicles.isEmpty()) model.liveTransitVehicles = vehicles
                    val fallback = extra?.await().orEmpty()
                    val current = model.viewport.first
                    if (current.distanceTo(center) < 4000) {
                        val merged = withContext(Dispatchers.Default) {
                            app.kite.core.SmartTransit.vehicles(vehicles, fallback)
                                .mapNotNull { v -> v.position?.let { v to it.distanceTo(current) } }
                                .sortedBy { it.second }.take(if (zoom < 12.5) 100 else 250).map { it.first }
                        }
                        model.liveTransitVehicles = merged.ifEmpty {
                            model.liveTransitVehicles.filter { now - it.reportedAt < 90_000 &&
                                (it.position?.distanceTo(current) ?: Double.MAX_VALUE) < 4000 }
                        }
                    }
                } else if (model.liveTransitVehicles.isNotEmpty()) {
                    model.liveTransitVehicles = emptyList()
                }
                val sleepMs = when {
                    zoom < 10.0 -> 2_500L
                    source == CzechTransitSource.OBEHY && ObehyApi.rateLimitRemainingMs() > 0L ->
                        ObehyApi.rateLimitRemainingMs().coerceIn(3_000L, 60_000L)
                    else -> effectiveIntervalMs.coerceIn(3_000L, 20_000L)
                }
                delay(sleepMs)
            }
        }
    }
    LaunchedEffect(kiteMap, model) {
        snapshotFlow { model.liveTransitVehicles }.conflate().collect { kiteMap.renderLiveVehicles() }
    }
    LaunchedEffect(s.transitLines, s.liveTransitVehicles, s.streetViewCoverage, model.streetView != null) {
        if (!s.transitLines && !s.liveTransitVehicles) model.muteTransitAlerts = false
        if (!s.streetViewCoverage && model.streetView == null) model.muteStreetAlerts = false
    }
    LaunchedEffect(model.transitFocused, model.transitStopInfo, model.activeObehyLineShape, model.activeObehyStops, model.activeObehyColor, model.selectedTransitStop?.id,
        model.selectedLiveVehicle, model.transitLineInfo, model.tab) {
        if (model.tab != AppTab.MAP) return@LaunchedEffect
        kiteMap.renderTransitOverlays()
        kiteMap.render()
    }
    LaunchedEffect(AppSettings.czechTransitSource, AppSettings.noGoogle) {
        model.refreshTransitSource()
    }
    val latestTrip by rememberUpdatedState(transitTrip)
    LaunchedEffect(transitTrip?.id, journey?.legIndex, journey?.phase) {
        model.transitLive = emptyMap()
        model.refreshedTransit = null
        val trip = transitTrip ?: return@LaunchedEffect
        if (trip.provider !in setOf(TransitProviderId.OBEHY_MOTIS, TransitProviderId.TRANSITOUS)) return@LaunchedEffect
        val client = TransitRouter.motisFor(trip.provider)
        if (journey?.phase == TransitGuidance.Phase.COMPLETE) return@LaunchedEffect
        if (trip.rides.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var nextWholeRefresh = 0L
            while (true) {
                val now = System.currentTimeMillis()
                val currentTrip = latestTrip?.takeIf { it.id == trip.id } ?: trip
                val candidates = currentTrip.legs.drop(journey?.legIndex ?: 0).filter { !it.isWalk }.distinctBy { it.tripId }
                val visibleRides = candidates.filter { leg ->
                    val depart = leg.depart ?: return@filter false
                    now in (depart - 55 * 60_000)..((leg.arrive ?: depart) + 35 * 60_000)
                }.take(4)
                val details = coroutineScope {
                    val refreshed = async {
                        if (now < nextWholeRefresh || visibleRides.isEmpty()) null else {
                            nextWholeRefresh = now + 65_000
                            optionalData("Transit") { client.refresh(currentTrip) }
                        }
                    }
                    val current = visibleRides.map { original ->
                        async {
                            val id = original.tripId ?: return@async null
                            val native = async {
                                val tripId = original.obehyTripId ?: return@async null
                                val date = original.obehyServiceDate ?: return@async null
                                withTimeoutOrNull(7_500) {
                                    optionalData("Obehy live") {
                                        ObehyApi.liveStatus(original, ObehyApi.Passenger.trip(tripId, date, ""), now)
                                    }
                                }
                            }
                            val motis = withTimeoutOrNull(11_000) { optionalData("Transit") { client.live(original) } }
                            val obehy = native.await()
                            val status = if (obehy == null || obehy.stale) motis else if (motis == null) obehy else motis.copy(
                                position = obehy.position ?: motis.position, gps = obehy.gps || motis.gps,
                                board = obehy.board?.takeIf { it.departureDelay != null } ?: motis.board,
                                exit = obehy.exit?.takeIf { it.arrivalDelay != null } ?: motis.exit,
                                cancelled = obehy.cancelled || motis.cancelled, updatedAt = obehy.updatedAt,
                            )
                            val fromItinerary = (refreshed.await() ?: model.refreshedTransit)?.rides?.firstOrNull { it.tripId == id }
                            val scheduled = (fromItinerary ?: original).calls
                            val board = status?.board?.takeIf { it.departureDelay != null }
                                ?: scheduled.firstOrNull()?.takeIf { it.departureDelay != null } ?: status?.board ?: scheduled.firstOrNull()
                            val exit = status?.exit?.takeIf { it.arrivalDelay != null }
                                ?: scheduled.lastOrNull()?.takeIf { it.arrivalDelay != null } ?: status?.exit ?: scheduled.lastOrNull()
                            val regional = if (status?.cancelled != true && board?.departureDelay == null)
                                withTimeoutOrNull(7_500) { optionalData("Transit") { client.localDeparture(original) } } else null
                            val merged = (status ?: TransitLive(null, null, false, original.notices)).copy(
                                board = regional ?: board,
                                exit = exit,
                                calls = status?.calls?.takeIf { it.isNotEmpty() } ?: scheduled,
                                cancelled = status?.cancelled == true || fromItinerary?.cancelled == true,
                                notices = (status?.notices.orEmpty() + fromItinerary?.notices.orEmpty() + original.notices).distinct(),
                            )
                            val last = model.transitLive[id]
                            id to if (status == null && fromItinerary == null && last?.updatedAt != null) {
                                last.copy(stale = true)
                            } else merged.copy(updatedAt = merged.updatedAt ?: now.takeIf { status != null || fromItinerary != null })
                        }
                    }.awaitAll().filterNotNull().toMap()
                    refreshed.await() to current
                }
                details.first?.let { model.refreshedTransit = it }
                model.transitLive = details.second
                delay(35_000)
            }
        }
    }
    val previewRoute = model.directions?.route
    LaunchedEffect(previewRoute?.id) { model.prepareRoadControls(previewRoute) }
    val previewTrafficSource = if (s.traffic || s.mapTraffic) s.liveTrafficProvider else app.kite.core.TrafficProvider.DEFAULT
    LaunchedEffect(previewRoute?.id, model.directions?.routes?.get(app.kite.core.TravelMode.DRIVE)?.map { it.id },
        previewTrafficSource, s.datexUrl, s.traffic, s.mapTraffic, s.noGoogle, s.wazeOn, s.activeMapboxToken,
        model.directions?.roadTimeMillis, model.nav != null) {
        if (model.nav == null) model.previewTraffic(previewRoute, previewTrafficSource)
    }
    val sceneryRoute = model.nav?.route ?: previewRoute
    val scenerySection by remember(model) {
        derivedStateOf { ((model.nav?.progress?.alongMeters ?: 0.0) / 1800.0).toInt() }
    }
    LaunchedEffect(sceneryRoute?.id, scenerySection, standardReady, satellite, s.streetLamps) {
        val route = sceneryRoute.takeIf { standardReady && !satellite }
        if (route != null) kotlinx.coroutines.delay(1_200)
        scenery.prepareRoute(route, scenerySection)
    }
    LaunchedEffect(model.nav) { model.nav?.let(kiteMap::seedRoadAhead) }

    LaunchedEffect(kiteMap) {
        snapshotFlow { model.routePreviewCompact to model.routePreviewHeaderDp }.collect {
            kiteMap.refreshRouteBadges()
        }
    }

    // Redraw the map's layers whenever anything they show changes.
    LaunchedEffect(Unit) {
        // Ensure core singletons pick up saved custom endpoints on launch.
        app.kite.core.Valhalla.baseUrl = s.valhallaUrl
        app.kite.core.DatexTraffic.customUrl = s.datexUrl
        snapshotFlow {
            listOf(model.mapTick, model.alertsMuted, model.previewControls, model.previewCameras, model.results, model.searching, model.highlightedArea?.placeId, model.streetView != null, model.directions, model.pathSectionHighlight, model.mapNavigator, model.mapNavigator?.following, model.nav?.stops, model.navStopPreview?.id, model.navAlternativePreview?.id, model.transitGuidance?.legIndex, model.transitGuidance?.overviewing, model.transitStepPreview, model.transitLive, model.stopSearch?.id, model.stopSearch?.results, model.stopSearch?.onlyOpen, model.stopSearch?.onHighwayOnly, model.stopSearch?.sameSideOnly, model.stopSearch?.overview, model.stopSearch?.fuelQuotes, model.measurement, model.nav?.routeWaze, model.nav?.camerasTick, model.nav?.routeCameras, model.mapNavigator?.roadControls, model.nav?.roadTraffic, model.openNowOnly, model.rating4Only, model.priceFilter, model.sort,
                s.traffic, s.mapTraffic, s.liveTrafficProvider, s.datexUrl, s.satellite, s.terrain, s.transitLines, s.streetViewCoverage, s.showBrowsingSpeedCameras, s.speedCameras, s.cameraWarnings, s.mapPlateCameras, s.mapBuildings, s.wazeOnMap, s.wazeHeatmap,
                s.home, s.work, s.parking, s.saved, s.placeFolders, LocationService.authorized, model.tab,
                s.welcomed, s.noGoogle, s.surveillanceCameras, s.wazeOn, s.wazeKinds, s.wazeMaxAge,
                s.mapLiveCameras, s.liveCams, s.liveRoadCams, s.liveWebcams, LiveCamStore.version, model.cruise, s.driveMarker, s.routeArrowStyle, s.stopPinBadgeStyle, model.routeReports,
                s.aheadSignals, s.aheadStops, s.aheadGiveWay, s.aheadRail, s.aheadCrossings, s.roadWarningSigns, s.aheadWaze, s.aheadCameras, s.aheadTraffic, s.roadWazeKinds, s.navigationPlaces, s.navigationPlaceSource, s.navigationPlaceGroups)
        }.conflate().collect { kiteMap.render() }
    }
    LaunchedEffect(kiteMap, model) {
        snapshotFlow { model.selected?.id }.collect { kiteMap.renderSelected() }
    }
    LaunchedEffect(kiteMap, model) {
        snapshotFlow { model.navigatingStep to model.plannedStep }.drop(1).collect {
            kiteMap.refreshTurnPreview()
        }
    }
    LaunchedEffect(kiteMap, model) {
        snapshotFlow { model.stopSearch?.selected?.place?.id }.collect { kiteMap.refreshStopSelection() }
    }
    // Kept on while driving; once arrived the phone goes in a pocket, so the screen may sleep (like the iPhone).
    val screenOn = model.transitGuidance?.let { it.phase != TransitGuidance.Phase.COMPLETE }
        ?: model.nav?.let { !it.arrived } ?: (model.cruise != null)
    val activeGuidance = model.nav?.let { !it.arrived } == true ||
        model.transitGuidance?.let { it.phase != TransitGuidance.Phase.COMPLETE } == true
    val autoPip = activeGuidance && s.navigationPictureInPicture
    LaunchedEffect(autoPip, s.widePip) { activity.offerPip(autoPip, !s.widePip) }
    LaunchedEffect(screenOn, inPip) { activity.keepScreenOn(screenOn && !inPip) }
    LaunchedEffect(s.wazeOn, s.wazeOnMap, s.wazeHeatmap, s.liveTrafficProvider) {
        // Waze Live Jams needs the same hidden page as the road alerts.
        if (!s.wazeOn && s.liveTrafficProvider != app.kite.core.TrafficProvider.WAZE_JAMS) WazeWeb.shutDown()
        kiteMap.refreshWaze()
    }

    LaunchedEffect(s.showBrowsingSpeedCameras, s.mapPlateCameras, kiteMap) {
        model.map?.let { map ->
            if (s.showBrowsingSpeedCameras || s.mapPlateCameras) kiteMap.loadCameras(map)
            if (s.showBrowsingSpeedCameras) kiteMap.loadWazeCameras(map)
        }
    }

    val ready = s.welcomed && !s.needsWazeChoice
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        LocationService.refreshPermission()
        if (r[Manifest.permission.ACCESS_FINE_LOCATION] == false && r[Manifest.permission.ACCESS_COARSE_LOCATION] == false) LocationService.denied = true
    }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        LocationService.refreshPermission()
        if (!LocationService.authorized) {
            val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
            perms.launch(list.toTypedArray())
        }
    }

    val activeProfileRoute = model.mapNavigator?.route
    LaunchedEffect(activeProfileRoute?.id, s.preloadRouteProfile) {
        if (s.preloadRouteProfile && activeProfileRoute != null) {
            delay(6500)
            model.routeProfiles.load(activeProfileRoute)
        }
    }
    LaunchedEffect(model.profileProbe, model.stationEntrance) { kiteMap.refreshProfileProbe() }
    LaunchedEffect(model.selected?.id, Connectivity.online) { model.probeIndoor(model.selected) }
    LaunchedEffect(model.indoorView) {
        kiteMap.refreshIndoor()
        kiteMap.refreshPosition()
    }
    LaunchedEffect(model.streetViewFrame) { kiteMap.refreshStreetView() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panorama = model.streetView
        val targetMapPane = if (panorama == null) maxHeight else maxHeight * when {
            model.streetViewPlace != null -> 0.62f
            model.streetViewMapExpanded -> 0.56f
            else -> 0.34f
        }
        val mapPane by androidx.compose.animation.core.animateDpAsState(
            targetValue = targetMapPane,
            animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.88f, stiffness = 420f),
            label = "streetViewMapPane",
        )
        val useMapMarker = !inPip && (model.stopSearch != null || model.placingStop || model.placingEndpoint != null ||
            model.transitGuidance?.overviewing == true)
        SideEffect {
            model.mapWidthDp = maxWidth.value
            model.mapHeightDp = mapPane.value
            model.glide.compactViewport = inPip
            model.glide.useMapMarker = useMapMarker
        }
        val nav = model.nav
        val reducedMotion = s.reducedMotion
        val stage: ScreenStage = when {
            inPip -> ScreenStage.Pip
            model.controlsEditorMode != null -> ScreenStage.ControlsEditor(requireNotNull(model.controlsEditorMode))
            model.offlineSelecting -> ScreenStage.OfflineSelect
            panorama != null -> ScreenStage.StreetView(panorama)
            model.flyover != null -> ScreenStage.Flyover(requireNotNull(model.flyover))
            model.indoorView != null -> ScreenStage.Indoor(requireNotNull(model.indoorView))
            model.profileRoute != null -> ScreenStage.Profile(requireNotNull(model.profileRoute))
            model.placingEndpoint != null -> ScreenStage.EndpointPin
            model.placingStop -> ScreenStage.StopPin
            model.stopSearch != null -> ScreenStage.StopSearch
            model.transitGuidance != null -> ScreenStage.TransitNav(requireNotNull(model.transitGuidance))
            nav != null -> ScreenStage.DrivingNav(nav)
            model.cruise != null -> ScreenStage.CruiseStage(requireNotNull(model.cruise))
            model.directions != null -> ScreenStage.Directions
            model.departurePreview != null -> ScreenStage.Departure(requireNotNull(model.departurePreview))
            else -> when (model.tab) {
                AppTab.MAP -> ScreenStage.Browse
                AppTab.SAVED -> ScreenStage.Saved
                AppTab.PLANNING -> ScreenStage.Planning
                AppTab.SETTINGS -> ScreenStage.Settings
            }
        }
        LaunchedEffect(stage.key) {
            KiteDebugRecorder.record("UI", "stage_changed", "${stage.key} · palette=${s.interfacePalette.name}")
        }
        val mapOccluded = stage.isOpaquePage && !inPip
        LaunchedEffect(mapOccluded) {
            kiteMap.setOccluded(mapOccluded)
        }
        val frameRate = s.mapFrameRate
        val cruise = model.cruise != null
        AndroidView(
            modifier = Modifier.align(Alignment.BottomCenter).height(mapPane).fillMaxWidth(),
            factory = { c -> KiteMapSurface(c, lifecycle, kiteMap, scenery, model) },
            onReset = null,
            onRelease = { it.dispose() },
            update = { it.show(usableStandardToken, standardReady, look, frameRate, cruise, mapOccluded) },
        )
        // Smooth 220ms startup crossfade veil matching map land color so Mapbox SurfaceView never flashes black on cold boot.
        var startupVeilTimedOut by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(650L)
            startupVeilTimedOut = true
        }
        val showStartupVeil = usableStandardToken != null && !standardReady && !startupVeilTimedOut
        val startupVeilColor = remember(chosenMapPalette, dark) {
            runCatching { Color(android.graphics.Color.parseColor(chosenMapPalette[MapColor.LAND])) }
                .getOrElse { if (dark) Color(0xFF141820) else Color(0xFFF2F3F5) }
        }
        AnimatedVisibility(
            visible = showStartupVeil,
            exit = fadeOut(tween(if (reducedMotion) 0 else 220, easing = FastOutSlowInEasing)),
            modifier = Modifier.align(Alignment.BottomCenter).height(mapPane).fillMaxWidth(),
        ) {
            Box(Modifier.fillMaxSize().background(startupVeilColor))
        }
        val mapShade = animateFloatAsState(
            if (tunnelMap && (satellite || !standardReady && showingMapbox)) 0.48f else 0f,
            tween(if (s.reducedMotion) 0 else 170), label = "Tunnel map shading",
        )
        Box(Modifier.align(Alignment.BottomCenter).height(mapPane).fillMaxWidth().drawBehind {
            if (mapShade.value > 0f) drawRect(Color(0xFF080F1D), alpha = mapShade.value)
        })
        androidx.activity.compose.BackHandler(enabled = stage is ScreenStage.Saved || stage is ScreenStage.Planning || stage is ScreenStage.Settings) {
            if (stage is ScreenStage.Settings) {
                model.reloadRoutes()
                model.resetSettingsRoot()
            }
            model.tab = AppTab.MAP
        }
        CompositionLocalProvider(
            LocalMapboxAttribution provides if (standardReady) scenery::openAttribution else null,
        ) {
            // Keep an opaque ground layer behind Saved/Settings so switching between them never flashes the map.
            val opaqueTabAlpha by animateFloatAsState(
                if (stage.isOpaquePage) 1f else 0f,
                tween(if (reducedMotion) 0 else 190, easing = FastOutSlowInEasing),
                label = "opaqueTabBackdrop",
            )
            val tabBackdropColor = interfaceGround
            if (opaqueTabAlpha > 0.005f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(tabBackdropColor, alpha = opaqueTabAlpha) },
                )
            }
            AnimatedContent(
                targetState = stage,
                contentKey = { it.key },
                transitionSpec = {
                    val instant = reducedMotion || initialState is ScreenStage.Pip || targetState is ScreenStage.Pip
                    val expressive = s.interfacePalette == InterfacePalette.EXPRESSIVE
                    val silky = if (expressive) CubicBezierEasing(0.18f, 0.96f, 0.28f, 1f) else CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
                    if (instant) {
                        (EnterTransition.None togetherWith ExitTransition.None).using(sizeTransform = null)
                    } else if (initialState.isDockTab && targetState.isDockTab) {
                        when {
                            initialState.isOpaquePage && targetState.isOpaquePage -> {
                                val forward = targetState.tabOrder >= initialState.tabOrder
                                val enterMs = if (expressive) 185 else 220
                                val exitMs = if (expressive) 115 else 150
                                val enter = fadeIn(tween(enterMs, easing = silky)) +
                                    slideInHorizontally(tween(enterMs + 15, easing = silky)) {
                                        if (forward) it / 16 else -it / 16
                                    } + (if (expressive) scaleIn(tween(enterMs, easing = silky), initialScale = 0.985f) else EnterTransition.None)
                                val exit = fadeOut(tween(exitMs, easing = FastOutSlowInEasing)) +
                                    slideOutHorizontally(tween(exitMs + 25, easing = silky)) {
                                        if (forward) -it / 22 else it / 22
                                    }
                                (enter togetherWith exit).using(sizeTransform = null)
                            }
                            targetState.isOpaquePage -> {
                                val enterMs = if (expressive) 180 else 210
                                val enter = fadeIn(tween(enterMs, easing = silky)) +
                                    slideInVertically(tween(enterMs + 15, easing = silky)) { it / 20 } +
                                    (if (expressive) scaleIn(tween(enterMs, easing = silky), initialScale = 0.98f) else EnterTransition.None)
                                val exit = fadeOut(tween(if (expressive) 110 else 140, easing = FastOutSlowInEasing))
                                (enter togetherWith exit).using(sizeTransform = null)
                            }
                            else -> {
                                val enter = fadeIn(tween(if (expressive) 170 else 210, easing = silky))
                                val exit = fadeOut(tween(if (expressive) 125 else 160, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(if (expressive) 150 else 190, easing = silky)) { it / 20 }
                                (enter togetherWith exit).using(sizeTransform = null)
                            }
                        }
                    } else {
                        val enter = fadeIn(tween(if (expressive) 175 else 210, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(if (expressive) 175 else 210, easing = FastOutSlowInEasing)) { it / 28 }
                        val exit = fadeOut(tween(if (expressive) 115 else 140, easing = FastOutSlowInEasing))
                        (enter togetherWith exit).using(sizeTransform = null)
                    }
                },
                label = "main stage",
            ) { current ->
                when (current) {
                    ScreenStage.Pip -> NavigationPictureInPicture(model, showingMapbox)
                    is ScreenStage.ControlsEditor -> MapControlsEditorScreen(current.initialMode) { model.controlsEditorMode = null }
                    ScreenStage.OfflineSelect -> OfflineViewportPicker(model) { x, y -> scenery.pointAt(x, y) ?: kiteMap.pointAt(x, y) }
                    is ScreenStage.StreetView -> StreetViewScreen(model, current.panorama, mapPane, showingMapbox)
                    is ScreenStage.Flyover -> FlyoverOverlay(model, scenery)
                    is ScreenStage.Indoor -> IndoorFloorOverlay(model, current.view)
                    is ScreenStage.Profile -> RouteProfileOverlay(model, current.route)
                    ScreenStage.EndpointPin -> EndpointPinOverlay(model, showingMapbox) { scenery.centerPoint() ?: kiteMap.centerPoint() }
                    ScreenStage.StopPin -> StopPinOverlay(model, showingMapbox) { scenery.centerPoint() ?: kiteMap.centerPoint() }
                    ScreenStage.StopSearch -> StopMapOverlay(model, showingMapbox)
                    is ScreenStage.TransitNav -> TransitNavigationOverlay(model, current.guidance, showingMapbox)
                    is ScreenStage.DrivingNav -> NavigationOverlay(model, current.nav, showingMapbox)
                    is ScreenStage.CruiseStage -> CruiseOverlay(model, current.cruise, showingMapbox)
                    ScreenStage.Directions -> if (!(model.outingSheetOpen && AssistantSettings.session != null)) {
                        // Retain the planner's scroll, route and sheet animation while a child owns the map.
                        val covered = model.transitStopInfo != null || model.transitDetail != null
                        androidx.compose.ui.layout.Layout(content = { Box { DirectionsOverlay(model, showingMapbox) } }) { children, constraints ->
                            val page = if (covered) null else children.single().measure(constraints)
                            layout(page?.width ?: constraints.minWidth, page?.height ?: constraints.minHeight) {
                                page?.place(0, 0)
                            }
                        }
                    }
                    is ScreenStage.Departure -> if (model.transitStopInfo == null && model.transitDetail == null) app.kite.ui.DeparturePreview(model, current.trip, showingMapbox)
                    ScreenStage.Browse -> if (!(model.outingSheetOpen && AssistantSettings.session != null)) BrowseOverlay(model, showingMapbox)
                    ScreenStage.Saved -> SavedPage(model)
                    ScreenStage.Planning -> PlanningPage(model)
                    ScreenStage.Settings -> SettingsPage(model)
                }
            }
        }
        val outingSession = AssistantSettings.session
        val outingVisible = model.outingSheetOpen && !inPip && outingSession != null
        val showDock = !inPip && !outingVisible && (
            stage is ScreenStage.Saved ||
                stage is ScreenStage.Planning ||
                stage is ScreenStage.Settings ||
                (stage is ScreenStage.Browse && model.selected == null && !model.searching && model.results.isEmpty() &&
                    !model.browseSearchOpen && !model.showLayers && !model.nearbyDeparturesOpen &&
                    model.transitStopInfo == null && model.transitDetail == null)
            )
        AnimatedVisibility(
            visible = showDock,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180, easing = FastOutSlowInEasing)) + slideInVertically(tween(200)) { it / 2 },
            exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(130)) + slideOutVertically(tween(150)) { it / 2 },
        ) {
            KiteDock(model)
        }
        AnimatedVisibility(
            visible = !inPip && panorama == null && model.measurement != null && !model.placingStop && model.stopSearch == null && model.placingEndpoint == null && model.tab == AppTab.MAP,
            modifier = Modifier.align(Alignment.CenterStart),
            enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180)) + slideInHorizontally(tween(200, easing = FastOutSlowInEasing)) { -it / 2 },
            exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(130)) + slideOutHorizontally(tween(150)) { -it / 2 },
        ) {
            DistanceMeasure(model)
        }
        val activeNavPlace = if (!inPip && nav != null && !nav.arrived && model.stopSearch == null && !model.addingStop && !model.placingStop) model.navigationPlace else null
        AnimatedContent(
            targetState = activeNavPlace,
            modifier = Modifier.align(Alignment.BottomCenter),
            contentKey = { it?.id },
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                else (fadeIn(tween(180)) + slideInVertically(tween(200, easing = FastOutSlowInEasing)) { it / 2 }) togetherWith
                    (fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 2 })
            },
            label = "nav place card",
        ) { place -> place?.let { NavigationPlaceCard(model, it) } }

        val showMapHud = !inPip && model.tab == AppTab.MAP && panorama == null && model.indoorView == null && model.controlsEditorMode == null
        AnimatedVisibility(
            visible = showMapHud && s.mapSmoothnessMeter,
            modifier = Modifier.align(Alignment.TopEnd)
                .padding(end = 14.dp, top = if (model.isGuiding || model.directions != null) 210.dp else 108.dp),
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
        ) { MapSmoothnessMeter(lifecycle, Modifier) }

        AnimatedVisibility(
            visible = !inPip && s.debugHudOverlay,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 12.dp, top = 62.dp),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(110)),
        ) { DebugCaptureHud(model) }

        LaunchedEffect(s.rainRadar) {
            if (s.rainRadar) RadarState.forecastRequested = true
        }

        val activeReplay = if (showMapHud) model.routeReplay else null
        AnimatedContent(
            targetState = activeReplay,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
            contentKey = { it != null },
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                else (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.94f)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.94f))
            },
            label = "route replay",
        ) { replay -> replay?.let { RouteReplayBanner(it, { model.stopRouteReplay() }, Modifier) } }

        val stopVisible = !inPip && model.tab == AppTab.MAP && panorama == null && model.indoorView == null &&
            model.profileRoute == null && model.stopSearch == null && !model.addingStop && !model.placingStop
        val transitSheetHeight = maxHeight
        val stop = if (stopVisible) model.transitStopInfo else null
        androidx.activity.compose.BackHandler(enabled = stop != null) { model.backFromTransitStop() }
        if (stop != null || model.transitDetail != null) {
            val pages = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            val boards = remember { mutableMapOf<String, Transitous.Board>() }
            val depth = model.transitDepth
            val key = if (stop != null) "stop:$depth:${stop.id}" else "route:$depth"
            // Dispose popped pages, keeping only ancestors for Back. The same stop
            // may occur on both sides of a transfer, hence the depth in its key.
            DisposableEffect(key) {
                val wasStop = stop != null
                onDispose {
                    if (model.transitDepth < depth || (wasStop && model.transitDepth == depth)) {
                        pages.removeState(key)
                        boards.keys.removeAll { it.startsWith("$key|") }
                    }
                }
            }
            pages.SaveableStateProvider(key) {
                val entrance = remember { androidx.compose.animation.core.Animatable(if (reducedMotion) 1f else 0f) }
                LaunchedEffect(Unit) { entrance.animateTo(1f, tween(if (reducedMotion) 0 else 155, easing = FastOutSlowInEasing)) }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer {
                    alpha = entrance.value
                    translationY = (1f - entrance.value) * 22.dp.toPx()
                }) {
                    if (stop != null) {
                        TransitStopSheet(model, stop, transitSheetHeight, aboveDock = false,
                            coverUnderlyingSheet = model.directions != null || model.isGuiding ||
                                model.transitDetail != null || model.departurePreview != null,
                            boardCache = boards, pageKey = key)
                    } else if (stopVisible) TransitDetailOverlay(model, transitSheetHeight, showingMapbox)
                }
            }
        }

        val nearbyOpen = stopVisible && model.nearbyDeparturesOpen
        androidx.activity.compose.BackHandler(enabled = nearbyOpen) { model.nearbyDeparturesOpen = false }
        AnimatedVisibility(
            visible = nearbyOpen, modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reducedMotion) EnterTransition.None else slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(180)),
            exit = if (reducedMotion) ExitTransition.None else slideOutVertically(tween(160)) { it / 2 } + fadeOut(tween(140)),
        ) { NearbyDepartures(model, transitSheetHeight) { model.nearbyDeparturesOpen = false } }

        if (model.activeObehyLineShape.isNotEmpty() && showMapHud && !model.isGuiding && stop == null && model.transitDetail == null) {
            Surface(
                onClick = { model.clearActiveObehyLine() },
                shape = androidx.compose.foundation.shape.CircleShape,
                color = interfaceSheet.copy(alpha = 0.96f),
                border = androidx.compose.foundation.BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.35f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = if (showDock) 74.dp else 18.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Close, null, tint = interfaceAccentText, modifier = Modifier.size(17.dp))
                    Text(
                        kt("Close line map", "Zavřít trasu linky"),
                        color = primaryText,
                        fontSize = KType.footnote,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        val vehicle = model.transitVehicleInfo?.takeIf { !inPip && it.tripId == model.mapTransitTrip?.id && model.stopSearch == null }
        AnimatedContent(vehicle, modifier = Modifier.align(Alignment.Center), contentKey = { it?.let { v -> "${v.tripId}:${v.line}" } },
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                else (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.94f)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.94f))
            },
            label = "vehicle card") { v -> v?.let { TransitVehicleCard(it, model::closeTransitVehicle, Modifier) } }

        val wazeSheetOpen = model.selected != null || model.results.isNotEmpty() || model.directions != null
        val info = model.wazeInfo?.takeIf {
            !inPip && panorama == null && nav == null && model.tab == AppTab.MAP &&
                !wazeSheetOpen && model.stopSearch == null && !model.addingStop && !model.placingStop
        }
        val wazeModifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 86.dp)
        AnimatedContent(info, modifier = wazeModifier, contentKey = { it?.id },
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                else fadeIn(tween(120)) togetherWith fadeOut(tween(90))
            },
            label = "road report") { alert -> alert?.let { WazeInfoToast(model, it, Modifier.fillMaxWidth()) } }

        if (model.outingSheetOpen && !inPip) {
            AssistantSettings.session?.let { session ->
                AssistantOutingSheet(
                    model = model,
                    session = session,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        if (model.voiceAssistantOpen && !inPip) {
            val voiceModifier = if (model.voiceAssistantCompact) {
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = when {
                        panorama != null -> 64.dp
                        nav != null -> 128.dp
                        else -> 112.dp
                    }, end = 12.dp)
            } else {
                Modifier.align(Alignment.BottomCenter)
            }
            VoiceAssistantOverlay(
                model = model,
                onClose = {
                    model.voiceAssistantOpen = false
                    model.voiceAssistantCompact = false
                },
                modifier = voiceModifier,
            )
        }

        val cam = model.liveCam?.takeIf { !inPip && panorama == null && nav == null && model.tab == AppTab.MAP }
        AnimatedContent(cam, modifier = Modifier.align(Alignment.TopCenter), contentKey = { it?.id },
            transitionSpec = {
                if (reducedMotion) (EnterTransition.None togetherWith ExitTransition.None)
                else (fadeIn(tween(200)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { -it / 5 } + scaleIn(tween(200), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(140)) + slideOutVertically(tween(150)) { -it / 6 })
            },
            label = "live cam card") { activeCam -> activeCam?.let { LiveCamCard(model, it) } }
    }

    if (inPip) return

    RouteDownloadConfirmation()
    model.surveillanceInfo?.let { cam ->
        val details = listOfNotNull(cam.operatorName?.let { "Operator: $it" }, cam.manufacturer?.let { "Manufacturer: $it" },
            cam.surveillance?.let { "Watches: $it" }, cam.mount?.let { "Mount: $it" }, cam.direction?.let { "Direction: $it" }).joinToString("\n")
        AlertDialog(onDismissRequest = { model.surveillanceInfo = null },
            confirmButton = { TextButton({ model.surveillanceInfo = null }) { Text("OK") } },
            title = { Text(if (cam.isALPR) "Plate reader" else "Surveillance camera") },
            text = { Text(details.ifEmpty { "Details not mapped in OpenStreetMap." }) })
    }
    MapLayersOverlay(model, kiteMap, scenery)
    if (model.addingStop) StopPicker(model)
    if (!inPip) model.transitTapChoice?.let { (stop, vehicle) ->
        val dismiss = { model.transitTapChoice = null }
        TransitTapSheet(stop, vehicle, dismiss,
            onStop = { dismiss(); model.showTransitStop(stop) },
            onVehicle = { dismiss(); model.selectLiveTransitVehicle(vehicle.id) })
    }
    if (!inPip) model.obehyScreen?.let { screen ->
        ObehyDetailSheets(model, screen) {
            model.obehyScreen = null
            if (model.selectedLiveVehicle != null) model.clearActiveObehyLine()
            model.selectedLiveVehicle = null
        }
    }
    if (model.pickingOrigin || model.pickingDestination) EndpointPicker(model, model.pickingDestination)
    model.picking?.let { PlacePicker(model, it) }
    model.shortcutDraft?.let { ShortcutNameDialog(model, it) }
    if (!s.welcomed || s.needsWazeChoice) {
        if (s.welcomed) WazeIntroScreen() else WelcomeScreen()
    }
    if (DemoScript.step == "icons") DemoIcons()
}

private sealed interface ScreenStage {
    val key: String
    val isDockTab: Boolean get() = false
    val isOpaquePage: Boolean get() = false
    val tabOrder: Int get() = 0

    data object Pip : ScreenStage { override val key = "pip" }
    data class ControlsEditor(val initialMode: MapControlMode) : ScreenStage { override val key = "controlsEditor" }
    data object OfflineSelect : ScreenStage { override val key = "offline" }
    data class StreetView(val panorama: StreetViewRequest) : ScreenStage { override val key = "streetView" }
    data class Flyover(val state: AppModel.FlyoverState) : ScreenStage { override val key = "flyover" }
    data class Indoor(val view: AppModel.IndoorView) : ScreenStage { override val key = "indoor" }
    data class Profile(val route: app.kite.core.Route) : ScreenStage { override val key = "profile" }
    data object EndpointPin : ScreenStage { override val key = "endpointPin" }
    data object StopPin : ScreenStage { override val key = "stopPin" }
    data object StopSearch : ScreenStage { override val key = "stopSearch" }
    data class TransitNav(val guidance: TransitGuidance) : ScreenStage { override val key = "transitNav" }
    data class DrivingNav(val nav: Navigator) : ScreenStage { override val key = "drivingNav" }
    data class CruiseStage(val cruise: Cruise) : ScreenStage { override val key = "cruise" }
    data object Directions : ScreenStage { override val key = "directions" }
    data class Departure(val trip: app.kite.core.TransitTrip) : ScreenStage { override val key = "departure" }
    data object Browse : ScreenStage { override val key = "browse"; override val isDockTab = true; override val tabOrder = 0 }
    data object Saved : ScreenStage { override val key = "saved"; override val isDockTab = true; override val isOpaquePage = true; override val tabOrder = 1 }
    data object Planning : ScreenStage { override val key = "planning"; override val isDockTab = true; override val isOpaquePage = true; override val tabOrder = 2 }
    data object Settings : ScreenStage { override val key = "settings"; override val isDockTab = true; override val isOpaquePage = true; override val tabOrder = 3 }
}

@Composable
private fun MapLayersOverlay(model: AppModel, kiteMap: KiteMap, scenery: MapboxScenery) {
    val reduced = AppSettings.reducedMotion
    val open = model.showLayers
    val scope = rememberCoroutineScope()
    fun close() {
        if (!model.showLayers) return
        model.showLayers = false
        kiteMap.queueViewportRefresh(delayMillis = 250)
        scope.launch { delay(260); scenery.refreshLamps() }
    }
    androidx.activity.compose.BackHandler(enabled = open, onBack = ::close)
    AnimatedVisibility(visible = open, enter = EnterTransition.None, exit = ExitTransition.None) {
        val sections = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(open) {
            if (open && (sections.firstVisibleItemIndex != 0 || sections.firstVisibleItemScrollOffset != 0)) sections.scrollToItem(0)
        }
        val progress = transition.animateFloat(transitionSpec = {
            tween(if (reduced) 0 else if (targetState == EnterExitState.Visible) 190 else 135, easing = FastOutSlowInEasing)
        }, label = "Layers offset") { if (it == EnterExitState.Visible) 1f else 0f }
        Box(Modifier.fillMaxSize()) {
            val dismiss = if (open) Modifier.clickable(interactionSource = null, indication = null, onClick = ::close) else Modifier
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 0.36f * progress.value) }.then(dismiss))
            LayersSheet(sections, model.wazeLiveCount, acceptsInput = open, panelModifier = Modifier.graphicsLayer {
                translationY = (1f - progress.value) * size.height
            }, close = ::close)
        }
    }
}

internal inline fun <T> optionalData(tag: String, block: () -> T): T? = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (error: Exception) {
    android.util.Log.w("Kite$tag", "Optional data unavailable", error)
    null
}
