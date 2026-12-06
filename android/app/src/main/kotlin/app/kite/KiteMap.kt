package app.kite

import android.content.Context
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.util.Log
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.maplibre.android.MapLibre
import org.maplibre.android.WellKnownTileServer
import app.kite.core.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.*
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.*

internal object RouteTrim {
    fun mercatorCumulative(points: List<LatLng>): DoubleArray {
        if (points.isEmpty()) return DoubleArray(0)
        val out = DoubleArray(points.size)
        var prevX = points[0].lng
        var prevY = mercY(points[0].lat)
        for (i in 1 until points.size) {
            val x = points[i].lng
            val y = mercY(points[i].lat)
            out[i] = out[i - 1] + hypot(x - prevX, y - prevY)
            prevX = x
            prevY = y
        }
        return out
    }

    private fun mercY(lat: Double): Double =
        ln(tan(PI / 4.0 + lat.coerceIn(-85.0, 85.0) * PI / 360.0)) * 180.0 / PI

    fun trimFraction(
        alongMeters: Double,
        sliceStartMeters: Double,
        sliceGeodesicCum: DoubleArray,
        sliceMercatorCum: DoubleArray,
    ): Double {
        if (sliceGeodesicCum.size < 2 || sliceMercatorCum.size != sliceGeodesicCum.size) return 0.0
        val totalMerc = sliceMercatorCum.last()
        val totalGeo = sliceGeodesicCum.last()
        if (totalMerc <= 1e-9 || totalGeo <= 0.1 || alongMeters <= sliceStartMeters) return 0.0
        val target = (alongMeters - sliceStartMeters).coerceIn(0.0, totalGeo)
        var lo = 0
        var hi = sliceGeodesicCum.lastIndex
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (sliceGeodesicCum[mid] <= target) lo = mid else hi = mid
        }
        val segGeo = sliceGeodesicCum[hi] - sliceGeodesicCum[lo]
        val frac = if (segGeo > 1e-6) ((target - sliceGeodesicCum[lo]) / segGeo).coerceIn(0.0, 1.0) else 0.0
        val merc = sliceMercatorCum[lo] + (sliceMercatorCum[hi] - sliceMercatorCum[lo]) * frac
        return (merc / totalMerc).coerceIn(0.0, 0.9995)
    }
}

/**
 * The full-screen map: OpenFreeMap Liberty painted in Kite's colors, plus Kite's own layers
 * (result pins, routes with traffic, the navigation puck, live traffic, satellite). The same
 * layers, in the same order, as the iPhone app's map.
 */
class KiteMap(private val model: AppModel, private val context: Context) {
    companion object {
        const val INDOOR = "kite-indoor"
        const val PROFILE_PROBE = "kite-profile-probe"
        const val STREET_VIEW = "kite-street-view"
        const val SV_COVERAGE = "kite-sv-coverage"
        const val SV_COVERAGE_URL = "https://mts1.google.com/vt?lyrs=svv&style=40,18&x={x}&y={y}&z={z}"
        const val CURRENT_POSITION = "kite-location"
        internal const val POSITION_OPACITY = """["case",["==",["get","cached"],true],0.58,1.0]"""
        const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
        /** How see-through cameras and reports off your route are while driving. */
        const val OFF_ROUTE_OPACITY = 0.3
        /** Reports that always keep their own icon, never joining a numbered bubble. */
        val NEVER_GROUPED = setOf(WazeAlert.Kind.POLICE, WazeAlert.Kind.ACCIDENT)
        const val STOP_SELECTED = "kite-stop-selected"
        const val SEARCH_SELECTED = "kite-search-selected"
        const val GOOGLE_DOTS = "kite-google-dots"
        fun ambientDotMinZoom(density: MapPoiDensity = AppSettings.mapPoiDensity) = density.dotMinZoom
        fun ambientDotMaxZoom(density: MapPoiDensity = AppSettings.mapPoiDensity) = density.dotMaxZoom
        fun ambientDotFade(density: MapPoiDensity = AppSettings.mapPoiDensity): String {
            val min = density.dotMinZoom
            val peak = min + 0.35
            val reviewedOut = (density.reviewedZoom + 0.15).coerceAtLeast(peak + 0.2)
            val max = density.dotMaxZoom.coerceAtLeast(reviewedOut + 0.25)
            return """["interpolate",["linear"],["zoom"],$min,0,$peak,["case",["==",["get","reviewed"],true],0.72,0.42],$reviewedOut,["case",["==",["get","reviewed"],true],0,0.46],$max,0]"""
        }
        fun ambientMarkerZoom(reviewed: Boolean, density: MapPoiDensity = AppSettings.mapPoiDensity) =
            if (reviewed) density.reviewedZoom else density.unreviewedZoom
        fun ambientLabel(reviewed: Boolean, density: MapPoiDensity = AppSettings.mapPoiDensity): String {
            val z = (if (reviewed) density.reviewedZoom else density.unreviewedZoom) + 0.45
            return """["step",["zoom"],"",$z,["get","name"]]"""
        }
        fun ambientIconSize(scale: Double) =
            """["interpolate",["linear"],["zoom"],13,${scale * 0.70},15,${scale * 0.84},17.5,${scale * 0.98}]"""
        const val GOOGLE_UNREVIEWED = "kite-google-unreviewed"
        const val TRANSIT_STOPS = "kite-transit-stops"
        internal fun routeFillWidth(): String =
            """["interpolate",["exponential",1.45],["zoom"],6,4.2,11,6.8,14,9.0,16,11.5,18,15.0,20,19.5]"""
        internal fun routeEdgeWidth(): String =
            """["interpolate",["exponential",1.45],["zoom"],6,6.8,11,10.5,14,13.8,16,17.2,18,22.0,20,28.0]"""
        internal const val CONGESTION_PAINT =
            """["match",["get","level"],1,"#FFAB32",2,"#EF4444",3,"#C51F36","rgba(0,0,0,0)"]"""
        internal fun transitPaint(dark: Boolean) = """["to-color",["get","color${if (dark) "Night" else ""}"]]"""
        internal const val ARROW_SCALE = """["coalesce",["get","scale"],1]"""
        internal const val ARROW_WIDTH = """["coalesce",["get","width"],10]"""
        internal const val ARROW_FILL = """["to-color",["coalesce",["get","fill"],"#FFFFFF"]]"""
        internal const val ARROW_EDGE = """["to-color",["coalesce",["get","edge"],"#0F766E"]]"""
        internal const val PUCK_SCALE = """["interpolate",["linear"],["zoom"],8,0.42,11,0.56,14,0.74,16,0.92,18,1.06]"""
        const val TRANSIT_STOPS_ZOOM = 12.5
        private const val STANDBY_STYLE_JSON = """{"version":8,"sources":{},"layers":[]}"""
        const val RIDE_STOPS = "kite-ride-stops"
        const val TRANSIT_STOP_RADIUS = """["case",["==",["get","selected"],true],10,["==",["get","endpoint"],true],5.5,3.2]"""
        const val TRANSIT_STOP_STROKE = """["case",["==",["get","selected"],true],3.5,["==",["get","endpoint"],true],2,1.5]"""
        const val TRANSIT_VEHICLES = "kite-transit-vehicles"
        private val STOCK_POI = listOf("poi_r1", "poi_r7", "poi_r20", "poi_transit", "airport")
        private fun c(hex: Long, a: Float = 1f) = Color.argb((a * 255).toInt(), ((hex shr 16) and 0xFF).toInt(), ((hex shr 8) and 0xFF).toInt(), (hex and 0xFF).toInt())
        internal const val TURN_ARROW_MIN_ZOOM = 14.0
        internal fun alternativePaint(regular: String) = """["case",["==",["get","comparing"],true],"#8A9DA9","$regular"]"""

        private fun hex(l: Long) = String.format("#%06X", l and 0xFFFFFF)
    }

    var scenery: MapboxScenery? = null
    private var standardVisible = false
    private fun visibleScenery() = scenery?.takeIf { standardVisible && it.ready }

    fun rendererShown(standard: Boolean) {
        standardVisible = standard
        classicMoving = false
        model.glide.mapTouched = false
        model.glide.markCameraVerified(false)
        if (model.mapNavigator != null) model.glide.replayPuck()
        applyNativeTrails()
        queueViewportRefresh()
        if (model.mapNavigator?.following == true) model.glide.restoreFollowingCamera()
        else model.restorePendingStartCamera()
    }

    private var syncingClassic = false
    private var lastClassicCamera = 0L

    private fun driveCamera(camera: CameraPosition, synchronize: Boolean) {
        val native = visibleScenery()
        if (synchronize) {
            map?.cancelTransitions()
            view?.removeCallbacks(verifyFollowingCamera)
            verifyingFollowing = false
            followingMisses = 0
            model.glide.markCameraVerified(false)
        }
        if (native == null) {
            syncFromScenery(camera, force = synchronize)
        } else {
            native.followCamera(camera, synchronize)
            val time = android.os.SystemClock.elapsedRealtime()
            if (synchronize || time - lastClassicCamera >= 8_000L) {
                lastClassicCamera = time
                syncFromScenery(camera, force = synchronize)
                queueViewportRefresh()
                if (dark) native.refreshLamps()
            }
        }
        noteVisibleHeading(camera.bearing)
        if (synchronize && !model.glide.flyingToArrow && followingCameraIsReady(native, camera)) model.glide.markCameraVerified(true)
        watchFollowingCamera()
    }

    private fun followingCameraIsReady(native: MapboxScenery?, expected: CameraPosition): Boolean {
        val actual = (if (native == null) map?.cameraPosition else native.cameraPosition()) ?: return false
        val center = actual.target ?: return false
        val target = expected.target ?: return false
        return NavGlide.isNearGuidanceCamera(center.kite(), target.kite(), actual.zoom, expected.zoom) &&
            arrowOnScreen(native, expected)
    }

    private var followingMisses = 0
    private var verifyingFollowing = false
    private val verifyFollowingCamera: Runnable = object : Runnable {
        override fun run() {
            verifyingFollowing = false
            val surface = view ?: return
            val expected = model.glide.followingCamera ?: return
            if (!model.glide.mapTouched && !model.glide.flyingToArrow) {
                val native = visibleScenery()
                if (followingCameraIsReady(native, expected)) {
                    model.glide.markCameraVerified(true)
                    followingMisses = 0
                } else if (surface.width > 0 && surface.height > 0) {
                    followingMisses++
                    if (followingMisses >= 2) {
                        model.glide.markCameraVerified(false)
                        if (model.glide.recoverWithCenteredViewport()) return
                        // Reclaim the active renderer even if there is no second fix yet.
                        map?.cancelTransitions()
                        native?.followCamera(expected, takeover = true)
                        syncFromScenery(expected, force = true)
                    }
                }
            }
            if (view === surface) watchFollowingCamera()
        }
    }

    private fun arrowOnScreen(native: MapboxScenery?, camera: CameraPosition): Boolean {
        if (native != null) return native.arrowOnScreen(camera)
        val surface = view ?: return false
        if (surface.width == 0 || surface.height == 0) return false
        val target = camera.target ?: return false
        val pixel = map?.projection?.toScreenLocation(target) ?: return false
        return NavGlide.matchesArrowPosition(pixel.x.toDouble(), pixel.y.toDouble(), surface.width, surface.height,
            camera.padding, 12.0 * surface.resources.displayMetrics.density)
    }

    fun watchFollowingCamera() {
        val surface = view ?: return
        if (verifyingFollowing || model.glide.flyingToArrow || model.glide.followingCamera == null) return
        val interval = if (followingMisses == 0 && model.glide.carOnScreen) 480L else 180L
        verifyingFollowing = surface.postDelayed(verifyFollowingCamera, interval)
    }

    val viewportMoving: Boolean
        get() = model.glide.mapTouched || if (standardVisible) scenery?.viewportMoving == true else classicMoving
    private data class TrailTileKey(val mode: OutdoorRouteTiles.Mode, val tile: OutdoorRouteTiles.Tile)
    private data class CachedTrailTile(val features: List<Feature>, val expiresAt: Long)
    private data class VisibleTrailTiles(val keys: List<TrailTileKey>, val data: FeatureCollection, val json: String)
    private val trailCache = LinkedHashMap<TrailTileKey, CachedTrailTile>(32, 0.75f, true)
    private val trailFailures = mutableMapOf<TrailTileKey, Long>()
    private var trailRequest = emptyList<TrailTileKey>()
    private var trailRequestJob: Job? = null
    private val visibleTrailTiles = mutableMapOf<OutdoorRouteTiles.Mode, VisibleTrailTiles>()
    private val classicTrailData = mutableMapOf<OutdoorRouteTiles.Mode, FeatureCollection>()

    private fun loadNativeTrails(m: MapLibreMap) {
        val camera = model.visibleCamera?.invoke() ?: m.cameraPosition
        val surface = view ?: return
        val center = camera.target?.kite()
        val native = visibleScenery()
        val modes = OutdoorRouteTiles.Mode.entries.filter { it.enabled }
        val tiles = if (center != null && modes.isNotEmpty() && !AppSettings.satellite &&
            model.indoorView == null && model.tab == AppTab.MAP && camera.zoom >= OutdoorRouteTiles.MIN_ZOOM
        ) {
            val corners = native?.viewportCorners() ?: if (surface.width > 0 && surface.height > 0) {
                val width = surface.width.toFloat()
                val height = surface.height.toFloat()
                listOf(0f to 0f, width to 0f, width to height, 0f to height).mapNotNull { (x, y) -> pointAt(x, y) }
            } else emptyList()
            OutdoorRouteTiles.covering(center, corners)
        } else emptyList()
        val keys = modes.flatMap { mode -> tiles.map { TrailTileKey(mode, it) } }
        if (keys == trailRequest && trailRequestJob?.isActive == true) return
        trailRequest = keys
        trailRequestJob?.cancel()
        trailFailures.entries.removeAll { it.value <= now() }
        var changed = false
        for (mode in OutdoorRouteTiles.Mode.entries) {
            if (visibleTrailTiles[mode] == null) continue
            val modeKeys = keys.filter { it.mode == mode }
            // Only clear existing vector trails when zoomed out / disabled — NEVER tear them down
            // mid-pan while fetching new neighboring tiles (eliminates vector <-> raster flicker).
            if (!mode.enabled || modeKeys.isEmpty()) {
                visibleTrailTiles.remove(mode)
                changed = true
            }
        }
        if (changed) applyNativeTrails()
        if (keys.isEmpty() || keys.groupBy { it.mode }.values.all { visibleTrailTiles[it.first().mode]?.keys == it }) return
        val gate = Semaphore(6)
        trailRequestJob = scope.launch {
            val time = now()
            val found = coroutineScope {
                keys.map { key -> async {
                    val cached = trailCache[key]?.takeIf { it.expiresAt > time }
                    val result = if (cached != null) cached.features else if (key in trailFailures) null else gate.withPermit {
                        withContext(Dispatchers.IO) { OutdoorRouteTiles.fetch(key.mode, key.tile) }
                    }
                    key to result
                } }.awaitAll()
            }
            if (map !== m || trailRequest != keys) return@launch
            for ((key, features) in found) {
                if (features != null) trailCache[key] = CachedTrailTile(features, time + 900_000L)
                else trailFailures.putIfAbsent(key, time + 30_000L)
            }
            while (trailCache.size > 64) trailCache.remove(trailCache.keys.first())
            val ready = withContext(Dispatchers.Default) {
                found.groupBy { it.first.mode }.mapNotNull { (mode, rows) ->
                    val ok = rows.filter { it.second != null }
                    if (ok.isEmpty()) null else {
                        val data = FeatureCollection.fromFeatures(ok.flatMap { it.second.orEmpty() })
                        mode to VisibleTrailTiles(ok.map { it.first }, data, data.toJson())
                    }
                }
            }
            if (map !== m || trailRequest != keys) return@launch
            for ((mode, result) in ready) visibleTrailTiles[mode] = result
            if (ready.isNotEmpty()) applyNativeTrails()
        }
    }

    private fun applyNativeTrails() {
        val style = map?.style?.takeIf { styleReady }
        val native = scenery
        val allowed = !AppSettings.satellite && model.indoorView == null
        for (mode in OutdoorRouteTiles.Mode.entries) {
            val data = visibleTrailTiles[mode]?.takeIf { allowed && mode.enabled }
            native?.setNativeTrails(mode, data?.json)
            if (style == null || !style.isFullyLoaded || standardVisible) continue
            if (data != null && classicTrailData[mode] !== data.data) {
                style.getSourceAs<GeoJsonSource>(mode.source)?.let { source ->
                    source.setGeoJson(data.data)
                    classicTrailData[mode] = data.data
                }
            }
            visible(style, mode.source, data != null)
            visible(style, mode.labels, data != null)
            visible(style, mode.raster, mode.enabled && data == null)
        }
    }

    private var classicMoving = false
    private val viewportRefresh = Runnable {
        val m = map ?: return@Runnable
        if (viewportMoving || model.showLayers) return@Runnable
        loadNativeTrails(m)
        if (model.nav != null) {
            refreshStopSelection()
            loadCameras(m)
            loadWazeCameras(m)
            loadWaze(m)
            loadGooglePlaces(m)
            return@Runnable
        }
        loadCameras(m)
        loadWazeCameras(m)
        loadSurveillance(m)
        loadWaze(m)
        loadLiveCams(m)
        loadRail(m)
        loadGooglePlaces(m)
        loadOutdoor(m)
        if (railPublishPending) {
            railPublishPending = false
            if (model.settings.transitLines) setShape(m.style, "vela-rail", railFeatures)
        }
        render()
    }

    fun queueViewportRefresh(delayMillis: Long = 115) {
        val target = view ?: return
        target.removeCallbacks(viewportRefresh)
        target.postDelayed(viewportRefresh, delayMillis)
    }

    fun syncFromScenery(camera: CameraPosition, force: Boolean = false) {
        val m = map ?: return
        if (!force && m.cameraPosition == camera) return
        syncingClassic = true
        try {
            m.moveCamera(org.maplibre.android.camera.CameraUpdateFactory.newCameraPosition(camera))
        } finally { syncingClassic = false }
    }

    fun refreshProfileProbe() {
        val style = map?.style?.takeIf { styleReady }
        setShape(style, PROFILE_PROBE, listOfNotNull((model.profileProbe ?: model.stationEntrance)?.let { point(it, emptyMap()) }))
    }

