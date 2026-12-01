package app.kite.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.kite.*
import app.kite.core.*
import kotlinx.coroutines.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

/** Street View shares Kite's map (with blue-line coverage), plus 3D ground arrows & tap-to-walk. */
@Composable
fun StreetViewScreen(model: AppModel, req: StreetViewRequest, mapHeight: androidx.compose.ui.unit.Dp, showMapbox: Boolean) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var pano by remember(req.pano.id) { mutableStateOf(req.pano) }
    var heading by remember(req.pano.id) { mutableDoubleStateOf(req.heading) }
    var pitch by remember(req.pano.id) { mutableDoubleStateOf(0.0) }
    var fov by remember(req.pano.id) { mutableDoubleStateOf(80.0) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var changing by remember { mutableStateOf(false) }
    var failedStep by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Job?>(null) }
    var tapRipple by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    val rippleProgress = remember { Animatable(0f) }
    val visited = remember(req.pano.id) { linkedMapOf(req.pano.id to req.pano) }
    val scope = rememberCoroutineScope()
    val renderer = remember(pano.id) { PanoRenderer(pano, heading, pitch, fov) }

    LaunchedEffect(tapRipple) {
        if (tapRipple != null) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, tween(420))
            tapRipple = null
        }
    }

    fun move(around: LatLng, link: StreetView.Link? = null, keepHeading: Double? = null) {
        pending?.cancel()
        changing = true
        failedStep = false
        pending = scope.launch {
            val result = if (link != null) {
                visited[link.id] ?: run {
                    val nearby = StreetView.find(link.at, 12)
                    if (nearby?.id == link.id) nearby else StreetView.byId(link.id)
                        ?: nearby?.takeIf { it.location.distanceTo(link.at) < 16 }
                }
            } else StreetView.find(around, 55)?.takeIf { it.location.distanceTo(around) <= 95 }
            if (result != null) {
                visited[result.id] = result
                if (visited.size > 16) visited.remove(visited.keys.first())
                if (result.id != pano.id) {
                    heading = keepHeading ?: link?.bearing ?: Geo.bearing(pano.location, result.location)
                    pitch = pitch.coerceIn(-25.0, 20.0)
                    pano = result
                } else model.centerStreetView(pano.location)
            } else failedStep = true
            changing = false
        }
    }

    /** Projects a ground point (in meters along world bearing at y = -2.45m below camera) onto the screen. */
    fun projectGround(bearingDeg: Double, distMeters: Double, w: Float, h: Float): Offset? {
        val elRad = atan2(-2.45, distMeters)
        return renderer.projectToScreen(bearingDeg, Math.toDegrees(elRad), w, h)
    }

    fun handlePanoramaTap(tap: Offset) {
        if (changing || viewport.width <= 0 || viewport.height <= 0) return
        val w = viewport.width.toFloat()
        val h = viewport.height.toFloat()
        val hitRadiusPx = with(density) { 48.dp.toPx() }

        // 1. Direct tap on any 3D road arrow chevron.
        val hitLink = pano.links.mapNotNull { link ->
            val center = projectGround(link.bearing, 8.0, w, h) ?: return@mapNotNull null
            val dist = hypot((tap.x - center.x).toDouble(), (tap.y - center.y).toDouble())
            if (dist <= hitRadiusPx) link to dist else null
        }.minByOrNull { it.second }?.first

        if (hitLink != null) {
            tapRipple = tap to System.currentTimeMillis()
            // Preserve look direction if user is already looking roughly along the link; otherwise steer smoothly toward it.
            val nextHeading = if (Geo.diff(heading, hitLink.bearing) <= 42.0) heading else hitLink.bearing
            move(hitLink.at, hitLink, keepHeading = nextHeading)
            return
        }

        // 2. Tap anywhere on the road surface (below horizon + small margin) to walk in that direction.
        val (tapHeading, tapElev) = renderer.unprojectTap(tap.x, tap.y, w, h)
        if (tapElev > 6.0) return // Tapped sky/upper buildings: ignore.

        tapRipple = tap to System.currentTimeMillis()
        val bestLink = pano.links.minByOrNull { Geo.diff(it.bearing, tapHeading) }
            ?.takeIf { Geo.diff(it.bearing, tapHeading) <= 55.0 }

        // If user tapped further down a straight street (-11°..+3°), jump ~16–32m ahead along the road.
        if (tapElev in -12.0..4.0 && bestLink != null && Geo.diff(bestLink.bearing, tapHeading) <= 28.0) {
            val estDist = (2.45 / tan(Math.toRadians((-tapElev).coerceIn(4.2, 16.0)))).coerceIn(14.0, 34.0)
            val target = offsetLatLng(pano.location, bestLink.bearing, estDist)
            val nextHeading = if (Geo.diff(heading, bestLink.bearing) <= 45.0) heading else bestLink.bearing
            pending?.cancel()
            changing = true
            failedStep = false
            pending = scope.launch {
                val far = StreetView.find(target, 22)?.takeIf { it.id != pano.id && it.location.distanceTo(pano.location) in 6.0..48.0 }
                if (far != null) {
                    visited[far.id] = far
                    if (visited.size > 16) visited.remove(visited.keys.first())
                    heading = nextHeading
                    pano = far
                    changing = false
                } else {
                    changing = false
                    move(bestLink.at, bestLink, keepHeading = nextHeading)
                }
            }
            return
        }

        if (bestLink != null) {
            val nextHeading = if (Geo.diff(heading, bestLink.bearing) <= 45.0) heading else bestLink.bearing
            move(bestLink.at, bestLink, keepHeading = nextHeading)
        } else if (tapElev < -2.0) {
            // Even when graph links are missing at an intersection, search along the tapped direction.
            val estDist = (2.45 / tan(Math.toRadians((-tapElev).coerceIn(5.0, 28.0)))).coerceIn(8.0, 26.0)
            val target = offsetLatLng(pano.location, tapHeading, estDist)
            move(target, link = null, keepHeading = tapHeading)
        }
    }

    LaunchedEffect(model.streetViewTap) {
        val pick = model.streetViewTap?.first ?: return@LaunchedEffect
        val link = pano.links.minByOrNull { it.at.distanceTo(pick) }?.takeIf { it.at.distanceTo(pick) < 12 }
        move(pick, link)
    }
    LaunchedEffect(pano.id) {
        delay(65)
        model.centerStreetView(pano.location, keepZoom = pano.id != req.pano.id)
    }
    val frameHeading = (heading / 2.0).roundToInt() * 2
    LaunchedEffect(pano.id, frameHeading) { model.updateStreetViewFrame(pano, frameHeading.toDouble()) }

    androidx.activity.compose.BackHandler(onBack = model::closeStreetView)
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .onSizeChanged { viewport = it },
        ) {
            key(pano.id) {
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                    GLSurfaceView(c).apply {
                        setEGLContextClientVersion(2)
                        preserveEGLContextOnPause = true
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        renderer.view = this
                    }
                }, onReset = null, onRelease = { it.onPause() })
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(renderer, pano.id) {
                            detectTapGestures(
                                onTap = { offset -> handlePanoramaTap(offset) },
                                onDoubleTap = {
                                    val nextFov = if (fov > 62.0) 48.0 else 80.0
                                    fov = nextFov
                                    renderer.setView(heading, pitch, nextFov)
                                },
                            )
                        }
                        .pointerInput(renderer) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val state = renderer.gesture(pan.x, pan.y, zoom, size.width.toFloat())
                                heading = state.first
                                pitch = state.second
                                fov = state.third
                            }
                        },
                )
                DisposableEffect(renderer) { onDispose { renderer.dispose() } }
            }

            // 3D perspective ground chevrons projected directly onto the road for every neighbor link.
            if (renderer.ready && viewport.width > 0 && viewport.height > 0) {
                ComposeCanvas(Modifier.fillMaxSize()) {
                    // Read reactive heading/pitch/fov so arrows stay 100% locked to the 360° image.
                    @Suppress("UNUSED_VARIABLE") val hWatch = heading
                    @Suppress("UNUSED_VARIABLE") val pWatch = pitch
                    @Suppress("UNUSED_VARIABLE") val fWatch = fov
                    val w = size.width
                    val h = size.height

                    for (link in pano.links) {
                        val b = link.bearing
                        // Project 5 ground points forming a Google-style flat 3D road chevron lying on y = -2.45m.
                        val tip = projectGround(b, 9.6, w, h) ?: continue
                        val leftOuter = projectGround((b - 13.0 + 360) % 360, 7.2, w, h) ?: continue
                        val rightOuter = projectGround((b + 13.0) % 360, 7.2, w, h) ?: continue
                        val leftInner = projectGround((b - 11.5 + 360) % 360, 6.2, w, h) ?: continue
                        val rightInner = projectGround((b + 11.5) % 360, 6.2, w, h) ?: continue
                        val innerTip = projectGround(b, 8.1, w, h) ?: continue

                        // Skip chevrons that project above the top bar or completely off-screen.
                        if (tip.y < h * 0.22f || tip.y > h * 0.98f || tip.x < -60f || tip.x > w + 60f) continue

                        val chevron = Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo(rightOuter.x, rightOuter.y)
                            lineTo(rightInner.x, rightInner.y)
                            lineTo(innerTip.x, innerTip.y)
                            lineTo(leftInner.x, leftInner.y)
                            lineTo(leftOuter.x, leftOuter.y)
                            close()
                        }
                        // Soft ground shadow for contrast on bright concrete/asphalt.
                        drawPath(
                            path = chevron,
                            color = Color.Black.copy(alpha = 0.42f),
                            style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        drawPath(path = chevron, color = Color.White.copy(alpha = 0.92f))
                        drawPath(
                            path = chevron,
                            color = Color(0xFF1A73E8).copy(alpha = 0.55f),
                            style = Stroke(width = 1.5.dp.toPx(), join = StrokeJoin.Round),
                        )
                    }

                    // Ground tap ripple oval wherever the user taps to walk.
                    val rip = tapRipple?.first
                    if (rip != null) {
                        val t = rippleProgress.value
                        val rx = (18.dp.toPx() + 26.dp.toPx() * t)
                        val ry = rx * 0.42f
                        drawOval(
                            color = Color.White.copy(alpha = (1f - t) * 0.85f),
                            topLeft = Offset(rip.x - rx, rip.y - ry),
                            size = Size(rx * 2f, ry * 2f),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
            }

            if (!renderer.ready || changing) Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                if (renderer.loading || changing) CircularProgressIndicator(color = Color.White)
                else Text(localizeLabel("Panorama unavailable"), color = Color.White)
            }

            // Top bar: Back, street/place header, Open in Google Maps.
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(model::closeStreetView) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close Street View")
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                        .background(Color.Black.copy(alpha = 0.72f)).padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        req.name,
                        fontSize = KType.subheadline,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        pano.credit?.takeIf(String::isNotBlank) ?: "Street View · Google",
                        fontSize = KType.caption,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalIconButton({
                    context.open("https://www.google.com/maps/@?api=1&map_action=pano&pano=${pano.id}&heading=${heading.toInt()}")
                }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "Open in Google Maps") }
            }

            // Compact live compass button in bottom-right of panorama (tap to face North).
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .tap {
                        heading = 0.0
                        pitch = 0.0
                        renderer.setView(0.0, 0.0, fov)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Navigation,
                    kt("Face North", "Otočit na sever"),
                    tint = Color.White,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = -heading.toFloat() },
                )
            }

            // Subtle hint pill on bottom-left showing tap-to-walk capability when arrows exist.
            if (pano.links.isNotEmpty() && renderer.ready) {
                Text(
                    kt("Tap road or arrows to walk", "Klepněte na cestu nebo šipku"),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.50f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        // Only these controls consume touches. The map underneath gets pan, pinch, and tap (with blue lines visible!).
        Box(Modifier.fillMaxWidth().height(mapHeight)) {
            Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                FilledTonalIconButton({ model.centerStreetView(pano.location) }) {
                    Icon(Icons.Filled.MyLocation, "Center panorama on map")
                }
                FilledTonalIconButton({ model.streetViewMapExpanded = !model.streetViewMapExpanded }) {
                    Icon(
                        if (model.streetViewMapExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                        if (model.streetViewMapExpanded) "Shrink map" else "Enlarge map",
                    )
                }
            }
            if (failedStep) Text(
                localizeLabel("No Street View nearby"),
                color = primaryText,
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp).clip(CircleShape).background(interfaceSheet)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            if (showMapbox) MapboxAttribution(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(8.dp))
        }
    }
}

