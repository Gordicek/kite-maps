package app.kite.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.kite.*
import app.kite.core.HorizonPeaks
import app.kite.core.LatLng
import app.kite.core.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun HorizonView(model: AppModel, survey: HorizonSurvey, onClose: () -> Unit) {
    var anchor by remember { mutableStateOf<LatLng?>(null) }
    val here = model.userLatLng
    val locale = AppSettings.language.locale.toLanguageTag()
    var summits by remember { mutableStateOf<List<HorizonPeaks.Summit>?>(null) }
    var terrain by remember { mutableStateOf<HorizonSurvey.Terrain?>(null) }
    var landmarks by remember { mutableStateOf(emptyList<HorizonPeaks.Landmark>()) }
    var loadingPeaks by remember { mutableStateOf(true) }
    var loadingTerrain by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(here) {
        if (here != null && anchor?.let { it.distanceTo(here) < 400 } != true) anchor = here
    }
    LaunchedEffect(anchor, locale, attempt) {
        val origin = anchor ?: return@LaunchedEffect
        loadingPeaks = true
        summits = horizonRequest { survey.summits(origin, locale) { summits = it } }
        loadingPeaks = false
    }
    LaunchedEffect(anchor, attempt) {
        val origin = anchor ?: return@LaunchedEffect
        loadingTerrain = true
        terrain = horizonRequest { survey.terrain(origin) }
        loadingTerrain = false
    }
    LaunchedEffect(anchor, summits, terrain) {
        val origin = anchor ?: return@LaunchedEffect
        landmarks = withContext(Dispatchers.Default) { survey.landmarks(origin, terrain, summits.orEmpty()) }
    }

    val ctx = LocalContext.current
    var access by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var cameraRequested by rememberSaveable { mutableStateOf(false) }
    var cameraReady by remember { mutableStateOf(false) }
    var cameraFailed by remember { mutableStateOf(false) }
    var listOpen by rememberSaveable { mutableStateOf(false) }
    var lens by remember { mutableStateOf<HorizonCameraView.Lens?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed -> access = allowed }
    LaunchedEffect(Unit) {
        if (!access && !cameraRequested) {
            cameraRequested = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pose = rememberSkyPose(anchor, terrain?.ground)
        val hasPose by remember { derivedStateOf { pose.value != null } }
        val heading by remember { derivedStateOf { model.phoneHeading?.roundToInt()?.mod(360) } }
        Box(Modifier.fillMaxSize().background(Color(0xFF101A22))) {
            if (access && !cameraFailed) {
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                var preview by remember { mutableStateOf<HorizonCameraView?>(null) }
                AndroidView(
                    factory = { context -> HorizonCameraView(context).also { preview = it } },
                    modifier = Modifier.matchParentSize(),
                    update = { camera ->
                        camera.onUnavailable = { cameraReady = false; cameraFailed = true }
                        camera.onStarted = { cameraReady = true }
                        camera.onLens = { lens = it }
                    },
                )
                DisposableEffect(preview, lifecycle) {
                    val camera = preview
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> camera?.setActive(true)
                            Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                                cameraReady = false
                                camera?.setActive(false)
                            }
                            else -> Unit
                        }
                    }
                    lifecycle.addObserver(observer)
                    camera?.setActive(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                    onDispose { lifecycle.removeObserver(observer); camera?.setActive(false) }
                }
            }

            val optics = lens
            if (cameraReady && optics != null) {
                SkyOverlay(Modifier.matchParentSize(), terrain?.ridge.orEmpty(), landmarks, optics) { pose.value }
            }
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(12.dp)) {
                Surface(color = Color(0xF0172530), contentColor = Color.White, shape = RoundedCornerShape(22.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Landscape, null, tint = Color(0xFF8EE8DC))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(kt("Horizon Peaks", "Vrcholy na obzoru"), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold)
                            Text(heading?.let { kt("Bearing $it°", "Směr $it°") } ?: kt("Finding direction", "Určuji směr"),
                                color = Color(0xFFD4E3EA), style = MaterialTheme.typography.labelMedium)
                        }
                        IconButton({ listOpen = !listOpen }) {
                            Icon(Icons.AutoMirrored.Filled.FormatListBulleted, kt("List nearby peaks", "Seznam okolních vrcholů"), tint = Color.White)
                        }
                        IconButton(onClose) { Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = Color.White) }
                    }
                }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (listOpen || (!cameraReady || !hasPose) && landmarks.isNotEmpty()) {
                    val listHeading = heading?.toDouble()
                    val inDirection = remember(landmarks, listHeading) {
                        val named = landmarks.filterNot { it.screened }
                        named.sortedBy {
                            if (listHeading == null) it.meters else abs(HorizonPeaks.relativeBearing(it.bearing, listHeading))
                        }.take(12)
                    }
                    Surface(color = interfaceSheet, shape = RoundedCornerShape(21.dp)) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 245.dp)) {
                            items(inDirection, key = { it.summit.id }) { peak ->
                                ListItem(
                                    headlineContent = { Text(peak.summit.name, color = primaryText) },
                                    supportingContent = { Text(listOfNotNull(peak.summit.elevation?.roundToInt()?.let {
                                        kt("$it m elevation", "$it m n. m.")
                                    }, Fmt.distance(peak.meters)).joinToString(" · "), color = secondaryText) },
                                    trailingContent = {
                                        IconButton({
                                            onClose()
                                            model.select(Place("osm:N${peak.summit.id}", peak.summit.name, peak.summit.at,
                                                "osm", category = kt("Peak", "Vrchol")))
                                        }) { Icon(Icons.Filled.Map, kt("Show on map", "Zobrazit na mapě")) }
                                    },
                                    colors = ListItemDefaults.colors(containerColor = interfaceSheet),
                                )
                            }
                        }
                    }
                }
                Surface(color = Color(0xF0172530), contentColor = Color.White, shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        val note = when {
                            anchor == null -> kt("Waiting for your location", "Čekám na aktuální polohu")
                            !access -> kt("Allow camera access to see peaks over the live image.", "Povolte kameru pro zobrazení vrcholů v živém obrazu.")
                            cameraFailed -> kt("Camera unavailable. Nearby peaks can still be viewed in the list.",
                                "Kamera není dostupná. Okolní vrcholy můžete prohlížet v seznamu.")
                            loadingPeaks && loadingTerrain -> kt("Loading peaks and terrain…", "Načítám vrcholy a terén…")
                            loadingTerrain -> kt("Drawing the terrain outline…", "Vykresluji obrys terénu…")
                            loadingPeaks -> kt("Looking up peak names…", "Načítám názvy vrcholů…")
                            terrain == null || summits == null -> kt("Some horizon data did not load.", "Část dat o obzoru se nepodařilo načíst.")
                            !hasPose -> kt("Waiting for the phone's orientation sensor. Nearby peaks are available in the list.",
                                "Čekám na orientační snímač telefonu. Okolní vrcholy jsou v seznamu.")
                            else -> kt("Hold the phone up and turn slowly. The outline is estimated from terrain data.",
                                "Zvedněte telefon a pomalu se otáčejte. Obrys je odhad z výškových dat.")
                        }
                        Text(note, style = MaterialTheme.typography.bodyMedium)
                        if (anchor != null && (loadingPeaks || loadingTerrain)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color(0xFF8EE8DC), trackColor = Color(0xFF3B515E))
                        }
                        if (!access) TextButton({ permission.launch(Manifest.permission.CAMERA) },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF8EE8DC))) {
                            Icon(Icons.Filled.Videocam, null, Modifier.size(19.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Enable camera", "Povolit kameru"))
                        } else if (anchor != null && !loadingPeaks && !loadingTerrain && (terrain == null || summits == null)) {
                            TextButton({ attempt++ }, colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF8EE8DC))) {
                                Text(kt("Retry data", "Načíst data znovu"))
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun <T> horizonRequest(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

@Composable
private fun rememberSkyPose(at: LatLng?, height: Double?): State<HorizonPeaks.Pose?> {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pose = remember { mutableStateOf<HorizonPeaks.Pose?>(null) }
    val magneticDelta = remember(at, height) {
        if (at == null) 0.0 else GeomagneticField(at.lat.toFloat(), at.lng.toFloat(),
            (height ?: 250.0).toFloat(), System.currentTimeMillis()).declination.toDouble()
    }
    val declination = rememberUpdatedState(magneticDelta)
    DisposableEffect(context, lifecycle, view) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager?.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        val matrix = FloatArray(9)
        val remapped = FloatArray(9)
        var last = 0L
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val now = SystemClock.elapsedRealtime()
                if (now - last < 33) return
                last = now
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val (x, y) = when (view.display?.rotation) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                if (SensorManager.remapCoordinateSystem(matrix, x, y, remapped)) {
                    pose.value = HorizonPeaks.Pose(remapped.map(Float::toDouble), declination.value)
                }
            }
        }
        fun start() { if (sensor != null) manager?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME) }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) start()
            if (event == Lifecycle.Event.ON_PAUSE) manager?.unregisterListener(listener)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); manager?.unregisterListener(listener) }
    }
    return pose
}