    fun refreshIndoor() {
        val style = map?.style?.takeIf { styleReady }
        val view = model.indoorView
        for (id in listOf("building-3d", "kite-mapbox-buildings", "building-extrusion")) {
            style?.let { visible(it, id, view == null) }
        }
        val features = if (view == null) emptyList() else buildList {
            fun ring(points: List<LatLng>) = points.map { Point.fromLngLat(it.lng, it.lat) }
            fun polygon(points: List<LatLng>, holes: List<List<LatLng>>, kind: String, selected: Boolean) {
                add(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring(points)) + holes.map(::ring))).apply {
                    addStringProperty("role", "area")
                    addStringProperty("kind", kind)
                    addBooleanProperty("picked", selected)
                })
            }
            view.plan.building?.let { polygon(it, emptyList(), "footprint", false) }
            val floor = view.plan.features.filter { view.floor in it.floors }
            for (item in floor.sortedBy { when (it.kind) { "level" -> 0; "area", "corridor" -> 1; else -> 2 } }) {
                if (item.polygon) polygon(item.geometry, item.holes, item.kind, item == view.feature)
                else if (item.geometry.size > 1) add(polyline(item.geometry, mapOf("role" to "area", "kind" to item.kind)))
                val label = item.name ?: continue
                val icon = when (item.kind) {
                    "toilets" -> "osm-toilets"
                    "elevator" -> "indoor-elevator"
                    "stairs" -> "indoor-stairs"
                    else -> MapIcons.iconName(Place("indoor", label, item.center, "osm", category = item.category))
                }
                add(point(item.center, mapOf("role" to "label", "label" to label, "icon" to icon, "picked" to (item == view.feature))))
            }
        }
        setShape(style, INDOOR, features)
    }

    fun refreshStreetView() {
        val style = map?.style?.takeIf { styleReady }
        val frame = model.streetViewFrame
        val features = if (frame == null) emptyList() else buildList {
            val sweep = (-30..30 step 10).map { angle ->
                Geo.destination(frame.at, frame.heading + angle.toDouble(), 38.0)
            }
            val ring = (listOf(frame.at) + sweep + frame.at).map { Point.fromLngLat(it.lng, it.lat) }
            add(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
            add(point(frame.at, mapOf("role" to "position")))
        }
        setShape(style, STREET_VIEW, features)
    }

    fun pointAt(x: Float, y: Float): LatLng? = map?.projection?.fromScreenLocation(PointF(x, y))?.kite()
    fun centerPoint(): LatLng? = view?.let { pointAt(it.width / 2f, it.height / 2f) }

    fun sceneTap(point: LatLng, collapseResults: Boolean = true): Boolean =
        map?.let { tapped(it, point.ml(), collapseResults) } ?: false

    fun emptyBrowseTap(collapseResults: Boolean = true) {
        model.closeTransitStop()
        if (model.selected != null) model.closePlace(restoreViewport = false)
        else if (collapseResults && model.results.isNotEmpty()) model.detent = SheetDetent.PEEK
    }

    fun openLiveCamera(id: String?): Boolean {
        val cam = id?.let(LiveCamStore::cam) ?: return false
        model.liveCamRoute = emptyList()
        model.liveCam = cam
        return true
    }

    fun openSurveillanceCamera(id: String?): Boolean {
        val camera = id?.toLongOrNull()?.let(surveillance::get) ?: return false
        model.surveillanceInfo = camera
        return true
    }
    private var visibleWazeReports = emptyMap<String, WazeAlert>()
    val hasWazeMarkers: Boolean get() = visibleWazeReports.isNotEmpty()

    fun openWazeAlert(id: String?): Boolean {
        val alert = visibleWazeReports[id] ?: return false
        if (!AppSettings.showsMapReport(alert, model.nav != null)) return false
        model.closeTransitStop()
        model.wazeInfo = alert
        return true
    }

    fun scenePress(point: LatLng) { map?.let { pressed(it, point.ml()) } }

    fun refreshScenery() {
        routeContext = ""
        lastRoadNameKey = ""
        transitStopsKey = null
        vehicleKey = ""
        layerOptions = null
        policeHeatKey = null
        classicBadges.clear()
        lastMineRef = null
        lastRouteBadges = null
        lastResultsKey = ""; lastResultPinsKey = null; lastRouteKey = ""; lastRouteGeomKey = ""; lastArrowKey = ""; lastMineKey = ""; lastCameraKey = ""
        lastWazeKey = null; lastLiveKey = ""; lastSignalsKey = ""; lastHeadKey = ""; lastNextRoadKey = ""; lastPuckKey = ""
        shownStopPins = null
        shownResultSelections.clear()
        shownMeasurement = null
        renderedCityBoundary = false
        shownGooglePlaces = null
        shownTransitStops = null
        map?.let { loadGooglePlaces(it) }
        setShape(map?.style?.takeIf { styleReady }, "vela-rail", railFeatures)
        refreshStreetView()
        refreshProfileProbe()
        refreshIndoor()
        render()
    }

    fun openSearchResult(id: String?): Boolean {
        if (openResultCluster(id, stopResults = false)) return true
        val place = model.visibleResults.firstOrNull { it.id == id } ?: return false
        model.select(place)
        return true
    }

    fun selectStopSearchPin(id: String?) {
        if (id != null && !openResultCluster(id, stopResults = true)) model.selectStopPin(id)
    }

    private fun openResultCluster(id: String?, stopResults: Boolean): Boolean {
        val clusters = if (stopResults) stopPinClusters else browsePinClusters
        val points = clusters[id] ?: return false
        model.nav?.following = false
        val zoom = model.visibleCamera?.invoke()?.zoom ?: map?.cameraPosition?.zoom ?: 14.0
        model.expandResultGroup(points, ResultPinClusters.expansionZoom(points, zoom), stopResults)
        return true
    }

    fun googlePlace(id: String?): Place? = googlePlaces.firstOrNull { it.id == id }

    fun openGooglePlace(id: String?): Boolean {
        val place = googlePlaces.firstOrNull { it.id == id } ?: return false
        model.selectMapPlace(place)
        return true
    }

    var dark = true
        private set
    private var map: MapLibreMap? = null
    private var view: MapView? = null
    private val scope get() = model.scope
    private var styleReady = false
    private var mapPalette = MapPalette.default(true)
    private var selectedStyle: Basemap? = null
    private var loadingStyle: Basemap? = null
    var showingMapbox by mutableStateOf(false)
        private set
    private val overlayFont get() = arrayOf(if (showingMapbox) "Open Sans Bold" else "Noto Sans Bold")

    private data class Basemap(val url: String, val token: String? = null, val json: String? = null)
    private var movedToUser = false
    private var pinDroppedAt = 0L
    private val originalLabels = mutableMapOf<String, Triple<PropertyValue<*>, PropertyValue<*>, PropertyValue<*>>>()
    private var lastResultsKey = ""
    private data class ResultPinsKey(val places: List<Place>, val zoom: Int, val fuel: Boolean,
                                     val quotes: Map<String, FuelPrices.Quote>)
    private var lastResultPinsKey: ResultPinsKey? = null
    private var shownCityBoundaryId: String? = null
    private var renderedCityBoundary = false
    private var lastRouteKey = ""
    private var lastMineKey = ""
    private var lastPuckKey = ""
    private var lastHeadKey = ""
    private var lastNextRoadKey = ""
    private var lastRoadNameKey = ""
    private var styledDriving: Boolean? = null
    private var styledGuidance: Boolean? = null
    private var lastCameraKey = ""
    private var lastSignalsKey = ""
    private val cameras = mutableMapOf<Long, RoadCamera>()
    private val cameraCells = mutableSetOf<String>()
    private var cameraFetch: Job? = null
    private var wazeCameraFetch: Job? = null
    private var surveillanceFetch: Job? = null
    private var surveillanceWasOn = false
    private val surveillanceCells = mutableSetOf<String>()
    private val surveillance = mutableMapOf<Long, SurveillanceCamera>()
    private var railFetch: Job? = null
    private var railRetryAt = 0L
    private var wazeAlerts: List<WazeAlert> = emptyList()
    /** Screenshot runs only: made-up reports stay put instead of being replaced by live ones. */
    private var fakeWaze = false

    fun showDemoWaze(list: List<WazeAlert>) {
        fakeWaze = true
        wazeAlerts = list
        wazeAt = now()
        model.wazeLiveCount = list.size
        model.updateAreaRisk(list)
        lastWazeKey = null
        render()
    }
    private var wazeBox: Box? = null
    private var wazeAt = 0L
    private var wazeFetch: Job? = null
    private var wazeFailedAt = 0L
    private var wazeAskedAt = 0L
    val heatTiles = HighwayHeat(model.scope)
    private var wazeRetryQueued = false
    private var lastWazeKey: List<Any?>? = null
    private var googlePlaces = emptyList<Place>()
    private var shownGooglePlaces: List<Place>? = null
    private var shownTransitStops: List<Place>? = null
    private var layerOptions: List<Any>? = null
    private var railFeatures = emptyList<Feature>()
    private var transitStops = emptyList<Place>()
    private var transitStopsJob: Job? = null
    private data class ViewRequest(val center: LatLng, val at: Long)
    private var stopRequest: ViewRequest? = null
    private var stopRequestWide = false
    private var shownStopPins: StopPinKey? = null
    private data class StopPinKey(
        val results: List<StopCandidate>,
        val quotes: Map<String, FuelPrices.Quote>,
        val detours: Map<String, Double>,
        val fuel: Boolean,
        val zoom: Int,
        val badgeStyle: StopPinBadgeStyle,
    )
    private val shownResultSelections = mutableMapOf<String, Feature?>()
    private val browsePinClusters = mutableMapOf<String, List<LatLng>>()
    private val stopPinClusters = mutableMapOf<String, List<LatLng>>()

    private fun resultPinZoom(): Int =
        (model.visibleCamera?.invoke()?.zoom ?: map?.cameraPosition?.zoom ?: 15.0).toInt().coerceIn(0, ResultPinClusters.DETAIL_ZOOM)

    fun refreshResultZoom(zoom: Double) {
        val bucket = zoom.toInt().coerceIn(0, ResultPinClusters.DETAIL_ZOOM)
        val style = map?.style?.takeIf { styleReady }
        if (style == null && scenery?.ready != true) return
        if (model.stopSearch?.visibleResults?.isNotEmpty() == true && shownStopPins?.zoom != bucket) {
            renderStopPins(style, bucket)
        } else if (model.visibleResults.isNotEmpty() && lastResultPinsKey?.zoom != bucket && !model.isGuiding) {
            renderResults(style, bucket)
        }
    }

    private fun resultClusterFeatures(
        style: Style?, places: List<Place>, zoom: Int,
        members: MutableMap<String, List<LatLng>>, fuel: Boolean = false, keepVisible: Int = -1,
    ): Pair<List<Feature>, Set<Int>> {
        members.clear()
        val hidden = mutableSetOf<Int>()
        val points = places.map(Place::location)
        val features = ResultPinClusters.group(points, zoom, keepVisible = keepVisible).map { group ->
            val locations = group.indices.map(points::get)
            val id = "result-cluster:${group.indices.first()}:${locations.hashCode()}"
            val count = group.indices.size.toString()
            members[id] = locations
            hidden += group.indices
            val leadIcon = if (fuel) "search-cat-gas" else resultIcon(places[group.indices.first()])
            point(
                group.center,
                mapOf(
                    "id" to id,
                    "icon" to placeResultBadge(style, count, false, leadIcon, cluster = true),
                    "label" to "",
                    "rank" to -100,
                    "priority" to -100,
                ),
            )
        }
        return features to hidden
    }
    private var googlePlacesJob: Job? = null
    private data class PlaceArea(val center: LatLng, val terms: List<String>, val driving: Boolean, val zoomBucket: Int = 14)
    private data class PlaceBatch(val places: List<Place>, val expiresAt: Long)
    private var googleArea: PlaceArea? = null
    private var googleRetryAt = 0L
    private var nextMovingPlacesRequest = 0L
    private var hiddenOsmNames: Set<String> = emptySet()
    private val googlePlacesCache = object : LinkedHashMap<PlaceArea, PlaceBatch>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PlaceArea, PlaceBatch>?) = size > 32
    }
    private data class RailBox(val s: Double, val w: Double, val n: Double, val e: Double, val z: Int)
    private var railBox: RailBox? = null
    private data class PositionDrawing(val at: LatLng?, val heading: Double?, val onMap: Boolean, val cached: Boolean)
    private var positionKey: PositionDrawing? = null

    private val storeChanged: () -> Unit = { render() }

    private fun now() = System.currentTimeMillis()

    internal fun startupCamera(): CameraPosition {
        val at = LocationService.mapStartPosition()
        return CameraPosition.Builder().target((at ?: LatLng(0.0, 0.0)).ml())
            .zoom(if (at == null) 2.0 else 15.0)
            .tilt(if (at != null && model.browseLook == MapLook.TILTED) 48.0 else 0.0).build()
    }

    fun attach(v: MapView) {
        view = v
        v.addOnDidBecomeIdleListener(radarIdle)
        v.getMapAsync { m ->
            if (view !== v) return@getMapAsync
            map = m
            model.map = m
            model.preloadPlaceViewport = { center, zoom -> prefetchViewportPlaces(center, zoom) }
            model.glide.cameraOutput = ::driveCamera
            model.glide.onMapPuck = { feature ->
                val native = visibleScenery()
                if (native != null || feature == null) scenery?.updatePositionOverlay(NavGlide.PUCK, feature?.toJson())
                if (native == null || feature == null) {
                    val source = m.style?.takeIf { styleReady }?.getSourceAs<GeoJsonSource>(NavGlide.PUCK)
                    if (feature == null) source?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
                    else source?.setGeoJson(feature)
                }
            }
            model.glide.onRouteAlong = { along -> applyRouteTrim(along) }
            model.refreshPosition = ::refreshPosition
            model.glide.mapTouched = false
            model.nativeCamera = { camera, duration ->
                model.mapNavigator?.following == true ||
                    visibleScenery()?.animateCamera(camera, duration) == true
            }
            model.rotateMapBearing = { bearing -> scenery?.takeIf { it.ready }?.rotateBearing(bearing) == true }
            model.visibleCamera = { visibleScenery()?.cameraPosition() ?: m.cameraPosition }
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.setAttributionMargins(24, 0, 0, 24)
            m.uiSettings.isAttributionEnabled = true
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isDisableRotateWhenScaling = false
            m.uiSettings.isScaleVelocityAnimationEnabled = true
            m.uiSettings.isRotateVelocityAnimationEnabled = true
            m.uiSettings.isFlingVelocityAnimationEnabled = true
            m.uiSettings.isQuickZoomGesturesEnabled = true
            // Make two-finger rotation on MapLibre as effortless as Mapbox (default 15.3° is way too sticky).
            runCatching {
                m.gesturesManager.rotateGestureDetector.angleThreshold = 4.0f
                m.gesturesManager.shoveGestureDetector.maxShoveAngle = 18.0f
            }
            // Disable aggressive tile prefetching on MapLibre so rapid pans/rotations don't stall GPU uploads.
            m.prefetchesTiles = false
            m.prefetchZoomDelta = 0
            if (model.mapNavigator?.following == true) {
                model.glide.replayPuck()
                model.glide.restoreFollowingCamera()
            } else {
                m.cameraPosition = startupCamera()
                model.restorePendingStartCamera()
            }
            v.addOnDidFailLoadingMapListener {
                if (loadingStyle?.token != null) {
                    Toast.makeText(context, "Mapbox map unavailable. Using OpenFreeMap.", Toast.LENGTH_LONG).show()
                    loadBasemap(m, Basemap(STYLE_URL))
                }
            }
            val startStandby = AppSettings.standardMap && AppSettings.welcomed && AppSettings.activeMapboxToken != null
            val initial = selectedStyle ?: if (startStandby) Basemap("standby", json = STANDBY_STYLE_JSON) else Basemap(STYLE_URL)
            selectedStyle = initial
            loadBasemap(m, initial)
            m.addOnMapClickListener { tapped(m, it) }
            m.addOnMapLongClickListener { pressed(m, it); true }
            var searchMapDragged = false
            fun stopFollowing() {
                if (!model.glide.mapTouched || !model.glide.mapGestureMoved || syncingClassic) return
                searchMapDragged = true
                keepCamera()
                model.onUserMapGesture()
                model.mapNavigator?.following = false
                model.transitGuidance?.following = false
                model.stopTransitOverview()
            }
            // Off a route in 3D or 2D, dragging or turning the map stops following; zooming doesn't.
            m.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: org.maplibre.android.gestures.MoveGestureDetector) {
                    stopFollowing()
                    if (model.nav == null) model.browseFollowing = false
                }
                override fun onMove(detector: org.maplibre.android.gestures.MoveGestureDetector) {}
                override fun onMoveEnd(detector: org.maplibre.android.gestures.MoveGestureDetector) {}
            })
            m.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: org.maplibre.android.gestures.RotateGestureDetector) {
                    stopFollowing()
                    if (model.nav == null) model.browseFollowing = false
                }
                override fun onRotate(detector: org.maplibre.android.gestures.RotateGestureDetector) {}
                override fun onRotateEnd(detector: org.maplibre.android.gestures.RotateGestureDetector) {}
            })
            m.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: org.maplibre.android.gestures.StandardScaleGestureDetector) { stopFollowing() }
                override fun onScale(detector: org.maplibre.android.gestures.StandardScaleGestureDetector) {}
                override fun onScaleEnd(detector: org.maplibre.android.gestures.StandardScaleGestureDetector) {}
            })
            m.addOnShoveListener(object : MapLibreMap.OnShoveListener {
                override fun onShoveBegin(detector: org.maplibre.android.gestures.ShoveGestureDetector) { stopFollowing() }
                override fun onShove(detector: org.maplibre.android.gestures.ShoveGestureDetector) {}
                override fun onShoveEnd(detector: org.maplibre.android.gestures.ShoveGestureDetector) {}
            })
            var lastFollowingRefresh = 0L
            m.addOnCameraMoveStartedListener {
                if (scenery?.ready != true) {
                    classicMoving = true
                    v.removeCallbacks(viewportRefresh)
                }
            }
            m.addOnCameraMoveListener {
                if (!standardVisible) {
                    val camera = m.cameraPosition
                    refreshResultZoom(camera.zoom)
                    if (model.glide.mapTouched) camera.target?.kite()?.let { prefetchViewportPlaces(it, camera.zoom, moving = true) }
                }
            }
            m.addOnCameraIdleListener {
                classicMoving = false
                if (visibleScenery() != null) return@addOnCameraIdleListener
                watchFollowingCamera()
                if (searchMapDragged && !model.glide.mapTouched) {
                    searchMapDragged = false
                    val camera = m.cameraPosition
                    camera.target?.let { model.noteSearchArea(it.kite(), camera.zoom) }
                }
                // Camera writes during following can fire idle every frame. Layer queries and
                // network scheduling should run at a much lower rate during those updates.
                if (model.mapNavigator?.following == true) {
                    val at = android.os.SystemClock.elapsedRealtime()
                    if (at - lastFollowingRefresh < 1_400L) return@addOnCameraIdleListener
                    lastFollowingRefresh = at
                }
                noteHeading(m)
                if (scenery?.ready != true) refreshRouteBadges()
                loadGooglePlaces(m)
                queueViewportRefresh(delayMillis = 65)
            }
            var lastMoveHeadingAt = 0L
            m.addOnCameraMoveListener {
                if (!syncingClassic) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastMoveHeadingAt >= 80L) {
                        lastMoveHeadingAt = now
                        noteHeading(m)
                    }
                    if (scenery?.ready == true && model.mapNavigator?.following != true) scenery?.syncFromKite(m.cameraPosition)
                }
            }
            WazeHistory.onChange = storeChanged
            LiveCamStore.onChange = storeChanged
            LocationService.last?.let(::pushFix)
        }
    }

    fun detach(v: MapView) {
        v.removeOnDidBecomeIdleListener(radarIdle)
        radarLayers.reset()
        if (view !== v) return
        if (WazeHistory.onChange === storeChanged) WazeHistory.onChange = null
        if (LiveCamStore.onChange === storeChanged) LiveCamStore.onChange = null
        googlePlacesJob?.cancel()
        inFlightPlaceTiles.values.forEach { it.second.cancel() }
        inFlightPlaceTiles.clear()
        badgeAnchorJob?.cancel()
        badgeRoutes = emptyList()
        transitStopsJob?.cancel()
        trailRequestJob?.cancel()
        railFetch?.cancel()
        railFetch = null
        v.removeCallbacks(viewportRefresh)
        v.removeCallbacks(verifyFollowingCamera)
        verifyingFollowing = false
        followingMisses = 0
        classicMoving = false
        renderPosted = false
        loadingStyle = null
        if (model.map === map) {
            model.glide.cameraOutput = null
            model.glide.onMapPuck = null
            model.glide.onRouteAlong = null
            model.refreshPosition = null
            model.nativeCamera = null
            model.visibleCamera = null
            model.rotateMapBearing = null
            model.preloadPlaceViewport = null
            model.map = null
        }
        map = null
        view = null
        styleReady = false
    }

    private var turnArrowAccentHex: String? = null
    private var measureAccentHex: String = "#079A9A"

    fun refreshTurnArrowAccent(accentHex: String?) {
        if (turnArrowAccentHex == accentHex) return
        turnArrowAccentHex = accentHex
        measureAccentHex = accentHex ?: "#079A9A"
        lastArrowKey = ""
        lastHeadKey = ""
        val bmp = MapIcons.turnHead(RouteArrowStyle.MATERIAL3, accentHex)
        val st = map?.style?.takeIf { styleReady }
        st?.addImage(RouteArrowStyle.MATERIAL3.sprite, bmp)
        val accentArgb = runCatching { accentHex?.let(Color::parseColor) }.getOrNull()
        val m3Puck = MapIcons.drivePuck(DriveMarker.MATERIAL3, dark, accentArgb = accentArgb)
        st?.addImage(DriveMarker.MATERIAL3.sprite, m3Puck)
        st?.addImage(DriveMarker.MATERIAL3.mapSprite, MapIcons.scaledMapPuck(m3Puck))
        val measureColor = Color.parseColor(measureAccentHex)
        (st?.getLayer("kite-measure") as? LineLayer)?.setProperties(lineColor(measureColor))
        (st?.getLayer("kite-measure-points") as? CircleLayer)?.setProperties(circleColor(measureColor))
        render()
    }

    fun refreshWaze() {
        val m = map ?: return
        loadWaze(m)
        loadWazeCameras(m)
        render()
    }

    // Style

    fun applyBasemap(
        dark: Boolean,
        satellite: Boolean,
        token: String?,
        palette: MapPalette,
        basemapDark: Boolean = dark,
        standby: Boolean = false,
        satelliteSource: SatelliteSource = AppSettings.satelliteSource,
    ) {
        val lightingChanged = this.dark != dark
        val appearanceChanged = this.dark != dark || mapPalette != palette
        this.dark = dark
        mapPalette = palette
        val id = if (basemapDark) "dark-v11" else "streets-v12"
        val wanted = when {
            standby -> Basemap("standby", json = STANDBY_STYLE_JSON)
            satellite -> Basemap("satellite-${satelliteSource.name}", json = SatelliteStyle.json(mapbox = false, source = satelliteSource))
            token == null -> Basemap(STYLE_URL)
            else -> Basemap("mapbox://styles/mapbox/$id", token)
        }
        if (wanted != selectedStyle) {
            selectedStyle = wanted
            map?.let { loadBasemap(it, wanted) }
        } else if (appearanceChanged) {
            if (lightingChanged && !standby) map?.style?.transition =
                TransitionOptions(if (AppSettings.reducedMotion) 0L else 170L, 0L)
            if (!standby) repaint()
            render()
        }
    }

    private fun loadBasemap(m: MapLibreMap, basemap: Basemap) {
        val pending = basemap.copy()
        loadingStyle = pending
        styleReady = false
        if (basemap.url == "standby") {
            // Keep model.map initialized & alive without downloading OpenFreeMap tiles or rasterizing ~120 icons.
            m.setStyle(Style.Builder().fromJson(basemap.json ?: STANDBY_STYLE_JSON)) {
                if (map !== m || loadingStyle !== pending) return@setStyle
                loadingStyle = null
                showingMapbox = false
                styleReady = false
            }
            return
        }
        if (basemap.token != null) MapLibre.getInstance(context, basemap.token, WellKnownTileServer.Mapbox)
        val builder = Style.Builder().apply {
            if (basemap.json == null) fromUri(basemap.url) else fromJson(basemap.json)
        }
        m.setStyle(builder) { style ->
            if (map !== m || loadingStyle !== pending) return@setStyle
            loadingStyle = null
            showingMapbox = basemap.token != null
            try {
                styleLoaded(m, style)
            } catch (e: RuntimeException) {
                styleReady = false
                android.util.Log.w("KiteMap", "Could not install map overlays", e)
                if (basemap.url != STYLE_URL) loadBasemap(m, Basemap(STYLE_URL))
            }
        }
    }

    private val radarLayers = RadarLayers(model.scope)
    private val radarIdle = MapView.OnDidBecomeIdleListener { radarLayers.loaded() }

    fun refreshRadar(style: Style? = map?.style) {
        val active = style ?: return
        val frame = RadarState.current.takeIf { AppSettings.rainRadar && scenery?.ready != true }
        runCatching {
            radarLayers.update(frame, AppSettings.radarOpacity / 100.0, object : RadarLayers.Renderer {
                override val style = active
                override fun add(id: String, frame: RainRadar.Frame, opacity: Double) {
                    if (frame.forecast) {
                        val image = RadarState.forecastImage(frame) ?: return
                        val (nw, ne, se, sw) = ChmiNowcast.corners
                        active.addSource(ImageSource(id, LatLngQuad(nw.ml(), ne.ml(), se.ml(), sw.ml()), image))
                    } else {
                        active.addSource(RasterSource(id, TileSet("tiles", frame.template).apply {
                            maxZoom = RainRadar.MAX_TILE_ZOOM.toFloat()
                            attribution = "RainViewer"
                        }, RainRadar.TILE_SIZE))
                    }
                    val layer = RasterLayer(id, id).withProperties(rasterOpacity(opacity.toFloat()), rasterFadeDuration(180f))
                    val anchor = if (active.getLayer("vela-route-alt-edge") != null) "vela-route-alt-edge" else firstSymbolLayer(active)
                    if (anchor == null) active.addLayer(layer) else active.addLayerBelow(layer, anchor)
                }

                override fun opacity(id: String, value: Double) {
                    active.getLayerAs<RasterLayer>(id)?.setProperties(rasterOpacity(value.toFloat()))
                }

                override fun remove(id: String) {
                    active.removeLayer(id)
                    active.removeSource(id)
                }
            })
        }.onFailure { android.util.Log.w("KiteRadar", "Open map radar unavailable", it) }
    }

    private fun styleLoaded(m: MapLibreMap, style: Style) {
        originalLabels.clear()
        for (l in style.layers) if (l is SymbolLayer) originalLabels[l.id] = Triple(l.textColor, l.textHaloColor, l.textHaloWidth)
        MapStyler.reset()
        MapIcons.register(style, dark)
        if (showingMapbox) addMapboxLayers(style)
        addVelaLayers(style)
        refreshRadar(style)
        styleReady = true
        classicTrailData.clear()
        refreshStreetView()
        refreshProfileProbe()
        refreshIndoor()
        applyPinSizes(style)
        heatTiles.styleReloaded()
        styledDriving = null
        styledGuidance = null
        repaint()
        routeContext = ""
        lastRoadNameKey = ""
        transitStopsKey = null
        vehicleKey = ""
        layerOptions = null
        policeHeatKey = null
        classicBadges.clear()
        lastMineRef = null
        lastRouteBadges = null
        lastResultsKey = ""; lastResultPinsKey = null; lastRouteKey = ""; lastRouteGeomKey = ""; lastArrowKey = ""; lastMineKey = ""; lastPuckKey = ""; lastHeadKey = ""; lastNextRoadKey = ""; lastCameraKey = ""; lastSignalsKey = ""; lastWazeKey = null; lastLiveKey = ""
        positionKey = null
        refreshPosition()
        applyNativeTrails()
        model.glide.replayPuck()
        model.glide.restoreFollowingCamera()
        shownStopPins = null
        shownResultSelections.clear()
        shownMeasurement = null
        renderedCityBoundary = false
        shownGooglePlaces = null
        shownTransitStops = null
        layerOptions = null
        setShape(style, "vela-rail", railFeatures)
        render()
        queueViewportRefresh(delayMillis = 180)
    }

    fun refreshPosition() {
        val fix = LocationService.last.takeIf { LocationService.authorized }
        val onMap = model.mapNavigator == null && model.cruise == null && model.streetView == null
        val at = LocationService.mapStartPosition()
        val cached = fix == null && at != null
        val heading = model.phoneHeading?.let { kotlin.math.round(it * 2.0) / 2.0 }
            .takeIf { (onMap || model.currentCompass) && at != null }
        val coneAt = if (heading == null || at == null) null else if (onMap) at else model.glide.visualPosition ?: at
        val key = PositionDrawing(if (onMap) at else coneAt, heading, onMap, cached)
        if (key == positionKey) return
        if (scenery?.viewportMoving == true && model.glide.mapTouched &&
            positionKey?.at == key.at && positionKey?.onMap == key.onMap && positionKey?.cached == key.cached) return
        positionKey = key
        val shapes = buildList {
            if (at != null && onMap) add(point(at, mapOf("role" to "position", "cached" to cached)))
            if (heading != null) coneAt?.let {
                add(point(it, mapOf("role" to "heading", "bearing" to heading)))
            }
        }
        val collection = FeatureCollection.fromFeatures(shapes)
        if (scenery?.ready != true) {
            val style = map?.style?.takeIf { styleReady }
            (style?.getSource(CURRENT_POSITION) as? GeoJsonSource)?.setGeoJson(collection)
        }
        scenery?.updatePositionOverlay(CURRENT_POSITION, collection.toJson())
    }

    /** Preserve each fix even if either renderer's style is still loading. */
    fun pushFix(f: Fix) {
        refreshPosition()
        moveToUserOnce(f)
    }

    fun refreshStartupPosition() {
        refreshPosition()
        val m = map ?: return
        if (movedToUser || m.cameraPosition.zoom > 3 || LocationService.mapStartPosition() == null ||
            model.isGuiding || model.directions != null || model.selected != null || model.streetView != null ||
            model.results.isNotEmpty() || model.searching) return
        MapCam.animate(m, startupCamera(), ms = 0, native = model.nativeCamera)
    }

    /** Screenshot runs: the demo has put the map somewhere, so the first fix mustn't move it back. */
    fun keepCamera() { movedToUser = true }

    private fun moveToUserOnce(f: Fix) {
        val m = map ?: return
        if (movedToUser) return
        movedToUser = true
        if (model.streetView != null || model.isGuiding || model.results.isNotEmpty() || model.selected != null || model.directions != null) return
        val camera = CameraPosition.Builder(m.cameraPosition).target(f.coord.ml()).zoom(15.0).build()
        MapCam.animate(m, camera, ms = 0, native = model.nativeCamera)
    }

    private fun repaint() {
        val style = map?.style ?: return
        if (!styleReady) return
        if (!dark) {
            for (l in style.layers) if (l is SymbolLayer) originalLabels[l.id]?.let { l.setProperties(it.first, it.second, it.third) }
        }
        if (!showingMapbox && style.getSource("kite-imagery") == null) MapStyler.apply(style, dark, mapPalette)
        val language = AppSettings.language.locale.language.takeIf { it.matches(Regex("[a-z]{2,3}")) }
        if (language != null) {
            for (layer in style.layers.filterIsInstance<SymbolLayer>()) {
                if (layer.sourceLayer in setOf("place", "water_name", "transportation_name", "park")) {
                    layer.setProperties(textField(raw("""["coalesce",["get","name:$language"],["get","name_$language"],["get","name"]]""")))
                }
            }
        }
        if (!showingMapbox) MapStyler.guidanceLabels(style, model.isGuiding || model.cruise != null, dark)
        MapIcons.swapPuck(style, dark, runCatching { turnArrowAccentHex?.let(Color::parseColor) }.getOrNull())
        (style.getLayer("vela-transit-ride") as? LineLayer)?.setProperties(lineColor(raw(transitPaint(dark))))
        (style.getLayer(RIDE_STOPS) as? CircleLayer)?.setProperties(circleColor(raw(transitPaint(dark))))
        (style.getLayer("vela-transit-walk") as? LineLayer)?.setProperties(lineColor(c(if (dark) 0xEDF6FF else 0x5F6368)))
        (style.getLayer("vela-transit-edge") as? LineLayer)?.setProperties(lineColor(c(if (dark) 0x0B121C else 0xFFFFFF, 0.93f)))
        (style.getLayer(OpenMapStyle.RAIL_BASE) as? LineLayer)?.setProperties(lineColor(raw(OpenMapStyle.railBasePaint(dark))))
        (style.getLayer("vela-rail") as? LineLayer)?.setProperties(lineColor(raw(transitPaint(dark))))
        (style.getLayer("vela-rail-case") as? LineLayer)?.setProperties(lineColor(if (dark) c(0x000000, 0.9f) else c(0xFFFFFF, 0.9f)))
        val text = if (dark) c(0xD5D8DD) else c(0x202124)
        val halo = if (dark) c(0x171A20) else Color.WHITE
        for (id in listOf("kite-google-places", GOOGLE_UNREVIEWED, OpenMapStyle.POIS, TRANSIT_STOPS)) {
            (style.getLayer(id) as? SymbolLayer)?.setProperties(textColor(text), textHaloColor(halo),
                textHaloWidth(1.2f), textHaloBlur(0.28f), textSize(raw("""["interpolate",["linear"],["zoom"],11,11.5,15,13,18,14.5]""")))
        }
        for (id in listOf("vela-mine", "vela-results", "vela-selected")) {
            (style.getLayer(id) as? SymbolLayer)?.setProperties(textColor(text), textHaloColor(halo), textHaloWidth(1.5f))
        }
        (style.getLayer("$INDOOR-fill") as? FillLayer)?.setProperties(fillColor(raw(indoorFill(dark))))
        (style.getLayer("$INDOOR-labels") as? SymbolLayer)?.setProperties(textColor(text), textHaloColor(halo))
        (style.getLayer(OpenMapStyle.WALK_PATHS) as? LineLayer)?.setProperties(
            lineColor(c(if (dark) 0x75E8AD else 0x188858)), lineOpacity(if (dark) 0.99f else 0.82f),
            lineWidth(interpolate(linear(), zoom(), stop(14, 1.7f), stop(19, 3.8f))))
        (style.getLayer(OpenMapStyle.BIKE_PATHS) as? LineLayer)?.setProperties(
            lineColor(c(if (dark) 0x78CFFF else 0x3276C6)), lineOpacity(if (dark) 0.99f else 0.82f))
        for (mode in OutdoorRouteTiles.Mode.entries) {
            (style.getLayer(mode.source) as? LineLayer)?.setProperties(lineColor(raw(OutdoorRouteTiles.paint(mode, dark))))
            (style.getLayer(mode.labels) as? SymbolLayer)?.setProperties(textColor(raw(OutdoorRouteTiles.paint(mode, dark))),
                textHaloColor(if (dark) "#141B21" else "#FFFFF7"))
        }
        for (id in OpenMapStyle.outdoorPaths.keys) {
            (style.getLayer(id) as? LineLayer)?.setProperties(lineColor(OpenMapStyle.outdoorPathColor(id, dark)))
        }
        for (id in OpenMapStyle.trailLayers.keys) {
            (style.getLayer(id) as? RasterLayer)?.setProperties(
                rasterOpacity(if (dark) 1.0f else 0.9f),
                rasterBrightnessMin(OpenMapStyle.trailBrightness(dark).toFloat()),
                rasterSaturation(if (dark) 0.14f else 0f))
        }
        val measureColor = Color.parseColor(measureAccentHex)
        (style.getLayer("kite-measure-edge") as? LineLayer)?.setProperties(
            lineColor(if (dark) c(0x0D1117, 0.72f) else c(0xFFFFFF, 0.86f)),
        )
        (style.getLayer("kite-measure") as? LineLayer)?.setProperties(lineColor(measureColor))
        (style.getLayer("kite-measure-points") as? CircleLayer)?.setProperties(circleColor(measureColor))
        (style.getLayer("vela-route-alt") as? LineLayer)?.setProperties(lineColor(raw(alternativePaint("#5EEAD4"))))
        (style.getLayer("vela-route-alt-focus") as? LineLayer)?.setProperties(lineColor(mapPalette[MapColor.ROUTE]))
        val routeColor = mapPalette[MapColor.ROUTE]
        (style.getLayer("vela-route-line") as? LineLayer)?.setProperties(lineColor(Color.parseColor(routeColor)))
        val rgb = Color.parseColor(routeColor)
        (style.getLayer("vela-route-edge") as? LineLayer)?.setProperties(lineColor(
            Color.rgb(Color.red(rgb) / 3, Color.green(rgb) / 3, Color.blue(rgb) / 3)))
        lastAppliedTrim = -1.0
        applyRouteTrim(model.glide.visualAlong ?: model.mapNavigator?.progress?.alongMeters)
        lastResultsKey = ""
        lastResultPinsKey = null
        lastRouteKey = ""; lastRouteGeomKey = ""; lastTrafficKey = ""; lastArrowKey = ""
    }

    private fun firstSymbolLayer(style: Style): String? = style.layers.firstOrNull { it is SymbolLayer }?.id

    private fun line(id: String, src: String, color: Int, width: Float) = LineLayer(id, src).withProperties(
        lineColor(color), lineWidth(width), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND))

    /** Icons close together join into one bubble up to zoom 13 (a whole town in view); closer in, every icon shows. */
    private fun Style.groupedSource(id: String) {
        if (getSource(id) == null) addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList()),
            GeoJsonOptions().withCluster(true).withClusterRadius(44).withClusterMaxZoom(13)))
    }

    /** The numbered bubble for a group: a dark circle with a colored ring, bigger for more. */
    private fun groupBubbles(style: Style, id: String, ring: Int, from: Float = 11f) {
        val count = get("point_count")
        style.addLayer(CircleLayer("$id-bubble", id).withProperties(
            circleColor(Color.rgb(0x0F, 0x17, 0x2A)), circleOpacity(0.92f),
            circleStrokeColor(Color.rgb(ring shr 16 and 0xFF, ring shr 8 and 0xFF, ring and 0xFF)), circleStrokeWidth(3f),
            circleRadius(step(count, literal(14f), stop(10, 17f), stop(50, 21f)))).apply { minZoom = from; setFilter(has("point_count")) })
        style.addLayer(SymbolLayer("$id-count", id).withProperties(
            textField(Expression.toString(count)), textFont(overlayFont), textSize(13f),
            textColor(Color.WHITE), textAllowOverlap(true), textIgnorePlacement(true)).apply { minZoom = from; setFilter(has("point_count")) })
    }

    private fun mapboxTrafficLayers(style: Style) =
        style.layers.filterIsInstance<LineLayer>().filter { it.sourceLayer == "traffic" }

    private fun addMapboxLayers(style: Style) {
        val labels = firstSymbolLayer(style)
        val building = style.layers.filterIsInstance<FillLayer>().firstOrNull { it.sourceLayer == "building" }
        val extrusions = style.layers.filterIsInstance<FillExtrusionLayer>().filter { it.sourceLayer == "building" }
        if (!AppSettings.satellite && dark) {
            // Slate ground and lighter blue roofs make the building forms read above the roads.
            style.layers.filterIsInstance<BackgroundLayer>().forEach { it.setProperties(backgroundColor(c(0x263348))) }
            extrusions.forEach { it.setProperties(fillExtrusionColor(c(0x5B7191))) }
        }
        if (!AppSettings.satellite && building != null && extrusions.isEmpty()) {
            val extrusion = FillExtrusionLayer("kite-mapbox-buildings", building.sourceId).withSourceLayer("building")
                .withFilter(eq(get("extrude"), literal("true")))
                .withProperties(
                    fillExtrusionColor(c(if (dark) 0x5B7191 else 0xD8DFE7)),
                    fillExtrusionHeight(toNumber(get("height"))),
                    fillExtrusionBase(toNumber(get("min_height"))),
                )
            extrusion.minZoom = 15f
            if (labels == null) style.addLayer(extrusion) else style.addLayerBelow(extrusion, labels)
        }


        val trafficLayers = mapboxTrafficLayers(style)
        for (layer in trafficLayers) {
            layer.maxZoom = 24f
            layer.setProperties(lineWidth(interpolate(linear(), zoom(), stop(9, 2.6f), stop(13, 4.2f), stop(17, 7.4f), stop(20, 10.5f), stop(23, 11f))))
        }
        if (trafficLayers.isEmpty()) {
            val id = "kite-mapbox-traffic"
            style.addSource(VectorSource(id, "mapbox://mapbox.mapbox-traffic-v1"))
            val traffic = LineLayer(id, id).withSourceLayer("traffic")
                .withFilter(neq(get("congestion"), literal("low")))
                .withProperties(
                    lineColor(match(get("congestion"), color(Color.TRANSPARENT),
                        stop("moderate", color(c(0xF59E0B))), stop("heavy", color(c(0xEF4444))),
                        stop("severe", color(c(0xB91C1C))))),
                    lineWidth(interpolate(linear(), zoom(), stop(8, 2.6f), stop(13, 4.2f), stop(17, 7.4f), stop(23, 11f))),
                    lineOffset(interpolate(linear(), zoom(), stop(8, 0.5f), stop(16, 2.5f))),
                    visibility(Property.NONE),
                )
            traffic.minZoom = 8f
            if (labels == null) style.addLayer(traffic) else style.addLayerBelow(traffic, labels)
        }
    }

    private fun googlePlacesEnabled() = !AppSettings.noGoogle && AppSettings.welcomed &&
        (AppSettings.googleMapPlaces || OpenMapStyle.googleNavigationActive(model))

    private var cachedSuppressSource: List<Place>? = null
    private var cachedSuppressNames: Set<String> = emptySet()
    private var prebuiltGoogleSource: List<Place>? = null
    private var prebuiltGoogleFeatures: List<Feature> = emptyList()
    private var googleStreamSettled = true

    private fun buildAmbientFeatures(places: List<Place>): List<Feature> = places.mapNotNull { place ->
        if (!place.location.isWebMercatorCoordinate()) return@mapNotNull null
        val icon = when {
            place.source == "transitous" -> "osm-transit"
            OutdoorData.kind(place.category.orEmpty()) == OutdoorData.WATER -> "osm-drinking_water"
            OutdoorData.kind(place.category.orEmpty()) == "bicycle_parking" -> "osm-bicycle_parking"
            else -> MapIcons.ambientName(place)
        }
        point(place.location, mapOf("id" to place.id, "icon" to icon, "name" to place.name,
            "color" to MapIcons.categoryTint(place), "category_en" to place.category, "reviewed" to AmbientPlaces.reviewed(place),
            "priority" to AmbientPlaces.sortKey(place)))
    }

    private fun showGooglePlaces(style: Style?) {
        val s = model.settings
        val browsing = !model.isGuiding && model.cruise == null &&
            model.directions == null && model.tab == AppTab.MAP
        val driving = OpenMapStyle.googleNavigationActive(model) && model.stopSearch == null && !model.placingStop
        val googleVisible = when {
            !googlePlacesEnabled() -> emptyList()
            driving -> googlePlaces.filter { OpenMapStyle.groupFor(it) in s.navigationPlaceGroups }
            browsing && s.googleMapPlaces -> googlePlaces
            else -> emptyList()
        }
        val native = standardVisible && scenery?.ready == true
        val groups = OpenMapStyle.visibleGroups(model)
        val searchActive = !model.allowsAmbientPlaces
        val googleLayer = !model.hideMapPois && (driving || browsing && s.googleMapPlaces && !searchActive)
        // Keep the tiled browsing layer stable. Symbol collision handles coincident pins without
        // hiding every branch of a chain when a single Google result has the same name.
        val suppress = if (driving && googleLayer && groups.isNotEmpty()) {
            if (!googleStreamSettled && hiddenOsmNames.isNotEmpty()) hiddenOsmNames
            else if (cachedSuppressSource === googleVisible) cachedSuppressNames
            else AmbientPlaces.osmSuppressionNames(googleVisible).also {
                cachedSuppressSource = googleVisible
                cachedSuppressNames = it
            }
        } else emptySet()
        val svOn = (s.streetViewCoverage || model.streetView != null) && !s.noGoogle && s.welcomed
        val outdoorDetails = !native && !s.satellite && model.indoorView == null
        val config = listOf(groups, s.hikingTrails, s.bikeTrails, s.footpaths, s.cycleways, svOn, native, googleLayer, suppress, outdoorDetails)
        if (layerOptions != config) {
            layerOptions = config
            hiddenOsmNames = suppress
            if (style != null && style.isFullyLoaded) {
                for (id in STOCK_POI) visible(style, id, false)
                visible(style, OpenMapStyle.POIS, !native && groups.isNotEmpty())
                if (!native && groups.isNotEmpty()) {
                    runCatching {
                        (style.getLayer(OpenMapStyle.POIS) as? SymbolLayer)?.setFilter(raw(OpenMapStyle.filter(groups, suppress, browsing = browsing && s.mapPoiDensity != MapPoiDensity.LESS)))
                    }
                }
                visible(style, OpenMapStyle.HIKING, !native && s.hikingTrails && visibleTrailTiles[OutdoorRouteTiles.Mode.HIKING] == null)
                visible(style, OpenMapStyle.CYCLING, !native && s.bikeTrails && visibleTrailTiles[OutdoorRouteTiles.Mode.CYCLING] == null)
                if (!s.hikingTrails) {
                    visible(style, OutdoorRouteTiles.Mode.HIKING.source, false)
                    visible(style, OutdoorRouteTiles.Mode.HIKING.labels, false)
                }
                if (!s.bikeTrails) {
                    visible(style, OutdoorRouteTiles.Mode.CYCLING.source, false)
                    visible(style, OutdoorRouteTiles.Mode.CYCLING.labels, false)
                }
                visible(style, OpenMapStyle.HIKING_DETAIL, outdoorDetails && s.hikingTrails)
                visible(style, OpenMapStyle.CYCLING_DETAIL, outdoorDetails && s.bikeTrails)
                visible(style, OpenMapStyle.WALK_PATHS, !native && s.footpaths && !(outdoorDetails && s.hikingTrails))
                visible(style, OpenMapStyle.BIKE_PATHS, !native && s.cycleways && !(outdoorDetails && s.bikeTrails))
                for (id in listOf(GOOGLE_DOTS, GOOGLE_UNREVIEWED, "kite-google-places")) visible(style, id, !native && googleLayer)
            }
            scenery?.showAmbientPlaces(googleLayer)
            scenery?.applyOutdoorLayers(suppress)
        }
        if (shownGooglePlaces !== googleVisible) {
            shownGooglePlaces = googleVisible
            val feats = if (prebuiltGoogleSource === googleVisible) prebuiltGoogleFeatures else buildAmbientFeatures(googleVisible)
            setShape(style, "kite-google-places", feats)
        }
        val stops = if (!model.isGuiding && s.transitLines) transitStops else emptyList()
        if (shownTransitStops !== stops) {
            shownTransitStops = stops
            setShape(style, TRANSIT_STOPS, buildAmbientFeatures(stops))
        }
    }

    fun refreshMarkerTheme() {
        val style = map?.style?.takeIf { styleReady } ?: return
        MapIcons.register(style, dark)
        MapIcons.registerMapPlaces(style, selectedStyle?.json != null)
    }

    fun refreshPinSizes() { map?.style?.let(::applyPinSizes) }

    fun refreshPoiDensity() {
        map?.style?.let(::applyPoiDensity)
        scenery?.refreshPoiDensity()
    }

    private fun applyPoiDensity(style: Style) {
        val density = AppSettings.mapPoiDensity
        (style.getLayer(GOOGLE_DOTS) as? CircleLayer)?.apply {
            minZoom = density.dotMinZoom.toFloat()
            maxZoom = density.dotMaxZoom.toFloat()
            setProperties(circleOpacity(raw(ambientDotFade(density))))
        }
        for ((id, reviewed) in listOf("kite-google-places" to true, GOOGLE_UNREVIEWED to false)) {
            (style.getLayer(id) as? SymbolLayer)?.apply {
                minZoom = ambientMarkerZoom(reviewed, density).toFloat()
                setProperties(
                    iconPadding(density.iconPadding.toFloat()),
                    textField(raw(ambientLabel(reviewed, density))),
                )
            }
        }
        (style.getLayer(OpenMapStyle.POIS) as? SymbolLayer)?.apply {
            minZoom = density.osmMinZoom.toFloat()
            setProperties(iconPadding(density.iconPadding.toFloat()))
        }
    }

    private fun applyPinSizes(style: Style) {
        val navScale = if (model.isGuiding) AppSettings.navigationIconPercent.coerceIn(60, 200) / 100f else 1f
        val waze = (AppSettings.wazeMapPercent.coerceIn(60, 160) / 100f * navScale).coerceAtMost(2.2f)
        (style.getLayer("vela-signals") as? SymbolLayer)?.setProperties(
            iconSize(interpolate(linear(), zoom(), stop(14, 1.05f * navScale), stop(17, 1.25f * navScale))))
        for (id in listOf("vela-waze", "vela-waze-group")) {
            (style.getLayer(id) as? SymbolLayer)?.setProperties(iconSize(
                interpolate(linear(), zoom(), stop(11, 0.62f * waze), stop(15, 0.95f * waze))))
        }
        (style.getLayer("vela-cameras") as? SymbolLayer)?.setProperties(iconSize(
            interpolate(linear(), zoom(), stop(6, 0.6f * waze), stop(9, 0.7f * waze), stop(13, 0.9f * waze), stop(16, 1.05f * waze))))
        val sizes = MapPinSizes.read(model.isGuiding)
        for (id in listOf("kite-google-places", GOOGLE_UNREVIEWED))
            (style.getLayer(id) as? SymbolLayer)?.setProperties(iconSize(raw(ambientIconSize(sizes.google))))
        (style.getLayer(OpenMapStyle.POIS) as? SymbolLayer)?.setProperties(iconSize((0.55 * sizes.osm).toFloat()))
        (style.getLayer("vela-results") as? SymbolLayer)?.setProperties(iconSize((0.90 * sizes.search).toFloat()),
            textOffset(arrayOf((1.45 * sizes.search).toFloat(), 0f)))
        for (id in listOf(StopSearch.PINS, STOP_SELECTED, SEARCH_SELECTED)) {
            (style.getLayer(id) as? SymbolLayer)?.setProperties(iconSize(((if (id == SEARCH_SELECTED) 0.90 else 0.93) * sizes.search).toFloat()))
        }
        (style.getLayer("kite-search-hit") as? CircleLayer)?.setProperties(circleRadius((14 * sizes.search).toFloat()))
    }

    fun seedRoadAhead(nav: Navigator) {
        val reports = wazeAlerts.takeIf { wazeAt > 0 && now() - wazeAt <= 180_000 && !fakeWaze }.orEmpty()
        nav.seedWazeReports(reports)
    }

    fun refreshGooglePlaces() {
        val m = map ?: return
        showGooglePlaces(m.style?.takeIf { styleReady })
        loadGooglePlaces(m)
        loadOutdoor(m)
        loadRail(m)
        applyNativeTrails()
        queueViewportRefresh()
    }

    fun openOutdoorPlace(id: String?): Boolean {
        val place = transitStops.firstOrNull { it.id == id } ?: return false
        model.showTransitStop(place)
        return true
    }

    private fun loadOutdoor(m: MapLibreMap) {
        val s = model.settings
        if (viewportMoving || model.tab != AppTab.MAP || model.isGuiding) return
        val camera = model.visibleCamera?.invoke() ?: m.cameraPosition
        val center = camera.target?.kite() ?: return
        val time = now()
        fun due(request: ViewRequest?, distance: Double) =
            request == null || (time - request.at >= 1_200 &&
                (request.center.distanceTo(center) > distance || time - request.at >= 240_000))
        val wide = camera.zoom < 14.0
        if (s.transitLines && camera.zoom >= TRANSIT_STOPS_ZOOM &&
            (wide != stopRequestWide || due(stopRequest, if (wide) 1_700.0 else 850.0))) {
            transitStopsJob?.cancel()
            val request = ViewRequest(center, time)
            stopRequest = request
            stopRequestWide = wide
            transitStopsJob = scope.launch {
                val found = try {
                    Transitous.stops(OutdoorData.bounds(center, if (wide) 3_600.0 else 2_000.0))
                        ?.let(Transitous::mapStopPlaces)?.sortedBy { it.location.distanceTo(center) }
                        ?.take(if (wide) 60 else 95)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (map !== m || stopRequest != request) return@launch
                if (found != null) {
                    transitStops = found
                    if (viewportMoving) queueViewportRefresh() else render()
                } else {
                    stopRequest = null
                    delay(2_500)
                    if (map === m && model.tab == AppTab.MAP && model.settings.transitLines && !model.isGuiding) {
                        loadOutdoor(m)
                    }
                }
            }
        }
    }

    private val inFlightPlaceTiles = mutableMapOf<String, Pair<LatLng, Job>>()
    private val ambientHttpGate = Semaphore(6)
    private var lastPlaceViewportCenter: LatLng? = null

    fun onClassicTouchReleased() {
        val m = map ?: return
        if (standardVisible) return
        val cam = m.cameraPosition
        val c = cam.target?.kite()
        if (c != null && c.isWebMercatorCoordinate()) {
            loadGooglePlaces(m, c to cam.zoom, moving = false)
        }
        queueViewportRefresh(delayMillis = 90)
    }

    fun prefetchViewportPlaces(center: LatLng, zoom: Double, moving: Boolean = false) {
        if (model.showLayers || !center.isWebMercatorCoordinate()) return
        if (moving) {
            if (model.isGuiding || model.cruise != null || !AppSettings.googleMapPlaces || AppSettings.noGoogle) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now < nextMovingPlacesRequest) return
            // Fast 180ms tick during pan: 0ms RAM cache paint + non-cancelling tile fetch.
            nextMovingPlacesRequest = now + 180L
        } else if (model.glide.mapTouched) return
        val m = map ?: return
        loadGooglePlaces(m, center to zoom, moving)
    }

    private fun loadGooglePlaces(m: MapLibreMap, target: Pair<LatLng, Double>? = null, moving: Boolean = false) {
        if (viewportMoving && target == null) return
        val driving = OpenMapStyle.googleNavigationActive(model) && model.stopSearch == null && !model.placingStop
        val browsing = !model.isGuiding && model.cruise == null && AppSettings.googleMapPlaces && model.directions == null
            && model.allowsAmbientPlaces
        val camera = model.visibleCamera?.invoke() ?: m.cameraPosition
        val zoom = target?.second ?: camera.zoom
        if (!googlePlacesEnabled() || zoom < ambientDotMinZoom() || !(driving || browsing) || model.tab != AppTab.MAP) {
            if (!moving) {
                googlePlacesJob?.cancel()
        inFlightPlaceTiles.values.forEach { it.second.cancel() }
        inFlightPlaceTiles.clear()
                inFlightPlaceTiles.values.forEach { it.second.cancel() }
                inFlightPlaceTiles.clear()
                googleArea = null
            }
            return
        }
        val primaryTerms = if (driving) OpenMapStyle.navigationGoogleQueries() else listOf(
            "places", "restaurants", "coffee", "shops",
        )
        val secondaryTerms = when {
            driving -> emptyList()
            AppSettings.openMapPlaces && zoom < 14.5 -> emptyList()
            AppSettings.openMapPlaces -> listOf("gas stations", "pharmacy", "park", "hotel")
            else -> listOf("grocery store", "gas stations", "fast food", "bar", "pharmacy", "bakery", "park", "school", "hotel", "services")
        }
        val needSecondary = secondaryTerms.isNotEmpty()
        val terms = primaryTerms + secondaryTerms
        if (terms.isEmpty()) return
        val center = target?.first ?: camera.target?.kite() ?: return
        val prevCenter = lastPlaceViewportCenter
        lastPlaceViewportCenter = center
        val span = if (driving) 5_500.0 else (10_500.0 / 2.0.pow(zoom - 13.5)).coerceIn(2_050.0, 10_500.0)
        val zoomBucket = AmbientPlacesCache.zoomBucket(zoom)
        val poiLimit = when (AppSettings.mapPoiDensity) {
            MapPoiDensity.LESS -> 95
            MapPoiDensity.BALANCED -> 145
            MapPoiDensity.MORE -> 200
        }
        val request = PlaceArea(center, terms, driving, zoomBucket)
        val previous = googleArea
        val radius = if (driving) 4_200.0 else (span * 0.92).coerceIn(1_850.0, 6_200.0)
        googleArea = request

        suspend fun publish(fresh: List<Place>, settled: Boolean, anchor: LatLng = center) {
            // ALWAYS merge against LIVE googlePlaces so concurrent tiles never wipe out newer destination POIs!
            val liveRetained = googlePlaces.takeUnless { previous?.driving != driving }.orEmpty()
            val navLine = if (driving && AppSettings.navFuelSameSideOnly) model.mapNavigator?.route?.polyline else null
            val built = withContext(Dispatchers.Default) {
                val merged = AmbientPlaces.merge(liveRetained, fresh, anchor, radius, poiLimit)
                val visible = if (navLine != null && navLine.size >= 2) {
                    val navCum = Geo.cumulative(navLine)
                    merged.filter { p ->
                        if (!FuelPrices.isStation(p)) true
                        else {
                            val proj = Geo.project(p.location, navLine, navCum)
                            proj.offset > 350.0 || Geo.isSameSide(p.location, proj.side)
                        }
                    }
                } else merged
                val feats = buildAmbientFeatures(visible)
                val names = if (settled && driving) AmbientPlaces.osmSuppressionNames(visible) else null
                Triple(visible, feats, names)
            }
            val (visible, feats, names) = built
            if (googlePlaces !== visible || (settled && !googleStreamSettled)) {
                googleStreamSettled = settled
                prebuiltGoogleSource = visible
                prebuiltGoogleFeatures = feats
                if (names != null) {
                    cachedSuppressSource = visible
                    cachedSuppressNames = names
                }
                googlePlaces = visible
                if (!driving || !viewportMoving) showGooglePlaces(map?.style?.takeIf { styleReady })
                else queueViewportRefresh(delayMillis = 50)
            }
        }

        // 1. Instant 0 ms synchronous RAM spatial cache hit — renders immediately even while dragging/flinging!
        val ramHit = if (!driving) AmbientPlacesCache.lookupSync(
            context,
            center,
            zoomBucket,
            maxDistanceMeters = maxOf(span * 0.65, 1_800.0),
            needSecondary = needSecondary,
        ) else null

        if (ramHit != null && ramHit.places.isNotEmpty()) {
            googlePlacesJob?.cancel()
            googlePlacesJob = scope.launch {
                publish(ramHit.places, settled = ramHit.fresh)
            }
        }

        if (ramHit?.fresh == true) {
            // Current tile is genuinely fresh! Quietly pre-warm 1 neighbor tile in the pan direction when settled.
            if (!moving && !driving && prevCenter != null && prevCenter.distanceTo(center) > 250.0) {
                val dLat = center.lat - prevCenter.lat
                val dLng = center.lng - prevCenter.lng
                val ahead = LatLng((center.lat + dLat * 0.65).coerceIn(-85.0, 85.0), center.lng + dLng * 0.65)
                val aheadKey = "${AmbientPlacesCache.tileKey(ahead, zoomBucket)}:p"
                if (aheadKey !in inFlightPlaceTiles && AmbientPlacesCache.lookupSync(context, ahead, zoomBucket, 600.0)?.fresh != true) {
                    val job = scope.launch(Dispatchers.IO) {
                        try {
                            AmbientPlacesCache.prefetch(context, ahead, span.coerceAtLeast(3_200.0), zoomBucket)
                        } finally {
                            withContext(Dispatchers.Main.immediate) { inFlightPlaceTiles.remove(aheadKey) }
                        }
                    }
                    inFlightPlaceTiles[aheadKey] = ahead to job
                }
            }
            return
        }

        // 2. Cancel stale far-away (>12 km) tile fetches; NEVER cancel nearby in-flight tiles on pan!
        val staleKeys = inFlightPlaceTiles.entries
            .filter { (_, pair) -> pair.first.distanceTo(center) > 12_000.0 }
            .map { it.key }
        staleKeys.forEach { k ->
            inFlightPlaceTiles.remove(k)?.second?.cancel()
        }

        // 3. Tile-keyed non-cancelling fetch using shared ambientHttpGate (never bursts Google 429!).
        val tileKey = if (driving) "drive:${AmbientPlacesCache.tileKey(center, 13)}"
        else "${AmbientPlacesCache.tileKey(center, zoomBucket)}:${if (needSecondary) "s" else "p"}"
        if (inFlightPlaceTiles[tileKey]?.second?.isActive == true) return

        // Only skip primaryTerms if THIS exact local area already has fresh primary places!
        val tileFetchTerms = if (!driving && ramHit != null && ramHit.localPrimary && !ramHit.hasSecondary && needSecondary) {
            secondaryTerms
        } else terms

        val fetchJob = scope.launch {
            try {
                val found = ArrayList<Place>()
                var publishedAt = 0L
                var latestCount = 0
                val batches = Channel<List<Place>>(tileFetchTerms.size)
                val primarySet = primaryTerms.toSet()
                for (term in tileFetchTerms) launch(Dispatchers.IO, kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    val pageSize = if (term in primarySet) 45 else 30
                    val places = try {
                        ambientHttpGate.withPermit { GoogleClient.shared.searchAmbient(term, center, span, pageSize = pageSize) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    batches.send(places)
                }
                repeat(tileFetchTerms.size) { batch ->
                    val chunk = batches.receive()
                    if (chunk.isNotEmpty()) found += chunk
                    val finished = batch == tileFetchTerms.lastIndex
                    val changed = found.size > latestCount
                    if (!finished && (!changed || now() - publishedAt < 220L)) return@repeat
                    publishedAt = now()
                    latestCount = found.size
                    val liveCenter = lastPlaceViewportCenter ?: center
                    // Only publish to live map if this tile is still close to where the user is looking
                    if (found.isNotEmpty() && liveCenter.distanceTo(center) <= maxOf(radius * 1.15, 3_500.0)) {
                        publish(found, settled = finished, anchor = liveCenter)
                    }
                }
                if (!driving && found.isNotEmpty()) {
                    val tilePlaces = AmbientPlaces.merge(ramHit?.places.orEmpty(), found, center, radius, 150)
                    AmbientPlacesCache.put(context, center, zoomBucket, tilePlaces, span, hasSecondary = needSecondary)
                }
            } finally {
                inFlightPlaceTiles.remove(tileKey)
            }
        }
        inFlightPlaceTiles[tileKey] = center to fetchJob
    }

    private fun addVelaLayers(style: Style) {
        fun grouped(id: String) = style.groupedSource(id)
        fun src(id: String, metrics: Boolean = false) {
            if (style.getSource(id) == null) style.addSource(GeoJsonSource(id, FeatureCollection.fromFeatures(emptyList()),
                GeoJsonOptions().withLineMetrics(metrics)))
        }
        MapIcons.registerMapPlaces(style, AppSettings.satellite)
        val poiDensity = AppSettings.mapPoiDensity
        style.addSource(GeoJsonSource("kite-google-places", FeatureCollection.fromFeatures(emptyList()), GeoJsonOptions().withMaxZoom(18)))
        style.addLayer(CircleLayer(GOOGLE_DOTS, "kite-google-places").withProperties(
            circleRadius(2.7f), circleColor(toColor(get("color"))),
            circleOpacity(raw(ambientDotFade(poiDensity))), circleStrokeWidth(0f)).apply {
                minZoom = poiDensity.dotMinZoom.toFloat(); maxZoom = poiDensity.dotMaxZoom.toFloat()
            })
        fun googleMarkers(id: String, reviewed: Boolean) = SymbolLayer(id, "kite-google-places").withProperties(
            iconImage(get("icon")), iconSize(raw(ambientIconSize(MapPinSizes.read(model.isGuiding).google))),
            symbolSortKey(get("priority")), iconPadding(poiDensity.iconPadding.toFloat()), textPadding(2f), textMaxWidth(13f),
            textOptional(true), textField(raw(ambientLabel(reviewed, poiDensity))), textFont(overlayFont),
            textSize(12f), textColor(c(if (dark) 0xE8EAED else 0x202124)),
            textHaloColor(if (dark) c(0x101A29) else Color.WHITE), textHaloWidth(0.85f), textHaloBlur(0.55f),
            textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 0.95f)),
        ).also { it.minZoom = ambientMarkerZoom(reviewed, poiDensity).toFloat(); it.setFilter(eq(get("reviewed"), literal(reviewed))) }
        style.addLayer(googleMarkers(GOOGLE_UNREVIEWED, false))
        src(RIDE_STOPS)
        style.addLayer(CircleLayer(RIDE_STOPS, RIDE_STOPS).withProperties(
            circleRadius(raw(TRANSIT_STOP_RADIUS)), circleColor(toColor(get("color"))),
            circleStrokeColor(Color.WHITE), circleStrokeWidth(raw(TRANSIT_STOP_STROKE))))
        src(TRANSIT_VEHICLES)
        style.addLayer(CircleLayer(TRANSIT_VEHICLES, TRANSIT_VEHICLES).withProperties(
            circleRadius(13f), circleColor(toColor(get("color"))), circleStrokeWidth(2f), circleStrokeColor(Color.WHITE)))
        style.addLayer(SymbolLayer("$TRANSIT_VEHICLES-label", TRANSIT_VEHICLES).withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true)))
        src(TRANSIT_STOPS)
        style.addLayer(SymbolLayer(TRANSIT_STOPS, TRANSIT_STOPS).withProperties(
            iconImage(get("icon")), iconSize(0.74f), textField(get("name")), textFont(overlayFont),
            textSize(raw("""["interpolate",["linear"],["zoom"],12.5,10,16,12]""")), textOptional(true),
            textColor(if (dark) Color.WHITE else 0xFF22314A.toInt()),
            textHaloColor(if (dark) 0xFF172338.toInt() else Color.WHITE), textHaloWidth(1.3f),
            textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1.0f))
        ).also { it.minZoom = TRANSIT_STOPS_ZOOM.toFloat() })
        val openSource = if (style.getSource("openmaptiles") != null) "openmaptiles" else OpenMapStyle.SOURCE.also {
            style.addSource(VectorSource(it, OpenMapStyle.tileJsonUrl()))
        }
        val baseRail = LineLayer(OpenMapStyle.RAIL_BASE, openSource).withSourceLayer("transportation")
            .withFilter(raw(OpenMapStyle.RAIL_FILTER)).withProperties(
                lineColor(raw(OpenMapStyle.railBasePaint(dark))), lineWidth(raw(OpenMapStyle.RAIL_WIDTH)),
                lineOpacity(0.90f), lineCap(Property.LINE_CAP_ROUND), visibility(Property.NONE),
            ).also { it.minZoom = 9f }
        firstSymbolLayer(style)?.let { style.addLayerBelow(baseRail, it) } ?: style.addLayer(baseRail)
        style.addLayer(SymbolLayer(OpenMapStyle.POIS, openSource).withSourceLayer("poi").withProperties(
            iconImage(raw(OpenMapStyle.icon)), iconSize(0.73f), iconPadding(poiDensity.iconPadding.toFloat()), textOptional(true),
            textField(step(zoom(), literal(""), stop(15, coalesce(get("name"), literal(""))))),
            textFont(overlayFont), textSize(11f), textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1f))
        ).also { it.minZoom = poiDensity.osmMinZoom.toFloat() })
        style.addLayer(googleMarkers("kite-google-places", true))
        for ((id, kind) in OpenMapStyle.trailLayers) {
            style.addSource(RasterSource(id, TileSet("tiles", OpenMapStyle.trailTile(kind)).apply {
                minZoom = 6f; maxZoom = 18f; attribution = OpenMapStyle.ATTRIBUTION
            }, 256))
            val layer = RasterLayer(id, id).withProperties(rasterOpacity(0.9f), visibility(Property.NONE))
            firstSymbolLayer(style)?.let { style.addLayerBelow(layer, it) } ?: style.addLayer(layer)
        }
        for (mode in OutdoorRouteTiles.Mode.entries) {
            style.addSource(GeoJsonSource(mode.source, GeoJsonOptions().withMaxZoom(18).withTolerance(0.15f)
                .apply { put("attribution", OpenMapStyle.ATTRIBUTION) }))
            val stroke = LineLayer(mode.source, mode.source).withProperties(
                lineColor(raw(OutdoorRouteTiles.paint(mode, dark))), lineWidth(raw(OutdoorRouteTiles.WIDTH)),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND), lineOpacity(0.92f), visibility(Property.NONE),
            )
            val labels = SymbolLayer(mode.labels, mode.source).withFilter(raw("""["has","label"]""")).withProperties(
                symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), symbolSpacing(195f), textFont(overlayFont),
                textField(get("label")), textSize(12f), textColor(raw(OutdoorRouteTiles.paint(mode, dark))),
                textHaloColor(if (dark) "#141B21" else "#FFFFF7"), textHaloWidth(2f), visibility(Property.NONE),
            ).also { it.minZoom = OutdoorRouteTiles.LABEL_ZOOM.toFloat() }
            val anchor = firstSymbolLayer(style)
            if (anchor == null) {
                style.addLayer(stroke)
                style.addLayer(labels)
            } else {
                style.addLayerBelow(stroke, anchor)
                style.addLayerBelow(labels, anchor)
            }
        }
        for ((id, filter) in OpenMapStyle.outdoorPaths) {
            val layer = LineLayer(id, openSource).withSourceLayer("transportation")
                .withFilter(raw(filter)).withProperties(
                    lineColor(OpenMapStyle.outdoorPathColor(id, dark)), lineWidth(raw(OpenMapStyle.OUTDOOR_PATH_WIDTH)),
                    lineOpacity(0.82f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND), visibility(Property.NONE),
                )
            layer.minZoom = 13.5f
            if (id == OpenMapStyle.HIKING_DETAIL) layer.setProperties(lineDasharray(arrayOf(2.0f, 1.5f)))
            style.addLayerBelow(layer, OpenMapStyle.HIKING)
        }
        for ((id, definition) in OpenMapStyle.pathLayers) {
            val (filter, tint) = definition
            val path = LineLayer(id, openSource).withSourceLayer("transportation")
                .withFilter(raw(filter)).withProperties(
                    lineColor(tint.toInt()), lineWidth(interpolate(linear(), zoom(), stop(14, 1.4f), stop(19, 3.2f))),
                    lineOpacity(0.82f), lineCap(Property.LINE_CAP_ROUND), visibility(Property.NONE),
                )
            path.minZoom = 14f
            firstSymbolLayer(style)?.let { style.addLayerBelow(path, it) } ?: style.addLayer(path)
        }
        style.addSource(RasterSource("vela-terrain", TileSet("tiles", "https://services.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}")
            .apply { maxZoom = 16f; attribution = "Hillshade © Esri" }, 256))
        val hill = RasterLayer("vela-terrain", "vela-terrain").withProperties(rasterOpacity(if (dark) 0.22f else 0.32f), visibility(Property.NONE))
        style.layers.firstOrNull { it.id.startsWith("tunnel_") || it.id.startsWith("road_") || (it is LineLayer && it.sourceLayer == "road") }?.let { style.addLayerBelow(hill, it.id) } ?: style.addLayer(hill)

        style.addSource(RasterSource(SV_COVERAGE, TileSet("tiles", SV_COVERAGE_URL).apply {
            minZoom = 3f; maxZoom = 19f
        }, 256))
        val svLayer = RasterLayer(SV_COVERAGE, SV_COVERAGE).withProperties(rasterOpacity(0.88f), visibility(Property.NONE))
        firstSymbolLayer(style)?.let { style.addLayerBelow(svLayer, it) } ?: style.addLayer(svLayer)

        // Google's live traffic tiles: kept crisp and subtle below street labels so OSM roads stay sharp.
        val trafficURL = "https://www.google.com/maps/vt/pb=!1m4!1m3!1i{z}!2i{x}!3i{y}!2m9!1e2!2straffic!3i999999" +
            "!4m2!1sincidents!2s1!4m2!1sincidents_text!2s1!3m8!2sen!3sus!5e1105!12m4!1e68!2m2!1sset!2sRoadmap!4e0!5m1!1e0"
        style.addSource(RasterSource("vela-traffic", TileSet("tiles", trafficURL).apply { minZoom = 10.5f; maxZoom = 16f }, 256))
        val trafficLayer = RasterLayer("vela-traffic", "vela-traffic").withProperties(
            rasterOpacity(if (dark) 0.54f else 0.58f),
            rasterFadeDuration(240f),
            visibility(Property.NONE),
        ).apply { minZoom = 10.5f }
        firstSymbolLayer(style)?.let { style.addLayerBelow(trafficLayer, it) }
            ?: (style.getLayer("building-3d") ?: style.getLayer("building"))?.let { style.addLayerAbove(trafficLayer, it.id) }
            ?: style.addLayer(trafficLayer)

        val labels = if (showingMapbox) null else firstSymbolLayer(style)
        fun insert(l: Layer) { if (labels != null) style.addLayerBelow(l, labels) else style.addLayer(l) }
        src("vela-route-alt"); src("vela-route", metrics = true); src("vela-route-traffic")

        val altEdge = line("vela-route-alt-edge", "vela-route-alt", c(0x115E59), 11f).withProperties(lineOpacity(0.6f))
        val altFill = line("vela-route-alt", "vela-route-alt", c(0x5EEAD4), 7f).withProperties(
            lineColor(raw(alternativePaint("#5EEAD4"))), lineOpacity(0.66f))
        val altFocus = line("vela-route-alt-focus", "vela-route-alt", Color.parseColor(mapPalette[MapColor.ROUTE]), 8f)
            .withFilter(raw("""["==",["get","preview"],true]"""))
        // The light look: one plain teal line, no darker edge and no chevrons along it.
        val edge = line("vela-route-edge", "vela-route", c(if (showingMapbox) 0x075964 else 0x0F766E), 15f)
            .withProperties(lineOpacity(raw("""["case",["==",["get","comparing"],true],0.30,0.92]""")), lineWidth(raw(routeEdgeWidth())))
        val fill = line("vela-route-line", "vela-route", c(0x2DD4BF), 10f)
            .withProperties(lineWidth(raw(routeFillWidth())), lineOpacity(raw("""["case",["==",["get","comparing"],true],0.48,1.0]""")))
        val congestion = line("vela-route-congestion", "vela-route-traffic", c(0xFFAB32), 10f)
            .withProperties(lineColor(raw(CONGESTION_PAINT)), lineCap(Property.LINE_CAP_BUTT),
                lineWidth(raw(routeFillWidth())))
        val chevrons = SymbolLayer("vela-route-chevrons", "vela-route").withProperties(
            symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), symbolSpacing(70f), iconImage("route-chevron"),
            iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true),
            iconKeepUpright(false), iconOpacity(0.55f), visibility(Property.NONE)).apply { minZoom = 13f }
        listOf(altEdge, altFill, edge, fill, congestion, chevrons, altFocus).forEach(style::addLayer)
        src("kite-city-boundary")
        FillLayer("kite-city-boundary-fill", "kite-city-boundary").withProperties(
            fillColor(c(0xE11D48)),
            fillOpacity(0.11f),
        ).let { insert(it) }
        insert(line("kite-city-boundary-line", "kite-city-boundary", c(0xE11D48), 2.8f).withProperties(lineDasharray(arrayOf(2.4f, 1.4f))))
        src("kite-path-section")
        listOf(line("kite-path-section-edge", "kite-path-section", Color.WHITE, 16f),
            line("kite-path-section-fill", "kite-path-section", c(0xE56C16), 10f)).forEach(style::addLayer)

        src("vela-transit")
        val walk = line("vela-transit-walk", "vela-transit", c(if (dark) 0xEDF6FF else 0x5F6368), 5.2f)
            .withProperties(lineDasharray(arrayOf(0.6f, 1.3f)))
        walk.setFilter(eq(get("walk"), literal(1)))
        val rideEdge = line("vela-transit-edge", "vela-transit", c(if (dark) 0x0B121C else 0xFFFFFF, 0.93f), 11f)
        rideEdge.setFilter(eq(get("walk"), literal(0)))
        val ride = line("vela-transit-ride", "vela-transit", c(0x1F6FEB), 7f).withProperties(lineColor(raw(transitPaint(dark))))
        ride.setFilter(eq(get("walk"), literal(0)))
        listOf(walk, rideEdge, ride).forEach {
            it.setProperties(lineOpacity(raw("""["coalesce",["get","opacity"],1]""")))
            insert(it)
        }
        src("vela-rail")
        val railCase = line("vela-rail-case", "vela-rail", if (dark) c(0x000000, 0.9f) else c(0xFFFFFF, 0.9f), 5.5f)
        val rail = line("vela-rail", "vela-rail", Color.GRAY, 3.4f).withProperties(lineColor(raw(transitPaint(dark))))
        for (l in listOf(railCase, rail)) { l.minZoom = 10f; l.setProperties(visibility(Property.NONE)); insert(l) }

        src("kite-measure")
        val measureColor = Color.parseColor(measureAccentHex)
        style.addLayer(line("kite-measure-edge", "kite-measure", if (dark) c(0x0D1117, 0.72f) else c(0xFFFFFF, 0.86f), 6.2f))
        style.addLayer(line("kite-measure", "kite-measure", measureColor, 3.8f).withProperties(lineDasharray(arrayOf(2.2f, 1.5f))))
        style.addLayer(CircleLayer("kite-measure-points", "kite-measure").withFilter(eq(geometryType(), literal("Point")))
            .withProperties(circleColor(measureColor), circleRadius(6.5f), circleStrokeColor(Color.WHITE), circleStrokeWidth(2.5f)))

        src("vela-signals")
        style.addLayer(SymbolLayer("vela-signals", "vela-signals").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            iconSize(interpolate(linear(), zoom(), stop(14, 1.05f), stop(17, 1.25f)))).apply { minZoom = 14f })

        // Live camera photos, under the speed cameras: Windy webcams from zoom 6 (a region), road
        // cameras from zoom 9 (a city). Zoomed out over a busy city (central London) they join into
        // numbered blue bubbles, like the speed cameras (Matteo, 2026-11-13).
        grouped("vela-livecams")
        style.addLayer(SymbolLayer("vela-livecams", "vela-livecams").withProperties(
            iconImage(get("icon")), iconAllowOverlap(false), iconPadding(2f),
            iconSize(interpolate(linear(), zoom(), stop(6, 0.6f), stop(9, 0.7f), stop(13, 0.9f), stop(16, 1.05f))))
            .apply { minZoom = LiveCams.WEBCAM_MIN_ZOOM.toFloat(); setFilter(not(has("point_count"))) })
        groupBubbles(style, "vela-livecams", 0x3B82F6, LiveCams.WEBCAM_MIN_ZOOM.toFloat())

        // Zoomed out over a busy city, cameras close together join into one bubble with a number.
        grouped("vela-cameras")
        val big = eq(get("big"), literal(1))
        style.addLayer(SymbolLayer("vela-cameras", "vela-cameras").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true),
            iconSize(interpolate(linear(), zoom(),
                stop(11, switchCase(big, literal(1.0), literal(0.7))),
                stop(14, switchCase(big, literal(1.33), literal(0.92))),
                stop(17, switchCase(big, literal(1.65), literal(1.15))))),
            // While driving, cameras off your route fade back (see renderCameras).
            iconOpacity(coalesce(get("op"), literal(1.0)))).apply { minZoom = 11f; setFilter(not(has("point_count"))) })
        groupBubbles(style, "vela-cameras", 0xFF8A00)

        src("vela-waze-heat")
        val heat = HeatmapLayer("vela-waze-heat", "vela-waze-heat").withProperties(
            visibility(Property.NONE), heatmapRadius(interpolate(linear(), zoom(), stop(5, 13f), stop(13, 32f), stop(17, 42f))),
            heatmapIntensity(1.3f), heatmapOpacity(0.7f),
            heatmapColor(interpolate(linear(), heatmapDensity(), stop(0, rgba(66, 98, 240, 0f)),
                stop(0.2, rgb(83, 116, 244)), stop(0.55, rgb(146, 89, 236)), stop(1, rgb(239, 118, 217)))))
            .apply { minZoom = 5f }
        style.getLayer("vela-route-alt-edge")?.let { style.addLayerBelow(heat, "vela-route-alt-edge") } ?: insert(heat)
        src("vela-waze")
        style.addLayer(SymbolLayer("vela-waze", "vela-waze").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true),
            iconSize(interpolate(linear(), zoom(), stop(11, 0.62f), stop(15, 0.95f))),
            iconOpacity(get("op"))).apply { minZoom = 11f })
        // Every other report (closures, hazards, jams) joins into numbered bubbles when zoomed
        // out, so a busy city stays readable. Police and crashes above always stay on their own.
        grouped("vela-waze-group")
        style.addLayerBelow(SymbolLayer("vela-waze-group", "vela-waze-group").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true),
            iconSize(interpolate(linear(), zoom(), stop(11, 0.62f), stop(15, 0.95f))),
            iconOpacity(get("op"))).apply { minZoom = 11f; setFilter(not(has("point_count"))) }, "vela-waze")
        groupBubbles(style, "vela-waze-group", 0xEF4444)

        src("vela-mine")
        style.addLayer(SymbolLayer("vela-mine", "vela-mine").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), textField(get("label")), textFont(overlayFont),
            textSize(11f), textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1.1f)), textOptional(true),
            textMaxWidth(8f)).apply { minZoom = 9f })

        src("vela-results")
        style.addLayer(CircleLayer("kite-search-hit", "vela-results").withProperties(circleRadius(14f),
            circleColor(c(0x164B9F, 0.12f))))
        style.addLayer(SymbolLayer("vela-results", "vela-results").withProperties(
            iconImage(get("icon")), iconSize(0.90f), iconAllowOverlap(true), textField(get("label")), textFont(overlayFont),
            textSize(12.5f), textAnchor(Property.TEXT_ANCHOR_LEFT), textOffset(arrayOf(1.45f, 0f)), textOptional(true),
            textMaxWidth(8f), textJustify(Property.TEXT_JUSTIFY_LEFT), symbolSortKey(get("rank"))))

        src(StopSearch.PINS)
        style.addLayer(SymbolLayer(StopSearch.PINS, StopSearch.PINS).withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
            iconPadding(3f), symbolSortKey(get("priority"))))

        for (id in listOf(STOP_SELECTED, SEARCH_SELECTED)) {
            src(id)
            style.addLayer(SymbolLayer(id, id).withProperties(iconImage(get("icon")),
                iconAllowOverlap(true), iconIgnorePlacement(true)))
        }

        src(INDOOR)
        style.addLayer(FillLayer("$INDOOR-fill", INDOOR).withProperties(
            fillColor(raw("""["case",["==",["get","picked"],true],"#B1DEDB",["match",["get","kind"],"footprint","#F4F2EF","level","#F4F2EF","corridor","#FFFFFF","toilets","#D9DEF6","#E1EBEA"]]""")),
            fillOpacity(0.99f), fillOutlineColor(0xFF69807E.toInt())))
        style.addLayer(LineLayer("$INDOOR-lines", INDOOR).withFilter(eq(get("role"), literal("area"))).withProperties(
            lineColor(0xFF706384.toInt()), lineWidth(1.6f)))
        style.addLayer(line("$INDOOR-guide", INDOOR, c(0x197EED), 6f).withFilter(eq(get("role"), literal("guide"))))
        style.addLayer(SymbolLayer("$INDOOR-labels", INDOOR).withFilter(eq(get("role"), literal("label"))).withProperties(
            iconImage(get("icon")), iconSize(raw("""["case",["==",["get","picked"],true],1.22,0.98]""")),
            textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1.15f)),
            textOptional(true), textField(get("label")), textFont(overlayFont), textSize(12f), textColor(0xFF263B3A.toInt()),
            textHaloColor(Color.WHITE), textHaloWidth(1.3f)))
        src(PROFILE_PROBE)
        style.addLayer(CircleLayer(PROFILE_PROBE, PROFILE_PROBE).withProperties(
            circleRadius(8f), circleColor(0xFF7C3AED.toInt()), circleStrokeColor(Color.WHITE), circleStrokeWidth(3f)))
        src(STREET_VIEW)
        style.addLayer(FillLayer("$STREET_VIEW-cone", STREET_VIEW).withProperties(
            fillColor(c(0x0EA5A4)), fillOpacity(0.35f), fillOutlineColor(c(0x15807C))))
        style.addLayer(CircleLayer("$STREET_VIEW-position", STREET_VIEW).withFilter(eq(get("role"), literal("position"))).withProperties(
            circleRadius(8f), circleColor(c(0x127A79)), circleStrokeColor(Color.WHITE), circleStrokeWidth(2.4f)))
        src("vela-selected")
        style.addLayer(SymbolLayer("vela-selected", "vela-selected").withProperties(
            iconImage(get("icon")), iconAnchor(get("anchor")), iconAllowOverlap(true), textAllowOverlap(false),
            textField(get("label")), textFont(overlayFont), textSize(13f), textAnchor(Property.TEXT_ANCHOR_TOP),
            textOffset(arrayOf(0f, 0.4f)), textOptional(true)))

        src("vela-route-bubbles")
        style.addLayer(SymbolLayer("vela-route-bubble", "vela-route-bubbles").withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
            iconOffset(get("offset")), iconPadding(5f), symbolSortKey(get("priority"))))

        src("vela-turn-arrow")
        val shaft = eq(get("part"), literal("shaft"))
        val arrowShadow = line("vela-turn-arrow-shadow", "vela-turn-arrow", Color.BLACK, 22f).withProperties(
            lineOpacity(0.24f), lineBlur(3f), lineTranslate(arrayOf(0f, 2f)),
            lineWidth(raw("""["+",${ARROW_WIDTH},5]""")))
        arrowShadow.setFilter(shaft)
        // A big white arrow with a teal edge, like Waze's, so it's clear at a glance.
        val arrowEdge = line("vela-turn-arrow-edge", "vela-turn-arrow", c(0x0F766E), 18f)
            .withProperties(lineColor(raw(ARROW_EDGE)), lineWidth(raw("""["+",${ARROW_WIDTH},4]""")))
        arrowEdge.setFilter(shaft)
        val arrowLine = line("vela-turn-arrow", "vela-turn-arrow", Color.WHITE, 12f)
            .withProperties(lineColor(raw(ARROW_FILL)), lineWidth(raw(ARROW_WIDTH)))
        arrowLine.setFilter(shaft)
        // The head has a source of its own, updated only when the turn changes: the map fades a symbol
        // in afresh each time its source changes, which would keep the head see-through.
        src("vela-turn-head")
        val head = SymbolLayer("vela-turn-arrow-head", "vela-turn-head").withProperties(
            iconImage(get("icon")), iconSize(raw(ARROW_SCALE)), iconRotate(get("bearing")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconAllowOverlap(true), iconIgnorePlacement(true))
        listOf(arrowShadow, arrowEdge, arrowLine, head).forEach {
            it.minZoom = TURN_ARROW_MIN_ZOOM.toFloat()
            style.addLayer(it)
        }

        // The name of the road you're about to turn onto, lit up in a teal pill on the road itself.
        // Its own source, updated only when the turn changes, like the head.
        src("vela-next-road")
        style.addLayer(SymbolLayer("vela-next-road", "vela-next-road").withProperties(
            iconImage("road-pill"), iconTextFit(Property.ICON_TEXT_FIT_BOTH), iconTextFitPadding(arrayOf(5f, 11f, 5f, 11f)),
            textField(get("label")), textFont(overlayFont), textSize(16f), textColor(c(0x06201C)),
            textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_VIEWPORT), iconAllowOverlap(true), textAllowOverlap(true))
            .also { it.minZoom = TURN_ARROW_MIN_ZOOM.toFloat() })

        // The road you're on, written on the road just ahead of the car like a painted marking
        // (Matteo's pick over a box on the screen). Lies flat and follows the road's bends.
        // The map's own named roads, drawn too faintly to see: read back in the driving view with no
        // route, so the name follows the road you're on round its bends.
        if (style.getSource("openmaptiles") != null) {
            style.addLayer(LineLayer("vela-road-query", "openmaptiles").apply {
                sourceLayer = "transportation_name"
                // Not quite 0: a layer that draws nothing at all can't be asked what's under it.
                setProperties(lineOpacity(0.01f), lineWidth(3f))
            })
        }
        src("vela-road-name")
        style.addLayer(SymbolLayer("vela-road-name", "vela-road-name").withProperties(
            textField(get("label")), symbolPlacement(Property.SYMBOL_PLACEMENT_LINE_CENTER),
            textPitchAlignment(Property.TEXT_PITCH_ALIGNMENT_MAP), textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_MAP),
            textKeepUpright(true), textFont(arrayOf("Noto Sans Bold")),
            textSize(interpolate(linear(), zoom(), stop(13, 15f), stop(15, 18f), stop(17, 22f), stop(18, 26f))),
            textLetterSpacing(0.08f), textTransform(Property.TEXT_TRANSFORM_UPPERCASE), textColor(c(0x0E3B36)),
            textHaloColor("rgba(255,255,255,0.95)"), textHaloWidth(2f), textAllowOverlap(true), textIgnorePlacement(true)))

        src(CURRENT_POSITION)
        style.addLayer(SymbolLayer("$CURRENT_POSITION-heading", CURRENT_POSITION).withFilter(eq(get("role"), literal("heading"))).withProperties(
            iconImage("heading-cone"), iconRotate(get("bearing")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true)))
        style.addLayer(CircleLayer(CURRENT_POSITION, CURRENT_POSITION).withFilter(eq(get("role"), literal("position"))).withProperties(
            circleRadius(7f), circleColor(c(0x00A8C5)), circleStrokeColor(Color.WHITE), circleStrokeWidth(2.5f),
            circleOpacity(raw(POSITION_OPACITY)), circleStrokeOpacity(raw(POSITION_OPACITY)),
            circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_VIEWPORT), circlePitchScale(Property.CIRCLE_PITCH_SCALE_VIEWPORT)))
        src(NavGlide.PUCK)
        style.addLayer(SymbolLayer(NavGlide.PUCK, NavGlide.PUCK).withProperties(
            iconImage(coalesce(get("icon"), literal("puck"))), iconSize(raw(PUCK_SCALE)),
            iconRotate(get("bearing")), iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP), iconAllowOverlap(true), iconIgnorePlacement(true)))
    }

    // Render

    /** The road a turn goes onto, for the pill on the map: "Stoneham Way" from "Turn left onto Stoneham Way". */
    private fun nextRoadName(m: Maneuver): String? {
        val text = SpokenText.forScreen(m.instruction)
        val at = text.lastIndexOf(" onto ")
        val road = m.road
        val name = when {
            at >= 0 -> text.substring(at + 6)
            !road.isNullOrEmpty() && text.contains(road) -> SpokenText.forScreen(road)
            else -> null
        }?.trim()?.trimEnd('.')?.trim()
        return name?.takeIf { it.isNotEmpty() && it.length <= 40 }
    }

    private fun setShape(style: Style?, id: String, features: List<Feature>) {
        val collection = FeatureCollection.fromFeatures(features)
        val native = scenery
        if (features.isEmpty() || !standardVisible || native?.ready != true || !native.renders(id)) {
            if (style != null && style.isFullyLoaded) {
                runCatching { (style.getSource(id) as? GeoJsonSource)?.setGeoJson(collection) }
            }
        }
        native?.updateOverlay(id) { collection.toJson() }
    }

    private fun point(p: LatLng, props: Map<String, Any?> = emptyMap()) = Feature.fromGeometry(Point.fromLngLat(p.lng, p.lat)).also { f ->
        props.forEach { (k, v) -> when (v) {
            is String -> f.addStringProperty(k, v)
            is Number -> f.addNumberProperty(k, v)
            is Boolean -> f.addBooleanProperty(k, v)
        } }
    }

    fun polyline(pts: List<LatLng>, props: Map<String, Any?> = emptyMap()) =
        Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lng, it.lat) })).also { f ->
            props.forEach { (k, v) -> when (v) { is String -> f.addStringProperty(k, v); is Number -> f.addNumberProperty(k, v); is Boolean -> f.addBooleanProperty(k, v) } }
        }

    private fun visible(style: Style, id: String, on: Boolean) {
        val layer = style.getLayer(id) ?: return
        val value = if (on) Property.VISIBLE else Property.NONE
        if (layer.visibility.value != value) layer.setProperties(visibility(value))
    }

    private var renderPosted = false
    fun render() {
        val target = view ?: return
        if (renderPosted) return
        renderPosted = true
        target.postOnAnimation {
            renderPosted = false
            if (target === view) renderNow()
        }
    }

    private fun renderNow() {
        val m = map ?: return
        val style = if (styleReady) m.style else null
        if (style == null) {
            refreshPosition()
            if (scenery?.ready == true) {
                val s = model.settings
                if (s.surveillanceCameras && !surveillanceWasOn) loadSurveillance(m)
                surveillanceWasOn = s.surveillanceCameras
                renderResults(null)
                renderStopPins(null)
                renderMeasure(null)
                renderCityBoundary(null)
                renderRoutes(null)
                renderPuck(null)
                if (!viewportMoving) {
                    renderCameras(null)
                    renderLiveCams(m, null)
                    renderWaze(null)
                    updateHeat(m)
                }
                renderSignals(null)
                renderRoadName(null)
                renderMine(null)
                showGooglePlaces(null)
            }
            return
        }
        val s = model.settings
        val navigating = model.isGuiding
        val driving = model.nav?.route?.mode == TravelMode.DRIVE || model.cruise != null
        refreshPosition()
        // Not before the welcome screen's choice: "Open data only" means nothing ever went to Google.
        visible(style, "vela-traffic", !showingMapbox && s.mapTraffic && !navigating && !s.noGoogle && s.welcomed)
        if (showingMapbox) {
            mapboxTrafficLayers(style).forEach { visible(style, it.id, s.mapTraffic && !navigating) }
        }
        // The Surveillance layer just switched on: fetch it now, not at the next pan (only on the
        // switch, so a failed fetch keeps its 30-second pause).
        if (s.surveillanceCameras && !surveillanceWasOn) loadSurveillance(m)
        surveillanceWasOn = s.surveillanceCameras
        val outdoorShade = (s.hikingTrails || s.bikeTrails) && !s.lighterMap && model.indoorView == null
        visible(style, "vela-terrain", (s.terrain || outdoorShade) && !s.satellite)
        visible(style, SV_COVERAGE, (s.streetViewCoverage || model.streetView != null) && !s.noGoogle && s.welcomed)
        for (id in listOf(OpenMapStyle.RAIL_BASE, "vela-rail", "vela-rail-case")) visible(style, id, s.transitLines && !navigating && scenery?.ready != true)
        val guidance = navigating || driving
        if (styledGuidance != guidance) {
            if (!showingMapbox) repaint()
            styledGuidance = guidance
        }
        if (styledDriving != driving) {
            if (!showingMapbox) MapStyler.drive(style, driving)
            styledDriving = driving
            for (id in listOf("vela-route-line", "vela-route-congestion")) {
                (style.getLayer(id) as? LineLayer)?.setProperties(lineWidth(raw(routeFillWidth())))
            }
            (style.getLayer("vela-route-edge") as? LineLayer)?.setProperties(lineWidth(raw(routeEdgeWidth())))
            visible(style, "vela-route-chevrons", showingMapbox && navigating)
        }
        if (!showingMapbox) {
            // Keep crisp 2D buildings on OpenFreeMap; 3D fill-extrusions on MapLibre TextureView cause heavy frame drops.
            visible(style, "building", !s.satellite && !driving && s.mapBuildings)
            visible(style, "building-3d", false)
        }
        renderResults(style)
        renderStopPins(style)
        renderMeasure(style)
        renderCityBoundary(style)
        renderRoutes(style)
        renderPuck(style)
        if (!viewportMoving) {
            renderCameras(style)
            renderLiveCams(m, style)
            renderWaze(style)
            updateHeat(m)
        }
        renderSignals(style)
        renderRoadName(style)
        renderMine(style)
        showGooglePlaces(style)
    }

    /**
     * The road's name on the road ahead: 40 to 220 m along the route while navigating (left off
     * when the next turn is close, where the turn arrow and the new road's name need the room),
     * or straight ahead along your heading in the driving view with no route.
     */
    private var cruiseRoadAt = 0L
    private fun renderRoadName(style: Style?) {
        var line: List<LatLng> = emptyList()
        var name: String? = null
        val n = model.nav
        val c = model.cruise
        if (n != null) {
            val p = n.progress
            val road = n.currentRoad
            val next = n.nextManeuver
            if (n.following && !n.arrived && p != null && road != null &&
                (next == null || next.alongMeters - p.alongMeters > 260 || next.type == ManeuverType.STRAIGHT)) {
                val cum = if (routeGeometry === n.route.polyline) routeDistances else Geo.cumulative(n.route.polyline)
                val total = cum.last()
                val a = p.alongMeters + 40; val b = minOf(p.alongMeters + 220, total)
                if (b - a > 80) { line = Geo.slice(n.route.polyline, a, b, cum); name = road }
            }
        } else if (c != null && model.browseFollowing && style != null) {
            val time = android.os.SystemClock.elapsedRealtime()
            if (time - cruiseRoadAt < 1_300L) return
            cruiseRoadAt = time
            val f = c.fix
            val road = c.road ?: c.ref
            val m = map
            if (f != null && f.courseKnown && f.speed > 2 && road != null && m != null) {
                // Along the map's own line for the road you're on, so it stays on the road round a bend;
                // nothing when the map doesn't have it here (never floating off over a field).
                val pt = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(f.lat, f.lng))
                val density = context.resources.displayMetrics.density
                val box = RectF(pt.x - 300 * density, pt.y - 450 * density, pt.x + 300 * density, pt.y + 250 * density)
                val match = any(eq(get("name"), c.road ?: ""), eq(get("ref"), c.ref ?: ""))
                val lines = mutableListOf<List<LatLng>>()
                for (feat in m.queryRenderedFeatures(box, match, "vela-road-query")) {
                    when (val g = feat.geometry()) {
                        is LineString -> lines.add(g.coordinates().map { LatLng(it.latitude(), it.longitude()) })
                        is org.maplibre.geojson.MultiLineString -> g.coordinates().forEach { l -> lines.add(l.map { LatLng(it.latitude(), it.longitude()) }) }
                    }
                }
                RoadAhead.path(lines, f.coord, f.course)?.let { line = it; name = road }
            }
        }
        val key = (name ?: "") + (line.firstOrNull()?.let { "${(it.lat * 2_000).toInt()},${(it.lng * 2_000).toInt()}" } ?: "")
        if (key == lastRoadNameKey) return
        lastRoadNameKey = key
        setShape(style, "vela-road-name", if (name != null && line.size >= 2) listOf(polyline(line, mapOf("label" to name))) else emptyList())
    }

    private var lastMineRef: List<Any?>? = null
    private val savedSprites = mutableMapOf<String, android.graphics.Bitmap>()

    private fun savedSprite(style: Style?, glyph: SavedGlyph, color: String): String {
        val id = "kite-saved-${glyph.name.lowercase()}-${color.removePrefix("#")}"
        val bitmap = savedSprites.getOrPut(id) { MapIcons.savedGlyph(glyph, color) }
        if (style != null && classicBadges.add(id)) style.addImage(id, bitmap)
        scenery?.addSavedImage(id, bitmap)
        return id
    }

    private fun renderMine(style: Style?) {
        val s = model.settings
        val hidden = model.isGuiding || model.directions != null
        val selected = model.selected
        val fastRef = listOf(hidden, s.home, s.work, s.parking, s.saved, s.placeFolders, selected?.id)
        if (lastMineRef == fastRef) return
        lastMineRef = fastRef
        val items = mutableListOf<Triple<Place, String, String>>()
        val seenIds = HashSet<String>()
        if (!hidden) {
            s.home?.let { if (seenIds.add(it.id)) items.add(Triple(it, "mine-home", "Home")) }
            s.work?.let { if (seenIds.add(it.id)) items.add(Triple(it, "mine-work", "Work")) }
            s.parking?.let { if (seenIds.add(it.id)) items.add(Triple(it, "mine-parking", "Parked car")) }
            val folders = s.placeFolders
            val validColors = PlaceFolder.palette.toSet()
            val folderByPlace = HashMap<String, MutableList<PlaceFolder>>()
            for (f in folders) for (pid in f.members) folderByPlace.getOrPut(pid) { mutableListOf() }.add(f)
            for (p in s.saved.take(200)) {
                if (!seenIds.add(p.id)) continue
                val memberOf = folderByPlace[p.id]
                val visibleFolder = memberOf?.firstOrNull { it.showOnMap }
                if (!memberOf.isNullOrEmpty() && visibleFolder == null) continue
                val color = visibleFolder?.colorHex?.takeIf { it in validColors } ?: PlaceFolder.palette.first()
                val glyph = SavedGlyph.find(p.savedIcon) ?: SavedGlyph.find(visibleFolder?.icon)
                val icon = when {
                    glyph != null -> savedSprite(style, glyph, color)
                    visibleFolder != null -> MapIcons.folderSprite(color)
                    else -> "mine-saved"
                }
                items.add(Triple(p, icon, p.name))
            }
        }
        val key = items.joinToString(",") { it.first.id + it.second + it.third } + "|" + (selected?.id ?: "")
        if (key == lastMineKey) return
        lastMineKey = key
        setShape(style, "vela-mine", items.filter { selected == null || !it.first.matchesNearby(selected) }.map { (p, icon, label) ->
            point(p.location, mapOf("id" to p.id, "icon" to icon, "label" to label))
        })
    }

    private fun renderCameras(style: Style?) {
        val s = model.settings
        val line = model.nav?.route?.polyline ?: model.directions?.route?.polyline ?: emptyList()
        // While driving, only what's on your way stands out: everything off the route fades back.
        val driving = model.nav?.route?.mode == TravelMode.DRIVE
        val browseSpeed = s.showBrowsingSpeedCameras
        val waze = (browseSpeed || driving && s.speedCameras) && s.wazeOn
        val onRouteCameras = model.nav?.routeCameras.orEmpty()
        val key = "$browseSpeed${s.mapPlateCameras}${s.speedCameras}${s.plateCameras}${s.aheadCameras}${onRouteCameras.hashCode()}${s.surveillanceCameras}${surveillance.size}${cameras.size}${line.size}${line.firstOrNull()?.lat ?: 0}$waze${WazeCameras.shared.version}$driving"
        if (key == lastCameraKey) return
        lastCameraKey = key
        val mapped = (cameras.values + onRouteCameras.map { it.camera }).distinctBy { it.id }

        // Waze's speed cameras join OpenStreetMap's; one both maps hold shows once.
        val shown = if (waze) WazeCameras.merge(mapped, WazeCameras.shared.known()) else mapped
        val routeIds = onRouteCameras.mapTo(HashSet()) { it.camera.id }
        val previewDistances = if (!driving && line.size >= 2) {
            if (line === routeGeometry) routeDistances else Geo.cumulative(line)
        } else null
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY
        if (previewDistances != null) {
            for (pt in line) {
                if (pt.lat < minLat) minLat = pt.lat
                if (pt.lat > maxLat) maxLat = pt.lat
                if (pt.lng < minLng) minLng = pt.lng
                if (pt.lng > maxLng) maxLng = pt.lng
            }
            minLat -= 0.001; maxLat += 0.001; minLng -= 0.0015; maxLng += 0.0015
        }
        val features = shown.mapNotNull { cam ->
            val inBounds = previewDistances != null &&
                cam.location.lat in minLat..maxLat && cam.location.lng in minLng..maxLng
            val onRoute = cam.id in routeIds ||
                (inBounds && Geo.project(cam.location, line, previewDistances!!).offset < 40)
            val speed = cam.kind == RoadCamera.Kind.SPEED
            val enabled = if (driving && onRoute) s.aheadCameras && (if (speed) s.speedCameras else s.plateCameras)
                else if (speed) browseSpeed else s.mapPlateCameras
            if (!enabled) return@mapNotNull null
            point(cam.location, mapOf("icon" to if (cam.kind == RoadCamera.Kind.SPEED) "cam-speed" else "cam-plate",
                "big" to if (onRoute) 1 else 0, "op" to if (driving && !onRoute) OFF_ROUTE_OPACITY else 1.0,
                "surveillanceId" to if (cam.kind == RoadCamera.Kind.PLATE) cam.id.toString() else ""))
        }.toMutableList()
        if (s.surveillanceCameras) {
            for (camera in surveillance.values) {
                if (camera.isALPR && s.mapPlateCameras && cameras[camera.id] != null) continue
                features.add(point(camera.location, mapOf("icon" to if (camera.isALPR) "cam-plate" else "cam-surveillance", "big" to 0,
                    "op" to if (driving) OFF_ROUTE_OPACITY else 1.0, "surveillanceId" to camera.id.toString())))
            }
        }
        setShape(style, "vela-cameras", features)
    }

    private fun renderSignals(style: Style?) {
        val nav = model.mapNavigator
        val from = nav?.progress?.alongMeters ?: 0.0
        val walking = nav?.route?.mode == TravelMode.WALK
        val range = if (walking) 650 else 5000
        val controls = nav?.roadControls.orEmpty().filter {
            (nav?.progress?.offsetMeters ?: 0.0) <= 120 && (if (nav?.route?.mode == TravelMode.WALK) model.settings.showsWalkingControl(it.kind) else model.settings.showsControl(it.kind)) &&
                it.along in (from - 12)..(from + range) && (walking || it.kind != Overpass.ControlKind.CROSSING)
        }
        val key = "${nav?.route?.id}|${controls.hashCode()}"
        if (key == lastSignalsKey) return
        lastSignalsKey = key
        val line = nav?.route?.polyline.orEmpty()
        val cum by lazy(LazyThreadSafetyMode.NONE) { Geo.cumulative(line) }
        val points = controls.map { it.kind to (it.at ?: Geo.point(line, it.along, cum)) }
        setShape(style, "vela-signals", points.map { (kind, at) ->
            val icon = when (kind) {
                Overpass.ControlKind.SIGNAL -> "traffic-light"
                Overpass.ControlKind.STOP -> "road-stop"
                Overpass.ControlKind.RAIL -> "road-crossing"
                Overpass.ControlKind.CROSSING -> "pedestrian-crossing"
                else -> "warning-sign-${kind.name}"
            }
            point(at, mapOf("icon" to icon))
        })
    }

    private fun renderWaze(style: Style?) {
        val s = model.settings
        val nav = model.nav
        val routeAlerts = nav?.routeWaze.orEmpty()
        val liveAlerts = nav?.liveAlerts.orEmpty()
        val previewAlerts = model.routeReports.takeIf { model.directions != null }.orEmpty()
        val driving = nav?.route?.mode == TravelMode.DRIVE
        val key = listOf(s.wazeOn, s.wazeOnMap, s.aheadWaze, s.wazeMaxAge, s.wazeKinds, s.roadWazeKinds,
            s.showBrowsingSpeedCameras, s.speedCameras,
            wazeAt, wazeAlerts, routeAlerts, liveAlerts, previewAlerts, nav != null, driving)
        if (key == lastWazeKey) return
        lastWazeKey = key
        val live = routeAlerts.map { it.alert } + liveAlerts + previewAlerts
        val ids = wazeAlerts.map { it.id }.toSet()
        val all = (wazeAlerts + live.filter { !ids.contains(it.id) }).distinctBy { it.id }
        val shown = all.filter { s.showsMapReport(it, nav != null) }
        visibleWazeReports = shown.associateBy { it.id }
        val alertsOnRoute = routeAlerts.mapTo(HashSet()) { it.alert.id }
        fun feature(a: WazeAlert): Feature {
            val age = (now() - a.reportedAtMillis) / 1000.0
            var op = max(0.5, 1 - age / 14_400)
            if (driving && a.id !in alertsOnRoute) op = OFF_ROUTE_OPACITY
            return point(a.location, mapOf("id" to a.id, "icon" to "waze-${a.kind.key}", "op" to op))
        }
        // Police and crashes matter most, so they never get grouped into a bubble.
        val (alone, grouped) = shown.partition { it.kind in NEVER_GROUPED }
        setShape(style, "vela-waze", alone.map(::feature))
        setShape(style, "vela-waze-group", grouped.map(::feature))
    }

    /** Local Waze report density, plus Highway Radar's coverage on the classic map. */
    private var policeHeatKey: Pair<Boolean, List<WazeHistory.Sighting>>? = null
    fun updateHeat(m: MapLibreMap) {
        val s = model.settings
        val enabled = (styleReady || scenery?.ready == true) && s.wazeOn && s.wazeHeatmap && s.wazePolice
        if (styleReady && scenery?.ready != true) heatTiles.update(m, enabled, "vela-waze-heat")
        val history = if (enabled) WazeHistory.all else emptyList()
        val key = enabled to history
        if (policeHeatKey == key) return
        policeHeatKey = key
        val activeStyle = m.style?.takeIf { styleReady }
        activeStyle?.let { visible(it, "vela-waze-heat", enabled && scenery?.ready != true) }
        setShape(activeStyle, "vela-waze-heat", history.takeLast(2500).map { p -> point(LatLng(p.lat, p.lng)) })
    }

    /** Live Waze reports for the view and a margin, asked again after two minutes or when the map leaves the box. */
    fun loadWaze(m: MapLibreMap) {
        val s = model.settings
        if (s.wazeOn && (s.wazeHeatmap || s.policeRisk)) {
            // Only around where you are: Waze is never asked about saved Home and Work.
            val places = listOfNotNull(LocationService.last?.coord)
            WazeHistory.sweepIfDue(places, scope)
        }
        if (fakeWaze || !s.wazeOn || !(s.wazeOnMap || s.wazeHeatmap) || m.cameraPosition.zoom < 10 || wazeFetch != null || now() - wazeFailedAt <= 60_000) return
        val waitMs = (if (model.nav != null) 90_000 else 5_000) - (now() - wazeAskedAt)
        if (waitMs > 0) {
            if (!wazeRetryQueued) {
                wazeRetryQueued = true
                scope.launch { delay(waitMs + 100); wazeRetryQueued = false; if (map === m) loadWaze(m) }
            }
            return
        }
        val b = m.projection.visibleRegion.latLngBounds
        wazeBox?.let { r ->
            if (b.latitudeSouth >= r.s && b.longitudeWest >= r.w && b.latitudeNorth <= r.n && b.longitudeEast <= r.e && now() - wazeAt < 120_000) return
        }
        val dLat = (b.latitudeNorth - b.latitudeSouth) * 0.3; val dLng = (b.longitudeEast - b.longitudeWest) * 0.3
        val box = Box(b.latitudeSouth - dLat, b.longitudeWest - dLng, b.latitudeNorth + dLat, b.longitudeEast + dLng)
        if (box.n - box.s >= 1.5 || box.e - box.w >= 2.5) return
        val mid = LatLng((b.latitudeNorth + b.latitudeSouth) / 2, (b.longitudeEast + b.longitudeWest) / 2)
        val hLat = min((box.n - box.s) / 2, 0.15); val hLng = min((box.e - box.w) / 2, 0.25)
        val liveBox = Box(mid.lat - hLat, mid.lng - hLng, mid.lat + hLat, mid.lng + hLng)
        val askLive = model.nav == null
        wazeAskedAt = now()
        wazeFetch = scope.launch {
            val closures = async { runCatching { Waze.alerts(box.s, box.w, box.n, box.e) }.getOrNull() }
            val live = if (askLive) runCatching { WazeLive.shared.alerts(listOf(liveBox), mid) }.getOrNull() else null
            val fromMap = closures.await()
            wazeFetch = null
            if (fakeWaze) return@launch
            if (fromMap == null && live == null) { Log.i("KiteTrace", "waze browse: both failed (Waze: ${Waze.lastStatus?.summary ?: "no answer"}; ${WazeWeb.note})"); wazeFailedAt = now(); return@launch }
            val merged = linkedMapOf<String, WazeAlert>()
            for (a in (fromMap ?: emptyList()) + (live ?: emptyList())) merged[a.id] = a
            val found = merged.values.toList()
            Log.i("KiteTrace", "waze browse: live map ${fromMap?.size ?: "failed"}, drivers' reports ${if (askLive) live?.size ?: "failed" else "not asked"}" +
                if (fromMap == null) " (Waze: ${Waze.lastStatus?.summary ?: "no answer"}; ${WazeWeb.note})" else "")
            wazeAlerts = found
            wazeBox = if (live != null) liveBox else box
            wazeAt = now()
            WazeHistory.record(found)
            model.wazeLiveCount = found.count { model.settings.shows(it) }
            model.updateAreaRisk(found)
            render()
        }
    }

    private var railRequestedBox: RailBox? = null

    /** Fetch and publish a bounded rail overlay after camera motion settles. */
    fun loadRail(m: MapLibreMap) {
        if (!model.settings.transitLines || model.isGuiding || viewportMoving ) return
        val camera = model.visibleCamera?.invoke() ?: m.cameraPosition
        if (camera.zoom < 11.2) return
        val center = camera.target?.kite() ?: return
        val z = camera.zoom.toInt().coerceIn(11, 14)
        val radiusMeters = (6_500.0 / 2.0.pow((camera.zoom - 12.0).coerceAtLeast(0.0))).coerceIn(1_800.0, 9_000.0)
        val bounds = OutdoorData.bounds(center, radiusMeters)
        val latMargin = ((bounds.n - bounds.s) * 0.5).coerceIn(0.012, 0.085)
        val lonMargin = ((bounds.e - bounds.w) * 0.5).coerceIn(0.016, 0.14)
        fun covers(box: RailBox): Boolean =
            center.lat in (box.s + latMargin * 0.20)..(box.n - latMargin * 0.20) &&
                center.lng in (box.w + lonMargin * 0.20)..(box.e - lonMargin * 0.20) && abs(z - box.z) < 3
        if (railBox?.let(::covers) == true) return
        if (railRequestedBox?.let(::covers) == true && (railFetch?.isActive == true || now() < railRetryAt)) return
        val box = RailBox((center.lat - latMargin).coerceAtLeast(-85.0), (center.lng - lonMargin).coerceAtLeast(-180.0),
            (center.lat + latMargin).coerceAtMost(85.0), (center.lng + lonMargin).coerceAtMost(180.0), z)
        if (box.s >= box.n || box.w >= box.e) return
        railFetch?.cancel()
        railRequestedBox = box
        railFetch = scope.launch {
            val lines = try {
                Transitous.lines(box.s, box.w, box.n, box.e, z)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val features = if (lines != null) withContext(Dispatchers.Default) {
                var budget = if (z <= 12) 1_600 else 2_800
                buildList<Feature> {
                    for (line in lines) {
                        for (piece in Transitous.trackPieces(line.points, box.s, box.w, box.n, box.e)) {
                            if (budget < 2 || size >= 90) return@buildList
                            val points = Overpass.thinTo(piece, min(budget, if (z <= 12) 32 else 56))
                            budget -= points.size
                            if (points.size >= 2) add(polyline(points, mapOf("color" to hex(line.color),
                                "colorNight" to hex(NavigationDrawing.nightTransit(line.color)))))
                        }
                    }
                }
            } else null
            if (map !== m || railRequestedBox != box || !model.settings.transitLines) return@launch
            railRetryAt = now() + if (features == null) 3_500 else 1_200
            if (features != null) {
                railBox = box
                railFeatures = features
                if (viewportMoving) railPublishPending = true else setShape(m.style, "vela-rail", features)
            } else {
                queueViewportRefresh(delayMillis = 3_600)
            }
        }
    }

    private var railPublishPending = false

    private fun cells(m: MapLibreMap, done: Set<String>): List<Pair<Int, Int>>? {
        val b = m.projection.visibleRegion.latLngBounds; val cell = 0.1
        val y0 = floor(b.latitudeSouth / cell).toInt(); val y1 = floor(b.latitudeNorth / cell).toInt()
        val x0 = floor(b.longitudeWest / cell).toInt(); val x1 = floor(b.longitudeEast / cell).toInt()
        if (y1 < y0 || x1 < x0 || (y1 - y0 + 1) * (x1 - x0 + 1) > 12) return null
        val missing = mutableListOf<Pair<Int, Int>>()
        for (y in y0..y1) for (x in x0..x1) if (!done.contains("$y,$x")) missing.add(y to x)
        return missing.ifEmpty { null }
    }

    /** Separate OSM surveillance layer, opt-in; bounded to the same cells as camera lookups. */
    fun loadSurveillance(m: MapLibreMap) {
        if (!model.settings.surveillanceCameras || m.cameraPosition.zoom < 12 || surveillanceFetch != null) return
        val missing = cells(m, surveillanceCells) ?: return
        val ys = missing.map { it.first }; val xs = missing.map { it.second }; val cell = 0.1
        surveillanceFetch = scope.launch {
            val found = runCatching { SurveillanceCameras.inBox(ys.min() * cell, xs.min() * cell, (ys.max() + 1) * cell, (xs.max() + 1) * cell) }.getOrNull()
            surveillanceFetch = null
            if (map !== m) return@launch
            if (found == null) { delay(30_000); if (map === m) loadSurveillance(m); return@launch }
            missing.forEach { surveillanceCells.add("${it.first},${it.second}") }
            found.forEach { surveillance[it.id] = it }
            render(); loadSurveillance(m)
        }
    }

    /** Ask Overpass for the cameras in view, a few 0.1° cells at a time, each cell once. */
    fun loadCameras(m: MapLibreMap) {
        val s = model.settings
        if (!(s.showBrowsingSpeedCameras || s.mapPlateCameras) || m.cameraPosition.zoom < 12 || cameraFetch != null) return
        val missing = cells(m, cameraCells) ?: return
        val ys = missing.map { it.first }; val xs = missing.map { it.second }; val cell = 0.1
        cameraFetch = scope.launch {
            val found = runCatching { Overpass.cameras(ys.min() * cell, xs.min() * cell, (ys.max() + 1) * cell, (xs.max() + 1) * cell, true, true) }.getOrNull()
            cameraFetch = null
            if (map !== m) return@launch
            if (found == null) { delay(30_000); if (map === m) loadCameras(m); return@launch }
            missing.forEach { cameraCells.add("${it.first},${it.second}") }
            found.forEach { cameras[it.id] = it }
            render(); loadCameras(m)
        }
    }

    /** Waze's speed cameras for what's on screen, once zoomed in to a town; each piece of its map once a week. */
    fun loadWazeCameras(m: MapLibreMap) {
        val s = model.settings
        WazeCameras.enabled = s.wazeOn
        if (!s.showBrowsingSpeedCameras || !s.wazeOn || m.cameraPosition.zoom < 13 || wazeCameraFetch != null) return
        val b = m.projection.visibleRegion.latLngBounds
        wazeCameraFetch = scope.launch {
            val fresh = runCatching { WazeCameras.load(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast) }.getOrDefault(false)
            wazeCameraFetch = null
            if (fresh) render()
        }
    }

    private var shownMeasurement: Pair<LatLng, LatLng>? = null
    private fun renderMeasure(style: Style?) {
        val measure = model.measurement
        if (measure == shownMeasurement) return
        shownMeasurement = measure
        setShape(style, "kite-measure", measure?.let { (a, b) -> listOf(polyline(listOf(a, b)), point(a), point(b)) }.orEmpty())
    }

    private fun renderCityBoundary(style: Style?) {
        val area = model.highlightedArea?.takeUnless {
            model.isGuiding || model.directions?.destination?.id?.let { id -> id != model.selected?.id } == true
        }
        val key = area?.placeId
        if (renderedCityBoundary && key == shownCityBoundaryId) return
        renderedCityBoundary = style != null || scenery?.ready == true
        shownCityBoundaryId = key
        val features = area?.rings?.mapNotNull { ring ->
            if (ring.size < 4) return@mapNotNull null
            Feature.fromGeometry(Polygon.fromLngLats(listOf(ring.map { Point.fromLngLat(it.lng, it.lat) })))
        }.orEmpty()
        setShape(style, "kite-city-boundary", features)
    }

    private var badgeColors = MapIcons.BadgeColors.FALLBACK
    private val mapBadges = LinkedHashMap<String, android.graphics.Bitmap>()
    private val classicBadges = mutableSetOf<String>()

    fun setBadgeColors(colors: MapIcons.BadgeColors) {
        if (badgeColors == colors) return
        badgeColors = colors
        shownStopPins = null
        shownResultSelections.clear()
        lastRouteBadges = null
        lastResultsKey = ""
        lastResultPinsKey = null
        lastRouteKey = ""; lastRouteGeomKey = ""; lastArrowKey = ""
        render()
    }

    private fun badge(style: Style?, label: String, selected: Boolean, numbered: Boolean): String =
        mapBadge(style, "kite-badge-${badgeColors.hashCode()}-${label.hashCode()}-$selected-$numbered") {
            MapIcons.mapBadge(label, selected, badgeColors, numbered)
        }

    private fun placeResultBadge(
        style: Style?, label: String, selected: Boolean, icon: String, price: String? = null, cluster: Boolean = false,
    ): String = mapBadge(style, "kite-result-${badgeColors.hashCode()}-$icon-$label-$selected-$cluster-${price.hashCode()}") {
        MapIcons.resultBadge(label, selected, cluster, badgeColors, icon, price)
    }

    private fun resultIcon(place: Place): String =
        if (FuelPrices.isStation(place)) "search-cat-gas" else MapIcons.searchName(place)

    private fun mapBadge(style: Style?, id: String, draw: () -> android.graphics.Bitmap): String {
        val image = mapBadges.getOrPut(id) {
            if (mapBadges.size >= 300) {
                val evicted = mapBadges.keys.first()
                mapBadges.remove(evicted)
                if (classicBadges.remove(evicted)) style?.removeImage(evicted)
            }
            draw()
        }
        if (style != null && classicBadges.add(id)) style.addImage(id, image)
        scenery?.addBadge(id, image)
        return id
    }

    private fun publishResultSelection(style: Style?, id: String, selected: Feature?) {
        if (shownResultSelections.containsKey(id) && selected == shownResultSelections[id]) return
        shownResultSelections[id] = selected
        val collection = FeatureCollection.fromFeatures(listOfNotNull(selected))
        if (style != null && style.isFullyLoaded && !standardVisible) {
            runCatching { (style.getSource(id) as? GeoJsonSource)?.setGeoJson(collection) }
        }
        scenery?.updatePositionOverlay(id, collection.toJson())
    }

    private fun fuelBubblePrice(place: Place, quotes: Map<String, FuelPrices.Quote>): String? {
        if (!FuelPrices.isStation(place)) return null
        val quote = quotes[place.id]
        val raw = quote?.labels?.firstOrNull()
            ?: place.fuelPrice.takeUnless { AppSettings.noGoogle }
            ?: return null
        val compact = raw
            .replace(Regex("^Ø\\s*ČR\\s*(?:N95|Nafta|E10|E5)\\s*", RegexOption.IGNORE_CASE), "Ø ")
            .replace(Regex("^(?:N95|Nafta|Diesel|E10|E5|Petrol)\\s+", RegexOption.IGNORE_CASE), "")
            .replace("/L", "")
            .replace("p ", "p")
            .trim()
        return compact.take(12)
    }

    fun refreshStopSelection() {
        val style = map?.style?.takeIf { styleReady }
        if (style != null || scenery?.ready == true) renderStopPins(style)
    }

    private fun stopCalloutMapBadge(
        style: Style?, place: Place, price: String?, detourMin: Int?, selected: Boolean, isFuel: Boolean,
    ): String = mapBadge(
        style,
        "kite-stop-callout-${badgeColors.hashCode()}-${place.id}-${price.hashCode()}-$detourMin-$selected-$isFuel",
    ) {
        MapIcons.stopCalloutBadge(place.name, place.rating, price, detourMin, selected, badgeColors, isFuel)
    }

    private fun renderStopPins(style: Style?, zoom: Int = resultPinZoom()) {
        val search = model.stopSearch
        val results = search?.visibleResults.orEmpty()
        val selected = search?.selected?.place?.id.takeUnless { search?.overview == true }
        val quotes = search?.fuelQuotes.orEmpty()
        val detours = search?.detours.orEmpty()
        val isFuel = search != null && (OutdoorData.kind(search.query) == "fuel" || FuelPrices.isFuelRequest(search.query))
        val badgeStyle = AppSettings.stopPinBadgeStyle
        val key = StopPinKey(results, quotes, detours, isFuel, zoom, badgeStyle)
        val activeIndex = results.indexOfFirst { it.place.id == selected }
        fun feature(index: Int, active: Boolean, rank: Int): Feature {
            val place = results[index].place
            val price = fuelBubblePrice(place, quotes)
            val detourMin = detours[place.id]?.let { kotlin.math.ceil(it / 60.0).toInt() }
            val icon = when (badgeStyle) {
                StopPinBadgeStyle.CALLOUT_CARD -> stopCalloutMapBadge(style, place, price, detourMin, active, isFuel)
                StopPinBadgeStyle.COMPACT_PRICE -> placeResultBadge(style, rank.toString(), active, resultIcon(place), price)
                StopPinBadgeStyle.CLASSIC_PIN -> placeResultBadge(style, rank.toString(), active, resultIcon(place), null)
            }
            return point(place.location, mapOf("id" to place.id, "icon" to icon, "priority" to -index))
        }
        if (shownStopPins != key) {
            shownStopPins = key
            val ranks = search?.results?.mapIndexed { index, candidate -> candidate.place.id to index + 1 }?.toMap().orEmpty()
            val (clusters, hidden) = resultClusterFeatures(style, results.map { it.place }, zoom,
                stopPinClusters, fuel = isFuel, keepVisible = activeIndex)
            setShape(style, StopSearch.PINS, clusters + results.indices.filter { it !in hidden }.map { index ->
                feature(index, false, ranks[results[index].place.id] ?: index + 1)
            })
        }
        publishResultSelection(style, STOP_SELECTED, activeIndex.takeIf { it >= 0 }?.let {
            feature(it, true, (search?.results?.indexOf(results[it]) ?: it) + 1)
        })
    }

    private fun renderResults(style: Style?, zoom: Int = resultPinZoom()) {
        val showList = model.directions == null && !model.isGuiding
        val list = if (showList) model.visibleResults else emptyList()
        val directions = model.directions.takeIf { model.nav == null }
        val plan = directions?.orderedPlaces()
        val here = model.userLatLng
        val target = model.mapNavigator?.destination ?: model.transitGuidance?.destination ?:
            if (plan != null) plan.last() else model.selected
        val destination = target?.location ?: here.takeIf { plan != null }
        val origin = plan?.let { it.first()?.location ?: here.takeUnless { directions.missingOrigin } }
        val stops = model.nav?.stops ?: plan?.drop(1)?.dropLast(1)?.filterNotNull().orEmpty()
        val pickedPlace = plan == null && !model.isGuiding && target != null && target.id == model.selected?.id
        fun cell(at: LatLng?) = at?.let { "${(it.lat * 7000).toInt()},${(it.lng * 7000).toInt()}" }
        val destinationKey = "${target?.id}:${cell(destination)}:$pickedPlace"
        val numbered = OutdoorData.kind(model.query) == "fuel" || FuelPrices.isFuelRequest(model.query)
        val fuelQuotes = model.searchFuelQuotes
        val pickedResult = target?.id?.takeIf { pickedPlace && model.streetView == null && list.any { p -> p.id == it } }
        val activeResult = list.indexOfFirst { it.id == pickedResult }.takeIf { it >= 0 }
        val pinsKey = ResultPinsKey(list, zoom, numbered, fuelQuotes)
        if (lastResultPinsKey != pinsKey) {
            lastResultPinsKey = pinsKey
            val (clusters, hidden) = resultClusterFeatures(style, list, zoom, browsePinClusters, fuel = numbered, keepVisible = activeResult ?: -1)
            setShape(style, "vela-results", clusters + list.mapIndexedNotNull { i, p ->
                if (i in hidden) return@mapIndexedNotNull null
                val isFuel = FuelPrices.isStation(p)
                val rating = p.rating?.let { String.format(java.util.Locale.US, "%.1f", it) }
                val icon = placeResultBadge(style, (i + 1).toString(), false, resultIcon(p), fuelBubblePrice(p, fuelQuotes))
                val label = if (isFuel) "" else listOfNotNull(p.name, rating).joinToString("\n")
                point(p.location, mapOf("id" to p.id, "icon" to icon, "label" to label, "rank" to -i))
            })
        }
        publishResultSelection(style, SEARCH_SELECTED, activeResult?.let { i ->
            point(list[i].location, mapOf("id" to list[i].id, "icon" to
                placeResultBadge(style, (i + 1).toString(), true, resultIcon(list[i]), fuelBubblePrice(list[i], fuelQuotes))))
        })
        val key = "$destinationKey|${model.streetView != null}|${cell(origin)}|${stops.joinToString(",") { it.id }}|$numbered|$pickedResult"
        if (key == lastResultsKey) return
        lastResultsKey = key
        val sel = mutableListOf<Feature>()
        if (destination != null && model.streetView == null && activeResult == null) {
            sel.add(point(destination, mapOf("id" to (target?.id ?: "destination"), "icon" to "pin-selected",
                "anchor" to "bottom", "label" to (target?.name ?: "Your location"))))
        }
        stops.forEachIndexed { i, stop ->
            val stopIcon = if (stops.size >= 2 || model.lastOutingPlan != null) {
                placeResultBadge(style, (i + 1).toString(), true, resultIcon(stop))
            } else "pin-stop"
            sel.add(point(stop.location, mapOf("id" to "stop$i", "icon" to stopIcon, "anchor" to "center", "label" to "${i + 1}. ${stop.name}")))
        }
        origin?.let { sel.add(point(it, mapOf("id" to "origin", "icon" to "pin-origin", "anchor" to "center", "label" to ""))) }
        setShape(style, "vela-selected", sel)
    }

    private var badgeRoutes: List<Route> = emptyList()
    private var badgeAnchors = emptyList<List<LatLng>>()
    private var badgeAnchorJob: Job? = null
    private var badgeLabels = emptyList<String>()
    private var badgeWidths = emptyList<Float>()
    private data class BadgeLayout(val id: String, val selected: Int, val colors: MapIcons.BadgeColors, val placements: List<RouteBadges.Placement>)
    private var lastRouteBadges: BadgeLayout? = null
    private var lastBadgeLayoutAt = 0L

    fun refreshRouteBadges() {
        val plan = model.directions?.takeIf { it.route != null && !model.isGuiding } ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBadgeLayoutAt < 90) return
        lastBadgeLayoutAt = now
        renderRouteBadges(map?.style?.takeIf { styleReady }, plan)
    }

    private fun renderRouteBadges(style: Style?, plan: DirectionsState) {
        val routes = plan.current
        val visible = view ?: return
        if (badgeRoutes !== routes) {
            badgeRoutes = routes
            badgeAnchors = emptyList()
            badgeLabels = routes.map { Fmt.duration(it.durationSeconds) }
            badgeWidths = badgeLabels.map(MapIcons::badgeWidth)
            lastRouteBadges = null
            setShape(style, "vela-route-bubbles", emptyList())
            badgeAnchorJob?.cancel()
            badgeAnchorJob = scope.launch {
                val anchors = withContext(Dispatchers.Default) { RouteBadges.anchors(routes) }
                if (badgeRoutes !== routes || model.directions?.current !== routes) return@launch
                badgeAnchors = anchors
                render()
            }
        }
        if (badgeAnchors.isEmpty() || viewportMoving) return
        val density = context.resources.displayMetrics.density
        val height = visible.height / density.toDouble()
        val width = visible.width / density.toDouble()
        val top = if (model.routePreviewCompact || model.detent == SheetDetent.FULL) min(108.0, height * 0.20) else min(150.0, height * 0.24)
        val (peek, half) = app.kite.ui.roadPlannerStops(height.toFloat(), model.routePreviewHeaderDp, top.toFloat())
        val bottom = height - (if (model.detent == SheetDetent.PEEK) peek else half).toDouble() - 10.0
        val bounds = RouteBadges.Bounds(12.0, top, width - 12.0, max(bottom, top + 44.0))
        val native = scenery?.takeIf { it.ready }
        val tags = badgeAnchors.mapIndexed { i, anchors ->
            anchors.map { at ->
                val (x, y) = native?.screenPoint(at) ?: map?.projection?.toScreenLocation(at.ml())
                    ?.let { it.x.toDouble() to it.y.toDouble() } ?: (0.0 to 0.0)
                RouteBadges.Tag(x / density, y / density, badgeWidths[i].toDouble(), 36.0)
            }
        }
        val placements = RouteBadges.place(tags, bounds, plan.selected)
        val key = BadgeLayout(routes.joinToString { it.id }, plan.selected, badgeColors, placements)
        if (lastRouteBadges == key) return
        lastRouteBadges = key
        setShape(style, "vela-route-bubbles", routes.mapIndexed { i, route ->
            val selected = route.id == plan.route?.id
            val (anchor, offset) = placements[i]
            point(badgeAnchors[i][anchor], mapOf("icon" to badge(style, badgeLabels[i], selected, numbered = false),
                "priority" to if (selected) routes.size else i, "idx" to i)).apply {
                addProperty("offset", com.google.gson.JsonArray().apply { add(offset.x); add(offset.y) })
            }
        })
    }

    private var routeGeometry: List<LatLng>? = null
    private var routeDistances = DoubleArray(0)
    private var routeDisplayShape: NavigationDrawing.RouteShape? = null
    private var routeContext = ""
    private var lastRouteGeomKey = ""
    private var lastTrafficKey = ""
    private var lastArrowKey = ""
    private var activeRouteSliceStart = 0.0
    private var activeRouteSliceGeo = DoubleArray(0)
    private var activeRouteSliceMerc = DoubleArray(0)
    private var lastAppliedTrim = -1.0
    private var bubblesCleared = true

    private fun applyRouteTrim(alongMeters: Double?) {
        val trim = if (alongMeters == null || model.mapNavigator == null ||
            model.navigatingStep != null || model.transitGuidance?.overviewing == true
        ) 0.0 else RouteTrim.trimFraction(alongMeters, activeRouteSliceStart, activeRouteSliceGeo, activeRouteSliceMerc)
        if (abs(trim - lastAppliedTrim) < 0.00003 && (trim > 0.0 || lastAppliedTrim == 0.0)) return
        lastAppliedTrim = trim
        scenery?.setRouteTrim(trim)
        val st = map?.style?.takeIf { styleReady }
        if (st != null && !standardVisible) applyMapLibreRouteTrim(st, trim)
    }

    private fun applyMapLibreRouteTrim(style: Style, trim: Double) {
        val routeRgb = Color.parseColor(mapPalette[MapColor.ROUTE])
        val edgeRgb = Color.rgb(Color.red(routeRgb) / 3, Color.green(routeRgb) / 3, Color.blue(routeRgb) / 3)
        fun gradient(col: Int): Expression = if (trim <= 0.0002) {
            interpolate(linear(), lineProgress(), stop(0.0, color(col)), stop(1.0, color(col)))
        } else {
            val t = trim.coerceIn(0.0005, 0.9990)
            val t2 = (t + 0.0003).coerceAtMost(0.9998)
            interpolate(
                linear(),
                lineProgress(),
                stop(0.0, color(Color.TRANSPARENT)),
                stop(t, color(Color.TRANSPARENT)),
                stop(t2, color(col)),
                stop(1.0, color(col)),
            )
        }
        (style.getLayer("vela-route-line") as? LineLayer)?.setProperties(lineGradient(gradient(routeRgb)))
        (style.getLayer("vela-route-edge") as? LineLayer)?.setProperties(lineGradient(gradient(edgeRgb)))
    }
    private var renderedTransitPreview: TransitStepPreview? = null
    private var transitStopsKey: List<Any?>? = null
    private var visiblePathSection: Pair<String, Valhalla.PathSection>? = null

    private var vehicleKey = ""
    private fun renderRoutes(style: Style?) {
        var alts = emptyList<Route>()
        var main: Route? = null
        var from = 0.0
        val n = model.mapNavigator
        val d = model.directions
        val session = model.transitGuidance
        val overview = session?.overviewing == true
        val navAlternative = model.navAlternativePreview
        if (n != null && !overview) { main = n.route; from = n.progress?.alongMeters ?: 0.0 }
        else if (d != null && session == null) { main = d.route; alts = d.current.filter { it.id != main?.id } }
        if (navAlternative != null && n != null) alts = model.navAlternatives.orEmpty().sortedBy { it.id == navAlternative.id }
        val trip = if (session != null) session.trip else if (n == null) d?.pickedTrip ?: model.departurePreview else null
        val transitPreview = model.transitStepPreview?.takeIf {
            it.tripId == trip?.id && (session == null || overview)
        }
        val vehicleKeyNow = "${trip?.id}|${model.transitLive.hashCode()}|${model.departureEstimate}"
        if (vehicleKey != vehicleKeyNow) {
            vehicleKey = vehicleKeyNow
            setShape(style, TRANSIT_VEHICLES, trip?.rides.orEmpty().distinctBy { it.tripId }.mapNotNull { leg ->
                val report = model.transitLive[leg.tripId]
                if (report?.cancelled == true) return@mapNotNull null
                val at = report?.position ?: model.departureEstimate?.takeIf { trip?.id == model.departurePreview?.id }
                    ?: return@mapNotNull null
                if (!at.isWebMercatorCoordinate()) return@mapNotNull null
                point(at, mapOf("color" to hex(leg.mapColor), "line" to leg.line, "trip" to trip?.id,
                    "icon" to "transit-vehicle-${leg.vehicle.name}", "vehicle" to leg.vehicle.name, "estimated" to (report?.gps != true)))
            })
        }
        val keyForStops = listOf(trip?.id, session?.legIndex, session?.phase, overview, transitPreview)
        if (transitStopsKey != keyForStops) {
            transitStopsKey = keyForStops
            val rideLegs = when {
                transitPreview != null -> listOf(transitPreview.leg).filterNot { it.isWalk }
                overview || session == null -> trip?.rides.orEmpty()
                else -> listOfNotNull(session.leg?.takeUnless { it.isWalk })
            }
            val pins = rideLegs.flatMap { leg ->
                leg.calls.mapIndexed { idx, call ->
                    val endpoint = idx == 0 || idx == leg.calls.lastIndex
                    Triple(call, leg, endpoint)
                }
            }.filter { (stop, _, _) -> stop.at.isWebMercatorCoordinate() && (stop.at.lat != 0.0 || stop.at.lng != 0.0) }
                .distinctBy { it.first.at }
            setShape(style, RIDE_STOPS, pins.map { (stop, leg, endpoint) ->
                val tint = leg.mapColor
                point(stop.at, mapOf("name" to stop.name, "stopId" to stop.stopId, "mode" to leg.mode, "color" to hex(tint),
                    "colorNight" to hex(NavigationDrawing.nightTransit(tint)), "endpoint" to endpoint, "selected" to (stop.at == transitPreview?.stop)))
            })
        }
        val traffic = n?.roadTraffic ?: main?.trafficSpans.orEmpty().takeIf { AppSettings.mapTraffic }.orEmpty()
        val context = "${trip?.id}|${model.transitShapeVersion}|${session?.legIndex}|$overview|${main?.id}|${alts.joinToString { it.id }}|${navAlternative?.id}"
        val follows = n?.following == true
        val highlight = model.pathSectionHighlight.takeIf { main != null && it?.first == main.id }
        if (visiblePathSection != highlight || routeContext.isEmpty()) {
            visiblePathSection = highlight
            val points = highlight?.second?.let { section -> main?.let { Geo.slice(it.polyline, section.from, section.to) } }.orEmpty()
            setShape(style, "kite-path-section", if (points.size >= 2) listOf(polyline(points)) else emptyList())
        }
        val turnStyle = AppSettings.routeArrowStyle
        val routeLength = main?.distanceMeters ?: 0.0
        val stopSearch = model.stopSearch != null
        val sliceWindow = n != null && navAlternative == null && !stopSearch &&
            (follows || model.navigatingStep != null) && routeLength > 60_000.0
        // Keep the full route loaded up to 60 km so panning or previewing steps never re-uploads or flickers the line.
        val anchorMeters = if (model.navigatingStep != null) model.navigatingStep!!.alongMeters else from
        val geomBucket = if (sliceWindow) (anchorMeters / 8_000.0).toInt() else 0
        val geomKey = "$context|$geomBucket|$sliceWindow|$stopSearch"
        val inJamBucket = if (n != null && model.navigatingStep == null && !overview &&
            traffic.any { it.level > 0 && it.startMeters + it.lengthMeters > from - 30.0 && it.startMeters < from + 30.0 }
        ) (from / 6.0).toInt() else -1
        val trafficKey = "$geomKey|${traffic.hashCode()}|$inJamBucket"
        val arrowBucket = if (n != null) (from / if (n.route.mode == TravelMode.WALK) 10 else 25).toInt() else 0
        val guideArrow = follows && !stopSearch && navAlternative == null
        val arrowKey = "$guideArrow|$turnStyle|${main?.id}|${model.plannedStep?.alongMeters}|${model.navigatingStep?.alongMeters}|$arrowBucket|${n?.paused}|${n?.nextManeuver?.alongMeters}"
        val previewGeometry = transitPreview?.let { if (it.stop == null) it else it.copy(stop = null) }
        val contextChanged = routeContext != context || renderedTransitPreview != previewGeometry
        val geomChanged = geomKey != lastRouteGeomKey || contextChanged
        val trafficChanged = trafficKey != lastTrafficKey || geomChanged
        val arrowChanged = arrowKey != lastArrowKey || contextChanged
        if (!geomChanged && !trafficChanged && !arrowChanged) {
            if (n == null && d?.route != null && !viewportMoving) renderRouteBadges(style, d)
            applyRouteTrim(if (n != null && model.navigatingStep == null && !overview) (model.glide.visualAlong ?: from) else null)
            return
        }
        if (contextChanged) {
            routeContext = context
            renderedTransitPreview = previewGeometry
            setShape(style, "vela-route-alt", alts.map {
                polyline(it.polyline, mapOf("idx" to d?.current?.indexOf(it),
                    "routeId" to it.id.takeIf { navAlternative != null }, "comparing" to (navAlternative != null), "preview" to (it.id == navAlternative?.id)))
            })
            val selectedIndex = transitPreview?.plannerLegIndex
            val legs = when {
                selectedIndex != null -> trip?.legs.orEmpty().mapIndexed { index, leg ->
                    val focused = index == selectedIndex
                    if (focused) Triple(transitPreview.leg, transitPreview.path, true)
                    else Triple(leg, leg.path, false)
                }.sortedBy { it.third }
                transitPreview != null -> listOf(Triple(transitPreview.leg, transitPreview.path, true))
                session != null && !overview -> trip?.legs?.drop(session.legIndex).orEmpty().map { Triple(it, it.path, true) }
                else -> trip?.legs.orEmpty().map { Triple(it, it.path, true) }
            }
            setShape(style, "vela-transit", legs.filter { it.second.size >= 2 }.map { (leg, path, focused) ->
                polyline(path, mapOf("walk" to if (leg.isWalk) 1 else 0, "color" to hex(leg.mapColor),
                    "colorNight" to hex(NavigationDrawing.nightTransit(leg.mapColor)), "opacity" to if (focused) 1.0 else 0.54))
            })
        }
        val r = main
        if (r == null) {
            lastRouteGeomKey = ""
            lastTrafficKey = ""
            lastArrowKey = ""
            activeRouteSliceStart = 0.0
            activeRouteSliceGeo = DoubleArray(0)
            activeRouteSliceMerc = DoubleArray(0)
            applyRouteTrim(null)
            lastRouteBadges = null
            bubblesCleared = true
            for (id in listOf("vela-route", "vela-route-traffic", "vela-route-bubbles", "vela-turn-arrow", "vela-turn-head", "vela-next-road")) setShape(style, id, emptyList())
            lastHeadKey = ""; lastNextRoadKey = ""
            return
        }
        if (routeGeometry !== r.polyline) {
            routeGeometry = r.polyline
            routeDistances = Geo.cumulative(r.polyline)
            routeDisplayShape = null
        }
        val driveShape = if (n != null && r.mode == TravelMode.DRIVE)
            routeDisplayShape ?: NavigationDrawing.exitShape(r.polyline, routeDistances, r.maneuvers).also { routeDisplayShape = it }
        else null
        val line = driveShape?.points ?: r.polyline
        val cum = driveShape?.distances ?: routeDistances
        val total = cum.lastOrNull() ?: return
        val sliceStart = if (sliceWindow) (geomBucket * 8_000.0 - 2_000.0).coerceAtLeast(0.0) else 0.0
        val to = if (sliceWindow) min(total, sliceStart + 36_000.0) else total
        val googleDrive = n != null && r.source == "google" && r.mode == TravelMode.DRIVE
        if (geomChanged) {
            lastRouteGeomKey = geomKey
            val ahead = if (sliceStart > 1 || to < total) Geo.slice(line, sliceStart, to, cum) else line
            activeRouteSliceStart = sliceStart
            activeRouteSliceGeo = Geo.cumulative(ahead)
            activeRouteSliceMerc = RouteTrim.mercatorCumulative(ahead)
            lastAppliedTrim = -1.0
            setShape(style, "vela-route", if (ahead.size >= 2) listOf(polyline(ahead, mapOf("googleDrive" to googleDrive, "comparing" to (navAlternative != null)))) else emptyList())
        }
        if (trafficChanged) {
            lastTrafficKey = trafficKey
            val trafficStart = if (n != null && model.navigatingStep == null && !overview) max(sliceStart, from) else sliceStart
            setShape(style, "vela-route-traffic", RouteTrafficPaint.ranges(trafficStart, to, traffic).mapNotNull { range ->
                if (range.level == 0 || navAlternative != null) return@mapNotNull null
                val piece = Geo.slice(line, range.from, range.to, cum)
                if (piece.size >= 2) polyline(piece, mapOf("level" to range.level, "googleDrive" to googleDrive)) else null
            })
        }
        applyRouteTrim(if (n != null && model.navigatingStep == null && !overview) (model.glide.visualAlong ?: from) else null)
        if (arrowChanged) {
            lastArrowKey = arrowKey
            val preview = if (n != null) model.navigatingStep else model.plannedStep
            val m = preview ?: n?.takeIf { guideArrow && !it.paused }?.nextManeuver
            val p = n?.progress
            var arrow = emptyList<Feature>()
            var head: Pair<LatLng, Double>? = null
            var nextRoad: Pair<LatLng, String>? = null
            val arrowRange = if (m != null && NavigationDrawing.isExitApproach(m)) 950 else 600
            if (m != null && m.type != ManeuverType.ARRIVE && m.type != ManeuverType.DEPART &&
                m.type != ManeuverType.STRAIGHT && (preview != null || p != null &&
                    m.alongMeters - p.alongMeters < arrowRange)) {
                val isExit = NavigationDrawing.isExitApproach(m)
                var end = m.alongMeters + if (isExit) 78 else 40
                if (isExit) r.maneuvers.firstOrNull { !it.silent && it.alongMeters > m.alongMeters + 5 }?.let {
                    end = min(end, it.alongMeters)
                }
                if (m.type == ManeuverType.ROUNDABOUT) {
                    r.maneuvers.firstOrNull { it.leavesRoundabout && it.alongMeters > m.alongMeters }?.let {
                        if (it.alongMeters - m.alongMeters < 250) end = it.alongMeters + 40
                    }
                }
                val approach = NavigationDrawing.arrowStart(m, r.laneApproaches, n?.speedMps ?: 0.0)
                val a = max(approach, if (preview == null) from else 0.0)
                val b = min(end, total)
                val shaft = Geo.slice(line, a, b, cum)
                if (shaft.size >= 2) {
                    val tip = shaft.last(); val prev = Geo.point(line, max(a, b - 4), cum)
                    arrow = listOf(polyline(shaft, mapOf("part" to "shaft", "width" to (turnStyle.width * 0.68),
                        "fill" to turnStyle.resolvedFill(turnArrowAccentHex), "edge" to turnStyle.resolvedEdge(turnArrowAccentHex))))
                    head = tip to Geo.bearing(prev, tip)
                }
                nextRoadName(m)?.let { nextRoad = Geo.point(line, min(end + 55, total), cum) to it }
            }
            setShape(style, "vela-turn-arrow", arrow)
            val headKey = head?.let { (t, b) -> String.format(java.util.Locale.US, "%.6f,%.6f,%.0f,%s", t.lat, t.lng, b, turnStyle) } ?: ""
            if (headKey != lastHeadKey) {
                lastHeadKey = headKey
                setShape(style, "vela-turn-head", head?.let { (t, b) -> listOf(point(t, mapOf("bearing" to b, "icon" to turnStyle.sprite, "scale" to NavigationDrawing.TURN_HEAD_SCALE))) } ?: emptyList())
            }
            val nextRoadKey = nextRoad?.let { (at, name) -> String.format(java.util.Locale.US, "%.6f,%.6f,%s", at.lat, at.lng, name) } ?: ""
            if (nextRoadKey != lastNextRoadKey) {
                lastNextRoadKey = nextRoadKey
                setShape(style, "vela-next-road", nextRoad?.let { (at, name) -> listOf(point(at, mapOf("label" to name))) } ?: emptyList())
            }
        }
        if (n != null || d == null) {
            if (!bubblesCleared || lastRouteBadges != null) {
                lastRouteBadges = null
                bubblesCleared = true
                setShape(style, "vela-route-bubbles", emptyList())
            }
        } else {
            bubblesCleared = false
            renderRouteBadges(style, d)
        }
    }

    private var lastCruiseBearing: Double = Double.NaN

    private fun renderPuck(style: Style?) {
        if (model.mapNavigator != null) {
            if (lastPuckKey.startsWith("cruise:")) {
                scenery?.updatePositionOverlay(NavGlide.PUCK, null)
                setShape(style, NavGlide.PUCK, emptyList())
            }
            lastPuckKey = "nav"
            return
        }
        val fix = LocationService.last.takeIf { model.cruise != null }
        if (fix == null) {
            if (lastPuckKey.startsWith("cruise:")) {
                scenery?.updatePositionOverlay(NavGlide.PUCK, null)
                setShape(style, NavGlide.PUCK, emptyList())
            }
            lastPuckKey = ""
            return
        }
        if (fix.courseKnown && fix.speed > 0.6) {
            lastCruiseBearing = fix.course
        } else if (lastCruiseBearing.isNaN()) {
            lastCruiseBearing = model.visibleCamera?.invoke()?.bearing ?: map?.cameraPosition?.bearing ?: 0.0
        }
        val bearing = lastCruiseBearing
        val marker = AppSettings.driveMarker.mapSprite
        val key = "cruise:${fix.timeMillis}:${bearing.toInt()}:$marker"
        if (key == lastPuckKey) return
        val feature = point(fix.coord, mapOf("icon" to marker, "bearing" to bearing))
        val fc = FeatureCollection.fromFeatures(listOf(feature))
        scenery?.updatePositionOverlay(NavGlide.PUCK, fc.toJson())
        if (!standardVisible) {
            (style?.getSourceAs<GeoJsonSource>(NavGlide.PUCK))?.setGeoJson(fc)
        }
        lastPuckKey = key
    }

    // Gestures

    private fun box(m: MapLibreMap, p: org.maplibre.android.geometry.LatLng): RectF {
        val pt: PointF = m.projection.toScreenLocation(p)
        val r = 22 * context.resources.displayMetrics.density
        return RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
    }

    private var lastLiveKey = ""
    /** The box the drawn live camera dots cover, so panning inside it redraws nothing. */
    private var liveCamBox: Box? = null

    /** Live camera dots for what's on screen (plus a margin), never while driving. */
    private fun renderLiveCams(m: MapLibreMap, style: Style?) {
        val s = model.settings
        // Road cameras only from a city's zoom (there are thousands); webcams from a region's.
        val zoom = m.cameraPosition.zoom
        val roadNow = s.showsRoadCams && zoom >= LiveCams.ROAD_MIN_ZOOM
        val webNow = s.showsWebcams && zoom >= LiveCams.WEBCAM_MIN_ZOOM
        val on = model.nav == null && s.mapLiveCameras && (roadNow || webNow)
        val key = "$on$roadNow$webNow${LiveCamStore.version}"
        if (!on) {
            if (lastLiveKey != key) {
                lastLiveKey = key
                liveCamBox = null
                setShape(style, "vela-livecams", emptyList())
            }
            return
        }
        val b = m.projection.visibleRegion.latLngBounds
        val dLat = (b.latitudeNorth - b.latitudeSouth) * 0.5
        val dLng = (b.longitudeEast - b.longitudeWest) * 0.5
        val inside = liveCamBox?.let { b.latitudeSouth >= it.s && b.latitudeNorth <= it.n && b.longitudeWest >= it.w && b.longitudeEast <= it.e } ?: false
        // Switched on from Layers or Settings: ask for the cameras now, not only after the next pan.
        loadLiveCams(m)
        if (key == lastLiveKey && inside) return
        lastLiveKey = key
        val expanded = Box(b.latitudeSouth - dLat, b.longitudeWest - dLng, b.latitudeNorth + dLat, b.longitudeEast + dLng)
        liveCamBox = expanded
        val features = LiveCamStore.cams(expanded.s, expanded.w, expanded.n, expanded.e, roadNow, webNow).map { cam ->
            point(cam.location, mapOf("id" to cam.id, "icon" to if (cam.source.isRoad) "livecam-road" else "livecam-web"))
        }
        setShape(style, "vela-livecams", features)
    }

    /** The road camera list (once a day) and Windy's webcams around what's on screen. */
    fun loadLiveCams(m: MapLibreMap) {
        val s = model.settings
        if (model.nav != null || !s.liveCams) return
        if (s.showsRoadCams || s.liveCamsOnRoute) LiveCamStore.ensureLoaded()
        if (!s.mapLiveCameras || !s.showsWebcams || m.cameraPosition.zoom < LiveCams.WEBCAM_MIN_ZOOM) return
        val b = m.projection.visibleRegion.latLngBounds
        val c = LatLng((b.latitudeSouth + b.latitudeNorth) / 2, (b.longitudeWest + b.longitudeEast) / 2)
        val span = LatLng(b.latitudeSouth, b.longitudeWest).distanceTo(LatLng(b.latitudeNorth, b.longitudeEast)) / 1000
        LiveCamStore.loadWindy(c, span)
    }

    private fun str(f: Feature, k: String): String? = f.getProperty(k)?.takeIf { it.isJsonPrimitive }?.asString

    private fun tapped(m: MapLibreMap, at: org.maplibre.android.geometry.LatLng, collapseResults: Boolean = true): Boolean {
        if (model.selectIndoor(at.kite())) return true
        if (model.streetView != null) {
            if (!model.hideMapPois) {
                val b = box(m, at)
                m.queryRenderedFeatures(b, "vela-mine").firstOrNull()?.let { f ->
                    str(f, "id")?.let { model.myPlace(it) }?.let { model.openStreetViewPlace(it); return true }
                }
                m.queryRenderedFeatures(b, "kite-google-places", GOOGLE_UNREVIEWED).firstOrNull()?.let { f ->
                    googlePlace(str(f, "id"))?.let { model.openStreetViewPlace(it); return true }
                }
                m.queryRenderedFeatures(b, OpenMapStyle.POIS).firstOrNull()?.let { poi ->
                    val name = OpenMapStyle.title(str(poi, "name:cs").takeIf { czechUi } ?: str(poi, "name") ?: str(poi, "name:en"), str(poi, "subclass"), str(poi, "class"))
                    val g = poi.geometry() as? Point
                    val place = Place("osm:${g?.latitude()},${g?.longitude()}:$name", name,
                        g?.let { LatLng(it.latitude(), it.longitude()) } ?: at.kite(), "osm",
                        category = str(poi, "subclass") ?: str(poi, "class"))
                    model.openStreetViewPlace(place)
                    return true
                }
            }
            return model.streetViewMapTapped(at.kite())
        }
        if (model.streetViewMapTapped(at.kite()) || model.positionEndpointPin(at.kite())) return true
        if (model.stopSearch != null) {
            val pin = m.queryRenderedFeatures(box(m, at), STOP_SELECTED, StopSearch.PINS).firstOrNull()
            selectStopSearchPin(pin?.let { str(it, "id") })
            return true
        }
        if (model.placingStop || now() - pinDroppedAt < 280) return false
        val box = box(m, at)
        val tapPixel = m.projection.toScreenLocation(at)
        fun distanceFromTap(feature: Feature): Double {
            val point = feature.geometry() as? Point ?: return Double.POSITIVE_INFINITY
            val pixel = m.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(point.latitude(), point.longitude()))
            return kotlin.math.hypot((pixel.x - tapPixel.x).toDouble(), (pixel.y - tapPixel.y).toDouble())
        }
        if (scenery?.ready != true) model.mapTransitTrip?.let { trip ->
            val vehicle = m.queryRenderedFeatures(box, TRANSIT_VEHICLES).firstOrNull()
            if (vehicle != null && str(vehicle, "trip") == trip.id && model.showTransitVehicle(
                    trip.id, str(vehicle, "vehicle"), str(vehicle, "line"), str(vehicle, "estimated") == "true")) return true
            model.closeTransitVehicle()
            val stop = m.queryRenderedFeatures(box, RIDE_STOPS).minByOrNull(::distanceFromTap)
            val position = stop?.geometry() as? Point
            if (stop != null && position != null) {
                val place = TransitMapStop.forCall(str(stop, "stopId"), str(stop, "name"),
                    LatLng(position.latitude(), position.longitude()), str(stop, "mode"))
                if (place != null) { model.showTransitStop(place); return true }
            }
        }
        if (scenery?.ready != true && AppSettings.wazeOn && AppSettings.wazeOnMap) {
            val point = at.kite()
            val reports = m.queryRenderedFeatures(box, "vela-waze", "vela-waze-group")
                .mapNotNull { feature ->
                    val location = feature.geometry() as? Point ?: return@mapNotNull null
                    val id = str(feature, "id") ?: return@mapNotNull null
                    id to point.distanceTo(LatLng(location.latitude(), location.longitude()))
                }.sortedBy { it.second }
            if (reports.any { openWazeAlert(it.first) }) {
                model.closeTransitStop()
                view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                return true
            }
        }
        if (model.navAlternativePreview != null) {
            m.queryRenderedFeatures(box, "vela-route-alt-focus", "vela-route-alt", "vela-route-alt-edge").firstOrNull()
                ?.let { str(it, "routeId") }?.let(model::selectNavAlternative)
            return true
        }
        if (model.nav != null) {
            model.showNavigationPlace(navigationPlaceAt(m, at))
            return true
        }
        if (model.directions != null) {
            model.closeTransitStop()
            val pixel = m.projection.toScreenLocation(at)
            val bubble = m.queryRenderedFeatures(pixel, "vela-route-bubble").firstOrNull()
            if (bubble != null && bubble.hasProperty("idx")) {
                model.selectRoute(bubble.getNumberProperty("idx").toInt())
                return true
            }
            val hits = m.queryRenderedFeatures(box, "vela-route-alt", "vela-route-alt-edge")
            hits.firstOrNull { it.hasProperty("idx") }?.let { model.selectRoute(it.getNumberProperty("idx").toInt()); return true }
            val d = model.directions ?: return true
            if (hits.isNotEmpty()) {
                val tappedAt = at.kite()
                val i = d.current.indexOfFirst { r -> r.id != d.route?.id && r.polyline.any { it.distanceTo(tappedAt) < 300 } }
                if (i >= 0) { model.selectRoute(i); return true }
            }
            // A tap on the picked route itself: offer to avoid that road (GitHub idea, 0.7.17).
            if (m.queryRenderedFeatures(box, "vela-route-line", "vela-route-edge").isNotEmpty()) model.askAvoid(at.kite())
            return true
        }
        // A numbered bubble: zoom in until it splits into its icons.
        m.queryRenderedFeatures(box, "vela-waze-group-bubble", "vela-cameras-bubble", "vela-livecams-bubble").firstOrNull()?.let { f ->
            (f.geometry() as? Point)?.let { p ->
                m.animateCamera(org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(
                    org.maplibre.android.geometry.LatLng(p.latitude(), p.longitude()), min(m.cameraPosition.zoom + 2, 15.0)))
                return true
            }
        }
        m.queryRenderedFeatures(box, "vela-livecams").firstOrNull()?.let { f ->
            if (openLiveCamera(str(f, "id"))) {
                view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                return true
            }
        }
        m.queryRenderedFeatures(box, "vela-cameras").firstOrNull()?.let { f ->
            if (openSurveillanceCamera(str(f, "surveillanceId"))) return true
        }
        m.queryRenderedFeatures(box, "vela-mine").firstOrNull()?.let { f ->
            str(f, "id")?.let { model.myPlace(it) }?.let { model.select(it); return true }
        }
        m.queryRenderedFeatures(box, SEARCH_SELECTED, "vela-results", "kite-search-hit").firstOrNull()?.let { f ->
            if (openSearchResult(str(f, "id"))) return true
        }
        val selectedId = model.selected?.id
        if (selectedId != null && m.queryRenderedFeatures(box, "vela-selected")
                .any { str(it, "id") == selectedId }) return true
        val transitHit = m.queryRenderedFeatures(box, TRANSIT_STOPS).minByOrNull(::distanceFromTap)
        if (transitHit != null && openOutdoorPlace(str(transitHit, "id"))) return true
        val googleHit = m.queryRenderedFeatures(box, "kite-google-places", GOOGLE_UNREVIEWED).firstOrNull()
        if (googleHit != null && openGooglePlace(str(googleHit, "id"))) return true
        val poiLayers = arrayOf(OpenMapStyle.POIS)
        m.queryRenderedFeatures(box, *poiLayers).minByOrNull(::distanceFromTap)?.let { poi ->
            val name = OpenMapStyle.title(str(poi, "name:cs").takeIf { czechUi } ?: str(poi, "name") ?: str(poi, "name:en"), str(poi, "subclass"), str(poi, "class"))
            val g = poi.geometry() as? Point
            val category = listOfNotNull(str(poi, "class"), str(poi, "subclass")).distinct()
            val stopCategory = category.joinToString(" ")
            val place = Place("osm:${g?.latitude()},${g?.longitude()}:$name", name,
                g?.let { LatLng(it.latitude(), it.longitude()) } ?: at.kite(), "osm",
                category = str(poi, "subclass") ?: str(poi, "class"))
            val stop = place.copy(category = stopCategory)
            if (TransitMapStop.isStop(stop)) model.showTransitStop(stop) else model.selectMapPlace(place)
            return true
        }
        emptyBrowseTap(collapseResults)
        return true
    }

    private fun navigationPlaceAt(m: MapLibreMap, at: org.maplibre.android.geometry.LatLng): Place? {
        if (!AppSettings.navigationPlaces) return null
        val hits = m.queryRenderedFeatures(box(m, at), "kite-google-places", GOOGLE_UNREVIEWED, OpenMapStyle.POIS)
        for (hit in hits) {
            googlePlace(str(hit, "id"))?.let { return it }
            val group = str(hit, "class")
            val subclass = str(hit, "subclass")
            if (group == null && subclass == null) continue
            val point = hit.geometry() as? Point ?: continue
            val name = OpenMapStyle.title(str(hit, "name") ?: str(hit, "name:en"), subclass, group)
            return Place("osm:${point.latitude()},${point.longitude()}:$name", name,
                LatLng(point.latitude(), point.longitude()), "osm", category = subclass ?: group)
        }
        return null
    }

    private fun pressed(m: MapLibreMap, at: org.maplibre.android.geometry.LatLng) {
        if (model.streetView != null || model.stopSearch != null || model.placingStop) return
        if (model.positionEndpointPin(at.kite())) return
        pinDroppedAt = now()
        if (model.nav != null) {
            val place = navigationPlaceAt(m, at) ?: if (AppSettings.navigationHoldAnywhere) model.navigationPin(at.kite()) else return
            view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            model.addNavigationPlace(place)
            return
        }
        if (model.isGuiding || model.directions != null) return
        view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        model.dropPin(at.kite())
    }

    private fun noteHeading(m: MapLibreMap) {
        if (scenery?.ready != true) noteVisibleHeading(m.cameraPosition.bearing)
    }

    fun noteVisibleHeading(bearing: Double) {
        val heading = ((bearing % 360) + 360) % 360
        if (Geo.diff(heading, model.mapHeading) > 2 || (heading == 0.0) != (model.mapHeading == 0.0)) {
            model.mapHeading = heading
        }
    }
}
