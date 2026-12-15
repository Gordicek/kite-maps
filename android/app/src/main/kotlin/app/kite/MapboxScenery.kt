package app.kite

import android.content.Context
import android.graphics.Color
import android.util.Log
import android.view.MotionEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import com.mapbox.bindgen.Value
import com.mapbox.common.MapboxOptions
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.MapInitOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.RenderedQueryGeometry
import com.mapbox.maps.RenderedQueryOptions
import com.mapbox.maps.ScreenBox
import com.mapbox.maps.ScreenCoordinate
import com.mapbox.maps.extension.style.layers.Layer
import com.mapbox.maps.Style
import com.mapbox.maps.toMapboxImage
import com.mapbox.maps.extension.localization.localizeLabels
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.addLayerBelow
import com.mapbox.maps.extension.style.layers.getLayerAs
import com.mapbox.maps.extension.style.layers.generated.*
import com.mapbox.maps.extension.style.layers.properties.generated.*
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.*
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.extension.style.sources.updateImage
import com.mapbox.maps.extension.style.terrain.generated.Terrain
import com.mapbox.maps.extension.style.terrain.generated.removeTerrain
import com.mapbox.maps.extension.style.terrain.generated.setTerrain
import com.mapbox.maps.plugin.animation.camera
import com.mapbox.maps.plugin.animation.easeTo
import com.mapbox.maps.plugin.animation.flyTo
import com.mapbox.maps.plugin.animation.MapAnimationOptions.Companion.mapAnimationOptions
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.interactions.standard.generated.StandardPoi
import com.mapbox.maps.MapboxMap
import com.mapbox.maps.plugin.attribution.AttributionDialogManagerImpl
import com.mapbox.maps.plugin.attribution.attribution
import com.mapbox.maps.plugin.compass.compass
import com.mapbox.maps.plugin.gestures.addOnMapClickListener
import com.mapbox.maps.plugin.gestures.addOnMapLongClickListener
import com.mapbox.maps.plugin.logo.logo
import com.mapbox.common.NetworkRestriction
import com.mapbox.common.TileRegionLoadOptions
import com.mapbox.common.TileStore
import com.mapbox.geojson.LineString
import com.mapbox.maps.OfflineManager
import com.mapbox.maps.TilesetDescriptorOptions
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.maplibre.android.camera.CameraPosition
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor

/** Mapbox Standard paints the map and mirrors Kite's existing route, alert and place overlays. */
class MapboxScenery(private val model: AppModel, private val kite: KiteMap) {
    data class Look(val dark: Boolean, val satellite: Boolean, val terrain: Boolean, val shade: Boolean,
                    val shadows: Boolean, val lamps: Boolean, val traffic: Boolean = true,
                    val palette: MapPalette = MapPalette.default(dark), val driving: Boolean = false, val indoor: Boolean = false, val trees: Boolean = true,
                    val buildings: Boolean = true,
                    val locale: java.util.Locale = java.util.Locale.getDefault(), val guiding: Boolean = false,
                    val tunnel: Boolean = false,
                    val satelliteSource: SatelliteSource = SatelliteSource.GOOGLE_HD)

    private val badgeImages = LinkedHashMap<String, android.graphics.Bitmap>()
    private val badgeScales = mutableMapOf<String, Float>()

    private val savedImages = mutableMapOf<String, android.graphics.Bitmap>()

    private fun registerStyleBitmap(st: Style, id: String, bitmap: android.graphics.Bitmap, supersample: Float) {
        if (supersample > 1.01f) {
            val ratio = KiteApp.app.resources.displayMetrics.density * supersample
            st.addStyleImage(id, ratio, bitmap.toMapboxImage(), false, emptyList(), emptyList(), null)
        } else {
            st.addImage(id, bitmap)
        }
    }

    fun addSavedImage(id: String, bitmap: android.graphics.Bitmap) {
        if (savedImages.put(id, bitmap) === bitmap) return
        style?.addImage(id, bitmap)
    }

    fun addBadge(id: String, bitmap: android.graphics.Bitmap, supersample: Float = 1f) {
        if (badgeImages[id] === bitmap && badgeScales[id] == supersample) return
        if (badgeImages.size >= 600) {
            val evicted = badgeImages.keys.first()
            badgeImages.remove(evicted)
            badgeScales.remove(evicted)
            style?.removeStyleImage(evicted)
        }
        badgeImages[id] = bitmap
        badgeScales[id] = supersample
        style?.let { registerStyleBitmap(it, id, bitmap, supersample) }
    }

    /** Drops a badge (for example a line shield of an earlier viewport) from the style and the cache. */
    fun removeBadge(id: String) {
        badgeImages.remove(id)
        badgeScales.remove(id)
        style?.takeIf { it.isValid() }?.let { runCatching { it.removeStyleImage(id) } }
    }

    private var view: MapView? = null
    /** True once the basemap style itself has loaded; from then on its layers are ours to add. */
    private var basemapLoaded = false
    private val positionData = mutableMapOf<String, String>()

    fun updatePositionOverlay(id: String, data: String?) {
        val json = data ?: EMPTY
        if (positionData.put(id, json) != json) style?.getSourceAs<GeoJsonSource>(id)?.data(json)
    }
    private var attributionDialog: AttributionDialogManagerImpl? = null
    private var style: Style? = null
    private var look = Look(false, false, false, false, true, true)
    var viewportMoving = false
        private set
    private var lastMotionAt = 0L
    private var settling = false
    private val viewportSettled = object : Runnable {
      override fun run() {
        settling = false
        val remaining = 74L - (android.os.SystemClock.elapsedRealtime() - lastMotionAt)
        if (remaining > 0 && !model.glide.mapTouched && cameraEase == null) {
            view?.let { settling = true; it.postDelayed(this, remaining) }
            return
        }
        val map = view ?: return
        // With a finger on the map it settles when the finger lifts. Before the style is ready
        // nothing can be shown anyway: it is not left "moving", or the first frame would wait for
        // a touch that may never come.
        if (model.glide.mapTouched) return
        if (!ready) { viewportMoving = false; return }
        viewportMoving = false
        val camera = map.mapboxMap.cameraState
        val center = camera.center.kite()
        lastSettledCenter = center
        lastSettledZoom = camera.zoom
        if (model.mapNavigator?.following != true) {
            val movedEnough = lastCopiedCenter?.let { it.distanceTo(center) >= 15.0 } != false ||
                kotlin.math.abs(camera.zoom - lastCopiedZoom) >= 0.15
            if (movedEnough) {
                lastCopiedCenter = center
                lastCopiedZoom = camera.zoom
                copyCameraToKite(map)
            }
            kite.refreshResultZoom(camera.zoom)
            kite.noteVisibleHeading(camera.bearing)
            kite.refreshRouteBadges()
            if (movingFromTouch) {
                model.noteSearchArea(center, camera.zoom)
                movingFromTouch = false
            }
            refreshLamps()
        }
        kite.flushPendingGoogleFeatures()
        flushPendingOsmFilter()
        flushOverlays()
        kite.scheduleDeclutter()
        kite.refreshPosition()
        kite.queueViewportRefresh(delayMillis = 45)
      }
    }

