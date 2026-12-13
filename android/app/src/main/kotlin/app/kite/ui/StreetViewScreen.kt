package app.kite.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.os.SystemClock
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
    var slowLoading by remember { mutableStateOf(false) }
    var failedStep by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Job?>(null) }
    var tapRipple by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    val rippleProgress = remember { Animatable(0f) }
    val visited = remember(req.pano.id) { linkedMapOf(req.pano.id to req.pano) }
    val scope = rememberCoroutineScope()
    val renderer = remember(req.pano.id) { PanoRenderer(req.pano, req.heading, 0.0, 80.0) }

    LaunchedEffect(tapRipple) {
        if (tapRipple != null) {
            rippleProgress.snapTo(0f)
            rippleProgress.animateTo(1f, tween(420))
            tapRipple = null
        }
    }

    LaunchedEffect(changing) {
        if (!changing) {
            slowLoading = false
        } else {
            delay(360)
            if (changing) slowLoading = true
        }
    }

    fun screenToNdcClamped(tap: Offset): Offset {
        val w = viewport.width.toFloat().coerceAtLeast(1f)
        val h = viewport.height.toFloat().coerceAtLeast(1f)
        val nx = ((tap.x / w) * 2f - 1f).coerceIn(-0.55f, 0.55f)
        val ny = (1f - (tap.y / h) * 2f).coerceIn(-0.45f, 0.45f)
        return Offset(nx, ny)
    }

    /** Projects a ground point (in meters along world bearing at y = -2.45m below camera) onto the screen. */
    fun projectGround(bearingDeg: Double, distMeters: Double, w: Float, h: Float): Offset? {
        val elRad = atan2(-2.45, distMeters)
        return renderer.projectToScreen(bearingDeg, Math.toDegrees(elRad), w, h)
    }

    fun focusNdcForBearing(bearingDeg: Double): Offset {
        if (viewport.width <= 0 || viewport.height <= 0) return Offset(0f, -0.08f)
        val w = viewport.width.toFloat()
        val h = viewport.height.toFloat()
        val projected = projectGround(bearingDeg, 12.0, w, h) ?: return Offset(0f, -0.08f)
        return screenToNdcClamped(projected)
    }

    fun move(
        around: LatLng,
        link: StreetView.Link? = null,
        keepHeading: Double? = null,
        focusNdc: Offset = Offset(0f, -0.08f),
        customTarget: LatLng? = null,
    ) {
        pending?.cancel()
        changing = true
        failedStep = false
        val reduced = AppSettings.reducedMotion
        val startHeading = heading
        val startPitch = pitch
        val anticipatedHeading = keepHeading ?: link?.bearing ?: Geo.bearing(pano.location, customTarget ?: around)
        renderer.setTransition(0f, 0f, focusNdc.x, focusNdc.y)

        pending = scope.launch {
            val fetchTask = async(Dispatchers.IO) {
                val res = when {
                    customTarget != null -> StreetView.find(customTarget, 22)
                        ?.takeIf { it.id != pano.id && it.location.distanceTo(pano.location) in 6.0..48.0 }
                        ?: if (link != null) {
                            visited[link.id] ?: run {
                                val nearby = StreetView.find(link.at, 12)
                                if (nearby?.id == link.id) nearby else StreetView.byId(link.id)
                                    ?: nearby?.takeIf { it.location.distanceTo(link.at) < 16 }
                            }
                        } else null
                    link != null -> visited[link.id] ?: run {
                        val nearby = StreetView.find(link.at, 12)
                        if (nearby?.id == link.id) nearby else StreetView.byId(link.id)
                            ?: nearby?.takeIf { it.location.distanceTo(link.at) < 16 }
                    }
                    else -> StreetView.find(around, 55)?.takeIf { it.location.distanceTo(around) <= 95 }
                }
                if (res != null && res.id != pano.id) {
                    val prepared = renderer.prepareNext(res)
                    res to prepared
                } else {
                    res to false
                }
            }

            if (!reduced) {
                // Phase 1: Native 60/120fps GL-thread forward rush & subtle yaw alignment while tiles load.
                renderer.startAnticipation(startHeading, startPitch, anticipatedHeading, focusNdc.x, focusNdc.y)
                val (result, prepared) = fetchTask.await()
                if (result == null || result.id == pano.id || !prepared) {
                    if (result?.id == pano.id) model.centerStreetView(pano.location)
                    if (result == null) failedStep = true
                    renderer.cancelTransition()
                    changing = false
                    return@launch
                }

                visited[result.id] = result
                if (visited.size > 16) visited.remove(visited.keys.first())
                val finalHeading = ((keepHeading ?: link?.bearing ?: Geo.bearing(pano.location, result.location)) % 360.0 + 360.0) % 360.0
                val finalPitch = startPitch.coerceIn(-22.0, 18.0)

                // Phase 2: Native GL-thread dolly-zoom morph & crossfade with atomic B->A texture swap.
                val (committedHeading, committedPitch) = renderer.startMorphAndCommit(
                    nextPano = result,
                    finalHeading = finalHeading,
                    finalPitch = finalPitch,
                    durationMs = 270L,
                    useWarp = true,
                )
                heading = committedHeading
                pitch = committedPitch
                pano = result
            } else {
                val (result, prepared) = fetchTask.await()
                if (result == null || result.id == pano.id || !prepared) {
                    if (result?.id == pano.id) model.centerStreetView(pano.location)
                    if (result == null) failedStep = true
                    renderer.setTransition(0f, 0f, 0f, -0.08f)
                    changing = false
                    return@launch
                }
                visited[result.id] = result
                if (visited.size > 16) visited.remove(visited.keys.first())
                val finalHeading = ((keepHeading ?: link?.bearing ?: Geo.bearing(pano.location, result.location)) % 360.0 + 360.0) % 360.0
                val finalPitch = startPitch.coerceIn(-22.0, 18.0)
                val (committedHeading, committedPitch) = renderer.startMorphAndCommit(
                    nextPano = result,
                    finalHeading = finalHeading,
                    finalPitch = finalPitch,
                    durationMs = 110L,
                    useWarp = false,
                )
                heading = committedHeading
                pitch = committedPitch
                pano = result
            }
            changing = false
        }
    }

    fun handlePanoramaTap(tap: Offset) {
        if (changing || viewport.width <= 0 || viewport.height <= 0) return
        val w = viewport.width.toFloat()
        val h = viewport.height.toFloat()
        val hitRadiusPx = with(density) { 48.dp.toPx() }
        val tapNdc = screenToNdcClamped(tap)

        // 1. Direct tap on any 3D road arrow chevron.
        val hitLink = pano.links.mapNotNull { link ->
            val center = projectGround(link.bearing, 8.0, w, h) ?: return@mapNotNull null
            val dist = hypot((tap.x - center.x).toDouble(), (tap.y - center.y).toDouble())
            if (dist <= hitRadiusPx) link to dist else null
        }.minByOrNull { it.second }?.first

        if (hitLink != null) {
            tapRipple = tap to System.currentTimeMillis()
            val nextHeading = if (Geo.diff(heading, hitLink.bearing) <= 42.0) heading else hitLink.bearing
            move(hitLink.at, hitLink, keepHeading = nextHeading, focusNdc = tapNdc)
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
            move(bestLink.at, bestLink, keepHeading = nextHeading, focusNdc = tapNdc, customTarget = target)
            return
        }

        if (bestLink != null) {
            val nextHeading = if (Geo.diff(heading, bestLink.bearing) <= 45.0) heading else bestLink.bearing
            move(bestLink.at, bestLink, keepHeading = nextHeading, focusNdc = tapNdc)
        } else if (tapElev < -2.0) {
            // Even when graph links are missing at an intersection, search along the tapped direction.
            val estDist = (2.45 / tan(Math.toRadians((-tapElev).coerceIn(5.0, 28.0)))).coerceIn(8.0, 26.0)
            val target = offsetLatLng(pano.location, tapHeading, estDist)
            move(target, link = null, keepHeading = tapHeading, focusNdc = tapNdc)
        }
    }

    LaunchedEffect(model.streetViewTap) {
        val pick = model.streetViewTap?.first ?: return@LaunchedEffect
        val link = pano.links.minByOrNull { it.at.distanceTo(pick) }?.takeIf { it.at.distanceTo(pick) < 12 }
        val bearing = link?.bearing ?: Geo.bearing(pano.location, pick)
        move(pick, link, focusNdc = focusNdcForBearing(bearing))
    }
    LaunchedEffect(pano.id) {
        delay(65)
        model.centerStreetView(pano.location, keepZoom = pano.id != req.pano.id)
    }
    val frameHeading = (heading / 2.0).roundToInt() * 2
    LaunchedEffect(pano.id, frameHeading, changing) {
        if (!changing) model.updateStreetViewFrame(pano, frameHeading.toDouble())
    }

    androidx.activity.compose.BackHandler(onBack = model::closeStreetView)
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.Black)
                .onSizeChanged { viewport = it },
        ) {
            key(req.pano.id) {
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                    GLSurfaceView(c).apply {
                        setZOrderMediaOverlay(true)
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
                        .pointerInput(renderer) {
                            detectTapGestures(
                                onTap = { offset -> handlePanoramaTap(offset) },
                                onDoubleTap = {
                                    if (!changing) {
                                        val nextFov = if (fov > 62.0) 48.0 else 80.0
                                        fov = nextFov
                                        renderer.setView(heading, pitch, nextFov)
                                    }
                                },
                            )
                        }
                        .pointerInput(renderer) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                if (!changing) {
                                    val state = renderer.gesture(pan.x, pan.y, zoom, size.width.toFloat())
                                    heading = state.first
                                    pitch = state.second
                                    fov = state.third
                                }
                            }
                        },
                )
                DisposableEffect(renderer) { onDispose { renderer.dispose() } }
            }

            // Vela-style 3D perspective frosted ground discs & floating double-chevron arrows for every neighbor link.
            val chevronAlpha by androidx.compose.animation.core.animateFloatAsState(
                if (renderer.ready && !changing) 1f else 0f,
                androidx.compose.animation.core.tween(180),
                label = "svChevrons",
            )
            val accentCol = interfaceAccent
            val accentContainerCol = MaterialTheme.colorScheme.primaryContainer
            if (chevronAlpha > 0.01f && viewport.width > 0 && viewport.height > 0) {
                ComposeCanvas(Modifier.fillMaxSize().graphicsLayer { alpha = chevronAlpha }) {
                    // Read reactive heading/pitch/fov so arrows stay 100% locked to the 360° image.
                    @Suppress("UNUSED_VARIABLE") val hWatch = heading
                    @Suppress("UNUSED_VARIABLE") val pWatch = pitch
                    @Suppress("UNUSED_VARIABLE") val fWatch = fov
                    val w = size.width
                    val h = size.height

                    for (link in pano.links) {
                        val b = link.bearing
                        val center = projectGround(b, 8.2, w, h) ?: continue
                        val tip = projectGround(b, 9.7, w, h) ?: continue
                        val back = projectGround(b, 6.7, w, h) ?: continue
                        val left = projectGround((b - 11.5 + 360) % 360, 8.2, w, h) ?: continue
                        val right = projectGround((b + 11.5) % 360, 8.2, w, h) ?: continue

                        // Skip markers projecting above the top bar or off-screen.
                        if (center.y < h * 0.24f || center.y > h * 0.96f || center.x < -64f || center.x > w + 64f) continue

                        // Perspective-foreshortened frosted ground disc (Vela Maps style)
                        val rx = (hypot((right.x - left.x).toDouble(), (right.y - left.y).toDouble()).toFloat() * 0.56f)
                            .coerceIn(22.dp.toPx(), 54.dp.toPx())
                        val ry = (hypot((tip.x - back.x).toDouble(), (tip.y - back.y).toDouble()).toFloat() * 0.54f)
                            .coerceIn(rx * 0.34f, rx * 0.72f)
                        val discTopLeft = Offset(center.x - rx, center.y - ry)
                        val discSize = Size(rx * 2f, ry * 2f)

                        // Soft ambient drop shadow beneath the floating disc
                        drawOval(
                            color = Color.Black.copy(alpha = 0.34f),
                            topLeft = Offset(discTopLeft.x, discTopLeft.y + 4.dp.toPx()),
                            size = discSize,
                        )
                        // Frosted translucent surface fill
                        drawOval(
                            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                                0f to Color.White.copy(alpha = 0.88f),
                                0.72f to accentContainerCol.copy(alpha = 0.78f),
                                1f to accentCol.copy(alpha = 0.42f),
                                center = center,
                                radius = rx.coerceAtLeast(1f),
                            ),
                            topLeft = discTopLeft,
                            size = discSize,
                        )
                        // Crisp glowing M3 accent rim
                        drawOval(
                            color = Color.White.copy(alpha = 0.92f),
                            topLeft = discTopLeft,
                            size = discSize,
                            style = Stroke(width = 2.dp.toPx()),
                        )

                        // Forward-pointing crisp double chevron projected onto the ground plane
                        val fwdTip = projectGround(b, 9.15, w, h) ?: tip
                        val fwdL = projectGround((b - 6.8 + 360) % 360, 8.05, w, h) ?: left
                        val fwdR = projectGround((b + 6.8) % 360, 8.05, w, h) ?: right
                        val rearTip = projectGround(b, 8.35, w, h) ?: center
                        val rearL = projectGround((b - 5.8 + 360) % 360, 7.35, w, h) ?: left
                        val rearR = projectGround((b + 5.8) % 360, 7.35, w, h) ?: right

                        val primaryChevron = Path().apply {
                            moveTo(fwdL.x, fwdL.y)
                            lineTo(fwdTip.x, fwdTip.y)
                            lineTo(fwdR.x, fwdR.y)
                        }
                        val trailingChevron = Path().apply {
                            moveTo(rearL.x, rearL.y)
                            lineTo(rearTip.x, rearTip.y)
                            lineTo(rearR.x, rearR.y)
                        }
                        drawPath(
                            path = trailingChevron,
                            color = accentCol.copy(alpha = 0.55f),
                            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        drawPath(
                            path = primaryChevron,
                            color = accentCol.copy(alpha = 0.98f),
                            style = Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }

                    // Ground tap ripple oval wherever the user taps to walk.
                    val rip = tapRipple?.first
                    if (rip != null) {
                        val t = rippleProgress.value
                        val rx = (18.dp.toPx() + 26.dp.toPx() * t)
                        val ry = rx * 0.42f
                        drawOval(
                            color = accentCol.copy(alpha = (1f - t) * 0.90f),
                            topLeft = Offset(rip.x - rx, rip.y - ry),
                            size = Size(rx * 2f, ry * 2f),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
            }

            if (!renderer.ready) Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                if (renderer.loading) CircularProgressIndicator(color = Color.White)
                else Text(localizeLabel("Panorama unavailable"), color = Color.White)
            } else if (slowLoading) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 60.dp, end = 16.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(16.dp),
                    )
                }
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
            // Smooth loading scrim until first GL panorama frame is drawn (eliminates harsh black SurfaceView flash).
            androidx.compose.animation.AnimatedVisibility(
                visible = !renderer.ready,
                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(220)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    Modifier.fillMaxSize().background(interfaceGround.copy(alpha = 0.94f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = interfaceAccent, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                }
            }
        }
        // Only these controls consume touches. The map underneath gets pan, pinch, and tap (with blue lines visible!).
        Box(Modifier.fillMaxWidth().height(mapHeight)) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val svIconsOff = AppSettings.streetViewHideIcons
                Row(
                    Modifier
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(if (svIconsOff) interfaceAccent else interfaceSheet.copy(alpha = 0.94f))
                        .tap { AppSettings.streetViewHideIcons = !AppSettings.streetViewHideIcons }
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        if (svIconsOff) Icons.Filled.VisibilityOff else Icons.Filled.Place,
                        kt("Toggle map icons", "Přepnout ikonky na mapě"),
                        tint = if (svIconsOff) interfaceOnAccent else interfaceAccentText,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        if (svIconsOff) kt("Off", "Skryté") else kt("Icons", "Ikonky"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (svIconsOff) interfaceOnAccent else primaryText,
                    )
                }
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

            // Smooth bottom-anchored place card covering the exact bottom map area (works in both compact & expanded modes).
            var shownPlace by remember { mutableStateOf<Place?>(null) }
            LaunchedEffect(model.streetViewPlace) {
                if (model.streetViewPlace != null) shownPlace = model.streetViewPlace
            }
            if (model.streetViewPlace != null) {
                androidx.activity.compose.BackHandler { model.closeStreetViewPlace() }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = model.streetViewPlace != null,
                enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(220)) { it } +
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(180)) { it } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
                modifier = Modifier.fillMaxSize(),
            ) {
                shownPlace?.let { svPlace ->
                    Surface(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitPointerEventScope { while (true) awaitPointerEvent() }
                            },
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        color = interfaceSheet,
                        shadowElevation = 14.dp,
                    ) {
                        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .tap { model.closeStreetViewPlace() }
                                    .padding(top = 8.dp, bottom = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .width(38.dp)
                                        .height(4.dp)
                                        .clip(CircleShape)
                                        .background(secondaryText.copy(alpha = 0.35f)),
                                )
                            }
                            PlaceHeader(model, svPlace) { model.closeStreetViewPlace() }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                PlaceBody(model, svPlace)
                            }
                        }
                    }
                }
            }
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
    initialPano: StreetView.Panorama,
    startHeading: Double,
    startPitch: Double = 0.0,
    startFov: Double = 80.0,
) : GLSurfaceView.Renderer {
    private enum class AnimPhase { IDLE, ANTICIPATE, MORPH, CANCEL }

    var view: GLSurfaceView? = null
    @Volatile private var activePano = initialPano
    @Volatile private var nextPanoCandidate: StreetView.Panorama? = null
    @Volatile private var heading = startHeading
    @Volatile private var pitch = startPitch
    @Volatile private var fov = startFov
    @Volatile private var blend = 0f
    @Volatile private var warp = 0f
    @Volatile private var warpFocusX = 0f
    @Volatile private var warpFocusY = -0.08f
    @Volatile private var pendingA: Bitmap? = null
    @Volatile private var pendingB: Bitmap? = null
    @Volatile private var swapRequested = false
    @Volatile private var prepareSignal: CompletableDeferred<Boolean>? = null
    @Volatile private var morphSignal: CompletableDeferred<Pair<Double, Double>>? = null

    private var animPhase = AnimPhase.IDLE
    private var animStartMs = 0L
    private var animDurationMs = 240L
    private var animStartHeading = startHeading
    private var animTurnDelta = 0.0
    private var animStartPitch = startPitch
    private var animTargetPitch = startPitch
    private var animStartWarp = 0f
    private var animTargetWarp = 0f
    private var animUseWarp = true
    private var animTargetPano: StreetView.Panorama? = null

    var loading by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    private var program = 0
    private var locPos = -1
    private var locSpan = -1
    private var locYawA = -1
    private var locYawB = -1
    private var locPitch = -1
    private var locBlend = -1
    private var locWarp = -1
    private var locWarpFocus = -1
    private var locHasB = -1
    private var locPanoA = -1
    private var locPanoB = -1
    private var texA = 0
    private var texB = 0
    private var hasImageA = false
    private var hasImageB = false
    private var aspect = 1f
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var upgradeJob: Job? = null
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    init {
        scope.launch {
            val targetPano = activePano
            for (zoom in listOf(2, 3)) {
                val img = stitch(targetPano, zoom, complete = zoom > 2) ?: continue
                synchronized(this@PanoRenderer) {
                    if (!isActive || activePano.id != targetPano.id) {
                        img.recycle()
                        return@launch
                    }
                    pendingA?.recycle()
                    pendingA = img
                }
                view?.requestRender()
                withContext(Dispatchers.Main) { ready = true }
            }
            withContext(Dispatchers.Main) { loading = false }
        }
    }

    fun dispose() {
        upgradeJob?.cancel()
        scope.cancel()
        val pSig: CompletableDeferred<Boolean>?
        val mSig: CompletableDeferred<Pair<Double, Double>>?
        synchronized(this) {
            animPhase = AnimPhase.IDLE
            pSig = prepareSignal.also { prepareSignal = null }
            mSig = morphSignal.also { morphSignal = null }
            pendingA?.recycle()
            pendingA = null
            pendingB?.recycle()
            pendingB = null
        }
        pSig?.complete(false)
        mSig?.complete(heading to pitch)
        view = null
    }

    private fun setRenderContinuous(continuous: Boolean) {
        val v = view ?: return
        val mode = if (continuous) GLSurfaceView.RENDERMODE_CONTINUOUSLY else GLSurfaceView.RENDERMODE_WHEN_DIRTY
        if (v.renderMode != mode) v.renderMode = mode
    }

    fun setView(newHeading: Double, newPitch: Double, newFov: Double) {
        synchronized(this) { animPhase = AnimPhase.IDLE }
        setRenderContinuous(false)
        heading = ((newHeading % 360.0) + 360.0) % 360.0
        pitch = newPitch.coerceIn(-80.0, 80.0)
        fov = newFov.coerceIn(30.0, 100.0)
        view?.requestRender()
    }

    fun setTransition(newBlend: Float, newWarp: Float, focusX: Float, focusY: Float) {
        synchronized(this) { animPhase = AnimPhase.IDLE }
        setRenderContinuous(false)
        blend = newBlend.coerceIn(0f, 1f)
        warp = newWarp.coerceIn(0f, 1.2f)
        warpFocusX = focusX
        warpFocusY = focusY
        view?.requestRender()
    }

    /** Starts an immediate 60/120fps GL-thread forward rush toward [targetHeading] while Phase 2 loads. */
    fun startAnticipation(
        startHeading: Double,
        startPitch: Double,
        targetHeading: Double,
        focusX: Float,
        focusY: Float,
    ) {
        val delta = (((targetHeading - startHeading) % 360.0 + 540.0) % 360.0) - 180.0
        val prevMorph: CompletableDeferred<Pair<Double, Double>>?
        synchronized(this) {
            prevMorph = morphSignal.also { morphSignal = null }
            animPhase = AnimPhase.ANTICIPATE
            animStartMs = SystemClock.uptimeMillis()
            animDurationMs = 190L
            animStartHeading = ((startHeading % 360.0) + 360.0) % 360.0
            animTurnDelta = delta * 0.42
            animStartPitch = startPitch
            animTargetPitch = startPitch
            animStartWarp = warp
            animTargetWarp = 0.42f
            blend = 0f
            warpFocusX = focusX
            warpFocusY = focusY
        }
        prevMorph?.complete(startHeading to startPitch)
        setRenderContinuous(true)
        view?.requestRender()
    }

    /** Smoothly unwinds an incomplete transition back to idle purely on the GL thread. */
    fun cancelTransition() {
        synchronized(this) {
            if (warp <= 0.01f && blend <= 0.01f) {
                animPhase = AnimPhase.IDLE
                warp = 0f
                blend = 0f
                setRenderContinuous(false)
                view?.requestRender()
                return
            }
            animPhase = AnimPhase.CANCEL
            animStartMs = SystemClock.uptimeMillis()
            animDurationMs = 130L
            animStartWarp = warp
            animTargetWarp = 0f
            blend = 0f
        }
        setRenderContinuous(true)
        view?.requestRender()
    }

    /** Downloads, stitches zoom-2 RGB_565 bitmap, and waits until texB is uploaded into VRAM. */
    suspend fun prepareNext(nextPano: StreetView.Panorama): Boolean {
        val img = stitch(nextPano, zoom = 2, complete = false) ?: return false
        val signal = CompletableDeferred<Boolean>()
        val prevSignal: CompletableDeferred<Boolean>?
        synchronized(this) {
            if (!scope.isActive) {
                img.recycle()
                return false
            }
            prevSignal = prepareSignal.also { prepareSignal = signal }
            pendingB?.recycle()
            pendingB = img
            nextPanoCandidate = nextPano
        }
        prevSignal?.complete(false)
        view?.requestRender()
        return signal.await()
    }

    /** Runs the optical dolly-zoom crossfade on the GL thread and atomically swaps texB->texA when finished. */
    suspend fun startMorphAndCommit(
        nextPano: StreetView.Panorama,
        finalHeading: Double,
        finalPitch: Double,
        durationMs: Long,
        useWarp: Boolean,
    ): Pair<Double, Double> {
        val signal = CompletableDeferred<Pair<Double, Double>>()
        val normFinal = ((finalHeading % 360.0) + 360.0) % 360.0
        val clampedPitch = finalPitch.coerceIn(-80.0, 80.0)
        val prevMorph: CompletableDeferred<Pair<Double, Double>>?
        synchronized(this) {
            prevMorph = morphSignal.also { morphSignal = null }
            morphSignal = signal
            animPhase = AnimPhase.MORPH
            animStartMs = SystemClock.uptimeMillis()
            animDurationMs = durationMs.coerceAtLeast(60L)
            animStartHeading = heading
            animTurnDelta = (((normFinal - heading) % 360.0 + 540.0) % 360.0) - 180.0
            animStartPitch = pitch
            animTargetPitch = clampedPitch
            animStartWarp = if (useWarp) warp else 0f
            animTargetWarp = if (useWarp) 1.0f else 0f
            animUseWarp = useWarp
            animTargetPano = nextPano
            nextPanoCandidate = nextPano
        }
        prevMorph?.complete(normFinal to clampedPitch)
        setRenderContinuous(true)
        view?.requestRender()
        return signal.await()
    }

    private fun startSharpUpgrade(targetPano: StreetView.Panorama) {
        upgradeJob?.cancel()
        upgradeJob = scope.launch {
            // Let the landing frames settle at 60/120fps before stitching and uploading the sharp zoom-3 texture.
            delay(260)
            val sharp = stitch(targetPano, zoom = 3, complete = true) ?: return@launch
            synchronized(this@PanoRenderer) {
                if (!isActive || activePano.id != targetPano.id) {
                    sharp.recycle()
                    return@launch
                }
                pendingA?.recycle()
                pendingA = sharp
            }
            view?.requestRender()
        }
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
        val dLonDeg = ((bearingDeg - heading) % 360.0 + 540.0) % 360.0 - 180.0
        val dLon = Math.toRadians(dLonDeg)
        val el = Math.toRadians(elevDeg)
        val dx = cos(el) * sin(dLon)
        val dy = sin(el)
        val dz = cos(el) * cos(dLon)

        val p = Math.toRadians(pitch)
        val cp = cos(p)
        val sp = sin(p)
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
    private suspend fun stitch(target: StreetView.Panorama, zoom: Int, complete: Boolean = false): Bitmap? = coroutineScope {
        val (w, h) = target.size(zoom)
        if (w.toLong() * h > 10_000_000L) return@coroutineScope null
        val size = target.tileSize
        val cols = ceil(w / size.toDouble()).toInt()
        val rows = ceil(h / size.toDouble()).toInt()
        val decodeOpts = BitmapFactory.Options().apply {
            inPreferredConfig = if (zoom <= 2) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        val tiles = (0 until rows).flatMap { y -> (0 until cols).map { x -> Triple(x, y, async {
            Http.getOrNull(StreetView.tileUrl(target, x, y, zoom), StreetView.imageHeaders)?.takeIf { it.ok }?.body?.let {
                BitmapFactory.decodeByteArray(it, 0, it.size, decodeOpts)
            }
        }) } }.mapNotNull { (x, y, d) -> d.await()?.let { Triple(x, y, it) } }
        if (tiles.isEmpty() || (complete && tiles.size < rows * cols)) {
            tiles.forEach { it.third.recycle() }
            return@coroutineScope null
        }
        val out = Bitmap.createBitmap(w, h, if (zoom <= 2) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawColor(android.graphics.Color.BLACK)
        for ((x, y, b) in tiles) { cv.drawBitmap(b, null, Rect(x * size, y * size, x * size + size, y * size + size), null); b.recycle() }
        out
    }

    private fun initTexture(id: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        program = link(VERTEX, FRAGMENT)
        locPos = GLES20.glGetAttribLocation(program, "pos")
        locSpan = GLES20.glGetUniformLocation(program, "span")
        locYawA = GLES20.glGetUniformLocation(program, "yawA")
        locYawB = GLES20.glGetUniformLocation(program, "yawB")
        locPitch = GLES20.glGetUniformLocation(program, "pitch")
        locBlend = GLES20.glGetUniformLocation(program, "blend")
        locWarp = GLES20.glGetUniformLocation(program, "warp")
        locWarpFocus = GLES20.glGetUniformLocation(program, "warpFocus")
        locHasB = GLES20.glGetUniformLocation(program, "hasB")
        locPanoA = GLES20.glGetUniformLocation(program, "panoA")
        locPanoB = GLES20.glGetUniformLocation(program, "panoB")
        val t = IntArray(2)
        GLES20.glGenTextures(2, t, 0)
        texA = t[0]
        texB = t[1]
        initTexture(texA)
        initTexture(texB)
        hasImageA = false
        hasImageB = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        var doSwap = false
        var uploadA: Bitmap? = null
        var uploadB: Bitmap? = null
        var uploadedSignal: CompletableDeferred<Boolean>? = null
        var finishedMorph: CompletableDeferred<Pair<Double, Double>>? = null
        var finishedResult: Pair<Double, Double>? = null
        var upgradeTarget: StreetView.Panorama? = null
        var stopContinuous = false

        synchronized(this) {
            doSwap = swapRequested
            swapRequested = false
            uploadA = pendingA.also { pendingA = null }
            uploadB = pendingB.also { pendingB = null }
            if (uploadB != null) uploadedSignal = prepareSignal.also { prepareSignal = null }

            when (animPhase) {
                AnimPhase.ANTICIPATE -> {
                    // Continuous asymptotic forward glide: never freezes dead while waiting for network tiles.
                    val elapsedSec = ((SystemClock.uptimeMillis() - animStartMs).coerceAtLeast(0L)) / 1000f
                    val progress = (1f - kotlin.math.exp(-elapsedSec * 5.2f)).coerceIn(0f, 0.99f)
                    warp = animStartWarp + (0.36f - animStartWarp) * progress
                    heading = ((animStartHeading + animTurnDelta * progress) % 360.0 + 360.0) % 360.0
                    blend = 0f
                }
                AnimPhase.MORPH -> {
                    val rawT = ((SystemClock.uptimeMillis() - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
                    // Smoothstep S-curve for velocity-continuous glide from ANTICIPATE into the new panorama.
                    val eased = rawT * rawT * (3f - 2f * rawT)
                    val nextHeading = ((animStartHeading + animTurnDelta * eased) % 360.0 + 360.0) % 360.0
                    val nextPitch = animStartPitch + (animTargetPitch - animStartPitch) * eased
                    heading = nextHeading
                    pitch = nextPitch
                    blend = eased
                    warp = if (animUseWarp) {
                        val base = animStartWarp * (1f - eased)
                        val swell = kotlin.math.sin(Math.PI * eased).toFloat() * 0.22f
                        (base + swell).coerceIn(0f, 0.72f)
                    } else 0f
                    if (rawT >= 1f) {
                        val finalPano = animTargetPano
                        if (finalPano != null) {
                            activePano = finalPano
                            nextPanoCandidate = finalPano
                            doSwap = true
                            upgradeTarget = finalPano
                        }
                        pendingA?.recycle()
                        pendingA = null
                        uploadA = null
                        blend = 0f
                        warp = 0f
                        animPhase = AnimPhase.IDLE
                        stopContinuous = true
                        finishedResult = heading to pitch
                        finishedMorph = morphSignal.also { morphSignal = null }
                    }
                }
                AnimPhase.CANCEL -> {
                    val t = ((SystemClock.uptimeMillis() - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
                    warp = animStartWarp * (1f - t)
                    blend = 0f
                    if (t >= 1f) {
                        warp = 0f
                        animPhase = AnimPhase.IDLE
                        stopContinuous = true
                    }
                }
                AnimPhase.IDLE -> Unit
            }
        }

        uploadB?.let { b ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texB)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            b.recycle()
            hasImageB = true
        }
        uploadedSignal?.complete(true)

        if (doSwap && hasImageB) {
            val tmp = texA
            texA = texB
            texB = tmp
            hasImageA = true
            hasImageB = false
        }
        uploadA?.let { b ->
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            b.recycle()
            hasImageA = true
        }

        if (stopContinuous) view?.post { setRenderContinuous(false) }
        upgradeTarget?.let(::startSharpUpgrade)
        if (finishedMorph != null && finishedResult != null) finishedMorph?.complete(finishedResult!!)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (!hasImageA) return

        GLES20.glUseProgram(program)
        GLES20.glEnableVertexAttribArray(locPos)
        GLES20.glVertexAttribPointer(locPos, 2, GLES20.GL_FLOAT, false, 0, quad)

        val t = tan(Math.toRadians(fov / 2)).toFloat()
        val tx = if (aspect >= 1) t * aspect else t
        val ty = if (aspect >= 1) t else t / aspect
        val nextHeadingDeg = nextPanoCandidate?.heading ?: activePano.heading

        GLES20.glUniform2f(locSpan, tx, ty)
        GLES20.glUniform1f(locYawA, Math.toRadians(heading - activePano.heading).toFloat())
        GLES20.glUniform1f(locYawB, Math.toRadians(heading - nextHeadingDeg).toFloat())
        GLES20.glUniform1f(locPitch, Math.toRadians(pitch).toFloat())
        GLES20.glUniform1f(locBlend, blend)
        GLES20.glUniform1f(locWarp, warp)
        GLES20.glUniform2f(locWarpFocus, warpFocusX, warpFocusY)
        GLES20.glUniform1i(locHasB, if (hasImageB) 1 else 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texA)
        GLES20.glUniform1i(locPanoA, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasImageB) texB else texA)
        GLES20.glUniform1i(locPanoB, 1)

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
uniform sampler2D panoA;
uniform sampler2D panoB;
uniform vec2 span;
uniform float yawA;
uniform float yawB;
uniform float pitch;
uniform float blend;
uniform float warp;
uniform vec2 warpFocus;
uniform int hasB;
const float PI = 3.14159265;

vec4 samplePano(sampler2D tex, vec2 pNdc, float yawVal) {
    vec3 d = normalize(vec3(pNdc.x * span.x, pNdc.y * span.y, 1.0));
    float cp = cos(pitch), sp = sin(pitch);
    d = vec3(d.x, d.y * cp + d.z * sp, -d.y * sp + d.z * cp);
    float lon = atan(d.x, d.z) + yawVal;
    float lat = asin(clamp(d.y, -1.0, 1.0));
    vec2 uv = vec2(fract(lon / (2.0 * PI) + 0.5), 0.5 - lat / PI);
    return texture2D(tex, uv);
}

void main() {
    vec2 ndcA = mix(ndc, warpFocus, warp * 0.38);
    vec4 colA = samplePano(panoA, ndcA, yawA);
    if (hasB == 1 && blend > 0.001) {
        float b = smoothstep(0.0, 1.0, blend);
        vec2 ndcB = mix(ndc, warpFocus, -(1.0 - b) * 0.14);
        vec4 colB = samplePano(panoB, ndcB, yawB);
        gl_FragColor = mix(colA, colB, b);
    } else {
        gl_FragColor = colA;
    }
}
"""
    }
}
