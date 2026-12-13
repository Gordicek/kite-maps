package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import kotlin.math.*

/**
 * Deterministic, zero-AI Quick Outdoor & Trail Planner (Apple Maps / Mapy.cz style).
 * Lets the user pick a target km distance + nearby peaks, viewpoints or shelters, and
 * launches multi-alternative Valhalla hiking/cycling routing directly on the map.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickOutdoorPlannerSheet(
    model: AppModel,
    close: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val initialCycling = AppSettings.bikeTrails && !AppSettings.hikingTrails
    var cycling by remember { mutableStateOf(initialCycling) }
    var targetKm by remember { mutableFloatStateOf(if (initialCycling) 15f else 8f) }
    var loopTrip by remember { mutableStateOf(true) }
    val originPoint = remember {
        model.userLatLng ?: model.visibleCamera?.invoke()?.target?.kite() ?: LatLng(50.0755, 14.4378)
    }
    var landmarks by remember { mutableStateOf<List<Place>>(emptyList()) }
    var loadingLandmarks by remember { mutableStateOf(true) }
    var pickedPeak by remember { mutableStateOf<Place?>(null) }

    LaunchedEffect(originPoint, cycling) {
        loadingLandmarks = true
        val radius = if (cycling) 16_000.0 else 9_000.0
        landmarks = optionalData("Outdoor landmarks") {
            OutdoorData.outdoorLandmarks(originPoint, radius)
        }.orEmpty()
        loadingLandmarks = false
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = sheetState,
        containerColor = interfaceSheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                M3IconBadge(
                    icon = if (cycling) Icons.Filled.PedalBike else Icons.Filled.Hiking,
                    colorHex = if (cycling) 0xD81B60 else 0x2E7D32,
                    size = 42.dp,
                    iconSize = 21.dp,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        kt("Quick trail planner", "Rychlý plánovač výletu"),
                        fontSize = KType.title3,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                    Text(
                        kt("Pick distance or a nearby peak — instant trail routes", "Zvol vzdálenost nebo kopec v okolí — okamžité trasy"),
                        fontSize = KType.caption,
                        color = secondaryText,
                    )
                }
            }

            // Activity toggle: Hiking vs Cycling
            M3SegmentedPill(
                options = listOf(false, true),
                selected = cycling,
                label = { bike -> if (bike) kt("Cycling", "Kolo") else kt("Hiking", "Turistika") },
                onSelect = {
                    cycling = it
                    targetKm = if (it) 15f else 8f
                },
            )

            // Trip shape: Round-trip loop vs One-way to peak
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = loopTrip,
                    onClick = { loopTrip = true },
                    label = { Text(kt("Round-trip loop", "Okruh zpět")) },
                    leadingIcon = { Icon(Icons.Filled.Loop, null, Modifier.size(16.dp)) },
                    shape = CircleShape,
                )
                FilterChip(
                    selected = !loopTrip,
                    onClick = { loopTrip = false },
                    label = { Text(kt("One-way to peak", "Jednosměrná")) },
                    leadingIcon = { Icon(Icons.Filled.Terrain, null, Modifier.size(16.dp)) },
                    shape = CircleShape,
                )
            }

            // Quick distance chips + expressive slider
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = interfaceSurface,
                border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(kt("Target distance", "Cílová vzdálenost"), fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                        Spacer(Modifier.weight(1f))
                        Text("${targetKm.roundToInt()} km", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                    }
                    val presets = if (cycling) listOf(10, 15, 25, 35, 50) else listOf(3, 5, 8, 12, 18)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        presets.forEach { km ->
                            val selected = targetKm.roundToInt() == km
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    targetKm = km.toFloat()
                                },
                                label = { Text("$km km") },
                                shape = CircleShape,
                            )
                        }
                    }
                    M3ExpressiveSlider(
                        value = targetKm,
                        valueRange = if (cycling) 5f..60f else 2f..30f,
                        steps = if (cycling) 10 else 13,
                        onValueChange = { targetKm = it.roundToInt().toFloat() },
                    )
                }
            }

            // Nearby peaks, viewpoints, towers & shelters
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    kt("Nearby peaks, viewpoints & shelters", "Kopce, vyhlídky a přístřešky v okolí"),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryText,
                )
                if (loadingLandmarks) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (landmarks.isEmpty()) {
                    Text(
                        kt("No named peaks found nearby — we'll build a scenic trail loop from here.", "V okolí nejsou pojmenované vrcholy — naplánujeme okruh přímo odsud."),
                        fontSize = KType.caption,
                        color = secondaryText,
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        landmarks.take(14).forEach { spot ->
                            val selected = pickedPeak?.id == spot.id
                            val distText = spot.distanceMeters?.let { Fmt.distance(it) }.orEmpty()
                            Surface(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    pickedPeak = if (selected) null else spot
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else interfaceSurface,
                                border = BorderStroke(
                                    if (selected) 1.5.dp else 0.85.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                ),
                            ) {
                                Column(Modifier.widthIn(min = 128.dp, max = 186.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        spot.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(spot.category, distText.takeIf(String::isNotBlank)).joinToString(" · "),
                                        fontSize = 11.5.sp,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val mode = if (cycling) TravelMode.BIKE else TravelMode.WALK
                    val desiredMeters = targetKm * 1000.0
                    val targetSpot = pickedPeak ?: landmarks.minByOrNull { spot ->
                        val ideal = if (loopTrip) desiredMeters * 0.44 else desiredMeters
                        abs((spot.distanceMeters ?: 0.0) - ideal)
                    }
                    val midpoint = targetSpot ?: run {
                        // Fallback deterministic scenic turnaround point north-east at target radius
                        val radiusMeters = if (loopTrip) desiredMeters * 0.44 else desiredMeters
                        val dLat = (radiusMeters * cos(Math.toRadians(38.0))) / 111_320.0
                        val dLng = (radiusMeters * sin(Math.toRadians(38.0))) / (111_320.0 * cos(Math.toRadians(originPoint.lat)).coerceAtLeast(0.1))
                        Place(
                            id = "outdoor-turnaround-${targetKm.roundToInt()}",
                            name = kt("${targetKm.roundToInt()} km trail point", "Bod trasy ${targetKm.roundToInt()} km"),
                            location = LatLng(originPoint.lat + dLat, originPoint.lng + dLng),
                            source = "osm",
                            category = if (cycling) "Cycling" else "Hiking",
                        )
                    }
                    close()
                    if (loopTrip) {
                        val returnHome = Place(
                            id = "outdoor-loop-end",
                            name = kt("Loop finish", "Cíl okruhu"),
                            location = originPoint,
                            source = "osm",
                        )
                        model.openDirections(returnHome, mode = mode)
                        model.addStop(midpoint)
                    } else {
                        model.openDirections(midpoint, mode = mode)
                    }
                },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                Icon(if (cycling) Icons.Filled.PedalBike else Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (pickedPeak != null) kt("Plan route via ${pickedPeak!!.name}", "Naplánovat přes ${pickedPeak!!.name}")
                    else kt("Plan ${targetKm.roundToInt()} km trail", "Naplánovat trasu ${targetKm.roundToInt()} km"),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
