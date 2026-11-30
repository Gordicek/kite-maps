package app.kite

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.*
import app.kite.core.LatLng
import app.kite.core.Route
import app.kite.core.isWebMercatorCoordinate
import com.mapbox.common.Cancelable
import com.mapbox.common.MapboxOptions
import com.mapbox.common.NetworkRestriction
import com.mapbox.common.TileRegionLoadOptions
import com.mapbox.common.TileStore
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.OfflineManager
import com.mapbox.maps.Style
import com.mapbox.maps.StylePackLoadOptions
import com.mapbox.maps.TilesetDescriptorOptions

/** Explicit corridor downloads use the same persistent TileStore as Mapbox Standard. */
internal object RouteOfflineStore {
    private const val PREFIX = "kite-offline-route-"
    private val ui = Handler(Looper.getMainLooper())
    private val tileStore by lazy { TileStore.create() }
    private val offline by lazy { OfflineManager() }
    private val prefs get() = KiteApp.app.getSharedPreferences("offline-route-maps", 0)

    data class Pack(val id: String, val name: String, val bytes: Long, val ready: Boolean)
    data class Progress(val id: String, val name: String, val fraction: Float? = null)
    data class Estimate(val name: String, val bytes: Long? = null, val pending: Boolean = true)

    val packs = mutableStateMapOf<String, Pack>()
    var progress by mutableStateOf<Progress?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var estimate by mutableStateOf<Estimate?>(null)
        private set
    val enabled: Boolean get() = AppSettings.standardMap && AppSettings.activeMapboxToken != null
    private var estimateTask: Cancelable? = null
    private var downloadTask: Cancelable? = null
    private var offlineCandidate: Route? = null
    private var downloadRevision = 0

    fun idFor(route: Route) = PREFIX + route.polyline.hashCode().toUInt().toString(16)

    private fun geometry(route: Route): LineString? {
        val points = route.polyline.filter(LatLng::isWebMercatorCoordinate)
        if (points.size < 2) return null
        return LineString.fromLngLats(points.map { Point.fromLngLat(it.lng, it.lat) })
    }

    private fun options(route: Route, automatic: Boolean): TileRegionLoadOptions? {
        val token = AppSettings.activeMapboxToken ?: return null
        if (!AppSettings.standardMap) return null
        val corridor = geometry(route) ?: return null
        MapboxOptions.accessToken = token
        val descriptor = offline.createTilesetDescriptor(TilesetDescriptorOptions.Builder()
            .styleURI(Style.STANDARD).minZoom(7).maxZoom(16)
            .pixelRatio(KiteApp.app.resources.displayMetrics.density).build())
        return TileRegionLoadOptions.Builder().geometry(corridor).descriptors(listOf(descriptor))
            .acceptExpired(true)
            .networkRestriction(if (automatic) NetworkRestriction.DISALLOW_EXPENSIVE else NetworkRestriction.NONE).build()
    }

    fun load() {
        if (!enabled) return
        runCatching {
            tileStore.getAllTileRegions { result ->
                val found = result.value ?: return@getAllTileRegions
                ui.post {
                    for (r in found) {
                        if (!r.id.startsWith(PREFIX) || r.id == progress?.id) continue
                        val name = prefs.getString(r.id, null) ?: "Mapbox"
                        packs[r.id] = Pack(r.id, name, r.completedResourceSize,
                            r.requiredResourceCount > 0 && r.completedResourceCount >= r.requiredResourceCount)
                    }
                }
            }
        }
    }

    fun propose(route: Route, name: String) {
        if (!enabled || progress != null) return
        closeEstimate()
        offlineCandidate = route
        estimate = Estimate(name)
        try {
            val options = options(route, automatic = false)
            if (options == null) {
                estimate = Estimate(name, pending = false)
                return
            }
            estimateTask = tileStore.estimateTileRegion(idFor(route), options, { }, { result ->
                ui.post {
                    if (offlineCandidate === route) estimate = Estimate(name,
                        result.value?.storageSize?.takeIf { it > 0 }, pending = false)
                }
            })
        } catch (_: Exception) {
            estimate = Estimate(name, pending = false)
        }
    }

    fun closeEstimate() {
        offlineCandidate = null
        estimate = null
        estimateTask?.cancel()
        estimateTask = null
    }

    fun acceptEstimate() {
        val route = offlineCandidate ?: return
        val name = estimate?.name ?: return
        closeEstimate()
        download(route, name, automatic = false)
    }

    fun download(route: Route, name: String, automatic: Boolean) {
        if (!enabled || !Connectivity.online || progress != null) return
        val connection = KiteApp.app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (automatic && connection?.isActiveNetworkMetered != false) return
        val id = idFor(route)
        if (packs[id]?.ready == true) return
        val revision = ++downloadRevision
        progress = Progress(id, name)
        prefs.edit().putString(id, name).apply()
        notice = null
        fun failed() {
            if (downloadRevision != revision) return
            progress = null
            downloadTask = null
            notice = "failed"
        }
        try {
            val options = options(route, automatic) ?: run { failed(); return }
            downloadTask = offline.loadStylePack(Style.STANDARD, StylePackLoadOptions.Builder().acceptExpired(true).build()) { style ->
                ui.post {
                    if (downloadRevision != revision) return@post
                    if (style.isError) { failed(); return@post }
                    try {
                        downloadTask = tileStore.loadTileRegion(id, options, { update ->
                            val required = update.requiredResourceCount
                            val fraction = if (required > 0)
                                (update.completedResourceCount.toFloat() / required).coerceIn(0f, 1f) else null
                            ui.post {
                                if (downloadRevision == revision) progress = Progress(id, name, fraction)
                            }
                        }, { result ->
                            ui.post {
                                if (downloadRevision == revision) {
                                    val pack = result.value
                                    if (pack == null) failed()
                                    else {
                                        packs[id] = Pack(id, name, pack.completedResourceSize, true)
                                        progress = null
                                        downloadTask = null
                                    }
                                }
                            }
                        })
                    } catch (_: Exception) {
                        failed()
                    }
                }
            }
        } catch (_: Exception) {
            failed()
        }
    }

    fun cancel() {
        if (progress == null) return
        downloadRevision++
        progress = null
        downloadTask?.cancel()
        downloadTask = null
        load()
    }

    fun remove(pack: Pack) {
        runCatching {
            tileStore.removeTileRegion(pack.id) { result ->
                ui.post {
                    if (result.isValue) {
                        packs.remove(pack.id)
                        prefs.edit().remove(pack.id).apply()
                    } else notice = "failed"
                }
            }
        }.onFailure { notice = "failed" }
    }
}
