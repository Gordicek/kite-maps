@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBike
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kite.*
import app.kite.core.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Returns [SheetDetent.PEEK] when Back should collapse an expanded planned trip to the map, or null to close the sheet. */
internal fun outingSheetBackTarget(detent: SheetDetent, hasPlan: Boolean): SheetDetent? =
    if (hasPlan && detent != SheetDetent.PEEK) SheetDetent.PEEK else null

@Composable
internal fun AssistantOutingSheet(
    model: AppModel,
    session: AssistantSession,
    modifier: Modifier = Modifier,
) {
    val hasInitialPlan = model.outingInitialPrompt.isBlank() && model.lastOutingPlan != null
    var detent by remember { mutableStateOf(if (hasInitialPlan) SheetDetent.HALF else SheetDetent.FULL) }
    var modeSwitchRequest by remember { mutableStateOf<Pair<TravelMode, Boolean>?>(null) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isPeek = detent == SheetDetent.PEEK
    var dragFraction by remember { mutableFloatStateOf(if (isPeek) 0f else 1f) }
    val revealing = !isPeek || dragFraction > 0.02f
    val animatedAlpha by animateFloatAsState(
        targetValue = if (isPeek) 0f else 1f,
        animationSpec = tween(140),
        label = "outing-content-alpha",
    )
    val contentAlpha = maxOf(animatedAlpha, dragFraction).coerceIn(0f, 1f)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val height = maxHeight
        Box(Modifier.align(Alignment.BottomCenter)) {
            BottomSheet(
                detent = detent,
                onDetent = { detent = it },
                containerHeight = height,
                peekHeight = 136.dp + navBottom,
                topClearance = statusTop + 16.dp,
                opaque = true,
                allowPeek = true,
                halfFraction = 0.54f,
                fullFraction = 0.94f,
                edgeToEdge = true,
                onDismiss = { model.closeOutingPlanner() },
                dismissOnDragFromExpanded = false,
                onDragFraction = { dragFraction = it },
                header = {
                    if (isPeek && dragFraction < 0.35f) {
                        val active = model.lastOutingPlan
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .graphicsLayer { alpha = (1f - dragFraction * 3f).coerceIn(0f, 1f) }
                                .padding(start = 14.dp, end = 12.dp, top = 2.dp, bottom = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { detent = SheetDetent.HALF },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier.size(34.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp), tint = interfaceAccentText)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        active?.draft?.title ?: kt("AI Trip Planner", "AI Plánovač výletů"),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (active != null) {
                                            "${active.visits.size} " + kt("stops", "zast.") +
                                                " · ${Fmt.duration(active.totalMinutes * 60.0)} · ${Fmt.distance(active.distance)}"
                                        } else kt("Tap to plan a trip", "Klepnutím naplánuješ výlet"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (active != null) {
                                    Button(
                                        onClick = { model.startOutingNavigation(active) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp),
                                    ) {
                                        Icon(Icons.Filled.Navigation, null, Modifier.size(14.dp))
                                        Spacer(Modifier.width(5.dp))
                                        Text(kt("Go", "Navigovat"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            if (active != null) {
                                OutingModeSwitcherBar(
                                    mode = active.draft.request.mode,
                                    transit = active.draft.transitMode,
                                    compact = true,
                                    enabled = true,
                                    onSelect = { m, tr -> modeSwitchRequest = m to tr },
                                )
                            }
                        }
                    }
                },
                content = {
                    // Keep AssistantOutingScreen mounted even at PEEK so swiping down to inspect the live map
                    // NEVER destroys the planned trip state or cancels an in-flight AI generation, while
                    // revealing smoothly the instant the user starts dragging upward from PEEK.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .graphicsLayer { alpha = contentAlpha }
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                if (!revealing) layout(placeable.width, 0) {}
                                else layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                            },
                    ) {
                        AssistantOutingScreen(
                            model = model,
                            session = session,
                            initial = model.outingInitialPrompt,
                            autoSubmit = model.outingAutoSubmit,
                            externalModeSwitch = modeSwitchRequest,
                            onExternalModeSwitchHandled = { modeSwitchRequest = null },
                            onBack = { model.closeOutingPlanner() },
                            onMap = { plan ->
                                model.openSavedPlan(plan, fromOuting = true)
                                model.closeOutingPlanner()
                            },
                            onPlanReady = { if (detent == SheetDetent.FULL) detent = SheetDetent.HALF },
                            onCollapseToMap = { detent = SheetDetent.PEEK },
                            onSystemBack = { hasPlan ->
                                val next = outingSheetBackTarget(detent, hasPlan)
                                if (next != null) detent = next else model.closeOutingPlanner()
                            },
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun AssistantOutingScreen(
    model: AppModel,
    session: AssistantSession,
    initial: String,
    onBack: () -> Unit,
    onMap: (SavedPlan) -> Unit,
    autoSubmit: Boolean = false,
    externalModeSwitch: Pair<TravelMode, Boolean>? = null,
    onExternalModeSwitchHandled: () -> Unit = {},
    onPlanReady: () -> Unit = {},
    onCollapseToMap: (() -> Unit)? = null,
    onSystemBack: (Boolean) -> Unit = { onBack() },
) {
    var request by remember { mutableStateOf(initial) }
    var followUp by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf<OutingPlanner.Measured?>(if (initial.isBlank()) model.lastOutingPlan else null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Přehled & AI, 1 = Zastávky, 2 = Upravit
    var inspectedStop by remember { mutableStateOf<Pair<Place, Int?>?>(null) } // Place + optional visit index
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val locale = AppSettings.language.locale
    val calculator = remember { OutingPlanner.Calculator() }

    fun fail(e: Exception): String = when ((e as? OutingPlanner.Unavailable)?.problem) {
        OutingPlanner.Problem.ORIGIN -> kt("I couldn't find the starting area. Try a town or an exact address.", "Výchozí oblast se nepodařilo najít. Zkus název města nebo přesnou adresu.")
        OutingPlanner.Problem.DESTINATION -> kt("I couldn't find the requested destination.", "Cíl výletu se nepodařilo najít.")
        OutingPlanner.Problem.NO_PLACES -> kt("No suitable places found. Try a wider area or a different activity.", "V oblasti jsem nenašel vhodná místa. Zkus širší oblast nebo jinou aktivitu.")
        OutingPlanner.Problem.NO_ROUTE -> kt("Kite couldn't route between these stops with the selected mode.", "Kite mezi zastávkami nenašel trasu pro zadaný způsob dopravy.")
        null -> assistantError(e)
    }

    fun measure(draft: OutingPlanner.Draft, initialMeasure: Boolean = false) {
        if (status != null || (draft.visits.isEmpty() && draft.finish == null)) return
        status = if (draft.transitMode) {
            kt("Finding public transport connections…", "Hledám spoje MHD mezi zastávkami…")
        } else {
            kt("Calculating travel times…", "Počítám časy přesunů…")
        }
        error = null
        scope.launch {
            try {
                val measured = calculator.measure(draft)
                plan = measured
                model.openOutingOnMap(measured)
                saved = false
                if (initialMeasure) {
                    selectedTab = 0
                    onPlanReady()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = fail(e)
                if (initialMeasure) plan = null
            } finally {
                status = null
            }
        }
    }

    fun switchMode(mode: TravelMode, transit: Boolean) {
        val current = plan?.draft ?: return
        if (current.transitMode == transit && (transit || current.request.mode == mode)) return
        measure(current.copy(request = current.request.copy(mode = mode), transitMode = transit))
    }

    LaunchedEffect(externalModeSwitch) {
        val req = externalModeSwitch ?: return@LaunchedEffect
        onExternalModeSwitchHandled()
        switchMode(req.first, req.second)
    }

    fun startFromVisit(visitIndex: Int) {
        val current = plan?.draft ?: return
        val updated = current.startFromStop(visitIndex, LocalDateTime.now())
        if (updated == null) {
            error = kt(
                "You are already at the final stop of this itinerary!",
                "Jsi už na poslední zastávce tohoto výletu!",
            )
            return
        }
        inspectedStop = null
        measure(updated)
    }

    fun submit(words: String) {
        if (words.isBlank() || status != null) return
        request = words
        keyboard?.hide()
        focus.clearFocus()
        error = null
        saved = false
        plan = null
        status = kt("Finding places & building route…", "Hledám nejlepší místa a sestavuji trasu…")
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        scope.launch {
            try {
                val draft = session.run { profile ->
                    OutingPlanner.find(
                        profile, words, model.viewport.first, model.userLatLng, source,
                        locale.toLanguageTag(), LocalDateTime.now(),
                    )
                }
                status = null
                measure(draft, initialMeasure = true)
            } catch (e: CancellationException) {
                status = null
                throw e
            } catch (e: Exception) {
                status = null
                error = fail(e)
            }
        }
    }

    LaunchedEffect(autoSubmit, initial) {
        if (autoSubmit && initial.isNotBlank() && plan == null && status == null) {
            model.outingAutoSubmit = false
            submit(initial)
        }
    }

    fun submitRefine(instruction: String) {
        val current = plan?.draft ?: return
        val trimmed = instruction.trim()
        if (trimmed.isEmpty() || status != null) return
        keyboard?.hide()
        focus.clearFocus()
        error = null
        status = kt("Updating itinerary with AI…", "Upravuji výlet pomocí AI…")
        val source = if (AppSettings.noGoogle) SearchSource.OSM else AppSettings.searchSource
        scope.launch {
            try {
                val updated = session.run { profile ->
                    OutingPlanner.refine(profile, current, trimmed, source, locale.toLanguageTag())
                }
                followUp = ""
                status = null
                measure(updated, initialMeasure = false)
                selectedTab = 0
            } catch (e: CancellationException) {
                status = null
                throw e
            } catch (e: Exception) {
                status = null
                error = fail(e)
            }
        }
    }

    val quickPresets = remember(locale) {
        listOf(
            kt("Half-day trip near me", "Půldenní výlet kolem mě") to kt("3 hours walking nearby: sights, good coffee and a nice viewpoint", "3 hodiny pěšky v okolí: zajímavá místa, dobrá káva a pěkná vyhlídka"),
            kt("Coffee + viewpoint + food", "Káva + vyhlídka + jídlo") to kt("Afternoon walk with specialty coffee, a viewpoint, and a great restaurant", "Odpolední procházka: výběrová káva, vyhlídka a dobrá restaurace"),
            kt("Afternoon road trip", "Odpolední výlet autem") to kt("4 hours driving trip: castle or nature landmark, scenic stop and good lunch", "4 hodiny výlet autem: hrad nebo přírodní památka, pěkná zastávka a dobrý oběd"),
            kt("Nature & quiet walk", "Příroda a klid") to kt("3 hours walking in nature, parks, lookout and quiet cafe", "3 hodiny pěšky v přírodě, parky, rozhledna a klidná kavárna"),
        )
    }

    val quickRefines = remember(locale) {
        listOf(
            kt("Shorten by 1 hour", "Zkrátit o hodinu"),
            kt("Add a good lunch spot", "Přidat dobrý oběd"),
            kt("Add a coffee stop", "Přidat kavárnu cestou"),
            kt("More nature & views", "Víc přírody a vyhlídek"),
            kt("Make it a round trip", "Udělat okruh zpět na start"),
        )
    }

    BackHandler {
        if (inspectedStop != null) inspectedStop = null
        else onSystemBack(plan != null)
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        // Header
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, kt("Back", "Zpět")) }
            Column(Modifier.weight(1f)) {
                Text(
                    kt("AI Trip Planner", "AI Plánovač výletů"),
                    style = MaterialTheme.typography.titleLarge,
                    color = primaryText,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (plan != null) {
                    Text(
                        plan!!.draft.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = interfaceAccentText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (plan != null) {
                IconButton(
                    onClick = {
                        plan = null
                        model.clearOutingPlan()
                        error = null
                        saved = false
                        selectedTab = 0
                    },
                    enabled = status == null,
                ) {
                    Icon(Icons.Filled.Refresh, kt("New trip", "Nový výlet"), tint = secondaryText)
                }
            }
        }

        val result = plan
        if (result != null) {
            // Instant Travel Mode Switcher right below header (Walk · Drive · MHD — live map redraw!)
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                OutingModeSwitcherBar(
                    mode = result.draft.request.mode,
                    transit = result.draft.transitMode,
                    compact = false,
                    enabled = status == null,
                    onSelect = ::switchMode,
                )
            }
            // Clean M3 Segmented Tab Bar separating Overview & AI / Stops / Refine
            val tabs = listOf(
                kt("Overview & AI", "Přehled & AI"),
                kt("Stops (${result.visits.size})", "Zastávky (${result.visits.size})"),
                kt("Refine", "Upravit"),
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                tabs.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedTab == idx,
                        onClick = { selectedTab = idx },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                        icon = {},
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold) },
                    )
                }
            }
        }

        // Scrollable Body
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(if (result == null) Modifier.navigationBarsPadding() else Modifier),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
        ) {
            if (status != null) {
                item("loading") {
                    Surface(color = interfaceAccent.copy(alpha = 0.10f), shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp), tint = interfaceAccentText)
                                Text(status.orEmpty(), color = primaryText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            error?.let { err ->
                item("error") {
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                        Text(err, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.fillMaxWidth().padding(14.dp))
                    }
                }
            }

            if (result == null) {
                // Effortless Trip Creation Screen
                item("hero") {
                    Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape).background(interfaceAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(20.dp), tint = interfaceAccentText)
                                }
                                Column {
                                    Text(
                                        kt("Effortless day trip", "Výlet bez přemýšlení"),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryText,
                                    )
                                    Text(
                                        kt("Tap a quick idea or describe your vibe — AI handles stops, route & tips.", "Klepni na rychlý nápad nebo napiš přání — AI vybere místa, trasu i tipy."),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = secondaryText,
                                    )
                                }
                            }
                            AssistantInput(
                                request,
                                { request = it },
                                kt("Where, how long & what vibe?", "Kam, na jak dlouho a co tě láká?"),
                                submit = ::submit,
                                voiceFailure = { error = kt("Voice input is unavailable.", "Hlasové zadávání není dostupné.") },
                            )
                            Button(
                                onClick = { submit(request) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                enabled = request.isNotBlank() && status == null,
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(kt("Plan my trip", "Naplánovat výlet"), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                item("presets") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            kt("One-tap ideas", "Rychlé nápady na jedno klepnutí"),
                            style = MaterialTheme.typography.labelLarge,
                            color = secondaryText,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickPresets.forEach { (label, prompt) ->
                                ElevatedAssistChip(
                                    onClick = { submit(prompt) },
                                    enabled = status == null,
                                    leadingIcon = { Icon(Icons.Filled.Route, null, Modifier.size(16.dp), tint = interfaceAccentText) },
                                    label = { Text(label, fontWeight = FontWeight.SemiBold) },
                                )
                            }
                        }
                    }
                }
            } else {
                val draft = result.draft
                val date = draft.request.departure.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
                val startClock = AssistantOuting.clock(draft.request.departure)
                val endClock = AssistantOuting.clock(result.finishAt)
                val modeIcon = when {
                    draft.transitMode -> Icons.Filled.DirectionsTransit
                    draft.request.mode == TravelMode.WALK -> Icons.Filled.DirectionsWalk
                    draft.request.mode == TravelMode.BIKE -> Icons.Filled.DirectionsBike
                    else -> Icons.Filled.DirectionsCar
                }
                val modeLabel = when {
                    draft.transitMode -> kt("Public transport", "MHD")
                    draft.request.mode == TravelMode.WALK -> kt("Walking", "Pěšky")
                    draft.request.mode == TravelMode.BIKE -> kt("Cycling", "Na kole")
                    else -> kt("Driving", "Autem")
                }

                when (selectedTab) {
                    0 -> {
                        // TAB 0: OVERVIEW & AI GUIDE
                        item("summary") {
                            Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(draft.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = primaryText)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutingStatPill(modeIcon, modeLabel)
                                        OutingStatPill(Icons.Filled.Schedule, "$startClock–$endClock (${Fmt.duration(result.totalMinutes * 60.0)})")
                                        OutingStatPill(Icons.Filled.Route, Fmt.distance(result.distance))
                                    }
                                    Text(
                                        "$date · ${kt("Start", "Start")}: ${draft.start.name}" +
                                            (draft.finish?.let { " → ${kt("Finish", "Cíl")}: ${it.name}" }.orEmpty()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = secondaryText,
                                    )
                                    if (result.totalMinutes > draft.request.budgetMinutes) {
                                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(10.dp)) {
                                            Text(
                                                kt("Exceeds your time budget by ${result.totalMinutes - draft.request.budgetMinutes} min.", "Výlet přesahuje zadaný čas o ${result.totalMinutes - draft.request.budgetMinutes} min."),
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                    if (draft.transitMode) {
                                        val lines = result.combinedTransitTrip?.rides.orEmpty().map { it.line }.filter(String::isNotBlank).distinct()
                                        if (lines.isNotEmpty()) {
                                            Text(
                                                kt("Transit lines used: ${lines.joinToString(", ")}", "Linky MHD na trase: ${lines.joinToString(", ")}"),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = interfaceAccentText,
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Button(
                                            onClick = { model.startOutingNavigation(result) },
                                            modifier = Modifier.weight(1f).height(44.dp),
                                            enabled = status == null,
                                            shape = RoundedCornerShape(14.dp),
                                        ) {
                                            Icon(modeIcon, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(7.dp))
                                            Text(
                                                when {
                                                    draft.transitMode -> kt("Start MHD nav", "Spustit MHD navigaci")
                                                    draft.request.mode == TravelMode.DRIVE -> kt("Drive now", "Navigovat autem")
                                                    draft.request.mode == TravelMode.BIKE -> kt("Ride now", "Navigovat na kole")
                                                    else -> kt("Walk now", "Navigovat pěšky")
                                                },
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                            )
                                        }
                                        if (onCollapseToMap != null) {
                                            FilledTonalButton(
                                                onClick = onCollapseToMap,
                                                modifier = Modifier.height(44.dp),
                                                shape = RoundedCornerShape(14.dp),
                                            ) {
                                                Icon(Icons.Filled.Map, null, Modifier.size(17.dp))
                                                Spacer(Modifier.width(5.dp))
                                                Text(kt("Map", "Mapa"), fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (draft.intro.isNotBlank() || draft.tips.isNotEmpty()) {
                            item("ai-guide") {
                                Surface(
                                    color = interfaceAccent.copy(alpha = 0.10f),
                                    shape = MaterialTheme.shapes.extraLarge,
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(20.dp), tint = interfaceAccentText)
                                            Text(
                                                kt("AI Local Guide", "Komentář AI průvodce"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = interfaceAccentText,
                                            )
                                        }
                                        if (draft.intro.isNotBlank()) {
                                            Text(
                                                draft.intro,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = primaryText,
                                                lineHeight = 21.sp,
                                            )
                                        }
                                        if (draft.tips.isNotEmpty()) {
                                            HorizontalDivider(color = interfaceAccent.copy(alpha = 0.18f))
                                            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                                Text(
                                                    kt("Insider tips", "Praktické tipy"),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = primaryText,
                                                )
                                                draft.tips.forEach { tip ->
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                                                        Icon(Icons.Filled.Lightbulb, null, Modifier.size(16.dp).padding(top = 2.dp), tint = interfaceAccentText)
                                                        Text(tip, style = MaterialTheme.typography.bodySmall, color = primaryText)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Compact interactive itinerary preview on Overview tab — tap any stop for full Place Detail!
                        item("mini-stops") {
                            Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                kt("Stops at a glance", "Přehled zastávek"),
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = primaryText,
                                            )
                                            Text(
                                                kt("Tap any stop for photos, hours & details", "Klepni na zastávku pro fotky, otevírací dobu a detail"),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = secondaryText,
                                            )
                                        }
                                        TextButton({ selectedTab = 1 }) {
                                            Text(kt("Edit", "Upravit"))
                                        }
                                    }
                                    result.visits.forEachIndexed { idx, visit ->
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { inspectedStop = visit.candidate.place to idx }
                                                .padding(vertical = 5.dp, horizontal = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                Modifier.size(28.dp).clip(CircleShape).background(interfaceAccent),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text("${idx + 1}", color = interfaceOnAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(visit.candidate.place.name, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val meta = listOfNotNull(
                                                    visit.candidate.place.rating?.let { "★ ${String.format(java.util.Locale.US, "%.1f", it)}" },
                                                    visit.candidate.place.category,
                                                ).joinToString(" · ")
                                                if (meta.isNotBlank()) {
                                                    Text(meta, style = MaterialTheme.typography.labelSmall, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                if (visit.candidate.reason.isNotBlank()) {
                                                    Text(visit.candidate.reason, style = MaterialTheme.typography.bodySmall, color = secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(
                                                    AssistantOuting.clock(visit.arrival),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = interfaceAccentText,
                                                )
                                                Icon(Icons.Filled.Info, null, Modifier.size(15.dp), tint = secondaryText.copy(alpha = 0.7f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        // TAB 1: DETAILED STOPS TIMELINE
                        itemsIndexed(result.visits, key = { _, visit -> visit.candidate.place.id }) { index, visit ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (visit.legSeconds > 15.0 || visit.legDistance > 30.0) {
                                    OutingLegBadgeRow(
                                        legSeconds = visit.legSeconds,
                                        legDistance = visit.legDistance,
                                        transitTrip = visit.transitTrip,
                                    )
                                }
                                Surface(
                                    color = interfaceSurface,
                                    shape = MaterialTheme.shapes.extraLarge,
                                    modifier = Modifier.clickable { inspectedStop = visit.candidate.place to index },
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(
                                                Modifier.size(30.dp).clip(CircleShape).background(interfaceAccent),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text("${index + 1}", color = interfaceOnAccent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text(visit.candidate.place.name, fontWeight = FontWeight.Bold, color = primaryText, style = MaterialTheme.typography.titleSmall)
                                                val meta = listOfNotNull(
                                                    visit.candidate.place.category,
                                                    visit.candidate.place.rating?.let { "★ ${String.format(java.util.Locale.US, "%.1f", it)}" },
                                                    visit.candidate.place.priceText,
                                                ).joinToString(" · ")
                                                if (meta.isNotBlank()) {
                                                    Text(meta, color = secondaryText, style = MaterialTheme.typography.bodySmall)
                                                }
                                                Text(
                                                    "${AssistantOuting.clock(visit.arrival)} · ${visit.candidate.visitMinutes} min",
                                                    color = interfaceAccentText,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                            fun move(to: Int) = measure(draft.copy(visits = draft.visits.toMutableList().apply { add(to, removeAt(index)) }))
                                            Row {
                                                IconButton({ move(index - 1) }, Modifier.size(34.dp), enabled = status == null && index > 0) {
                                                    Icon(Icons.Filled.KeyboardArrowUp, kt("Move earlier", "Posunout výš"))
                                                }
                                                IconButton({ move(index + 1) }, Modifier.size(34.dp), enabled = status == null && index < result.visits.lastIndex) {
                                                    Icon(Icons.Filled.KeyboardArrowDown, kt("Move later", "Posunout níž"))
                                                }
                                                IconButton(
                                                    { measure(draft.copy(visits = draft.visits.filterIndexed { i, _ -> i != index })) },
                                                    Modifier.size(34.dp),
                                                    enabled = status == null && (draft.visits.size > 1 || draft.finish != null),
                                                ) {
                                                    Icon(Icons.Filled.Close, kt("Remove stop", "Odebrat zastávku"))
                                                }
                                            }
                                        }
                                        if (visit.candidate.reason.isNotBlank()) {
                                            Surface(
                                                color = interfaceGround,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                                            ) {
                                                Text(
                                                    visit.candidate.reason,
                                                    color = primaryText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    modifier = Modifier.padding(10.dp),
                                                )
                                            }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            val (openingText, openingColor) = when (visit.opening) {
                                                AssistantOuting.Opening.OPEN -> kt("Open at planned time", "Otevřeno v době návštěvy") to interfaceAccentText
                                                AssistantOuting.Opening.CLOSED -> kt("Outside opening hours", "Mimo otevírací dobu") to MaterialTheme.colorScheme.error
                                                AssistantOuting.Opening.UNKNOWN -> kt("Hours unverified", "Otevírací doba neověřena") to secondaryText
                                            }
                                            Text(
                                                openingText,
                                                color = openingColor,
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.weight(1f),
                                            )
                                            FilledTonalButton(
                                                onClick = {
                                                    val shorter = (visit.candidate.visitMinutes - 15).coerceAtLeast(10)
                                                    measure(draft.copy(visits = draft.visits.mapIndexed { i, c -> if (i == index) c.copy(visitMinutes = shorter) else c }))
                                                },
                                                enabled = status == null && visit.candidate.visitMinutes > 10,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(30.dp),
                                            ) { Text("-15m", fontSize = 11.5.sp) }
                                            FilledTonalButton(
                                                onClick = {
                                                    val longer = (visit.candidate.visitMinutes + 15).coerceAtMost(180)
                                                    measure(draft.copy(visits = draft.visits.mapIndexed { i, c -> if (i == index) c.copy(visitMinutes = longer) else c }))
                                                },
                                                enabled = status == null && visit.candidate.visitMinutes < 180,
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(30.dp),
                                            ) { Text("+15m", fontSize = 11.5.sp) }
                                        }
                                        // Action row: Place detail + "I'm already here / Start from this stop"
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.fillMaxWidth().padding(end = 6.dp, top = 2.dp),
                                        ) {
                                            val canStartFromHere = index < result.visits.lastIndex || draft.finish != null
                                            if (canStartFromHere) {
                                                AssistChip(
                                                    onClick = { startFromVisit(index) },
                                                    enabled = status == null,
                                                    leadingIcon = { Icon(Icons.Filled.MyLocation, null, Modifier.size(15.dp), tint = interfaceAccentText) },
                                                    label = { Text(kt("I'm here · Start from here", "Už jsem tady · Začít odsud"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                                                )
                                            }
                                            AssistChip(
                                                onClick = { inspectedStop = visit.candidate.place to index },
                                                leadingIcon = { Icon(Icons.Filled.Info, null, Modifier.size(15.dp), tint = secondaryText) },
                                                label = { Text(kt("Place details", "Detail místa"), fontSize = 12.sp) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        draft.finish?.let { end ->
                            item("finish") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (result.finishLegSeconds > 15.0 || result.finishLegDistance > 30.0) {
                                        OutingLegBadgeRow(
                                            legSeconds = result.finishLegSeconds,
                                            legDistance = result.finishLegDistance,
                                            transitTrip = result.finishTransitTrip,
                                        )
                                    }
                                    Surface(
                                        color = interfaceSurface,
                                        shape = MaterialTheme.shapes.extraLarge,
                                        modifier = Modifier.clickable { inspectedStop = end to null },
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(14.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Filled.Flag, null, Modifier.size(20.dp), tint = interfaceAccentText)
                                            Text(
                                                "${AssistantOuting.clock(result.finishAt)} · ${kt("Finish", "Cíl")}: ${end.name}",
                                                color = primaryText,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(Icons.Filled.Info, null, Modifier.size(16.dp), tint = secondaryText)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        // TAB 2: CONVERSATIONAL AI REFINE
                        item("refine") {
                            Surface(color = interfaceSurface, shape = MaterialTheme.shapes.extraLarge) {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.Edit, null, Modifier.size(20.dp), tint = interfaceAccentText)
                                        Text(
                                            kt("Refine trip with AI", "Upravit výlet běžnou řečí"),
                                            color = primaryText,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Text(
                                        kt("Tell AI what to swap, add, shorten, or keep — no need to start over.", "Řekni AI, co vyměnit, přidat, zkrátit nebo nechat — nemusíš začínat odznova."),
                                        color = secondaryText,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        quickRefines.forEach { chip ->
                                            SuggestionChip(
                                                onClick = { submitRefine(chip) },
                                                enabled = status == null,
                                                label = { Text(chip) },
                                            )
                                        }
                                    }
                                    AssistantInput(
                                        value = followUp,
                                        onChange = { followUp = it },
                                        label = kt("e.g. Keep the castle, swap museum for lunch", "např. Nech hrad, vynech muzeum a přidej oběd"),
                                        submit = ::submitRefine,
                                        voiceFailure = { error = kt("Voice input is unavailable.", "Hlasové zadávání není dostupné.") },
                                    )
                                    Button(
                                        onClick = { submitRefine(followUp) },
                                        modifier = Modifier.fillMaxWidth().height(46.dp),
                                        enabled = followUp.isNotBlank() && status == null,
                                        shape = RoundedCornerShape(14.dp),
                                    ) {
                                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(kt("Update itinerary", "Upravit plán"), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pinned bottom action bar when a trip plan is ready — direct navigation launch + Map + Save!
        if (result != null) {
            Surface(
                color = interfaceSheet,
                tonalElevation = 3.dp,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { model.startOutingNavigation(result) },
                        modifier = Modifier.weight(1f).height(48.dp),
                        enabled = status == null,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(
                            if (result.draft.transitMode) Icons.Filled.DirectionsTransit else Icons.Filled.Navigation,
                            null,
                            Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (result.draft.transitMode) kt("Start MHD", "Navigovat MHD") else kt("Navigate", "Navigovat"),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            if (onCollapseToMap != null) onCollapseToMap() else onMap(result.savedPlan())
                        },
                        modifier = Modifier.height(48.dp),
                        enabled = status == null,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Filled.Map, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(kt("Map", "Mapa"), fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalIconButton(
                        onClick = {
                            model.saveRoadPlan(result.savedPlan())
                            saved = true
                        },
                        modifier = Modifier.size(48.dp),
                        enabled = status == null && !saved,
                    ) {
                        Icon(
                            if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            if (saved) kt("Saved", "Uloženo") else kt("Save", "Uložit"),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    // Full interactive Place Detail sheet when tapping any stop in the AI itinerary (photos, hours, rating, reviews, Start From Here)
    inspectedStop?.let { (place, visitIdx) ->
        val canStartHere = visitIdx != null && plan != null && (visitIdx < plan!!.visits.lastIndex || plan!!.draft.finish != null)
        TripSheet(
            title = place.name,
            button = kt("Close", "Zavřít"),
            close = { inspectedStop = null },
        ) {
            Column(Modifier.fillMaxSize()) {
                // Quick itinerary actions strip right at the top of the place detail
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canStartHere && visitIdx != null) {
                        Button(
                            onClick = { startFromVisit(visitIdx) },
                            enabled = status == null,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Filled.MyLocation, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(kt("I'm here · Start from here", "Už jsem tady"), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    FilledTonalButton(
                        onClick = {
                            inspectedStop = null
                            model.showSpot(place.location)
                            onCollapseToMap?.invoke()
                        },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Filled.Map, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(kt("Map", "Na mapě"), fontWeight = FontWeight.SemiBold)
                    }
                    FilledTonalButton(
                        onClick = {
                            inspectedStop = null
                            model.closeOutingPlanner()
                            val useTransit = plan?.draft?.transitMode == true
                            model.openDirections(place, mode = plan?.draft?.request?.mode ?: TravelMode.WALK, startNow = !useTransit)
                            if (useTransit) model.showTransit()
                        },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Icon(Icons.Filled.Navigation, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(kt("Go", "Jet"), fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider(color = secondaryText.copy(alpha = 0.14f))
                PlaceHeader(model, place, onClose = { inspectedStop = null })
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    PlaceBody(model, place)
                }
            }
        }
    }
}

@Composable
private fun OutingModeSwitcherBar(
    mode: TravelMode,
    transit: Boolean,
    compact: Boolean,
    enabled: Boolean,
    onSelect: (TravelMode, Boolean) -> Unit,
) {
    val options = listOf(
        Triple(TravelMode.WALK to false, Icons.Filled.DirectionsWalk, kt("Walk", "Pěšky")),
        Triple(TravelMode.DRIVE to false, Icons.Filled.DirectionsCar, kt("Drive", "Auto")),
        Triple(TravelMode.WALK to true, Icons.Filled.DirectionsTransit, kt("Transit", "MHD")),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (key, icon, label) ->
            val selected = if (key.second) transit else (!transit && mode == key.first)
            Surface(
                onClick = { if (enabled) onSelect(key.first, key.second) },
                shape = CircleShape,
                color = if (selected) interfaceAccent else interfaceSurface,
                border = BorderStroke(1.dp, if (selected) interfaceAccent else secondaryText.copy(alpha = 0.22f)),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    Modifier.padding(vertical = if (compact) 6.dp else 9.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, Modifier.size(if (compact) 15.dp else 17.dp), tint = if (selected) interfaceOnAccent else secondaryText)
                    Text(
                        label,
                        fontSize = if (compact) 12.sp else 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) interfaceOnAccent else primaryText,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun OutingLegBadgeRow(
    legSeconds: Double,
    legDistance: Double,
    transitTrip: TransitTrip?,
) {
    val rides = transitTrip?.rides.orEmpty()
    Row(
        Modifier.padding(start = 18.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rides.isNotEmpty()) {
            rides.take(3).forEach { ride ->
                LineChip(ride)
            }
            val depClock = rides.first().depart?.let { Fmt.time(Date(it)) }
            Text(
                buildString {
                    append(Fmt.duration(legSeconds))
                    if (depClock != null) append(" · $depClock")
                },
                color = secondaryText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            Text(
                "↓ ${Fmt.duration(legSeconds)} · ${Fmt.distance(legDistance)}",
                color = secondaryText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun OutingStatPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Row(
        Modifier.background(interfaceGround, CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(15.dp), tint = interfaceAccentText)
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = primaryText)
    }
}
