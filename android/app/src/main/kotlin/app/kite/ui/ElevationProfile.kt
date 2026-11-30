package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.kite.*
import app.kite.core.Geo
import app.kite.core.Route
import app.kite.core.Valhalla
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun RouteProfileOverlay(model: AppModel, route: Route) {
    BackHandler(onBack = model::closeProfile)
    LaunchedEffect(route.id) { model.routeProfiles.load(route) }
    val entry = model.routeProfiles[route]
    val cumulative = remember(route.id) { Geo.cumulative(route.polyline) }
    val distance = cumulative.lastOrNull() ?: 0.0
    var surfaceTab by remember(route.id) { mutableStateOf(false) }
    var expanded by remember(route.id) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        val height by animateDpAsState(maxHeight * if (expanded) 0.87f else 0.55f, label = "Profile height")
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height)
            .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(interfaceSheet)
            .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(interfaceHighlight), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Terrain, null, tint = interfaceOnHighlight)
                }
                Column(Modifier.weight(1f)) {
                    Text(localizeLabel("Route profile"), color = primaryText, fontSize = KType.headline, fontWeight = FontWeight.Bold)
                    if (distance > 0) Text(Fmt.distance(distance), color = secondaryText, fontSize = KType.caption)
                }
                CircleIconButton(if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                    description = if (expanded) "Show more map" else "Expand profile", onClick = { expanded = !expanded })
                CircleIconButton(Icons.Filled.Close, description = "Close profile", onClick = model::closeProfile)
            }
            Segmented(listOf(false, true), surfaceTab, { if (it) kt("Surface", "Povrch") else kt("Elevation", "Výška") }) { surfaceTab = it }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (surfaceTab) {
                    val sections = entry?.surfaces
                    when {
                        sections == null -> CircularProgressIndicator(Modifier.size(24.dp))
                        sections.isEmpty() -> Text(localizeLabel("Surface data unavailable."), color = secondaryText)
                        else -> SurfaceChart(sections, route, model, distance)
                    }
                    Text("OpenStreetMap via Valhalla", color = secondaryText, fontSize = KType.caption)
                } else {
                    val elevation = entry?.elevation
                    when {
                        elevation != null && distance > 0 -> ElevationChart(elevation, distance, route.durationSeconds,
                            entry.surfaces.orEmpty(), entry.pathTypes) { fraction ->
                            model.scrubProfile(Geo.point(route.polyline, distance * fraction, cumulative))
                        }
                        entry?.elevationDone == true -> Text(localizeLabel("Elevation data unavailable."), color = secondaryText)
                        else -> CircularProgressIndicator(Modifier.size(24.dp))
                    }
                }
                if (entry != null && !entry.fullSurface && distance > PREFETCH_SURFACE_METERS) {
                    TextButton({ model.routeProfiles.load(route, entireSurface = true) }, enabled = !entry.loadingSurface) {
                        Text(if (entry.loadingSurface) kt("Loading surface…", "Načítám povrch…")
                            else kt("Load surface for the whole route", "Načíst povrch celé trasy"))
                    }
                }
            }
        }
    }
}

