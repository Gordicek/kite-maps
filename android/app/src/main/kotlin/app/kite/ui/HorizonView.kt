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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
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
    val nearHome = here != null && (AppSettings.home?.location?.distanceTo(here) ?: Double.MAX_VALUE) <= 55.0
    var outside by remember(nearHome) { mutableStateOf(false) }
    if (nearHome && !outside) {
        AlertDialog(onDismissRequest = onClose, containerColor = interfaceSheet,
            icon = { Icon(Icons.Filled.Landscape, null, tint = interfaceAccentText) },
            title = { Text(kt("Near home", "Jsi poblíž domova")) },
            text = { Text(kt("The skyline is paused. Start it if you have an open view.",
                "Zobrazení vrcholů je pozastavené. Zapni ho, pokud máš volný výhled.")) },
            confirmButton = { Button({ outside = true }) { Text(kt("Start camera", "Zapnout kameru")) } },
            dismissButton = { TextButton(onClose) { Text(kt("Back to map", "Zpět na mapu")) } })
        return
    }
    val highlight = androidx.compose.ui.graphics.lerp(interfaceAccent, Color.White, .52f)
    val locale = AppSettings.language.locale.toLanguageTag()
    var summits by remember { mutableStateOf<List<HorizonPeaks.Summit>?>(null) }
    var terrain by remember { mutableStateOf<HorizonSurvey.Terrain?>(null) }
    var landmarks by remember { mutableStateOf(emptyList<HorizonPeaks.Landmark>()) }
    var loadingPeaks by remember { mutableStateOf(true) }
    var loadingTerrain by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(here) {
        if (here != null && anchor?.let { it.distanceTo(here) < 100 } != true) {
            terrain = null
            landmarks = emptyList()
            anchor = here
        }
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
        landmarks = withContext(Dispatchers.Default) { HorizonPeaks.skyline(survey.landmarks(origin, terrain, summits.orEmpty())) }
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
        val rawPose = rememberSkyPose(anchor, terrain?.ground)
        var headingOffset by remember { mutableFloatStateOf(0f) }
        var showCalibrate by remember { mutableStateOf(false) }
        var pickedPeak by remember { mutableStateOf<HorizonPeaks.Landmark?>(null) }
        val adjustedPose by remember {
            derivedStateOf {
                rawPose.value?.let { p -> p.copy(declination = p.declination + headingOffset.toDouble()) }
            }
        }
        val hasPose by remember { derivedStateOf { adjustedPose != null } }
        val heading by remember {
            derivedStateOf {
                val poseBearing = adjustedPose?.let { p ->
                    val r = p.matrix
                    if (r.size >= 9) {
                        val east = -r[2]
                        val north = -r[5]
                        ((Math.toDegrees(kotlin.math.atan2(east, north)) + p.declination) % 360.0 + 360.0) % 360.0
                    } else null
                }
                (poseBearing ?: model.phoneHeading)?.roundToInt()?.mod(360)
            }
        }
        fun cardinal(deg: Int): String {
            val dirs = if (czechUi) listOf("S", "SV", "V", "JV", "J", "JZ", "Z", "SZ")
            else listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
            return dirs[((deg + 22) / 45) % 8]
        }

        Box(Modifier.fillMaxSize().background(Color(0xFF0E171F))) {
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
                SkyOverlay(
                    modifier = Modifier.matchParentSize(),
                    ridge = terrain?.ridge.orEmpty(),
                    peaks = landmarks,
                    lens = optics,
                    selectedId = pickedPeak?.summit?.id,
                    onPick = { pickedPeak = it },
                ) { adjustedPose }
            }

            // Top HUD: Title + live bearing + compass ribbon
            Column(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(color = interfaceSheet, contentColor = primaryText, shape = RoundedCornerShape(22.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Landscape, null, tint = interfaceAccentText, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text(kt("Horizon Peaks", "Vrcholy na obzoru"), style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold)
                            val countText = if (landmarks.isNotEmpty()) " · ${landmarks.count { !it.screened }} ${kt("peaks", "vrcholů")}" else ""
                            Text(
                                (heading?.let { "${cardinal(it)} $it°" } ?: kt("Finding direction…", "Určuji směr…")) + countText,
                                color = interfaceAccentText,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        IconButton({ showCalibrate = !showCalibrate }) {
                            Icon(Icons.Filled.Tune, kt("Calibrate compass", "Kalibrovat směr"),
                                tint = if (showCalibrate || headingOffset != 0f) interfaceAccentText else primaryText)
                        }
                        IconButton({ listOpen = !listOpen }) {
                            Icon(Icons.AutoMirrored.Filled.FormatListBulleted, kt("List nearby peaks", "Seznam okolních vrcholů"),
                                tint = if (listOpen) interfaceAccentText else primaryText)
                        }
                        IconButton(onClose) { Icon(Icons.Filled.Close, kt("Close", "Zavřít"), tint = primaryText) }
                    }
                }

                // Live PeakFinder-style compass ribbon
                heading?.let { deg ->
                    Surface(color = Color(0xC8101B24), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (step in listOf(-60, -30, 0, 30, 60)) {
                                val d = (deg + step + 360) % 360
                                val isCenter = step == 0
                                Text(
                                    if (isCenter) "▼ ${cardinal(d)} $d°" else "${cardinal(d)} $d°",
                                    color = if (isCenter) highlight else Color.White.copy(alpha = 0.65f),
                                    fontSize = if (isCenter) 12.sp else 10.5.sp,
                                    fontWeight = if (isCenter) FontWeight.ExtraBold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }

            // Bottom HUD: Selected Peak card, Calibration slider, Peak list, or compact status only when loading/error
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {

                pickedPeak?.let { peak ->
                    Surface(color = Color(0xF2121E28), contentColor = Color.White, shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(peak.summit.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    val stats = listOfNotNull(
                                        peak.summit.elevation?.roundToInt()?.let { "$it m n. m." },
                                        Fmt.distance(peak.meters),
                                        "${cardinal(peak.bearing.roundToInt().mod(360))} ${peak.bearing.roundToInt().mod(360)}°",
                                    ).joinToString(" · ")
                                    Text(stats, color = highlight, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                }
                                IconButton({ pickedPeak = null }) {
                                    Icon(Icons.Filled.Close, null, tint = Color.White.copy(alpha = 0.7f))
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                val peakPlace = Place("osm:N${peak.summit.id}", peak.summit.name, peak.summit.at, "osm", category = kt("Peak", "Vrchol"))
                                Button(
                                    onClick = { onClose(); model.select(peakPlace) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = interfaceAccent, contentColor = interfaceOnAccent),
                                ) {
                                    Icon(Icons.Filled.Map, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(kt("Show on map", "Na mapě"))
                                }
                                OutlinedButton(
                                    onClick = { onClose(); model.openDirections(peakPlace) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = highlight),
                                ) {
                                    Icon(Icons.Filled.Navigation, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(kt("Directions", "Trasa"))
                                }
                            }
                        }
                    }
                }

                if (showCalibrate) {
                    Surface(color = Color(0xEE121E28), contentColor = Color.White, shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    kt("Compass alignment: ${headingOffset.roundToInt()}°", "Korekce kompasu: ${headingOffset.roundToInt()}°"),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = highlight,
                                    modifier = Modifier.weight(1f),
                                )
                                if (headingOffset != 0f) {
                                    TextButton({ headingOffset = 0f }) { Text(kt("Reset", "Nula"), color = Color.White) }
                                }
                            }
                            Slider(
                                value = headingOffset,
                                onValueChange = { headingOffset = it },
                                valueRange = -30f..30f,
                            )
                        }
                    }
                }

                if (listOpen || (!cameraReady || !hasPose) && landmarks.isNotEmpty()) {
                    val listHeading = heading?.toDouble()
                    val inDirection = remember(landmarks, listHeading) {
                        val named = landmarks.filterNot { it.screened }
                        named.sortedBy {
                            if (listHeading == null) it.meters else abs(HorizonPeaks.relativeBearing(it.bearing, listHeading))
                        }.take(8)
                    }
                    Surface(color = interfaceSheet, shape = RoundedCornerShape(21.dp)) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                            items(inDirection, key = { it.summit.id }) { peak ->
                                ListItem(
                                    headlineContent = { Text(peak.summit.name, color = primaryText, fontWeight = FontWeight.SemiBold) },
                                    supportingContent = { Text(listOfNotNull(peak.summit.elevation?.roundToInt()?.let {
                                        kt("$it m elevation", "$it m n. m.")
                                    }, Fmt.distance(peak.meters), cardinal(peak.bearing.roundToInt().mod(360))).joinToString(" · "), color = secondaryText) },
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

                val needsStatus = landmarks.isEmpty() || anchor == null || !access || cameraFailed || loadingPeaks || loadingTerrain || !hasPose || summits == null
                if (needsStatus) {
                    Surface(color = Color(0xEB121E28), contentColor = Color.White, shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val note = when {
                                anchor == null -> kt("Waiting for your location…", "Čekám na aktuální polohu…")
                                !access -> kt("Allow camera access to see peaks over the live image.", "Povolte kameru pro zobrazení vrcholů v živém obrazu.")
                                cameraFailed -> kt("Camera unavailable. Nearby peaks are shown in the list.",
                                    "Kamera není dostupná. Okolní vrcholy jsou v seznamu.")
                                loadingPeaks && loadingTerrain -> kt("Loading peaks and terrain…", "Načítám vrcholy a terén…")
                                loadingTerrain -> kt("Loading terrain silhouette…", "Vykresluji obrys terénu…")
                                loadingPeaks -> kt("Looking up peak names…", "Načítám názvy vrcholů…")
                                summits == null -> kt("Could not load peaks from OSM.", "Nepodařilo se načíst vrcholy z OSM.")
                                terrain == null -> kt("Terrain unavailable. Visibility cannot be checked.", "Chybí terén pro ověření výhledu.")
                                !hasPose -> kt("Waiting for orientation sensor…", "Čekám na orientační snímač…")
                                else -> kt("No distinct peaks above the horizon here.", "Odtud nevystupují nad obzor žádné výrazné vrcholy.")
                            }
                            Text(note, style = MaterialTheme.typography.bodySmall)
                            if (anchor != null && (loadingPeaks || loadingTerrain)) {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = highlight, trackColor = Color(0xFF334756))
                            }
                            if (!access) TextButton({ permission.launch(Manifest.permission.CAMERA) },
                                colors = ButtonDefaults.textButtonColors(contentColor = highlight)) {
                                Icon(Icons.Filled.Videocam, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(kt("Enable camera", "Povolit kameru"))
                            } else if (anchor != null && !loadingPeaks && !loadingTerrain && (summits == null || terrain == null)) {
                                TextButton({ attempt++ }, colors = ButtonDefaults.textButtonColors(contentColor = highlight)) {
                                    Text(kt("Retry", "Zkusit znovu"))
                                }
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
    modifier: Modifier,
    ridge: List<HorizonSurvey.Ridge>,
    peaks: List<HorizonPeaks.Landmark>,
    lens: HorizonCameraView.Lens,
    selectedId: Long?,
    onPick: (HorizonPeaks.Landmark) -> Unit,
    cameraPose: () -> HorizonPeaks.Pose?,
) {
    val prominent = peaks
    val highlight = androidx.compose.ui.graphics.lerp(interfaceAccent, Color.White, .52f)
    val accent = interfaceAccent
    val onAccent = interfaceOnAccent
    val sheet = interfaceSheet
    val titleInk = primaryText
    val detailInk = secondaryText
    val titlePaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD } }
    val subPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    val chipFill = remember(sheet) { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sheet.copy(alpha = .96f).toArgb() } }
    val selectedFill = remember(accent) { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent.toArgb() } }
    val chipStroke = remember(accent) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = accent.copy(alpha = .5f).toArgb()
        }
    }
    val hitBoxes = remember { mutableListOf<Pair<Rect, HorizonPeaks.Landmark>>() }
    val latestOnPick by rememberUpdatedState(onPick)

    Canvas(
        modifier.pointerInput(Unit) {
            detectTapGestures { tap ->
                val hit = hitBoxes.firstOrNull { (r, _) -> r.inflate(10.dp.toPx()).contains(tap) }
                if (hit != null) latestOnPick(hit.second)
            }
        },
    ) {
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
        drawPath(path, highlight, style = Stroke(width = 2.dp.toPx()))

        hitBoxes.clear()
        val occupied = mutableListOf<Rect>()
        titlePaint.textSize = 12.5.sp.toPx()
        subPaint.textSize = 10.sp.toPx()
        chipStroke.strokeWidth = 1.dp.toPx()
        val padX = 8.dp.toPx()
        val chipH = 36.dp.toPx()
        for (peak in prominent) {
            val at = project(peak.bearing, peak.angle ?: 0.0) ?: continue
            if (at.x !in 0f..size.width || at.y !in 115.dp.toPx()..(size.height - 95.dp.toPx())) continue
            val label = peak.summit.name.take(24)
            val sub = listOfNotNull(
                peak.summit.elevation?.roundToInt()?.let { "$it m" },
                Fmt.distance(peak.meters),
            ).joinToString(" · ")
            val textW = maxOf(titlePaint.measureText(label), subPaint.measureText(sub))
            val boundsWidth = (textW + padX * 2).coerceAtMost(size.width - 2 * padX)
            val left = (at.x - boundsWidth / 2).coerceIn(padX, size.width - boundsWidth - padX)
            val box = (0..1).map { row ->
                val bottom = at.y - 14.dp.toPx() - row * (chipH + 6.dp.toPx())
                Rect(left, bottom - chipH, left + boundsWidth, bottom)
            }.firstOrNull { candidate ->
                candidate.top > 112.dp.toPx() && occupied.none { it.inflate(3.dp.toPx()).overlaps(candidate) }
            } ?: continue
            val isSel = peak.summit.id == selectedId
            drawLine(if (isSel) Color.White else highlight, at, Offset(at.x.coerceIn(box.left, box.right), box.bottom), 1.5.dp.toPx())
            drawCircle(if (isSel) Color.White else highlight, 3.5.dp.toPx(), at)
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val radius = 10.dp.toPx()
                native.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, if (isSel) selectedFill else chipFill)
                native.drawRoundRect(box.left, box.top, box.right, box.bottom, radius, radius, chipStroke)
                titlePaint.color = (if (isSel) onAccent else titleInk).toArgb()
                subPaint.color = (if (isSel) onAccent else detailInk).toArgb()
                native.drawText(label, box.left + padX, box.top + 15.dp.toPx(), titlePaint)
                native.drawText(sub, box.left + padX, box.top + 29.dp.toPx(), subPaint)
            }
            occupied += box
            hitBoxes += box to peak
            if (occupied.size >= 4) break
        }
    }
}
