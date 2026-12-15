@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*

/**
 * Dedicated glossy Planning tab in the 4-tab bottom dock:
 * Quick Route Builder · AI Trip Planner · Active AI Trip · Saved Trips.
 */
@Composable
fun PlanningPage(model: AppModel) {
    val s = AppSettings
    val dark = LocalDark.current
    var tripPrompt by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(s.defaultMode) }
    var transitMode by remember { mutableStateOf(false) }
    val session = AssistantSettings.session
    val activeOuting = model.lastOutingPlan

    fun openPlanned(place: Place, forceTransit: Boolean = transitMode) {
        model.tab = AppTab.MAP
        model.openDirections(place, mode = selectedMode)
        if (forceTransit) model.showTransit()
    }

    val quickTripIdeas = remember {
        listOf(
            kt("3h walk: sights, coffee & view", "3h procházka: památky, káva a vyhlídka") to
                kt("3 hours walking nearby: sights, specialty coffee and a viewpoint", "3 hodiny pěšky v okolí: zajímavá místa, dobrá káva a pěkná vyhlídka"),
            kt("Afternoon road trip", "Odpolední výlet autem") to
                kt("4 hours driving trip: castle or nature landmark, scenic stop and lunch", "4 hodiny výlet autem: hrad nebo přírodní památka, pěkná zastávka a dobrý oběd"),
            kt("Nature & quiet cafe", "Příroda a klidná kavárna") to
                kt("3 hours in nature, parks, lookout tower and quiet cafe", "3 hodiny v přírodě, parky, rozhledna a klidná kavárna"),
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(interfaceGround)
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Glossy Header
        item("header") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(interfaceAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Route, null, tint = interfaceAccentText, modifier = Modifier.size(21.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        kt("Planning", "Plánování"),
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = primaryText,
                    )
                }
                if (session != null) {
                    Surface(
                        onClick = { model.voiceAssistantOpen = true },
                        shape = CircleShape,
                        color = interfaceAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, interfaceAccent.copy(alpha = 0.35f)),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(16.dp))
                            Text(kt("Voice AI", "Hlasová AI"), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                        }
                    }
                }
            }
        }

        item("czech-transit") {
            OutlinedButton({ model.obehyScreen = ObehyScreen.Search }, Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.DirectionsTransit, null, Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(kt("Czech public transport", "Česká veřejná doprava"))
            }
        }

        // Quick Route Planner Card
        item("quick-route") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .glossCard(RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Directions, null, tint = interfaceAccentText, modifier = Modifier.size(22.dp))
                    Text(
                        kt("Plan a route", "Naplánovat trasu"),
                        fontSize = KType.headline,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                }
                // Travel Mode Pills (Drive · Bike · Walk · Public Transport / MHD)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val modes = listOf(
                        Triple(TravelMode.DRIVE, Icons.Filled.DirectionsCar, kt("Drive", "Auto")),
                        Triple(TravelMode.BIKE, Icons.AutoMirrored.Filled.DirectionsBike, kt("Bike", "Kolo")),
                        Triple(TravelMode.WALK, Icons.AutoMirrored.Filled.DirectionsWalk, kt("Walk", "Pěšky")),
                    )
                    modes.forEach { (m, ic, lbl) ->
                        val on = !transitMode && selectedMode == m
                        Surface(
                            onClick = { transitMode = false; selectedMode = m },
                            shape = CircleShape,
                            color = if (on) interfaceAccent else interfaceGround,
                            border = BorderStroke(1.dp, if (on) interfaceAccent else secondaryText.copy(alpha = 0.18f)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Row(
                                Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(ic, null, Modifier.size(15.dp), tint = if (on) interfaceOnAccent else secondaryText)
                                Text(lbl, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = if (on) interfaceOnAccent else primaryText, maxLines = 1)
                            }
                        }
                    }
                    Surface(
                        onClick = { transitMode = true },
                        shape = CircleShape,
                        color = if (transitMode) interfaceAccent else interfaceGround,
                        border = BorderStroke(1.dp, if (transitMode) interfaceAccent else secondaryText.copy(alpha = 0.18f)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.DirectionsTransit, null, Modifier.size(15.dp), tint = if (transitMode) interfaceOnAccent else secondaryText)
                            Text(kt("Transit", "MHD"), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = if (transitMode) interfaceOnAccent else primaryText, maxLines = 1)
                        }
                    }
                }
                // Pick destination on map / search
                Surface(
                    onClick = {
                        model.tab = AppTab.MAP
                        model.requestSearchPrompt()
                    },
                    shape = RoundedCornerShape(18.dp),
                    color = interfaceGround,
                    border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            if (transitMode) Icons.Filled.DirectionsTransit else Icons.Filled.Search,
                            null,
                            tint = interfaceAccentText,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            if (transitMode) kt("Search destination by public transport…", "Vyhledat cíl pro spojení MHD…")
                            else kt("Search destination to plan…", "Vyhledat cíl trasy…"),
                            color = secondaryText,
                            fontSize = KType.subheadline,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = secondaryText, modifier = Modifier.size(18.dp))
                    }
                }
                // Quick shortcut destination pills
                val quickDestinations = buildList<Pair<String, Place>> {
                    s.home?.let { add(kt("Home", "Domů") to it) }
                    s.work?.let { add(kt("Work", "Práce") to it) }
                    s.placeShortcuts.take(4).forEach { add(it.name to it) }
                }
                if (quickDestinations.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        quickDestinations.forEach { (label, place) ->
                            Surface(
                                onClick = { openPlanned(place) },
                                shape = CircleShape,
                                color = interfaceGround,
                                border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        if (transitMode) Icons.Filled.DirectionsTransit else Icons.Filled.Place,
                                        null,
                                        Modifier.size(14.dp),
                                        tint = interfaceAccentText,
                                    )
                                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Public Transport (MHD) Card
        item("public-transport") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .glossCard(RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF7C3AED).copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.DirectionsTransit, null, tint = Color(0xFFA78BFA), modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            kt("Public transport", "Veřejná doprava (MHD)"),
                            fontSize = KType.headline,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                        )
                        Text(
                            kt("Live departures, stops and transit connections", "Živé odjezdy, zastávky a spoje MHD"),
                            fontSize = KType.caption,
                            color = secondaryText,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { model.openNearbyDepartures() },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = interfaceAccent, contentColor = interfaceOnAccent),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.DepartureBoard, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(kt("Nearby departures", "Odjezdy v okolí"), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    if (s.home != null) {
                        OutlinedButton(
                            onClick = { s.home?.let { openPlanned(it, forceTransit = true) } },
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.Home, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(kt("Home", "Domů"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
                if (s.favoriteStops.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        s.favoriteStops.forEach { stop ->
                            val stopIcon = when (TransitMapStop.vehicle(stop)) {
                                TransitLeg.Vehicle.TRAM -> Icons.Filled.Tram
                                TransitLeg.Vehicle.TRAIN -> Icons.Filled.Train
                                TransitLeg.Vehicle.METRO -> Icons.Filled.Subway
                                else -> Icons.Filled.DirectionsBus
                            }
                            Surface(
                                onClick = { model.tab = AppTab.MAP; model.openSaved(stop) },
                                shape = CircleShape,
                                color = interfaceGround,
                                border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(stopIcon, null, Modifier.size(14.dp), tint = interfaceAccentText)
                                    Text(stop.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Active AI Trip Card (if one exists)
        if (activeOuting != null) {
            item("active-ai-trip") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .glossCard(RoundedCornerShape(24.dp), accentBorder = true)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(interfaceAccent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = interfaceOnAccent, modifier = Modifier.size(20.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(kt("Active AI Trip", "Aktivní AI výlet"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = interfaceAccentText)
                            Text(activeOuting.draft.title, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${activeOuting.visits.size} ${kt("stops", "zastávek")} · ${Fmt.distance(activeOuting.distance)} · ${Fmt.duration(activeOuting.totalMinutes * 60.0)}",
                                fontSize = 12.sp,
                                color = secondaryText,
                            )
                        }
                        IconButton({ model.clearOutingPlan() }) {
                            Icon(Icons.Filled.Close, kt("Clear trip", "Smazat výlet"), tint = secondaryText)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { model.openSavedPlan(activeOuting.savedPlan(), fromOuting = true) },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.Map, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("Open on map", "Otevřít v mapě"), fontWeight = FontWeight.Bold)
                        }
                        if (session != null) {
                            FilledTonalButton(
                                onClick = { model.openOutingPlanner() },
                                modifier = Modifier.height(44.dp),
                                shape = CircleShape,
                            ) {
                                Icon(Icons.Filled.Edit, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(kt("Edit", "Upravit"), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // AI Trip Planner Studio Card
        item("ai-trip-planner") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .glossCard(RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(interfaceAccent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = interfaceAccentText, modifier = Modifier.size(19.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(kt("AI Trip Planner", "AI Plánovač výletů"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = primaryText)
                        Text(
                            kt("Describe your ideal outing and AI builds the full route", "Popiš vysněný výlet a AI sestaví celou trasu se zastávkami"),
                            fontSize = 12.sp,
                            color = secondaryText,
                        )
                    }
                }
                if (session == null) {
                    FilledTonalButton(
                        onClick = { model.tab = AppTab.SETTINGS },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape,
                    ) {
                        Text(kt("Set up AI key in Settings", "Nastavit AI klíč v Nastavení"), fontWeight = FontWeight.Bold)
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = interfaceGround,
                        border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(Modifier.weight(1f)) {
                                if (tripPrompt.isEmpty()) {
                                    Text(
                                        kt("e.g. 3 hours around Olomouc with coffee & castle", "např. 3 hodiny kolem Olomouce, káva a vyhlídka"),
                                        color = secondaryText,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = tripPrompt,
                                    onValueChange = { tripPrompt = it.take(300) },
                                    singleLine = true,
                                    textStyle = TextStyle(color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                                    cursorBrush = SolidColor(interfaceAccent),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = {
                                        if (tripPrompt.isNotBlank()) model.openOutingPlanner(tripPrompt, autoSubmit = true)
                                    }),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (tripPrompt.isNotBlank()) {
                                Box(
                                    Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(interfaceAccent)
                                        .clickable { model.openOutingPlanner(tripPrompt, autoSubmit = true) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = interfaceOnAccent, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        quickTripIdeas.forEach { (label, prompt) ->
                            Surface(
                                onClick = { model.openOutingPlanner(prompt, autoSubmit = true) },
                                shape = CircleShape,
                                color = interfaceGround,
                                border = BorderStroke(1.dp, secondaryText.copy(alpha = 0.16f)),
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(13.dp), tint = interfaceAccentText)
                                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = primaryText)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Saved Routes Section
        if (s.savedPlans.isNotEmpty()) {
            item("saved-routes-header") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        kt("Saved routes", "Uložené trasy"),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                    )
                    Text(
                        "${s.savedPlans.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = interfaceAccentText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(interfaceAccent.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            items(s.savedPlans, key = { it.id }) { plan ->
                SavedRouteGlossRow(plan = plan, dark = dark, onClick = { model.openSavedPlan(plan, returnTo = AppTab.PLANNING) })
            }
        }
    }
}

@Composable
internal fun SavedRouteGlossRow(
    plan: SavedPlan,
    dark: Boolean,
    onClick: () -> Unit,
    /** A held finger, for choosing several routes at once. */
    onLongClick: (() -> Unit)? = null,
) {
    val accent = interfaceAccent
    Row(
        Modifier
            .fillMaxWidth()
            .glossCard(RoundedCornerShape(20.dp))
            .then(if (onLongClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier.clickable(onClick = onClick))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(interfaceGround),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                when {
                    plan.transit -> Icons.Filled.DirectionsTransit
                    plan.mode == TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
                    plan.mode == TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
                    else -> Icons.Filled.DirectionsCar
                },
                null,
                tint = interfaceAccentText,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                plan.name.ifBlank { "${plan.points.firstOrNull()?.name ?: ""} → ${plan.points.lastOrNull()?.name ?: ""}" },
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                kt("${plan.points.size} points", "${plan.points.size} bodů") +
                    if (plan.transit) " · ${kt("Transit", "MHD")}" else "",
                fontSize = 12.sp,
                color = secondaryText,
                maxLines = 1,
            )
        }
        // Mini route sparkline preview matching Concept #2 mockup
        Box(
            Modifier
                .width(56.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (dark) Color(0xFF141820) else Color(0xFFECE9E3))
                .padding(5.dp),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val p = Path().apply {
                    moveTo(w * 0.1f, h * 0.78f)
                    cubicTo(w * 0.35f, h * 0.85f, w * 0.55f, h * 0.18f, w * 0.9f, h * 0.25f)
                }
                drawPath(p, accent, style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(Color(0xFF38BDF8), radius = 3.2f, center = Offset(w * 0.1f, h * 0.78f))
                drawCircle(accent, radius = 3.2f, center = Offset(w * 0.9f, h * 0.25f))
            }
        }
    }
}