@Composable
private fun ElevationChart(
    data: ElevationProfile.Result, distance: Double, duration: Double,
    surfaces: List<Valhalla.PathSection>, pathTypes: List<Valhalla.PathSection>,
    scrub: (Float) -> Unit,
) {
    val ink = interfaceAccentText
    val grid = secondaryText.copy(alpha = 0.18f)
    val ground = interfaceGround
    val callback by rememberUpdatedState(scrub)
    var selected by remember(data) { mutableStateOf<Float?>(null) }
    var start by remember(data) { mutableFloatStateOf(0f) }
    var width by remember(data) { mutableFloatStateOf(1f) }
    val rawSpan = (data.max - data.min).coerceAtLeast(18.0)
    val gridStep = listOf(5, 10, 20, 25, 50, 100, 200, 300, 500, 1000, 2000, 4000)
        .firstOrNull { it * 3 >= rawSpan } ?: 8000
    val low = floor(data.min / gridStep) * gridStep
    val high = (ceil(data.max / gridStep) * gridStep).coerceAtLeast(low + gridStep * 3)
    val span = high - low
    val visibleEnd = start + width
    val current = selected
    val sample = current?.let(data::height)
    val tintUnknown = secondaryText.copy(alpha = 0.13f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProfileMetric(kt("Ascent", "Stoupání"), "+${data.ascent.roundToInt()} m", Modifier.weight(1f))
        ProfileMetric(kt("Descent", "Klesání"), "−${data.descent.roundToInt()} m", Modifier.weight(1f))
        ProfileMetric(kt("Range", "Rozsah"), "${data.min.roundToInt()}–${data.max.roundToInt()} m", Modifier.weight(1.3f))
    }

    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ground).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.height(154.dp).padding(top = 2.dp, bottom = 10.dp), verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End) {
            for (i in 0..3) Text("${(high - span * i / 3).roundToInt()} m", color = secondaryText, fontSize = KType.caption2)
        }
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(154.dp).pointerInput(data) {
                fun pick(x: Float) {
                    val point = (start + width * (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                    selected = point
                    callback(point)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var scrubbing = false
                    var pinching = false
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (event.changes.any { it.isConsumed }) break
                        val fingerCount = event.changes.count { it.pressed }
                        if (fingerCount >= 2) {
                            pinching = true
                            val centroid = event.calculateCentroid()
                            if (centroid.x.isFinite()) {
                                val pixels = size.width.coerceAtLeast(1)
                                val anchor = (centroid.x / pixels).coerceIn(0f, 1f)
                                val factor = event.calculateZoom()
                                if (factor.isFinite() && factor > 0f) {
                                    val nextWidth = (width / factor).coerceIn(0.10f, 1f)
                                    val shift = event.calculatePan().x / pixels * nextWidth
                                    start = (start + (width - nextWidth) * anchor - shift).coerceIn(0f, 1f - nextWidth)
                                    width = nextWidth
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } else if (!pinching) {
                            val delta = change.position - down.position
                            if (!scrubbing && abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) break
                            if (!change.pressed || scrubbing || abs(delta.x) > viewConfiguration.touchSlop) {
                                scrubbing = true
                                change.consume()
                                pick(change.position.x)
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }) {
                val plotHeight = size.height - 12.dp.toPx()
                fun y(height: Double) = plotHeight * (1f - ((height - low) / span).toFloat())
                for (i in 0..3) {
                    val at = plotHeight * i / 3
                    drawLine(grid, Offset(0f, at), Offset(size.width, at))
                }
                val line = Path().apply {
                    moveTo(0f, y(data.height(start)))
                    data.heights.forEachIndexed { index, height ->
                        val fraction = index.toFloat() / data.heights.lastIndex
                        if (fraction > start && fraction < visibleEnd)
                            lineTo(size.width * (fraction - start) / width, y(height))
                    }
                    lineTo(size.width, y(data.height(visibleEnd)))
                }
                val area = Path().apply {
                    addPath(line)
                    lineTo(size.width, plotHeight)
                    lineTo(0f, plotHeight)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.26f), ink.copy(alpha = 0.02f)), endY = plotHeight))
                drawPath(line, ink, style = Stroke(width = 2.dp.toPx()))
                val bandY = plotHeight + 4.dp.toPx()
                drawRect(tintUnknown, Offset(0f, bandY), Size(size.width, size.height - bandY))
                for (section in surfaces) {
                    val left = (section.from / distance).toFloat().coerceIn(start, visibleEnd)
                    val right = (section.to / distance).toFloat().coerceIn(start, visibleEnd)
                    if (right <= left) continue
                    drawRect(profileSurfaceColor(section.surface, ink, tintUnknown), Offset(size.width * (left - start) / width, bandY),
                        Size(size.width * (right - left) / width, size.height - bandY))
                }
                if (current != null && sample != null && current in start..visibleEnd) {
                    val x = size.width * (current - start) / width
                    drawLine(ink, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawCircle(ground, 5.dp.toPx(), Offset(x, y(sample)))
                    drawCircle(ink, 3.dp.toPx(), Offset(x, y(sample)))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (fraction in listOf(start, start + width / 2f, visibleEnd)) {
                    Text(Fmt.distance(distance * fraction), color = secondaryText, fontSize = KType.caption2)
                }
            }
        }
    }
    if (sample != null && current != null) {
        val along = distance * current
        val surface = surfaces.firstOrNull { along in it.from..it.to }?.surface
        val type = pathTypes.firstOrNull { along in it.from..it.to }
        val grade = data.grade(current, distance)
        Surface(color = interfaceChip, shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("${Fmt.distance(along)} · ${sample.roundToInt()} m · ${if (grade > 0) "+" else ""}$grade %",
                    color = primaryText, fontWeight = FontWeight.Bold, fontSize = KType.subheadline)
                val details = listOfNotNull("~${Fmt.duration(duration * current)}", surface?.let(::profileSurfaceLabel), type?.let(::pathTypeLabel))
                Text(details.joinToString(" · "), color = secondaryText, fontSize = KType.caption)
            }
        }
    }

    if (width < 0.99f) TextButton({ start = 0f; width = 1f }) { Text(kt("Reset chart zoom", "Celý graf")) }
    Text(kt("Drag to inspect · Pinch to zoom", "Tažením vyber bod · Dvěma prsty přibliž graf"), color = secondaryText, fontSize = KType.caption2)
    Text("Mapzen · AWS Open Data", color = secondaryText, fontSize = KType.caption2)
}

@Composable
private fun ProfileMetric(label: String, value: String, modifier: Modifier) {
    Surface(modifier, color = interfaceGround, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(9.dp)) {
            Text(label, color = secondaryText, fontSize = KType.caption2)
            Text(value, color = primaryText, fontSize = KType.subheadline, fontWeight = FontWeight.Bold)
        }
    }
}