    private fun scheduleViewportSettled(map: MapView) {
        if (viewportMoving && model.glide.mapTouched) return
        viewportMoving = true
        lastMotionAt = android.os.SystemClock.elapsedRealtime()
        if (!settling && !model.glide.mapTouched) {
            settling = true
            map.postDelayed(viewportSettled, 74)
        }
    }
    private var movingFromTouch = false
    private var downCenter: LatLng? = null
    private var downZoom: Double = 0.0
    private var downBearing: Double = 0.0
    private var lastSettledCenter: LatLng? = null
    private var lastSettledZoom: Double = -1.0
    private var lastCopiedCenter: LatLng? = null
    private var lastCopiedZoom: Double = -1.0
    private var lastAppliedOsmFilter: String? = null
    private var pendingOsmFilter: String? = null
    private var compassWriteAt = 0L
    private var destroying = false
    private var lampJob: Job? = null
    private val lampRequests = mutableMapOf<Pair<Int, Int>, Deferred<LampArea?>>()
    private var routeTileKey: Pair<String, Int>? = null
    private var routeTileLoad: com.mapbox.common.Cancelable? = null
    private val tileStore by lazy { TileStore.create() }
    private var routeTileDescriptor: com.mapbox.common.TilesetDescriptor? = null
    private var watchdog: Job? = null
    private var styleSetup: Job? = null
    private var styleRequest = 0
    private var submittedCamera: CameraPosition? = null
    private var cameraEase: com.mapbox.common.Cancelable? = null
    private var cameraEaseSync: Job? = null
    private var cameraSubscription: com.mapbox.common.Cancelable? = null
    private var lastLampCell: Pair<Int, Int>? = null
    private var errorSubscription: com.mapbox.common.Cancelable? = null
    private data class Lamp(val at: LatLng, val bearing: Double = 0.0, val pool: LatLng = at)
    private data class LampArea(val mapped: List<Lamp>, val inferred: List<Lamp>)
    private var lastLampCenter: LatLng? = null
    private var lampRequestAt = 0L
    private val lampCache = object : LinkedHashMap<Pair<Int, Int>, LampArea>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, LampArea>?) = size > 12
    }
    private val overlayData = mutableMapOf<String, String>()
    private val pendingOverlays = linkedMapOf<String, () -> String>()
    private var overlayJob: Job? = null
    fun renders(source: String) = source in overlaySources

    private var turnArrowAccentHex: String? = null
    private var measureAccentHex: String = "#079A9A"

    fun refreshTurnArrowAccent(accentHex: String?) {
        turnArrowAccentHex = accentHex
        measureAccentHex = accentHex ?: "#079A9A"
        val st = style ?: return
        st.addImage(RouteArrowStyle.MATERIAL3.sprite, MapIcons.turnHead(RouteArrowStyle.MATERIAL3, accentHex))
        val accentArgb = runCatching { accentHex?.let(Color::parseColor) }.getOrNull()
        val m3Puck = MapIcons.drivePuck(DriveMarker.MATERIAL3, look.dark, accentArgb = accentArgb)
        st.addImage(DriveMarker.MATERIAL3.sprite, m3Puck)
        st.addImage(DriveMarker.MATERIAL3.mapSprite, MapIcons.scaledMapPuck(m3Puck))
        st.setStyleLayerProperty("kite-measure", "line-color", Value.valueOf(measureAccentHex))
        st.setStyleLayerProperty("kite-measure-points", "circle-color", Value.valueOf(measureAccentHex))
    }

    fun refreshMarkerTheme() {
        val st = style ?: return
        MapIcons.registerImages(look.dark) { id, bitmap -> st.addImage(id, bitmap) }
        badgeImages.forEach { (id, bitmap) -> registerStyleBitmap(st, id, bitmap, badgeScales[id] ?: 1f) }
        savedImages.forEach { (id, bitmap) -> st.addImage(id, bitmap) }
        MapIcons.registerMapPlaces(look.satellite, AppSettings.ambientTheme(model.isGuiding)) { id, bitmap -> st.addImage(id, bitmap) }
    }

    private val radarLayers = RadarLayers(model.scope)
    private var radarSubscription: com.mapbox.common.Cancelable? = null

    fun refreshRadar(style: Style? = this.style) {
        val active = style ?: return
        val frame = RadarState.current.takeIf { AppSettings.rainRadar }
        runCatching {
            radarLayers.update(frame, AppSettings.radarOpacity / 100.0, object : RadarLayers.Renderer {
                override val style = active
                override fun add(id: String, frame: RainRadar.Frame, opacity: Double) {
                    if (frame.chmiImage) {
                        val image = RadarState.forecastImage(frame) ?: return
                        val source = ImageSource.Builder(id)
                            .coordinates(ChmiNowcast.corners.map { listOf(it.lng, it.lat) }).build()
                        active.addSource(source)
                        source.updateImage(image)
                    } else {
                        active.addSource(RasterSource.Builder(id).tiles(listOf(frame.template)).tileSize(RainRadar.TILE_SIZE.toLong())
                            .maxzoom(RainRadar.MAX_TILE_ZOOM.toLong()).attribution("RainViewer").build())
                    }
                    active.addLayer(RasterLayer(id, id).slot("middle").rasterOpacity(opacity)
                        .rasterFadeDuration(180.0).rasterEmissiveStrength(1.0))
                    if (active.styleLayerExists("kite-alt")) {
                        active.moveStyleLayer(id, com.mapbox.maps.LayerPosition(null, "kite-alt", null))
                    }
                }

                override fun opacity(id: String, value: Double) {
                    active.getLayerAs<RasterLayer>(id)?.rasterOpacity(value)
                }

                override fun remove(id: String) {
                    active.removeStyleLayer(id)
                    active.removeStyleSource(id)
                }
            })
        }.onFailure { Log.w("KiteRadar", "Mapbox radar unavailable", it) }
    }

    fun refreshPinSizes() { style?.let(::applyPinSizes) }

    fun refreshPoiDensity() { style?.let(::applyPoiDensity) }

    private fun applyPoiDensity(st: Style) {
        if (!st.isValid()) return
        val density = AppSettings.mapPoiDensity
        runCatching {
            Value.fromJson(KiteMap.ambientVisibility(density = density)).value?.let {
                st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "filter", it)
            }
            st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "minzoom", Value.valueOf(density.dotMinZoom))
            st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "maxzoom", Value.valueOf(24.0))
            Value.fromJson(KiteMap.ambientDotRadius()).value?.let {
                st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "circle-radius", it)
            }
            Value.fromJson(KiteMap.ambientDotFade(density)).value?.let {
                st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "circle-opacity", it)
            }
            for ((id, reviewed) in listOf(GOOGLE_PLACES to true, KiteMap.GOOGLE_UNREVIEWED to false)) {
                Value.fromJson(KiteMap.ambientVisibility(reviewed, density)).value?.let {
                    st.setStyleLayerProperty(id, "filter", it)
                }
                st.setStyleLayerProperty(id, "minzoom", Value.valueOf(if (AppSettings.earlierPins(model.isGuiding)) 12.5 else KiteMap.ambientMarkerZoom(reviewed, density)))
                st.setStyleLayerProperty(id, "icon-padding", Value.valueOf(density.iconPadding))
                Value.fromJson(KiteMap.ambientIconAllowOverlap(density)).value?.let {
                    st.setStyleLayerProperty(id, "icon-allow-overlap", it)
                }
                st.setStyleLayerProperty(id, "icon-ignore-placement", Value.valueOf(false))
                st.setStyleLayerProperty(id, "icon-opacity", Value.valueOf(1.0))
                Value.fromJson(labelOpacity(reviewed, density)).value?.let { st.setStyleLayerProperty(id, "text-opacity", it) }
            }
            if (st.styleLayerExists(OpenMapStyle.POIS)) {
                st.setStyleLayerProperty(OpenMapStyle.POIS, "minzoom", Value.valueOf(if (AppSettings.earlierPins(model.isGuiding)) 12.5 else density.osmMinZoom))
                st.setStyleLayerProperty(OpenMapStyle.POIS, "icon-padding", Value.valueOf(density.iconPadding))
            }
        }
        applyOutdoorLayers(lastHiddenOsmNames, lastOsmFillIn)
    }

    // A zoom-dependent text-field changes the symbol identity and makes Mapbox
    // fade the icon out and in on every label threshold. Only change paint.
    private fun labelOpacity(reviewed: Boolean, density: MapPoiDensity): String {
        val z = density.reviewedZoom
        fun show(score: Int) = """["case",[">=",["number",["get","prominence"],0],$score],1,0]"""
        return """["step",["zoom"],0,${KiteMap.ambientMarkerZoom(reviewed,density)},${show(6)},${z+2},${show(4)},${z+3},${show(2)},${z+4},1]"""
    }

    private fun applyPinSizes(st: Style) {
        val navScale = if (model.isGuiding) AppSettings.navigationIconPercent.coerceIn(60, 200) / 100.0 else 1.0
        val waze = (AppSettings.wazeMapPercent.coerceIn(60, 160) / 100.0 * navScale).coerceAtMost(2.2)
        st.setStyleLayerProperty("kite-vela-signals", "icon-size", Value.valueOf(1.32 * navScale))
        for (id in listOf("kite-vela-waze", "kite-vela-waze-group", "kite-vela-cameras")) {
            st.setStyleLayerProperty(id, "icon-size", Value.valueOf(1.17 * waze))
        }
        val sizes = MapPinSizes.read(model.isGuiding)
        Value.fromJson(KiteMap.ambientIconSize(sizes.google)).value?.let { size ->
            for (id in listOf(GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED))
                st.setStyleLayerProperty(id, "icon-size", size)
        }
        if (st.styleLayerExists(OpenMapStyle.POIS)) {
            st.setStyleLayerProperty(OpenMapStyle.POIS, "icon-size", Value.valueOf(0.55 * sizes.osm))
        }
        val searchScale = sizes.search.coerceIn(0.80, 1.25)
        val calloutScale = sizes.search.coerceIn(0.82, 1.12)
        Value.fromJson("""["interpolate",["linear"],["zoom"],8,${0.72 * searchScale},13,${0.88 * searchScale},16,${0.92 * searchScale}]""").value?.let {
            st.setStyleLayerProperty("kite-vela-results", "icon-size", it)
        }
        st.setStyleLayerProperty("kite-search-hit", "circle-radius", Value.valueOf(14.0 * searchScale))
        Value.fromJson("""["interpolate",["linear"],["zoom"],8,${0.72 * calloutScale},12,${0.88 * calloutScale},14,${0.98 * calloutScale},16,${1.0 * calloutScale}]""").value?.let {
            st.setStyleLayerProperty(StopSearch.PINS, "icon-size", it)
        }
        Value.fromJson("""["interpolate",["linear"],["zoom"],8,${0.76 * calloutScale},12,${0.92 * calloutScale},14,${1.04 * calloutScale},16,${1.06 * calloutScale}]""").value?.let {
            st.setStyleLayerProperty(KiteMap.STOP_SELECTED, "icon-size", it)
        }
        Value.fromJson("""["interpolate",["linear"],["zoom"],8,${0.74 * searchScale},13,${0.90 * searchScale},16,${0.95 * searchScale}]""").value?.let {
            st.setStyleLayerProperty(KiteMap.SEARCH_SELECTED, "icon-size", it)
        }
        Value.fromJson("[0,${1.15 * searchScale}]").value?.let { st.setStyleLayerProperty("kite-vela-results", "text-offset", it) }
    }

    private data class TransitFilters(val network: String, val stops: String, val dim: Boolean)
    private var transitFilters: TransitFilters? = null

    /** Mode filters and the dimmed network are layer properties here as well: no data is rebuilt. */
    fun applyTransitFilters(network: String, stops: String, dim: Boolean) {
        val wanted = TransitFilters(network, stops, dim)
        if (transitFilters == wanted) return
        transitFilters = wanted
        style?.takeIf { it.isValid() }?.let(::applyTransitFiltersToStyle)
    }

    private fun applyTransitFiltersToStyle(st: Style) {
        val f = transitFilters ?: return
        runCatching {
            val net = KiteMap.TRANSIT_NETWORK
            val stops = KiteMap.TRANSIT_STOPS
            for (id in listOf(net, "$net-case", stops, "$stops-dots")) {
                st.setStyleLayerProperty(id, "visibility", Value.valueOf(if (f.dim) "none" else "visible"))
            }
            Value.fromJson(f.network).value?.let {
                st.setStyleLayerProperty("${KiteMap.TRANSIT_NETWORK}-case", "filter", it)
                st.setStyleLayerProperty(KiteMap.TRANSIT_NETWORK, "filter", it)
            }
            Value.fromJson(f.stops).value?.let {
                st.setStyleLayerProperty("$net-labels", "filter", it)
                st.setStyleLayerProperty("${KiteMap.TRANSIT_STOPS}-dots", "filter", it)
                st.setStyleLayerProperty(KiteMap.TRANSIT_STOPS, "filter", it)
            }
            val caseAlpha = if (f.dim) KiteMap.NET_CASE_ALPHA_DIM else KiteMap.NET_CASE_ALPHA
            val coreAlpha = if (f.dim) KiteMap.NET_CORE_ALPHA_DIM else KiteMap.NET_CORE_ALPHA
            Value.fromJson(caseAlpha).value?.let { st.setStyleLayerProperty("${KiteMap.TRANSIT_NETWORK}-case", "line-opacity", it) }
            Value.fromJson(coreAlpha).value?.let { st.setStyleLayerProperty(KiteMap.TRANSIT_NETWORK, "line-opacity", it) }
            st.setStyleLayerProperty("${KiteMap.TRANSIT_NETWORK}-labels", "visibility", Value.valueOf(if (f.dim) "none" else "visible"))
            st.setStyleLayerProperty("${KiteMap.TRANSIT_STOPS}-dots", "circle-stroke-opacity", Value.valueOf(if (f.dim) 0.35 else 1.0))
        }
    }

    fun showTransit(show: Boolean) {
        val st = style ?: return
        val showRailOverview = show && app.kite.core.TransitModeFilter.TRAIN in AppSettings.transitVisibleModes
        if (showRailOverview) ensureOutdoorVectorLayers(st)
        if (st.styleLayerExists(OpenMapStyle.RAIL_BASE)) st.setStyleLayerProperty(OpenMapStyle.RAIL_BASE,
            "visibility", Value.valueOf(if (showRailOverview) "visible" else "none"))
    }

    fun showAmbientPlaces(show: Boolean) {
        val st = style ?: return
        val visibility = Value.valueOf(if (show) "visible" else "none")
        for (id in listOf(KiteMap.GOOGLE_DOTS, GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED)) {
            st.setStyleLayerProperty(id, "visibility", visibility)
        }
    }

    private var lastHiddenOsmNames: Set<String> = emptySet()
    private var lastOsmFillIn: Boolean = false

    fun applyOutdoorLayers(hiddenOsmNames: Set<String>? = null, osmFillIn: Boolean? = null) {
        if (hiddenOsmNames != null) lastHiddenOsmNames = hiddenOsmNames
        if (osmFillIn != null) lastOsmFillIn = osmFillIn
        style?.let(::applyOutdoorLayers)
    }

    private var declutterQuery: com.mapbox.common.Cancelable? = null
    private var declutterWork: Job? = null
    private fun cancelDeclutter() {
        declutterQuery?.cancel()
        declutterQuery = null
        declutterWork?.cancel()
        declutterWork = null
    }

    fun runViewportDeclutter(density: MapPoiDensity, onResult: (Set<String>, Boolean) -> Unit) {
        val mapView = view ?: return
        val st = style?.takeIf { it.isValid() } ?: return
        if (!ready || viewportMoving || mapView.width <= 0 || mapView.height <= 0) return
        val layers = listOf(GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED, OpenMapStyle.POIS)
            .filter { st.styleLayerExists(it) }
        if (layers.isEmpty()) return
        val map = mapView.mapboxMap
        val screenBox = ScreenBox(
            ScreenCoordinate(0.0, 0.0),
            ScreenCoordinate(mapView.width.toDouble(), mapView.height.toDouble()),
        )
        cancelDeclutter()
        declutterQuery = map.queryRenderedFeatures(RenderedQueryGeometry(screenBox), RenderedQueryOptions(layers, null)) { result ->
            if (view !== mapView || style !== st || viewportMoving) return@queryRenderedFeatures
            val queried = result.value.orEmpty()
            declutterWork = model.scope.launch {
                // One native projection for the viewport. Parse names and match
                // duplicates off the UI thread, not in the SDK callback.
                val points = withContext(Dispatchers.Default) {
                    queried.map { it.queriedFeature.feature.geometry() as? Point ?: Point.fromLngLat(0.0, 0.0) }
                }
                if (view !== mapView || style !== st || viewportMoving) return@launch
                val pixels = map.pixelsForCoordinates(points)
                if (pixels.size != queried.size) return@launch
                val declutter = withContext(Dispatchers.Default) {
                    val googleRendered = ArrayList<MapDeclutter.VisiblePin>()
                    val osmRendered = ArrayList<MapDeclutter.VisiblePin>()
                    for ((index, item) in queried.withIndex()) {
                        val feat = item.queriedFeature.feature
                        val pt = feat.geometry() as? Point ?: continue
                        fun str(k: String) = feat.getProperty(k)?.takeIf { it.isJsonPrimitive }?.asString
                        val px = pixels[index]
                        val isGoogle = GOOGLE_PLACES in item.layers || KiteMap.GOOGLE_UNREVIEWED in item.layers
                        if (isGoogle) {
                            val name = str("name") ?: continue
                            val cat = str("category_en")
                            googleRendered += MapDeclutter.VisiblePin(
                                id = str("id"),
                                rawName = name,
                                location = LatLng(pt.latitude(), pt.longitude()),
                                screenX = px.x,
                                screenY = px.y,
                                category = cat,
                                isFuel = MapDeclutter.isFuelCategory(cat, name),
                            )
                        } else if (OpenMapStyle.POIS in item.layers) {
                            val name = str("name") ?: str("name:cs") ?: str("name:en") ?: continue
                            val cat = str("subclass") ?: str("class")
                            osmRendered += MapDeclutter.VisiblePin(
                                id = null,
                                rawName = name,
                                location = LatLng(pt.latitude(), pt.longitude()),
                                screenX = px.x,
                                screenY = px.y,
                                category = cat,
                                isFuel = MapDeclutter.isFuelCategory(cat, name),
                                allNames = listOfNotNull(str("name"), str("name:cs"), str("name:en")).distinct(),
                            )
                        }
                    }
                    MapDeclutter.hideOpenTwins(osmRendered, googleRendered, density)
                }
                if (view === mapView && style === st && !viewportMoving && density == AppSettings.mapPoiDensity) {
                    onResult(declutter.hiddenOsmNames, declutter.osmFillInRecommended)
                }
            }
        }
    }

    private fun ensureOutdoorVectorLayers(st: Style) {
        browseStyle = null
        if (st.styleSourceExists(OpenMapStyle.SOURCE)) return
        val density = AppSettings.mapPoiDensity
        val sizes = MapPinSizes.read(model.isGuiding)
        val text = if (look.dark) "#D5D8DD" else "#192128"
        val halo = if (look.dark) "#171A20" else "#FFFFFF"
        st.addSource(VectorSource.Builder(OpenMapStyle.SOURCE).url(OpenMapStyle.tileJsonUrl()).build())
        val baseRail = LineLayer(OpenMapStyle.RAIL_BASE, OpenMapStyle.SOURCE).sourceLayer("transportation").slot("middle")
            .filter(Expression.fromRaw(OpenMapStyle.RAIL_FILTER)).lineColor(Expression.fromRaw(OpenMapStyle.railBasePaint(look.dark)))
            .lineWidth(Expression.fromRaw(OpenMapStyle.RAIL_WIDTH)).minZoom(3.0).maxZoom(15.0)
            .lineOpacity(Expression.fromRaw(OpenMapStyle.RAIL_ALPHA)).lineCap(LineCap.ROUND).lineEmissiveStrength(1.0)
            .visibility(if (AppSettings.transitLines && !model.transitFocused && !model.isGuiding && app.kite.core.TransitModeFilter.TRAIN in AppSettings.transitVisibleModes) Visibility.VISIBLE else Visibility.NONE)
        if (st.styleLayerExists("kite-rail-case")) st.addLayerBelow(baseRail, "kite-rail-case") else st.addOwnLayer(baseRail)
        val poiLayer = SymbolLayer(OpenMapStyle.POIS, OpenMapStyle.SOURCE).sourceLayer("poi").slot("top")
            .iconPadding(density.iconPadding).iconOptional(false).iconEmissiveStrength(1.0).textOptional(true).textAnchor(TextAnchor.TOP)
            .textOffset(listOf(0.0, 1.05))
            .textSize(Expression.fromRaw("""["step",["zoom"],11.5,15,13,17,14]"""))
            .textField(Expression.fromRaw("""["step",["zoom"],"",14.3,["get","name"]]"""))
            .textColor(text).textHaloColor(halo).textHaloWidth(1.35).textHaloBlur(0.0)
            .minZoom(if (AppSettings.earlierPins(model.isGuiding)) 12.5 else density.osmMinZoom)
            .iconSize(0.55 * sizes.osm)
            .symbolSortKey(Expression.fromRaw("""["number",["get","rank"],["get","frank"],999]"""))
            .iconImage(Expression.fromRaw(OpenMapStyle.icon))
            .visibility(Visibility.NONE)
        if (st.styleLayerExists(KiteMap.GOOGLE_UNREVIEWED)) st.addLayerBelow(poiLayer, KiteMap.GOOGLE_UNREVIEWED)
        else st.addOwnLayer(poiLayer)
        for ((id, definition) in OpenMapStyle.pathLayers) {
            val (filter, _) = definition
            val color = when (id) {
                OpenMapStyle.WALK_PATHS -> if (look.dark) "#75E8AD" else "#188858"
                OpenMapStyle.BIKE_PATHS -> if (look.dark) "#78CFFF" else "#3276C6"
                else -> "#188858"
            }
            st.addOwnLayer(LineLayer(id, OpenMapStyle.SOURCE).sourceLayer("transportation").slot("top")
                .filter(Expression.fromRaw(filter)).minZoom(14.0).lineColor(color)
                .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],14,1.7,19,3.8]"""))
                .lineOpacity(if (look.dark) 0.99 else 0.82).lineCap(LineCap.ROUND).lineEmissiveStrength(1.0)
                .visibility(Visibility.NONE))
        }
    }

    private val nativeTrailData = mutableMapOf<OutdoorRouteTiles.Mode, String>()

    internal fun setNativeTrails(mode: OutdoorRouteTiles.Mode, json: String?) {
        if (nativeTrailData[mode] == json) return
        if (json == null) nativeTrailData.remove(mode) else nativeTrailData[mode] = json
        style?.let { active ->
            if (mode.enabled) {
                ensureNativeTrailLayers(active, mode)
                active.getSourceAs<GeoJsonSource>(mode.source)?.data(json ?: EMPTY)
            }
            showTrailMode(active, mode)
        }
    }

    private fun ensureNativeTrailLayers(st: Style, mode: OutdoorRouteTiles.Mode) {
        if (st.styleSourceExists(mode.source)) return
        st.addSource(GeoJsonSource.Builder(mode.source).maxzoom(18).tolerance(0.15)
            .attribution(OpenMapStyle.ATTRIBUTION).data(nativeTrailData[mode] ?: EMPTY).build())
        val paint = Expression.fromRaw(OutdoorRouteTiles.paint(mode, look.dark))
        val stroke = LineLayer(mode.source, mode.source).slot("middle").lineColor(paint)
            .lineWidth(Expression.fromRaw(OutdoorRouteTiles.WIDTH)).lineOpacity(0.92)
            .lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(0.85)
            .visibility(Visibility.NONE)
        val label = SymbolLayer(mode.labels, mode.source).slot("top").minZoom(OutdoorRouteTiles.LABEL_ZOOM)
            .filter(Expression.has("label")).symbolPlacement(SymbolPlacement.LINE).symbolSpacing(195.0)
            .textField(Expression.get("label")).textSize(12.0).textColor(paint).textEmissiveStrength(1.0)
            .textHaloColor(if (look.dark) "#141B21" else "#FFFFF7").textHaloWidth(2.0)
            .visibility(Visibility.NONE)
        st.addOwnLayer(stroke)
        if (st.styleLayerExists(GOOGLE_PLACES)) st.addLayerBelow(label, GOOGLE_PLACES) else st.addOwnLayer(label)
    }

    private fun showTrailMode(st: Style, mode: OutdoorRouteTiles.Mode) {
        val allowed = mode.enabled && !look.satellite && !look.indoor
        val vectors = allowed && mode in nativeTrailData
        st.getLayerAs<LineLayer>(mode.source)?.visibility(if (vectors) Visibility.VISIBLE else Visibility.NONE)
        st.getLayerAs<SymbolLayer>(mode.labels)?.visibility(if (vectors) Visibility.VISIBLE else Visibility.NONE)
    }

    private fun ensureSvCoverageLayer(st: Style) {
        if (st.styleSourceExists(KiteMap.SV_COVERAGE)) return
        st.addSource(RasterSource.Builder(KiteMap.SV_COVERAGE).tiles(listOf(KiteMap.SV_COVERAGE_URL))
            .tileSize(256).minzoom(3).maxzoom(19).build())
        val layer = RasterLayer(KiteMap.SV_COVERAGE, KiteMap.SV_COVERAGE).slot("top")
            .rasterOpacity(0.92).rasterEmissiveStrength(1.0).visibility(Visibility.NONE)
        if (st.styleLayerExists(GOOGLE_PLACES)) st.addLayerBelow(layer, GOOGLE_PLACES) else st.addOwnLayer(layer)
    }

    private fun ensureOutdoorDetails(st: Style) {
        if (!st.styleSourceExists(CONTOURS)) {
            st.addSource(VectorSource.Builder(CONTOURS).url("mapbox://mapbox.mapbox-terrain-v2").build())
        }
        val visibleContour = """[">=",["get","index"],0]"""
        val lineInk = if (look.dark) "#A78A69" else "#987C5F"
        val contourLabelInk = if (look.dark) "#DDC5A5" else "#6F543D"
        val trailInk = if (look.dark) "#ACC49A" else "#617A55"
        val halo = if (look.dark) "#212420" else "#F5F1E8"
        if (!st.styleLayerExists(CONTOUR_MAJOR)) st.addOwnLayer(LineLayer(CONTOUR_MAJOR, CONTOURS)
            .sourceLayer("contour").slot("bottom").minZoom(10.0)
            .filter(Expression.fromRaw("""["all",$visibleContour,[">=",["get","index"],5]]"""))
            .lineColor(lineInk).lineOpacity(if (look.dark) 0.62 else 0.53).lineEmissiveStrength(0.75)
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],10,0.55,14,0.95,19,1.3]""")))
        if (!st.styleLayerExists(CONTOUR_MINOR)) st.addOwnLayer(LineLayer(CONTOUR_MINOR, CONTOURS)
            .sourceLayer("contour").slot("bottom").minZoom(13.3)
            .filter(Expression.fromRaw("""["all",$visibleContour,["<",["get","index"],5]]"""))
            .lineColor(lineInk).lineOpacity(if (look.dark) 0.35 else 0.29).lineEmissiveStrength(0.70)
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],13.3,0.5,17,0.8]""")))
        if (!st.styleLayerExists(CONTOUR_LABELS)) st.addOwnLayer(SymbolLayer(CONTOUR_LABELS, CONTOURS)
            .sourceLayer("contour").slot("top").minZoom(13.2)
            .filter(Expression.fromRaw("""["all",[">=",["get","index"],10],["has","ele"]]"""))
            .symbolPlacement(SymbolPlacement.LINE).symbolSpacing(235.0)
            .textField(Expression.fromRaw("""["concat",["to-string",["get","ele"]]," m"]"""))
            .textSize(10.5).textColor(contourLabelInk).textHaloColor(halo).textHaloWidth(0.9).textEmissiveStrength(1.0))
        for ((id, filter) in OpenMapStyle.outdoorPaths) {
            val color = OpenMapStyle.outdoorPathColor(id, look.dark)
            if (st.styleLayerExists(id)) {
                st.setStyleLayerProperty(id, "line-color", Value.valueOf(color))
                continue
            }
            val path = LineLayer(id, OpenMapStyle.SOURCE).sourceLayer("transportation").slot("middle").minZoom(10.5)
                .filter(Expression.fromRaw(filter)).lineColor(color).lineOpacity(0.82)
                .lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(0.85)
                .lineWidth(Expression.fromRaw(OpenMapStyle.OUTDOOR_PATH_WIDTH)).visibility(Visibility.NONE)
            if (id == OpenMapStyle.HIKING_DETAIL) path.lineDasharray(listOf(2.0, 1.5))
            st.addOwnLayer(path)
        }
        if (!st.styleLayerExists(HIKING_PEAKS)) st.addOwnLayer(SymbolLayer(HIKING_PEAKS, OpenMapStyle.SOURCE)
            .sourceLayer("mountain_peak").slot("top").minZoom(10.8)
            .filter(Expression.fromRaw("""["all",["match",["get","class"],["peak","volcano","saddle"],true,false],
                ["step",["zoom"],["<=",["coalesce",["get","rank"],99],3],13,["<=",["coalesce",["get","rank"],99],9],15,true]]"""))
            .iconImage("open-viewpoint").iconSize(0.60).iconPadding(4.0)
            .textField(Expression.fromRaw("""["concat",["coalesce",["get","name"],""],
                ["case",["has","ele"],["concat","  ",["to-string",["get","ele"]]," m"],""]]"""))
            .textSize(11.5).textAnchor(TextAnchor.TOP).textOffset(listOf(0.0, 1.0)).textOptional(true)
            .textColor(trailInk).textHaloColor(halo).textHaloWidth(1.2).textEmissiveStrength(1.0).iconEmissiveStrength(1.0))

        for (id in listOf(CONTOUR_MAJOR, CONTOUR_MINOR)) {
            st.setStyleLayerProperty(id, "line-color", Value.valueOf(lineInk))
        }
        st.setStyleLayerProperty(CONTOUR_MAJOR, "line-opacity", Value.valueOf(if (look.dark) 0.62 else 0.53))
        st.setStyleLayerProperty(CONTOUR_MINOR, "line-opacity", Value.valueOf(if (look.dark) 0.35 else 0.29))
        st.setStyleLayerProperty(CONTOUR_LABELS, "text-color", Value.valueOf(contourLabelInk))
        st.setStyleLayerProperty(HIKING_PEAKS, "text-color", Value.valueOf(trailInk))
        for (id in listOf(CONTOUR_LABELS, HIKING_PEAKS)) {
            st.setStyleLayerProperty(id, "text-halo-color", Value.valueOf(halo))
        }
    }

    private fun applyOutdoorLayers(st: Style) {
        if (!st.isValid()) return
        val s = AppSettings
        fun show(id: String, enabled: Boolean) {
            if (!st.styleLayerExists(id)) return
            runCatching { st.setStyleLayerProperty(id, "visibility", Value.valueOf(if (enabled) "visible" else "none")) }
        }
        val groups = OpenMapStyle.visibleGroups(model)
        val hiking = s.hikingTrails && !look.satellite && !look.indoor
        val cycling = s.bikeTrails && !look.satellite && !look.indoor
        val outdoor = hiking || cycling
        if (groups.isNotEmpty() || s.footpaths || s.cycleways || s.transitLines || outdoor) {
            ensureOutdoorVectorLayers(st)
        }
        if (outdoor && !st.styleLayerExists(HIKING_PEAKS)) runCatching { ensureOutdoorDetails(st) }
            .onFailure { Log.w("KiteOutdoor", "Outdoor map details unavailable", it) }
        for (id in listOf(CONTOUR_MAJOR, CONTOUR_MINOR, CONTOUR_LABELS, HIKING_PEAKS)) show(id, outdoor)
        show(OpenMapStyle.HIKING_DETAIL, hiking)
        show(OpenMapStyle.CYCLING_DETAIL, cycling)
        for (mode in OutdoorRouteTiles.Mode.entries) {
            if (mode.enabled) {
                ensureNativeTrailLayers(st, mode)
            }
            showTrailMode(st, mode)
        }
        val svCoverage = (s.streetViewCoverage || model.streetView != null) && !s.noGoogle && s.welcomed
        if (svCoverage) ensureSvCoverageLayer(st)
        show(OpenMapStyle.POIS, groups.isNotEmpty())
        show(OpenMapStyle.WALK_PATHS, s.footpaths && !hiking)
        show(OpenMapStyle.BIKE_PATHS, s.cycleways && !cycling)
        show(KiteMap.SV_COVERAGE, svCoverage)
        if (groups.isNotEmpty() && st.styleLayerExists(OpenMapStyle.POIS)) {
            val filterJson = OpenMapStyle.filter(
                groups,
                lastHiddenOsmNames,
                density = s.mapPoiDensity,
                osmFillIn = lastOsmFillIn,
                browsing = !model.isGuiding && model.cruise == null,
            )
            if (filterJson == lastAppliedOsmFilter) {
                pendingOsmFilter = null
            } else {
                if (viewportMoving) {
                    pendingOsmFilter = filterJson
                } else {
                    pendingOsmFilter = null
                    runCatching {
                        Value.fromJson(filterJson).value?.let {
                            st.setStyleLayerProperty(OpenMapStyle.POIS, "filter", it)
                            lastAppliedOsmFilter = filterJson
                        }
                    }
                }
            }
        }
    }

    private fun flushPendingOsmFilter() {
        val filterJson = pendingOsmFilter ?: return
        val st = style?.takeIf { it.isValid() } ?: return
        if (!st.styleLayerExists(OpenMapStyle.POIS)) return
        pendingOsmFilter = null
        if (filterJson == lastAppliedOsmFilter) return
        runCatching {
            Value.fromJson(filterJson).value?.let {
                st.setStyleLayerProperty(OpenMapStyle.POIS, "filter", it)
                lastAppliedOsmFilter = filterJson
            }
        }
    }
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun allowRetry() { failed = false }

    fun abortAttach() {
        view?.let { map ->
            detach(map)
            (map.parent as? android.view.ViewGroup)?.removeView(map)
            runCatching { map.onDestroy() }.onFailure { Log.w("KiteScenery", "Mapbox cleanup failed", it) }
        }
        failed = true
    }

    fun screenPoint(at: LatLng): Pair<Double, Double>? = view?.mapboxMap
        ?.pixelForCoordinate(Point.fromLngLat(at.lng, at.lat))?.let { it.x to it.y }

    fun viewportCorners(): List<LatLng> {
        val surface = view ?: return emptyList()
        val width = surface.width.toFloat()
        val height = surface.height.toFloat()
        if (width <= 0f || height <= 0f) return emptyList()
        return listOf(0f to 0f, width to 0f, width to height, 0f to height)
            .mapNotNull { (x, y) -> pointAt(x, y) }
    }

    fun pointAt(x: Float, y: Float): LatLng? =
        view?.takeIf { ready }?.mapboxMap?.coordinateForPixel(ScreenCoordinate(x.toDouble(), y.toDouble()))?.kite()
    fun centerPoint(): LatLng? = view?.let { pointAt(it.width / 2f, it.height / 2f) }

    fun openAttribution(): Boolean {
        val v = view ?: return false
        if (!ready) return false
        val dialog = attributionDialog ?: return false
        dialog.showAttribution(v.attribution.getMapAttributionDelegate())
        return true
    }

    fun setMaximumFps(fps: Int) {
        view?.setMaximumFps(fps.coerceIn(30, 120))
    }

    @OptIn(com.mapbox.maps.MapboxExperimental::class)
    fun attach(context: Context, token: String, maxFps: Int = 60): MapView {
        destroying = false
        submittedCamera = null
        MapboxOptions.accessToken = token
        val mapView = MapView(context, MapInitOptions(context, textureView = false, styleUri = null))
        view = mapView
        mapView.setMaximumFps(maxFps.coerceIn(30, 120))
        attributionDialog = AttributionDialogManagerImpl(context)
        val map = mapView.mapboxMap
        val initial = model.glide.followingCamera ?: model.map?.cameraPosition ?: kite.startupCamera()
        cameraOptions(initial)?.let(map::setCamera)
        map.setPrefetchZoomDelta(2)
        map.setTileCacheBudget(com.mapbox.maps.TileCacheBudget(com.mapbox.maps.TileCacheBudgetInMegabytes(128L)))
        // Configure buttery-smooth multi-touch gestures (Vela Maps / Google Maps feel: no sticky pinch/rotate thresholds).
        mapView.gestures.updateSettings {
            // Android OverScroller keeps momentum after lift, and stops on the next touch.
            useNativeFlingDeceleration = true
            scrollDecelerationEnabled = true
            pinchToZoomDecelerationEnabled = true
            rotateDecelerationEnabled = true
            simultaneousRotateAndPinchToZoomEnabled = true
            increaseRotateThresholdWhenPinchingToZoom = false
            increasePinchToZoomThresholdWhenRotating = false
            quickZoomEnabled = true
        }
        mapView.logo.enabled = false
        mapView.attribution.enabled = false
        mapView.compass.enabled = false
        var lastCameraSample = 0L
        var headingUpdatedAt = 0L
        var lastHeading = Double.NaN
        cameraSubscription = map.subscribeCameraChangedCoalesced {
            if (!ready || flyoverActive) return@subscribeCameraChangedCoalesced
            // The renderer already advances the gesture. Sample only UI and prefetch
            // bookkeeping here, avoiding repeated JNI camera reads at 90/120 Hz.
            val now = android.os.SystemClock.elapsedRealtime()
            // The camera animator already schedules the final update. Avoid camera JNI reads,
            // clustering, POI work and Compose invalidation throughout a place transition.
            if (model.mapNavigator?.following != true) {
                if (cameraEase != null) return@subscribeCameraChangedCoalesced
                if (viewportMoving) {
                    if (!model.glide.mapTouched) scheduleViewportSettled(mapView)
                    if (!movingFromTouch || now - lastCameraSample < 118L) return@subscribeCameraChangedCoalesced
                }
            }
            lastCameraSample = now
            val state = map.cameraState
            if (!viewportMoving) kite.refreshResultZoom(state.zoom)
            if (model.mapNavigator?.following == true) kite.watchFollowingCamera()
            else {
                val headingInterval = if (movingFromTouch || viewportMoving) 140L else 96L
                val headingDelta = if (movingFromTouch || viewportMoving) 4.5 else 2.0
                if (now - headingUpdatedAt >= headingInterval && (lastHeading.isNaN() || Geo.diff(state.bearing, lastHeading) > headingDelta)) {
                    headingUpdatedAt = now
                    lastHeading = state.bearing
                    kite.noteVisibleHeading(state.bearing)
                }
                val centerNow = state.center.kite()
                if (now - compassWriteAt < 600L && compassWriteCenter?.let { it.distanceTo(centerNow) < 15.0 } == true) {
                    return@subscribeCameraChangedCoalesced
                }
                // Warm spatial cache and trigger background tile fetches DURING pan/fling so places are already ready on arrival.
                if (movingFromTouch || model.glide.mapTouched) {
                    kite.prefetchViewportPlaces(centerNow, state.zoom, moving = true)
                }
                if (viewportMoving) {
                    if (!model.glide.mapTouched && cameraEase == null) scheduleViewportSettled(mapView)
                    return@subscribeCameraChangedCoalesced
                }
                val centerChanged = lastSettledCenter?.let { it.distanceTo(state.center.kite()) > 2.5 } ?: true
                val zoomChanged = kotlin.math.abs(state.zoom - lastSettledZoom) > 0.02
                if (cameraEase == null && (movingFromTouch || (centerChanged || zoomChanged))) {
                    scheduleViewportSettled(mapView)
                }
            }
        }
        radarSubscription = map.subscribeSourceDataLoaded { event ->
            if (event.sourceId.startsWith(RadarState.LAYER) && event.type == com.mapbox.maps.SourceDataLoadedType.TILE &&
                event.loaded == true) {
                mapView.post { if (view === mapView) radarLayers.loaded(event.sourceId) }
            }
        }
        errorSubscription = map.subscribeMapLoadingError { error ->
            // Only the basemap's own loading counts against it: the layers added on top of it
            // are reported the same way, and one of them being refused must not lose the map.
            if (error.type.name.startsWith("STYLE") && style == null && !basemapLoaded) failStyle()
        }
        map.addOnMapClickListener { point ->
            if (tapUpDispatched || model.dismissMapReport()) true
            else if (model.selectIndoor(point.kite()) || model.streetViewMapTapped(point.kite()) || model.positionEndpointPin(point.kite())) true
            else if (model.stopSearch != null) {
                val search = model.stopSearch
                val pixel = map.pixelForCoordinate(point)
                val pad = 13.0 * context.resources.displayMetrics.density
                val hitbox = ScreenBox(ScreenCoordinate(pixel.x - pad, pixel.y - pad), ScreenCoordinate(pixel.x + pad, pixel.y + pad))
                map.queryRenderedFeatures(RenderedQueryGeometry(hitbox), RenderedQueryOptions(listOf(KiteMap.STOP_SELECTED, StopSearch.PINS), null)) { result ->
                    if (search != null && model.stopSearch?.id == search.id && model.stopSearch?.onlyOpen == search.onlyOpen) kite.selectStopSearchPin(
                        result.value?.firstOrNull()?.queriedFeature?.feature?.getStringProperty("id"))
                }
                true
            } else if (model.transitDetail != null && !model.placingStop) {
                browseAt(mapView, point)
                true
            } else if (model.mapTransitTrip != null && !model.placingStop) {
                val tripId = model.mapTransitTrip?.id
                val pixel = map.pixelForCoordinate(point)
                map.queryRenderedFeatures(RenderedQueryGeometry(hitBox(mapView, pixel, 17.0)),
                    RenderedQueryOptions(listOf(KiteMap.LIVE_TRANSIT_VEHICLES, "${KiteMap.LIVE_TRANSIT_VEHICLES}-label", KiteMap.TRANSIT_VEHICLES, KiteMap.RIDE_STOPS), null)) { result ->
                    if (tripId == null || tripId != model.mapTransitTrip?.id) return@queryRenderedFeatures
                    val hits = result.value.orEmpty()
                    val live = hits.firstOrNull { KiteMap.LIVE_TRANSIT_VEHICLES in it.layers || "${KiteMap.LIVE_TRANSIT_VEHICLES}-label" in it.layers }?.queriedFeature?.feature
                    if (live != null && model.selectLiveTransitVehicle(live.getStringProperty("id"))) return@queryRenderedFeatures
                    val vehicle = hits.firstOrNull { KiteMap.TRANSIT_VEHICLES in it.layers }?.queriedFeature?.feature
                    if (vehicle?.getStringProperty("trip") == tripId && model.showTransitVehicle(
                            tripId, vehicle.getStringProperty("vehicle"), vehicle.getStringProperty("line"),
                            vehicle.getBooleanProperty("estimated") == true)) return@queryRenderedFeatures
                    model.closeTransitVehicle()
                    val hit = hits.asSequence().filter { KiteMap.RIDE_STOPS in it.layers }
                        .map { it.queriedFeature.feature }.minByOrNull { distanceFromTap(map, pixel, it.geometry() as? Point) }
                    val at = hit?.geometry() as? Point
                    if (hit != null && at != null) {
                        val stop = TransitMapStop.forCall(hit.getStringProperty("stopId"), hit.getStringProperty("name"),
                            at.kite(), hit.getStringProperty("mode"), model.mapTransitTrip?.provider ?: app.kite.core.TransitProviderId.TRANSITOUS)
                        if (stop != null) {
                            model.showTransitStop(stop)
                            return@queryRenderedFeatures
                        }
                    }
                    if (!model.isGuiding && model.directions == null) browseAt(mapView, point)
                    else { model.closeTransitStop(); kite.sceneTap(point.kite()) }
                }
                true
            } else if (model.nav != null && !model.placingStop) {
                reportAt(mapView, point) { navigationPlaceAt(mapView, point, longPress = false) }
                true
            } else if (!model.placingStop && !model.isGuiding && model.directions == null) {
                browseAt(mapView, point)
                true
            } else if (model.directions?.route != null && !model.placingStop) {
                val plan = model.directions
                val pixel = map.pixelForCoordinate(point)
                map.queryRenderedFeatures(RenderedQueryGeometry(hitBox(mapView, pixel, 9.0)),
                    RenderedQueryOptions(listOf("kite-route-times", "kite-alt", "kite-route", "kite-edge"), null)) { result ->
                    if (model.directions?.current !== plan?.current) return@queryRenderedFeatures
                    val results = result.value.orEmpty()
                    val time = results.firstOrNull { "kite-route-times" in it.layers } ?: results.firstOrNull { "kite-alt" in it.layers }
                    val index = time?.queriedFeature?.feature?.getNumberProperty("idx")?.toInt()
                    if (index != null) model.selectRoute(index)
                    else reportAt(mapView, point) {
                        if (results.isNotEmpty()) model.askAvoid(point.kite()) else kite.sceneTap(point.kite())
                    }
                }
                true
            } else kite.sceneTap(point.kite())
        }
        map.addOnMapLongClickListener { point ->
            if (model.stopSearch == null && model.streetView == null) {
                if (model.nav != null && !model.placingStop) navigationPlaceAt(mapView, point, longPress = true)
                else kite.scenePress(point.kite())
            }
            true
        }
        load()
        return mapView
    }

    private fun hitBox(mapView: MapView, pixel: ScreenCoordinate, dp: Double): ScreenBox {
        val pad = dp * mapView.resources.displayMetrics.density
        return ScreenBox(ScreenCoordinate(pixel.x - pad, pixel.y - pad), ScreenCoordinate(pixel.x + pad, pixel.y + pad))
    }

    private fun reportAt(mapView: MapView, point: Point, whenEmpty: () -> Unit) {
        if (!AppSettings.wazeOn || !AppSettings.wazeOnMap || !kite.hasWazeMarkers) {
            whenEmpty()
            return
        }
        val map = mapView.mapboxMap
        val pixel = map.pixelForCoordinate(point)
        val navigator = model.nav
        val plan = model.directions
        val hitbox = hitBox(mapView, pixel, 21.0)
        map.queryRenderedFeatures(RenderedQueryGeometry(hitbox), RenderedQueryOptions(WAZE_HITS, null)) { result ->
            if (view !== mapView || model.nav !== navigator || model.directions !== plan || model.placingStop || model.stopSearch != null)
                return@queryRenderedFeatures
            val reports = result.value.orEmpty().mapNotNull { item ->
                val feature = item.queriedFeature.feature
                val at = feature.geometry() as? Point ?: return@mapNotNull null
                val id = feature.getStringProperty("id") ?: return@mapNotNull null
                val marker = map.pixelForCoordinate(at)
                id to kotlin.math.hypot(marker.x - pixel.x, marker.y - pixel.y)
            }.sortedBy { it.second }
            if (reports.any { kite.openWazeAlert(it.first) }) {
                mapView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            } else whenEmpty()
        }
    }

    private var browseStyle: Style? = null
    private var browseLayers = emptyList<String>()
    private var browseQuery: com.mapbox.common.Cancelable? = null
    private var browseTapRequest = 0L
    private var tapUpDispatched = false

    /** Start the place hit test on release, without waiting for the SDK's double-tap interval. */
    fun tapUp(x: Float, y: Float) {
        if (model.dismissMapReport()) { tapUpDispatched = true; return }
        val mapView = view ?: return
        val navigatingRoad = model.nav != null
        if (!ready || model.tab != AppTab.MAP || model.showLayers || model.isGuiding && !navigatingRoad || model.cruise != null ||
            model.directions != null || model.mapTransitTrip != null || model.indoorView != null ||
            model.stopSearch != null || model.placingStop ||
            model.placingEndpoint != null || model.profileRoute != null || model.offlineSelecting) return
        val pixel = ScreenCoordinate(x.toDouble(), y.toDouble())
        val point = mapView.mapboxMap.coordinateForPixel(pixel)
        if (!point.latitude().isFinite() || !point.longitude().isFinite()) return
        if (model.streetView != null) {
            tapUpDispatched = true
            if (!model.hideMapPois) {
                val svLayers = listOf("kite-vela-mine", GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED, OpenMapStyle.POIS)
                    .filter { style?.styleLayerExists(it) == true }
                if (svLayers.isNotEmpty()) {
                    val map = mapView.mapboxMap
                    map.queryRenderedFeatures(RenderedQueryGeometry(hitBox(mapView, pixel, 16.0)), RenderedQueryOptions(svLayers, null)) { result ->
                        if (model.streetView == null) return@queryRenderedFeatures
                        val hit = result.value.orEmpty()
                            .minByOrNull { distanceFromTap(map, pixel, it.queriedFeature.feature.geometry() as? Point) }
                        val feature = hit?.queriedFeature?.feature
                        val loc = feature?.geometry() as? Point
                        if (feature != null && loc != null) {
                            fun str(key: String) = feature.getProperty(key)?.takeIf { it.isJsonPrimitive }?.asString
                            val id = str("id")
                            val resolved: Place? = when {
                                "kite-vela-mine" in hit.layers -> id?.let(model::myPlace)
                                GOOGLE_PLACES in hit.layers || KiteMap.GOOGLE_UNREVIEWED in hit.layers -> id?.let(kite::googlePlace)
                                OpenMapStyle.POIS in hit.layers -> {
                                    val name = OpenMapStyle.title(str("name:cs").takeIf { czechUi } ?: str("name") ?: str("name:en"), str("subclass"), str("class"))
                                    Place("osm:${loc.latitude()},${loc.longitude()}:$name", name, loc.kite(), "osm", category = str("subclass") ?: str("class"))
                                }
                                else -> null
                            }
                            if (resolved != null) {
                                model.openStreetViewPlace(resolved)
                                return@queryRenderedFeatures
                            }
                        }
                        model.streetViewMapTapped(point.kite())
                    }
                    return
                }
            }
            model.streetViewMapTapped(point.kite())
            return
        }
        if (model.streetViewMapTapped(point.kite())) {
            tapUpDispatched = true
            return
        }
        tapUpDispatched = true
        if (navigatingRoad) reportAt(mapView, point) { navigationPlaceAt(mapView, point, longPress = false) }
        else browseAt(mapView, point, pixel)
    }

    private fun distanceFromTap(map: MapboxMap, pixel: ScreenCoordinate, at: Point?): Double {
        if (at == null) return Double.POSITIVE_INFINITY
        val marker = map.pixelForCoordinate(at)
        return kotlin.math.hypot(marker.x - pixel.x, marker.y - pixel.y)
    }

    private fun browseAt(mapView: MapView, point: Point, screen: ScreenCoordinate? = null) {
        val tap = ++browseTapRequest
        val map = mapView.mapboxMap
        val pixel = screen ?: map.pixelForCoordinate(point)
        val reportLayers = if (kite.hasWazeMarkers) WAZE_HITS else emptyList()
        val layers = reportLayers + listOf("kite-vela-selected", "kite-search-hit", "kite-vela-results", KiteMap.SEARCH_SELECTED,
            "kite-vela-mine", "kite-vela-livecams", "kite-vela-cameras",
            "${KiteMap.LIVE_TRANSIT_VEHICLES}-label", KiteMap.LIVE_TRANSIT_VEHICLES, KiteMap.RIDE_STOPS,
            KiteMap.TRANSIT_STOPS, "${KiteMap.TRANSIT_STOPS}-dots", GOOGLE_PLACES, OpenMapStyle.POIS, KiteMap.GOOGLE_UNREVIEWED)
        val detail = model.transitDetail
        val active = style ?: return
        if (browseStyle !== active) {
            browseLayers = (layers + WAZE_HITS).distinct().filter { active.styleLayerExists(it) }
            browseStyle = active
        }
        val existingLayers = if (detail != null) listOf(KiteMap.RIDE_STOPS)
            else browseLayers.filter { it in layers }
        val hitbox = RenderedQueryGeometry(hitBox(mapView, pixel, 20.0))
        fun current() = view === mapView && tap == browseTapRequest && !movingFromTouch &&
            model.tab == AppTab.MAP && !model.showLayers && !model.isGuiding && model.streetView == null &&
            model.transitDetail === detail && (detail != null || model.directions == null) && model.stopSearch == null
        browseQuery = map.queryRenderedFeatures(hitbox, RenderedQueryOptions(existingLayers, null)) { result ->
            if (!current()) return@queryRenderedFeatures
            val hits = result.value.orEmpty()
            if (detail != null && hits.isEmpty()) {
                model.closeTransitStop()
                return@queryRenderedFeatures
            }
            val vehicleHit = hits.firstOrNull { KiteMap.LIVE_TRANSIT_VEHICLES in it.layers || "${KiteMap.LIVE_TRANSIT_VEHICLES}-label" in it.layers }
            val stopHit = hits.firstOrNull { KiteMap.TRANSIT_STOPS in it.layers || "${KiteMap.TRANSIT_STOPS}-dots" in it.layers }
            if (vehicleHit != null && stopHit != null && kite.chooseTransitHit(
                    vehicleHit.queriedFeature.feature.getStringProperty("id"),
                    stopHit.queriedFeature.feature.getStringProperty("id"))) return@queryRenderedFeatures
            val reports = hits.filter { it.layers.any { layer -> layer in WAZE_HITS } }
            val candidates = reports.ifEmpty { hits }
            val hit = if (candidates.size <= 1) candidates.firstOrNull() else {
                val points = candidates.mapNotNull { item ->
                    (item.queriedFeature.feature.geometry() as? Point)?.let { item to it }
                }
                val coords = map.pixelsForCoordinates(points.map { it.second })
                coords.indices.minByOrNull { i ->
                    val dx = coords[i].x - pixel.x
                    val dy = coords[i].y - pixel.y
                    dx * dx + dy * dy
                }?.let { points.getOrNull(it)?.first }
            }
            val feature = hit?.queriedFeature?.feature
            val loc = feature?.geometry() as? Point
            if (feature != null && loc != null) {
                fun str(key: String) = feature.getProperty(key)?.takeIf { it.isJsonPrimitive }?.asString
                val id = str("id")
                if ((KiteMap.LIVE_TRANSIT_VEHICLES in hit.layers || "${KiteMap.LIVE_TRANSIT_VEHICLES}-label" in hit.layers) &&
                    model.selectLiveTransitVehicle(id)) return@queryRenderedFeatures
                if (KiteMap.RIDE_STOPS in hit.layers && model.activeObehyStops.isNotEmpty()) {
                    val stopId = str("stopId")
                    val matched = model.activeObehyStops.firstOrNull { it.id == stopId }
                        ?: model.activeObehyStops.minByOrNull { it.location.distanceTo(loc.kite()) }
                    if (matched != null) {
                        model.tapRouteStop(matched)
                        return@queryRenderedFeatures
                    }
                }
                if (hit.layers.any { it in WAZE_HITS }) {
                    if (kite.openWazeAlert(id)) {
                        model.closeTransitStop()
                        mapView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        return@queryRenderedFeatures
                    }
                } else {
                    if ("kite-vela-livecams" in hit.layers && kite.openLiveCamera(id) ||
                        "kite-vela-cameras" in hit.layers && kite.openSurveillanceCamera(str("surveillanceId"))) return@queryRenderedFeatures
                    if ("kite-vela-mine" in hit.layers && id != null) {
                        model.myPlace(id)?.let { model.select(it); return@queryRenderedFeatures }
                    }
                    if (id != null && id == model.selected?.id) {
                        if (model.detent == SheetDetent.PEEK) model.detent = SheetDetent.HALF
                        return@queryRenderedFeatures
                    }
                    if (kite.openSearchResult(id) || kite.openOutdoorPlace(id) || kite.openGooglePlace(id)) return@queryRenderedFeatures
                    val subclass = str("subclass")
                    val klass = str("class")
                    if (klass != null || subclass != null) {
                        val name = OpenMapStyle.title(str("name:cs").takeIf { czechUi } ?: str("name"), subclass, klass)
                        val place = Place("osm:${loc.latitude()},${loc.longitude()}:$name", name, loc.kite(), "osm", category = subclass ?: klass)
                        val stop = place.copy(category = listOfNotNull(klass, subclass).distinct().joinToString(" "))
                        if (TransitMapStop.isStop(stop)) model.showTransitStop(stop) else model.selectMapPlace(place)
                        return@queryRenderedFeatures
                    }
                }
            }
            browseQuery = map.queryRenderedFeatures(StandardPoi(), hitbox) nativeHit@{ features ->
                if (!current()) return@nativeHit
                val poi = features.filter { !it.name.isNullOrBlank() || it.maki != null }
                    .minByOrNull { distanceFromTap(map, pixel, it.geometry) }
                if (poi == null) {
                    kite.emptyBrowseTap()
                    return@nativeHit
                }
                val at = poi.geometry.kite()
                val isStop = poi.group == "transit" && poi.maki !in setOf("airport", "airfield", "heliport")
                val label = if (isStop && poi.name.isNullOrBlank()) kt("Transit stop", "Zastávka")
                    else OpenMapStyle.title(poi.name, poi.maki, null)
                if (isStop) {
                    model.showTransitStop(Place("mapbox-stop:${at.lat},${at.lng}", label, at,
                        "mapbox", category = poi.maki ?: "Transit stop"))
                } else {
                    model.select(Place("mapbox:${at.lat},${at.lng}:$label", label, at,
                        "mapbox", category = poi.maki))
                }
            }
        }
    }

    private fun navigationPlaceAt(mapView: MapView, point: Point, longPress: Boolean) {
        if (model.navAlternativePreview != null) {
            if (!longPress) {
                val map = mapView.mapboxMap
                val at = map.pixelForCoordinate(point)
                val hit = ScreenBox(ScreenCoordinate(at.x - 16, at.y - 16), ScreenCoordinate(at.x + 16, at.y + 16))
                map.queryRenderedFeatures(RenderedQueryGeometry(hit), RenderedQueryOptions(listOf("kite-alt-focus", "kite-alt"), null)) { result ->
                    if (view === mapView) result.value?.firstOrNull()?.queriedFeature?.feature
                        ?.getStringProperty("routeId")?.let(model::selectNavAlternative)
                }
            }
            return
        }
        val nav = model.nav ?: return
        val map = mapView.mapboxMap
        val pixel = map.pixelForCoordinate(point)
        val hitbox = hitBox(mapView, pixel, 12.0)
        val layers = if (AppSettings.navigationPlaces) listOf(GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED, OpenMapStyle.POIS).filter { style?.styleLayerExists(it) == true } else emptyList()
        if (layers.isEmpty()) {
            if (!longPress) model.showNavigationPlace(null)
            else if (AppSettings.navigationHoldAnywhere) model.addNavigationPlace(model.navigationPin(point.kite()))
            return
        }
        map.queryRenderedFeatures(RenderedQueryGeometry(hitbox), RenderedQueryOptions(layers, null)) { result ->
            if (view !== mapView || model.nav !== nav || model.stopSearch != null || model.placingStop) return@queryRenderedFeatures
            for (hit in result.value.orEmpty()) {
                val feature = hit.queriedFeature.feature
                fun str(key: String) = feature.getProperty(key)?.takeIf { it.isJsonPrimitive }?.asString
                val at = feature.geometry() as? Point ?: continue
                val group = str("class")
                val subclass = str("subclass")
                val place = kite.googlePlace(str("id")) ?: if (subclass != null || group != null) {
                    val name = OpenMapStyle.title(str("name") ?: str("name:en"), subclass, group)
                    Place("osm:${at.latitude()},${at.longitude()}:$name", name, at.kite(), "osm", category = subclass ?: group)
                } else continue
                if (longPress) {
                    mapView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    model.addNavigationPlace(place)
                } else model.showNavigationPlace(place)
                return@queryRenderedFeatures
            }
            if (!longPress) model.showNavigationPlace(null)
            else if (AppSettings.navigationHoldAnywhere) model.addNavigationPlace(model.navigationPin(point.kite()))
        }
    }

    fun touch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                browseQuery?.cancel()
                browseQuery = null
                tapUpDispatched = false
                browseTapRequest++
                if (cameraEase != null) {
                    cancelCameraEase()
                    view?.let(::copyCameraToKite)
                }
                movingFromTouch = false
                submittedCamera = null
                view?.let { mapView ->
                    mapView.removeCallbacks(viewportSettled); settling = false
                    val cs = mapView.mapboxMap.cameraState
                    downCenter = cs.center.kite()
                    downZoom = cs.zoom
                    downBearing = cs.bearing
                }
                cancelDeclutter()
                viewportMoving = true
            }
            MotionEvent.ACTION_MOVE -> if (!movingFromTouch && model.glide.mapTouched && model.glide.mapGestureMoved) {
                movingFromTouch = true
                browseTapRequest++
                kite.keepCamera()
                model.onUserMapGesture()
                model.mapNavigator?.following = false
                model.transitGuidance?.following = false
                model.stopTransitOverview()
                model.browseFollowing = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                model.glide.mapTouched = false
                val mapView = view
                if (mapView != null) {
                    val cs = mapView.mapboxMap.cameraState
                    val moved = movingFromTouch ||
                        (downCenter?.distanceTo(cs.center.kite()) ?: 0.0) > 1.5 ||
                        kotlin.math.abs(cs.zoom - downZoom) > 0.015 ||
                        Geo.diff(cs.bearing, downBearing) > 0.5
                    if (moved) {
                        val liftCenter = cs.center.kite()
                        val liftZoom = cs.zoom
                        mapView.post { if (view === mapView && !model.glide.mapTouched) kite.prefetchViewportPlaces(liftCenter, liftZoom, moving = true) }
                        scheduleViewportSettled(mapView)
                    } else {
                        movingFromTouch = false
                        viewportMoving = false
                        flushOverlays()
                        kite.refreshPosition()
                    }
                } else {
                    movingFromTouch = false
                    viewportMoving = false
                }
            }
        }
    }

    private fun failStyle() {
        if (destroying || failed || style != null) return
        watchdog?.cancel()
        ready = false
        failed = true
        Log.w("KiteScenery", "Mapbox style unavailable")
    }

    fun setLook(value: Look) {
        val previous = look
        if (previous == value) return
        look = value
        val horizonChanged = previous.horizonNight() != value.horizonNight()
        val tunnelTransition = previous.tunnel != value.tunnel && !horizonChanged
        if (shouldReloadStyle(previous, value)) load()
        else style?.let {
            try {
                if (tunnelTransition) it.setStyleTransition(com.mapbox.maps.TransitionOptions.Builder()
                    .duration(if (AppSettings.reducedMotion) 0L else 170L).delay(0L).build())
                applyLook(it, previous)
            } catch (e: RuntimeException) {
                Log.w("KiteScenery", "Could not apply map appearance", e)
            }
        }
    }

    fun syncFromKite(camera: CameraPosition) {
        if (model.mapNavigator?.following == true || cameraEase != null || model.glide.mapTouched || movingFromTouch) return
        submitCamera(camera, force = false)
    }

    private var streetRequestAt = 0L
    private var streetRequestKey: Pair<String, Int>? = null

    private var streetChrome = MapIcons.BadgeColors.FALLBACK
    private var streetLabels = emptyList<NavigationStreetLabels.Label>()
    private data class StreetSprite(val name: String, val fill: Int, val ink: Int, val border: Int)
    private val streetSprites = mutableMapOf<Int, StreetSprite>()

    fun setStreetChrome(colors: MapIcons.BadgeColors) {
        if (streetChrome == colors) return
        streetChrome = colors
        style?.let(::publishStreetLabels)
    }

    private fun publishStreetLabels(st: Style) {
        if (streetLabels.isEmpty()) {
            updateOverlay(CROSS_STREETS) { EMPTY }
            return
        }
        fun hex(color: Int) = String.format(java.util.Locale.ROOT, "#%06X", color and 0xFFFFFF)
        val (text, ground) = look.palette.sideStreetLabel(look.dark)
        val fill = Color.parseColor(mixMapColor(ground, hex(streetChrome.surface), 0.10))
        val ink = Color.parseColor(text)
        val accent = mixMapColor(look.palette[MapColor.ROUTE], hex(streetChrome.accent), 0.5)
        val border = Color.parseColor(mixMapColor(ground, accent, if (look.dark) 0.42 else 0.34))
        val requested = streetLabels.map { StreetSprite(it.name, fill, ink, border) }
        val reusable = streetSprites.entries.associate { (slot, sprite) -> sprite to slot }
        val kept = requested.mapNotNull(reusable::get).toSet()
        val free = (0 until NavigationStreetLabels.MAX_LABELS).asSequence().filterNot { it in kept }.iterator()
        val symbols = streetLabels.zip(requested).mapNotNull { (label, sprite) ->
            val existing = reusable[sprite]
            val slot = existing ?: if (free.hasNext()) free.next() else return@mapNotNull null
            val id = "kite-side-street-$slot"
            if (existing == null) {
                registerStyleBitmap(
                    st,
                    id,
                    MapIcons.streetCallout(sprite.name, sprite.fill, sprite.ink, sprite.border),
                    MapIcons.BADGE_SUPERSAMPLE,
                )
                streetSprites[slot] = sprite
            }
            Feature.fromGeometry(Point.fromLngLat(label.at.lng, label.at.lat)).apply { addStringProperty("icon", id) }
        }
        updateOverlay(CROSS_STREETS) { FeatureCollection.fromFeatures(symbols).toJson() }
    }

    private fun clearStreetLabels() {
        streetRequestKey = null
        streetLabels = emptyList()
        updateOverlay(CROSS_STREETS) { EMPTY }
    }

    fun syncTurnPreview() {
        if (model.navigatingStep != null || model.mapNavigator?.following != true) {
            if (streetRequestKey != null || streetLabels.isNotEmpty()) clearStreetLabels()
        }
    }

    private fun sampleCrossStreets() {
        val v = view ?: return
        if (style == null) return
        val nav = model.nav
        val p = nav?.progress
        if (nav == null || p == null || p.offRoute || !nav.following || model.navigatingStep != null || look.satellite ||
            (submittedCamera?.zoom ?: 0.0) < 14.5) {
            if (streetRequestKey != null || streetLabels.isNotEmpty()) {
                nav?.nearbyRoadName = null
                clearStreetLabels()
            }
            return
        }
        val key = nav.route.id to (p.alongMeters / 90).toInt()
        val now = android.os.SystemClock.elapsedRealtime()
        if (key == streetRequestKey || now - streetRequestAt < 2500) return
        streetRequestAt = now
        streetRequestKey = key
        val line = nav.route.polyline
        val w = v.width.toDouble()
        val h = v.height.toDouble()
        if (w <= 0.0 || h <= 0.0) return
        // Sample the forward road corridor rather than the full screen to keep native feature queries light.
        v.mapboxMap.queryRenderedFeatures(RenderedQueryGeometry(ScreenBox(ScreenCoordinate(w * 0.15, h * 0.15),
            ScreenCoordinate(w * 0.85, h * 0.80))),
            RenderedQueryOptions(listOf(NAMED_ROADS), null)) { result ->
            if (model.nav !== nav || !nav.following || model.navigatingStep != null || streetRequestKey != key) return@queryRenderedFeatures
            val raw = result.value.orEmpty()
            if (raw.isEmpty()) {
                // Initial tiles may still be loading at the position of the camera.
                streetRequestKey = null
                return@queryRenderedFeatures
            }
            model.scope.launch {
                val computed = withContext(Dispatchers.Default) {
                    val ways = raw.asSequence().take(120).mapNotNull { item ->
                        val feature = item.queriedFeature.feature
                        val path = (feature.geometry() as? LineString)?.coordinates()?.map { it.kite() } ?: return@mapNotNull null
                        val name = feature.getStringProperty("name")?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                        if (path.size >= 2) name to path else null
                    }.distinct().toList()
                    if (ways.isEmpty()) null else NavigationStreetLabels.find(line, p.alongMeters, ways)
                }
                if (model.nav !== nav || !nav.following || model.navigatingStep != null || streetRequestKey != key) return@launch
                if (computed == null) {
                    streetRequestKey = null
                    return@launch
                }
                val (road, labels) = computed
                nav.nearbyRoadName = road
                if (streetLabels != labels) {
                    streetLabels = labels
                    style?.let(::publishStreetLabels)
                }
            }
        }
    }

    fun followCamera(camera: CameraPosition, takeover: Boolean) {
        val mapView = view ?: return
        if (takeover || cameraEase != null) {
            cancelCameraEase()
            mapView.camera.cancelAllAnimators()
        }
        submitCamera(camera, force = takeover)
        if (takeover) {
            mapView.removeCallbacks(viewportSettled); settling = false
            viewportMoving = false
            flushOverlays()
        }
        if (!model.glide.flyingToArrow) sampleCrossStreets()
    }

    private fun submitCamera(camera: CameraPosition, force: Boolean) {
        val map = view?.mapboxMap ?: return
        val at = camera.target ?: return
        val insets = camera.padding ?: DoubleArray(4)
        val previous = submittedCamera
        if (previous != null && !force) {
            val p = previous.padding ?: DoubleArray(4)
            if (abs(previous.zoom - camera.zoom) < 0.0007 && abs(previous.tilt - camera.tilt) < 0.05 &&
                abs((previous.bearing - camera.bearing + 540) % 360 - 180) < 0.06 &&
                insets.indices.all { abs(p[it] - insets[it]) < 0.4 } &&
                previous.target?.kite()?.distanceTo(at.kite())?.let { it < 0.14 } == true) return
        }
        movingFromTouch = false
        submittedCamera = camera
        cameraOptions(camera)?.let(map::setCamera)
    }

    @Volatile var flyoverActive: Boolean = false

    fun flyoverEnter(center: LatLng, zoom: Double, bearing: Double, pitch: Double, onReady: () -> Unit) {
        val mapView = view ?: run { onReady(); return }
        cancelCameraEase()
        val target = CameraOptions.Builder()
            .center(Point.fromLngLat(center.lng, center.lat))
            .zoom(zoom)
            .bearing(bearing)
            .pitch(pitch.coerceIn(0.0, 68.0))
            .build()
        cameraEase = mapView.mapboxMap.easeTo(target, mapAnimationOptions {
            duration(850L)
            interpolator(cameraEasing)
        })
        cameraEaseSync = model.scope.launch {
            delay(860L)
            cameraEase = null
            onReady()
        }
    }

    fun flyoverStep(center: LatLng, zoom: Double, bearing: Double, pitch: Double) {
        val map = view?.mapboxMap ?: return
        if (cameraEase != null || model.glide.mapTouched) return
        map.setCamera(
            CameraOptions.Builder()
                .center(Point.fromLngLat(center.lng, center.lat))
                .zoom(zoom)
                .bearing(bearing)
                .pitch(pitch.coerceIn(0.0, 68.0))
                .build(),
        )
    }

    private fun cameraOptions(camera: CameraPosition): CameraOptions? {
        val at = camera.target ?: return null
        val padding = camera.padding ?: DoubleArray(4)
        return CameraOptions.Builder().center(Point.fromLngLat(at.longitude, at.latitude))
            .zoom(camera.zoom).pitch(camera.tilt.coerceIn(0.0, 68.0)).bearing(camera.bearing)
            .padding(EdgeInsets(padding[1], padding[0], padding[3], padding[2])).build()
    }

    private var compassWriteCenter: LatLng? = null

    fun rotateBearing(bearing: Double): Boolean {
        val map = view?.mapboxMap ?: return false
        if (!flyoverActive && cameraEase == null && !model.glide.mapTouched && Geo.diff(map.cameraState.bearing, bearing) >= 0.1) {
            compassWriteAt = android.os.SystemClock.elapsedRealtime()
            compassWriteCenter = map.cameraState.center.kite()
            map.setCamera(CameraOptions.Builder().bearing(bearing).build())
        }
        return true
    }

    fun animateCamera(position: CameraPosition, duration: Int): Boolean {
        val mapView = view ?: return false
        if (model.mapNavigator?.following == true) return false
        syncTurnPreview()
        val target = cameraOptions(position) ?: return false
        cancelCameraEase()
        model.map?.cancelTransitions()
        movingFromTouch = false
        submittedCamera = position
        if (duration <= 0) {
            mapView.camera.cancelAllAnimators()
            mapView.mapboxMap.setCamera(target)
            copyCameraToKite(mapView)
            scheduleViewportSettled(mapView)
            return true
        }
        mapView.removeCallbacks(viewportSettled); settling = false
        cancelDeclutter()
        viewportMoving = true
        val currentCenter = mapView.mapboxMap.cameraState.center.kite()
        val targetCenter = position.target?.kite()
        // Pre-warm destination POIs immediately as the camera begins flying so pins are already there on landing.
        if (targetCenter != null && targetCenter.isWebMercatorCoordinate()) {
            kite.prefetchViewportPlaces(targetCenter, position.zoom, moving = false)
        }
        val useFlyTo = duration >= 700 && targetCenter != null && currentCenter.distanceTo(targetCenter) >= 1_500.0
        cameraEase = if (useFlyTo) {
            mapView.mapboxMap.flyTo(target, mapAnimationOptions {
                duration(duration.toLong())
            })
        } else {
            mapView.mapboxMap.easeTo(target, mapAnimationOptions {
                duration(duration.toLong())
                interpolator(cameraEasing)
            })
        }
        cameraEaseSync = model.scope.launch {
            delay(duration + 30L)
            cameraEase = null
            if (view === mapView && model.mapNavigator?.following != true) viewportSettled.run()
        }
        return true
    }

    private val cameraEasing by lazy { android.view.animation.PathInterpolator(0.16f, 0.84f, 0.24f, 1f) }

    private fun cancelCameraEase() {
        cameraEaseSync?.cancel()
        cameraEaseSync = null
        cameraEase?.cancel()
        cameraEase = null
    }

    fun cameraPosition(): CameraPosition? = view?.let(::cameraPosition)

    fun arrowOnScreen(camera: CameraPosition): Boolean {
        val mapView = view ?: return false
        if (mapView.width == 0 || mapView.height == 0) return false
        val at = camera.target ?: return false
        val pixel = mapView.mapboxMap.pixelForCoordinate(Point.fromLngLat(at.longitude, at.latitude))
        return NavGlide.matchesArrowPosition(pixel.x, pixel.y, mapView.width, mapView.height, camera.padding,
            11 * mapView.resources.displayMetrics.density.toDouble())
    }

    private fun cameraPosition(mapView: MapView): CameraPosition {
        val c = mapView.mapboxMap.cameraState
        val p = c.padding
        return CameraPosition.Builder().target(c.center.kite().ml())
            .zoom(c.zoom).bearing(c.bearing).tilt(c.pitch).padding(p.left, p.top, p.right, p.bottom).build()
    }

    private fun copyCameraToKite(mapView: MapView) {
        if (model.mapNavigator?.following != true) kite.syncFromScenery(cameraPosition(mapView))
    }

    private var placesOverlayJob: Job? = null
    private var deferredPlacesJson: String? = null

    fun updateOverlay(id: String, json: () -> String) {
        if (id !in overlaySources || view == null) return
        // Encode asynchronously and publish the latest batch after the gesture.
        if (id == "kite-google-places") {
            placesOverlayJob?.cancel()
            placesOverlayJob = model.scope.launch {
                val value = withContext(Dispatchers.Default) { runCatching { json() }.getOrNull() } ?: return@launch
                val changed = overlayData.put(id, value) != value
                val st = style?.takeIf { it.isValid() }
                if (st == null || viewportMoving) {
                    if (changed) deferredPlacesJson = value
                    return@launch
                }
                if (changed) {
                    deferredPlacesJson = null
                    runCatching { st.getSourceAs<GeoJsonSource>(id)?.data(value) }
                }
            }
            return
        }
        // The selected pin must never sit behind a queue of car, path and transit updates.
        if (id == "vela-selected" || id == KiteMap.SEARCH_SELECTED || id == KiteMap.STOP_SELECTED) {
            val value = json()
            if (overlayData.put(id, value) != value) {
                style?.takeIf { it.isValid() }?.let { st ->
                    runCatching { st.getSourceAs<GeoJsonSource>(id)?.data(value) }
                }
            }
            return
        }
        pendingOverlays[id] = json
        flushOverlays()
    }

    private fun flushOverlays() {
        if (!viewportMoving) {
            val pendingPlaces = deferredPlacesJson
            if (pendingPlaces != null) {
                deferredPlacesJson = null
                style?.takeIf { it.isValid() }?.let { st ->
                    runCatching { st.getSourceAs<GeoJsonSource>("kite-google-places")?.data(pendingPlaces) }
                }
            }
        }
        if (overlayJob?.isActive == true) return
        fun canPublish(source: String) = !viewportMoving || source !in viewportSources
        if (pendingOverlays.keys.none(::canPublish)) return
        overlayJob = model.scope.launch {
            while (view != null) {
                val batch = pendingOverlays.entries.asSequence().filter { canPublish(it.key) }
                    .take(2).associate { it.key to it.value }
                if (batch.isEmpty()) break
                batch.keys.forEach(pendingOverlays::remove)
                val encoded = withContext(Dispatchers.Default) {
                    batch.mapNotNull { (k, encode) ->
                        runCatching { k to encode() }.getOrNull()
                    }.toMap()
                }
                val st = style?.takeIf { it.isValid() }
                for ((source, value) in encoded) {
                    if (source in pendingOverlays) continue
                    if (!canPublish(source)) {
                        pendingOverlays[source] = { value }
                    } else if (overlayData.put(source, value) != value && st != null) {
                        runCatching { st.getSourceAs<GeoJsonSource>(source)?.data(value) }
                        if (source == "vela-route") applyRouteTrimToStyle(st, routeTrim)
                    }
                }
                if (pendingOverlays.isNotEmpty()) delay(16) else yield()
            }
        }
    }

    fun detach(mapView: MapView) {
        cancelDeclutter()
        if (view !== mapView) return
        destroying = true
        cancelCameraEase()
        radarSubscription?.cancel()
        radarSubscription = null
        radarLayers.reset()
        cameraSubscription?.cancel()
        cameraSubscription = null
        attributionDialog?.onStop()
        attributionDialog = null
        mapView.removeCallbacks(viewportSettled); settling = false
        viewportMoving = false
        errorSubscription?.cancel()
        lampJob?.cancel()
        watchdog?.cancel()
        styleSetup?.cancel()
        styleRequest++
        lastLampCell = null
        lastLampCenter = null
        lampRequestAt = 0L
        lastCopiedCenter = null
        lastCopiedZoom = -1.0
        lastAppliedOsmFilter = null
        pendingOsmFilter = null
        model.glide.mapTouched = false
        movingFromTouch = false
        ready = false
        style = null
        view = null
        overlayJob?.cancel()
        pendingOverlays.clear()
        placesOverlayJob?.cancel()
        deferredPlacesJson = null
        overlayData.clear()
        prepareRoute(null, 0)
        lampRequests.values.forEach { it.cancel() }
        lampRequests.clear()
        routeTileDescriptor = null
    }

    private fun load() {
        val v = view ?: return
        basemapLoaded = false
        cancelCameraEase()
        styleSetup?.cancel()
        style = null
        lampJob?.cancel()
        lastLampCell = null
        lastLampCenter = null
        lampRequestAt = 0L
        lastAppliedOsmFilter = null
        pendingOsmFilter = null
        val payload = if (look.satellite) SatelliteStyle.json(mapbox = true, source = look.satelliteSource)
            else StandardBasemap.json(look.dark, look.palette, look.buildings, look.trees, look.indoor, look.shadows)
        submittedCamera = null
        val request = ++styleRequest
        watchdog?.cancel()
        watchdog = model.scope.launch {
            delay(15_000)
            if (request == styleRequest) failStyle()
        }
        v.mapboxMap.loadStyle(payload) { loaded ->
            if (destroying || failed || view !== v || request != styleRequest) return@loadStyle
            basemapLoaded = true
            styleSetup = model.scope.launch {
                try {
                    streetSprites.clear()
                    val landBg = runCatching { android.graphics.Color.parseColor(look.palette[MapColor.LAND]) }
                        .getOrDefault(if (look.dark) 0xFF141820.toInt() else 0xFFF2F3F5.toInt())
                    v.setBackgroundColor(landBg)
                    if (!look.satellite && (look.driving || look.guiding)) ensureBasemapDetails(loaded)
                    addOverlays(loaded)
                    applyTransitFiltersToStyle(loaded)
                    if (destroying || failed || view !== v || request != styleRequest) return@launch
                    addPlaces(loaded)
                    addSelectionAndStreetView(loaded)
                    applyOutdoorLayers(loaded)
                    if (look.traffic) ensureTrafficLayer(loaded)
                    if (!look.satellite && look.lamps) ensureLamps(loaded)
                    if (destroying || failed || view !== v || request != styleRequest) return@launch
                    applyLook(loaded)
                    applyPinSizes(loaded)
                    watchdog?.cancel()
                    style = loaded
                    refreshRadar(loaded)
                    // A badge can first be requested while the renderer has no style to receive it.
                    badgeImages.forEach { (id, bitmap) -> registerStyleBitmap(loaded, id, bitmap, badgeScales[id] ?: 1f) }
                    savedImages.forEach { (id, bitmap) -> loaded.addImage(id, bitmap) }
                    val guidanceCamera = model.glide.followingCamera
                    val latestCamera = guidanceCamera ?: submittedCamera ?: model.map?.cameraPosition
                    submittedCamera = null
                    if (guidanceCamera != null) followCamera(guidanceCamera, takeover = true)
                    else latestCamera?.let { submitCamera(it, force = true) }
                    overlayData.forEach { (id, json) -> loaded.getSourceAs<GeoJsonSource>(id)?.data(json) }
                    positionData.forEach { (id, json) -> loaded.getSourceAs<GeoJsonSource>(id)?.data(json) }
                    val alreadyVisible = ready
                    if (!alreadyVisible) {
                        // Wait for Mapbox to render at least one non-black frame before swapping the SurfaceView in.
                        val firstFrame = kotlinx.coroutines.CompletableDeferred<Unit>()
                        val frameSub = runCatching {
                            v.mapboxMap.subscribeRenderFrameFinished {
                                if (!firstFrame.isCompleted) firstFrame.complete(Unit)
                            }
                        }.getOrNull()
                        try {
                            kotlinx.coroutines.withTimeoutOrNull(360L) { firstFrame.await() }
                        } finally {
                            frameSub?.cancel()
                        }
                        if (destroying || failed || view !== v || request != styleRequest) return@launch
                    }
                    ready = true
                    // Everything held back while the style was loading goes out with the first frame.
                    viewportMoving = false
                    flushOverlays()
                    if (alreadyVisible) kite.refreshScenery()
                    refreshLamps()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    style = null
                    Log.w("KiteScenery", "Mapbox style setup failed", e)
                    failStyle()
                }
            }
        }
    }

    private fun applyLook(st: Style, previous: Look? = null) {
        val themeChanged = previous == null || previous.dark != look.dark
        if (previous?.locale != look.locale) {
            runCatching { st.localizeLabels(look.locale) }.onFailure { Log.i("KiteScenery", "Map labels use the basemap language") }
        }
        if (themeChanged) {
            if (st.styleLayerExists(HIKING_PEAKS)) ensureOutdoorDetails(st)
            val text = if (look.dark) "#B9C2CF" else "#192128"
            val halo = if (look.dark) "#12161C" else "#FFFFFF"
            for (id in listOf(GOOGLE_PLACES, KiteMap.GOOGLE_UNREVIEWED)) {
                if (!st.styleLayerExists(id)) continue
                st.setStyleLayerProperty(id, "text-halo-color", Value.valueOf(halo))
                st.setStyleLayerProperty(id, "text-halo-width", Value.valueOf(1.25))
                st.setStyleLayerProperty(id, "text-halo-blur", Value.valueOf(if (look.dark) 0.55 else 0.30))
            }
            for (id in listOf(OpenMapStyle.POIS, KiteMap.TRANSIT_STOPS, "kite-vela-mine", "kite-vela-results", "kite-vela-selected")) {
                if (!st.styleLayerExists(id)) continue
                st.setStyleLayerProperty(id, "text-color", Value.valueOf(text))
                st.setStyleLayerProperty(id, "text-halo-color", Value.valueOf(halo))
                st.setStyleLayerProperty(id, "text-halo-width", Value.valueOf(1.25))
                st.setStyleLayerProperty(id, "text-halo-blur", Value.valueOf(if (look.dark) 0.75 else 0.35))
                if (id == OpenMapStyle.POIS) {
                    Value.fromJson("""["interpolate",["linear"],["zoom"],13,10.5,16,11.8,18,12.8]""").value?.let {
                        st.setStyleLayerProperty(id, "text-size", it)
                    }
                }
            }
            Value.fromJson(indoorFill(look.dark)).value?.let { st.setStyleLayerProperty("${KiteMap.INDOOR}-fill", "fill-color", it) }
            st.setStyleLayerProperty("${KiteMap.INDOOR}-labels", "text-color", Value.valueOf(text))
            st.setStyleLayerProperty("${KiteMap.INDOOR}-labels", "text-halo-color", Value.valueOf(halo))
            if (st.styleLayerExists(OpenMapStyle.WALK_PATHS)) {
                st.setStyleLayerProperty(OpenMapStyle.WALK_PATHS, "line-color", Value.valueOf(if (look.dark) "#75E8AD" else "#188858"))
                st.setStyleLayerProperty(OpenMapStyle.WALK_PATHS, "line-opacity", Value.valueOf(if (look.dark) 0.99 else 0.82))
            }
            if (st.styleLayerExists(OpenMapStyle.BIKE_PATHS)) {
                st.setStyleLayerProperty(OpenMapStyle.BIKE_PATHS, "line-color", Value.valueOf(if (look.dark) "#78CFFF" else "#3276C6"))
                st.setStyleLayerProperty(OpenMapStyle.BIKE_PATHS, "line-opacity", Value.valueOf(if (look.dark) 0.99 else 0.82))
            }
            for (mode in OutdoorRouteTiles.Mode.entries) {
                val paint = Expression.fromRaw(OutdoorRouteTiles.paint(mode, look.dark))
                st.getLayerAs<LineLayer>(mode.source)?.lineColor(paint)
                st.getLayerAs<SymbolLayer>(mode.labels)?.textColor(paint)
                    ?.textHaloColor(if (look.dark) "#141B21" else "#FFFFF7")
            }
            val accentArgb = runCatching { turnArrowAccentHex?.let(Color::parseColor) }.getOrNull()
            if (previous == null) MapIcons.registerImages(look.dark, accentArgb) { id, bitmap -> st.addImage(id, bitmap) }
            else for (marker in DriveMarker.entries) {
                val bmp = MapIcons.drivePuck(marker, look.dark, accentArgb = accentArgb)
                st.addImage(marker.sprite, bmp)
                st.addImage(marker.mapSprite, MapIcons.scaledMapPuck(bmp))
            }
        }
        val paletteChanged = previous?.palette != look.palette
        if (themeChanged || paletteChanged || previous.satellite != look.satellite || previous.indoor != look.indoor ||
            previous.trees != look.trees || previous.buildings != look.buildings) {
            if (!look.satellite) {
                val config = StandardBasemap.config(look.dark, look.palette, look.buildings, look.trees, look.indoor)
                    .mapValuesTo(HashMap()) { (_, value) -> if (value is Boolean) Value.valueOf(value) else Value.valueOf(value.toString()) }
                if (previous?.tunnel == true && !look.tunnel && !look.horizonNight()) {
                    // Runtime import updates retain earlier keys, even if the daylight preset normally omits them.
                    config.putIfAbsent("colorHdRoads", Value.valueOf(look.palette.mapboxColor(MapColor.STREETS, look.dark)))
                }
                st.setStyleImportConfigProperties("basemap", config)
            }
        }
        if (themeChanged || previous.satellite != look.satellite || previous.driving != look.driving || previous.guiding != look.guiding) {
            if (!look.satellite && (look.driving || look.guiding)) ensureBasemapDetails(st)
            fun visible(id: String, on: Boolean) {
                if (st.styleLayerExists(id)) st.setStyleLayerProperty(id, "visibility", Value.valueOf(if (on) "visible" else "none"))
            }
            visible("kite-driving-side-streets", look.driving && !look.satellite)
            visible("kite-oneway", look.driving)
            visible("kite-guidance-places", look.guiding && !look.satellite)
            visible("kite-guidance-roads", look.guiding && !look.satellite)
            val labelInk = if (look.dark) "#E2E5EB" else "#233043"
            val labelHalo = if (look.dark) "#171A20" else "#FFFFFF"
            for (id in listOf("kite-guidance-places", "kite-guidance-roads")) {
                if (st.styleLayerExists(id)) st.getLayerAs<SymbolLayer>(id)?.textColor(labelInk)?.textHaloColor(labelHalo)
            }
            st.getLayerAs<LineLayer>(OpenMapStyle.RAIL_BASE)?.lineColor(Expression.fromRaw(OpenMapStyle.railBasePaint(look.dark)))
            st.getLayerAs<LineLayer>("kite-rail")?.lineColor(Expression.fromRaw(KiteMap.transitPaint(look.dark)))
            st.getLayerAs<LineLayer>("kite-rail-case")?.lineColor(if (look.dark) "#111826" else "#FFFFFF")
            st.getLayerAs<LineLayer>("${KiteMap.TRANSIT_NETWORK}-case")
                ?.lineColor(if (look.dark) 0xD90B121C.toInt() else 0xE0FFFFFF.toInt())
            st.getLayerAs<CircleLayer>("${KiteMap.TRANSIT_STOPS}-dots")
                ?.circleStrokeColor(if (look.dark) 0xFF0F172A.toInt() else Color.WHITE)
            st.getLayerAs<CircleLayer>(KiteMap.LIVE_TRANSIT_VEHICLES)
                ?.circleStrokeColor(if (look.dark) 0xFF0F172A.toInt() else Color.WHITE)
            st.getLayerAs<SymbolLayer>("${KiteMap.LIVE_TRANSIT_VEHICLES}-tag")
                ?.textColor(if (look.dark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt())
                ?.textHaloColor(if (look.dark) 0xEE0F172A.toInt() else 0xEEFFFFFF.toInt())
            st.getLayerAs<LineLayer>("kite-transit")?.lineColor(Expression.fromRaw(KiteMap.transitPaint(look.dark)))
            st.getLayerAs<CircleLayer>(KiteMap.RIDE_STOPS)?.circleColor(Expression.fromRaw(KiteMap.transitPaint(look.dark)))
            st.getLayerAs<LineLayer>("kite-transit-edge")?.lineColor(if (look.dark) "#0B121C" else "#FFFFFF")
            st.getLayerAs<LineLayer>("kite-transit-walk")?.lineColor(if (look.dark) "#EDF6FF" else "#5F6368")
            st.setStyleLayerProperty("kite-measure-edge", "line-color", Value.valueOf(if (look.dark) "#0D1117" else "#FFFFFF"))
            st.setStyleLayerProperty("kite-measure-edge", "line-opacity", Value.valueOf(if (look.dark) 0.72 else 0.86))
            if (st.styleLayerExists("kite-driving-side-streets")) {
                st.setStyleLayerProperty("kite-driving-side-streets", "line-color", Value.valueOf(if (look.dark) "#74839C" else "#FFFFFF"))
            }
            if (st.styleLayerExists("kite-oneway")) {
                st.setStyleLayerProperty("kite-oneway", "text-color", Value.valueOf(if (look.dark || look.satellite) "#D5D8DD" else "#40536A"))
                st.setStyleLayerProperty("kite-oneway", "text-halo-color", Value.valueOf(if (look.dark || look.satellite) "#1B2028" else "#FFFFFF"))
            }
        }
        if (paletteChanged) {
            st.getLayerAs<LineLayer>("kite-alt-focus")?.lineColor(look.palette[MapColor.ROUTE])
            val color = look.palette[MapColor.ROUTE]
            st.getLayerAs<LineLayer>("kite-route")?.lineColor(color)
            val rgb = Color.parseColor(color)
            val edge = Color.rgb(Color.red(rgb) / 3, Color.green(rgb) / 3, Color.blue(rgb) / 3)
            st.setStyleLayerProperty("kite-edge", "line-color", Value.valueOf(String.format(java.util.Locale.US, "#%06X", edge and 0xFFFFFF)))
        }
        if (themeChanged || paletteChanged) {
            if (st.styleLayerExists(KiteMap.GOOGLE_DOTS)) {
                st.setStyleLayerProperty(KiteMap.GOOGLE_DOTS, "circle-stroke-color", Value.valueOf(look.palette.previewColor(MapColor.LAND, look.dark)))
            }
            publishStreetLabels(st)
        }
        if (themeChanged || previous.shadows != look.shadows) {
            val lightsJson = if (previous != null) {
                StandardBasemap.runtimeLights(look.dark, look.horizonNight(), look.shadows)
            } else {
                StandardBasemap.lights(look.dark, look.horizonNight(), look.shadows)
            }
            lightsJson?.let { Value.fromJson(it).value }?.let(st::setStyleLights)
        }
        if (!look.satellite && (look.terrain || look.shade) && !st.styleSourceExists(DEM)) {
            st.addSource(RasterDemSource.Builder(DEM)
                .tiles(listOf("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"))
                .encoding(Encoding.TERRARIUM).tileSize(256).maxzoom(13).attribution("Terrain Tiles: Mapzen, AWS Open Data").build())
        }
        if (previous?.terrain != look.terrain) {
            if (look.terrain && !look.satellite) st.setTerrain(Terrain(DEM).exaggeration(1.15)) else st.removeTerrain()
        }
        if (previous?.shade != look.shade) {
            if (look.shade && !look.satellite && !st.styleLayerExists(SHADE))
                st.addOwnLayer(HillshadeLayer(SHADE, DEM).slot("bottom").hillshadeExaggeration(0.32))
            if (st.styleLayerExists(SHADE))
                st.setStyleLayerProperty(SHADE, "visibility", Value.valueOf(if (look.shade) "visible" else "none"))
        }
        if (!look.satellite && (themeChanged || previous.lamps != look.lamps)) {
            if (look.lamps) ensureLamps(st)
            for (id in listOf(LAMP_POST, LAMP_LENS, LAMP_POOL, LAMP_HALO)) {
                if (!st.styleLayerExists(id)) continue
                st.setStyleLayerProperty(id, "visibility", Value.valueOf(
                    if (look.lamps && (id !in setOf(LAMP_POOL, LAMP_HALO) || look.dark)) "visible" else "none"))
            }
            if (st.styleLayerExists(LAMP_LENS)) {
                st.setStyleLayerProperty(LAMP_LENS, "model-emissive-strength", Value.valueOf(if (look.dark) 1.0 else 0.15))
            }
            if (!look.lamps) {
                lampJob?.cancel()
                lampRequests.values.toList().forEach { it.cancel() }
                lampRequests.clear()
                lastLampCell = null
                lastLampCenter = null
                lampRequestAt = 0L
            } else refreshLamps()
        }
        if (previous?.driving != look.driving || previous?.satellite != look.satellite) {
            clearStreetLabels()
            if (!look.satellite && st.styleLayerExists(NAMED_ROADS)) st.setStyleLayerProperty(NAMED_ROADS, "visibility",
                Value.valueOf(if (look.driving) "visible" else "none"))
        }
        if (previous?.traffic != look.traffic) {
            if (look.traffic) ensureTrafficLayer(st)
            if (st.styleLayerExists(TRAFFIC)) {
                st.setStyleLayerProperty(TRAFFIC, "visibility", Value.valueOf(if (look.traffic) "visible" else "none"))
            }
        }
    }

    private fun ensureBasemapDetails(st: Style) {
        if (st.styleSourceExists("kite-streets-details")) return
        st.addSource(VectorSource.Builder("kite-streets-details").url("mapbox://mapbox.mapbox-streets-v8").build())
        st.addOwnLayer(LineLayer(NAMED_ROADS, "kite-streets-details").sourceLayer("road").slot("middle")
            .minZoom(14.5).filter(Expression.fromRaw("""["has","name"]"""))
            .lineColor(0xFF586D7E.toInt()).lineWidth(2.0).lineOpacity(0.01).visibility(Visibility.NONE))
        st.addOwnLayer(SymbolLayer("kite-guidance-places", "kite-streets-details").sourceLayer("place_label").slot("top")
            .minZoom(4.0).filter(Expression.fromRaw("""["all",["has","name"],
                ["any",["!",["has","worldview"]],["in","all",["get","worldview"]]],
                ["match",["get","type"],["country","state","city","town","village","suburb","quarter"],true,false]]"""))
            .textField(Expression.get("name")).textFont(listOf("DIN Offc Pro Medium", "Arial Unicode MS Regular"))
            .textSize(Expression.fromRaw("""["interpolate",["linear"],["zoom"],4,11.5,12,14.5,17,16.5]"""))
            .symbolSortKey(Expression.fromRaw("""["coalesce",["get","symbolrank"],99]"""))
            .textPadding(8.0).textHaloWidth(1.5).textHaloBlur(0.65).textEmissiveStrength(0.86)
            .visibility(Visibility.NONE))
        st.addOwnLayer(SymbolLayer("kite-guidance-roads", "kite-streets-details").sourceLayer("road").slot("top")
            .minZoom(14.5).filter(Expression.fromRaw("""["all",["has","name"],["match",["get","class"],
                ["motorway","trunk","primary","secondary","tertiary","street"],true,false]]"""))
            .symbolPlacement(SymbolPlacement.LINE).symbolSpacing(355.0).textKeepUpright(true)
            .textField(Expression.get("name")).textFont(listOf("DIN Offc Pro Medium", "Arial Unicode MS Regular"))
            .textSize(Expression.fromRaw("""["interpolate",["linear"],["zoom"],14,11.0,17,13.0,20,14.5]"""))
            .textPadding(7.0).textHaloWidth(1.8).textHaloBlur(0.3).textEmissiveStrength(1.0)
            .visibility(Visibility.NONE))
        val street = """["all",["==",["geometry-type"],"LineString"],
            ["match",["get","class"],["street","street_limited","tertiary","service","secondary"],true,false]]"""
        st.addOwnLayer(LineLayer("kite-driving-side-streets", "kite-streets-details").sourceLayer("road").slot("middle")
            .minZoom(14.5).filter(Expression.fromRaw(street)).lineCap(LineCap.ROUND).lineEmissiveStrength(0.35)
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],14,1.3,16,2.7,19,5.0]"""))
            .lineOpacity(0.68).visibility(Visibility.NONE))
        st.addOwnLayer(SymbolLayer("kite-oneway", "kite-streets-details").sourceLayer("road").slot("top")
            .minZoom(15.7).filter(Expression.fromRaw("""["all",$street,["==",["to-string",["get","oneway"]],"true"]]"""))
            .symbolPlacement(SymbolPlacement.LINE).symbolSpacing(110.0).textField("→").textSize(15.0)
            .textKeepUpright(false).textRotationAlignment(TextRotationAlignment.MAP).textHaloWidth(0.8)
            .textHaloColor(if (look.dark) "#203045" else "#FFFFFF").visibility(Visibility.NONE))
    }

    private var routeTrim = 0.0

    private fun applyRouteTrimToStyle(st: Style, fraction: Double) {
        if (!st.isValid()) return
        val range = if (fraction <= 0.0001) listOf(0.0, 0.0) else listOf(0.0, fraction)
        runCatching {
            st.getLayerAs<LineLayer>("kite-edge")?.lineTrimOffset(range)
            st.getLayerAs<LineLayer>("kite-route")?.lineTrimOffset(range)
        }
    }

    fun setRouteTrim(fraction: Double) {
        val clamped = fraction.coerceIn(0.0, 0.9995)
        routeTrim = clamped
        // If new route geometry is still encoding asynchronously, defer applying trim until flushOverlays publishes it.
        if ("vela-route" in pendingOverlays) return
        val st = style ?: return
        applyRouteTrimToStyle(st, clamped)
    }

    /**
     * Adds a layer of ours to the style. If the style refuses it, that costs this one layer, and
     * the reason is in the log: the rest of the map loads all the same. Before, one refused
     * layer was reported as a style error while the style was still being set up, and the whole
     * Mapbox map was given up for it.
     */
    private fun Style.addOwnLayer(layer: Layer) {
        runCatching { addLayer(layer) }.onFailure { Log.w("KiteScenery", "Layer ${'$'}{layer.layerId} not added", it) }
    }

    private fun addOverlays(st: Style) {
        for (id in overlaySources) {
            val source = GeoJsonSource.Builder(id).data(overlayData[id] ?: EMPTY)
            when (id) {
                "kite-google-places" -> source.maxzoom(14).buffer(64).tolerance(0.5)
                "vela-mine", "vela-waze", "vela-cameras", "vela-signals", KiteMap.TRANSIT_STOPS -> source.maxzoom(14).buffer(16)
                KiteMap.TRANSIT_NETWORK -> source.maxzoom(15).buffer(64).tolerance(0.375)
                KiteMap.TRANSIT_SHIELDS -> source.maxzoom(15).buffer(32).tolerance(0.375)
                "vela-rail" -> source.tolerance(0.65)
                "vela-route" -> source.lineMetrics(true).maxzoom(18).tolerance(0.12)
                "vela-route-traffic" -> source.maxzoom(18).tolerance(0.12)
                "vela-live-traffic" -> source.maxzoom(16).tolerance(0.2)
            }
            st.addSource(source.build())
        }
        fun line(id: String, source: String, color: Int, width: Double) = LineLayer(id, source).slot("middle")
            .lineColor(color).lineWidth(width).lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(0.9)
        st.addOwnLayer(line("kite-live-traffic-edge", "vela-live-traffic", if (look.dark) 0xCC0F172A.toInt() else 0xDDFFFFFF.toInt(), 7.4)
            .minZoom(9.5)
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],10,4.5,14,7.4,17,10.0]""")))
        st.addOwnLayer(line("kite-live-traffic", "vela-live-traffic", 0xFFF59E0B.toInt(), 4.8)
            .minZoom(9.5)
            .lineColor(Expression.fromRaw(KiteMap.CONGESTION_PAINT))
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],10,2.8,14,4.8,17,6.8]""")))
        st.addOwnLayer(HeatmapLayer("kite-police-density", "vela-waze-heat").slot("middle").minZoom(5.0)
            .heatmapRadius(Expression.fromRaw("""["interpolate",["linear"],["zoom"],5,13,13,32,17,42]"""))
            .heatmapIntensity(1.3).heatmapOpacity(0.75)
            .heatmapColor(Expression.fromRaw("""["interpolate",["linear"],["heatmap-density"],0,"rgba(66,98,240,0)",0.2,"#5374F4",0.55,"#9259EC",1,"#EF76D9"]""")))
        st.addOwnLayer(line("kite-alt", "vela-route-alt", 0xFF90BCD1.toInt(), 6.0).slot("top").lineOpacity(0.82)
            .lineColor(Expression.fromRaw(KiteMap.alternativePaint("#90BCD1"))))
        st.addOwnLayer(line("kite-edge", "vela-route", 0xFF075964.toInt(), 13.0).slot("top")
            .lineWidth(Expression.fromRaw(KiteMap.routeEdgeWidth()))
            .lineOpacity(Expression.fromRaw("""["case",["==",["get","comparing"],true],0.30,1.0]"""))
            .apply { if (routeTrim > 0.0001) lineTrimOffset(listOf(0.0, routeTrim)) })
        st.addOwnLayer(line("kite-route", "vela-route", Color.parseColor(look.palette[MapColor.ROUTE]), 8.0).slot("top")
            .lineWidth(Expression.fromRaw(KiteMap.routeFillWidth()))
            .lineOpacity(Expression.fromRaw("""["case",["==",["get","comparing"],true],0.48,1.0]"""))
            .apply { if (routeTrim > 0.0001) lineTrimOffset(listOf(0.0, routeTrim)) })
        st.addOwnLayer(line("kite-route-congestion", "vela-route-traffic", 0xFFF59E0B.toInt(), 8.0).slot("top")
            .lineCap(LineCap.BUTT).lineColor(Expression.fromRaw(KiteMap.CONGESTION_PAINT))
            .lineWidth(Expression.fromRaw(KiteMap.routeFillWidth())))
        st.addOwnLayer(line("kite-alt-focus", "vela-route-alt", Color.parseColor(look.palette[MapColor.ROUTE]), 8.0).slot("top")
            .filter(Expression.fromRaw("""["==",["get","preview"],true]""")))
        st.addOwnLayer(SymbolLayer(CROSS_STREETS, CROSS_STREETS).slot("top")
            .iconImage(Expression.get("icon")).iconAnchor(IconAnchor.BOTTOM)
            .iconPitchAlignment(IconPitchAlignment.VIEWPORT).iconRotationAlignment(IconRotationAlignment.VIEWPORT)
            .iconPadding(9.0).iconEmissiveStrength(1.0).minZoom(14.3))
        st.addOwnLayer(SymbolLayer("kite-route-times", "vela-route-bubbles").slot("top")
            .iconImage(Expression.get("icon")).iconPadding(5.0).iconAllowOverlap(true)
            .iconIgnorePlacement(true).iconOffset(Expression.get("offset")).symbolSortKey(Expression.get("priority")))
        st.addOwnLayer(FillLayer("kite-city-boundary-fill", "kite-city-boundary").slot("middle")
            .fillColor(0xFFE11D48.toInt()).fillOpacity(0.11).fillEmissiveStrength(0.6))
        st.addOwnLayer(line("kite-city-boundary-line", "kite-city-boundary", 0xFFE11D48.toInt(), 2.8)
            .lineDasharray(listOf(2.4, 1.4)))
        st.addOwnLayer(line("kite-path-section-edge", "kite-path-section", Color.WHITE, 15.0).slot("top"))
        st.addOwnLayer(line("kite-path-section-fill", "kite-path-section", 0xFFE56C16.toInt(), 9.0).slot("top"))
        st.addOwnLayer(SymbolLayer("kite-current-road-name", "vela-road-name").slot("top")
            .symbolPlacement(SymbolPlacement.LINE_CENTER).textField(Expression.get("label"))
            .textSize(17.0).textColor(Color.WHITE).textHaloColor(0xFF163242.toInt()).textHaloWidth(1.6).textEmissiveStrength(1.0))
        val transitOpacity = Expression.fromRaw("""["coalesce",["get","opacity"],1]""")
        st.addOwnLayer(line("kite-transit-edge", "vela-transit", if (look.dark) 0xFF0B121C.toInt() else Color.WHITE, 11.0)
            .lineOpacity(transitOpacity).filter(Expression.fromRaw("""["==",["get","walk"],0]""")))
        st.addOwnLayer(line("kite-transit", "vela-transit", 0xFF377BE7.toInt(), 7.0)
            .lineColor(Expression.fromRaw(KiteMap.transitPaint(look.dark)))
            .lineOpacity(transitOpacity).filter(Expression.fromRaw("""["==",["get","walk"],0]""")))
        st.addOwnLayer(line("kite-transit-walk", "vela-transit", if (look.dark) 0xFFEDF6FF.toInt() else 0xFF64748B.toInt(), 5.0)
            .lineDasharray(listOf(0.4, 1.5)).lineOpacity(transitOpacity).filter(Expression.fromRaw("""["==",["get","walk"],1]""")))
        st.addOwnLayer(line("kite-measure-edge", "kite-measure", if (look.dark) 0xFF0D1117.toInt() else Color.WHITE, 6.2)
            .slot("top").lineOpacity(if (look.dark) 0.72 else 0.86).lineCap(LineCap.ROUND).lineEmissiveStrength(1.0))
        st.addOwnLayer(line("kite-measure", "kite-measure", Color.parseColor(measureAccentHex), 3.8)
            .slot("top").lineDasharray(listOf(2.2, 1.5)).lineCap(LineCap.ROUND).lineEmissiveStrength(1.0))
        st.addOwnLayer(CircleLayer("kite-measure-points", "kite-measure").slot("top")
            .filter(Expression.fromRaw("""["==",["geometry-type"],"Point"]""")).circleRadius(6.5)
            .circleColor(measureAccentHex).circleStrokeColor(Color.WHITE).circleStrokeWidth(2.5).circleEmissiveStrength(1.0))
        val net = KiteMap.TRANSIT_NETWORK
        st.addOwnLayer(LineLayer("$net-case", net).slot("top").minZoom(KiteMap.TRANSIT_STOPS_ZOOM)
            .lineColor(if (look.dark) 0xE00B121C.toInt() else 0xE6FFFFFF.toInt())
            .lineWidth(Expression.fromRaw(KiteMap.NET_EDGE))
            .lineOffset(Expression.fromRaw(KiteMap.NET_OFFSET))
            .lineOpacity(Expression.fromRaw(KiteMap.NET_CASE_ALPHA))
            .lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(1.0))
        st.addOwnLayer(LineLayer(net, net).slot("top").minZoom(KiteMap.TRANSIT_STOPS_ZOOM)
            .lineColor(Expression.fromRaw(KiteMap.transitPaint(look.dark)))
            .lineWidth(Expression.fromRaw(KiteMap.NET_CORE))
            .lineOffset(Expression.fromRaw(KiteMap.NET_OFFSET))
            .lineOpacity(Expression.fromRaw(KiteMap.NET_CORE_ALPHA))
            .lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$net-labels", KiteMap.TRANSIT_SHIELDS).slot("top").minZoom(KiteMap.TRANSIT_LINE_SHIELD_ZOOM)
            .filter(Expression.has("shield"))
            .symbolPlacement(SymbolPlacement.LINE).symbolSpacing(340.0)
            .iconImage(Expression.get("shield")).iconSize(1.0).iconRotationAlignment(IconRotationAlignment.VIEWPORT)
            .iconAllowOverlap(false).iconIgnorePlacement(false).iconPadding(14.0)
            .iconEmissiveStrength(1.0))
        st.addOwnLayer(line("kite-rail-case", "vela-rail", if (look.dark) 0xFF111826.toInt() else Color.WHITE, 5.8)
            .minZoom(11.2).visibility(Visibility.NONE))
        st.addOwnLayer(line("kite-rail", "vela-rail", 0xFF4D66BB.toInt(), 3.4)
            .lineColor(Expression.fromRaw(KiteMap.transitPaint(look.dark))).minZoom(11.2)
            .visibility(Visibility.NONE))
        st.addOwnLayer(CircleLayer(KiteMap.RIDE_STOPS, KiteMap.RIDE_STOPS).slot("top")
            .circleRadius(Expression.fromRaw(KiteMap.TRANSIT_STOP_RADIUS))
            .circleColor(Expression.fromRaw(KiteMap.transitPaint(look.dark))).circleStrokeColor(Color.WHITE)
            .circleStrokeWidth(Expression.fromRaw(KiteMap.TRANSIT_STOP_STROKE)).circleEmissiveStrength(1.0))
        val obehyShape = KiteMap.OBEHY_LINE_SHAPE
        st.addOwnLayer(line(obehyShape, obehyShape, Color.WHITE, 4.5).slot("top")
            .lineColor(Expression.toColor(Expression.get("color"))).lineEmissiveStrength(1.0))
        val live = KiteMap.LIVE_TRANSIT_VEHICLES
        st.addOwnLayer(CircleLayer(live, live).slot("top").maxZoom(KiteMap.LIVE_VEHICLE_CARD_ZOOM + 0.1)
            .circleRadius(Expression.fromRaw("""["interpolate",["linear"],["zoom"],10.0,4.2,12.8,6.2]"""))
            .circleColor(Expression.toColor(Expression.get("color")))
            .circleStrokeColor(if (look.dark) 0xFF0F172A.toInt() else Color.WHITE)
            .circleStrokeWidth(1.5).circleEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$live-direction", live).slot("top").minZoom(KiteMap.LIVE_VEHICLE_CARD_ZOOM)
            .iconImage(Expression.get("direction")).iconSize(1.0 / MapIcons.BADGE_SUPERSAMPLE)
            .iconRotate(Expression.get("heading")).iconRotationAlignment(IconRotationAlignment.MAP)
            .iconAllowOverlap(true).iconIgnorePlacement(true).iconEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$live-label", live).slot("top")
            .iconImage(Expression.get("badge"))
            .iconSize(Expression.fromRaw("""["step",["zoom"],["case",["==",["get","focused"],true],${1.15 / MapIcons.BADGE_SUPERSAMPLE},0],${KiteMap.LIVE_VEHICLE_CARD_ZOOM},${1.0 / MapIcons.BADGE_SUPERSAMPLE}]"""))
            .iconOcclusionOpacity(1.0).iconAllowOverlap(true).iconIgnorePlacement(true).iconEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$live-tag", live).slot("top").minZoom(KiteMap.LIVE_VEHICLE_TAG_ZOOM)
            .textField(Expression.get("label")).textSize(10.0)
            .textColor(if (look.dark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt())
            .textHaloColor(if (look.dark) 0xEE0F172A.toInt() else 0xEEFFFFFF.toInt()).textHaloWidth(1.5)
            .textAnchor(TextAnchor.TOP).textOffset(listOf(0.0, 1.35))
            .textOptional(true).textAllowOverlap(false).textEmissiveStrength(1.0))
        val vehicles = KiteMap.TRANSIT_VEHICLES
        st.addOwnLayer(CircleLayer(vehicles, vehicles).slot("top").circleRadius(13.0)
            .circleColor(Expression.toColor(Expression.get("color"))).circleStrokeColor(Color.WHITE)
            .circleStrokeWidth(2.0).circleEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$vehicles-label", vehicles).slot("top")
            .iconImage(Expression.get("icon")).iconAllowOverlap(true).iconIgnorePlacement(true)
            .iconEmissiveStrength(1.0))
        st.addOwnLayer(line("kite-next-road-bloom-glow", "vela-next-road-bloom", Color.CYAN, 18.0).slot("top")
            .minZoom(KiteMap.TURN_ARROW_MIN_ZOOM)
            .lineColor(Expression.fromRaw("""["coalesce",["get","color"],"#3B82F6"]"""))
            .lineOpacity(0.28).lineBlur(6.0).lineEmissiveStrength(1.0))
        st.addOwnLayer(line("kite-next-road-bloom", "vela-next-road-bloom", Color.CYAN, 7.5).slot("top")
            .minZoom(KiteMap.TURN_ARROW_MIN_ZOOM)
            .lineColor(Expression.fromRaw("""["coalesce",["get","color"],"#3B82F6"]"""))
            .lineOpacity(0.76).lineEmissiveStrength(1.0))
        st.addOwnLayer(line("kite-turn-outline", "vela-turn-arrow", Color.BLACK, 15.0).slot("top").minZoom(KiteMap.TURN_ARROW_MIN_ZOOM)
            .lineColor(Expression.fromRaw(KiteMap.ARROW_EDGE))
            .lineWidth(Expression.fromRaw("""["+",${KiteMap.ARROW_WIDTH},4]""")))
        st.addOwnLayer(line("kite-turn-arrow", "vela-turn-arrow", Color.WHITE, 10.0).slot("top").minZoom(KiteMap.TURN_ARROW_MIN_ZOOM)
            .lineColor(Expression.fromRaw(KiteMap.ARROW_FILL)).lineWidth(Expression.fromRaw(KiteMap.ARROW_WIDTH)))
        st.addOwnLayer(SymbolLayer("kite-vela-next-road", "vela-next-road").slot("top")
            .iconSize(Expression.fromRaw("""["coalesce",["get","scale"],1.0]"""))
            .minZoom(KiteMap.TURN_ARROW_MIN_ZOOM)
            .iconImage(Expression.get("icon"))
            .iconAllowOverlap(true).iconIgnorePlacement(true)
            .iconEmissiveStrength(1.0))
        st.addOwnLayer(CircleLayer("kite-search-hit", "vela-results").slot("top").circleRadius(14.0)
            .circleColor("#164B9F").circleOpacity(0.12).circleEmissiveStrength(1.0)
            .circlePitchAlignment(CirclePitchAlignment.VIEWPORT).circlePitchScale(CirclePitchScale.VIEWPORT))
        val iconSources = listOf("vela-mine", "vela-results", "vela-waze", "vela-waze-group",
            "vela-cameras", "vela-livecams", "vela-signals", "vela-turn-head", NavGlide.PUCK)
        for (source in iconSources) {
            val layer = SymbolLayer("kite-$source", source).slot("top").iconSize(when (source) {
                NavGlide.PUCK -> 0.68
                "vela-results" -> 0.90
                "vela-signals", "vela-waze", "vela-waze-group", "vela-cameras" -> 1.17
                else -> 0.78
            }).iconAllowOverlap(source in setOf(NavGlide.PUCK, "vela-results", "vela-selected", "vela-waze", "vela-cameras", "vela-turn-head"))
            layer.iconImage(if (source == NavGlide.PUCK)
                Expression.fromRaw("""["coalesce",["get","icon"],"puck"]""") else Expression.get("icon"))
            if (source == "vela-cameras") layer.minZoom(10.5).iconIgnorePlacement(true)
                .iconOpacity(Expression.fromRaw("""["coalesce",["get","op"],1.0]"""))
                .iconEmissiveStrength(1.0)
            if (source == "vela-turn-head") layer.minZoom(KiteMap.TURN_ARROW_MIN_ZOOM).iconSize(Expression.fromRaw(KiteMap.ARROW_SCALE))
            if (source == "vela-results") layer.symbolSortKey(Expression.get("rank"))
            if (source == "vela-signals") layer.minZoom(13.3).iconAllowOverlap(true)
            if (source == "vela-waze") layer.minZoom(10.8)
            if (source == "vela-waze-group") layer.minZoom(10.8).iconAllowOverlap(true)
            if (source == NavGlide.PUCK || source == "vela-turn-head") layer
                .iconRotate(Expression.get("bearing")).iconRotationAlignment(IconRotationAlignment.MAP)
            if (source == NavGlide.PUCK) layer.iconSize(Expression.fromRaw(KiteMap.PUCK_SCALE)).iconPitchAlignment(IconPitchAlignment.MAP)
                .iconIgnorePlacement(true).iconEmissiveStrength(1.0)
            if (source == "vela-mine" || source == "vela-results" || source == "vela-selected") layer
                .textField(Expression.get("label")).textSize(if (source == "vela-results") 12.5 else 12.0)
                .textAnchor(TextAnchor.TOP).textOffset(listOf(0.0, if (source == "vela-results") 1.15 else 1.4))
                .textOptional(true)
                .textColor(if (look.dark) 0xFFD5D8DD.toInt() else 0xFF23364B.toInt())
                .textHaloColor(if (look.dark) 0xFF171A20.toInt() else Color.WHITE).textHaloWidth(1.5)
            st.addOwnLayer(layer)
        }
    }

    private fun addPlaces(st: Style) {
        MapIcons.registerMapPlaces(look.satellite, AppSettings.ambientTheme(model.isGuiding)) { id, bitmap -> st.addImage(id, bitmap) }
        val density = AppSettings.mapPoiDensity
        st.addOwnLayer(CircleLayer(KiteMap.GOOGLE_DOTS, "kite-google-places").slot("middle")
            .minZoom(density.dotMinZoom)
            .filter(Expression.fromRaw(KiteMap.ambientVisibility()))
            .circleRadius(Expression.fromRaw(KiteMap.ambientDotRadius()))
            .circleColor(Expression.toColor(Expression.get("color")))
            .circleOpacity(Expression.fromRaw(KiteMap.ambientDotFade(density)))
            .circleStrokeWidth(0.38)
            .circleStrokeColor(look.palette.previewColor(MapColor.LAND, look.dark))
            .circleEmissiveStrength(1.0))
        fun marker(id: String, src: String) = SymbolLayer(id, src).slot("top")
            .iconSize(0.74).iconPadding(density.iconPadding).textOptional(true).textAnchor(TextAnchor.TOP)
            .textOffset(listOf(0.0, 1.05)).textSize(11.5).textField(Expression.fromRaw("""["step",["zoom"],"",14.3,["get","name"]]"""))
            .textColor(if (look.dark) 0xFFB9C2CF.toInt() else 0xFF263A4F.toInt())
            .textHaloColor(if (look.dark) 0xFF12161C.toInt() else Color.WHITE).textHaloWidth(1.2).textHaloBlur(if (look.dark) 0.75 else 0.35).minZoom(density.osmMinZoom)
        fun googleMarker(id: String, reviewed: Boolean) = SymbolLayer(id, "kite-google-places").slot("top")
            .minZoom(if (AppSettings.earlierPins(model.isGuiding)) 12.5 else KiteMap.ambientMarkerZoom(reviewed, density))
            .iconImage(Expression.get("icon"))
            .iconSize(Expression.fromRaw(KiteMap.ambientIconSize(MapPinSizes.read(model.isGuiding).google)))
            .iconAllowOverlap(Expression.fromRaw(KiteMap.ambientIconAllowOverlap(density)))
            .iconIgnorePlacement(false)
            .iconOpacity(1.0).iconOcclusionOpacity(1.0)
            .textOpacity(Expression.fromRaw(labelOpacity(reviewed, density)))
            .symbolSortKey(Expression.get("sort"))
            .iconPadding(density.iconPadding)
            .textPadding(2.0)
            .textMaxWidth(7.0)
            .textOptional(true)
            .textAllowOverlap(false)
            .textVariableAnchor(listOf("right", "left", "top", "bottom"))
            .textRadialOffset(1.4)
            .textJustify(TextJustify.AUTO)
            .textSize(Expression.fromRaw(KiteMap.ambientTextSize()))
            .textColor(Expression.toColor(Expression.get("labelColor")))
            .textHaloColor(if (look.dark) 0xFF12161C.toInt() else Color.WHITE)
            .textHaloWidth(1.25)
            .textHaloBlur(if (look.dark) 0.55 else 0.30)
            .iconEmissiveStrength(1.0)
            .textEmissiveStrength(0.88)
            .textField(Expression.get("name"))
            .filter(Expression.fromRaw(KiteMap.ambientVisibility(reviewed)))
        st.addOwnLayer(googleMarker(KiteMap.GOOGLE_UNREVIEWED, false))
        st.addOwnLayer(googleMarker(GOOGLE_PLACES, true))
        st.addOwnLayer(CircleLayer("${KiteMap.TRANSIT_STOPS}-dots", KiteMap.TRANSIT_STOPS).slot("top")
            .minZoom(KiteMap.TRANSIT_STOPS_ZOOM).maxZoom(KiteMap.TRANSIT_STOPS_ICON_ZOOM + 0.15)
            .circleRadius(Expression.fromRaw("""["interpolate",["linear"],["zoom"],10.0,2.6,13.5,4.2]"""))
            .circleColor(Expression.toColor(Expression.get("color")))
            .circleStrokeColor(if (look.dark) 0xFF0F172A.toInt() else Color.WHITE)
            .circleStrokeWidth(1.2).circleEmissiveStrength(1.0))
        st.addOwnLayer(marker(KiteMap.TRANSIT_STOPS, KiteMap.TRANSIT_STOPS).iconImage(Expression.get("icon"))
            .iconSize(0.80 / MapIcons.BADGE_SUPERSAMPLE)
            .textField(Expression.get("name"))
            .textSize(Expression.fromRaw("""["step",["zoom"],10.5,15,12]"""))
            .minZoom(KiteMap.TRANSIT_STOPS_ICON_ZOOM))
    }

    private fun addSelectionAndStreetView(st: Style) {
        val indoor = KiteMap.INDOOR
        st.addOwnLayer(FillLayer("$indoor-fill", indoor).slot("top")
            .fillColor(Expression.fromRaw(indoorFill(look.dark)))
            .fillOpacity(0.99).fillOutlineColor(0xFF69807E.toInt()).fillEmissiveStrength(1.0))
        st.addOwnLayer(LineLayer("$indoor-lines", indoor).slot("top").lineColor(0xFF706384.toInt()).lineWidth(1.6)
            .filter(Expression.fromRaw("""["==",["get","role"],"area"]""")).lineEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$indoor-labels", indoor).slot("top").textField(Expression.get("label")).textSize(12.0)
            .iconImage(Expression.get("icon"))
            .iconSize(Expression.fromRaw("""["case",["==",["get","picked"],true],1.22,0.98]"""))
            .textAnchor(TextAnchor.TOP).textOffset(listOf(0.0, 1.15))
            .textOptional(true).iconPadding(2.0)
            .textColor(0xFF352746.toInt()).textHaloColor(Color.WHITE).textHaloWidth(1.3)
            .filter(Expression.fromRaw("""["==",["get","role"],"label"]""")).textEmissiveStrength(1.0))
        st.addOwnLayer(LineLayer("$indoor-guide", indoor).slot("top")
            .filter(Expression.fromRaw("""["==",["get","role"],"guide"]"""))
            .lineColor("#197EED").lineWidth(6.0).lineCap(LineCap.ROUND).lineJoin(LineJoin.ROUND).lineEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$LOCATION-heading", LOCATION).slot("top")
            .filter(Expression.fromRaw("""["==",["get","role"],"heading"]"""))
            .iconImage("heading-cone").iconRotate(Expression.get("bearing")).iconAllowOverlap(true)
            .iconIgnorePlacement(true).iconRotationAlignment(IconRotationAlignment.MAP)
            .iconPitchAlignment(IconPitchAlignment.MAP).iconEmissiveStrength(1.0))
        st.addOwnLayer(CircleLayer("kite-current", LOCATION).slot("top")
            .filter(Expression.fromRaw("""["==",["get","role"],"position"]"""))
            .circleRadius(7.0).circleColor(0xFF00A8C5.toInt()).circleStrokeColor(Color.WHITE).circleStrokeWidth(2.5)
            .circleOpacity(Expression.fromRaw(KiteMap.POSITION_OPACITY))
            .circleStrokeOpacity(Expression.fromRaw(KiteMap.POSITION_OPACITY))
            .circlePitchAlignment(CirclePitchAlignment.VIEWPORT).circleEmissiveStrength(1.0))
        val probe = KiteMap.PROFILE_PROBE
        st.addOwnLayer(CircleLayer(probe, probe).slot("top").circleRadius(7.0)
            .circleColor(0xFF00796B.toInt()).circleStrokeColor(Color.WHITE).circleStrokeWidth(2.5).circleEmissiveStrength(1.0))
        st.addOwnLayer(SymbolLayer("$probe-access", probe).slot("top")
            .filter(Expression.fromRaw("""["==",["get","role"],"entrance"]"""))
            .iconImage("station-access").iconAllowOverlap(true).iconIgnorePlacement(true).iconEmissiveStrength(1.0))
        val pano = KiteMap.STREET_VIEW
        st.addOwnLayer(FillLayer("$pano-cone", pano).slot("top")
            .fillColor(0xFF0EA5A4.toInt()).fillOpacity(0.35).fillOutlineColor(0xFF15807C.toInt()).fillEmissiveStrength(1.0))
        st.addOwnLayer(CircleLayer("$pano-position", pano).slot("top").circleRadius(8.0)
            .filter(Expression.fromRaw("""["==",["get","role"],"position"]"""))
            .circleColor(0xFF127A79.toInt()).circleStrokeColor(Color.WHITE).circleStrokeWidth(2.0)
            .circlePitchAlignment(CirclePitchAlignment.VIEWPORT).circleEmissiveStrength(1.0))
        // Selected transit stop drawn ABOVE TRANSIT_STOPS (Vela-style centered highlight).
        // Mapbox registers images at display density, ignoring the bitmap's supersampling density.
        val stopPin = KiteMap.SELECTED_TRANSIT_STOP
        st.addOwnLayer(SymbolLayer(stopPin, stopPin).iconOcclusionOpacity(1.0).iconSize(1.0 / MapIcons.BADGE_SUPERSAMPLE).iconImage(Expression.get("icon"))
            .iconAnchor(IconAnchor.CENTER).iconAllowOverlap(true).iconIgnorePlacement(true).iconEmissiveStrength(1.0))
        val selected = "vela-selected"
        st.addOwnLayer(SymbolLayer("kite-vela-selected", selected).slot("top").iconImage(Expression.get("icon"))
            .iconAnchor(Expression.fromRaw("""["coalesce",["get","anchor"],"center"]"""))
            .iconSize(0.95).iconAllowOverlap(true).iconIgnorePlacement(true)
            .iconEmissiveStrength(1.0).textOptional(true).textAnchor(TextAnchor.TOP).textOffset(listOf(0.0, 0.75))
            .textField(Expression.get("label")).textSize(12.0).textHaloWidth(1.5))
        // Keep stop-search & selected badges at the very top of slot("top") so roads/labels never draw over them.
        val pinFade = com.mapbox.maps.extension.style.types.transitionOptions {
            duration(if (AppSettings.reducedMotion) 0L else 160L)
            delay(0L)
        }
        val dynamicAnchor = Expression.fromRaw("""["coalesce",["get","anchor"],"center"]""")
        st.addOwnLayer(SymbolLayer(StopSearch.PINS, StopSearch.PINS).slot("top")
            .iconImage(Expression.get("icon"))
            .iconAnchor(dynamicAnchor)
            .iconAllowOverlap(true)
            .iconIgnorePlacement(true)
            .iconPitchAlignment(IconPitchAlignment.VIEWPORT)
            .iconRotationAlignment(IconRotationAlignment.VIEWPORT)
            .iconEmissiveStrength(1.0)
            .iconOpacityTransition(pinFade)
            .symbolSortKey(Expression.get("priority")))
        for (id in listOf(KiteMap.STOP_SELECTED, KiteMap.SEARCH_SELECTED)) {
            st.addOwnLayer(SymbolLayer(id, id).slot("top")
                .iconImage(Expression.get("icon"))
                .iconAnchor(dynamicAnchor)
                .iconAllowOverlap(true)
                .iconIgnorePlacement(true)
                .iconPitchAlignment(IconPitchAlignment.VIEWPORT)
                .iconRotationAlignment(IconRotationAlignment.VIEWPORT)
                .iconEmissiveStrength(1.0)
                .iconOpacityTransition(pinFade))
        }
    }

    private fun ensureTrafficLayer(st: Style) {
        if (st.styleSourceExists(TRAFFIC)) return
        st.addSource(VectorSource.Builder(TRAFFIC).url("mapbox://mapbox.mapbox-traffic-v1").build())
        st.addOwnLayer(LineLayer(TRAFFIC, TRAFFIC).sourceLayer("traffic").slot("middle").minZoom(9.0)
            .visibility(if (look.traffic) Visibility.VISIBLE else Visibility.NONE)
            .lineColor(Expression.fromRaw("""["match",["get","congestion"],"moderate","#F59E0B","heavy","#EF4444","severe","#B91C1C","rgba(0,0,0,0)"]"""))
            .lineWidth(Expression.fromRaw("""["interpolate",["linear"],["zoom"],9,2.6,13,4.2,17,7.4,20,10.5,23,11.0]"""))
            .lineOffset(Expression.fromRaw("""["interpolate",["linear"],["zoom"],9,0.8,17,2.4,22,4.0]"""))
            .lineCap(LineCap.ROUND).lineEmissiveStrength(1.0))
    }

    private fun ensureLamps(st: Style) {
        if (st.styleSourceExists(LAMPS)) return
        st.addSource(GeoJsonSource.Builder(LAMPS).data(EMPTY).build())
        st.addSource(GeoJsonSource.Builder(LAMP_GLOWS).data(EMPTY).build())
        st.addStyleModel("kite-model-post", "asset://models/lamp.glb")
        st.addStyleModel("kite-model-lens", "asset://models/lamp_lens.glb")
        st.addOwnLayer(CircleLayer(LAMP_HALO, LAMP_GLOWS).slot("middle").circleColor("#FFAD66").circleBlur(0.65)
            .circleOpacity(0.24).circlePitchAlignment(CirclePitchAlignment.MAP).circlePitchScale(CirclePitchScale.MAP)
            .circleEmissiveStrength(1.0).circleRadius(Expression.fromRaw("""["interpolate",["exponential",2],["zoom"],15.8,4,18,12,21,34]""")).minZoom(15.8))
        st.addOwnLayer(CircleLayer(LAMP_POOL, LAMP_GLOWS).slot("middle").circleColor("#FFE2AF").circleBlur(0.65)
            .circleOpacity(0.30).circlePitchAlignment(CirclePitchAlignment.MAP).circlePitchScale(CirclePitchScale.MAP)
            .circleEmissiveStrength(1.0).circleRadius(Expression.fromRaw("""["interpolate",["exponential",2],["zoom"],15.8,2,18,6,21,18]""")).minZoom(15.8))
        for ((layer, id) in listOf(LAMP_POST to "kite-model-post", LAMP_LENS to "kite-model-lens")) {
            st.addOwnLayer(ModelLayer(layer, LAMPS).slot("middle").modelId(id).modelType(ModelType.COMMON_3D)
                .modelScale(listOf(2.2, 2.2, 2.2)).modelRotation(Expression.get("rotation"))
                .modelAllowDensityReduction(true).modelCastShadows(false).modelReceiveShadows(false).minZoom(16.4))
        }
    }

    /** Keep one small Mapbox tile region and the nearest lamp cells ready ahead of the driver. */
    fun prepareRoute(route: Route?, section: Int) {
        val mapView = view
        if (route == null || route.mode != TravelMode.DRIVE || mapView == null || !ready || look.satellite) {
            if (routeTileKey != null) {
                routeTileLoad?.cancel()
                routeTileLoad = null
                routeTileKey = null
                runCatching { tileStore.removeTileRegion(ROUTE_TILE_REGION) }
            }
            return
        }
        val from = section * 1_800.0
        if (look.lamps) requestLampArea(lampCell(Geo.point(route.polyline, from + 720.0)))
        val key = route.id to section
        if (key == routeTileKey) return
        val corridor = Geo.slice(route.polyline, from, from + 2_250.0)
        if (corridor.size < 2) return
        routeTileLoad?.cancel()
        routeTileKey = key
        runCatching {
            val descriptor = routeTileDescriptor ?: OfflineManager().createTilesetDescriptor(
                TilesetDescriptorOptions.Builder().styleURI(Style.STANDARD).minZoom(15).maxZoom(17)
                    .pixelRatio(mapView.resources.displayMetrics.density).build()
            ).also { routeTileDescriptor = it }
            routeTileLoad = tileStore.loadTileRegion(ROUTE_TILE_REGION, TileRegionLoadOptions.Builder()
                .geometry(LineString.fromLngLats(corridor.map { Point.fromLngLat(it.lng, it.lat) }))
                .descriptors(listOf(descriptor)).acceptExpired(true)
                .networkRestriction(NetworkRestriction.DISALLOW_EXPENSIVE).build()
            ) { result ->
                if (result.isError) Log.d("KiteScenery", "Route tile prefetch unavailable")
            }
        }.onFailure { Log.d("KiteScenery", "Route tile prefetch unavailable", it) }
    }

    private fun lampCell(at: LatLng): Pair<Int, Int> =
        floor(at.lat / 0.01).toInt() to floor(at.lng / 0.01).toInt()

    private fun requestLampArea(cell: Pair<Int, Int>): Deferred<LampArea?>? {
        if (cell in lampCache) return null
        lampRequests[cell]?.let { return it }
        if (lampRequests.size >= 2) return null
        return model.scope.async {
            try {
                val mid = LatLng((cell.first + 0.5) * 0.01, (cell.second + 0.5) * 0.01)
                val lngSpan = 0.012 / cos(Math.toRadians(mid.lat)).coerceAtLeast(0.35)
                val box = "${(mid.lat - 0.012).coerceAtLeast(-90.0)},${(mid.lng - lngSpan).coerceAtLeast(-180.0)}," +
                    "${(mid.lat + 0.012).coerceAtMost(90.0)},${(mid.lng + lngSpan).coerceAtMost(180.0)}"
                val raw = Overpass.queryLocal(
                    """[out:json][timeout:9];node["highway"="street_lamp"]($box);out body 2000;way["highway"]["lit"="yes"]($box);out tags geom($box) 600;way["highway"~"^(residential|living_street)$"]["lit"!~"^(no|disused)$"]["access"!~"^(no|private)$"]($box);out tags geom($box) 420;"""
                ) ?: return@async null
                withContext(Dispatchers.Default) { parseLamps(raw, mid) }.also { lampCache[cell] = it }
            } finally { lampRequests.remove(cell) }
        }.also { lampRequests[cell] = it }
    }

    fun refreshLamps() {
        val map = view?.mapboxMap ?: return
        val st = style ?: return
        if (!ready || look.satellite || !look.lamps || viewportMoving || model.showLayers || model.glide.mapTouched || model.placingStop || model.stopSearch != null) return
        val cam = map.cameraState
        if (cam.zoom < 15.8) return
        val center = cam.center.kite()
        val cell = lampCell(center)
        val currentTime = android.os.SystemClock.elapsedRealtime()
        if (lastLampCell == cell && lampJob?.isActive == true) return
        val cached = lampCache[cell]
        if (lastLampCell == cell && cached != null && lastLampCenter?.distanceTo(center)?.let { it < 320 } == true) return
        val interval = if (lastLampCell == cell && cached == null) 15_000 else 1_100
        if (lampRequestAt != 0L && currentTime - lampRequestAt < interval) return
        lampRequestAt = currentTime
        lastLampCell = cell
        lastLampCenter = center
        lampJob?.cancel()
        lampJob = model.scope.launch {
            delay(450)
            if (viewportMoving) return@launch
            val lamps = cached ?: requestLampArea(cell)?.await()
                ?: lampCache.entries.firstOrNull { (key, _) ->
                    abs(key.first - cell.first) <= 1 && abs(key.second - cell.second) <= 1
                }?.value ?: return@launch
            val budget = if (look.shadows && model.mapNavigator?.following == true) 10 else 14
            val (features, pools) = withContext(Dispatchers.Default) {
                val actual = lamps.mapped.filter { center.distanceTo(it.at) < 1_300 }
                val nearby = (actual + lamps.inferred.filter { center.distanceTo(it.at) < 1_000 })
                    .sortedBy { center.distanceTo(it.at) }.take(budget)
                val models = nearby.map { lamp ->
                    Feature.fromGeometry(Point.fromLngLat(lamp.at.lng, lamp.at.lat)).apply {
                        addProperty("rotation", com.google.gson.JsonArray().apply {
                            add(0.0); add(0.0); add(lamp.bearing)
                        })
                    }
                }
                FeatureCollection.fromFeatures(models).toJson() to FeatureCollection.fromFeatures(
                    nearby.map { Feature.fromGeometry(Point.fromLngLat(it.pool.lng, it.pool.lat)) }
                ).toJson()
            }
            if (lastLampCell != cell || style !== st || !look.lamps) return@launch
            st.getSourceAs<GeoJsonSource>(LAMPS)?.data(features)
            st.getSourceAs<GeoJsonSource>(LAMP_GLOWS)?.data(pools)
        }
    }

    private fun parseLamps(raw: ByteArray, center: LatLng): LampArea {
        fun point(item: Map<String, Any?>): LatLng? {
            val lat = item["lat"].num() ?: return null
            val lng = item["lon"].num() ?: return null
            return LatLng(lat, lng)
        }
        val elements = Json.obj(raw)?.get("elements").asMaps().orEmpty()
        val mapped = elements.filter { it["type"] == "node" }.mapNotNull(::point)
        val roads = elements.filter { it["type"] == "way" }.distinctBy { it["id"] }.flatMap { way ->
            val lit = way["tags"].asMap()?.get("lit") == "yes"
            val runs = mutableListOf<List<LatLng>>()
            var run = mutableListOf<LatLng>()
            for (item in way["geometry"].asList().orEmpty()) {
                val next = item.asMap()?.let(::point)
                if (next != null) run += next
                else {
                    if (run.size > 1) runs += run
                    run = mutableListOf()
                }
            }
            if (run.size > 1) runs += run
            runs.map { lit to it }
        }.sortedByDescending { it.first }
        val latScale = 111_320.0
        val lngScale = latScale * cos(Math.toRadians(center.lat)).coerceAtLeast(0.1)
        fun square(at: LatLng) = floor(at.lat * latScale / 38).toInt() to floor(at.lng * lngScale / 38).toInt()
        val grid = mutableMapOf<Pair<Int, Int>, MutableList<LatLng>>()
        fun occupy(at: LatLng) { grid.getOrPut(square(at)) { mutableListOf() }.add(at) }
        mapped.forEach(::occupy)
        val inferred = mutableListOf<Lamp>()
        for ((lit, road) in roads) {
            if (!lit && (mapped.size >= 24 || inferred.size >= 90)) continue
            val cum = Geo.cumulative(road)
            var distance = 22.0
            while (distance < cum.last() - 8.0) {
                val onRoad = Geo.point(road, distance, cum)
                val dir = Geo.bearing(Geo.point(road, distance - 5.0, cum), Geo.point(road, distance + 5.0, cum))
                val side = Math.toRadians(dir + if (Geo.drivesOnLeft(onRoad)) 90 else -90)
                val at = LatLng(onRoad.lat + 4 * cos(side) / latScale, onRoad.lng + 4 * kotlin.math.sin(side) / lngScale)
                val (x, y) = square(at)
                val taken = (-1..1).any { dx -> (-1..1).any { dy ->
                    grid[x + dx to y + dy]?.any { it.distanceTo(at) < 36 } == true
                } }
                if (!taken) {
                    occupy(at)
                    inferred += Lamp(at, Math.toDegrees(side) + 180, onRoad)
                }
                distance += 46.0
            }
        }
        return LampArea(mapped.map(::Lamp), inferred)
    }

    private fun Point.kite() = LatLng(latitude(), longitude())

    companion object {
        internal fun Look.horizonNight() = dark && !satellite && palette.horizon

        internal fun shouldReloadStyle(previous: Look, value: Look): Boolean {
            val horizonChanged = previous.horizonNight() != value.horizonNight()
            val horizonColorsReset = value.horizonNight() && MapColor.entries.any { field ->
                field.styleKey != null && previous.palette[field] != value.palette[field] &&
                    value.palette[field].equals(MapPalette.horizonNight[field], ignoreCase = true)
            }
            val lightingChanged = previous.dark != value.dark
            val restoreNightLight = value.dark && value.shadows && (!previous.dark || !previous.shadows)
            val restoreClassic = value.palette == MapPalette.default(value.dark) && previous.palette != value.palette
            val tunnelTransition = previous.tunnel != value.tunnel && !horizonChanged
            return previous.satellite != value.satellite ||
                (value.satellite && previous.satelliteSource != value.satelliteSource) ||
                (!tunnelTransition && (lightingChanged || restoreClassic || horizonChanged || horizonColorsReset || restoreNightLight))
        }

        private const val ROUTE_TILE_REGION = "kite-driving-ahead"
        private const val EMPTY = """{"type":"FeatureCollection","features":[]}"""
        private const val GOOGLE_PLACES = "kite-standard-google-places"
        private const val LOCATION = KiteMap.CURRENT_POSITION
        private const val TRAFFIC = "kite-standard-traffic"
        private const val DEM = "kite-dem"
        private const val CONTOURS = "kite-terrain-contours"
        private const val CONTOUR_MAJOR = "kite-terrain-contours-major"
        private const val CONTOUR_MINOR = "kite-terrain-contours-minor"
        private const val CONTOUR_LABELS = "kite-terrain-contour-labels"
        private const val HIKING_PEAKS = "kite-hiking-peaks"
        private const val SHADE = "kite-hillshade"
        private const val LAMPS = "kite-lamps"
        private const val LAMP_GLOWS = "kite-lamp-glows"
        private const val LAMP_POST = "kite-lamp-post"
        private const val LAMP_LENS = "kite-lamp-lens"
        private const val LAMP_HALO = "kite-lamp-halo"
        private const val LAMP_POOL = "kite-lamp-pool"
        private const val NAMED_ROADS = "kite-named-road-hit"
        private const val CROSS_STREETS = "kite-cross-streets"
        private val WAZE_HITS = listOf("kite-vela-waze", "kite-vela-waze-group")
        private val viewportSources = setOf("vela-rail", "vela-results", "vela-mine", KiteMap.LIVE_TRANSIT_VEHICLES, KiteMap.TRANSIT_STOPS, KiteMap.TRANSIT_NETWORK, KiteMap.TRANSIT_SHIELDS,
            "vela-waze", "vela-waze-group", "vela-livecams", "vela-cameras", "vela-waze-heat", "vela-live-traffic")
        private val overlaySources = setOf(CROSS_STREETS, LOCATION, NavGlide.PUCK, "vela-route", "vela-route-alt", "kite-city-boundary", "kite-path-section",
            "vela-route-traffic", "vela-live-traffic", "vela-turn-arrow", "vela-turn-head", "vela-next-road", "vela-next-road-bloom", "vela-transit", "vela-route-bubbles", "vela-results", "vela-selected",
            "vela-road-name", "vela-mine", "vela-waze", "vela-waze-group", "vela-cameras", "vela-livecams", "vela-signals", "vela-waze-heat", "kite-google-places", "kite-measure", "vela-rail", KiteMap.TRANSIT_STOPS, KiteMap.TRANSIT_NETWORK, KiteMap.TRANSIT_SHIELDS, KiteMap.RIDE_STOPS, KiteMap.TRANSIT_VEHICLES, KiteMap.LIVE_TRANSIT_VEHICLES, KiteMap.SELECTED_TRANSIT_STOP,
            KiteMap.OBEHY_LINE_SHAPE, KiteMap.STREET_VIEW, KiteMap.PROFILE_PROBE, KiteMap.INDOOR, StopSearch.PINS, KiteMap.STOP_SELECTED, KiteMap.SEARCH_SELECTED)
    }
}