private fun offsetLatLng(origin: LatLng, bearingDeg: Double, meters: Double): LatLng {
    val rad = Math.toRadians(bearingDeg)
    val dLat = (meters * cos(rad)) / 111_320.0
    val dLng = (meters * sin(rad)) / (111_320.0 * cos(Math.toRadians(origin.lat)).coerceAtLeast(0.1))
    return LatLng(origin.lat + dLat, origin.lng + dLng)
}

/**
 * Street View drawn by the app itself: the panorama's tiles stitched into one picture, then each
 * pixel on screen looks up the right spot of it (no sphere needed). A low-detail image comes
 * first, then a sharp one.
 */
class PanoRenderer(
    private val pano: StreetView.Panorama,
    startHeading: Double,
    startPitch: Double = 0.0,
    startFov: Double = 80.0,
) : GLSurfaceView.Renderer {
    var view: GLSurfaceView? = null
    @Volatile private var heading = startHeading
    @Volatile private var pitch = startPitch
    @Volatile private var fov = startFov
    @Volatile private var pending: Bitmap? = null
    var loading by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    private var program = 0
    private var texture = 0
    private var hasImage = false
    private var aspect = 1f
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    init {
        scope.launch {
            for (zoom in listOf(2, 3)) {
                val img = stitch(zoom, complete = zoom > 2) ?: continue
                synchronized(this@PanoRenderer) {
                    if (!isActive) {
                        img.recycle()
                        return@launch
                    }
                    pending?.recycle()
                    pending = img
                }
                view?.requestRender()
                withContext(Dispatchers.Main) { ready = true }
            }
            withContext(Dispatchers.Main) { loading = false }
        }
    }

    fun dispose() {
        scope.cancel()
        synchronized(this) {
            pending?.recycle()
            pending = null
        }
        view = null
    }

    fun setView(newHeading: Double, newPitch: Double, newFov: Double) {
        heading = ((newHeading % 360.0) + 360.0) % 360.0
        pitch = newPitch.coerceIn(-80.0, 80.0)
        fov = newFov.coerceIn(30.0, 100.0)
        view?.requestRender()
    }

    /** One screen width turns by about the field of view; a drag down looks up, like the iPhone app. */
    fun gesture(dx: Float, dy: Float, zoom: Float, width: Float): Triple<Double, Double, Double> {
        val perPx = fov / width.coerceAtLeast(1f)
        heading = ((heading - dx * perPx) % 360 + 360) % 360
        pitch = (pitch + dy * perPx).coerceIn(-80.0, 80.0)
        if (zoom != 1f) fov = (fov / zoom).coerceIn(30.0, 100.0)
        view?.requestRender()
        return Triple(heading, pitch, fov)
    }

    private fun spanFor(w: Float, h: Float): Pair<Double, Double> {
        val asp = (w / h.coerceAtLeast(1f)).toDouble()
        val t = tan(Math.toRadians(fov / 2.0))
        return if (asp >= 1.0) (t * asp) to t else t to (t / asp)
    }

    /** Projects world (bearingDeg, elevDeg) into viewport pixel coordinates matching the GL fragment shader. */
    fun projectToScreen(bearingDeg: Double, elevDeg: Double, w: Float, h: Float): Offset? {
        val (tx, ty) = spanFor(w, h)
        var dLonDeg = ((bearingDeg - heading) % 360.0 + 540.0) % 360.0 - 180.0
        val dLon = Math.toRadians(dLonDeg)
        val el = Math.toRadians(elevDeg)
        val dx = cos(el) * sin(dLon)
        val dy = sin(el)
        val dz = cos(el) * cos(dLon)

        val p = Math.toRadians(pitch)
        val cp = cos(p)
        val sp = sin(p)
        // Exact inverse of the fragment shader's X-axis pitch rotation.
        val cx = dx
        val cy = dy * cp - dz * sp
        val cz = dy * sp + dz * cp
        if (cz <= 0.12) return null

        val ndcX = (cx / cz) / tx
        val ndcY = (cy / cz) / ty
        if (abs(ndcX) > 1.35 || abs(ndcY) > 1.35) return null
        return Offset(((ndcX + 1.0) * 0.5 * w).toFloat(), ((1.0 - ndcY) * 0.5 * h).toFloat())
    }

    /** Unprojects a screen tap (x, y) into world (compassHeadingDeg, elevationDeg). */
    fun unprojectTap(x: Float, y: Float, w: Float, h: Float): Pair<Double, Double> {
        val (tx, ty) = spanFor(w, h)
        val ndcX = (x / w.coerceAtLeast(1f)) * 2.0 - 1.0
        val ndcY = 1.0 - (y / h.coerceAtLeast(1f)) * 2.0
        val rawX = ndcX * tx
        val rawY = ndcY * ty
        val len = sqrt(rawX * rawX + rawY * rawY + 1.0)
        val cx = rawX / len
        val cy = rawY / len
        val cz = 1.0 / len

        val p = Math.toRadians(pitch)
        val cp = cos(p)
        val sp = sin(p)
        val dx = cx
        val dy = cy * cp + cz * sp
        val dz = -cy * sp + cz * cp

        val worldHeading = ((heading + Math.toDegrees(atan2(dx, dz))) % 360.0 + 360.0) % 360.0
        val worldElev = Math.toDegrees(asin(dy.coerceIn(-1.0, 1.0)))
        return worldHeading to worldElev
    }

    /** All of the panorama's tiles at [zoom], drawn into one picture. */
    private suspend fun stitch(zoom: Int, complete: Boolean = false): Bitmap? = coroutineScope {
        val (w, h) = pano.size(zoom)
        if (w.toLong() * h > 10_000_000L) return@coroutineScope null
        val size = pano.tileSize
        val cols = ceil(w / size.toDouble()).toInt()
        val rows = ceil(h / size.toDouble()).toInt()
        val tiles = (0 until rows).flatMap { y -> (0 until cols).map { x -> Triple(x, y, async {
            Http.getOrNull(StreetView.tileUrl(pano, x, y, zoom), StreetView.imageHeaders)?.takeIf { it.ok }?.body?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }) } }.mapNotNull { (x, y, d) -> d.await()?.let { Triple(x, y, it) } }
        if (tiles.isEmpty() || (complete && tiles.size < rows * cols)) {
            tiles.forEach { it.third.recycle() }
            return@coroutineScope null
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(android.graphics.Color.BLACK)
        for ((x, y, b) in tiles) { cv.drawBitmap(b, null, Rect(x * size, y * size, x * size + size, y * size + size), null); b.recycle() }
        out
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        program = link(VERTEX, FRAGMENT)
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); texture = t[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        hasImage = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val upload = synchronized(this) { pending.also { pending = null } }
        upload?.let { b ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            b.recycle()
            hasImage = true
        }
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (!hasImage) return
        GLES20.glUseProgram(program)
        val pos = GLES20.glGetAttribLocation(program, "pos")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
        val t = tan(Math.toRadians(fov / 2)).toFloat()
        val tx = if (aspect >= 1) t * aspect else t
        val ty = if (aspect >= 1) t else t / aspect
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "span"), tx, ty)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "yaw"), Math.toRadians(heading - pano.heading).toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "pitch"), Math.toRadians(pitch).toFloat())
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "pano"), 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun link(v: String, f: String): Int {
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
        return GLES20.glCreateProgram().also { p ->
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, v))
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, f))
            GLES20.glLinkProgram(p)
        }
    }

    companion object {
        private const val VERTEX = """
attribute vec2 pos;
varying vec2 ndc;
void main() { ndc = pos; gl_Position = vec4(pos, 0.0, 1.0); }
"""
        private const val FRAGMENT = """
precision highp float;
varying vec2 ndc;
uniform sampler2D pano;
uniform vec2 span;
uniform float yaw;
uniform float pitch;
const float PI = 3.14159265;
void main() {
    vec3 d = normalize(vec3(ndc.x * span.x, ndc.y * span.y, 1.0));
    float cp = cos(pitch), sp = sin(pitch);
    d = vec3(d.x, d.y * cp + d.z * sp, -d.y * sp + d.z * cp);
    float lon = atan(d.x, d.z) + yaw;
    float lat = asin(clamp(d.y, -1.0, 1.0));
    vec2 uv = vec2(fract(lon / (2.0 * PI) + 0.5), 0.5 - lat / PI);
    gl_FragColor = texture2D(pano, uv);
}
"""
    }
}