private fun pathTypeLabel(section: Valhalla.PathSection): String? {
    return when (section.type) {
        "footway", "pedestrian" -> kt("Footpath", "Pěší cesta")
        "cycleway" -> kt("Cycleway", "Cyklostezka")
        "path" -> kt("Trail", "Stezka")
        "steps" -> kt("Steps", "Schody")
        "track" -> kt("Track", "Polní nebo lesní cesta")
        else -> when (section.roadClass) {
            "motorway" -> kt("Motorway", "Dálnice")
            "trunk" -> kt("Trunk road", "Hlavní tah")
            "primary" -> kt("Primary road", "Silnice I. třídy")
            "secondary" -> kt("Secondary road", "Silnice II. třídy")
            "tertiary" -> kt("Tertiary road", "Silnice III. třídy")
            "residential", "living_street" -> kt("Local street", "Místní komunikace")
            "service", "unclassified" -> kt("Local road", "Místní cesta")
            else -> null
        }
    }
}

private fun profileSurfaceLabel(surface: String) = when (surface) {
    "Smooth pavement" -> kt(surface, "Hladký zpevněný povrch")
    "Pavement" -> kt(surface, "Zpevněný povrch")
    "Rough pavement" -> kt(surface, "Hrubý zpevněný povrch")
    "Gravel and compacted" -> kt(surface, "Štěrk nebo udusaný povrch")
    "Natural surface" -> kt(surface, "Přírodní povrch")
    else -> surface
}

private fun profileSurfaceColor(surface: String?, accent: Color, unknown: Color) = when (surface) {
    "Smooth pavement" -> accent
    "Pavement" -> Color(0xFF388DA3)
    "Rough pavement" -> Color(0xFF7360B0)
    "Gravel and compacted" -> Color(0xFFC17A33)
    "Natural surface" -> Vela.open
    else -> unknown
}

@Composable
private fun SurfaceChart(sections: List<Valhalla.PathSection>, route: Route, model: AppModel, total: Double) {
    if (total <= 0.0) return
    val accent = interfaceAccentText
    val unknown = secondaryText.copy(alpha = 0.22f)
    val selected = model.pathSectionHighlight?.takeIf { it.first == route.id }?.second
    Canvas(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(8.dp))
        .pointerInput(sections, total) {
            detectTapGestures { point ->
                val at = point.x / size.width.coerceAtLeast(1) * total
                sections.firstOrNull { at >= it.from && at <= it.to }?.let { model.framePathSection(route, it) }
            }
        }) {
        drawRect(unknown)
        for (section in sections) {
            val start = (section.from / total).toFloat() * size.width
            val width = ((section.to - section.from) / total).toFloat() * size.width
            drawRect(if (section == selected) Color(0xFFE56C16) else profileSurfaceColor(section.surface, accent, unknown),
                topLeft = Offset(start, 0f), size = Size(width, size.height))
        }
    }
    for (section in sections) {
        Row(Modifier.fillMaxWidth().tap { model.framePathSection(route, section) }.padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(4.dp)).background(profileSurfaceColor(section.surface, accent, unknown)))
            Text(profileSurfaceLabel(section.surface.orEmpty()), Modifier.weight(1f), color = primaryText, fontSize = KType.subheadline)
            Text("${Fmt.distance(section.from)} – ${Fmt.distance(section.to)}", color = secondaryText, fontSize = KType.caption)
        }
    }
}
