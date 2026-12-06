package app.kite.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.Http
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.MapSnapshotOptions
import com.mapbox.common.MapboxOptions
import com.mapbox.maps.Size
import com.mapbox.maps.Snapshotter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.coroutines.resume

private const val WIDTH = 624
private const val HEIGHT = 280
private const val ZOOM = 14.35
private const val LAT = 49.5962
private const val LON = 17.2602
private const val ROUTE = "palette-preview-route"
private const val LINE = """{"type":"LineString","coordinates":[[17.2488,49.5929],[17.2520,49.5936],[17.2541,49.5947],[17.2556,49.5962],[17.2607,49.5972],[17.2661,49.5981]]}"""

private data class PreviewLook(
    val palette: MapPalette, val dark: Boolean, val standard: Boolean,
    val buildings: Boolean, val trees: Boolean, val shadows: Boolean,
    val zoomOffset: Double = 0.0,
)

private data class PreviewFrame(val bitmap: Bitmap, val standard: Boolean)
private val frames = LruCache<PreviewLook, PreviewFrame>(12)
private var libertyJson: String? = null

@Composable
internal fun RenderedMapPreview(
    palette: MapPalette,
    dark: Boolean,
    modifier: Modifier = Modifier,
    zoomOffset: Double = 0.0,
    fillContainer: Boolean = false,
) {
    val context = LocalContext.current.applicationContext
    val settings = AppSettings
    val token = settings.activeMapboxToken.takeIf { settings.standardMap }
    val look = PreviewLook(palette, dark, standard = token != null, buildings = settings.mapBuildings,
        trees = !settings.lighterMap && settings.mapTrees, shadows = !settings.lighterMap && settings.buildingShadows,
        zoomOffset = zoomOffset)
    var frame by remember(dark) { mutableStateOf(frames[look]) }
    var pending by remember { mutableStateOf(frame == null) }
    LaunchedEffect(look, token) {
        frames[look]?.let {
            frame = it
            pending = false
            return@LaunchedEffect
        }
        pending = true
        delay(160)
        val standard = token?.let { withTimeoutOrNull(6_000) { standardSnapshot(context, look, it) } }
        val result = if (standard != null) PreviewFrame(standard, true)
            else withTimeoutOrNull(7_000) { openSnapshot(context, look) }?.let { PreviewFrame(it, false) }
        frame = result
        if (result != null && result.standard == look.standard) frames.put(look, result)
        pending = false
    }
    val holder = if (dark) Color(0xFF222A34) else Color(0xFFE6E8EB)
    val messageColor = guidanceInk(holder)
    val rendered = frame
    val boxMod = if (fillContainer) modifier.clip(RoundedCornerShape(18.dp)).background(holder)
        else modifier.aspectRatio(WIDTH.toFloat() / HEIGHT).clip(RoundedCornerShape(18.dp)).background(holder)
    Box(boxMod, contentAlignment = Alignment.Center) {
        if (rendered != null) {
            val image = remember(rendered.bitmap) { rendered.bitmap.asImageBitmap() }
            Image(image, kt("Map preview of Olomouc", "Náhled mapy Olomouce"), Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
        } else {
            MapAppearanceScene(palette, Modifier.fillMaxSize())
        }
        if (pending) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp)
            .background(holder.copy(alpha = 0.85f), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(15.dp), color = messageColor, strokeWidth = 2.dp)
        }
    }
}

private suspend fun standardSnapshot(context: Context, look: PreviewLook, token: String): Bitmap? {
    val snapshotter = runCatching {
        MapboxOptions.accessToken = token
        Snapshotter(context, MapSnapshotOptions.Builder().size(Size(WIDTH.toFloat(), HEIGHT.toFloat()))
            .pixelRatio(2f).build())
    }.getOrNull() ?: return null
    return try {
        val style = JSONObject(StandardBasemap.json(look.dark, look.palette, look.buildings, look.trees,
            indoor = false, shadows = look.shadows))
        style.getJSONObject("sources").put(ROUTE, JSONObject("""{"type":"geojson","data":$LINE}"""))
        style.getJSONArray("layers").put(JSONObject(
            """{"id":"$ROUTE","type":"line","source":"$ROUTE","slot":"top","layout":{"line-join":"round","line-cap":"round"},"paint":{"line-color":"${look.palette[MapColor.ROUTE]}","line-width":4}}"""
        ))
        snapshotter.setCamera(CameraOptions.Builder().center(Point.fromLngLat(LON, LAT)).zoom(ZOOM + look.zoomOffset).build())
        snapshotter.setStyleJson(style.toString())
        suspendCancellableCoroutine { continuation ->
            snapshotter.start { bitmap, _ ->
                if (continuation.isActive) continuation.resume(bitmap)
            }
        }
    } catch (_: RuntimeException) {
        null
    } finally {
        runCatching { snapshotter.destroy() }
    }
}

private suspend fun openSnapshot(context: Context, look: PreviewLook): Bitmap? {
    val base = libertyJson ?: withContext(Dispatchers.IO) {
        runCatching { Http.getOrNull(KiteMap.STYLE_URL)?.takeIf { it.ok }?.text }.getOrNull()
    } ?: return null
    val (ids, style) = runCatching {
        val layers = JSONObject(base).getJSONArray("layers")
        val ids = List(layers.length()) { layers.getJSONObject(it).getString("id") }
        libertyJson = base
        val source = GeoJsonSource(ROUTE, org.maplibre.geojson.LineString.fromJson(LINE))
        val style = Style.Builder().fromJson(base).withSource(source).withLayer(LineLayer(ROUTE, ROUTE)
            .withProperties(lineColor(look.palette[MapColor.ROUTE]), lineWidth(4f), lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND)))
        ids to style
    }.getOrNull() ?: return null
    return withContext(Dispatchers.Main) {
        runCatching { org.maplibre.android.MapLibre.getInstance(context) }
        val snapshot = runCatching {
            MapSnapshotter(context, MapSnapshotter.Options(WIDTH, HEIGHT)
                .withStyleBuilder(style).withLogo(false).withAttribution(true).withPixelRatio(2f)
                .withCameraPosition(CameraPosition.Builder().target(LatLng(LAT, LON)).zoom(ZOOM + look.zoomOffset).build()))
        }.getOrNull() ?: return@withContext null
        try {
            suspendCancellableCoroutine { continuation ->
                snapshot.setObserver(object : MapSnapshotter.Observer {
                    override fun onDidFinishLoadingStyle() {
                        runCatching { MapStyler.apply(ids.mapNotNull(snapshot::getLayer), look.dark, look.palette) }
                            .onFailure { if (continuation.isActive) continuation.resume(null) }
                    }

                    override fun onStyleImageMissing(imageName: String) = Unit
                })
                snapshot.start(
                    { result -> if (continuation.isActive) continuation.resume(result.bitmap) },
                    { if (continuation.isActive) continuation.resume(null) },
                )
            }
        } finally {
            snapshot.setObserver(null)
            snapshot.cancel()
        }
    }
}