@Composable
private fun SkyOverlay(
    modifier: Modifier, ridge: List<HorizonSurvey.Ridge>, peaks: List<HorizonPeaks.Landmark>,
    lens: HorizonCameraView.Lens, cameraPose: () -> HorizonPeaks.Pose?,
) {
    val prominent = remember(peaks) { peaks.filter { !it.screened && it.angle != null }
        .sortedByDescending { (it.angle ?: 0.0) - it.meters / 55_000.0 } }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val chip = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE8172530.toInt() } }
    Canvas(modifier) {
        val pose = cameraPose() ?: return@Canvas
        fun project(bearing: Double, angle: Double): Offset? {
            val p = HorizonPeaks.project(bearing, angle, pose, lens.horizontalTangent, lens.verticalTangent) ?: return null
            return if (p.x in -.4..1.4 && p.y in -.55..1.55)
                Offset((p.x * size.width).toFloat(), (p.y * size.height).toFloat()) else null
        }
        val path = Path()
        var linked = false
        for (sample in ridge + ridge.take(1)) {
            val at = sample.angle?.let { project(sample.bearing, it) }
            if (at == null) linked = false else {
                if (linked) path.lineTo(at.x, at.y) else path.moveTo(at.x, at.y)
                linked = true
            }
        }
        drawPath(path, Color(0xBC08131D), style = Stroke(width = 5.dp.toPx()))
        drawPath(path, Color(0xFF89F2E0), style = Stroke(width = 2.dp.toPx()))
        val occupied = mutableListOf<Rect>()
        paint.textSize = 13.sp.toPx()
        val pad = 7.dp.toPx()
        val height = 24.dp.toPx()
        for (peak in prominent) {
            val at = project(peak.bearing, requireNotNull(peak.angle)) ?: continue
            if (at.x !in 0f..size.width || at.y !in 90.dp.toPx()..(size.height - 110.dp.toPx())) continue
            val label = peak.summit.name.take(28)
            val boundsWidth = (paint.measureText(label) + pad * 2).coerceAtMost(size.width - 2 * pad)
            val left = (at.x - boundsWidth / 2).coerceIn(pad, size.width - boundsWidth - pad)
            val box = (0..2).map { row ->
                val bottom = at.y - 12.dp.toPx() - row * (height + 5.dp.toPx())
                Rect(left, bottom - height, left + boundsWidth, bottom)
            }.firstOrNull { candidate -> candidate.top > 92.dp.toPx() &&
                occupied.none { it.inflate(3.dp.toPx()).overlaps(candidate) } } ?: continue
            drawLine(Color(0xFF9FF4E3), at, Offset(at.x.coerceIn(box.left, box.right), box.bottom), 1.4.dp.toPx())
            drawCircle(Color(0xFFB4FFF0), 3.dp.toPx(), at)
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val radius = 7.dp.toPx()
                native.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, chip)
                paint.color = android.graphics.Color.WHITE
                native.drawText(label, box.left + pad, box.center.y - (paint.ascent() + paint.descent()) / 2, paint)
            }
            occupied += box
            if (occupied.size >= 7) break
        }
    }
}
